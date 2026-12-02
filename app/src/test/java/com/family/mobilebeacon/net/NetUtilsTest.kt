package com.family.mobilebeacon.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class NetUtilsTest {
    private fun net(ip: String, prefix: Int) =
        LocalNet("wlan0", InetAddress.getByName(ip) as Inet4Address, prefix, null, LocalNet.Kind.WIFI)

    @Test fun sweepCoversWholeSlash24ExceptSelfNetworkAndBroadcast() {
        val targets = NetUtils.sweepAddresses(listOf(net("192.168.1.4", 24))).map { it.hostAddress }
        assertEquals(253, targets.size)
        assertTrue("192.168.1.1" in targets)
        assertTrue("192.168.1.254" in targets)
        assertFalse("192.168.1.4" in targets)
        assertFalse("192.168.1.0" in targets)
        assertFalse("192.168.1.255" in targets)
    }

    @Test fun hotspotSubnetIsSwept() {
        val targets = NetUtils.sweepAddresses(listOf(net("10.42.0.1", 24))).map { it.hostAddress }
        assertTrue("10.42.0.104" in targets)
        assertEquals(253, targets.size)
    }

    @Test fun hugeNetworksAreSkipped() {
        assertTrue(NetUtils.sweepAddresses(listOf(net("10.0.0.5", 8))).isEmpty())
    }

    @Test fun overlappingNetworksAreDeduplicated() {
        val targets = NetUtils.sweepAddresses(listOf(net("192.168.1.4", 24), net("192.168.1.9", 24)))
        assertEquals(254, targets.size) // .1-.254, both own addresses covered by the other net
    }
}
