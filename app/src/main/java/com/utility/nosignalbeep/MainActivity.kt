package com.utility.nosignalbeep

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.utility.nosignalbeep.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val testBeepPlayer = BeepPlayer()
    private lateinit var testTimeSpeaker: TimeSpeaker
    private lateinit var voiceTimeListener: VoiceTimeListener
    private var pendingContinuousVoice: Boolean = false
    private var selectedIntervalMs: Long = SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
    private var selectedTimeIntervalMinutes: Int = SignalMonitorService.DEFAULT_TIME_INTERVAL_MINUTES
    private var isInitializingUi: Boolean = true

    private val stateListener: (SignalSnapshot) -> Unit = { snapshot ->
        renderState(snapshot)
    }

    private val signalPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val phoneGranted = results[Manifest.permission.READ_PHONE_STATE] == true ||
            hasPhonePermission()
        if (phoneGranted) {
            setSignalEnabledAndSync(true)
        } else {
            Toast.makeText(
                this,
                "Phone permission is required to detect cellular signal loss.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        setTimeEnabledAndSync(true)
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceTimeListener.startListening(continuous = pendingContinuousVoice)
        } else {
            binding.switchContinuousVoice.isChecked = false
            Toast.makeText(
                this,
                "Microphone permission is required for voice time requests.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        testTimeSpeaker = TimeSpeaker(this)
        voiceTimeListener = VoiceTimeListener(
            context = this,
            onSpeechDetected = { spokenText ->
                handleVoiceCommand(spokenText)
            },
            onStatusChanged = { status ->
                if (!status.startsWith("Heard:")) {
                    binding.tvVoiceStatus.text = status
                }
            }
        )

        loadSavedUiState()

        binding.btnToggleMonitor.setOnClickListener {
            if (SignalMonitorState.current.isMonitoring) {
                setSignalEnabledAndSync(false)
            } else {
                ensureSignalPermissionsAndStart()
            }
        }

        binding.btnTestBeep.setOnClickListener {
            testBeepPlayer.playBeep()
        }

        binding.chipGroupInterval.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isInitializingUi) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            selectedIntervalMs = when (checkedId) {
                R.id.chipOnce -> 0L
                R.id.chip5s -> 5000L
                R.id.chip30s -> 30000L
                R.id.chip10m -> SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
                else -> SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
            }
            getSharedPreferences(SignalMonitorService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(SignalMonitorService.PREF_REPEAT_INTERVAL_MS, selectedIntervalMs)
                .apply()

            if (SignalMonitorState.current.isMonitoring) {
                val updateIntent = Intent(this, SignalMonitorService::class.java).apply {
                    action = SignalMonitorService.ACTION_UPDATE_INTERVAL
                    putExtra(SignalMonitorService.EXTRA_REPEAT_INTERVAL_MS, selectedIntervalMs)
                }
                startService(updateIntent)
            }
        }

        binding.switchTellTime.setOnCheckedChangeListener { _, isChecked ->
            if (isInitializingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                ensureNotificationAndEnableTime()
            } else {
                setTimeEnabledAndSync(false)
            }
        }

        binding.chipGroupTimeInterval.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isInitializingUi) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            selectedTimeIntervalMinutes = when (checkedId) {
                R.id.chipTime5m -> 5
                R.id.chipTime15m -> 15
                R.id.chipTime30m -> 30
                R.id.chipTime60m -> 60
                else -> SignalMonitorService.DEFAULT_TIME_INTERVAL_MINUTES
            }
            getSharedPreferences(SignalMonitorService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(SignalMonitorService.PREF_TIME_INTERVAL_MINUTES, selectedTimeIntervalMinutes)
                .apply()

            if (binding.switchTellTime.isChecked) {
                syncServiceConfig()
            }
        }

        binding.btnTestTellTime.setOnClickListener {
            testTimeSpeaker.speakTime()
        }

        binding.btnVoiceTellTime.setOnClickListener {
            ensureAudioPermissionAndListen(continuous = false)
        }

        binding.switchContinuousVoice.setOnCheckedChangeListener { _, isChecked ->
            if (isInitializingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                ensureAudioPermissionAndListen(continuous = true)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                voiceTimeListener.stopListening()
            }
        }

        binding.btnCancelTimer.setOnClickListener {
            cancelVoiceTimer()
            testTimeSpeaker.speakText(TimeAnnouncerHelper.formatTimerCancelledTamil())
        }

        binding.btnBatteryOptimization.setOnClickListener {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }

        isInitializingUi = false
    }

    private fun loadSavedUiState() {
        val prefs = getSharedPreferences(SignalMonitorService.PREFS_NAME, Context.MODE_PRIVATE)
        selectedIntervalMs = prefs.getLong(
            SignalMonitorService.PREF_REPEAT_INTERVAL_MS,
            SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
        )
        selectedTimeIntervalMinutes = prefs.getInt(
            SignalMonitorService.PREF_TIME_INTERVAL_MINUTES,
            SignalMonitorService.DEFAULT_TIME_INTERVAL_MINUTES
        )
        val timeEnabled = prefs.getBoolean(SignalMonitorService.PREF_TIME_ENABLED, false)

        val intervalButtonId = when (selectedIntervalMs) {
            0L -> R.id.chipOnce
            5000L -> R.id.chip5s
            30000L -> R.id.chip30s
            else -> R.id.chip10m
        }
        binding.chipGroupInterval.check(intervalButtonId)

        val timeButtonId = when (selectedTimeIntervalMinutes) {
            5 -> R.id.chipTime5m
            15 -> R.id.chipTime15m
            60 -> R.id.chipTime60m
            else -> R.id.chipTime30m
        }
        binding.chipGroupTimeInterval.check(timeButtonId)
        binding.switchTellTime.isChecked = timeEnabled
    }

    override fun onStart() {
        super.onStart()
        SignalMonitorState.addListener(stateListener)
        updateBatteryButtonVisibility()
    }

    private fun updateBatteryButtonVisibility() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = powerManager.isIgnoringBatteryOptimizations(packageName)
        binding.btnBatteryOptimization.visibility = if (ignoring) View.GONE else View.VISIBLE
    }

    override fun onStop() {
        SignalMonitorState.removeListener(stateListener)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (binding.switchContinuousVoice.isChecked) {
            binding.switchContinuousVoice.isChecked = false
        }
        voiceTimeListener.stopListening()
        super.onStop()
    }

    override fun onDestroy() {
        testBeepPlayer.release()
        testTimeSpeaker.release()
        voiceTimeListener.destroy()
        super.onDestroy()
    }

    private fun hasPhonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureSignalPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (!hasPhonePermission()) {
            needed.add(Manifest.permission.READ_PHONE_STATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notifGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!notifGranted) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (needed.isEmpty()) {
            setSignalEnabledAndSync(true)
        } else {
            signalPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun ensureNotificationAndEnableTime() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notifGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!notifGranted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        setTimeEnabledAndSync(true)
    }

    private fun handleVoiceCommand(spokenText: String) {
        when (val cmd = VoiceCommandParser.parse(spokenText)) {
            is VoiceCommand.TellTime -> {
                testTimeSpeaker.speakTime()
                binding.tvVoiceStatus.text = "Heard: \"$spokenText\" -> Telling time in Tamil"
            }
            is VoiceCommand.SetTimer -> {
                startVoiceTimer(cmd.minutes)
                testTimeSpeaker.speakText(TimeAnnouncerHelper.formatTimerSetTamil(cmd.minutes))
                binding.tvVoiceStatus.text = "Heard: \"$spokenText\" -> Timer set for ${cmd.minutes} min"
            }
            is VoiceCommand.CancelTimer -> {
                cancelVoiceTimer()
                testTimeSpeaker.speakText(TimeAnnouncerHelper.formatTimerCancelledTamil())
                binding.tvVoiceStatus.text = "Heard: \"$spokenText\" -> Timer cancelled"
            }
            is VoiceCommand.Unknown -> {
                binding.tvVoiceStatus.text = "Heard: \"$spokenText\" — say \"time\" or \"5 minutes\""
            }
        }
    }

    private fun startVoiceTimer(minutes: Int) {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = SignalMonitorService.ACTION_SET_TIMER
            putExtra(SignalMonitorService.EXTRA_TIMER_MINUTES, minutes)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun cancelVoiceTimer() {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = SignalMonitorService.ACTION_CANCEL_TIMER
        }
        startService(intent)
    }

    private fun ensureAudioPermissionAndListen(continuous: Boolean) {
        pendingContinuousVoice = continuous
        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            voiceTimeListener.startListening(continuous = continuous)
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setSignalEnabledAndSync(enabled: Boolean) {
        SignalMonitorService.setSignalEnabledPref(this, enabled)
        syncServiceConfig()
    }

    private fun setTimeEnabledAndSync(enabled: Boolean) {
        SignalMonitorService.setTimeEnabledPref(this, enabled)
        syncServiceConfig()
    }

    private fun syncServiceConfig() {
        val prefs = getSharedPreferences(SignalMonitorService.PREFS_NAME, Context.MODE_PRIVATE)
        val signalEnabled = prefs.getBoolean(SignalMonitorService.PREF_SIGNAL_ENABLED, false)
        val timeEnabled = prefs.getBoolean(SignalMonitorService.PREF_TIME_ENABLED, false)

        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = if (signalEnabled || timeEnabled) {
                SignalMonitorService.ACTION_SYNC_CONFIG
            } else {
                SignalMonitorService.ACTION_STOP
            }
        }
        if (signalEnabled || timeEnabled) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }

    private fun renderState(snapshot: SignalSnapshot) {
        binding.tvStatus.text = snapshot.statusLabel

        if (snapshot.timerEndEpochMs > 0L && snapshot.activeTimerMinutes > 0) {
            val endTime = Instant.ofEpochMilli(snapshot.timerEndEpochMs)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
            binding.tvTimerStatus.text = "Timer: ${snapshot.activeTimerMinutes} min (at $endTime)"
            binding.layoutTimerRow.visibility = View.VISIBLE
        } else {
            binding.layoutTimerRow.visibility = View.GONE
        }

        if (!snapshot.isMonitoring) {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#ECEFF1"))
            binding.tvStatusTitle.text = if (snapshot.isTimeAnnouncerEnabled) {
                "Signal Monitor Off • Tell Time On"
            } else {
                "Monitor Stopped"
            }
            binding.tvStatusTitle.setTextColor(Color.parseColor("#37474F"))
            binding.tvStatus.setTextColor(Color.parseColor("#546E7A"))
            binding.btnToggleMonitor.text = "Start Monitoring"
        } else if (snapshot.isAirplaneMode) {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#FFF8E1"))
            binding.tvStatusTitle.text = "AIRPLANE MODE — PAUSED"
            binding.tvStatusTitle.setTextColor(Color.parseColor("#E65100"))
            binding.tvStatus.setTextColor(Color.parseColor("#EF6C00"))
            binding.btnToggleMonitor.text = "Stop Monitoring"
        } else if (snapshot.isSilentOrDnd) {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#FFF8E1"))
            binding.tvStatusTitle.text = "SILENT / DND — PAUSED"
            binding.tvStatusTitle.setTextColor(Color.parseColor("#E65100"))
            binding.tvStatus.setTextColor(Color.parseColor("#EF6C00"))
            binding.btnToggleMonitor.text = "Stop Monitoring"
        } else if (snapshot.isNoSignal) {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#FFEBEE"))
            binding.tvStatusTitle.text = "NO SIGNAL — BEEPING"
            binding.tvStatusTitle.setTextColor(Color.parseColor("#B71C1C"))
            binding.tvStatus.setTextColor(Color.parseColor("#C62828"))
            binding.btnToggleMonitor.text = "Stop Monitoring"
        } else {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
            binding.tvStatusTitle.text = "SIGNAL OK"
            binding.tvStatusTitle.setTextColor(Color.parseColor("#1B5E20"))
            binding.tvStatus.setTextColor(Color.parseColor("#2E7D32"))
            binding.btnToggleMonitor.text = "Stop Monitoring"
        }
    }
}
