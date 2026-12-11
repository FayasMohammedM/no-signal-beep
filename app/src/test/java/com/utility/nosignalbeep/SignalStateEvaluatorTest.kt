package com.utility.nosignalbeep

import android.telephony.ServiceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalStateEvaluatorTest {

    @Test
    fun inServiceWithPositiveBarsIsConnected() {
        assertFalse(SignalStateEvaluator.isNoSignal(ServiceState.STATE_IN_SERVICE, 2))
    }

    @Test
    fun inServiceWithUnknownLevelIsNotNoSignal() {
        assertFalse(
            SignalStateEvaluator.isNoSignal(
                ServiceState.STATE_IN_SERVICE,
                SignalSnapshot.UNKNOWN_LEVEL
            )
        )
    }

    @Test
    fun inServiceWithZeroBarsIsStillConnected() {
        assertFalse(SignalStateEvaluator.isNoSignal(ServiceState.STATE_IN_SERVICE, 0))
    }

    @Test
    fun outOfServiceIsNoSignal() {
        assertTrue(SignalStateEvaluator.isNoSignal(ServiceState.STATE_OUT_OF_SERVICE, 3))
    }

    @Test
    fun emergencyOnlyIsNoSignal() {
        assertTrue(SignalStateEvaluator.isNoSignal(ServiceState.STATE_EMERGENCY_ONLY, 1))
    }

    @Test
    fun powerOffIsNoSignal() {
        assertTrue(SignalStateEvaluator.isNoSignal(ServiceState.STATE_POWER_OFF, -1))
    }

    @Test
    fun airplaneModeSuppressesNoSignalBeep() {
        assertFalse(
            SignalStateEvaluator.isNoSignal(
                serviceState = ServiceState.STATE_POWER_OFF,
                signalLevel = 0,
                isAirplaneMode = true
            )
        )
        assertFalse(
            SignalStateEvaluator.isNoSignal(
                serviceState = ServiceState.STATE_OUT_OF_SERVICE,
                signalLevel = 0,
                isAirplaneMode = true
            )
        )
    }

    @Test
    fun silentOrDndSuppressesNoSignalBeep() {
        assertFalse(
            SignalStateEvaluator.isNoSignal(
                serviceState = ServiceState.STATE_OUT_OF_SERVICE,
                signalLevel = 0,
                isAirplaneMode = false,
                isSilentOrDnd = true
            )
        )
        assertFalse(
            SignalStateEvaluator.isNoSignal(
                serviceState = ServiceState.STATE_IN_SERVICE,
                signalLevel = 0,
                isAirplaneMode = false,
                isSilentOrDnd = true
            )
        )
    }
}
