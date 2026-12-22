package com.uruj.trackermap

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uruj.trackermap.core.insight.AppScore
import com.uruj.trackermap.core.insight.Format
import com.uruj.trackermap.core.insight.Coverage
import com.uruj.trackermap.core.insight.HistoryTotals
import com.uruj.trackermap.core.insight.Period
import com.uruj.trackermap.core.insight.Sleep
import com.uruj.trackermap.core.insight.Scores
import com.uruj.trackermap.core.insight.UpdateDiff
import com.uruj.trackermap.core.intel.Domains
import com.uruj.trackermap.core.model.Alert
import com.uruj.trackermap.core.model.AlertAction
import com.uruj.trackermap.core.model.NetType
import com.uruj.trackermap.core.model.Perm
import com.uruj.trackermap.core.model.Severity
import com.uruj.trackermap.core.rules.BlockingLevel
import com.uruj.trackermap.core.rules.Target
import com.uruj.trackermap.core.rules.When
import com.uruj.trackermap.share.Share
import com.uruj.trackermap.ui.model.AlertUi
import com.uruj.trackermap.ui.model.AppControls
import com.uruj.trackermap.ui.model.AppDetailState
import com.uruj.trackermap.ui.model.AppRow
import com.uruj.trackermap.ui.model.AppSort
import com.uruj.trackermap.ui.model.CompanyNode
import com.uruj.trackermap.ui.model.DomainRow
import com.uruj.trackermap.ui.model.FindingUi
import com.uruj.trackermap.ui.model.FirstContactUi
import com.uruj.trackermap.ui.model.NightAppUi
import com.uruj.trackermap.ui.model.NightState
import com.uruj.trackermap.ui.model.PulseState
import com.uruj.trackermap.ui.model.ReceiptState
import com.uruj.trackermap.ui.model.ScanState
import com.uruj.trackermap.ui.model.SettingsState
import com.uruj.trackermap.ui.model.SystemScreen
import com.uruj.trackermap.ui.model.TodayKind
import com.uruj.trackermap.ui.model.UiActions
import com.uruj.trackermap.ui.model.VersionUi
import com.uruj.trackermap.ui.theme.Look
import com.uruj.trackermap.vpn.TrackerVpnService
import com.uruj.trackermap.vpn.VpnStatus
import com.uruj.trackermap.core.insight.PhoneMakers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** Things only the activity can do: show the VPN permission dialog, open another screen. */
sealed class UiEvent {
    class NeedVpnPermission(val intent: Intent) : UiEvent()
    class Launch(val intent: Intent) : UiEvent()
    class Toast(val text: String) : UiEvent()
    /** Ask where to save a backup file, suggesting [name]. */
    class CreateBackup(val name: String) : UiEvent()
    /** Ask which backup file to read. */
    object PickBackup : UiEvent()
}

/**
 * Feeds every screen from the database and the live hub. Plain ViewModel with the app graph,
 * so there's no injection framework to learn.
 */
class MainViewModel(private val app: Application) : ViewModel(), UiActions {
    // First, so that the start-up code below can use them.
    private val maker = PhoneMakers.detect(android.os.Build.MANUFACTURER, android.os.Build.BRAND)
    private val makerSteps = PhoneMakers.steps(maker)

    private val graph = TrackerMapApp.graph
    private val db = graph.db
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events

    private val _pulse = MutableStateFlow(PulseState())
    val pulse: StateFlow<PulseState> = _pulse.asStateFlow()
    private val _apps = MutableStateFlow<List<AppRow>>(emptyList())
    val apps: StateFlow<List<AppRow>> = _apps.asStateFlow()
    private val _sort = MutableStateFlow(AppSort.DATA)
    val sort: StateFlow<AppSort> = _sort.asStateFlow()
    // Show every app that went online by default; Google Play services and friends are often the busiest.
    private val _showSystem = MutableStateFlow(true)
    val showSystem: StateFlow<Boolean> = _showSystem.asStateFlow()
    private val _detail = MutableStateFlow<AppDetailState?>(null)
    val detail: StateFlow<AppDetailState?> = _detail.asStateFlow()
    private val _night = MutableStateFlow(NightState())
    val night: StateFlow<NightState> = _night.asStateFlow()
    private val _alerts = MutableStateFlow<List<AlertUi>>(emptyList())
    val alerts: StateFlow<List<AlertUi>> = _alerts.asStateFlow()
    private val _contacts = MutableStateFlow<List<FirstContactUi>>(emptyList())
    val contacts: StateFlow<List<FirstContactUi>> = _contacts.asStateFlow()
    private val _scan = MutableStateFlow(ScanState())
    val scan: StateFlow<ScanState> = _scan.asStateFlow()
    private val _receipt = MutableStateFlow(ReceiptState())
    val receipt: StateFlow<ReceiptState> = _receipt.asStateFlow()
    private val _settings = MutableStateFlow(SettingsState())
    val settings: StateFlow<SettingsState> = _settings.asStateFlow()
    val onboarded: StateFlow<Boolean> get() = _onboarded
    private val _onboarded = MutableStateFlow(graph.settings.now.onboarded)
    private val _setupDone = MutableStateFlow(graph.settings.now.setupDone)
    val setupDone: StateFlow<Boolean> = _setupDone.asStateFlow()
    private val _dismissed = MutableStateFlow<List<AlertUi>>(emptyList())
    val dismissed: StateFlow<List<AlertUi>> = _dismissed.asStateFlow()
    private val _search = MutableStateFlow(com.uruj.trackermap.ui.model.SearchState())
    val search: StateFlow<com.uruj.trackermap.ui.model.SearchState> = _search.asStateFlow()
    private val _today = MutableStateFlow(com.uruj.trackermap.ui.model.TodayListState())
    val today: StateFlow<com.uruj.trackermap.ui.model.TodayListState> = _today.asStateFlow()
    private val _history = MutableStateFlow(com.uruj.trackermap.ui.model.HistoryUi())
    val history: StateFlow<com.uruj.trackermap.ui.model.HistoryUi> = _history.asStateFlow()
    private val totals = com.uruj.trackermap.data.History(graph.db)
    /** Whether the app is on screen. While it isn't, nothing here works out screens nobody sees. */
    private val onScreen = MutableStateFlow(true)
    private var searchJob: kotlinx.coroutines.Job? = null

    private var receiptDay = 0 // 0 = today, -1 = yesterday ...
    private var scoreCache: Map<String, AppScore> = emptyMap()

