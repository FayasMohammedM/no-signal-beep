package com.utility.nosignalbeep

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArraySet

object SignalMonitorState {
    private val listeners = CopyOnWriteArraySet<(SignalSnapshot) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var current: SignalSnapshot = SignalSnapshot()
        private set

    fun update(snapshot: SignalSnapshot) {
        current = snapshot
        mainHandler.post {
            for (listener in listeners) {
                listener(snapshot)
            }
        }
    }

    fun addListener(listener: (SignalSnapshot) -> Unit) {
        listeners.add(listener)
        listener(current)
    }

    fun removeListener(listener: (SignalSnapshot) -> Unit) {
        listeners.remove(listener)
    }
}

class SignalMonitorService : Service() {

    private lateinit var telephonyManager: TelephonyManager
    private lateinit var alarmManager: AlarmManager
    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var timeSpeaker: TimeSpeaker
    private val beepPlayer = BeepPlayer()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentServiceState: Int = ServiceState.STATE_IN_SERVICE
    private var currentSignalLevel: Int = SignalSnapshot.UNKNOWN_LEVEL
    private var wasNoSignal: Boolean = false
    private var isSignalMonitoringActive: Boolean = false
    private var repeatIntervalMs: Long = DEFAULT_REPEAT_INTERVAL_MS

    private var isTimeAnnouncerEnabled: Boolean = false
    private var timeIntervalMinutes: Int = DEFAULT_TIME_INTERVAL_MINUTES

