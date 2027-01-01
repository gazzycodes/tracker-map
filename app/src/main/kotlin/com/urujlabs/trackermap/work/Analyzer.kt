package com.urujlabs.trackermap.work

import com.urujlabs.trackermap.Graph
import com.urujlabs.trackermap.apps.AppCatalog
import com.urujlabs.trackermap.core.insight.AppScore
import com.urujlabs.trackermap.core.insight.Baseline
import com.urujlabs.trackermap.core.insight.Budgets
import com.urujlabs.trackermap.core.insight.Bursts
import com.urujlabs.trackermap.core.insight.CrowdReport
import com.urujlabs.trackermap.core.insight.Coverage
import com.urujlabs.trackermap.core.insight.NightReport
import com.urujlabs.trackermap.core.insight.NightTimeline
import com.urujlabs.trackermap.core.insight.Sleep
import com.urujlabs.trackermap.core.insight.Span
import com.urujlabs.trackermap.core.insight.PermissionGrant
import com.urujlabs.trackermap.core.insight.Receipt
import com.urujlabs.trackermap.core.insight.ReceiptBuilder
import com.urujlabs.trackermap.core.insight.SafetyRules
import com.urujlabs.trackermap.core.insight.ScanResult
import com.urujlabs.trackermap.core.insight.Scores
import com.urujlabs.trackermap.core.insight.StalkerwareScan
import com.urujlabs.trackermap.core.insight.UpdateDiff
import com.urujlabs.trackermap.core.model.Alert
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.AppVersion
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.Severity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Runs the checks from the spec over stored connections and raises alerts. Called every 10
 * minutes while the VPN runs, on package changes, and every few hours from [AnalyzerJob].
 */
class Analyzer(private val graph: Graph) {
    private val db get() = graph.db
    private val zone: ZoneId get() = ZoneId.systemDefault()
    @Volatile private var lastSnapshot = 0L
    @Volatile var lastScan: ScanResult? = null
        private set

