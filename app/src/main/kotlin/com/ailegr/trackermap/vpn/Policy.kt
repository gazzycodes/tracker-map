package com.ailegr.trackermap.vpn

import android.net.ConnectivityManager
import com.ailegr.trackermap.Graph
import com.ailegr.trackermap.core.engine.FlowPolicy
import com.ailegr.trackermap.core.engine.UidResolver
import com.ailegr.trackermap.core.engine.Verdict
import com.ailegr.trackermap.core.model.NetType
import com.ailegr.trackermap.core.net.IpAddr
import com.ailegr.trackermap.core.rules.Context
import com.ailegr.trackermap.core.rules.RuleBook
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
            companyId = t?.company?.id,
            category = t?.category,
            // "Block all trackers" must not cut Chrome off from Google search or WhatsApp from Meta.
            isTracker = com.ailegr.trackermap.core.intel.FirstParty.isTracker(pkg, t?.isTracking == true, t?.company?.id),
            onWifi = device.net == NetType.WIFI,
            onMobile = device.net == NetType.MOBILE,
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
