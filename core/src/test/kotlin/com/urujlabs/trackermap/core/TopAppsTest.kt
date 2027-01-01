package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.insight.TopApps
import com.urujlabs.trackermap.core.intel.LocalNet
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopAppsTest {
    private var id = 0L
    private fun f(pkg: String?, owner: String, tracker: Boolean = false, bytes: Long = 100, blocked: Boolean = false, category: String? = null) =
        Flow(++id, 10_000, pkg, 0, 1, "h$id.example", "203.0.113.${id % 250}", 443, 6, "US", 0, owner, null, category,
            tracker, bytes / 2, bytes - bytes / 2, true, NetType.WIFI, blocked)

    @Test fun ranksByTrackerConnectionsThenData() {
        val flows = listOf(
            f("big.data", "Netflix", bytes = 50_000_000),
            f("few.trackers", "Google", tracker = true), f("few.trackers", "Google"),
            f("many.trackers", "Meta", tracker = true), f("many.trackers", "Google", tracker = true), f("many.trackers", "AppsFlyer", tracker = true),
            f("small.data", "Example", bytes = 10),
        )
        val r = TopApps.rank(flows)
        assertEquals(listOf("many.trackers", "few.trackers", "big.data", "small.data"), r.map { it.packageName })
        assertEquals(3, r[0].trackers); assertEquals(3, r[0].companies); assertEquals(3, r[0].connections)
        assertEquals(1, r[1].trackers); assertEquals(1, r[1].companies)
        assertEquals(50_000_000L, r[2].bytes); assertEquals(0, r[2].trackers)
    }

    @Test fun countsLikePulse() {
        // Blocked tracker connections still count as tracker connections, as on Pulse, but their company never got data.
        // The local network is never a tracker or a company; connections with no app have no row.
        val flows = listOf(
            f("app", "Meta", tracker = true, blocked = true),
            f("app", "Google", tracker = true),
            f("app", LocalNet.OWNER, category = LocalNet.CATEGORY),
            f("app", ""),
            f(null, "Meta", tracker = true),
        )
        val r = TopApps.rank(flows)
        assertEquals(1, r.size)
        assertEquals(2, r[0].trackers); assertEquals(1, r[0].blockedTrackers)
        assertEquals("only Google got data", 1, r[0].companies)
        assertEquals(4, r[0].connections)
    }

    @Test fun emptyDayHasNoRows() {
        assertTrue(TopApps.rank(emptyList()).isEmpty())
    }
}
