import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.ailegr.trackermap.core.insight.AppScore
import com.ailegr.trackermap.core.insight.HourBucket
import com.ailegr.trackermap.core.insight.Ranked
import com.ailegr.trackermap.core.insight.Receipt
import com.ailegr.trackermap.core.intel.Intel
import com.ailegr.trackermap.core.model.AlertAction
import com.ailegr.trackermap.core.model.AlertKind
import com.ailegr.trackermap.core.model.Severity
import com.ailegr.trackermap.ui.Nav
import com.ailegr.trackermap.ui.Tab
import com.ailegr.trackermap.ui.TrackerMapUi
import com.ailegr.trackermap.ui.model.*
import com.ailegr.trackermap.ui.screens.MorePage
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
        Ranked("Truecaller", 412), 431, 1_350_000_000, 7.21, 2_100_000_000, 63), "38 apps went online this week. 3 updates added trackers. You blocked 1,204 tracker connections.")
    val settings = SettingsState(vpnOn = true, desktopServer = true, desktopAddress = "http://192.168.1.23:8787/?key=k7m2pq9xra",
        dataNotice = "Tracker data: AdGuard companies database (CC BY-SA 4.0). Spyware list: Echap stalkerware-indicators (CC BY 4.0). Countries and networks: ip-location-db (public domain). Map: Natural Earth.")
    val contacts = listOf(FirstContactUi("Truecaller", "appsflyer.com", "AppsFlyer", "🇩🇪", "2 h ago", true), FirstContactUi("QuickCash Loans", "upl0ad-x7f9q2.xyz", "Unknown", "🇨🇳", "9 min ago", false))
    val base = Screens(true, pulse, apps, AppSort.DATA, false, null, night, alerts, contacts, scan, receipt, settings)

    val shots = listOf<Triple<String, Screens, Nav.() -> Unit>>(
        Triple("01-pulse", base, { tab = Tab.PULSE }),
        Triple("02-apps", base, { tab = Tab.APPS }),
        Triple("03-app-detail", base.copy(detail = detail), { tab = Tab.APPS }),
        Triple("04-night", base, { tab = Tab.NIGHT }),
        Triple("05-alerts", base, { tab = Tab.ALERTS }),
        Triple("06-scan", base, { tab = Tab.MORE; more = MorePage.SCAN }),
        Triple("07-receipt", base, { tab = Tab.MORE; more = MorePage.RECEIPT }),
        Triple("08-settings", base, { tab = Tab.MORE; more = MorePage.SETTINGS }),
        Triple("09-onboarding", base.copy(onboarded = false), { }),
        Triple("10-off", base.copy(pulse = pulse.copy(vpnOn = false, feed = emptyList(), topAlerts = emptyList(), arcs = emptyList())), { tab = Tab.PULSE }),
    )
    for ((name, s, setup) in shots) {
        val nav = Nav().apply(setup)
        val scene = ImageComposeScene(1080, 2340, Density(2.5f)) {
            CompositionLocalProvider { TrackerMapUi(s, NoActions(), nav) }
        }
        var img = scene.render(0)
        for (t in 1..12) img = scene.render(t * 200_000_000L)
        File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        println("wrote $name.png")
    }
}

private val CENTROIDS = mapOf("US" to (39.0 to -98.0), "IE" to (53.3 to -7.7), "SG" to (1.35 to 103.8), "IN" to (19.0 to 73.0), "DE" to (51.0 to 10.0),
    "NL" to (52.3 to 5.3), "CN" to (31.0 to 114.0), "JP" to (35.7 to 139.7), "SE" to (59.3 to 18.0))
