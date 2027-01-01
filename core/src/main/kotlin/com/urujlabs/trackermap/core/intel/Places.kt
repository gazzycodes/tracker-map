package com.urujlabs.trackermap.core.intel

import java.io.BufferedReader
import java.nio.ByteBuffer

data class Country(val code: String, val name: String, val lat: Double, val lon: Double) {
    /** 🇮🇳 style flag from the two-letter code. */
    val flag: String
        get() = if (code.length == 2 && code.all { it in 'A'..'Z' })
            String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
        else "🌐"
}

class Countries(private val byCode: Map<String, Country>) {
    operator fun get(code: String?): Country? = code?.let { byCode[it.uppercase()] }
    fun name(code: String?): String = get(code)?.name ?: code ?: "Unknown"
    val all: Collection<Country> get() = byCode.values

    companion object {
        val EMPTY = Countries(emptyMap())
        fun load(reader: BufferedReader): Countries {
            val map = HashMap<String, Country>(300)
            reader.forEachLine { line ->
                if (line.isEmpty() || line[0] == '#') return@forEachLine
                val f = line.split('\t')
                if (f.size >= 4) map[f[0]] = Country(f[0], f[1], f[2].toDouble(), f[3].toDouble())
            }
            return Countries(map)
        }
    }
}

/** Dots on a 2° grid where there is land: drawn as the dotted globe on the Pulse screen. */
class LandDots(val lat: FloatArray, val lon: FloatArray) {
    val size get() = lat.size

    companion object {
        val EMPTY = LandDots(FloatArray(0), FloatArray(0))
        fun load(buf: ByteBuffer): LandDots {
            val m = ByteArray(4); for (i in m.indices) m[i] = buf.get(i) // bulk get(Int, ByteArray) needs Android 15
            require(String(m, Charsets.US_ASCII) == "TMLD") { "not a land dots file" }
            val n = buf.getInt(4)
            val lat = FloatArray(n); val lon = FloatArray(n)
            for (i in 0 until n) {
                lat[i] = buf.getShort(8 + i * 4) / 100f
                lon[i] = buf.getShort(8 + i * 4 + 2) / 100f
            }
            return LandDots(lat, lon)
        }
    }
}

data class StalkerwareHit(val appName: String, val type: String, val evidence: String)

/** Known stalkerware packages, signing certificates, servers and websites (Echap stalkerware-indicators, CC BY 4.0). */
class StalkerwareDb(
    private val packages: Map<String, Pair<String, String>>,
    private val certs: Map<String, Pair<String, String>>,
    private val hosts: Map<String, Pair<String, String>>,
    private val ips: Map<String, Pair<String, String>>,
) {
    val packageCount get() = packages.size

    fun byPackage(pkg: String) = packages[pkg]?.let { StalkerwareHit(it.first, it.second, "package $pkg") }

    /** [sha1Hex] of the app's signing certificate, any case, with or without colons. */
    fun byCertificate(sha1Hex: String): StalkerwareHit? {
        val key = sha1Hex.replace(":", "").uppercase()
        return certs[key]?.let { StalkerwareHit(it.first, it.second, "signing certificate") }
    }

    fun byHost(host: String?): StalkerwareHit? {
        if (host.isNullOrEmpty()) return null
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            hosts[h]?.let { return StalkerwareHit(it.first, it.second, "server $h") }
            h = h.substringAfter('.')
        }
        return null
    }

    fun byIp(ip: String) = ips[ip]?.let { StalkerwareHit(it.first, it.second, "server $ip") }

    companion object {
        val EMPTY = StalkerwareDb(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        fun load(reader: BufferedReader): StalkerwareDb {
            val p = HashMap<String, Pair<String, String>>()
            val s = HashMap<String, Pair<String, String>>()
            val h = HashMap<String, Pair<String, String>>()
            val i = HashMap<String, Pair<String, String>>()
            reader.forEachLine { line ->
                if (line.isEmpty() || line[0] == '#') return@forEachLine
                val f = line.split('\t')
                if (f.size < 4) return@forEachLine
                val v = f[2] to f[3]
                when (f[0]) {
                    "P" -> p[f[1]] = v
                    "S" -> s[f[1].replace(":", "").uppercase()] = v
                    "H" -> h[f[1]] = v
                    "I" -> i[f[1]] = v
                }
            }
            return StalkerwareDb(p, s, h, i)
        }
    }
}

object Domains {
    /** Second-level suffixes where the registrable name is one label further down (co.in, com.au, ...). */
    private val TWO_PART = setOf(
        "co.in", "net.in", "org.in", "gov.in", "ac.in", "edu.in", "res.in", "firm.in", "gen.in", "ind.in",
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "com.au", "net.au", "org.au", "co.jp", "ne.jp", "or.jp",
        "com.br", "com.cn", "net.cn", "org.cn", "com.sg", "com.hk", "com.tw", "co.kr", "co.za", "com.mx",
        "com.tr", "com.my", "co.id", "com.pk", "com.bd", "com.np", "com.ar", "co.nz", "com.vn", "com.ph",
        "appspot.com", "cloudfront.net", "amazonaws.com", "herokuapp.com", "firebaseio.com", "web.app",
        "github.io", "vercel.app", "netlify.app", "pages.dev", "workers.dev", "azurewebsites.net",
    )

