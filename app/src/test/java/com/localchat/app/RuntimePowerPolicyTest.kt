package com.localchat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePowerPolicyTest {
    @Test
    fun networkProbesPauseOnlyDuringDeviceIdle() {
        assertTrue(RuntimePowerPolicy.shouldProbeNetwork(deviceIdle = false))
        assertFalse(RuntimePowerPolicy.shouldProbeNetwork(deviceIdle = true))
    }

    @Test
    fun generationLocksAreNotHeldDuringDoze() {
        assertTrue(RuntimePowerPolicy.shouldHoldGenerationLocks(true, false))
        assertFalse(RuntimePowerPolicy.shouldHoldGenerationLocks(true, true))
        assertFalse(RuntimePowerPolicy.shouldHoldGenerationLocks(false, false))
    }

    @Test
    fun reconnectRequiresEveryPrerequisiteAndNoPendingUserAction() {
        val base = RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            disconnected = true,
            busy = false,
            finalizingTurn = false,
            testing = false,
            requiresUserAction = false,
            deviceIdle = false,
            networkAvailable = true,
            serverUrl = "http://192.168.1.20:11434"
        )
        assertTrue(base)

        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, true, false, false, false, false, true, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, true, false, false, false, true, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, false, true, false, false, true, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, false, false, true, false, true, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, false, false, false, true, true, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, false, false, false, false, false, "http://192.168.1.20"
        ))
        assertFalse(RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
            true, false, false, false, false, false, true, ""
        ))
    }
}
