package com.urujlabs.trackermap.vpn

import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.ui.model.Arc
import com.urujlabs.trackermap.ui.model.LiveEvent
import com.urujlabs.trackermap.ui.model.Tone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VpnStatus { OFF, STARTING, ON, NEEDS_PERMISSION, ERROR }

data class Today(
    val dayStartMs: Long = 0,
    val connections: Int = 0,
    val trackers: Int = 0,
    val blocked: Int = 0,
    val companies: Set<String> = emptySet(),
    val countries: Set<String> = emptySet(),
    val apps: Set<String> = emptySet(),
    val bytes: Long = 0,
    /** All mobile data, 5G included. */
    val mobileBytes: Long = 0,
    /** The part of [mobileBytes] used on 5G. */
    val mobile5gBytes: Long = 0,
    /** The part of [mobileBytes] used while roaming. */
    val roamingBytes: Long = 0,
    /** Data over a metered Wi-Fi, such as another phone's hotspot. */
    val hotspotWifiBytes: Long = 0,
) {
    companion object {
        /** Today's counters from the connections saved since [startMs], counted as they are live. */
        fun of(startMs: Long, saved: List<com.urujlabs.trackermap.core.model.Flow>): Today {
            // A connection that never said or sent anything isn't counted.
            val flows = saved.filter { !it.neverUsed }
            return Today(
                dayStartMs = startMs,
                connections = flows.size,
                trackers = flows.count { it.isTracker },
                blocked = flows.count { it.blocked },
                // A blocked connection never reached the company or country.
                companies = flows.filter { !it.blocked && !it.isLocalNetwork }.map { it.owner }.toSet(),
                countries = flows.filter { !it.blocked }.mapNotNull { it.countryCode }.toSet(),
                apps = flows.mapNotNull { it.packageName }.toSet(),
                bytes = flows.sumOf { it.bytes },
                mobileBytes = flows.filter { it.net.isMobile }.sumOf { it.bytes },
                mobile5gBytes = flows.filter { it.net == NetType.MOBILE_5G }.sumOf { it.bytes },
                roamingBytes = flows.filter { it.net == NetType.MOBILE_ROAMING }.sumOf { it.bytes },
                hotspotWifiBytes = flows.filter { it.net == NetType.WIFI_METERED }.sumOf { it.bytes },
            )
        }
    }
}

data class LiveSnapshot(
    val status: VpnStatus = VpnStatus.OFF,
    val error: String? = null,
    val feed: List<LiveEvent> = emptyList(),
    val upRate: Long = 0,
    val downRate: Long = 0,
    val today: Today = Today(),
    val arcs: List<Arc> = emptyList(),
    val privateDns: Boolean = false,
    val version: Long = 0,
)

/** The live picture the Pulse screen draws, pushed by the recorder about once a second. */
class LiveHub {
    private val state = MutableStateFlow(LiveSnapshot())
    val snapshot: StateFlow<LiveSnapshot> = state.asStateFlow()

    private val arcWeights = HashMap<String, Pair<Arc, Float>>()

    @Synchronized
    fun setStatus(s: VpnStatus, error: String? = null) {
        state.value = state.value.copy(status = s, error = error, version = state.value.version + 1)
    }

    @Synchronized
    fun push(newEvents: List<LiveEvent>, upRate: Long, downRate: Long, today: Today, privateDns: Boolean, arcPoints: List<Arc>) {
        // Arcs fade out over about a minute unless the country is contacted again.
        for (k in arcWeights.keys.toList()) {
            val (a, w) = arcWeights[k]!!
            val nw = w * 0.94f
            if (nw < 0.05f) arcWeights.remove(k) else arcWeights[k] = a to nw
        }
        for (a in arcPoints) {
            val prev = arcWeights[a.countryCode]
            val tone = if (prev != null && prev.first.tone.ordinal > a.tone.ordinal) prev.first.tone else a.tone
            arcWeights[a.countryCode] = a.copy(tone = tone) to minOf(1f, (prev?.second ?: 0f) + a.weight)
        }
        val arcs = arcWeights.values.map { (a, w) -> a.copy(weight = w) }.sortedByDescending { it.weight }.take(40)
        val feed = (newEvents.asReversed() + state.value.feed).take(FEED_SIZE)
        state.value = state.value.copy(
            feed = feed, upRate = upRate, downRate = downRate, today = today, arcs = arcs,
            privateDns = privateDns, version = state.value.version + 1,
        )
    }

    /** While monitoring is off nothing pushes, so the screen that shows today brings the saved counters itself. */
    @Synchronized
    fun setTodayWhileOff(today: Today) {
        val s = state.value
        if (s.status == VpnStatus.ON || s.status == VpnStatus.STARTING) return
        state.value = s.copy(today = today, version = s.version + 1)
    }

    @Synchronized
    fun clearFeed() { state.value = state.value.copy(feed = emptyList(), arcs = emptyList()) }

    companion object {
        const val FEED_SIZE = 150
        /** Cyan for ordinary, amber for trackers and first contacts, magenta for risky, grey for blocked. */
        fun tone(isTracker: Boolean, blocked: Boolean, isNew: Boolean, risky: Boolean) = when {
            blocked -> Tone.BLOCKED
            risky -> Tone.RISKY
            isNew || isTracker -> Tone.NEW
            else -> Tone.NORMAL
        }
    }
}
