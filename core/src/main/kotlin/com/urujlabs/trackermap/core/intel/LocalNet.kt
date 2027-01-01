package com.urujlabs.trackermap.core.intel

import com.urujlabs.trackermap.core.net.IpAddr

/**
 * Traffic sent to everyone on the local network rather than to one server: multicast and broadcast.
 * Phones use it to find printers, TVs, speakers and casting devices. It has no company and no country,
 * so it is named "Local network" and left out of company, country and tracker counts.
 *
 * Only facts the address and port settle are stated:
 *  - IPv4 224.0.0.0/24, IPv6 ff02::/16 and the broadcast address 255.255.255.255 are link-local by definition
 *    (RFC 5771, RFC 4291, RFC 919): routers never pass them on, so they stay on the network the phone is on.
 *  - 239.0.0.0/8 is administratively scoped (RFC 2365): meant for a local site, so it is called local
 *    discovery traffic, not promised to stay on one network.
 *  - A protocol is named only when the port is the one IANA assigns to it.
 */
object LocalNet {
    const val OWNER = "Local network"
    const val CATEGORY = "local_network"

    /** How far a packet to this address can travel. */
    enum class Reach { LINK, SITE, WIDER }

    data class Info(val reach: Reach, val protocol: String?, val line: String)

    fun isMulticast(ip: IpAddr): Boolean {
        val b0 = ip.bytes[0].toInt() and 0xff
        return if (ip.isV4) b0 in 224..239 else b0 == 0xff
    }

    fun isBroadcast(ip: IpAddr): Boolean = ip.isV4 && ip.bytes.all { it == 0xff.toByte() }

    /**
     * The flow as it should be kept: for multicast and broadcast, owner "Local network", no company or country,
     * not a tracker. Any other flow comes back unchanged.
     */
    fun label(f: com.urujlabs.trackermap.core.model.Flow): com.urujlabs.trackermap.core.model.Flow {
        val ip = IpAddr.parse(f.ip) ?: return f
        if (!isMulticast(ip) && !isBroadcast(ip)) return f
        return f.copy(owner = OWNER, category = CATEGORY, countryCode = null, companyId = null, asn = 0, isTracker = false)
    }

    /** A short name for the row, such as "mDNS discovery", from the saved address and port. */
    fun shortName(ipText: String, port: Int): String {
        val ip = IpAddr.parse(ipText) ?: return "on your network"
        val p = of(ip, port)?.protocol
        return when {
            p != null -> "$p discovery"
            isBroadcast(ip) -> "broadcast"
            else -> "multicast"
        }
    }

    /** Null for an ordinary address of one device or server. */
    fun of(ip: IpAddr, port: Int): Info? {
        if (!isMulticast(ip) && !isBroadcast(ip)) return null
        val reach = reach(ip)
        val proto = protocol(port)
        val where = when (reach) {
            Reach.LINK -> "Stays on the network you're connected to; routers don't pass it on."
            Reach.SITE -> "Local discovery traffic, sent to devices on your network."
            Reach.WIDER -> "Multicast, sent to devices that listen for it rather than to one server."
        }
        val what = proto?.let { "${it.first}: ${it.second}." } ?: if (isBroadcast(ip)) "A broadcast to every device on your network." else "Sent to a group of devices, not to one server."
        return Info(reach, proto?.first, "$what $where")
    }

    private fun reach(ip: IpAddr): Reach {
        val b = ip.bytes
        val b0 = b[0].toInt() and 0xff
        if (ip.isV4) return when {
            isBroadcast(ip) -> Reach.LINK
            b0 == 224 && b[1].toInt() == 0 && b[2].toInt() == 0 -> Reach.LINK
            b0 == 239 -> Reach.SITE
            else -> Reach.WIDER
        }
        // IPv6 multicast: the low four bits of the second byte are the scope (RFC 4291).
        return when (b[1].toInt() and 0x0f) {
            1, 2 -> Reach.LINK
            3, 4, 5, 8 -> Reach.SITE
            else -> Reach.WIDER
        }
    }

    /** IANA's assigned ports for the discovery protocols phones use. */
    private fun protocol(port: Int): Pair<String, String>? = when (port) {
        5353 -> "mDNS" to "finding devices such as printers, Chromecasts and speakers by name"
        1900 -> "SSDP" to "finding devices such as TVs, speakers and casting devices (UPnP)"
        5355 -> "LLMNR" to "looking up names of nearby computers"
        137, 138 -> "NetBIOS" to "finding Windows computers and shared folders"
        67, 68 -> "DHCP" to "getting an address from the router"
        3702 -> "WS-Discovery" to "finding printers and other network devices"
        else -> null
    }
}
