package com.urujlabs.trackermap.vpn

import android.net.ConnectivityManager
import com.urujlabs.trackermap.Graph
import com.urujlabs.trackermap.core.engine.FlowPolicy
import com.urujlabs.trackermap.core.engine.UidResolver
import com.urujlabs.trackermap.core.engine.Verdict
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.rules.Context
import com.urujlabs.trackermap.core.rules.RuleBook
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/** Asks Android which app owns a connection (Android 10+, only for the active VPN app). */
class AndroidUidResolver(private val cm: ConnectivityManager) : UidResolver {
    override fun resolve(protocol: Int, src: IpAddr, srcPort: Int, dst: IpAddr, dstPort: Int): Int = try {
        cm.getConnectionOwnerUid(protocol, InetSocketAddress(src.toInet(), srcPort), InetSocketAddress(dst.toInet(), dstPort))
    } catch (_: Exception) {
        UidResolver.UNKNOWN_UID
    }
}

/**
 * Applies the person's rules on the engine thread. The rule book is rebuilt off-thread whenever
 * rules, quarantine or budgets change, and swapped in atomically.
 */
class Policy(private val graph: Graph, private val device: DeviceState) : FlowPolicy {
    @Volatile var book: RuleBook = RuleBook.EMPTY
    /** Most recent block reason per uid+host, read by the recorder when it saves the flow. */
    private val reasons = ConcurrentHashMap<String, String>()

    private fun ctx(uid: Int, host: String?, dst: IpAddr?): Context {
        val intel = graph.intelOrEmpty
        val t = intel.trackers.match(host)
        val pkg = graph.catalog.packageFor(uid)
        return Context(
            packageName = pkg,
            host = host,
            // A bare address on a company's own network (Google, Meta) counts as that company, the same
            // way the app's page shows it, so "Block Google" also stops Google's unnamed connections.
            companyId = t?.company?.id ?: dst?.let { com.urujlabs.trackermap.core.intel.IpIntel.ASN_COMPANY[intel.ipIntel.asn(it)] },
            category = t?.category,
            // "Block all trackers" must not cut Chrome off from Google search or WhatsApp from Meta.
            isTracker = com.urujlabs.trackermap.core.intel.FirstParty.isTracker(pkg, t?.isTracking == true, t?.company?.id),
            onWifi = device.net.isWifi,
            onMobile = device.net.isMobile,
            screenOn = device.screenOn,
        )
    }

    private fun decide(uid: Int, host: String?, dst: IpAddr?): Verdict {
        val d = book.decide(ctx(uid, host, dst))
        val r = d.reason
        if (d.verdict == Verdict.BLOCK && r != null) reasons["$uid|${host ?: dst}"] = r
        return d.verdict
    }

    override fun onConnect(uid: Int, protocol: Int, dst: IpAddr, dstPort: Int, host: String?) = decide(uid, host, dst)
    override fun onHost(uid: Int, host: String) = decide(uid, host, null)
    override fun onDnsQuery(uid: Int, name: String): Verdict = decide(uid, name, null)

    fun reasonFor(uid: Int, hostOrIp: String?): String? = reasons["$uid|$hostOrIp"]
}
