package com.utility.nosignalbeep

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    private val beepPlayer = BeepPlayer()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentServiceState: Int = ServiceState.STATE_IN_SERVICE
    private var currentSignalLevel: Int = SignalSnapshot.UNKNOWN_LEVEL
    private var wasNoSignal: Boolean = false
    private var repeatIntervalMs: Long = DEFAULT_REPEAT_INTERVAL_MS

    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null

    private val repeatBeepRunnable = object : Runnable {
        override fun run() {
            if (SignalStateEvaluator.isNoSignal(currentServiceState, currentSignalLevel)) {
                beepPlayer.playBeep()
                if (repeatIntervalMs > 0L) {
                    mainHandler.postDelayed(this, repeatIntervalMs)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_INTERVAL -> {
                repeatIntervalMs = intent.getLongExtra(EXTRA_REPEAT_INTERVAL_MS, DEFAULT_REPEAT_INTERVAL_MS)
                rescheduleBeepIfNeeded()
                return START_STICKY
            }
            else -> {
                repeatIntervalMs = intent?.getLongExtra(EXTRA_REPEAT_INTERVAL_MS, DEFAULT_REPEAT_INTERVAL_MS)
                    ?: DEFAULT_REPEAT_INTERVAL_MS
                startForegroundWithNotification("Monitoring cellular signal...")
                startMonitoring()
                return START_STICKY
            }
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

    private fun startMonitoring() {
        val hasPhonePerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPhonePerm) {
            SignalMonitorState.update(
                SignalSnapshot(
                    isMonitoring = false,
                    statusLabel = "Missing Phone State permission"
                )
            )
            stopSelf()
            return
        }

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

        // Seed initial state from TelephonyManager if available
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
                // Wait for TelephonyCallback / PhoneStateListener updates
            }
        }
    }

    private fun handleSignalUpdate(serviceState: Int, signalLevel: Int) {
        currentServiceState = serviceState
        currentSignalLevel = signalLevel

        val isNoSignal = SignalStateEvaluator.isNoSignal(serviceState, signalLevel)
        val label = SignalStateEvaluator.formatStatusLabel(serviceState, signalLevel)

        SignalMonitorState.update(
            SignalSnapshot(
                isMonitoring = true,
                serviceState = serviceState,
                signalLevel = signalLevel,
                isNoSignal = isNoSignal,
                statusLabel = label
            )
        )

        updateNotification(label)

        if (isNoSignal && !wasNoSignal) {
            wasNoSignal = true
            beepPlayer.playBeep()
            rescheduleBeepIfNeeded()
        } else if (!isNoSignal && wasNoSignal) {
            wasNoSignal = false
            mainHandler.removeCallbacks(repeatBeepRunnable)
        }
    }

    private fun rescheduleBeepIfNeeded() {
        mainHandler.removeCallbacks(repeatBeepRunnable)
        if (wasNoSignal && repeatIntervalMs > 0L) {
            mainHandler.postDelayed(repeatBeepRunnable, repeatIntervalMs)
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

    private fun stopMonitoring() {
        mainHandler.removeCallbacks(repeatBeepRunnable)
        unregisterCallbacks()
        wasNoSignal = false
        SignalMonitorState.update(SignalSnapshot(isMonitoring = false, statusLabel = "Stopped"))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Signal Monitor",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Monitors cellular signal and beeps when signal is lost"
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
        stopMonitoring()
        beepPlayer.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.utility.nosignalbeep.ACTION_START"
        const val ACTION_STOP = "com.utility.nosignalbeep.ACTION_STOP"
        const val ACTION_UPDATE_INTERVAL = "com.utility.nosignalbeep.ACTION_UPDATE_INTERVAL"
        const val EXTRA_REPEAT_INTERVAL_MS = "extra_repeat_interval_ms"
        const val DEFAULT_REPEAT_INTERVAL_MS = 5000L

        private const val CHANNEL_ID = "signal_monitor_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
