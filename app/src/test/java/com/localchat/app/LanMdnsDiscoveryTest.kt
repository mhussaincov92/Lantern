package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanMdnsDiscoveryTest {
    @Test
    fun requestsMulticastLockOnAndroidTwelveAndEarlier() {
        assertEquals(true, LanMdnsDiscovery.requiresMulticastLock(32, 0))
        assertEquals(true, LanMdnsDiscovery.requiresMulticastLock(30, 0))
    }

    @Test
    fun requestsMulticastLockOnAndroidThirteenBeforeTExtensionSeven() {
        assertEquals(true, LanMdnsDiscovery.requiresMulticastLock(33, 0))
        assertEquals(true, LanMdnsDiscovery.requiresMulticastLock(33, 6))
    }

    @Test
    fun doesNotRequestMulticastLockOnAndroidThirteenTExtensionSevenOrLater() {
        assertEquals(false, LanMdnsDiscovery.requiresMulticastLock(33, 7))
        assertEquals(false, LanMdnsDiscovery.requiresMulticastLock(34, 0))
        assertEquals(false, LanMdnsDiscovery.requiresMulticastLock(35, 0))
    }

    @Test
    fun formatsIpv4ServiceAddress() {
        assertEquals(
            "http://192.168.1.20:1234",
            LanMdnsDiscovery.serviceUrl("192.168.1.20", 1234)
        )
    }

    @Test
    fun returnsServerRootWithoutEmbeddingAnApiVersionPath() {
        assertEquals(
            "http://192.168.1.20:1234",
            LanMdnsDiscovery.serviceUrl("192.168.1.20", 1234)
        )
        assertEquals(
            "http://[fd00::1234]:1234",
            LanMdnsDiscovery.serviceUrl("fd00::1234", 1234)
        )
    }

    @Test
    fun bracketsUnscopedIpv6ServiceAddress() {
        assertEquals(
            "http://[fd00::1234]:1234",
            LanMdnsDiscovery.serviceUrl("fd00::1234", 1234)
        )
    }

    @Test
    fun skipsScopedAndLinkLocalIpv6WhenSelectingServiceAddress() {
        assertEquals(
            "http://192.168.1.20:1234",
            LanMdnsDiscovery.serviceUrl(
                listOf("fe80::1234%wlan0", "fe80::5678", "192.168.1.20"),
                1234
            )
        )
    }

    @Test
    fun rejectsScopedOrUnscopedLinkLocalIpv6WithoutUsableFallback() {
        assertNull(LanMdnsDiscovery.serviceUrl("fe80::1234%wlan0", 1234))
        assertNull(LanMdnsDiscovery.serviceUrl("fe80::1234", 1234))
    }

    @Test
    fun rejectsNonLiteralHostsFromResolvedAddressList() {
        assertNull(LanMdnsDiscovery.serviceUrl("lm-studio.local", 1234))
        assertNull(LanMdnsDiscovery.serviceUrl("192.168.001.20", 1234))
    }

    @Test
    fun rejectsInvalidServicePortAndEmptyAddressList() {
        assertNull(LanMdnsDiscovery.serviceUrl("", 1234))
        assertNull(LanMdnsDiscovery.serviceUrl(emptyList(), 1234))
        assertNull(LanMdnsDiscovery.serviceUrl("192.168.1.20", 0))
        assertNull(LanMdnsDiscovery.serviceUrl("192.168.1.20", 65536))
    }
}
