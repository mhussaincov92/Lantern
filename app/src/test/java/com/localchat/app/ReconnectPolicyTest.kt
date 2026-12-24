package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    @Test
    fun retryDelayUsesCappedExponentialBackoff() {
        assertEquals(0L, ReconnectPolicy.delayAfterFailureMs(0))
        assertEquals(5_000L, ReconnectPolicy.delayAfterFailureMs(1))
        assertEquals(10_000L, ReconnectPolicy.delayAfterFailureMs(2))
        assertEquals(20_000L, ReconnectPolicy.delayAfterFailureMs(3))
        assertEquals(30_000L, ReconnectPolicy.delayAfterFailureMs(4))
        assertEquals(60_000L, ReconnectPolicy.delayAfterFailureMs(5))
        assertEquals(120_000L, ReconnectPolicy.delayAfterFailureMs(6))
        assertEquals(120_000L, ReconnectPolicy.delayAfterFailureMs(20))
    }

    @Test
    fun subnetDiscoveryWaitsUntilRepeatedFailureAndTwoMinutesBetweenScans() {
        assertFalse(ReconnectPolicy.shouldRunSubnetDiscovery(5, 120_000L))
        assertFalse(ReconnectPolicy.shouldRunSubnetDiscovery(6, 119_999L))
        assertTrue(ReconnectPolicy.shouldRunSubnetDiscovery(6, 120_000L))
        assertTrue(ReconnectPolicy.shouldRunSubnetDiscovery(10, 500_000L))
    }

    @Test
    fun discoveredEndpointNeverReplacesDifferentConfiguredHostAutomatically() {
        assertFalse(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434",
                "http://192.168.1.30:11434"
            )
        )
        assertFalse(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434",
                "http://192.168.1.20:1234"
            )
        )
        assertTrue(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434/",
                "http://192.168.1.20:11434"
            )
        )
    }
}
