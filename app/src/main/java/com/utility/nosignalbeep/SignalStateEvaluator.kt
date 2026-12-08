package com.utility.nosignalbeep

import android.telephony.ServiceState

data class SignalSnapshot(
    val isMonitoring: Boolean = false,
    val serviceState: Int = ServiceState.STATE_IN_SERVICE,
    val signalLevel: Int = UNKNOWN_LEVEL,
    val isAirplaneMode: Boolean = false,
    val isSilentOrDnd: Boolean = false,
    val isNoSignal: Boolean = false,
    val isTimeAnnouncerEnabled: Boolean = false,
    val timeIntervalMinutes: Int = 30,
    val activeTimerMinutes: Int = 0,
    val timerEndEpochMs: Long = 0L,
    val statusLabel: String = "Idle"
) {
    companion object {
        const val UNKNOWN_LEVEL = -1
    }
}

object SignalStateEvaluator {
    fun isNoSignal(
        serviceState: Int,
        signalLevel: Int,
        isAirplaneMode: Boolean = false,
        isSilentOrDnd: Boolean = false
    ): Boolean {
        if (isAirplaneMode || isSilentOrDnd) {
            return false
        }
        if (serviceState != ServiceState.STATE_IN_SERVICE) {
            return true
        }
        return signalLevel == 0
    }

    fun formatStatusLabel(
        serviceState: Int,
        signalLevel: Int,
        isAirplaneMode: Boolean = false,
        isSilentOrDnd: Boolean = false
    ): String {
        if (isAirplaneMode) {
            return "Airplane Mode On (Paused)"
        }
        if (isSilentOrDnd) {
            return "Silent / DND On (Paused)"
        }
        return when (serviceState) {
            ServiceState.STATE_OUT_OF_SERVICE -> "Out of Service (No Signal)"
            ServiceState.STATE_EMERGENCY_ONLY -> "Emergency Calls Only (No Signal)"
            ServiceState.STATE_POWER_OFF -> "Cellular Radio Off (No Signal)"
            ServiceState.STATE_IN_SERVICE -> {
                if (signalLevel == 0) {
                    "No Signal (0/4 bars)"
                } else if (signalLevel > 0) {
                    "Signal Connected ($signalLevel/4 bars)"
                } else {
                    "Signal Connected"
                }
            }
            else -> "Unknown State"
        }
    }
}