    private fun label(pkg: String) = graph.catalog.label(pkg)
    private fun countryName(cc: String?) = graph.intelOrEmpty.countries.name(cc)
    fun dayStart(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * Compares installed apps with what we saw last time: records new versions (for the update
     * check), newly granted permissions (for permission-then-upload) and quarantines new apps.
     */
    @Synchronized
    fun snapshotApps() {
        val now = System.currentTimeMillis()
        val before = db.storedApps()
        val firstRun = before.isEmpty()
        val current = graph.catalog.refresh()
        for (a in current.values) {
            val old = before[a.packageName]
            // Removed and installed again before we noticed the removal (or while monitoring was off):
            // a newer install time means it's a fresh install, which quarantine must catch too.
            val reinstalled = old != null && a.firstInstallMs > old.firstInstallMs + 1_000
            when {
                old == null || reinstalled -> {
                    db.addVersion(AppVersion(a.packageName, a.versionCode, a.versionName, if (firstRun) a.lastUpdateMs else maxOf(a.firstInstallMs, now - 60_000)))
                    if (!firstRun && !a.isSystem && graph.settings.now.quarantineNewApps && a.packageName != graph.context.packageName) {
                        db.setQuarantine(a.packageName, true, now)
                        graph.notifyRulesChanged()
                        raise(
                            Alert(
                                "quarantine:${a.packageName}:${a.firstInstallMs}", AlertKind.NEW_APP_QUARANTINED, Severity.NOTICE, now, a.packageName,
                                "${a.label} is in quarantine",
                                "You installed ${a.label}. It has no internet access until you let it out, so you can check what it asks for first.",
                                listOf(AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE),
                            ),
                        )
                    }
                }
                old.versionCode != a.versionCode ->
                    db.addVersion(AppVersion(a.packageName, a.versionCode, a.versionName, maxOf(a.lastUpdateMs, now - 10 * 60_000)))
            }
            if (old != null && !reinstalled && !firstRun) {
                for (p in a.permissions - old.permissions) db.addGrant(PermissionGrant(a.packageName, p, now))
            }
            if (old != a) db.saveApp(a)
        }
        for (gone in before.keys - current.keys) db.markRemoved(gone)
        lastSnapshot = now
    }

    fun onPackageChanged(@Suppress("UNUSED_PARAMETER") pkg: String, @Suppress("UNUSED_PARAMETER") action: String, @Suppress("UNUSED_PARAMETER") replacing: Boolean) {
        snapshotApps()
        run(full = false)
    }

    /** With [quietly], what it finds goes on the Alerts page without a notification, apart from danger. */
    @Synchronized
    fun run(full: Boolean, quietly: Boolean = false) {
        val now = System.currentTimeMillis()
        if (full || now - lastSnapshot > 5 * 60_000) snapshotApps()
        val prefs = graph.settings.now
        val today = dayStart(now)
        val apps = graph.catalog.apps.toList()
        val alerts = ArrayList<Alert>()

        // Safety: loan-app pattern, upload bursts after permissions, known-bad and odd servers.
        val recent = db.flows(now - 2 * HOUR)
        val bursts = Bursts.find(recent)
        alerts += SafetyRules.loanAppAlerts(apps, bursts, now, ::countryName)
        alerts += SafetyRules.permissionThenUpload(db.grants(now - 2 * HOUR), recent, ::label)
        alerts += SafetyRules.destinationAlerts(recent, ::label)
        for (a in apps) {
            val hit = graph.intelOrEmpty.stalkerware.byPackage(a.packageName)
                ?: a.certSha1?.let { graph.intelOrEmpty.stalkerware.byCertificate(it) } ?: continue
            alerts += Alert(
                "stalker:${a.packageName}", AlertKind.STALKERWARE_KNOWN, Severity.DANGER, now, a.packageName,
                "Spyware found: ${a.label}",
                "${a.label} matches ${hit.appName}, a known ${hit.type} app (${hit.evidence}). It can read messages, location and more. " +
                    "If you didn't install it yourself, someone else may have. Removing it alerts that person, so if you feel unsafe, " +
                    "talk to someone you trust first.",
                listOf(AlertAction.OPEN_SETTINGS, AlertAction.BLOCK_APP, AlertAction.IGNORE),
            )
        }

        // New trackers after updates in the last 3 days.
        for (pkg in db.versions(sinceMs = now - 3 * DAY).map { it.packageName }.toSet()) {
            val versions = db.versions(pkg)
            val since = versions.lastOrNull()?.sinceMs ?: continue
            val flows = db.flows(since - 14 * DAY, since + 48 * HOUR, pkg)
            for (c in UpdateDiff.compute(versions, flows)) {
                if (c.atMs >= now - 3 * DAY) UpdateDiff.alert(c, label(pkg))?.let { alerts += it }
            }
        }

        // Night activity, once the person is up (or the quiet hours are over).
        val night = night(now)
        if (night.over) alerts += NightTimeline.alerts(night.report, ::label)

        // Unusual upload volume compared with the app's normal days.
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(now)).totalSeconds * 1000L
        val todayIndex = (today + offset) / DAY
        for ((pkg, days) in db.dailyUpload(today - 14 * DAY, offset)) {
            val t = days[todayIndex] ?: continue
            val past = (1..14).map { days[todayIndex - it] ?: 0L }
            if (Baseline.isUnusual(t, past)) alerts += Baseline.alert(pkg, label(pkg), t, past.average().toLong(), today, now)
        }

        // Data budgets: pause the app on mobile data once it used its day's allowance.
        val budgets = db.budgets()
        if (budgets.isNotEmpty()) {
            val states = Budgets.check(budgets, db.flows(today), today, prefs.plan)
            val over = states.filter { it.exceeded }
            for (s in over) alerts += Budgets.alert(s, ::label, prefs.plan, today, now)
            if (over.isNotEmpty()) graph.notifyRulesChanged()
        }

        for (a in alerts) raise(a, quietly)

        if (full) {
            db.prune(now - graph.entitlements.historyDays * DAY)
            if (prefs.crowdOptIn && prefs.crowdServer.isNotBlank()) runCatching { CrowdClient(prefs.crowdServer).upload(crowdReports(now)) }
        }
    }

    /** Saves the alert and notifies once, honouring the person's notification choices. */
    private fun raise(a: Alert, quietly: Boolean = false) {
        if (!db.addAlert(a) || (quietly && a.severity != Severity.DANGER)) return
        val p = graph.settings.now
        val wanted = when (a.kind) {
            AlertKind.NEW_TRACKERS_AFTER_UPDATE -> p.notifyNewTrackers
            AlertKind.NIGHT_ACTIVITY, AlertKind.UNUSUAL_VOLUME -> p.notifyNight
            AlertKind.FIRST_CONTACT, AlertKind.RANDOM_DOMAIN -> false
            else -> p.notifySafety
        }
        // A muted app stays quiet, except for danger signs like spyware, which always notify.
        val muted = a.packageName != null && a.packageName in p.mutedApps && a.severity != com.urujlabs.trackermap.core.model.Severity.DANGER
        if (wanted && !muted) graph.notifier.post(a, a.packageName?.let(::label))
    }

