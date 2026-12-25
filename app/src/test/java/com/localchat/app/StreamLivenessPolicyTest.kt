package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamLivenessPolicyTest {
    @Test
    fun allowsLongInitialModelThinkingPeriodBeforeProbing() {
        assertFalse(StreamLivenessPolicy.shouldProbe(0))
        assertFalse(StreamLivenessPolicy.shouldProbe(60_000))
        assertFalse(StreamLivenessPolicy.shouldProbe(119_999))
        assertTrue(StreamLivenessPolicy.shouldProbe(120_000))
    }

    @Test
    fun powerRestrictionPauseClearsPriorProbeFailures() {
        assertEquals(0, StreamLivenessPolicy.nextConsecutiveFailures(
            currentFailures = 2,
            probeSucceeded = false,
            pausedForPower = true
        ))
    }

    @Test
    fun failedProbesAccumulateAndSuccessfulProbeResetsTheStreak() {
        assertEquals(1, StreamLivenessPolicy.nextConsecutiveFailures(0, probeSucceeded = false))
        assertEquals(3, StreamLivenessPolicy.nextConsecutiveFailures(2, probeSucceeded = false))
        assertEquals(0, StreamLivenessPolicy.nextConsecutiveFailures(2, probeSucceeded = true))
    }

    @Test
    fun requiresThreeFailedHealthProbesBeforeDeclaringConnectionLost() {
        assertFalse(StreamLivenessPolicy.shouldDeclareDisconnected(0))
        assertFalse(StreamLivenessPolicy.shouldDeclareDisconnected(1))
        assertFalse(StreamLivenessPolicy.shouldDeclareDisconnected(2))
        assertTrue(StreamLivenessPolicy.shouldDeclareDisconnected(3))
        assertTrue(StreamLivenessPolicy.shouldDeclareDisconnected(4))
    }
}
