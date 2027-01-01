package com.urujlabs.trackermap.core.intel

import com.urujlabs.trackermap.core.net.IpAddr
import java.io.BufferedReader
import java.nio.ByteBuffer

/**
 * Sorted IP range table: a list of range starts and the value that applies from each start until the next.
 * IPv4 keys are 32-bit; IPv6 keys are the top 64 bits (the routing prefix), which is enough for country and network owner.
 * Files are written by tools/data/build_assets.py; the buffer can be memory-mapped, nothing is copied.
 */
class IpRangeTable private constructor(
    private val buf: ByteBuffer,
    private val count: Int,
    private val v6: Boolean,
    private val valueSize: Int,
) {
    private val keySize = if (v6) 8 else 4
    private val keysAt = 8
    private val valuesAt = keysAt + count * keySize

    private fun key(i: Int): Long =
        if (v6) buf.getLong(keysAt + i * 8) else buf.getInt(keysAt + i * 4).toLong() and 0xffffffffL

    /** Index of the range containing [k], or -1. */
    private fun find(k: Long): Int {
        var lo = 0
        var hi = count - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val mk = key(mid)
            val cmp = if (v6) java.lang.Long.compareUnsigned(mk, k) else mk.compareTo(k)
            if (cmp <= 0) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return best
    }

    fun countryCode(k: Long): String? {
        val i = find(k)
        if (i < 0) return null
        val a = buf.get(valuesAt + i * 2).toInt().toChar()
        val b = buf.get(valuesAt + i * 2 + 1).toInt().toChar()
        return if (a == '-') null else "$a$b"
    }

    fun intValue(k: Long): Int {
        val i = find(k)
        return if (i < 0) 0 else buf.getInt(valuesAt + i * 4)
    }

    companion object {
        /** Reads a table; [magic] is e.g. "TMG4" (geo) or "TMA6" (ASN). */
        fun open(buf: ByteBuffer, magic: String): IpRangeTable {
            val m = ByteArray(4)
            for (i in m.indices) m[i] = buf.get(i) // absolute bulk get(Int, ByteArray) needs Android 15
            require(String(m, Charsets.US_ASCII) == magic) { "not a $magic file" }
            val count = buf.getInt(4)
            val v6 = magic[3] == '6'
            val valueSize = if (magic[2] == 'G') 2 else 4
            return IpRangeTable(buf, count, v6, valueSize)
        }
    }
}

