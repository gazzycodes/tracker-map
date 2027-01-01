package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.intel.Domains
import com.urujlabs.trackermap.core.intel.FirstParty
import com.urujlabs.trackermap.core.intel.Intel
import com.urujlabs.trackermap.core.net.IpAddr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Runs against the real generated data in app/src/main/assets/intel. */
class IntelTest {
    companion object {
        lateinit var intel: Intel

        @BeforeClass @JvmStatic
        fun load() {
            val dir = listOf("app/src/main/assets/intel", "../app/src/main/assets/intel", "../../app/src/main/assets/intel")
                .map { File(it) }.firstOrNull { File(it, "trackers.tsv").exists() }
            assumeTrue("intel assets not built", dir != null)
            intel = Intel.loadDir(dir!!)
        }
    }

    @Test fun trackersMatchSubdomains() {
        val t = intel.trackers.match("app-measurement.com") ?: intel.trackers.match("firebase-settings.crashlytics.com")
        assertNotNull(t)
        val dc = intel.trackers.match("x.y.doubleclick.net")
        assertNotNull(dc)
        assertEquals("Google", dc!!.company.name)
        assertTrue(dc.isTracking)
        assertNull(intel.trackers.match("example.org"))
        assertNull(intel.trackers.match("net"))
        assertTrue(intel.trackers.domainCount > 4000)
    }

    @Test fun countriesAndOwners() {
        val google = IpAddr.parse("8.8.8.8")!!
        assertEquals("US", intel.ipIntel.country(google))
        assertEquals(15169, intel.ipIntel.asn(google))
        assertEquals("Google", intel.ipIntel.networkOwner(15169))
        val cf = IpAddr.parse("1.1.1.1")!!
        assertEquals(13335, intel.ipIntel.asn(cf))
        assertNull(intel.ipIntel.country(IpAddr.parse("192.168.1.10")!!))
        val v6 = IpAddr.parse("2001:4860:4860::8888")!!
        assertEquals("US", intel.ipIntel.country(v6))
        assertEquals(15169, intel.ipIntel.asn(v6))
        assertEquals("India", intel.countries.name("IN"))
        assertEquals("🇮🇳", intel.countries["IN"]!!.flag)
        assertTrue(intel.land.size > 2000)
    }

    @Test fun describeCombinesEverything() {
        val d = intel.describe("googleads.g.doubleclick.net", IpAddr.parse("142.250.183.2"))
        assertTrue(d.isTracker)
        assertEquals("Google", d.owner)
        assertEquals("advertising", d.category)
        val plain = intel.describe("api.whatsapp.net", IpAddr.parse("157.240.1.60"))
        assertTrue(plain.owner, plain.owner.startsWith("Meta") || plain.owner.startsWith("WhatsApp"))
        val unknown = intel.describe(null, IpAddr.parse("8.8.4.4"))
        assertEquals("Google", unknown.owner)
    }

    @Test fun edgeNetworksUseThePhonesCountry() {
        // Google's APNIC block is registered to Australia, but the server answering a phone in
        // India sits in India: the registry country must not be shown for edge networks.
        val googleV6 = IpAddr.parse("2404:6800:4013:813::200e")!!
        val meta = IpAddr.parse("57.144.81.33")!!
        val home = intel.homeCountry
        try {
            intel.homeCountry = "IN"
            val d = intel.describe("www.google.com", googleV6)
            assertTrue(d.edge)
            assertEquals("IN", d.countryCode)
            assertEquals("IN", intel.describe("graph.facebook.com", meta).countryCode)
            intel.homeCountry = null
            assertNull(intel.describe("www.google.com", googleV6).countryCode)
            // Ordinary networks keep their registry country.
            val hetzner = intel.describe(null, IpAddr.parse("88.198.0.1"))
            assertTrue(!hetzner.edge)
            assertEquals("DE", hetzner.countryCode)
        } finally { intel.homeCountry = home }
    }

