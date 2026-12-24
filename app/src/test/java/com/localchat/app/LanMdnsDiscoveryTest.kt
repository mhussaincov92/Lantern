package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanMdnsDiscoveryTest {
    @Test
    fun formatsIpv4ServiceAddress() {
        assertEquals(
            "http://192.168.1.20:1234/v1",
            LanMdnsDiscovery.serviceUrl("192.168.1.20", 1234)
        )
    }

    @Test
    fun bracketsIpv6ServiceAddress() {
        assertEquals(
            "http://[fe80::1234]:1234/v1",
            LanMdnsDiscovery.serviceUrl("fe80::1234", 1234)
        )
    }

    @Test
    fun rejectsInvalidServiceAddressOrPort() {
        assertNull(LanMdnsDiscovery.serviceUrl("", 1234))
        assertNull(LanMdnsDiscovery.serviceUrl("192.168.1.20", 0))
        assertNull(LanMdnsDiscovery.serviceUrl("192.168.1.20", 65536))
    }
}
