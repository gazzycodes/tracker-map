package com.urujlabs.trackermap.ui.model

import com.urujlabs.trackermap.core.insight.AppScore
import com.urujlabs.trackermap.core.insight.HourBucket
import com.urujlabs.trackermap.core.insight.Receipt
import com.urujlabs.trackermap.core.insight.Period
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.ui.theme.Look

/*
 * Plain state the screens draw. No Android types here, so the whole UI can be previewed and
 * checked on a desktop JVM as well as on the phone.
 */

enum class Tone { NORMAL, NEW, RISKY, BLOCKED }

data class LiveEvent(
    val id: Long,
    val atMs: Long,
    val pkg: String?,
    val appLabel: String,
    val destination: String,
    val owner: String,
    val countryCode: String?,
    val countryName: String,
    val flag: String,
    val isTracker: Boolean,
    val blocked: Boolean,
    val upBytes: Long,
    val downBytes: Long,
    val tone: Tone,
    /** One plain sentence, e.g. "Instagram → graph.facebook.com (Meta, Ireland)". */
    val sentence: String,
)

/** A glowing line from home to a country on the globe. */
data class Arc(val countryCode: String, val lat: Double, val lon: Double, val weight: Float, val tone: Tone)

data class AlertUi(
    val key: String,
    val kind: AlertKind,
    val severity: Severity,
    val title: String,
    val body: String,
    val whenText: String,
    val pkg: String?,
    val appLabel: String?,
    val actions: List<AlertAction>,
)

/** One row of "Top apps today" on Pulse. */
data class TopAppUi(
    val pkg: String,
    val label: String,
    /** Connections to trackers today, blocked ones included, as the "to trackers" number counts them. */
    val trackers: Int,
    val blockedTrackers: Int,
    val companies: Int,
    val bytes: Long,
)