    @Test fun oneCompanyOneName() {
        // WhatsApp seen by name (whatsapp.net) and by bare address (Private DNS hides the name) is one company.
        val named = intel.describe("media-ccu2-2.cdn.whatsapp.net", IpAddr.parse("57.144.143.32"))
        val bare = intel.describe(null, IpAddr.parse("57.144.81.33"))
        val bareV6 = intel.describe(null, IpAddr.parse("2a03:2880:f31f:120:face:b00c:0:167"))
        assertEquals("meta", named.companyId)
        assertEquals(named.companyId, bare.companyId)
        assertEquals(named.owner, bare.owner)
        assertEquals(named.owner, bareV6.owner)
        assertEquals("Google", intel.describe(null, IpAddr.parse("2404:6800:4013:802::71")).owner)
        // A cloud that hosts other people's servers is not one company.
        assertNull(intel.describe(null, IpAddr.parse("1.1.1.1")).companyId)
    }

    @Test fun aMakersOwnServicesAreNotTrackersForItsApps() {
        val google = intel.describe("www.google.com", IpAddr.parse("142.250.183.2"))
        assertTrue(google.isTracker) // listed as advertising...
        assertFalse(FirstParty.isTracker("com.android.chrome", google)) // ...but Chrome is Google's own app
        assertFalse(FirstParty.isTracker("com.google.android.dialer", google))
        assertFalse(FirstParty.isTracker("com.google.android.gms", google))
        assertTrue(FirstParty.isTracker("com.strava", google)) // for anyone else it is tracking
        assertTrue(FirstParty.isTracker(null, google))
        val fb = intel.describe("graph.facebook.com", null)
        assertFalse(FirstParty.isTracker("com.whatsapp", fb))
        assertFalse(FirstParty.isTracker("com.instagram.android", fb))
        assertTrue(FirstParty.isTracker("com.spotify.music", fb))
        assertTrue(FirstParty.isTracker("com.google.android.youtube", fb)) // Google's app reaching Meta is third party
        assertNull(FirstParty.makerOf("com.googlex.fake"))
    }

    @Test fun stalkerware() {
        val hit = intel.stalkerware.byIp("69.64.74.239")
        assertNotNull(hit)
        assertNotNull(intel.stalkerware.byHost("sub.1ca43.appspot.com"))
        assertTrue(intel.stalkerware.packageCount > 300)
    }

    @Test fun domains() {
        assertEquals("facebook.com", Domains.registrable("a.b.graph.facebook.com"))
        assertEquals("example.co.in", Domains.registrable("api.example.co.in"))
        assertEquals("1.2.3.4", Domains.registrable("1.2.3.4"))
        assertTrue(Domains.isOwnAnalytics("analytics.swiggy.com"))
        assertTrue(Domains.isOwnAnalytics("events-api.example.co.in"))
        assertFalse(Domains.isOwnAnalytics("disc.swiggy.com"))
        assertFalse(Domains.isOwnAnalytics("swiggy.com"))
        assertFalse(Domains.isOwnAnalytics("2600:9000::1"))
        assertFalse(Domains.isOwnAnalytics("catalog.example.com"))
        assertTrue(Domains.randomness("x7f9q2kdzp.xyz") > 0.55)
        assertTrue(Domains.randomness("api.instagram.com") < 0.55)
        assertTrue(Domains.randomness("graph.facebook.com") < 0.55)
        assertTrue(Domains.randomness("www.flipkart.com") < 0.55)
        assertTrue(Domains.randomness("qkxzvbnmtr.top") > 0.55)
        // Real tracker and company domains should almost never look random.
        val names = File(listOf("app/src/main/assets/intel", "../app/src/main/assets/intel", "../../app/src/main/assets/intel")
            .first { File(it, "trackers.tsv").exists() }, "trackers.tsv").readLines()
            .filter { it.startsWith("D\t") }.map { it.split('\t')[1] }
        val flagged = names.filter { Domains.randomness(it) >= 0.55 }
        println("random-looking among ${names.size} real domains: ${flagged.size} e.g. ${flagged.take(15)}")
        assertTrue(flagged.size < names.size * 0.05)
    }
}
