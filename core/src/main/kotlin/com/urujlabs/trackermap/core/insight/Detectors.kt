package com.urujlabs.trackermap.core.insight

import com.urujlabs.trackermap.core.intel.Domains
import com.urujlabs.trackermap.core.intel.StalkerwareDb
import com.urujlabs.trackermap.core.model.Alert
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.AppInfo
import com.urujlabs.trackermap.core.model.AppVersion
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.Perm
import com.urujlabs.trackermap.core.model.Severity
import java.time.Instant
import java.time.ZoneId

private const val MIN = 60_000L
private const val HOUR = 60 * MIN
private const val DAY = 24 * HOUR

/** Flows that leave to a server that is not a known tracker or a well-known service. */
internal fun Flow.toUnknownServer() = !isTracker && companyId == null

internal fun countryPhrase(cc: String?, countryName: (String?) -> String) =
    if (cc == null) "" else " in ${countryName(cc)}"

// ---------------------------------------------------------------------------------------------
// What changed after an app update

data class UpdateChange(
    val packageName: String,
    val fromVersion: String,
    val toVersion: String,
    val atMs: Long,
    /** Tracker companies seen after the update that never appeared in the weeks before. */
    val newTrackerCompanies: List<String>,
    /** Tracker companies that stopped appearing. */
    val goneTrackerCompanies: List<String>,
    /** Domains (registrable) contacted for the first time after the update. */
    val newDomains: List<String>,
)

object UpdateDiff {
    /**
     * Compares what each updated app talked to in [after] (default 48 h) after an update with the
     * [before] window before it. Only versions whose after-window has started are compared.
     */
    fun compute(
        versions: List<AppVersion>,
        flows: List<Flow>,
        after: Long = 48 * HOUR,
        before: Long = 14 * DAY,
    ): List<UpdateChange> {
        val byPkg = flows.groupBy { it.packageName }
        val out = ArrayList<UpdateChange>()
        for ((pkg, vs) in versions.groupBy { it.packageName }) {
            val sorted = vs.sortedBy { it.sinceMs }
            for (i in 1 until sorted.size) {
                val prev = sorted[i - 1]; val cur = sorted[i]
                val appFlows = byPkg[pkg] ?: continue
                val pre = appFlows.filter { it.startMs in (cur.sinceMs - before) until cur.sinceMs }
                val post = appFlows.filter { it.startMs in cur.sinceMs until (cur.sinceMs + after) }
                if (pre.isEmpty() || post.isEmpty()) continue
                val preCompanies = pre.filter { it.isTracker }.map { it.owner }.toSet()
                val postCompanies = post.filter { it.isTracker }.map { it.owner }.toSet()
                val preDomains = pre.mapNotNull { it.host?.let(Domains::registrable) }.toSet()
                val postDomains = post.mapNotNull { it.host?.let(Domains::registrable) }.toSet()
                out += UpdateChange(
                    pkg, prev.versionName, cur.versionName, cur.sinceMs,
                    (postCompanies - preCompanies).sorted(),
                    (preCompanies - postCompanies).sorted(),
                    (postDomains - preDomains).sorted(),
                )
            }
        }
        return out
    }

