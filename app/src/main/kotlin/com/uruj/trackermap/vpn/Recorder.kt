package com.uruj.trackermap.vpn

import com.uruj.trackermap.Graph
import com.uruj.trackermap.core.engine.FlowObserver
import com.uruj.trackermap.core.engine.FlowStart
import com.uruj.trackermap.core.engine.HostSource
import com.uruj.trackermap.core.intel.Destination
import com.uruj.trackermap.core.intel.Domains
import com.uruj.trackermap.core.intel.Intel
import com.uruj.trackermap.core.model.Flow
import com.uruj.trackermap.core.model.NetType
import com.uruj.trackermap.core.net.IpAddr
import com.uruj.trackermap.core.net.IpProto
import com.uruj.trackermap.ui.model.Arc
import com.uruj.trackermap.ui.model.LiveEvent
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Turns engine events into labelled connections: which app, which company, which country.
 * The engine thread only enqueues; [flush] runs about once a second on a background thread,
 * writes to the database in one transaction and updates the live screen.
 */
class Recorder(
    private val graph: Graph,
    private val device: DeviceState,
    /** Why the policy blocked a flow (by uid and host or IP), looked up when the flow is saved. */
    private val blockReason: (uid: Int, hostOrIp: String?) -> String?,
) : FlowObserver {

    private sealed class Ev {
        class Start(val f: FlowStart, val screenOn: Boolean, val net: NetType) : Ev()
        class Host(val id: Long, val host: String, val blocked: Boolean) : Ev()
        class Progress(val id: Long, val up: Long, val down: Long) : Ev()
        class End(val id: Long, val up: Long, val down: Long, val at: Long) : Ev()
        class Dns(val uid: Int, val name: String, val blocked: Boolean, val at: Long, val screenOn: Boolean, val net: NetType) : Ev()
    }

    private class Active(
        val start: FlowStart,
        var host: String?,
        var blocked: Boolean,
        val screenOn: Boolean,
        val net: NetType,
    ) {
        var up = 0L
        var down = 0L
        var endMs = 0L
        var ended = false
        var rowId = 0L
        var dirty = true
        /** Whether this flow has been checked against the app's known servers. */
        var contactDone = false
        var lastSaved = 0L
        var dest: Destination? = null
        var pkg: String? = null
        var announced = false
    }

    private val queue = ConcurrentLinkedQueue<Ev>()
    private val active = HashMap<Long, Active>()
    private var today = Today()
    private var lastFlushMs = 0L
    private val zone: ZoneId = ZoneId.systemDefault()
    private var dnsIds = -1L

    // --- FlowObserver (engine thread): enqueue only -------------------------------------------

    override fun onFlowStart(flow: FlowStart) { queue += Ev.Start(flow, device.screenOn, device.net) }
    override fun onFlowHost(flowId: Long, host: String, source: HostSource, protocolLabel: String, blocked: Boolean) { queue += Ev.Host(flowId, host, blocked) }
    override fun onFlowProgress(flowId: Long, upDelta: Long, downDelta: Long) { queue += Ev.Progress(flowId, upDelta, downDelta) }
    override fun onFlowEnd(flowId: Long, totalUp: Long, totalDown: Long, endedAtMs: Long) { queue += Ev.End(flowId, totalUp, totalDown, endedAtMs) }
    override fun onDns(uid: Int, name: String, answers: List<IpAddr>, cnames: List<String>, blocked: Boolean, atMs: Long) {
        // Allowed lookups are already visible as the connections that follow; record blocked ones.
        if (blocked) queue += Ev.Dns(uid, name, true, atMs, device.screenOn, device.net)
    }

    /** Loads today's totals so the counters continue after a restart. */
    fun restoreToday(nowMs: Long) {
        val start = dayStart(nowMs)
        val flows = graph.db.flows(start)
        today = Today(
            dayStartMs = start,
            connections = flows.size,
            trackers = flows.count { it.isTracker },
            blocked = flows.count { it.blocked },
            // As when counting live: a blocked connection never reached the company or country.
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

    // --- Flush (background thread) ----------------------------------------------------------

    fun flush(nowMs: Long) {
        val intel = graph.intelOrEmpty
        if (dayStart(nowMs) != today.dayStartMs) today = Today(dayStartMs = dayStart(nowMs))
        var upTick = 0L
        var downTick = 0L
        val dnsBlocked = ArrayList<Active>()
        while (true) {
            when (val ev = queue.poll() ?: break) {
                is Ev.Start -> active[ev.f.flowId] = Active(ev.f, ev.f.host, ev.f.blocked, ev.screenOn, ev.net)
                is Ev.Host -> active[ev.id]?.let { a ->
                    if (a.host != ev.host) { a.host = ev.host; a.dest = null }
                    a.blocked = a.blocked || ev.blocked
                    a.dirty = true
                }
                is Ev.Progress -> active[ev.id]?.let { a -> a.up += ev.up; a.down += ev.down; a.dirty = true; upTick += ev.up; downTick += ev.down }
                is Ev.End -> active[ev.id]?.let { a ->
                    upTick += (ev.up - a.up).coerceAtLeast(0); downTick += (ev.down - a.down).coerceAtLeast(0)
                    a.up = ev.up; a.down = ev.down; a.endMs = ev.at; a.ended = true; a.dirty = true
                }
                is Ev.Dns -> {
                    val fs = FlowStart(dnsIds--, ev.uid, IpProto.UDP, ZERO, 0, ZERO, 53, ev.name, HostSource.DNS, ev.at, true)
                    dnsBlocked += Active(fs, ev.name, true, ev.screenOn, ev.net).also { it.ended = true; it.endMs = ev.at }
                }
            }
        }

        // Pick what to write: new flows once they're 1.5 s old (time to read the TLS name),
        // finished flows, and long-running flows every 15 s.
        val toSave = ArrayList<Active>()
        for (a in active.values) {
            val age = nowMs - a.start.startedAtMs
            val due = when {
                a.rowId == 0L -> a.ended || age >= 1_500
                a.ended -> true
                else -> a.dirty && nowMs - a.lastSaved >= 15_000
            }
            if (due) toSave += a
        }
        toSave += dnsBlocked
        val events = ArrayList<LiveEvent>()
        val arcs = ArrayList<Arc>()
        if (toSave.isNotEmpty()) {
            val flows = toSave.map { a -> toFlow(a, intel, nowMs) }
            val reasons = toSave.map { a -> if (a.blocked) blockReason(a.start.uid, a.host) ?: blockReason(a.start.uid, a.start.dst.toString()) else null }
            val ids = runCatching { graph.db.saveFlows(flows, reasons) }.getOrNull()
            for ((i, a) in toSave.withIndex()) {
                if (ids != null) a.rowId = ids[i]
                a.lastSaved = nowMs; a.dirty = false
                val f = flows[i]
                // A nameless connection that has sent nothing is usually the losing half of a
                // dual-stack race (an app opens IPv6 and IPv4 at once and drops the slower one before
                // saying which site it wants). It isn't a new server, so wait for data or a name.
                var isNew = false
                // Local discovery (multicast, broadcast) isn't a new server: it never makes a first-contact entry.
                if (!a.contactDone && f.packageName != null && !f.isLocalNetwork && (f.host != null || a.up > 0)) {
                    a.contactDone = true
                    isNew = runCatching {
                        graph.db.addContact(f.packageName!!, f.host?.let(Domains::registrable) ?: f.ip, f.startMs, f.owner, f.countryCode, f.isTracker)
                    }.getOrDefault(false)
                }
                val raced = f.host == null && a.up == 0L && !a.blocked
                if (!a.announced && raced && a.ended) a.announced = true // never said anything: not worth a line
                if (!a.announced && !raced) {
                    a.announced = true
                    events += liveEvent(f.copy(id = a.rowId), intel, isNew)
                    countToday(f)
                    val c = f.countryCode?.let { intel.countries[it] }
                    if (c != null && !f.blocked) arcs += Arc(c.code, c.lat, c.lon, 0.35f, events.last().tone)
                }
            }
        }
        val n = device.net
        val tick = upTick + downTick
        today = today.copy(bytes = today.bytes + tick,
            mobileBytes = today.mobileBytes + if (n.isMobile) tick else 0,
            mobile5gBytes = today.mobile5gBytes + if (n == NetType.MOBILE_5G) tick else 0,
            roamingBytes = today.roamingBytes + if (n == NetType.MOBILE_ROAMING) tick else 0,
            hotspotWifiBytes = today.hotspotWifiBytes + if (n == NetType.WIFI_METERED) tick else 0)
        active.values.removeAll { it.ended && it.rowId != 0L && !it.dirty }

        val secs = ((nowMs - lastFlushMs).coerceIn(500, 10_000)) / 1000.0
        lastFlushMs = nowMs
        graph.live.push(events, (upTick / secs).toLong(), (downTick / secs).toLong(), today, device.privateDnsActive, arcs)
    }

    private fun countToday(f: Flow) {
        today = today.copy(
            connections = today.connections + 1,
            trackers = today.trackers + if (f.isTracker) 1 else 0,
            blocked = today.blocked + if (f.blocked) 1 else 0,
            companies = if (f.blocked || f.isLocalNetwork) today.companies else today.companies + f.owner,
            countries = if (f.countryCode == null || f.blocked) today.countries else today.countries + f.countryCode!!,
            apps = if (f.packageName == null) today.apps else today.apps + f.packageName!!,
        )
    }

    private fun toFlow(a: Active, intel: Intel, nowMs: Long): Flow {
        val s = a.start
        if (a.pkg == null) a.pkg = graph.catalog.packageFor(s.uid)
        val ipKnown = s.dst != ZERO
        val d0 = a.dest ?: intel.describe(a.host, if (ipKnown) s.dst else null).also { a.dest = it }
        // The person's own Private DNS server (DNS over TLS, port 853): name it as theirs, not as some company.
        val pdns = device.privateDnsName
        val ownDns = s.dstPort == 853 || (pdns != null && a.host?.lowercase() == pdns)
        // Keep the provider's name where it's known (for example "AdGuard (your Private DNS)"), so it's clear whose it is.
        val d = if (ownDns) d0.copy(owner = if (d0.companyId != null) "${d0.owner} ($PRIVATE_DNS_SUFFIX)" else PRIVATE_DNS_OWNER) else d0
        return com.uruj.trackermap.core.intel.LocalNet.label(Flow(
            id = a.rowId, uid = s.uid, packageName = a.pkg, startMs = s.startedAtMs,
            endMs = if (a.ended) a.endMs else nowMs, host = a.host, ip = if (ipKnown) s.dst.toString() else "",
            port = s.dstPort, protocol = s.protocol, countryCode = d.countryCode, asn = d.asn, owner = d.owner,
            companyId = d.companyId, category = if (ownDns) PRIVATE_DNS_CATEGORY else d.category,
            isTracker = !ownDns && com.uruj.trackermap.core.intel.FirstParty.isTracker(a.pkg, d), bytesUp = a.up, bytesDown = a.down,
            screenOn = a.screenOn, net = a.net, blocked = a.blocked, randomName = d.randomName, stalkerware = d.stalkerware != null,
        ))
    }

    private fun liveEvent(f: Flow, intel: Intel, isNew: Boolean): LiveEvent {
        val c = intel.countries[f.countryCode]
        val app = graph.catalog.label(f.packageName)
        val where = listOfNotNull(f.owner.takeIf { it != f.host }, c?.name).joinToString(", ")
        val verb = if (f.blocked) "blocked from" else "→"
        return LiveEvent(
            id = f.id, atMs = f.startMs, pkg = f.packageName, appLabel = app, destination = f.label, owner = f.owner,
            countryCode = f.countryCode,
            countryName = if (f.isLocalNetwork) com.uruj.trackermap.core.intel.LocalNet.shortName(f.ip, f.port) else c?.name ?: "",
            flag = if (f.isLocalNetwork) "🏠" else c?.flag ?: "🌐", isTracker = f.isTracker,
            blocked = f.blocked, upBytes = f.bytesUp, downBytes = f.bytesDown,
            tone = LiveHub.tone(f.isTracker, f.blocked, isNew, f.randomName || f.stalkerware),
            sentence = "$app $verb ${f.label}" + if (where.isNotEmpty()) " ($where)" else "",
        )
    }

    private fun dayStart(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    companion object {
        private val ZERO = IpAddr(ByteArray(4))
    }
}

/** Shown instead of the DNS company's name for the person's own Private DNS server. */
const val PRIVATE_DNS_OWNER = "Your Private DNS"
const val PRIVATE_DNS_SUFFIX = "your Private DNS"
const val PRIVATE_DNS_CATEGORY = "private_dns"