    init {
        viewModelScope.launch {
            onScreen.collectLatest { on -> if (on) graph.live.snapshot.collect { updatePulse() } }
        }
        // Settings shows Always-on VPN and the last stop, which change when monitoring starts or stops.
        viewModelScope.launch {
            var lastStatus: VpnStatus? = null
            graph.live.snapshot.collect { if (it.status != lastStatus) { lastStatus = it.status; refreshSettings() } }
        }
        // The world map comes from the offline data, which loads in the background: redraw once
        // it is ready, so the first screen's globe has land on it even before the VPN starts.
        viewModelScope.launch { graph.intel(); updatePulse() }
        viewModelScope.launch(Dispatchers.IO) {
            // Every 15 seconds while the app is on screen, at once when it comes back, and not at all in the background:
            // these read days of history, which would cost battery for nothing.
            onScreen.collectLatest { on ->
                while (on && isActive) {
                    // Right after a start the counters are here before the apps' names are: show them, and go round again
                    // the moment the names arrive rather than leaving raw app IDs up for 15 seconds.
                    val named = graph.namesReady
                    runCatching { refreshSlow() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    if (named) delay(15_000) else kotlinx.coroutines.withTimeoutOrNull(15_000) { graph.awaitNames() }
                }
            }
        }
        viewModelScope.launch { graph.settings.prefs.collect { refreshSettings() } }
        viewModelScope.launch(Dispatchers.IO) { graph.analyzer.lastScan?.let { showScan(it) } }
    }

    // ---------------------------------------------------------------------------------------------
    // Building screen state

    private fun alertUi(a: Alert) = AlertUi(
        a.key, a.kind, a.severity, a.title, a.body, Format.minutesAgo(System.currentTimeMillis(), a.atMs), a.packageName,
        a.packageName?.let { graph.catalog.label(it) }, a.actions,
    )

    /** Today's mobile data that the plan counts: 5G is left out on an unlimited-5G plan. */
    private fun counted(t: com.uruj.trackermap.vpn.Today) =
        if (graph.settings.now.unlimited5g) t.mobileBytes - t.mobile5gBytes else t.mobileBytes

    /**
     * Data the plan counted earlier in the current allowance, before today (a monthly plan only).
     * Read once from the database when the period, the day or the 5G setting changes.
     */
    // Nullable: the view model's init runs updatePulse before this line's own initializer would.
    @Volatile private var earlierInPeriod: Pair<String, Long>? = null

    private fun earlierInPeriodBytes(plan: com.uruj.trackermap.core.insight.Plan): Long {
        if (plan.kind != com.uruj.trackermap.core.insight.PlanKind.PER_MONTH) return 0
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val from = plan.periodStart(now, zone)
        val to = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val key = "$from|$to|${plan.unlimited5g}"
        val cached = earlierInPeriod
        if (cached != null && cached.first == key) return cached.second
        // Until the database answers, keep the last figure for the same period so the ring doesn't jump.
        val keep = cached?.takeIf { it.first.startsWith("$from|") && it.first.endsWith("|${plan.unlimited5g}") }?.second ?: 0L
        earlierInPeriod = key to keep
        viewModelScope.launch(Dispatchers.IO) {
            val nets = NetType.entries.filter { plan.counts(it) }
            val bytes = runCatching { if (to > from) graph.db.bytesOn(nets, from, to) else 0L }.getOrDefault(0L)
            earlierInPeriod = key to bytes
            withContext(Dispatchers.Main) { updatePulse() }
        }
        return keep
    }

    private fun updatePulse() {
        val s = graph.live.snapshot.value
        val intel = graph.intelOrEmpty
        val t = s.today
        val plan = graph.settings.now.plan
        val alerts = _alerts.value
        _pulse.value = PulseState(
            vpnOn = s.status == VpnStatus.ON,
            starting = s.status == VpnStatus.STARTING,
            vpnProblem = s.error.takeIf { s.status == VpnStatus.ERROR },
            connections = t.connections, trackers = t.trackers, blocked = t.blocked,
            companies = t.companies.size, countries = t.countries.size, apps = t.apps.size,
            upRate = s.upRate, downRate = s.downRate, todayBytes = t.bytes,
            mobileBytes = counted(t), free5gBytes = t.mobileBytes - counted(t),
            roamingBytes = t.roamingBytes, hotspotWifiBytes = t.hotspotWifiBytes,
            mobileCost = plan.takeIf { it.showsCost }?.let { it.money(it.cost(counted(t))) },
            periodBytes = counted(t) + earlierInPeriodBytes(plan),
            ringBytes = plan.ringBytes ?: 0,
            periodLabel = when (plan.kind) {
                com.uruj.trackermap.core.insight.PlanKind.PER_DAY -> "today"
                com.uruj.trackermap.core.insight.PlanKind.PER_MONTH -> "this month"
                com.uruj.trackermap.core.insight.PlanKind.UNLIMITED -> ""
            },
            phoneScore = _pulse.value.phoneScore,
            topApps = _pulse.value.topApps, topAppsTotal = _pulse.value.topAppsTotal,
            arcs = s.arcs,
            topAlerts = alerts.sortedWith(compareByDescending<AlertUi> { it.severity }).take(3),
            feed = s.feed,
            privateDnsWarning = s.privateDns && !graph.settings.now.privateDnsNoteHidden,
            use24h = android.text.format.DateFormat.is24HourFormat(app),
            landLat = intel.land.lat, landLon = intel.land.lon,
        )
    }

    /** Things that come from the database: refreshed every 15 s and after actions. */
    private suspend fun refreshSlow() {
        val now = System.currentTimeMillis()
        val today = graph.analyzer.dayStart(now)
        refreshAlerts()
        scoreCache = graph.analyzer.scores(now - 7 * DAY)
        val saved = db.flows(today)
        // With monitoring off nothing counts live, so today's numbers come from what was saved.
        if (graph.live.snapshot.value.status.let { it != VpnStatus.ON && it != VpnStatus.STARTING })
            graph.live.setTodayWhileOff(com.uruj.trackermap.vpn.Today.of(today, saved))
        val todayFlows = saved.filter { !it.neverUsed }
        val phone = scoreCache.values.filter { !isSystem(it.packageName) }.takeIf { it.isNotEmpty() }?.let { Scores.phone(it, todayFlows) }
        val ranked = com.uruj.trackermap.core.insight.TopApps.rank(todayFlows)
        val top = ranked.take(TOP_APPS).map { d ->
            com.uruj.trackermap.ui.model.TopAppUi(d.packageName, graph.catalog.label(d.packageName), d.trackers, d.blockedTrackers, d.companies, d.bytes)
        }
        withContext(Dispatchers.Main) {
            _pulse.value = _pulse.value.copy(phoneScore = phone, topApps = top, topAppsTotal = ranked.size); updatePulse()
        }
        refreshApps(now)
        refreshNight(now)
        refreshReceipt()
        _contacts.value = db.contacts(now - 2 * DAY, 100).map { c ->
            val country = graph.intelOrEmpty.countries[c.cc]
            FirstContactUi(graph.catalog.label(c.pkg), c.domain, c.owner, country?.flag ?: "🌐", Format.minutesAgo(now, c.atMs), c.tracker, c.pkg)
        }
        _detail.value?.let { loadDetail(it.pkg) }
        _today.value.kind?.let { loadToday(it) }
        _history.value.period.takeIf { it != Period.TODAY }?.let { loadHistory(it) }
    }

    fun screenShown(shown: Boolean) { onScreen.value = shown }

    override fun setPeriod(period: Period) {
        // Keep the last numbers up, marked as loading, so the card doesn't jump while the new ones are added up.
        _history.value = _history.value.copy(period = period, loading = period != Period.TODAY)
        if (period != Period.TODAY) io { loadHistory(period) }
    }

    private fun loadHistory(period: Period) {
        val now = System.currentTimeMillis()
        val z = zone
        val v = HistoryTotals.view(period, HistoryTotals.day(now, z), totals.days(now, z))
        val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val long = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        val weekday = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        fun span(a: java.time.LocalDate, b: java.time.LocalDate) = when {
            a == b -> a.format(weekday)
            a.year == b.year -> "${a.format(short)} to ${b.format(short)}"
            else -> "${a.format(long)} to ${b.format(long)}"
        }
        val ui = com.uruj.trackermap.ui.model.HistoryUi(
            period = period, loading = false,
            connections = v.totals.connections, trackers = v.totals.trackers, blocked = v.totals.blocked,
            bytes = v.totals.bytes, mobileBytes = v.totals.mobileBytes,
            companies = db.distinctSince(com.uruj.trackermap.data.Db.SEEN_COMPANY, v.from, z),
            countries = db.distinctSince(com.uruj.trackermap.data.Db.SEEN_COUNTRY, v.from, z),
            range = if (v.from == v.to) v.to.format(long) else if (v.from.year == v.to.year) "${v.from.format(short)} to ${v.to.format(long)}" else "${v.from.format(long)} to ${v.to.format(long)}",
            since = when {
                v.firstDay == null -> "Nothing recorded yet. Turn on monitoring and this fills in."
                v.partial -> "Your history starts on ${v.firstDay!!.format(long)}."
                else -> null
            },
            bars = v.bars.map { b ->
                com.uruj.trackermap.ui.model.HistoryBarUi(b.label, span(b.from, b.to), b.totals.connections, b.totals.trackers, b.totals.blocked, b.totals.bytes, b.recorded)
            },
        )
        if (_history.value.period == period) _history.value = ui
    }

    /** Background system parts with no icon in the launcher. Preinstalled apps you open (Photos, Chrome) are not. */
    private fun isSystem(pkg: String): Boolean {
        if (pkg.startsWith("android")) return true
        val info = graph.catalog[pkg] ?: return true
        return info.isSystem && info.hiddenFromLauncher
    }

    private fun refreshApps(now: Long) {
        val from = now - 7 * DAY
        val totals = db.appTotals(from)
        val rules = db.rules()
        val quarantined = db.quarantined()
        // Only call something a change once we know what normal looks like for that app: a version we saw
        // replace an older one, or a tracker that showed up after a full day of watching the app.
        val updated = db.versionChanges(now - 3 * DAY).keys
        val firstSeen = db.firstContactByApp()
        val newTracker = db.contacts(now - DAY, 500)
            .filter { c -> c.tracker && c.atMs - (firstSeen[c.pkg] ?: c.atMs) >= DAY }.map { it.pkg }.toSet()
        // The sparkline covers the last 24 hours, or only the time since monitoring started when that is shorter,
        // so a first day doesn't draw as a flat line with one spike at the end.
        val sparkFrom = maxOf(now - DAY, minOf(db.firstFlowAt() ?: now - DAY, now - 24 * 60_000L))
        val sparkSlot = ((now - sparkFrom) / 24).coerceAtLeast(60_000L)
        val rows = totals.map { t ->
            val info = graph.catalog[t.pkg]
            val score = scoreCache[t.pkg]
            AppRow(
                pkg = t.pkg, label = graph.catalog.label(t.pkg), isSystem = isSystem(t.pkg),
                score = score?.score ?: 100, grade = score?.grade ?: "A",
                bytesUp = t.up, bytesDown = t.down, trackers = score?.trackerCompanies ?: 0, companies = t.companies,
                lastSeenMs = t.lastMs, lastSeenText = Format.minutesAgo(now, t.lastMs),
                spark = db.appSparkline(t.pkg, sparkFrom, 24, sparkSlot).toList(),
                blocked = rules.any { r -> !r.allow && r.forApp == null && (r.target as? Target.App)?.packageName == t.pkg && r.whenever == When.ALWAYS },
                quarantined = t.pkg in quarantined,
                change = when {
                    info?.isSystem == true -> null
                    t.pkg in newTracker -> "new tracker"
                    t.pkg in updated -> "updated"
                    else -> null
                },
            )
        }
        _apps.value = sortApps(rows)
    }

    private fun sortApps(rows: List<AppRow>): List<AppRow> {
        val visible = if (_showSystem.value) rows else rows.filter { !it.isSystem }
        return when (_sort.value) {
            AppSort.DATA -> visible.sortedByDescending { it.bytesUp + it.bytesDown }
            AppSort.RISK -> visible.sortedBy { it.score }
            AppSort.NEWEST_CHANGE -> visible.sortedWith(compareByDescending<AppRow> { it.changed }.thenByDescending { it.lastSeenMs })
            AppSort.TRACKERS -> visible.sortedByDescending { it.trackers }
        }
    }

    private fun refreshNight(now: Long) {
        val p = graph.settings.now
        val night = graph.analyzer.night(now)
        val r = night.report
        val fmt = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(app)) "HH:mm" else "h:mm a", Locale.ENGLISH)
        val dayLabel = if (night.isLastNight) "Last night" else "The night before"
        val span = "${fmt.format(Date(r.quiet.startMs))} to ${fmt.format(Date(r.quiet.endMs))}"
        val stillAsleep = night.fromSleep && !night.over
        val subtitle = when {
            stillAsleep -> "Tonight · screen off since ${fmt.format(Date(r.quiet.startMs))}"
            night.fromSleep -> "$dayLabel · screen off $span"
            else -> "$dayLabel · quiet hours $span"
        }
        val firstWatch = graph.db.firstContactByApp().values.minOrNull()
        val emptyText = when {
            night.coverage == Coverage.NONE && (firstWatch == null || firstWatch > r.quiet.startMs) ->
                "Your first night is still to come. Leave monitoring on overnight, and in the morning you'll see which apps used the internet while you slept."
            night.coverage == Coverage.NONE ->
                "Monitoring was off during this time, so there's nothing to show. Leave it on overnight to see what your phone does while you sleep."
            stillAsleep -> "Nothing has used the internet with the screen off so far."
            night.fromSleep -> "Nothing used the internet while your screen was off. A quiet night."
            else -> "Nothing used the internet with the screen off in the quiet hours."
        }
        val note = when {
            night.coverage == Coverage.PARTIAL -> "Monitoring was off for part of this time, so some activity may be missing."
            p.nightAuto && !night.fromSleep && night.coverage != Coverage.NONE ->
                "Your screen wasn't off for 2 hours or more last night, so these are your set quiet hours."
            else -> null
        }
        _night.value = NightState(
            dayLabel = dayLabel,
            hours = r.hours,
            quietFrom = Sleep.hourOfDay(r.quiet.startMs, zone), quietTo = Sleep.hourOfDay(r.quiet.endMs, zone),
            subtitle = subtitle, emptyText = emptyText, note = note, fromSleep = night.fromSleep,
            auto = p.nightAuto, fixedFromHour = p.quietFromHour, fixedToHour = p.quietToHour,
            apps = r.quietHourApps.map { a -> NightAppUi(a.packageName, graph.catalog.label(a.packageName), a.bytesUp, a.bytesDown, a.connections, "${fmt.format(Date(a.firstMs))} to ${fmt.format(Date(a.lastMs))}") },
            screenOffBytes = r.hours.sumOf { it.screenOffBytes },
            screenOffHours = r.hours.filter { it.screenOffBytes > it.screenOnBytes && it.connections > 0 }.map { it.hour }.toSet(),
        )
    }

    private fun refreshReceipt() {
        val now = System.currentTimeMillis()
        val z = zone
        // By calendar, not by 24 hours: days are 23 or 25 hours long when clocks change.
        val today = HistoryTotals.day(now, z)
        val first = HistoryTotals.day(db.firstFlowAt() ?: now, z)
        // Quick taps on "Day before" can run ahead of what is on screen: never past the first day there is.
        receiptDay = receiptDay.coerceIn(minOf(0, java.time.temporal.ChronoUnit.DAYS.between(today, first).toInt()), 0)
        val day = today.plusDays(receiptDay.toLong()).atStartOfDay(z).toInstant().toEpochMilli()
        val r = graph.analyzer.receipt(day)
        _receipt.value = ReceiptState(r, weeklyText(now), hasEarlier = (db.firstFlowAt() ?: now) < day, hasLater = receiptDay < 0)
    }

    private var weekly: Pair<Long, String?> = 0L to null

    /** The last 7 days in a few lines: new trackers, who was busy with the screen off, data used. Worked out every 10 minutes. */
    private fun weeklyText(now: Long): String? {
        if (now - weekly.first < 10 * 60_000L) return weekly.second
        val from = now - 7 * DAY
        val flows = db.flows(from)
        val text = if (flows.isEmpty()) null else {
            val newTrackers = db.contacts(from, 5_000).filter { it.tracker }
            val trackerApps = newTrackers.map { it.pkg }.distinct()
            val night = flows.filter { !it.screenOn && it.bytesUp > 0 && it.packageName?.let { p -> !isSystem(p) } == true }
                .groupBy { it.packageName!! }.mapValues { (_, v) -> v.sumOf { it.bytesUp } }
                .entries.sortedByDescending { it.value }.take(3)
            val mobile = flows.filter { it.net.isMobile }.sumOf { it.bytes }
            buildList {
                add(
                    if (newTrackers.isEmpty()) "No new trackers this week."
                    else "${Format.plural(newTrackers.size, "new tracker server")} in ${Format.plural(trackerApps.size, "app")}" +
                        trackerApps.take(3).joinToString(", ", " (", if (trackerApps.size > 3) ", …)" else ")") { graph.catalog.label(it) } + ".",
                )
                if (night.isNotEmpty()) add("Busiest with the screen off: " + night.joinToString(", ") { "${graph.catalog.label(it.key)} ${Format.bytes(it.value)} up" } + ".")
                add("Data used: ${Format.bytes(flows.sumOf { it.bytes })} in all, ${Format.bytes(mobile)} on mobile.")
                val blocked = flows.count { it.blocked }
                if (blocked > 0) add("Connections blocked: $blocked.")
            }.joinToString("\n")
        }
        weekly = now to text
        return text
    }

    override fun shareWeek() {
        val w = _receipt.value.weeklySummary ?: return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "My phone's week, from Tracker Map:\n$w")
        _events.tryEmit(UiEvent.Launch(Intent.createChooser(i, "Share your week").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
    }

    private fun loadDetail(pkg: String) {
        val now = System.currentTimeMillis()
        val info = graph.catalog[pkg]
        val all = db.flows(now - 7 * DAY, pkg = pkg)
        // Connections that never said a name or sent a byte (the losing half of an IPv6/IPv4 race) aren't servers it talks to.
        val flows = all.filter { it.host != null || it.bytesUp > 0 || it.blocked }
        val intel = graph.intelOrEmpty
        val rules = db.rules()
        fun appRule(w: When) = rules.any { !it.allow && it.forApp == null && (it.target as? Target.App)?.packageName == pkg && it.whenever == w }
        val blockedCompanies = rules.filter { !it.allow && (it.forApp == null || it.forApp == pkg) }.mapNotNull { (it.target as? Target.Company)?.companyId }.toSet()
        val companies = flows.groupBy { it.owner }.map { (owner, fs) ->
            CompanyNode(owner, fs.any { it.isTracker }, fs.firstNotNullOfOrNull { it.category }, fs.sumOf { it.bytes }, fs.size,
                fs.mapNotNull { it.countryCode }.distinct(), fs.firstNotNullOfOrNull { it.companyId }, fs.firstNotNullOfOrNull { it.companyId } in blockedCompanies,
                alsoServesApp = fs.any { it.isTracker } && fs.any { !it.isTracker && !it.blocked && it.bytes > 0 },
                isCdn = fs.any { it.category in CDN_CATEGORIES },
                isPrivateDns = fs.any { it.category == com.uruj.trackermap.vpn.PRIVATE_DNS_CATEGORY })
        }.sortedWith(compareByDescending<CompanyNode> { it.isTracker }.thenByDescending { it.connections })
        // An app's own analytics server keeps its full name, so it stands apart from the app's other servers.
        val domains = flows.groupBy { f -> f.host?.let { h -> if (Domains.isOwnAnalytics(h)) h.lowercase() else Domains.registrable(h) } ?: f.ip }.map { (d, fs) ->
            val c = intel.countries[fs.firstNotNullOfOrNull { it.countryCode }]
            val local = fs.first().isLocalNetwork
            DomainRow(d, fs.first().owner, if (local) "🏠" else c?.flag ?: "🌐",
                if (local) com.uruj.trackermap.core.intel.LocalNet.shortName(fs.first().ip, fs.first().port) else c?.name ?: "", fs.size, fs.sumOf { it.bytes }, fs.any { it.isTracker }, fs.all { it.blocked },
                ownAnalytics = fs.none { it.isTracker } && Domains.isOwnAnalytics(d))
        }.sortedByDescending { it.connections }
        val versions = db.versions(pkg)
        val changes = UpdateDiff.compute(versions, db.flows(now - 60 * DAY, pkg = pkg)).associateBy { it.toVersion }
        val versionUi = versions.asReversed().map { v ->
            val c = changes[v.versionName]
            VersionUi(v.versionName, Format.minutesAgo(now, v.sinceMs), c?.newTrackerCompanies.orEmpty(), c?.goneTrackerCompanies.orEmpty())
        }
        val plan = graph.settings.now.plan
        val mobile = flows.filter { plan.counts(it.net) }.sumOf { it.bytes }
        _detail.value = AppDetailState(
            pkg = pkg, label = graph.catalog.label(pkg), versionName = info?.versionName ?: "",
            installedText = info?.let { "Installed " + Format.minutesAgo(now, it.firstInstallMs) } ?: "",
            score = Scores.app(info, pkg, flows), companies = companies, domains = domains, versions = versionUi,
            permissions = info?.permissions?.map(Perm::label)?.sorted().orEmpty(),
            nightUpload = flows.filter { !it.screenOn }.sumOf { it.bytesUp },
            totalUp = flows.sumOf { it.bytesUp }, totalDown = flows.sumOf { it.bytesDown },
            mobileCost = plan.takeIf { it.showsCost }?.let { it.money(it.cost(mobile)) },
            controls = AppControls(
                blockedAlways = appRule(When.ALWAYS), blockedMobile = appRule(When.ON_MOBILE), blockedScreenOff = appRule(When.SCREEN_OFF),
                quarantined = pkg in db.quarantined(), budgetMb = ((db.budgets()[pkg] ?: 0L) / 1_000_000).toInt(),
                canBlockCompanies = StoreConfig.blockingLevel == BlockingLevel.FULL,
                alertsMuted = pkg in graph.settings.now.mutedApps,
            ),
            loading = false,
        )
    }

    private fun refreshSettings() {
        val p = graph.settings.now
        _onboarded.value = p.onboarded
        _setupDone.value = p.setupDone
        val tm = app.getSystemService(android.content.Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager?
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager?
        _settings.value = SettingsState(
            vpnOn = graph.live.snapshot.value.status == VpnStatus.ON,
            blockQuic = p.blockQuic, blockTrackers = p.blockTrackers,
            fullBlockingAvailable = StoreConfig.blockingLevel == BlockingLevel.FULL,
            quarantineNewApps = p.quarantineNewApps, planRupees = p.planRupees, planGbPerDay = p.planGbPerDay, planDays = p.planDays,
            planKind = p.planKind, planGbPerMonth = p.planGbPerMonth, planResetDay = p.planResetDay, currency = p.currency,
            unlimited5g = p.unlimited5g,
            phoneAccess = app.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == android.content.pm.PackageManager.PERMISSION_GRANTED,
            notifyNewTrackers = p.notifyNewTrackers, notifyNight = p.notifyNight, notifySafety = p.notifySafety,
            crowdOptIn = p.crowdOptIn, crowdServer = p.crowdServer, capturePcap = p.capturePcap,
            desktopServer = p.desktopServer,
            desktopAddress = if (p.desktopServer) com.uruj.trackermap.lan.LanServer.addressFor(p.desktopPin) else null,
            historyDays = graph.entitlements.historyDays, isPro = graph.entitlements.isPro,
            storeLabel = if (BuildConfig.STORE == "play") "Google Play" else "Open source",
            privateDnsWarning = graph.live.snapshot.value.privateDns,
            dataNotice = "Tracker data: AdGuard companies database, based on WhoTracks.Me (CC BY-SA 4.0). Spyware list: Echap stalkerware-indicators (CC BY 4.0). " +
                "Countries and networks: ip-location-db (public domain). Map: Natural Earth.",
            batteryExempt = power?.isIgnoringBatteryOptimizations(app.packageName) ?: true,
            alwaysOn = com.uruj.trackermap.vpn.TrackerVpnService.alwaysOn(),
            lastStop = com.uruj.trackermap.work.ExitReasons.record(app).let { com.uruj.trackermap.work.Recovery.summary(app) },
            makerName = if (makerSteps.isEmpty()) "" else maker.label,
            makerSteps = makerSteps.map { st ->
                com.uruj.trackermap.ui.model.MakerStepUi(st.title, st.how, st.openers.isNotEmpty() || st.fallback != PhoneMakers.Fallback.NONE)
            },
            makerHelpUrl = maker.helpSlug?.let { PhoneMakers.helpUrl(maker) },
            notificationsAllowed = androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled(),
            simCountry = runCatching { tm?.simCountryIso?.uppercase(Locale.ROOT) }.getOrNull().orEmpty(),
            carrier = runCatching { tm?.simOperatorName }.getOrNull().orEmpty(),
            mutedApps = p.mutedApps.size,
            look = Look.entries.firstOrNull { it.name == p.look } ?: Look.DARK,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Actions

    private fun io(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) { runCatching { block() } }
    private fun rulesChanged() { graph.notifyRulesChanged(); io { refreshSlow() } }

    override fun toggleVpn(on: Boolean) {
        if (!on) { TrackerVpnService.stop(app); return }
        val ask = VpnService.prepare(app)
        if (ask != null) _events.tryEmit(UiEvent.NeedVpnPermission(ask)) else TrackerVpnService.start(app)
    }

    fun vpnPermissionResult(granted: Boolean) {
        if (granted) TrackerVpnService.start(app) else _events.tryEmit(UiEvent.Toast("Tracker Map needs the VPN permission to see connections."))
    }

    override fun openApp(pkg: String) {
        _detail.value = AppDetailState(pkg, graph.catalog.label(pkg))
        io { loadDetail(pkg) }
    }

    override fun closeApp() { _detail.value = null }

    override fun setAppSort(sort: AppSort) { _sort.value = sort; _apps.value = sortApps(_apps.value); io { refreshApps(System.currentTimeMillis()) } }
    override fun setShowSystemApps(show: Boolean) { _showSystem.value = show; io { refreshApps(System.currentTimeMillis()) } }

    override fun blockApp(pkg: String, always: Boolean, mobile: Boolean, screenOff: Boolean) = io {
        for ((w, on) in listOf(When.ALWAYS to always, When.ON_MOBILE to mobile, When.SCREEN_OFF to screenOff)) {
            db.rules().filter { !it.allow && it.forApp == null && (it.target as? Target.App)?.packageName == pkg && it.whenever == w }.forEach { db.deleteRule(it.id) }
            if (on) db.addRule(Target.App(pkg), w)
        }
        rulesChanged()
    }.let { }

    override fun blockCompany(pkg: String?, companyId: String, name: String, block: Boolean) = io {
        db.rules().filter { (it.target as? Target.Company)?.companyId == companyId && it.forApp == pkg }.forEach { db.deleteRule(it.id) }
        if (block) db.addRule(Target.Company(companyId, name), When.ALWAYS, forApp = pkg)
        rulesChanged()
    }.let { }

    override fun setQuarantine(pkg: String, on: Boolean) = io { db.setQuarantine(pkg, on, System.currentTimeMillis()); rulesChanged() }.let { }

    override fun setBudget(pkg: String, mb: Int) = io { db.setBudget(pkg, if (mb <= 0) null else mb * 1_000_000L); rulesChanged() }.let { }

    override fun alertAction(key: String, action: AlertAction, pkg: String?) {
        when (action) {
            AlertAction.BLOCK_APP -> if (pkg != null) { blockApp(pkg, always = true, mobile = false, screenOff = false); dismissAlert(key) }
            AlertAction.QUARANTINE -> if (pkg != null) { setQuarantine(pkg, true); dismissAlert(key) }
            AlertAction.IGNORE -> dismissAlert(key)
            AlertAction.OPEN_APP_DETAIL -> if (pkg != null) openApp(pkg)
            AlertAction.OPEN_SETTINGS -> openSystemSettings(SystemScreen.APP_DETAILS, pkg)
            AlertAction.UNINSTALL -> openSystemSettings(SystemScreen.UNINSTALL, pkg)
            AlertAction.BLOCK_COMPANY -> if (pkg != null) openApp(pkg)
        }
    }

    override fun dismissAlert(key: String) = io { db.dismissAlert(key); refreshAlerts() }.let { }

    override fun restoreAlert(key: String) = io { db.restoreAlert(key); refreshAlerts() }.let { }

    private fun refreshAlerts() {
        _alerts.value = db.alerts(100).map(::alertUi)
        _dismissed.value = db.alerts(50, onlyDismissed = true).map(::alertUi)
    }

    override fun setAlertsMuted(pkg: String, muted: Boolean) {
        graph.settings.update { it.copy(mutedApps = if (muted) it.mutedApps + pkg else it.mutedApps - pkg) }
        _detail.value?.takeIf { it.pkg == pkg }?.let { d -> _detail.value = d.copy(controls = d.controls.copy(alertsMuted = muted)) }
    }

    override fun screenResumed() {
        refreshSettings()
        // Just allowed notifications? Show the status one now rather than at its next 30-second update.
        if (graph.live.snapshot.value.status == com.uruj.trackermap.vpn.VpnStatus.ON &&
            androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled()) graph.notifier.repostStatus()
    }

    override fun finishSetup() = graph.settings.update { it.copy(setupDone = true) }

    override fun restartSetup() = graph.settings.update { it.copy(setupDone = false) }

    @android.annotation.SuppressLint("BatteryLife")
    override fun openMakerStep(index: Int) {
        val step = makerSteps.getOrNull(index) ?: return
        val pm = app.packageManager
        // The maker's own screens move between versions and some aren't open to other apps: use the first that is.
        val found = step.openers.asSequence().map { o ->
            val i = if (o.action != null) Intent(o.action) else Intent().setClassName(o.pkg!!, o.cls!!)
            if (o.passPackage) i.putExtra("package_name", app.packageName).putExtra("package_label", "Tracker Map")
                .putExtra("extra_pkgname", app.packageName).putExtra("packageName", app.packageName)
            i
        }.firstOrNull { i -> runCatching { pm.resolveActivity(i, 0)?.activityInfo?.exported == true }.getOrDefault(false) }
        val i = found ?: when (step.fallback) {
            PhoneMakers.Fallback.APP_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))
            PhoneMakers.Fallback.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
            PhoneMakers.Fallback.NONE -> return
        }
        _events.tryEmit(UiEvent.Launch(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
    }

    override fun openWeb(url: String) {
        if (!url.startsWith("https://")) return
        _events.tryEmit(UiEvent.Launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
    }

    override fun requestBatteryExemption() {
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager?
        if (power?.isIgnoringBatteryOptimizations(app.packageName) == true) { openSystemSettings(SystemScreen.APP_DETAILS); return }
        // The open-source build may ask directly; the Play build opens the list where the person picks the app.
        val declared = app.checkSelfPermission(android.Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${app.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val i = if (declared && direct.resolveActivity(app.packageManager) != null) direct else list
        _events.tryEmit(UiEvent.Launch(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
    }

    override fun exportBackup() {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        _events.tryEmit(UiEvent.CreateBackup("tracker-map-backup-$day.json"))
    }

    override fun importBackup() { _events.tryEmit(UiEvent.PickBackup) }

    /** The person picked where to save the backup. */
    fun writeBackup(uri: Uri) = io {
        val text = com.uruj.trackermap.data.Backup.export(db, graph.settings, System.currentTimeMillis())
        val ok = runCatching { app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }.isSuccess
        _events.tryEmit(UiEvent.Toast(if (ok) "Saved your blocks, settings and daily totals." else "Couldn't save the file. Try another place."))
    }.let { }

    /** The person picked a backup file to read. */
    fun readBackup(uri: Uri) = io {
        // The same Import button takes both files: blocks and settings, or the history that Export CSV saved.
        val isHistory = runCatching {
            app.contentResolver.openInputStream(uri)!!.bufferedReader().use { com.uruj.trackermap.core.util.HistoryCsv.looksLike(it.readLine()) }
        }.getOrDefault(false)
        if (isHistory) { restoreHistory(uri); return@io }
        val msg = runCatching {
            val text = app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            require(text.length < 2_000_000) { "This file is too big to be a Tracker Map backup." }
            val r = com.uruj.trackermap.data.Backup.import(text, db, graph.settings, System.currentTimeMillis())
            rulesChanged()
            "Restored ${r.rules} blocks, ${r.budgets} data limits and ${r.quarantined} quarantined apps, and your settings" +
                (if (r.days > 0) ", with totals for ${Format.plural(r.days, "day")}." else ".")
        }.getOrElse { e -> (e as? IllegalArgumentException)?.message ?: "Couldn't read that file." }
        _events.tryEmit(UiEvent.Toast(msg))
    }.let { }

    private suspend fun restoreHistory(uri: Uri) {
        _events.tryEmit(UiEvent.Toast("Restoring history from the file…"))
        val now = System.currentTimeMillis()
        val msg = runCatching {
            val r = app.contentResolver.openInputStream(uri)!!.bufferedReader().use { reader ->
                val cols = com.uruj.trackermap.core.util.HistoryCsv.columns(reader.readLine().orEmpty())
                    ?: throw IllegalArgumentException("That file isn't a Tracker Map history file.")
                com.uruj.trackermap.data.HistoryRestore.restore(
                    reader, cols, db, graph.intel(), app.packageManager,
                    keepFromMs = now - graph.entitlements.historyDays * DAY, nowMs = now,
                )
            }
            android.util.Log.i("TrackerMap", "history restore: $r")
            refreshAfterRestore()
            historyRestoreMessage(r, graph.entitlements.historyDays)
        }.getOrElse { e -> (e as? IllegalArgumentException)?.message ?: "Couldn't read that file." }
        _events.tryEmit(UiEvent.Toast(msg))
    }

    /** After a restore every screen that reads the database is out of date. */
    private suspend fun refreshAfterRestore() {
        runCatching { refreshSlow() }
        withContext(Dispatchers.Main) { updatePulse() }
    }

    private fun historyRestoreMessage(r: com.uruj.trackermap.data.HistoryRestore.Result, days: Int): String {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM")
        val zone = java.time.ZoneId.systemDefault()
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).format(fmt)
        val parts = ArrayList<String>()
        parts += when {
            r.added > 0 -> "Restored ${r.added} connections from ${day(r.fromMs)} to ${day(r.toMs)}."
            r.skipped > 0 -> "Nothing new: all ${r.skipped} connections in the file are already here."
            else -> "Found no connections to restore in that file."
        }
        if (r.added > 0 && r.skipped > 0) parts += "${r.skipped} were already here."
        if (r.tooOld > 0) parts += "${r.tooOld} older than $days days were left out."
        if (r.damaged > 0) parts += "${r.damaged} damaged lines were skipped."
        return parts.joinToString(" ")
    }

    override fun openToday(kind: com.uruj.trackermap.ui.model.TodayKind) {
        _today.value = com.uruj.trackermap.ui.model.TodayListState(kind, loading = true)
        io { loadToday(kind) }
    }

    override fun closeToday() { _today.value = com.uruj.trackermap.ui.model.TodayListState() }

    /** Builds the list behind a Pulse number from today's saved connections, the same ones the numbers count. */
    private fun loadToday(kind: com.uruj.trackermap.ui.model.TodayKind) {
        val now = System.currentTimeMillis()
        val flows = db.flows(graph.analyzer.dayStart(now)).filter { !it.neverUsed }
        val countries = graph.intelOrEmpty.countries
        fun app(pkg: String?) = pkg?.let { graph.catalog.label(it) } ?: "Unknown app"
        fun n(x: Int) = "%,d".format(x)
        fun place(cc: String?) = cc?.let { countries[it] }?.let { "${it.flag} ${it.name}" } ?: if (cc != null) "🌐 $cc" else "🌐 Unknown place"
        fun apps(pkgs: Collection<String?>, top: Int = 3): String {
            val byCount = pkgs.filterNotNull().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { app(it.key) }
            return byCount.take(top).joinToString(", ") + if (byCount.size > top) " and ${byCount.size - top} more" else ""
        }
        val cap = 300
        fun show(st: com.uruj.trackermap.ui.model.TodayListState) { if (_today.value.kind == kind) _today.value = st }
        val rows: List<com.uruj.trackermap.ui.model.TodayRow>
        val headline: String
        when (kind) {
            TodayKind.CONNECTIONS, TodayKind.TRACKERS -> {
                val fs = if (kind == TodayKind.TRACKERS) flows.filter { it.isTracker } else flows
                // One line per app and place, newest first, so 1,500 connections stay readable.
                val groups = fs.groupBy { it.packageName to it.label }.values.sortedByDescending { g -> g.maxOf { it.startMs } }
                headline = "${n(fs.size)} ${if (kind == TodayKind.TRACKERS) "tracker connections" else "connections"} to ${n(groups.size)} places from ${n(fs.mapNotNull { it.packageName }.distinct().size)} apps"
                rows = groups.take(cap).map { g ->
                    val f = g.first()
                    val allBlocked = g.all { it.blocked }
                    com.uruj.trackermap.ui.model.TodayRow(
                        key = "${f.packageName}|${f.label}", title = f.label,
                        detail = "${app(f.packageName)} · ${f.owner.ifBlank { "unknown owner" }} · " +
                            if (f.isLocalNetwork) "🏠 " + com.uruj.trackermap.core.intel.LocalNet.shortName(f.ip, f.port) else place(f.countryCode),
                        extra = "${g.size}× · ${Format.bytes(g.sumOf { it.bytes })} · last ${Format.minutesAgo(now, g.maxOf { it.startMs })}" +
                            (if (allBlocked) " · blocked" else if (g.any { it.blocked }) " · some blocked" else "") +
                            (f.category?.let { " · $it" } ?: ""),
                        pkg = f.packageName, isTracker = g.any { it.isTracker }, blocked = allBlocked,
                    )
                }
                show(com.uruj.trackermap.ui.model.TodayListState(kind, false, headline, rows, (groups.size - cap).coerceAtLeast(0)))
            }
            TodayKind.COMPANIES -> {
                // Blocked connections never reached the company, so they don't count here, as on Pulse.
                // Nor did multicast and broadcast on the local network, which have no company.
                val groups = flows.filter { !it.blocked && !it.isLocalNetwork }.groupBy { it.owner }.entries.sortedByDescending { it.value.size }
                headline = "${n(groups.size)} companies got data today"
                rows = groups.take(cap).map { (owner, g) ->
                    val top = g.mapNotNull { it.packageName }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    val flags = g.mapNotNull { it.countryCode }.distinct().joinToString(" ") { cc -> countries[cc]?.flag ?: cc }
                    com.uruj.trackermap.ui.model.TodayRow(
                        key = "co|$owner", title = owner.ifBlank { "Unknown owner" },
                        detail = "${n(g.size)} connections · ${Format.bytes(g.sumOf { it.bytes })}" + (if (flags.isNotEmpty()) " · $flags" else ""),
                        extra = "From ${apps(g.map { it.packageName })}",
                        pkg = top, isTracker = g.any { it.isTracker },
                    )
                }
                show(com.uruj.trackermap.ui.model.TodayListState(kind, false, headline, rows, (groups.size - cap).coerceAtLeast(0)))
            }
            TodayKind.COUNTRIES -> {
                val groups = flows.filter { !it.blocked && !it.isLocalNetwork }.groupBy { it.countryCode }.entries
                    .sortedWith(compareBy<Map.Entry<String?, List<com.uruj.trackermap.core.model.Flow>>> { it.key == null }.thenByDescending { it.value.size })
                headline = "Data went to ${n(groups.count { it.key != null })} countries today"
                rows = groups.take(cap).map { (cc, g) ->
                    val owners = g.groupingBy { it.owner }.eachCount().entries.sortedByDescending { it.value }.map { it.key.ifBlank { "unknown owner" } }
                    val top = g.mapNotNull { it.packageName }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    com.uruj.trackermap.ui.model.TodayRow(
                        key = "cc|${cc ?: "-"}", title = place(cc),
                        detail = "${n(g.size)} connections · ${Format.bytes(g.sumOf { it.bytes })} · ${n(g.count { it.isTracker })} to trackers",
                        extra = "To ${owners.take(3).joinToString(", ")}${if (owners.size > 3) " and ${owners.size - 3} more" else ""} · from ${apps(g.map { it.packageName })}",
                        pkg = top, isTracker = false,
                    )
                }
                show(com.uruj.trackermap.ui.model.TodayListState(kind, false, headline, rows, 0))
            }
        }
    }

    override fun search(query: String) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.length < 2) { _search.value = com.uruj.trackermap.ui.model.SearchState(query); return }
        _search.value = _search.value.copy(query = query)
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250) // wait for typing to pause
            runCatching {
                val now = System.currentTimeMillis()
                val rows = db.searchFlows(q, now - graph.entitlements.historyDays * DAY)
                val apps = _apps.value.filter { it.label.contains(q, true) || it.pkg.contains(q, true) }.take(10).map {
                    com.uruj.trackermap.ui.model.SearchHit(it.label, "${it.trackers} trackers · ${it.companies} companies · ${it.lastSeenText}", it.pkg, it.trackers > 0)
                }
                val companies = rows.filter { it.owner.contains(q, true) }.groupBy { it.owner }.map { (owner, rs) ->
                    val top = rs.groupBy { it.pkg }.maxByOrNull { (_, v) -> v.sumOf { it.count } }?.key
                    val appNames = rs.mapNotNull { it.pkg }.distinct()
                    com.uruj.trackermap.ui.model.SearchHit(
                        owner, "${appNames.size} apps · ${rs.sumOf { it.count }} connections" + (top?.let { " · most from ${graph.catalog.label(it)}" } ?: ""),
                        top, rs.any { it.tracker },
                    )
                }.sortedByDescending { it.isTracker }.take(10)
                val servers = rows.filter { (it.host ?: it.ip).contains(q, true) }.take(30).map { r ->
                    com.uruj.trackermap.ui.model.SearchHit(
                        r.host ?: r.ip, "${r.pkg?.let { graph.catalog.label(it) } ?: "Unknown app"} · ${r.owner.ifBlank { "unknown owner" }} · ${r.count}× · ${Format.minutesAgo(now, r.lastMs)}",
                        r.pkg, r.tracker,
                    )
                }
                if (_search.value.query.trim() == q) _search.value = com.uruj.trackermap.ui.model.SearchState(query, apps, companies, servers)
            }
        }
    }

    override fun runScan() {
        _scan.value = _scan.value.copy(running = true)
        io {
            val started = System.currentTimeMillis()
            val r = graph.analyzer.scan()
            delay((1_500 - (System.currentTimeMillis() - started)).coerceAtLeast(0)) // let the animation breathe
            showScan(r)
        }
    }

    private fun showScan(r: com.uruj.trackermap.core.insight.ScanResult) {
        _scan.value = ScanState(
            running = false, headline = r.headline, appsChecked = r.appsChecked,
            findings = r.findings.map { FindingUi(it.packageName, it.appLabel, it.severity, it.reasons) },
            lastScanText = "Checked ${r.appsChecked} apps " + Format.minutesAgo(System.currentTimeMillis(), r.atMs),
        )
    }

    override fun shareReceipt() { _receipt.value.receipt?.let { Share.shareReceipt(app, it) } }
    override fun previousDay() { if (!_receipt.value.hasEarlier) return; receiptDay -= 1; io { refreshReceipt() } }
    override fun nextDay() { if (receiptDay < 0) receiptDay += 1; io { refreshReceipt() } }

    override fun exportCsv() = io {
        val flows = db.flows(System.currentTimeMillis() - graph.entitlements.historyDays * DAY)
        // Writing 100,000 rows takes seconds: do it here, and only open the share sheet on the main thread.
        val f = Share.writeCsv(app, flows) { graph.catalog.label(it) }
        withContext(Dispatchers.Main) { Share.shareCsv(app, f, flows.size) }
    }.let { }

    override fun sharePcap() {
        if (!Share.sharePcaps(app)) _events.tryEmit(UiEvent.Toast("No capture yet. Turn on packet capture and restart monitoring."))
    }

    override fun openSystemSettings(which: SystemScreen, pkg: String?) {
        val i = when (which) {
            SystemScreen.APP_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${pkg ?: app.packageName}"))
            SystemScreen.UNINSTALL -> Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
            SystemScreen.PRIVATE_DNS -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            SystemScreen.VPN -> Intent(Settings.ACTION_VPN_SETTINGS)
            SystemScreen.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            SystemScreen.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        }
        _events.tryEmit(UiEvent.Launch(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
    }

    override fun updateSettings(change: (SettingsState) -> SettingsState) {
        val n = change(_settings.value)
        val restartNeeded = n.blockQuic != _settings.value.blockQuic || n.capturePcap != _settings.value.capturePcap
        graph.settings.update {
            it.copy(
                blockQuic = n.blockQuic, blockTrackers = n.blockTrackers && n.fullBlockingAvailable, quarantineNewApps = n.quarantineNewApps,
                planRupees = n.planRupees, planGbPerDay = n.planGbPerDay, planDays = n.planDays, unlimited5g = n.unlimited5g,
                planKind = n.planKind, planGbPerMonth = n.planGbPerMonth, planResetDay = n.planResetDay.coerceIn(1, 28),
                currency = n.currency.trim().take(4).ifEmpty { it.currency },
                notifyNewTrackers = n.notifyNewTrackers, notifyNight = n.notifyNight, notifySafety = n.notifySafety,
                crowdOptIn = n.crowdOptIn, crowdServer = n.crowdServer.trim(), capturePcap = n.capturePcap, desktopServer = n.desktopServer,
                look = n.look.name,
            )
        }
        if (restartNeeded && graph.live.snapshot.value.status == VpnStatus.ON) {
            TrackerVpnService.stop(app)
            viewModelScope.launch { delay(1_200); TrackerVpnService.start(app) }
        }
    }

    override fun phoneAccessChanged() { graph.notifyRulesChanged(); refreshSettings() }

    override fun clearHistory() = io { db.clearHistory(); graph.live.clearFeed(); refreshSlow() }.let { }

    override fun hidePrivateDnsNote() = graph.settings.update { it.copy(privateDnsNoteHidden = true) }

    override fun setNightAuto(on: Boolean) { graph.settings.update { it.copy(nightAuto = on) }; io { refreshNight(System.currentTimeMillis()) } }

    override fun setQuietHours(fromHour: Int, toHour: Int) {
        if (fromHour == toHour) return
        graph.settings.update { it.copy(quietFromHour = fromHour.coerceIn(0, 23), quietToHour = toHour.coerceIn(0, 23)) }
        io { refreshNight(System.currentTimeMillis()) }
    }

    override fun finishOnboarding() {
        graph.settings.update { it.copy(onboarded = true, disclosureAccepted = true) }
        toggleVpn(true)
    }

    companion object {
        const val DAY = 24 * 3_600_000L
        /** Rows in "Top apps today" on Pulse: enough to see who stands out, short enough to keep Live in view. */
        const val TOP_APPS = 5
        @Suppress("unused") private val unusedSeverity = Severity.INFO
    }
}

/** Tracker-list categories for networks that deliver content for many apps. */
private val CDN_CATEGORIES = setOf("cdn", "hosting")