    fun alert(change: UpdateChange, appLabel: String): Alert? {
        if (change.newTrackerCompanies.isEmpty()) return null
        val names = change.newTrackerCompanies
        val list = if (names.size <= 3) names.joinToString(", ") else names.take(3).joinToString(", ") + " and ${names.size - 3} more"
        return Alert(
            key = "update:${change.packageName}:${change.toVersion}",
            kind = AlertKind.NEW_TRACKERS_AFTER_UPDATE,
            severity = if (names.size >= 3) Severity.WARNING else Severity.NOTICE,
            atMs = change.atMs,
            packageName = change.packageName,
            title = "$appLabel added ${Format.plural(names.size, "tracker")} in its update",
            body = "Since version ${change.toVersion}, $appLabel talks to $list. It didn't before the update.",
            actions = listOf(AlertAction.BLOCK_COMPANY, AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// The night timeline

data class HourBucket(val hour: Int, val screenOnBytes: Long, val screenOffBytes: Long, val connections: Int)

data class NightApp(val packageName: String, val bytesUp: Long, val bytesDown: Long, val connections: Int, val firstMs: Long, val lastMs: Long)

data class NightReport(
    val dayStartMs: Long,
    val hours: List<HourBucket>,
    /** Apps that used the network with the screen off in the quiet hours, most data first. */
    val quietHourApps: List<NightApp>,
    val quietFrom: Int,
    val quietTo: Int,
    /** The quiet stretch itself (the person's sleep, or their fixed quiet hours). */
    val quiet: Span = Span(0, 0),
)

object NightTimeline {
    /** [dayStartMs] is local midnight of the day to show; quiet hours default to 1 AM to 5 AM. */
    fun build(flows: List<Flow>, dayStartMs: Long, zone: ZoneId, quietFrom: Int = 1, quietTo: Int = 5): NightReport {
        val morning = Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate()
        val quiet = Sleep.fixedWindow(morning, zone, quietFrom, quietTo)
        return build(flows, Span(dayStartMs, dayStartMs + DAY), quiet, zone).copy(quietFrom = quietFrom, quietTo = quietTo)
    }

    /**
     * The 24-hour dial for [window] (each clock hour appears once), and the apps that went online with the
     * screen off during [quiet].
     */
    fun build(flows: List<Flow>, window: Span, quiet: Span, zone: ZoneId): NightReport {
        val on = LongArray(24); val off = LongArray(24); val n = IntArray(24)
        val busy = HashMap<String, MutableList<Flow>>()
        for (f in flows) {
            if (f.startMs < window.startMs || f.startMs >= window.endMs) continue
            val h = Instant.ofEpochMilli(f.startMs).atZone(zone).hour
            if (f.screenOn) on[h] += f.bytes else off[h] += f.bytes
            n[h]++
            if (!f.screenOn && f.startMs >= quiet.startMs && f.startMs < quiet.endMs && f.packageName != null) {
                busy.getOrPut(f.packageName) { ArrayList() } += f
            }
        }
        val apps = busy.map { (pkg, fs) ->
            NightApp(pkg, fs.sumOf { it.bytesUp }, fs.sumOf { it.bytesDown }, fs.size, fs.minOf { it.startMs }, fs.maxOf { it.endMs })
        }.sortedByDescending { it.bytesUp + it.bytesDown }
        val from = Instant.ofEpochMilli(quiet.startMs).atZone(zone).hour
        val to = Instant.ofEpochMilli(quiet.endMs).atZone(zone).hour
        return NightReport(window.startMs, (0 until 24).map { HourBucket(it, on[it], off[it], n[it]) }, apps, from, to, quiet)
    }

    /** An alert when an app sent a lot while the phone sat unused at night. */
    fun alerts(report: NightReport, label: (String) -> String, uploadThreshold: Long = 1_000_000): List<Alert> =
        report.quietHourApps.filter { it.bytesUp >= uploadThreshold }.map { a ->
            Alert(
                key = "night:${a.packageName}:${report.dayStartMs}",
                kind = AlertKind.NIGHT_ACTIVITY,
                severity = if (a.bytesUp >= 20_000_000) Severity.WARNING else Severity.NOTICE,
                atMs = a.lastMs,
                packageName = a.packageName,
                title = "${label(a.packageName)} sent ${Format.bytes(a.bytesUp)} while you slept",
                body = "Between ${report.quietFrom} AM and ${report.quietTo} AM, with the screen off, " +
                    "${label(a.packageName)} made ${Format.plural(a.connections, "connection")} and uploaded ${Format.bytes(a.bytesUp)}.",
                actions = listOf(AlertAction.BLOCK_APP, AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE),
            )
        }
}

// ---------------------------------------------------------------------------------------------
// Upload bursts, loan-app pattern, permission-then-upload

data class UploadBurst(
    val packageName: String,
    val startMs: Long,
    val endMs: Long,
    val bytesUp: Long,
    val bytesDown: Long,
    val topDestination: String,
    val topOwner: String,
    val countryCode: String?,
    val unknownServer: Boolean,
)

object Bursts {
    /**
     * Finds windows where an app sent much more than it received: the shape of a contacts, photo
     * or SMS dump. Window [windowMs] (5 min), at least [minUp] bytes up and [ratio]× more up than down.
     */
    fun find(flows: List<Flow>, windowMs: Long = 5 * MIN, minUp: Long = 1_000_000, ratio: Double = 3.0): List<UploadBurst> {
        val out = ArrayList<UploadBurst>()
        for ((pkg, fs) in flows.filter { it.packageName != null && !it.blocked }.groupBy { it.packageName!! }) {
            val sorted = fs.sortedBy { it.startMs }
            var i = 0
            while (i < sorted.size) {
                val start = sorted[i].startMs
                var j = i
                var up = 0L; var down = 0L
                while (j < sorted.size && sorted[j].startMs < start + windowMs) { up += sorted[j].bytesUp; down += sorted[j].bytesDown; j++ }
                if (up >= minUp && up >= down * ratio) {
                    val window = sorted.subList(i, j)
                    val top = window.groupBy { it.host?.let(Domains::registrable) ?: it.ip }.maxByOrNull { e -> e.value.sumOf { it.bytesUp } }!!
                    val topFlow = top.value.maxByOrNull { it.bytesUp }!!
                    out += UploadBurst(pkg, start, window.maxOf { it.endMs }, up, down, top.key, topFlow.owner, topFlow.countryCode, topFlow.toUnknownServer())
                    i = j
                } else i++
            }
        }
        return out
    }
}

/** A permission the person granted, noticed by comparing snapshots of granted permissions. */
data class PermissionGrant(val packageName: String, val permission: String, val atMs: Long)

object SafetyRules {
    private val LOAN_PERMS = setOf(Perm.CONTACTS, Perm.SMS, Perm.CALL_LOG, Perm.PHOTOS, Perm.FILES)

    /**
     * The pattern behind instant-loan harassment: a recently installed app with access to contacts,
     * SMS, call log or photos that then uploads a burst to a server we can't name.
     */
    fun loanAppAlerts(
        apps: List<AppInfo>,
        bursts: List<UploadBurst>,
        nowMs: Long,
        countryName: (String?) -> String,
        newAppDays: Int = 14,
    ): List<Alert> {
        val byPkg = apps.associateBy { it.packageName }
        return bursts.mapNotNull { b ->
            val app = byPkg[b.packageName] ?: return@mapNotNull null
            if (app.isSystem) return@mapNotNull null
            val perms = app.permissions intersect LOAN_PERMS
            if (perms.isEmpty() || !b.unknownServer) return@mapNotNull null
            if (nowMs - app.firstInstallMs > newAppDays * DAY) return@mapNotNull null
            val permText = perms.map(Perm::label).sorted().joinToString(", ")
            Alert(
                key = "loan:${app.packageName}:${b.startMs / HOUR}",
                kind = AlertKind.LOAN_APP_PATTERN,
                severity = Severity.DANGER,
                atMs = b.endMs,
                packageName = app.packageName,
                title = "${app.label} uploaded ${Format.bytes(b.bytesUp)} to an unknown server${countryPhrase(b.countryCode, countryName)}",
                body = "${app.label} was installed ${daysAgo(nowMs, app.firstInstallMs)}, can read your $permText, " +
                    "and just sent ${Format.bytes(b.bytesUp)} to ${b.topDestination}. Instant-loan apps that harass people " +
                    "work this way. You can block it now and review its permissions.",
                actions = listOf(AlertAction.BLOCK_APP, AlertAction.OPEN_SETTINGS, AlertAction.UNINSTALL, AlertAction.IGNORE),
            )
        }
    }

    /** Upload of [minUp] or more within [withinMs] after a personal-data permission was granted. */
    fun permissionThenUpload(
        grants: List<PermissionGrant>,
        flows: List<Flow>,
        label: (String) -> String,
        withinMs: Long = 10 * MIN,
        minUp: Long = 300_000,
    ): List<Alert> = grants.filter { it.permission in Perm.PERSONAL }.mapNotNull { g ->
        val after = flows.filter { it.packageName == g.packageName && it.startMs in g.atMs..(g.atMs + withinMs) && !it.blocked }
        val up = after.sumOf { it.bytesUp }
        if (up < minUp) return@mapNotNull null
        val top = after.maxByOrNull { it.bytesUp }!!
        val mins = ((top.startMs - g.atMs) / MIN).coerceAtLeast(1)
        Alert(
            key = "permup:${g.packageName}:${g.permission}:${g.atMs}",
            kind = AlertKind.PERMISSION_THEN_UPLOAD,
            severity = if (top.toUnknownServer()) Severity.WARNING else Severity.NOTICE,
            atMs = top.endMs,
            packageName = g.packageName,
            title = "${label(g.packageName)} sent ${Format.bytes(up)} right after you allowed ${Perm.label(g.permission)}",
            body = "$mins min after you gave ${label(g.packageName)} access to ${Perm.label(g.permission)}, it uploaded " +
                "${Format.bytes(up)}, mostly to ${top.label} (${top.owner}).",
            actions = listOf(AlertAction.OPEN_SETTINGS, AlertAction.BLOCK_APP, AlertAction.IGNORE),
        )
    }

    /** Connections to servers named in stalkerware research, and names that look machine-generated. */
    fun destinationAlerts(flows: List<Flow>, label: (String) -> String): List<Alert> {
        val out = ArrayList<Alert>()
        for (f in flows.filter { it.stalkerware }.distinctBy { it.packageName to it.label }) {
            out += Alert(
                key = "badhost:${f.packageName}:${f.label}",
                kind = AlertKind.KNOWN_BAD_SERVER, severity = Severity.DANGER, atMs = f.startMs, packageName = f.packageName,
                title = "${f.packageName?.let(label) ?: "An app"} contacted a known spyware server",
                body = "${f.label} is listed by stalkerware researchers as a server used by spy apps. " +
                    "If you didn't install a monitoring app yourself, run the safety scan.",
                actions = listOf(AlertAction.BLOCK_APP, AlertAction.UNINSTALL, AlertAction.IGNORE),
            )
        }
        for (f in flows.filter { it.randomName && !it.stalkerware }.distinctBy { it.packageName to it.host?.let(Domains::registrable) }) {
            out += Alert(
                key = "random:${f.packageName}:${f.host?.let(Domains::registrable)}",
                kind = AlertKind.RANDOM_DOMAIN, severity = Severity.NOTICE, atMs = f.startMs, packageName = f.packageName,
                title = "${f.packageName?.let(label) ?: "An app"} contacted an odd-looking address",
                body = "${f.label} looks machine-generated. Real services rarely use names like this; malware often does.",
                actions = listOf(AlertAction.BLOCK_APP, AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE),
            )
        }
        return out
    }

    private fun daysAgo(now: Long, then: Long): String {
        val d = ((now - then) / DAY).toInt()
        return when (d) { 0 -> "today"; 1 -> "yesterday"; else -> "$d days ago" }
    }
}

// ---------------------------------------------------------------------------------------------
// Stalkerware check

data class ScanFinding(val packageName: String, val appLabel: String, val severity: Severity, val reasons: List<String>)

data class ScanResult(val atMs: Long, val appsChecked: Int, val findings: List<ScanFinding>) {
    val clean get() = findings.none { it.severity >= Severity.WARNING }
    val headline get() = when {
        findings.any { it.severity == Severity.DANGER } -> "Spyware found on this phone"
        findings.any { it.severity == Severity.WARNING } -> "${Format.plural(findings.count { it.severity >= Severity.WARNING }, "app")} need a look"
        else -> "No spyware found"
    }
}

object StalkerwareScan {
    /**
     * Checks every app against the stalkerware list and for the signs spy apps share: hidden icon,
     * accessibility or device-admin control, notification reading, and sending with the screen off.
     */
    fun run(apps: List<AppInfo>, db: StalkerwareDb, recentFlows: List<Flow>, nowMs: Long): ScanResult {
        val offUp = recentFlows.filter { !it.screenOn && it.packageName != null }.groupBy { it.packageName!! }.mapValues { e -> e.value.sumOf { it.bytesUp } }
        val findings = ArrayList<ScanFinding>()
        for (a in apps) {
            val reasons = ArrayList<String>()
            var sev = Severity.INFO
            db.byPackage(a.packageName)?.let { reasons += "Listed as ${it.type} (${it.appName})"; sev = Severity.DANGER }
            a.certSha1?.let { c -> db.byCertificate(c)?.let { reasons += "Signed by the maker of ${it.appName}"; sev = Severity.DANGER } }
            if (a.isSystem) {
                if (reasons.isNotEmpty()) findings += ScanFinding(a.packageName, a.label, sev, reasons)
                continue
            }
            var signs = 0
            if (a.hiddenFromLauncher) { reasons += "Has no icon in your app drawer"; signs++ }
            if (Perm.ACCESSIBILITY in a.permissions) { reasons += "Can read and control your screen (accessibility)"; signs++ }
            if (Perm.DEVICE_ADMIN in a.permissions) { reasons += "Is a device admin, which makes it hard to remove"; signs++ }
            if (Perm.NOTIFICATIONS_READ in a.permissions) { reasons += "Can read all your notifications"; signs++ }
            val spyPerms = a.permissions intersect setOf(Perm.SMS, Perm.CALL_LOG, Perm.MICROPHONE, Perm.LOCATION)
            if (spyPerms.size >= 3) { reasons += "Can read ${spyPerms.map(Perm::label).sorted().joinToString(", ")}"; signs++ }
            val off = offUp[a.packageName] ?: 0
            if (off >= 5_000_000) { reasons += "Uploaded ${Format.bytes(off)} with the screen off"; signs++ }
            if (a.installer == null) { reasons += "Was not installed from an app store"; if (signs > 0) signs++ }
            if (sev < Severity.DANGER) sev = when {
                signs >= 4 || (a.hiddenFromLauncher && (Perm.ACCESSIBILITY in a.permissions || Perm.DEVICE_ADMIN in a.permissions)) -> Severity.WARNING
                signs >= 2 -> Severity.NOTICE
                else -> Severity.INFO
            }
            if (sev >= Severity.NOTICE) findings += ScanFinding(a.packageName, a.label, sev, reasons)
        }
        return ScanResult(nowMs, apps.size, findings.sortedByDescending { it.severity })
    }
}

// ---------------------------------------------------------------------------------------------
// Normal pattern per app, first contacts, data budgets

object Baseline {
    /** True when [today] is far above the usual day in [daily] (past days' totals, any order). */
    fun isUnusual(today: Long, daily: List<Long>, minBytes: Long = 5_000_000): Boolean {
        if (today < minBytes || daily.count { it > 0 } < 3) return false
        val mean = daily.average()
        val sd = Math.sqrt(daily.sumOf { (it - mean) * (it - mean) } / daily.size)
        return today > mean + 3 * sd && today > mean * 3
    }

    fun alert(pkg: String, label: String, today: Long, usual: Long, todayStartMs: Long, atMs: Long) = Alert(
        key = "volume:$pkg:$todayStartMs", kind = AlertKind.UNUSUAL_VOLUME, severity = Severity.NOTICE,
        atMs = atMs, packageName = pkg,
        title = "$label uploaded far more than usual today",
        body = "$label sent ${Format.bytes(today)} today. On a normal day it sends about ${Format.bytes(usual)}.",
        actions = listOf(AlertAction.OPEN_APP_DETAIL, AlertAction.BLOCK_APP, AlertAction.IGNORE),
    )

    /**
     * Flags an app whose upload today is far above its usual day: more than the mean plus three
     * standard deviations of the last [days] days and at least [minBytes].
     */
    fun unusualVolume(
        flows: List<Flow>,
        todayStartMs: Long,
        label: (String) -> String,
        days: Int = 14,
        minBytes: Long = 5_000_000,
    ): List<Alert> {
        val out = ArrayList<Alert>()
        for ((pkg, fs) in flows.filter { it.packageName != null }.groupBy { it.packageName!! }) {
            val today = fs.filter { it.startMs >= todayStartMs }.sumOf { it.bytesUp }
            if (today < minBytes) continue
            val daily = (1..days).map { d ->
                val s = todayStartMs - d * DAY
                fs.filter { it.startMs in s until s + DAY }.sumOf { it.bytesUp }.toDouble()
            }
            if (!isUnusual(today, daily.map { it.toLong() })) continue
            out += alert(pkg, label(pkg), today, daily.average().toLong(), todayStartMs, fs.maxOf { it.endMs })
        }
        return out
    }
}

data class FirstContact(val packageName: String, val domain: String, val owner: String, val countryCode: String?, val atMs: Long, val isTracker: Boolean)

object FirstContacts {
    /** New (app, domain) pairs in [flows] that are not in [known]. [known] holds "pkg|domain" keys. */
    fun find(flows: List<Flow>, known: Set<String>): List<FirstContact> {
        val seen = HashSet(known)
        val out = ArrayList<FirstContact>()
        for (f in flows.sortedBy { it.startMs }) {
            val pkg = f.packageName ?: continue
            val domain = f.host?.let(Domains::registrable) ?: f.ip
            if (seen.add("$pkg|$domain")) out += FirstContact(pkg, domain, f.owner, f.countryCode, f.startMs, f.isTracker)
        }
        return out
    }

    fun key(pkg: String, domain: String) = "$pkg|$domain"
}

/** How a mobile plan hands out data. Covers prepaid packs (India and most of Asia and Africa) and monthly plans. */
enum class PlanKind { PER_DAY, PER_MONTH, UNLIMITED }

/**
 * The person's mobile data plan, in their own currency. One plan for whichever SIM carries mobile data.
 * Wi-Fi, a phone's hotspot and roaming are never taken out of it: they're shown on their own.
 */
data class Plan(
    /** What the plan costs for its whole validity (a prepaid pack) or for a month. 0 = don't show money. */
    val price: Double = 299.0,
    val gbPerDay: Double = 2.0,
    /** Validity of a prepaid pack, in days. */
    val days: Int = 28,
    val unlimited5g: Boolean = false,
    val kind: PlanKind = PlanKind.PER_DAY,
    val gbPerMonth: Double = 30.0,
    /** Day of the month the allowance starts again, 1 to 28. */
    val resetDay: Int = 1,
    val currency: String = "₹",
) {
    /** Data the price pays for, or null when there's no limit. */
    val allowanceGb: Double? get() = when (kind) {
        PlanKind.PER_DAY -> gbPerDay * days
        PlanKind.PER_MONTH -> gbPerMonth
        PlanKind.UNLIMITED -> null
    }
    /** Money is shown only when a gigabyte has a real price: a limited plan with a price. */
    val showsCost: Boolean get() = price > 0 && allowanceGb != null
    val pricePerGb: Double get() = allowanceGb?.let { if (price > 0) price / it.coerceAtLeast(0.1) else 0.0 } ?: 0.0
    fun cost(bytes: Long) = bytes / 1e9 * pricePerGb
    fun money(amount: Double) = Format.money(amount, currency)

    /** The allowance the ring on Pulse fills against: today's for a daily pack, the month's for a monthly plan. */
    val ringBytes: Long? get() = when (kind) {
        PlanKind.PER_DAY -> (gbPerDay * 1e9).toLong()
        PlanKind.PER_MONTH -> (gbPerMonth * 1e9).toLong()
        PlanKind.UNLIMITED -> null
    }

    /** When the current allowance started: midnight today for a daily pack, the last reset day for a monthly plan. */
    fun periodStart(nowMs: Long, zone: java.time.ZoneId): Long {
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val start = when (kind) {
            PlanKind.PER_MONTH -> {
                val d = resetDay.coerceIn(1, 28)
                if (today.dayOfMonth >= d) today.withDayOfMonth(d) else today.minusMonths(1).withDayOfMonth(d)
            }
            else -> today
        }
        return start.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** Whether data on this network comes out of the plan's allowance. Roaming and hotspot Wi-Fi are billed apart. */
    fun counts(net: com.urujlabs.trackermap.core.model.NetType) =
        net == com.urujlabs.trackermap.core.model.NetType.MOBILE || (net == com.urujlabs.trackermap.core.model.NetType.MOBILE_5G && !unlimited5g)
    /** Mobile data the plan doesn't count: 5G on an unlimited-5G plan. */
    fun free(net: com.urujlabs.trackermap.core.model.NetType) = net == com.urujlabs.trackermap.core.model.NetType.MOBILE_5G && unlimited5g
    /** What a per-app daily limit counts: all mobile data, roaming included, except free 5G. */
    fun countsForLimits(net: com.urujlabs.trackermap.core.model.NetType) = net.isMobile && !free(net)
}

data class BudgetState(val packageName: String, val limitBytes: Long, val usedBytes: Long) {
    val fraction get() = if (limitBytes <= 0) 0.0 else usedBytes.toDouble() / limitBytes
    val exceeded get() = limitBytes in 1..usedBytes
}

object Budgets {
    /** Mobile data used today per app, against the limits the person set (bytes per day). */
    fun check(limits: Map<String, Long>, flows: List<Flow>, todayStartMs: Long, plan: Plan = Plan()): List<BudgetState> =
        limits.map { (pkg, limit) ->
            val used = flows.filter { it.packageName == pkg && it.startMs >= todayStartMs && plan.countsForLimits(it.net) }
                .sumOf { it.bytes }
            BudgetState(pkg, limit, used)
        }

    fun alert(s: BudgetState, label: (String) -> String, plan: Plan, dayStartMs: Long, nowMs: Long) = Alert(
        key = "budget:${s.packageName}:$dayStartMs", kind = AlertKind.DATA_BUDGET, severity = Severity.NOTICE,
        atMs = nowMs, packageName = s.packageName,
        title = "${label(s.packageName)} used its ${Format.bytes(s.limitBytes)} for today",
        body = "${label(s.packageName)} has used ${Format.bytes(s.usedBytes)} of mobile data today" +
            (if (plan.showsCost) ", about ${plan.money(plan.cost(s.usedBytes))} of your plan" else "") +
            ". It's paused on mobile data until midnight.",
        actions = listOf(AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE),
    )
}
