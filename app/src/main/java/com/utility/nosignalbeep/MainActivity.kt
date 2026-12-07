package com.utility.nosignalbeep

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.utility.nosignalbeep.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val testBeepPlayer = BeepPlayer()
    private var selectedIntervalMs: Long = SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS

    private val stateListener: (SignalSnapshot) -> Unit = { snapshot ->
        renderState(snapshot)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val phoneGranted = results[Manifest.permission.READ_PHONE_STATE] == true ||
            hasPhonePermission()
        if (phoneGranted) {
            startMonitorService()
        } else {
            Toast.makeText(
                this,
                "Phone permission is required to detect cellular signal loss.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnToggleMonitor.setOnClickListener {
            if (SignalMonitorState.current.isMonitoring) {
                stopMonitorService()
            } else {
                ensurePermissionsAndStart()
            }
        }

        binding.btnTestBeep.setOnClickListener {
            testBeepPlayer.playBeep()
        }

        binding.radioGroupInterval.setOnCheckedChangeListener { _, checkedId ->
            selectedIntervalMs = when (checkedId) {
                R.id.radioOnce -> 0L
                R.id.radio5s -> 5000L
                R.id.radio30s -> 30000L
                R.id.radio10m -> SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
                else -> SignalMonitorService.DEFAULT_REPEAT_INTERVAL_MS
            }
            if (SignalMonitorState.current.isMonitoring) {
                val updateIntent = Intent(this, SignalMonitorService::class.java).apply {
                    action = SignalMonitorService.ACTION_UPDATE_INTERVAL
                    putExtra(SignalMonitorService.EXTRA_REPEAT_INTERVAL_MS, selectedIntervalMs)
                }
                startService(updateIntent)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SignalMonitorState.addListener(stateListener)
    }

    override fun onStop() {
        SignalMonitorState.removeListener(stateListener)
        super.onStop()
    }

    override fun onDestroy() {
        testBeepPlayer.release()
        super.onDestroy()
    }

    private fun hasPhonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensurePermissionsAndStart() {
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
            startMonitorService()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startMonitorService() {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = SignalMonitorService.ACTION_START
            putExtra(SignalMonitorService.EXTRA_REPEAT_INTERVAL_MS, selectedIntervalMs)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopMonitorService() {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = SignalMonitorService.ACTION_STOP
        }
        startService(intent)
    }

    private fun renderState(snapshot: SignalSnapshot) {
        binding.tvStatus.text = snapshot.statusLabel

        if (!snapshot.isMonitoring) {
            binding.cardStatus.setCardBackgroundColor(Color.parseColor("#ECEFF1"))
            binding.tvStatusTitle.text = "Monitor Stopped"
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
