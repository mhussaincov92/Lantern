package com.localchat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePowerPolicyTest {
    @Test
    fun lowPowerStandbyBlocksOnlyWhenEnabledNonInteractiveAndNotExempt() {
        assertFalse(RuntimePowerPolicy.isLowPowerStandbyBlocking(32, true, false))
        assertFalse(RuntimePowerPolicy.isLowPowerStandbyBlocking(35, false, false))
        assertFalse(RuntimePowerPolicy.isLowPowerStandbyBlocking(35, true, true))
        assertFalse(RuntimePowerPolicy.isLowPowerStandbyBlocking(35, true, false, exempt = true))
        assertTrue(RuntimePowerPolicy.isLowPowerStandbyBlocking(33, true, false))
        assertTrue(RuntimePowerPolicy.isLowPowerStandbyBlocking(35, true, false))
    }

    @Test
    fun networkProbesPauseDuringDozeOrLowPowerStandby() {
        assertTrue(RuntimePowerPolicy.shouldProbeNetwork(deviceIdle = false))
        assertFalse(RuntimePowerPolicy.shouldProbeNetwork(deviceIdle = true))
        assertFalse(RuntimePowerPolicy.shouldProbeNetwork(deviceIdle = false, lowPowerStandbyRestricted = true))
    }

    @Test
    fun generationLocksAreNotHeldDuringDozeOrLowPowerStandby() {
        assertTrue(RuntimePowerPolicy.shouldHoldGenerationLocks(true, false))
        assertFalse(RuntimePowerPolicy.shouldHoldGenerationLocks(true, true))
        assertFalse(RuntimePowerPolicy.shouldHoldGenerationLocks(true, false, lowPowerStandbyRestricted = true))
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
        assertFalse(
            "Automatic reconnect must pause while Low Power Standby restricts the app.",
            RuntimePowerPolicy.shouldAttemptAutomaticReconnect(
                disconnected = true,
                busy = false,
                finalizingTurn = false,
                testing = false,
                requiresUserAction = false,
                deviceIdle = false,
                networkAvailable = true,
                serverUrl = "http://192.168.1.20:11434",
                lowPowerStandbyRestricted = true
            )
        )
    }
}