    /** The full spyware check behind the Scan button. */
    fun scan(): ScanResult {
        snapshotApps()
        val now = System.currentTimeMillis()
        val r = StalkerwareScan.run(graph.catalog.apps.toList(), graph.intelOrEmpty.stalkerware, db.flows(now - 3 * DAY), now)
        for (f in r.findings.filter { it.severity >= Severity.WARNING }) {
            raise(
                Alert(
                    "scan:${f.packageName}:${f.severity}", if (f.severity == Severity.DANGER) AlertKind.STALKERWARE_KNOWN else AlertKind.STALKERWARE_SIGNS,
                    f.severity, now, f.packageName,
                    if (f.severity == Severity.DANGER) "Spyware found: ${f.appLabel}" else "${f.appLabel} behaves like spyware",
                    f.reasons.joinToString(". ") + ".",
                    listOf(AlertAction.OPEN_SETTINGS, AlertAction.BLOCK_APP, AlertAction.IGNORE),
                ),
            )
        }
        lastScan = r
        return r
    }

    fun scores(fromMs: Long): Map<String, AppScore> {
        val flows = db.flows(fromMs)
        return flows.filter { it.packageName != null }.groupBy { it.packageName!! }
            .mapValues { (pkg, fs) -> Scores.app(graph.catalog[pkg], pkg, fs) }
    }

    /** The night to show: the one that ended this morning, or the one before if it's not yet 5 AM. */
    data class Night(
        val report: NightReport,
        /** True if the quiet stretch is the person's real sleep (screen off), false for fixed quiet hours. */
        val fromSleep: Boolean,
        val coverage: Coverage,
        val isLastNight: Boolean,
        /** The night has ended: they're up, or the quiet hours are over. */
        val over: Boolean,
    )

    fun night(now: Long): Night {
        val p = graph.settings.now
        val nowDate = Instant.ofEpochMilli(now).atZone(zone)
        val morning = if (nowDate.hour < 5) nowDate.toLocalDate().minusDays(1) else nowDate.toLocalDate()
        val window = Sleep.nightWindow(morning, zone)
        val seen = Span(window.startMs, minOf(window.endMs, now))
        val events = db.deviceEvents(window.startMs - DAY, window.endMs)
        val sleep = if (p.nightAuto) Sleep.find(events, seen) else null
        val quiet = sleep ?: Sleep.fixedWindow(morning, zone, p.quietFromHour, p.quietToHour)
        val clipped = Span(quiet.startMs, minOf(quiet.endMs, now))
        val report = NightTimeline.build(db.flows(window.startMs, window.endMs), window, quiet, zone)
        val awake = sleep != null && sleep.endMs < now - 60_000
        return Night(
            report, sleep != null, Sleep.coverage(events, clipped),
            isLastNight = morning == nowDate.toLocalDate(),
            over = awake || (sleep == null && now >= quiet.endMs),
        )
    }

    fun receipt(dayStartMs: Long): Receipt {
        // To the next midnight by calendar: a day is 23 or 25 hours long when clocks change. Counted as Pulse counts.
        val nextDay = Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val flows = db.flows(dayStartMs, nextDay).filter { !it.neverUsed }
        val scores = flows.filter { it.packageName != null && !isSystem(it.packageName!!) }.groupBy { it.packageName!! }
            .map { (pkg, fs) -> Scores.app(graph.catalog[pkg], pkg, fs) }
        val label = LocalDate.ofEpochDay(Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate().toEpochDay())
            .format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
        val p = graph.settings.now
        return ReceiptBuilder.build(label, flows, ::label, ::countryName, p.plan, Scores.phone(scores, flows)) { f ->
            val h = Instant.ofEpochMilli(f.startMs).atZone(zone).hour
            if (p.quietFromHour <= p.quietToHour) h in p.quietFromHour until p.quietToHour else h >= p.quietFromHour || h < p.quietToHour
        }
    }

    private fun isSystem(pkg: String) = pkg.startsWith("android.") || pkg == AppCatalog.SYSTEM_ANDROID || graph.catalog[pkg]?.isSystem == true

    /** One anonymous report per app version seen in the last day (only if the person opted in). */
    private fun crowdReports(now: Long): List<CrowdReport> {
        val flows: List<Flow> = db.flows(now - DAY)
        return flows.filter { it.packageName != null }.groupBy { it.packageName!! }.mapNotNull { (pkg, fs) ->
            val app = graph.catalog[pkg] ?: return@mapNotNull null
            if (app.isSystem) null else CrowdReport.from(app, fs, 1)
        }
    }

    companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