/** Where an IP address is (country) and who runs it (autonomous system / network owner). */
class IpIntel(
    private val geo4: IpRangeTable?,
    private val geo6: IpRangeTable?,
    private val asn4: IpRangeTable?,
    private val asn6: IpRangeTable?,
    private val asnNames: Map<Int, String>,
) {
    fun country(ip: IpAddr): String? = when {
        ip.isPrivateOrLocal -> null
        ip.isV4 -> geo4?.countryCode(ip.v4AsLong())
        else -> geo6?.countryCode(ip.v6High64())
    }

    fun asn(ip: IpAddr): Int = when {
        ip.isPrivateOrLocal -> 0
        ip.isV4 -> asn4?.intValue(ip.v4AsLong()) ?: 0
        else -> asn6?.intValue(ip.v6High64()) ?: 0
    }

    /** A readable owner name for the network: "Google", "Amazon AWS", or the registry name. */
    fun networkOwner(asn: Int): String? {
        if (asn == 0) return null
        WELL_KNOWN_ASNS[asn]?.let { return it }
        val raw = asnNames[asn] ?: return null
        return prettifyOrgName(raw)
    }

    companion object {
        val EMPTY = IpIntel(null, null, null, null, emptyMap())

        fun loadAsnNames(reader: BufferedReader): Map<Int, String> {
            val map = HashMap<Int, String>(100_000)
            reader.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) line.substring(0, tab).toIntOrNull()?.let { map[it] = line.substring(tab + 1) }
            }
            return map
        }

        /**
         * Networks that serve the same addresses from data centres all over the world (anycast or
         * edge caches inside local ISPs), so a registry country tells you nothing about where the
         * server is. Regional clouds (AWS, Azure, Google Cloud) are left out: their ranges are per region.
         */
        val EDGE_ASNS: Set<Int> = setOf(
            15169, 36040, 19527, 43515, // Google, YouTube
            32934, 63293,               // Meta
            13335, 209242,              // Cloudflare
            20940, 16625, 21342, 35994, // Akamai
            54113,                      // Fastly
            2906,                       // Netflix Open Connect
            714, 6185,                  // Apple
            22822,                      // Edgio / Limelight
            60068, 212238,              // CDN77 / Datacamp
        )

        /**
         * Networks that only one company uses for its own services, mapped to that company in the
         * tracker list. Clouds and CDNs that host other people's servers (AWS, Cloudflare, Akamai) are left out.
         */
        val ASN_COMPANY: Map<Int, String> = mapOf(
            15169 to "google", 36040 to "google", 19527 to "google", 43515 to "google",
            32934 to "meta", 63293 to "meta",
            8075 to "microsoft", 8068 to "microsoft", 3598 to "microsoft",
            714 to "apple", 6185 to "apple",
        )

        /** Big networks named the way people know them. */
        val WELL_KNOWN_ASNS: Map<Int, String> = mapOf(
            15169 to "Google", 396982 to "Google Cloud", 36040 to "YouTube (Google)", 19527 to "Google",
            16509 to "Amazon AWS", 14618 to "Amazon AWS", 8987 to "Amazon AWS",
            32934 to "Meta (Facebook)", 63293 to "Meta (Facebook)",
            8075 to "Microsoft", 8068 to "Microsoft", 3598 to "Microsoft",
            13335 to "Cloudflare", 209242 to "Cloudflare",
            20940 to "Akamai", 16625 to "Akamai", 21342 to "Akamai", 32787 to "Akamai",
            54113 to "Fastly", 714 to "Apple", 6185 to "Apple",
            13414 to "X (Twitter)", 2906 to "Netflix", 40027 to "Netflix",
            24940 to "Hetzner", 14061 to "DigitalOcean", 16276 to "OVHcloud", 63949 to "Akamai (Linode)",
            45102 to "Alibaba Cloud", 37963 to "Alibaba Cloud", 132203 to "Tencent Cloud", 45090 to "Tencent",
            396986 to "ByteDance", 138699 to "ByteDance", 55836 to "Reliance Jio", 64049 to "Reliance Jio",
            45609 to "Bharti Airtel", 9498 to "Bharti Airtel", 24560 to "Bharti Airtel", 38266 to "Vodafone Idea",
            55410 to "Vodafone Idea", 9829 to "BSNL", 4134 to "China Telecom", 4837 to "China Unicom",
            31898 to "Oracle Cloud", 36351 to "IBM Cloud", 20473 to "Vultr", 22612 to "Namecheap",
            46606 to "Unified Layer", 26496 to "GoDaddy", 60068 to "CDN77", 199524 to "G-Core Labs",
            12876 to "Scaleway", 51167 to "Contabo", 133618 to "Trellian", 17012 to "PayPal",
            11344 to "Samsung", 9318 to "SK Broadband", 4766 to "Korea Telecom", 2914 to "NTT",
            3356 to "Lumen", 174 to "Cogent", 6939 to "Hurricane Electric", 9009 to "M247",
        )

        private val SUFFIXES = listOf(
            ", inc.", ", inc", " inc.", " inc", ", llc", " llc", ", ltd.", ", ltd", " ltd.", " ltd", " limited",
            " corporation", " corp.", " corp", " co.", " gmbh", " s.a.", " b.v.", " private", " pvt",
        )

        fun prettifyOrgName(raw: String): String {
            var s = raw.trim()
            // Registry names often look like "AMAZON-02" or "GOOGLE-CLOUD-PLATFORM".
            if (s.all { it.isUpperCase() || it.isDigit() || it == '-' || it == '_' || it == ' ' }) {
                s = s.replace(Regex("-\\d+$"), "").replace('-', ' ').replace('_', ' ')
                s = s.lowercase().split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
                    if (w.length <= 3) w.uppercase() else w.replaceFirstChar { it.titlecase() }
                }
            }
            var changed = true
            while (changed) {
                changed = false
                for (suf in SUFFIXES) {
                    if (s.lowercase().endsWith(suf)) {
                        s = s.dropLast(suf.length).trimEnd(',', ' ')
                        changed = true
                    }
                }
            }
            return s
        }
    }
}
