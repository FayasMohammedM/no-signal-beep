package com.utility.nosignalbeep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = context.getSharedPreferences(SignalMonitorService.PREFS_NAME, Context.MODE_PRIVATE)
        val signalEnabled = prefs.getBoolean(SignalMonitorService.PREF_SIGNAL_ENABLED, false)
        val timeEnabled = prefs.getBoolean(SignalMonitorService.PREF_TIME_ENABLED, false)

        if (signalEnabled || timeEnabled) {
            val serviceIntent = Intent(context, SignalMonitorService::class.java).apply {
                action = SignalMonitorService.ACTION_SYNC_CONFIG
            }
            ContextCompat.startForegroundService(context, serviceIntent)
        }
    }
}