    private val SHARED_HOSTING = setOf(
        "appspot.com", "cloudfront.net", "amazonaws.com", "herokuapp.com", "firebaseio.com", "web.app",
        "github.io", "vercel.app", "netlify.app", "pages.dev", "workers.dev", "azurewebsites.net",
    )

    /** Names handed out by cloud hosts (d1a2b3.cloudfront.net) look random by design. */
    fun onSharedHosting(host: String): Boolean = registrable(host).substringAfter('.') in SHARED_HOSTING

    /** "a.b.graph.facebook.com" -> "facebook.com"; "x.y.co.in" -> "y.co.in". IP literals come back unchanged. */
    fun registrable(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty() || h.all { it.isDigit() || it == '.' } || h.contains(':')) return h
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val lastTwo = parts.takeLast(2).joinToString(".")
        return if (lastTwo in TWO_PART) parts.takeLast(3).joinToString(".") else lastTwo
    }

    /** Letter pairs that are common in English and in brand names; random strings rarely use them. */
    private val COMMON_BIGRAMS: Set<String> = (
        "th he in er an re on at en nd ti es or te of ed is it al ar st to nt ng se ha as ou io le ve co me de hi ri ro ic ne ea ra ce " +
        "li ch ll be ma si om ur ca el ta la ns di fo ho pe ec pr no ct us ac ot il tr ly nc et ut ss so rs un lo wa ge ie wh ee wi em " +
        "ad ol rt po we na ul ni ts mo ow pa im mi ai sh ir su id os iv ia am fi ci vi pl ig tu ev ld ry mp fe bl ab gh ty op wo sa ay " +
        "ex ke fr oo av ag if ap gr od bo sp rd do uc bu ei ov by rm ep tt oc fa ef cu rn sc gi da yo cr cl du ga qu ue ff ba ey ls va " +
        "um pp ua up lu go ht ru ug ds lt pi rc rr eg au ck ew mu br bi pt ak pu ui rg ib tl ny ki rk ys ob mm fu ph og ms ye ud mb ip " +
        "ub oi rl gu dr hr cc tw ft wn nu af hu nn eo vo rv nf xp gn sm fl iz ok nl my gl aw ju oa eq sy sl ps jo dg ka ya yt ix gy ze " +
        "za zo zi ks ox kl rb hy"
    ).split(' ').filter { it.isNotEmpty() }.toSet()

    /**
     * How random a name looks, 0..1. Domain-generation malware and throwaway servers use names like
     * "x7f9q2kd.xyz"; real services use words. Looks at the registrable label ("x7f9q2kd" here).
     */
    fun randomness(host: String): Double {
        val reg = registrable(host)
        val label = reg.substringBefore('.').replace("-", "")
        if (label.length < 7) return 0.0
        val letters = label.filter { it.isLetter() }
        var pairs = 0; var uncommon = 0
        for (i in 0 until letters.length - 1) {
            pairs++
            if (letters.substring(i, i + 2) !in COMMON_BIGRAMS) uncommon++
        }
        val bigram = if (pairs == 0) 1.0 else ((uncommon.toDouble() / pairs - 0.45) / 0.4).coerceIn(0.0, 1.0)
        var switches = 0
        for (i in 1 until label.length) if (label[i].isDigit() != label[i - 1].isDigit()) switches++
        val digitMix = (switches * 3.0 / label.length).coerceIn(0.0, 1.0)
        val vowels = letters.count { it in "aeiou" }.toDouble() / letters.length.coerceAtLeast(1)
        val vowelScore = if (vowels < 0.15) 1.0 else if (vowels < 0.25) 0.5 else 0.0
        var run = 0; var maxRun = 0
        for (ch in label) {
            if (ch.isLetter() && ch !in "aeiouy") { run++; maxRun = maxOf(maxRun, run) } else run = 0
        }
        val runScore = ((maxRun - 3) / 3.0).coerceIn(0.0, 1.0)
        return (0.45 * bigram + 0.3 * digitMix + 0.15 * vowelScore + 0.10 * runScore).coerceIn(0.0, 1.0)
    }

    private val ANALYTICS_WORDS = setOf(
        "analytics", "analytic", "metrics", "metric", "telemetry", "events", "event", "track", "tracking", "tracker",
        "stats", "stat", "statistics", "logs", "log", "logging", "logger", "beacon", "beacons", "collect", "collector",
        "insights", "clickstream", "ingest", "ingestion", "rum", "perf", "measure", "measurement", "pixel", "sdk-log",
    )

    /**
     * A company's own analytics server, like analytics.swiggy.com: named for collecting usage data, on a
     * domain that isn't a known tracker. Not an outside tracker, but worth showing as what it is.
     */
    fun isOwnAnalytics(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        if (h.isEmpty() || h.contains(':') || h.all { it.isDigit() || it == '.' }) return false
        val reg = registrable(h)
        if (h == reg) return false
        val labels = h.removeSuffix(".$reg").split('.', '-')
        return labels.any { it in ANALYTICS_WORDS }
    }
}
