package com.urujlabs.trackermap.core.insight

import com.urujlabs.trackermap.core.intel.Domains
import com.urujlabs.trackermap.core.model.AppInfo
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.model.Perm

// ---------------------------------------------------------------------------------------------
// Privacy score per app and for the whole phone

data class AppScore(
    val packageName: String,
    /** 100 is clean. */
    val score: Int,
    val trackerCompanies: Int,
    val companies: Int,
    val countries: Int,
    val trackerShare: Double,
    val screenOffBytes: Long,
    val reasons: List<String>,
) {
    val grade: String get() = when {
        score >= 85 -> "A"; score >= 70 -> "B"; score >= 55 -> "C"; score >= 40 -> "D"; else -> "F"
    }
}

object Scores {
    fun app(app: AppInfo?, pkg: String, flows: List<Flow>): AppScore {
        val companies = flows.filter { !it.isLocalNetwork }.map { it.owner }.toSet()
        val trackerCos = flows.filter { it.isTracker }.map { it.owner }.toSet()
        val countries = flows.mapNotNull { it.countryCode }.toSet()
        val trackerConn = flows.count { it.isTracker }.toDouble() / flows.size.coerceAtLeast(1)
        val off = flows.filter { !it.screenOn }.sumOf { it.bytesUp }
        val reasons = ArrayList<String>()
        var penalty = 0.0
        penalty += minOf(45.0, trackerCos.size * 4.0)
        if (trackerCos.isNotEmpty()) reasons += "Shares data with ${Format.plural(trackerCos.size, "tracking company", "tracking companies")}"
        penalty += trackerConn * 20
        if (trackerConn > 0.3) reasons += "${(trackerConn * 100).toInt()}% of its connections go to trackers"
        if (countries.size > 3) { penalty += minOf(10.0, (countries.size - 3) * 2.0); reasons += "Sends data to ${countries.size} countries" }
        if (off > 2_000_000) { penalty += minOf(15.0, off / 2_000_000.0 * 3); reasons += "Uploads ${Format.bytes(off)} with the screen off" }
        if (flows.any { it.randomName }) { penalty += 10; reasons += "Contacts odd, machine-made addresses" }
        if (flows.any { it.stalkerware }) { penalty += 50; reasons += "Talks to a known spyware server" }
        val personal = app?.permissions?.intersect(Perm.PERSONAL).orEmpty()
        if (personal.size >= 3) { penalty += minOf(10.0, personal.size * 2.0); reasons += "Can read your ${personal.map(Perm::label).sorted().joinToString(", ")}" }
        return AppScore(pkg, (100 - penalty).toInt().coerceIn(0, 100), trackerCos.size, companies.size, countries.size, trackerConn, off, reasons)
    }

    /** The phone's score: apps weighted by how much they use the network. */
    fun phone(scores: List<AppScore>, flows: List<Flow>): Int {
        if (scores.isEmpty()) return 100
        val weight = flows.groupBy { it.packageName }.mapValues { e -> e.value.size.toDouble() }
        var sum = 0.0; var w = 0.0
        for (s in scores) {
            val k = Math.sqrt(weight[s.packageName] ?: 1.0)
            sum += s.score * k; w += k
        }
        return (sum / w).toInt()
    }
}

// ---------------------------------------------------------------------------------------------
// The daily receipt (shareable) and the weekly report

data class Ranked(val name: String, val value: Long, val extra: String = "")

data class Receipt(
    val dateLabel: String,
    val connections: Int,
    val appsOnline: Int,
    val trackerConnections: Int,
    val blocked: Int,
    val companies: Int,
    val countries: Int,
    val topCompanies: List<Ranked>,
    val topCountries: List<Ranked>,
    val topTrackerApp: Ranked?,
    val nightConnections: Int,
    val mobileBytes: Long,
    val mobileCost: Double,
    /** Mobile data on 5G that the plan doesn't count (unlimited 5G). */
    val free5gBytes: Long = 0,
    val roamingBytes: Long = 0,
    /** Data over a metered Wi-Fi, such as another phone's hotspot. */
    val hotspotWifiBytes: Long = 0,
    /** Currency symbol when the plan has a price per GB; null hides money. */
    val money: String? = "₹",
    val totalBytes: Long,
    val phoneScore: Int,
) {
    /** The one line that goes on top of the card. */
    val headline: String get() = when {
        trackerConnections == 0 -> "No trackers today. Your phone kept to itself."
        else -> "Your phone talked to $companies companies in $countries countries today."
    }

    /** Plain text version for sharing as a message. */
    fun asText(): String = buildString {
        appendLine("My phone's day, $dateLabel")
        appendLine(headline)
        appendLine("Connections: $connections · Trackers: $trackerConnections · Blocked: $blocked")
        if (topCompanies.isNotEmpty()) appendLine("Most contacted: " + topCompanies.take(3).joinToString(", ") { it.name })
        topTrackerApp?.let { appendLine("Most tracked app: ${it.name} (${it.value} tracker hits)") }
        if (nightConnections > 0) appendLine("Night-time connections (screen off): $nightConnections")
        appendLine("Privacy score: $phoneScore/100")
        append("Made with Tracker Map")
    }
}

