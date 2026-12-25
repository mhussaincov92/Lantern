package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanIpv4SubnetTest {
    @Test
    fun slash24UsesTheActualNetworkAndExcludesNetworkBroadcastAndLocalAddress() {
        val range = requireNotNull(LanIpv4Subnet.hosts("192.168.1.10", 24))

        assertEquals(253, range.hosts.size)
        assertEquals(253L, range.availableHostCount)
        assertFalse(range.truncated)
        assertFalse(range.hosts.contains("192.168.1.0"))
        assertFalse(range.hosts.contains("192.168.1.255"))
        assertFalse(range.hosts.contains("192.168.1.10"))
        assertTrue(range.hosts.contains("192.168.1.254"))
    }

    @Test
    fun slash23IncludesHostsAcrossBothThirdOctets() {
        val range = requireNotNull(LanIpv4Subnet.hosts("192.168.1.10", 23))

        assertEquals(509, range.hosts.size)
        assertTrue(range.hosts.contains("192.168.0.200"))
        assertTrue(range.hosts.contains("192.168.1.200"))
        assertFalse(range.hosts.contains("192.168.2.10"))
    }

    @Test
    fun slash31IncludesTheOtherPointToPointEndpoint() {
        val range = requireNotNull(LanIpv4Subnet.hosts("192.0.2.0", 31))

        assertEquals(listOf("192.0.2.1"), range.hosts)
    }

    @Test
    fun slash32HasNoOtherHostToScan() {
        val range = requireNotNull(LanIpv4Subnet.hosts("192.0.2.8", 32))

        assertTrue(range.hosts.isEmpty())
    }

    @Test
    fun largeSubnetsAreCappedToAWindowAroundTheDeviceAddress() {
        val range = requireNotNull(LanIpv4Subnet.hosts("10.20.130.40", 16))

        assertEquals(LanIpv4Subnet.DEFAULT_MAX_HOSTS, range.hosts.size)
        assertTrue(range.truncated)
        assertTrue(range.hosts.all { it.startsWith("10.20.") })
        assertFalse(range.hosts.contains("10.20.130.40"))
    }

    @Test
    fun invalidAddressPrefixOrLimitIsRejected() {
        assertNull(LanIpv4Subnet.hosts("not-an-ip", 24))
        assertNull(LanIpv4Subnet.hosts("192.168.1.10", 33))
        assertNull(LanIpv4Subnet.hosts("192.168.1.10", 24, 0))
    }
}
