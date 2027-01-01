package com.urujlabs.trackermap.core.intel

import java.io.BufferedReader

data class Company(val id: String, val name: String, val website: String)

data class Tracker(
    val id: String,
    val name: String,
    val category: String,
    val company: Company,
) {
    /** True for categories whose job is following people around: ads, analytics, telemetry, social SDKs. */
    val isTracking: Boolean get() = category in TRACKING_CATEGORIES

    companion object {
        val TRACKING_CATEGORIES = setOf(
            "advertising", "site_analytics", "mobile_analytics", "telemetry", "pornvertising", "social_media",
        )
    }
}

/**
 * Domain -> tracker -> company lookup, loaded from assets/intel/trackers.tsv
 * (derived from the AdGuard companies database, CC BY-SA 4.0).
 * Matching walks up the name: "a.b.graph.facebook.com" tries each parent until one is listed.
 */
class TrackerDb private constructor(
    private val byDomain: Map<String, Tracker>,
    val companies: Map<String, Company>,
    val updated: String,
) {
    val domainCount get() = byDomain.size

    fun match(host: String?): Tracker? {
        if (host.isNullOrEmpty()) return null
        var h = host.lowercase().trimEnd('.')
        while (true) {
            byDomain[h]?.let { return it }
            val dot = h.indexOf('.')
            if (dot < 0) return null
            h = h.substring(dot + 1)
            if (!h.contains('.')) return null // don't match bare TLDs
        }
    }

    companion object {
        val EMPTY = TrackerDb(emptyMap(), emptyMap(), "")

        fun load(reader: BufferedReader): TrackerDb {
            val companies = HashMap<String, Company>(4096)
            val trackers = HashMap<String, Tracker>(4096)
            val domains = HashMap<String, Tracker>(8192)
            var updated = ""
            reader.forEachLine { line ->
                if (line.isEmpty()) return@forEachLine
                if (line.startsWith("#updated\t")) { updated = line.substringAfter('\t'); return@forEachLine }
                if (line[0] == '#') return@forEachLine
                val f = line.split('\t')
                when (f[0]) {
                    "C" -> companies[f[1]] = Company(f[1], IpIntel.prettifyOrgName(f[2]), f.getOrElse(3) { "" })
                    "T" -> {
                        val company = companies[f[4]] ?: Company(f[4], f[4], "")
                        trackers[f[1]] = Tracker(f[1], f[2], f[3], company)
                    }
                    "D" -> trackers[f[2]]?.let { domains[f[1]] = it }
                }
            }
            return TrackerDb(domains, companies, updated)
        }

        /** Builds a database from code; used in tests and for user-added rules. */
        fun of(vararg entries: Pair<String, Tracker>) = TrackerDb(entries.toMap(), emptyMap(), "")
    }
}
