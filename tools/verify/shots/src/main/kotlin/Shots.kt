import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.urujlabs.trackermap.core.insight.AppScore
import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.HourBucket
import com.urujlabs.trackermap.core.insight.Period
import com.urujlabs.trackermap.core.insight.Totals
import com.urujlabs.trackermap.core.insight.Ranked
import com.urujlabs.trackermap.core.insight.Receipt
import com.urujlabs.trackermap.core.intel.Intel
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.ui.Nav
import com.urujlabs.trackermap.ui.Tab
import com.urujlabs.trackermap.ui.TrackerMapUi
import com.urujlabs.trackermap.ui.model.*
import com.urujlabs.trackermap.ui.screens.MorePage
import com.urujlabs.trackermap.ui.theme.Look
import com.urujlabs.trackermap.ui.theme.Palette
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

// Made-up data for screenshots only.
fun main(args: Array<String>) {
    val intel = Intel.loadDir(File(args[0]))
    val out = File(args[1]).apply { mkdirs() }
    val now = System.currentTimeMillis()
    fun arc(cc: String, w: Float, t: Tone): Arc { val (la, lo) = CENTROIDS.getValue(cc); return Arc(cc, la, lo, w, t) }
    val arcs = listOf(arc("US", 1f, Tone.NEW), arc("IE", 0.7f, Tone.NEW), arc("SG", 0.9f, Tone.NORMAL), arc("IN", 0.5f, Tone.NORMAL),
        arc("DE", 0.4f, Tone.NORMAL), arc("NL", 0.3f, Tone.NEW), arc("CN", 0.6f, Tone.RISKY), arc("JP", 0.3f, Tone.NORMAL))
    var id = 0L
    fun ev(app: String, pkg: String, dest: String, owner: String, cc: String, country: String, flag: String, tone: Tone, ago: Long, b: Long = 0) =
        LiveEvent(id++, now - ago * 1000, pkg, app, dest, owner, cc, country, flag, tone == Tone.NEW, tone == Tone.BLOCKED, b / 3, b, tone, "")
    val feed = listOf(
        ev("Instagram", "com.instagram.android", "graph.instagram.com", "Meta", "IE", "Ireland", "🇮🇪", Tone.NORMAL, 2, 48_000),
        ev("Truecaller", "com.truecaller", "app-measurement.com", "Google", "US", "United States", "🇺🇸", Tone.NEW, 4, 3_200),
        ev("QuickCash Loans", "com.example.quickcash", "upl0ad-x7f9q2.xyz", "Unknown", "CN", "China", "🇨🇳", Tone.RISKY, 9, 2_400_000),
        ev("Chrome", "com.android.chrome", "www.google.com", "Google", "IN", "India", "🇮🇳", Tone.NORMAL, 11, 120_000),
        ev("Flipkart", "com.flipkart.android", "graph.facebook.com", "Meta", "US", "United States", "🇺🇸", Tone.BLOCKED, 15),
        ev("WhatsApp", "com.whatsapp", "g.whatsapp.net", "Meta", "SG", "Singapore", "🇸🇬", Tone.NORMAL, 21, 6_100),
        ev("Hotstar", "in.startv.hotstar", "pubads.g.doubleclick.net", "Google", "US", "United States", "🇺🇸", Tone.NEW, 33, 14_000),
        ev("Spotify", "com.spotify.music", "spclient.wg.spotify.com", "Spotify", "NL", "Netherlands", "🇳🇱", Tone.NORMAL, 40, 820_000),
    )
    val alerts = listOf(
        AlertUi("a1", AlertKind.LOAN_APP_PATTERN, Severity.DANGER, "QuickCash Loans uploaded 2.4 MB to an unknown server in China", "It was installed 3 days ago, can read your contacts and photos, and sent this 4 minutes after you opened it.", "9 min ago", "com.example.quickcash", "QuickCash Loans", listOf(AlertAction.BLOCK_APP, AlertAction.UNINSTALL, AlertAction.IGNORE)),
        AlertUi("a2", AlertKind.NEW_TRACKERS_AFTER_UPDATE, Severity.WARNING, "Truecaller added 3 trackers in its update", "Version 14.2 started talking to AppsFlyer, Branch and Google Ads.", "2 h ago", "com.truecaller", "Truecaller", listOf(AlertAction.BLOCK_COMPANY, AlertAction.OPEN_APP_DETAIL, AlertAction.IGNORE)),
        AlertUi("a3", AlertKind.NIGHT_ACTIVITY, Severity.NOTICE, "Facebook sent 18 MB while you slept", "Between 2:10 AM and 3:40 AM with the screen off.", "7 h ago", "com.facebook.katana", "Facebook", listOf(AlertAction.BLOCK_APP, AlertAction.IGNORE)),
    )
    val pulse = PulseState(
        vpnOn = true, connections = 4_812, trackers = 1_337, blocked = 212, companies = 64, countries = 11, apps = 38,
        upRate = 18_400, downRate = 412_000, todayBytes = 2_100_000_000, mobileBytes = 1_350_000_000, mobileCost = "₹7.21",
        phoneScore = 63, arcs = arcs, topAlerts = alerts, feed = feed, landLat = intel.land.lat, landLon = intel.land.lon,
    )
    fun row(label: String, pkg: String, grade: String, score: Int, up: Long, down: Long, tr: Int, co: Int, changed: Boolean = false, blocked: Boolean = false) =
        AppRow(pkg, label, false, score, grade, up, down, tr, co, now, "just now", List(24) { ((it * 37 + label.length * 11) % 17).toLong() * (if (it in 20..23) 3 else 1) }, blocked, false, if (changed) "updated" else null)
    val apps = listOf(
        row("Instagram", "com.instagram.android", "D", 44, 210_000_000, 1_900_000_000, 9, 14),
        row("QuickCash Loans", "com.example.quickcash", "F", 12, 48_000_000, 3_000_000, 6, 9, changed = true),
        row("Truecaller", "com.truecaller", "D", 41, 22_000_000, 140_000_000, 12, 18, changed = true),
        row("Hotstar", "in.startv.hotstar", "C", 58, 9_000_000, 3_400_000_000, 7, 11),
        row("WhatsApp", "com.whatsapp", "B", 78, 160_000_000, 420_000_000, 0, 2),
        row("Spotify", "com.spotify.music", "B", 74, 4_000_000, 610_000_000, 3, 5),
        row("Signal", "org.thoughtcrime.securesms", "A", 98, 2_000_000, 9_000_000, 0, 1),
        row("Flipkart", "com.flipkart.android", "C", 55, 6_000_000, 230_000_000, 8, 12, blocked = true),
    )
    val detail = AppDetailState(
        "com.truecaller", "Truecaller", "14.2.6", "Installed 2 years ago",
        AppScore("com.truecaller", 41, 12, 18, 6, 0.42, 3_100_000, listOf("Talks to 12 tracking companies", "42% of its connections go to trackers", "Sent 3.1 MB with the screen off", "Can read your contacts and call log")),
        listOf(
            CompanyNode("Truecaller", false, null, 120_000_000, 900, listOf("SE", "IN"), null, false),
            CompanyNode("Google", true, "advertising", 9_000_000, 420, listOf("US"), "google", false),
            CompanyNode("Meta", true, "social_media", 3_000_000, 210, listOf("IE"), "facebook", true),
            CompanyNode("AppsFlyer", true, "mobile_analytics", 400_000, 120, listOf("DE"), "appsflyer", false),
            CompanyNode("Branch", true, "mobile_analytics", 200_000, 60, listOf("US"), "branch", false),
            CompanyNode("Amazon Web Services", false, null, 8_000_000, 90, listOf("IN"), null, false),
            CompanyNode("InMobi", true, "advertising", 1_000_000, 70, listOf("IN"), "inmobi", false),
            CompanyNode("Cloudflare", false, null, 2_000_000, 50, listOf("IN"), null, false),
        ),
        listOf(DomainRow("truecaller.com", "Truecaller", "🇸🇪", "Sweden", 900, 120_000_000, false, false), DomainRow("app-measurement.com", "Google", "🇺🇸", "United States", 300, 2_000_000, true, false), DomainRow("graph.facebook.com", "Meta", "🇮🇪", "Ireland", 210, 3_000_000, true, true)),
        listOf(VersionUi("14.2.6", "2 days ago", listOf("AppsFlyer", "Branch", "InMobi"), emptyList()), VersionUi("14.1.0", "3 weeks ago", emptyList(), listOf("Moloco"))),
        listOf("Call log", "Contacts", "Location", "Phone", "SMS"), 3_100_000, 22_000_000, 140_000_000, "₹61.40",
        AppControls(blockedScreenOff = true, budgetMb = 100), loading = false,
    )
    val hours = List(24) { h ->
        val off = when (h) { 2 -> 18_000_000L; 3 -> 9_000_000L; 1, 4 -> 600_000L; in 0..6 -> 120_000L; else -> 0L }
        val on = when (h) { in 0..6 -> 0L; in 9..12 -> 90_000_000L; in 19..23 -> 210_000_000L; else -> 40_000_000L }
        HourBucket(h, on, off, if (on + off > 0) 40 else 0)
    }
    val night = NightState("Last night", hours, 23.6f, 7.1f, "Last night · screen off 11:36 PM to 7:05 AM", "", null, true, apps = listOf(
        NightAppUi("com.facebook.katana", "Facebook", 18_200_000, 2_400_000, 412, "2:10 AM to 3:40 AM"),
        NightAppUi("com.example.quickcash", "QuickCash Loans", 1_900_000, 40_000, 22, "3:02 AM to 3:05 AM"),
        NightAppUi("com.google.android.gms", "Google Play services", 320_000, 1_100_000, 88, "1:00 AM to 4:58 AM"),
    ), screenOffBytes = 28_400_000, screenOffHours = setOf(0, 1, 2, 3, 4, 5, 6))
    val scan = ScanState(false, "1 app looks like spyware", 142, listOf(
        FindingUi("com.android.sys.helper", "System Helper", Severity.DANGER, listOf("Matches a known stalkerware app (spy family)", "Icon is hidden from the launcher", "Can read notifications and the screen", "Uploaded 31 MB with the screen off")),
        FindingUi("com.example.quickcash", "QuickCash Loans", Severity.WARNING, listOf("Can read contacts, SMS and photos", "Not installed from an app store")),
    ), "Checked 142 apps just now")
    val receipt = ReceiptState(Receipt("Sat 12 Dec", 4_812, 38, 1_337, 212, 64, 11,
        listOf(Ranked("Google", 1900), Ranked("Meta", 820), Ranked("Amazon", 310)), listOf(Ranked("United States", 2100), Ranked("India", 1300), Ranked("Ireland", 600)),
        Ranked("Truecaller", 412), 431, mobileBytes = 1_350_000_000, mobileCost = 7.21, totalBytes = 2_100_000_000, phoneScore = 63), "38 apps went online this week. 3 updates added trackers. You blocked 1,204 tracker connections.")
    val settings = SettingsState(vpnOn = true, desktopServer = true, desktopAddress = "http://192.168.1.23:8787/?key=k7m2pq9xra",
        dataNotice = "Tracker data: AdGuard companies database (CC BY-SA 4.0). Spyware list: Echap stalkerware-indicators (CC BY 4.0). Countries and networks: ip-location-db (public domain). Map: Natural Earth.")
    val contacts = listOf(FirstContactUi("Truecaller", "appsflyer.com", "AppsFlyer", "🇩🇪", "2 h ago", true), FirstContactUi("QuickCash Loans", "upl0ad-x7f9q2.xyz", "Unknown", "🇨🇳", "9 min ago", false))
    val base = Screens(true, pulse, apps, AppSort.DATA, false, null, night, alerts, contacts, scan, receipt, settings)

    // A full year ending today, less on the first days, for the history card.
    val rnd = kotlin.random.Random(5)
    val today = java.time.LocalDate.of(2026, 12, 22)
    fun history(p: Period, days: Long): HistoryUi {
        val data = (0 until days).associate { today.minusDays(it) to rnd.nextLong(900, 5200).let { n -> Totals(n, n * rnd.nextLong(4, 30) / 100, n / 40, n * 410_000, n * 160_000) } }
        val v = HistoryTotals.view(p, today, data)
        val f = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
        return HistoryUi(p, false, v.totals.connections, v.totals.trackers, v.totals.blocked, v.totals.bytes, v.totals.mobileBytes, 184, 31,
            "${v.from.format(f)} to 22 Dec 2026", if (v.partial) "Your history starts on ${v.firstDay!!.format(f)} 2026." else null,
            v.bars.map { HistoryBarUi(it.label, if (it.from == it.to) it.from.format(f) else "${it.from.format(f)} to ${it.to.format(f)}", it.totals.connections, it.totals.trackers, it.totals.blocked, it.totals.bytes, it.recorded) })
    }
    val top = listOf(TopAppUi("com.truecaller", "Truecaller", 412, 30, 12, 9_000_000), TopAppUi("in.startv.hotstar", "Hotstar", 96, 0, 7, 800_000_000), TopAppUi("com.whatsapp", "WhatsApp", 0, 0, 2, 120_000_000))
    val manyNight = night.copy(apps = night.apps + List(20) { NightAppUi("app$it", listOf("Swiggy", "Keep Notes", "Motorola software update", "Zepto", "Flipkart")[it % 5], 3_000L * it, 6_000L * it, it + 1, "8:46 PM to 2:52 AM") })
    val manyDetail = detail.copy(
        companies = detail.companies + List(9) { CompanyNode("Company $it", it % 3 == 0, null, 90_000, 9 - it, listOf("US"), "co$it", false) },
        domains = List(3) { detail.domains }.flatten().mapIndexed { i, d -> d.copy(host = "s$i." + d.host) },
        versions = List(6) { VersionUi("14.$it.0", "$it weeks ago", emptyList(), emptyList()) },
    )
    val full = base.copy(pulse = pulse.copy(topApps = top, periodBytes = 1_350_000_000, free5gBytes = 320_000_000), night = manyNight,
        dismissed = alerts.map { it.copy(key = "x" + it.key) },
        settings = settings.copy(makerName = "Motorola", makerSteps = listOf(MakerStepUi("Background app use", "Settings, Battery, Background app use, Tracker Map: Always allow.", true))))
    val moving = MoveUi(open = true, oldId = "com.uruj.trackermap.debug", oldBuild = 17, hadOld = true)
    val backupIn = ArrivedUi("3 blocks, 1 data limit and your plan, night hours, alerts and look", "Totals for 12 Dec 2026 to 1 Jan 2027. Checked day by day: all 21 days match the file. Saved today at 9:02 PM.", true)
    val historyIn = ArrivedUi("31,204 connections", "From 12 Dec 2026 to 1 Jan 2027. Checked day by day: all 21 days match the file.", true)
    val nav: Map<String, Pair<Screens, Nav.() -> Unit>> = linkedMapOf(
        "01-pulse" to (full to { tab = Tab.PULSE }),
        "02-apps" to (full to { tab = Tab.APPS }),
        "03-app-detail" to (full.copy(detail = manyDetail) to { tab = Tab.APPS }),
        "04-night" to (full to { tab = Tab.NIGHT }),
        "05-alerts" to (full to { tab = Tab.ALERTS }),
        "06-scan" to (full to { tab = Tab.MORE; more = MorePage.SCAN }),
        "07-receipt" to (full to { tab = Tab.MORE; more = MorePage.RECEIPT }),
        "08-settings" to (full to { tab = Tab.MORE; more = MorePage.SETTINGS }),
        "09-onboarding" to (full.copy(onboarded = false) to { }),
        "10-off" to (full.copy(pulse = pulse.copy(vpnOn = false, feed = emptyList(), topAlerts = emptyList(), arcs = emptyList())) to { tab = Tab.PULSE }),
        "11-week" to (full.copy(history = history(Period.WEEK, 3)) to { tab = Tab.PULSE }),
        "12-month" to (full.copy(history = history(Period.MONTH, 400)) to { tab = Tab.PULSE }),
        "13-year" to (full.copy(history = history(Period.YEAR, 400)) to { tab = Tab.PULSE }),
        "14-all" to (full.copy(history = history(Period.ALL, 60)) to { tab = Tab.PULSE }),
        "15-more" to (full to { tab = Tab.MORE }),
        "16-setup" to (full.copy(setupDone = false) to { }),
        "17-search" to (full.copy(search = SearchState("me", listOf(SearchHit("Truecaller", "12 trackers", "com.truecaller", true)), listOf(SearchHit("Meta", "4 apps", null, true)))) to { tab = Tab.MORE; more = MorePage.SEARCH }),
        "19-move-start" to (full.copy(move = moving) to { }),
        "20-move-ask" to (full.copy(move = moving.copy(offered = listOf("trackermap-connections.csv"), backup = backupIn)) to { }),
        "21-move-busy" to (full.copy(move = moving.copy(backup = backupIn, busy = "Bringing in your connections…", done = 18_500, total = 31_204)) to { }),
        "22-move-in" to (full.copy(move = moving.copy(backup = backupIn, history = historyIn)) to { }),
        "23-move-short" to (full.copy(pulse = full.pulse.copy(vpnOn = false), move = moving.copy(problem = "holiday.jpg isn't a Tracker Map file. Pick one that the app's Export or Export CSV made.", history = ArrivedUi("12,000 connections", "From 20 Dec 2026 to 1 Jan 2027. Checked day by day: all 13 days match the file. 1 line couldn't be read, as if the file was cut short. Export it again to get everything.", false))) to { }),
        "24-move-phone" to (full.copy(move = MoveUi(open = true)) to { }),
        "25-move-gone" to (full.copy(move = MoveUi(open = true, hadOld = true, backup = backupIn, history = historyIn)) to { }),
        "26-onboarding-old" to (full.copy(onboarded = false, move = moving.copy(open = false)) to { }),
        "27-pulse-old" to (full.copy(move = moving.copy(open = false)) to { tab = Tab.PULSE }),
        "28-pulse-in" to (full.copy(move = moving.copy(open = false, backup = backupIn, history = historyIn)) to { tab = Tab.PULSE }),
        "18-today" to (full.copy(today = TodayListState(TodayKind.TRACKERS, false, "1,337 tracker connections to 80 places from 12 apps", List(5) { TodayRow("k$it", "app-measurement.com", "Truecaller · Google · United States", "300× · 2 MB · last 3 min ago", if (it < 4) "p" else null, true) })) to { tab = Tab.PULSE }),
    )
    // Which: names (or parts of them) to draw; look, width in dp, text size and height come from the environment.
    val only = args.drop(2)
    val look = Look.valueOf(System.getenv("SHOT_LOOK") ?: "DARK")
    val widthDp = System.getenv("SHOT_WIDTH")?.toInt() ?: 432
    val font = System.getenv("SHOT_FONT")?.toFloat() ?: 1f
    val heightDp = System.getenv("SHOT_HEIGHT")?.toInt() ?: 936
    // "x,y;x,y" in dp: tapped in turn before the picture is taken.
    val taps = System.getenv("SHOT_TAPS")?.split(";")?.map { it.split(",").map(String::toFloat) }.orEmpty()
    Palette.use(look)
    for ((name, v) in nav) {
        if (only.isNotEmpty() && only.none { it in name }) continue
        val d = 2.5f
        val n = Nav().apply(v.second)
        val scene = ImageComposeScene((widthDp * d).toInt(), (heightDp * d).toInt(), Density(d, font)) { CompositionLocalProvider { TrackerMapUi(v.first, NoActions(), n) } }
        var t = 0L
        fun run(frames: Int) { repeat(frames) { t += 150_000_000L; scene.render(t) } }
        run(9)
        for ((x, y) in taps) {
            val at = androidx.compose.ui.geometry.Offset(x * d, y * d)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at); run(1)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at); run(7)
        }
        val suffix = listOfNotNull(look.name.lowercase().takeIf { look != Look.DARK }, "w$widthDp".takeIf { widthDp != 432 }, "f$font".takeIf { font != 1f }).joinToString("") { "-$it" }
        File(out, "$name$suffix.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        println("wrote $name$suffix.png")
    }
}

private val CENTROIDS = mapOf("US" to (39.0 to -98.0), "IE" to (53.3 to -7.7), "SG" to (1.35 to 103.8), "IN" to (19.0 to 73.0), "DE" to (51.0 to 10.0),
    "NL" to (52.3 to 5.3), "CN" to (31.0 to 114.0), "JP" to (35.7 to 139.7), "SE" to (59.3 to 18.0))