data class PulseState(
    val vpnOn: Boolean = false,
    /** Why monitoring isn't running, when it failed to start or was stopped by Android. */
    val vpnProblem: String? = null,
    val starting: Boolean = false,
    val connections: Int = 0,
    val trackers: Int = 0,
    val blocked: Int = 0,
    val companies: Int = 0,
    val countries: Int = 0,
    val apps: Int = 0,
    val upRate: Long = 0,
    val downRate: Long = 0,
    val todayBytes: Long = 0,
    /** Mobile data the plan counts today. */
    val mobileBytes: Long = 0,
    /** Mobile data on 5G that an unlimited-5G plan doesn't count. */
    val free5gBytes: Long = 0,
    /** Mobile data used while roaming today, shown apart from the home plan. */
    val roamingBytes: Long = 0,
    /** Wi-Fi that is metered, like another phone's hotspot. */
    val hotspotWifiBytes: Long = 0,
    /** What the counted data cost, in the plan's currency; null when the plan has no price per GB. */
    val mobileCost: String? = null,
    /** Data the plan counted in its current allowance: today, or this month so far. */
    val periodBytes: Long = 0,
    /** The allowance the ring fills against; 0 for an unlimited plan. */
    val ringBytes: Long = 2_000_000_000,
    /** "today" for a daily pack, "this month" for a monthly plan, "" for unlimited. */
    val periodLabel: String = "today",
    /** Null until it has been worked out, or with nothing to work it out from: no score is shown rather than a perfect one. */
    val phoneScore: Int? = null,
    val homeLat: Double = 22.57,
    val homeLon: Double = 88.36,
    val arcs: List<Arc> = emptyList(),
    val topAlerts: List<AlertUi> = emptyList(),
    val feed: List<LiveEvent> = emptyList(),
    /** Today's apps that reached trackers most, then used the most data: the "Top apps today" list. */
    val topApps: List<TopAppUi> = emptyList(),
    /** How many apps connected today in all, so the list can say how many more the Apps tab has. */
    val topAppsTotal: Int = 0,
    /** Private DNS hides names from us; we suggest turning it to Automatic. */
    val privateDnsWarning: Boolean = false,
    /** Follow the phone's 12/24-hour clock setting. */
    val use24h: Boolean = true,
    val landLat: FloatArray = FloatArray(0),
    val landLon: FloatArray = FloatArray(0),
) {
    // FloatArray fields break data-class equality; compare by identity, which is what we want here.
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

enum class AppSort { DATA, RISK, NEWEST_CHANGE, TRACKERS }

data class AppRow(
    val pkg: String,
    val label: String,
    val isSystem: Boolean,
    val score: Int,
    val grade: String,
    val bytesUp: Long,
    val bytesDown: Long,
    val trackers: Int,
    val companies: Int,
    val lastSeenMs: Long,
    val lastSeenText: String,
    val spark: List<Long>,
    val blocked: Boolean,
    val quarantined: Boolean,
    /**
     * What changed lately, once we know the app's normal behaviour: "updated" (we saw a new version arrive)
     * or "new tracker" (a tracker it never used in its first day of being watched). Null on day one.
     */
    val change: String? = null,
) {
    val changed get() = change != null
}

data class CompanyNode(
    val name: String,
    val isTracker: Boolean,
    val category: String?,
    val bytes: Long,
    val connections: Int,
    val countries: List<String>,
    val companyId: String?,
    val blocked: Boolean,
    /** Besides tracking, the app also uses this company for things it needs (maps, payments, sign-in). */
    val alsoServesApp: Boolean = false,
    /** A content network that delivers images, video and files for many apps. */
    val isCdn: Boolean = false,
    /** The person's own Private DNS server: blocking it stops name lookups for every app. */
    val isPrivateDns: Boolean = false,
)

data class DomainRow(
    val host: String,
    val owner: String,
    val flag: String,
    val countryName: String,
    val connections: Int,
    val bytes: Long,
    val isTracker: Boolean,
    val blocked: Boolean,
    /** The app maker's own usage-data server, like analytics.swiggy.com. */
    val ownAnalytics: Boolean = false,
)

data class VersionUi(val versionName: String, val whenText: String, val newTrackers: List<String>, val goneTrackers: List<String>)

data class AppControls(
    val blockedAlways: Boolean = false,
    val blockedMobile: Boolean = false,
    val blockedScreenOff: Boolean = false,
    val quarantined: Boolean = false,
    /** Daily mobile data limit in MB, or 0 for none. */
    val budgetMb: Int = 0,
    val canBlockCompanies: Boolean = true,
    /** The person turned off notifications for this app's alerts. */
    val alertsMuted: Boolean = false,
)

data class AppDetailState(
    val pkg: String,
    val label: String,
    val versionName: String = "",
    val installedText: String = "",
    val score: AppScore? = null,
    val companies: List<CompanyNode> = emptyList(),
    val domains: List<DomainRow> = emptyList(),
    val versions: List<VersionUi> = emptyList(),
    val permissions: List<String> = emptyList(),
    val nightUpload: Long = 0,
    val totalUp: Long = 0,
    val totalDown: Long = 0,
    /** Mobile data cost in the plan's currency; null when the plan has no price per GB. */
    val mobileCost: String? = null,
    val controls: AppControls = AppControls(),
    val loading: Boolean = true,
)

data class NightAppUi(val pkg: String, val label: String, val up: Long, val down: Long, val connections: Int, val timeText: String)

data class NightState(
    val dayLabel: String = "Last night",
    val hours: List<HourBucket> = emptyList(),
    /** Start and end of the quiet stretch as clock hours (23.5 is 11:30 PM), for the dial. */
    val quietFrom: Float = 1f,
    val quietTo: Float = 5f,
    /** The line under the title, e.g. "Last night · screen off 11:40 PM to 7:05 AM". */
    val subtitle: String = "",
    /** Shown instead of the app list when there's nothing to judge yet (first night, monitoring was off). */
    val emptyText: String = "",
    /** A caution under the dial, e.g. monitoring was off for part of the night. */
    val note: String? = null,
    val fromSleep: Boolean = false,
    val auto: Boolean = true,
    val fixedFromHour: Int = 1,
    val fixedToHour: Int = 5,
    val apps: List<NightAppUi> = emptyList(),
    val screenOffBytes: Long = 0,
    /** Hours (0-23) the screen was off for most of. */
    val screenOffHours: Set<Int> = emptySet(),
)

data class FindingUi(val pkg: String, val label: String, val severity: Severity, val reasons: List<String>)

data class ScanState(
    val running: Boolean = false,
    val headline: String? = null,
    val appsChecked: Int = 0,
    val findings: List<FindingUi> = emptyList(),
    val lastScanText: String? = null,
)

data class ReceiptState(
    val receipt: Receipt? = null,
    val weeklySummary: String? = null,
    /** Whether there is a day before or after this one to go to. */
    val hasEarlier: Boolean = true,
    val hasLater: Boolean = false,
)

data class FirstContactUi(val appLabel: String, val domain: String, val owner: String, val flag: String, val whenText: String, val isTracker: Boolean, val pkg: String? = null)

/** One bar of the history chart: a day, or a run of days in long periods. */
data class HistoryBarUi(
    /** Short text under the bar, blank where it would crowd. */
    val label: String,
    /** The day or days in full, such as "Tue 22 Dec". */
    val span: String,
    val connections: Long,
    val trackers: Long,
    val blocked: Long,
    val bytes: Long,
    /** False before the first recorded day: unknown, not zero. */
    val recorded: Boolean = true,
)

/** Pulse's numbers for a week, a month, a year or everything so far. */
data class HistoryUi(
    val period: Period = Period.TODAY,
    val loading: Boolean = false,
    val connections: Long = 0,
    val trackers: Long = 0,
    val blocked: Long = 0,
    val bytes: Long = 0,
    val mobileBytes: Long = 0,
    /** Different ones over the whole period, each counted once. */
    val companies: Int = 0,
    val countries: Int = 0,
    /** "16 to 22 Dec 2026": the days the numbers really cover. */
    val range: String = "",
    /** Set when the history starts later than the period: "Your history starts on 20 Dec 2026." */
    val since: String? = null,
    val bars: List<HistoryBarUi> = emptyList(),
)

data class SettingsState(
    val vpnOn: Boolean = false,
    val blockQuic: Boolean = true,
    val blockTrackers: Boolean = false,
    val fullBlockingAvailable: Boolean = true,
    val quarantineNewApps: Boolean = false,
    /** The plan's price in [currency]; 0 hides money. */
    val planRupees: Double = 299.0,
    val planGbPerDay: Double = 2.0,
    val planDays: Int = 28,
    val planKind: com.urujlabs.trackermap.core.insight.PlanKind = com.urujlabs.trackermap.core.insight.PlanKind.PER_DAY,
    val planGbPerMonth: Double = 30.0,
    val planResetDay: Int = 1,
    val currency: String = "₹",
    /** The plan doesn't count data on 5G. */
    val unlimited5g: Boolean = false,
    /** Phone access granted, so the app can tell 5G from 4G. */
    val phoneAccess: Boolean = false,
    val notifyNewTrackers: Boolean = true,
    val notifyNight: Boolean = true,
    val notifySafety: Boolean = true,
    val crowdOptIn: Boolean = false,
    val crowdServer: String = "",
    val capturePcap: Boolean = false,
    val desktopServer: Boolean = false,
    val desktopAddress: String? = null,
    val historyDays: Int = 7,
    val isPro: Boolean = true,
    val storeLabel: String = "Open source",
    /** "build 18", as on the download. */
    val version: String = "",
    val privateDnsWarning: Boolean = false,
    val usageAccess: Boolean = false,
    val dataNotice: String = "",
    /** Android lets the app run in the background without battery limits. */
    val batteryExempt: Boolean = true,
    /** Android's own Always-on VPN is set for Tracker Map; null when monitoring is off and it can't be read. */
    val alwaysOn: Boolean? = null,
    /** When Android last stopped monitoring, in a sentence; null if it never has. */
    val lastStop: String? = null,
    /** "Motorola", "Samsung"… or blank when the phone maker adds no limits of its own. */
    val makerName: String = "",
    val makerSteps: List<MakerStepUi> = emptyList(),
    val makerHelpUrl: String? = null,
    val notificationsAllowed: Boolean = true,
    /** What the SIM says, for the setup: country code and phone company. */
    val simCountry: String = "",
    val carrier: String = "",
    val mutedApps: Int = 0,
    val look: Look = Look.DARK,
)

/** Everything the app draws at one moment, so the whole UI is a function of plain values. */
data class Screens(
    val onboarded: Boolean = true,
    val pulse: PulseState = PulseState(),
    val apps: List<AppRow> = emptyList(),
    val sort: AppSort = AppSort.DATA,
    val showSystem: Boolean = false,
    val detail: AppDetailState? = null,
    val night: NightState = NightState(),
    val alerts: List<AlertUi> = emptyList(),
    val contacts: List<FirstContactUi> = emptyList(),
    val scan: ScanState = ScanState(),
    val receipt: ReceiptState = ReceiptState(),
    val settings: SettingsState = SettingsState(),
    /** The network, plan and battery setup after the first screens; shown until done or skipped. */
    val setupDone: Boolean = true,
    /** Alerts the person ignored, newest first, to look at again or bring back. */
    val dismissed: List<AlertUi> = emptyList(),
    val search: SearchState = SearchState(),
    /** The list a Pulse number opens; kind is null while none is open. */
    val today: TodayListState = TodayListState(),
    val history: HistoryUi = HistoryUi(),
    val move: MoveUi = MoveUi(),
)

/** What one file brought: a short line, the details with the day-by-day check, and whether all of it arrived. */
data class ArrivedUi(val headline: String, val detail: String, val ok: Boolean)

/** Bringing history in from files, and retiring the app under its earlier ID (see move.Mover). */
data class MoveUi(
    /** The page is showing. */
    val open: Boolean = false,
    /** The earlier app, while it is still on this phone. */
    val oldId: String? = null,
    val oldBuild: Int = 0,
    /** It was here once: tells "removed" from "never was". */
    val hadOld: Boolean = false,
    /** Names of files another app sent, waiting for a yes. */
    val offered: List<String> = emptyList(),
    /** What is going on right now, and how far along; a total of 0 means not known yet. */
    val busy: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val backup: ArrivedUi? = null,
    val history: ArrivedUi? = null,
    val note: String? = null,
    val problem: String? = null,
    /** The card on Pulse was put away. */
    val hidden: Boolean = false,
) {
    /** Both files are in and every day was checked: only now may the old app go. */
    val complete get() = backup?.ok == true && history?.ok == true && busy == null
}

/** What a number on Pulse counts. */
enum class TodayKind(val title: String) { CONNECTIONS("Connections today"), TRACKERS("To trackers today"), COMPANIES("Companies today"), COUNTRIES("Countries today") }

/** The list behind one Pulse number: today's connections, tracker connections, companies or countries. */
data class TodayListState(
    val kind: TodayKind? = null,
    val loading: Boolean = false,
    /** One line above the list, such as "1,599 connections to 212 places". */
    val headline: String = "",
    val rows: List<TodayRow> = emptyList(),
    /** Rows left out to keep the list quick; the headline still counts them. */
    val more: Int = 0,
)

/** One line in a [TodayListState]: a place, a company or a country, and the app to open when tapped. */
data class TodayRow(
    val key: String,
    val title: String,
    val detail: String,
    val extra: String? = null,
    val pkg: String? = null,
    val isTracker: Boolean = false,
    val blocked: Boolean = false,
)

/** Results for a search across apps, companies and servers seen in the history. */
data class SearchState(
    val query: String = "",
    val apps: List<SearchHit> = emptyList(),
    val companies: List<SearchHit> = emptyList(),
    val servers: List<SearchHit> = emptyList(),
)

/** One result: what matched, a line about it, and the app to open when tapped. */
data class SearchHit(val title: String, val detail: String, val pkg: String?, val isTracker: Boolean = false)

/** One extra setting a phone maker needs, and whether a button can take the person there. */
data class MakerStepUi(val title: String, val how: String, val canOpen: Boolean)