object ReceiptBuilder {
    fun build(
        dateLabel: String,
        flows: List<Flow>,
        label: (String) -> String,
        countryName: (String?) -> String,
        plan: Plan,
        phoneScore: Int,
        isNight: (Flow) -> Boolean,
    ): Receipt {
        val companies = flows.filter { !it.isLocalNetwork }.groupBy { it.owner }.mapValues { e -> e.value.size.toLong() }
        val countries = flows.mapNotNull { it.countryCode }.groupingBy { it }.eachCount()
        val trackerByApp = flows.filter { it.isTracker && it.packageName != null }.groupingBy { it.packageName!! }.eachCount()
        val mobile = flows.filter { plan.counts(it.net) }.sumOf { it.bytes }
        val free5g = flows.filter { plan.free(it.net) }.sumOf { it.bytes }
        val roaming = flows.filter { it.net == NetType.MOBILE_ROAMING }.sumOf { it.bytes }
        val hotspot = flows.filter { it.net == NetType.WIFI_METERED }.sumOf { it.bytes }
        return Receipt(
            dateLabel = dateLabel,
            connections = flows.size,
            appsOnline = flows.mapNotNull { it.packageName }.toSet().size,
            trackerConnections = flows.count { it.isTracker },
            blocked = flows.count { it.blocked },
            companies = companies.size,
            countries = countries.size,
            topCompanies = companies.entries.sortedByDescending { it.value }.take(5).map { Ranked(it.key, it.value) },
            topCountries = countries.entries.sortedByDescending { it.value }.take(5).map { Ranked(countryName(it.key), it.value.toLong(), it.key) },
            topTrackerApp = trackerByApp.maxByOrNull { it.value }?.let { Ranked(label(it.key), it.value.toLong(), it.key) },
            nightConnections = flows.count { !it.screenOn && isNight(it) },
            mobileBytes = mobile,
            mobileCost = plan.cost(mobile),
            free5gBytes = free5g,
            roamingBytes = roaming,
            hotspotWifiBytes = hotspot,
            money = if (plan.showsCost) plan.currency else null,
            totalBytes = flows.sumOf { it.bytes },
            phoneScore = phoneScore,
        )
    }
}

data class WeeklyReport(
    val receipts: List<Receipt>,
    val newTrackersAfterUpdates: List<UpdateChange>,
    val worstApps: List<AppScore>,
    val mobileCost: Double,
    val blocked: Int,
    val firstContacts: Int,
    val currency: String? = "₹",
) {
    val summary: String get() {
        val trackers = receipts.sumOf { it.trackerConnections }
        val worst = worstApps.firstOrNull()
        return buildString {
            append("This week your phone made ${receipts.sumOf { it.connections }} connections, $trackers of them to trackers.")
            if (blocked > 0) append(" Tracker Map blocked $blocked.")
            if (worst != null) append(" The least private app was ${worst.packageName} (grade ${worst.grade}).")
            if (mobileCost >= 1 && currency != null) append(" Mobile data cost about ${Format.money(mobileCost, currency)}.")
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Community report: what one app version talks to, with nothing personal in it

data class CrowdReport(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    /** Registrable tracker domains and company ids only. Never URLs, IPs, times or counts per person. */
    val trackerDomains: List<String>,
    val companyIds: List<String>,
    /** Daily upload in coarse buckets: "<1MB", "1-10MB", "10-100MB", ">100MB". */
    val uploadBucket: String,
    val countryCodes: List<String>,
) {
    fun toJson(): String {
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        fun arr(l: List<String>) = l.joinToString(",", "[", "]") { q(it) }
        return "{\"package\":${q(packageName)},\"versionCode\":$versionCode,\"versionName\":${q(versionName)}," +
            "\"trackerDomains\":${arr(trackerDomains)},\"companies\":${arr(companyIds)}," +
            "\"upload\":${q(uploadBucket)},\"countries\":${arr(countryCodes)}}"
    }

    companion object {
        fun bucket(bytesPerDay: Long) = when {
            bytesPerDay < 1_000_000 -> "<1MB"; bytesPerDay < 10_000_000 -> "1-10MB"
            bytesPerDay < 100_000_000 -> "10-100MB"; else -> ">100MB"
        }

        fun from(app: AppInfo, flows: List<Flow>, days: Int): CrowdReport {
            val t = flows.filter { it.isTracker && it.host != null }
            return CrowdReport(
                app.packageName, app.versionCode, app.versionName,
                t.map { Domains.registrable(it.host!!) }.distinct().sorted(),
                t.mapNotNull { it.companyId }.distinct().sorted(),
                bucket(flows.sumOf { it.bytesUp } / days.coerceAtLeast(1)),
                flows.mapNotNull { it.countryCode }.distinct().sorted(),
            )
        }
    }
}
