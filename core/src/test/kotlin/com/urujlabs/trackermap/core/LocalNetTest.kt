package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.intel.LocalNet
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.net.IpAddr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetTest {
    private fun ip(s: String) = IpAddr.parse(s)!!

    @Test fun mdnsOnItsAddressAndPortStaysOnTheNetwork() {
        val i = LocalNet.of(ip("224.0.0.251"), 5353)!!
        assertEquals(LocalNet.Reach.LINK, i.reach)
        assertEquals("mDNS", i.protocol)
        assertTrue(i.line.contains("routers don't pass it on"))
    }

    @Test fun ssdpIsLocalDiscoveryNotPromisedToStayOnOneNetwork() {
        val i = LocalNet.of(ip("239.255.255.250"), 1900)!!
        assertEquals(LocalNet.Reach.SITE, i.reach)
        assertEquals("SSDP", i.protocol)
        assertFalse(i.line.contains("routers don't pass it on"))
    }

    @Test fun aProtocolIsNamedOnlyForItsOwnPort() {
        val i = LocalNet.of(ip("239.255.255.250"), 4444)!!
        assertNull(i.protocol)
        assertEquals("multicast", LocalNet.shortName("239.255.255.250", 4444))
        assertEquals("SSDP discovery", LocalNet.shortName("239.255.255.250", 1900))
    }

    @Test fun ipv6AndBroadcast() {
        assertEquals(LocalNet.Reach.LINK, LocalNet.of(ip("ff02::fb"), 5353)!!.reach)
        assertEquals(LocalNet.Reach.SITE, LocalNet.of(ip("ff05::c"), 1900)!!.reach)
        assertEquals(LocalNet.Reach.LINK, LocalNet.of(ip("255.255.255.255"), 67)!!.reach)
        assertEquals("broadcast", LocalNet.shortName("255.255.255.255", 9))
    }

    @Test fun ordinaryAddressesAreLeftAlone() {
        for (a in listOf("8.8.8.8", "192.168.1.1", "10.0.0.1", "223.255.255.255", "2001:4860:4860::8888", "fe80::1")) {
            assertNull(a, LocalNet.of(ip(a), 443))
        }
        val f = flow("142.250.1.1", "Google", "IN")
        assertSame(f, LocalNet.label(f))
    }

    @Test fun labelTakesOffCompanyCountryAndTracker() {
        val f = LocalNet.label(flow("224.0.0.251", "Unknown", null).copy(isTracker = true, companyId = "x"))
        assertEquals(LocalNet.OWNER, f.owner)
        assertTrue(f.isLocalNetwork)
        assertFalse(f.isTracker)
        assertNull(f.companyId)
        assertNull(f.countryCode)
    }

    private fun flow(ip: String, owner: String, cc: String?) = Flow(
        id = 0, uid = 1, packageName = "a.b", startMs = 1, endMs = 1, host = null, ip = ip, port = 5353, protocol = 17,
        countryCode = cc, asn = 0, owner = owner, companyId = null, category = null, isTracker = false,
        bytesUp = 45, bytesDown = 0, screenOn = true, net = NetType.WIFI, blocked = false,
    )
}