    private var activeTimerMinutes: Int = 0
    private var activeTimerEndEpochMs: Long = 0L

    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var systemStateReceiverRegistered: Boolean = false

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (isSignalMonitoringActive && (
                    action == Intent.ACTION_AIRPLANE_MODE_CHANGED ||
                        action == AudioManager.RINGER_MODE_CHANGED_ACTION ||
                        action == NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED
                    )
            ) {
                handleSignalUpdate(currentServiceState, currentSignalLevel)
            }
        }
    }

    private val repeatBeepRunnable = Runnable {
        triggerRetryBeep()
    }

    private val stopIfIdleRunnable = Runnable {
        if (!isSignalMonitoringActive && !isTimeAnnouncerEnabled && activeTimerEndEpochMs <= 0L) {
            stopAllMonitoring()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        timeSpeaker = TimeSpeaker(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                setSignalEnabledPref(this, false)
                setTimeEnabledPref(this, false)
                clearTimerPref()
                stopAllMonitoring()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_TIMER -> {
                loadPrefs()
                val minutes = intent.getIntExtra(EXTRA_TIMER_MINUTES, 0)
                if (minutes > 0) {
                    scheduleTimer(minutes)
                    startForegroundWithNotification(buildStatusSummary())
                    publishSnapshot()
                }
                return START_STICKY
            }
            ACTION_CANCEL_TIMER -> {
                loadPrefs()
                cancelTimer()
                publishSnapshot()
                if (!isSignalMonitoringActive && !isTimeAnnouncerEnabled) {
                    stopAllMonitoring()
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_TIMER_FIRED -> {
                loadPrefs()
                val firedMinutes = activeTimerMinutes
                clearTimerPref()
                activeTimerMinutes = 0
                activeTimerEndEpochMs = 0L
                publishSnapshot()
                if (!isSilentOrDndOn() && !isInCall() && firedMinutes > 0) {
                    beepPlayer.playBeep()
                    timeSpeaker.speakText(
                        TimeAnnouncerHelper.formatTimerFinishedTamil(
                            firedMinutes,
                            System.currentTimeMillis()
                        )
                    )
                }
                if (!isSignalMonitoringActive && !isTimeAnnouncerEnabled) {
                    mainHandler.removeCallbacks(stopIfIdleRunnable)
                    mainHandler.postDelayed(stopIfIdleRunnable, 6000L)
                }
                return START_STICKY
            }
            ACTION_RETRY_BEEP -> {
                if (isSignalMonitoringActive) {
                    triggerRetryBeep()
                }
                return START_STICKY
            }
            ACTION_ANNOUNCE_TIME -> {
                loadPrefs()
                if (isTimeAnnouncerEnabled) {
                    if (!isSilentOrDndOn() && !isInCall()) {
                        timeSpeaker.speakTime()
                    }
                    scheduleNextTimeAnnouncement()
                }
                return START_STICKY
            }
            ACTION_UPDATE_INTERVAL -> {
                repeatIntervalMs = intent.getLongExtra(EXTRA_REPEAT_INTERVAL_MS, DEFAULT_REPEAT_INTERVAL_MS)
                rescheduleBeepIfNeeded()
                return START_STICKY
            }
            else -> {
                loadPrefs()
                if (!isSignalMonitoringActive && !isTimeAnnouncerEnabled && activeTimerEndEpochMs <= 0L) {
                    stopAllMonitoring()
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification(buildStatusSummary())
                syncFeatureStates()
                return START_STICKY
            }
        }
    }

    private fun loadPrefs() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        isSignalMonitoringActive = prefs.getBoolean(PREF_SIGNAL_ENABLED, false)
        repeatIntervalMs = prefs.getLong(PREF_REPEAT_INTERVAL_MS, DEFAULT_REPEAT_INTERVAL_MS)
        isTimeAnnouncerEnabled = prefs.getBoolean(PREF_TIME_ENABLED, false)
        timeIntervalMinutes = prefs.getInt(PREF_TIME_INTERVAL_MINUTES, DEFAULT_TIME_INTERVAL_MINUTES)
        activeTimerMinutes = prefs.getInt(PREF_TIMER_MINUTES, 0)
        activeTimerEndEpochMs = prefs.getLong(PREF_TIMER_END_EPOCH_MS, 0L)
        if (activeTimerEndEpochMs > 0L && activeTimerEndEpochMs <= System.currentTimeMillis()) {
            activeTimerMinutes = 0
            activeTimerEndEpochMs = 0L
            clearTimerPref()
        }
    }

    private fun syncFeatureStates() {
        if (isSignalMonitoringActive) {
            startSignalMonitoring()
        } else {
            stopSignalMonitoringOnly()
        }

        if (isTimeAnnouncerEnabled) {
            scheduleNextTimeAnnouncement()
        } else {
            cancelTimeAnnouncement()
        }

        publishSnapshot()
    }

    private fun triggerRetryBeep() {
        val airplaneMode = isAirplaneModeOn()
        val silentOrDnd = isSilentOrDndOn()
        if (!isInCall() &&
            SignalStateEvaluator.isNoSignal(currentServiceState, currentSignalLevel, airplaneMode, silentOrDnd)
        ) {
            beepPlayer.playBeep()
            rescheduleBeepIfNeeded()
        }
    }

    private fun isAirplaneModeOn(): Boolean {
        return Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    }

    private fun isSilentOrDndOn(): Boolean {
        val isSilentOrVibrate = audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val isDndActive = notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        return isSilentOrVibrate || isDndActive
    }

    private fun isInCall(): Boolean {
        val mode = audioManager.mode
        val audioInCall = mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        if (audioInCall) return true

        val hasPhonePerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhonePerm) return false

        return try {
            @Suppress("DEPRECATION")
            telephonyManager.callState != TelephonyManager.CALL_STATE_IDLE
        } catch (_: SecurityException) {
            false
        }
    }

    private fun startForegroundWithNotification(contentText: String) {
        val notification = buildNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startSignalMonitoring() {
        val hasPhonePerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPhonePerm) {
            isSignalMonitoringActive = false
            setSignalEnabledPref(this, false)
            if (!isTimeAnnouncerEnabled) {
                SignalMonitorState.update(
                    SignalSnapshot(
                        isMonitoring = false,
                        statusLabel = "Missing Phone State permission"
                    )
                )
                stopSelf()
            }
            return
        }

        registerSystemStateReceiver()
        unregisterCallbacks()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(),
                TelephonyCallback.ServiceStateListener,
                TelephonyCallback.SignalStrengthsListener {
                override fun onServiceStateChanged(serviceState: ServiceState) {
                    handleSignalUpdate(serviceState.state, currentSignalLevel)
                }

                override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                    handleSignalUpdate(currentServiceState, signalStrength.level)
                }
            }
            telephonyCallback = callback
            telephonyManager.registerTelephonyCallback(mainExecutor, callback)
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onServiceStateChanged(serviceState: ServiceState) {
                    handleSignalUpdate(serviceState.state, currentSignalLevel)
                }

                @Deprecated("Deprecated in Java")
                override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                    handleSignalUpdate(currentServiceState, signalStrength.level)
                }
            }
            legacyPhoneStateListener = listener
            @Suppress("DEPRECATION")
            telephonyManager.listen(
                listener,
                PhoneStateListener.LISTEN_SERVICE_STATE or PhoneStateListener.LISTEN_SIGNAL_STRENGTHS
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val initialState = telephonyManager.serviceState?.state ?: ServiceState.STATE_IN_SERVICE
                val initialLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    telephonyManager.signalStrength?.level ?: SignalSnapshot.UNKNOWN_LEVEL
                } else {
                    SignalSnapshot.UNKNOWN_LEVEL
                }
                handleSignalUpdate(initialState, initialLevel)
            } catch (_: SecurityException) {
                handleSignalUpdate(currentServiceState, currentSignalLevel)
            }
        }
    }

    private fun handleSignalUpdate(serviceState: Int, signalLevel: Int) {
        currentServiceState = serviceState
        currentSignalLevel = signalLevel

        val airplaneMode = isAirplaneModeOn()
        val silentOrDnd = isSilentOrDndOn()
        val isNoSignal = SignalStateEvaluator.isNoSignal(
            serviceState,
            signalLevel,
            airplaneMode,
            silentOrDnd
        )

        publishSnapshot()

        if (isNoSignal && !wasNoSignal) {
            wasNoSignal = true
            if (!isInCall()) {
                timeSpeaker.speakText("Signal lost")
            }
        } else if (!isNoSignal && wasNoSignal) {
            wasNoSignal = false
            cancelScheduledBeeps()
        }
    }

    private fun publishSnapshot() {
        val airplaneMode = isAirplaneModeOn()
        val silentOrDnd = isSilentOrDndOn()
        val isNoSignal = if (isSignalMonitoringActive) {
            SignalStateEvaluator.isNoSignal(currentServiceState, currentSignalLevel, airplaneMode, silentOrDnd)
        } else {
            false
        }
        val label = if (isSignalMonitoringActive) {
            SignalStateEvaluator.formatStatusLabel(currentServiceState, currentSignalLevel, airplaneMode, silentOrDnd)
        } else if (activeTimerEndEpochMs > 0L) {
            "Timer Active: $activeTimerMinutes min"
        } else if (isTimeAnnouncerEnabled) {
            "Auto Tell Time: Every $timeIntervalMinutes min"
        } else {
            "Stopped"
        }

        SignalMonitorState.update(
            SignalSnapshot(
                isMonitoring = isSignalMonitoringActive,
                serviceState = currentServiceState,
                signalLevel = currentSignalLevel,
                isAirplaneMode = airplaneMode,
                isSilentOrDnd = silentOrDnd,
                isNoSignal = isNoSignal,
                isTimeAnnouncerEnabled = isTimeAnnouncerEnabled,
                timeIntervalMinutes = timeIntervalMinutes,
                activeTimerMinutes = activeTimerMinutes,
                timerEndEpochMs = activeTimerEndEpochMs,
                statusLabel = label
            )
        )
        updateNotification(buildStatusSummary())
    }

    private fun buildStatusSummary(): String {
        val parts = mutableListOf<String>()
        if (isSignalMonitoringActive) {
            parts.add(
                SignalStateEvaluator.formatStatusLabel(
                    currentServiceState,
                    currentSignalLevel,
                    isAirplaneModeOn(),
                    isSilentOrDndOn()
                )
            )
        }
        if (isTimeAnnouncerEnabled) {
            parts.add("Tell Time: Every ${timeIntervalMinutes}m")
        }
        if (activeTimerEndEpochMs > 0L) {
            parts.add("Timer: ${activeTimerMinutes}m")
        }
        return if (parts.isEmpty()) "Idle" else parts.joinToString(" • ")
    }

    private fun rescheduleBeepIfNeeded() {
        cancelScheduledBeeps()
        if (!wasNoSignal || repeatIntervalMs <= 0L || isAirplaneModeOn() || isSilentOrDndOn()) {
            return
        }
        if (repeatIntervalMs >= ALARM_THRESHOLD_MS) {
            val triggerAt = SystemClock.elapsedRealtime() + repeatIntervalMs
            scheduleAlarm(triggerAt, retryPendingIntent())
        } else {
            mainHandler.postDelayed(repeatBeepRunnable, repeatIntervalMs)
        }
    }

    private fun cancelScheduledBeeps() {
        mainHandler.removeCallbacks(repeatBeepRunnable)
        alarmManager.cancel(retryPendingIntent())
    }

    private fun scheduleNextTimeAnnouncement() {
        cancelTimeAnnouncement()
        val delayMs = TimeAnnouncerHelper.nextAnnouncementDelayMs(
            System.currentTimeMillis(),
            timeIntervalMinutes
        )
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        scheduleAlarm(triggerAt, timePendingIntent())
    }

    private fun cancelTimeAnnouncement() {
        alarmManager.cancel(timePendingIntent())
    }

    private fun scheduleTimer(minutes: Int) {
        mainHandler.removeCallbacks(stopIfIdleRunnable)
        cancelTimer()
        val delayMs = minutes * 60_000L
        activeTimerMinutes = minutes
        activeTimerEndEpochMs = System.currentTimeMillis() + delayMs
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(PREF_TIMER_MINUTES, activeTimerMinutes)
            .putLong(PREF_TIMER_END_EPOCH_MS, activeTimerEndEpochMs)
            .apply()

        scheduleAlarm(
            SystemClock.elapsedRealtime() + delayMs,
            timerPendingIntent()
        )
    }

    private fun scheduleAlarm(triggerAtElapsed: Long, pendingIntent: PendingIntent) {
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsed,
                pendingIntent
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsed,
                pendingIntent
            )
        }
    }

    private fun cancelTimer() {
        alarmManager.cancel(timerPendingIntent())
        activeTimerMinutes = 0
        activeTimerEndEpochMs = 0L
        clearTimerPref()
    }

    private fun clearTimerPref() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(PREF_TIMER_MINUTES)
            .remove(PREF_TIMER_END_EPOCH_MS)
            .apply()
    }

    private fun timerPendingIntent(): PendingIntent {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = ACTION_TIMER_FIRED
        }
        return PendingIntent.getService(
            this,
            TIMER_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun retryPendingIntent(): PendingIntent {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = ACTION_RETRY_BEEP
        }
        return PendingIntent.getService(
            this,
            RETRY_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun timePendingIntent(): PendingIntent {
        val intent = Intent(this, SignalMonitorService::class.java).apply {
            action = ACTION_ANNOUNCE_TIME
        }
        return PendingIntent.getService(
            this,
            TIME_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun registerSystemStateReceiver() {
        if (!systemStateReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                systemStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            systemStateReceiverRegistered = true
        }
    }

    private fun unregisterSystemStateReceiver() {
        if (systemStateReceiverRegistered) {
            unregisterReceiver(systemStateReceiver)
            systemStateReceiverRegistered = false
        }
    }

    private fun unregisterCallbacks() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = telephonyCallback as? TelephonyCallback
            if (callback != null) {
                telephonyManager.unregisterTelephonyCallback(callback)
            }
            telephonyCallback = null
        } else {
            @Suppress("DEPRECATION")
            val listener = legacyPhoneStateListener
            if (listener != null) {
                @Suppress("DEPRECATION")
                telephonyManager.listen(listener, PhoneStateListener.LISTEN_NONE)
            }
            legacyPhoneStateListener = null
        }
    }

    private fun stopSignalMonitoringOnly() {
        cancelScheduledBeeps()
        unregisterSystemStateReceiver()
        unregisterCallbacks()
        wasNoSignal = false
    }

    private fun stopAllMonitoring() {
        isSignalMonitoringActive = false
        isTimeAnnouncerEnabled = false
        mainHandler.removeCallbacks(stopIfIdleRunnable)
        stopSignalMonitoringOnly()
        cancelTimeAnnouncement()
        cancelTimer()
        SignalMonitorState.update(SignalSnapshot(isMonitoring = false, statusLabel = "Stopped"))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Signal Monitor",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Monitors cellular signal and announces time"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SignalMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NoSignalBeep Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(openAppIntent)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    override fun onDestroy() {
        stopAllMonitoring()
        beepPlayer.release()
        timeSpeaker.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.utility.nosignalbeep.ACTION_START"
        const val ACTION_STOP = "com.utility.nosignalbeep.ACTION_STOP"
        const val ACTION_SYNC_CONFIG = "com.utility.nosignalbeep.ACTION_SYNC_CONFIG"
        const val ACTION_UPDATE_INTERVAL = "com.utility.nosignalbeep.ACTION_UPDATE_INTERVAL"
        const val ACTION_RETRY_BEEP = "com.utility.nosignalbeep.ACTION_RETRY_BEEP"
        const val ACTION_ANNOUNCE_TIME = "com.utility.nosignalbeep.ACTION_ANNOUNCE_TIME"
        const val ACTION_SET_TIMER = "com.utility.nosignalbeep.ACTION_SET_TIMER"
        const val ACTION_CANCEL_TIMER = "com.utility.nosignalbeep.ACTION_CANCEL_TIMER"
        const val ACTION_TIMER_FIRED = "com.utility.nosignalbeep.ACTION_TIMER_FIRED"
        const val EXTRA_REPEAT_INTERVAL_MS = "extra_repeat_interval_ms"
        const val EXTRA_TIMER_MINUTES = "extra_timer_minutes"
        const val DEFAULT_REPEAT_INTERVAL_MS = 10L * 60L * 1000L
        const val DEFAULT_TIME_INTERVAL_MINUTES = 30

        const val PREFS_NAME = "no_signal_beep_prefs"
        const val PREF_SIGNAL_ENABLED = "pref_signal_enabled"
        const val PREF_REPEAT_INTERVAL_MS = "pref_repeat_interval_ms"
        const val PREF_TIME_ENABLED = "pref_time_enabled"
        const val PREF_TIME_INTERVAL_MINUTES = "pref_time_interval_minutes"
        const val PREF_TIMER_MINUTES = "pref_timer_minutes"
        const val PREF_TIMER_END_EPOCH_MS = "pref_timer_end_epoch_ms"

        private const val ALARM_THRESHOLD_MS = 60_000L
        private const val RETRY_REQUEST_CODE = 2002
        private const val TIME_REQUEST_CODE = 2003
        private const val TIMER_REQUEST_CODE = 2004
        private const val CHANNEL_ID = "signal_monitor_channel"
        private const val NOTIFICATION_ID = 1001

        fun setSignalEnabledPref(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_SIGNAL_ENABLED, enabled)
                .apply()
        }

        fun setTimeEnabledPref(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_TIME_ENABLED, enabled)
                .apply()
        }
    }
}
