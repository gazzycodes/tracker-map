package com.urujlabs.trackermap.e2e

import android.app.NotificationManager
import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.e2e.H.TT
import com.urujlabs.trackermap.e2e.H.find
import com.urujlabs.trackermap.e2e.H.graph
import com.urujlabs.trackermap.e2e.H.sh
import com.urujlabs.trackermap.e2e.H.tab
import com.urujlabs.trackermap.e2e.H.tap
import com.urujlabs.trackermap.e2e.H.traffic
import com.urujlabs.trackermap.e2e.H.waitForFlows
import com.urujlabs.trackermap.e2e.H.waitUntil
import com.urujlabs.trackermap.notify.Notifier
import com.urujlabs.trackermap.vpn.TrackerVpnService
import com.urujlabs.trackermap.vpn.VpnStatus
import com.urujlabs.trackermap.work.Recovery
import com.urujlabs.trackermap.work.WatchdogJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.regex.Pattern

/**
 * One person's journey through the app, in order, on a real (emulated) phone with real internet:
 * set up, watch a separate app's traffic, block it every way the app offers, change networks, Private DNS,
 * installs, the scan, the receipt, export, the tile, the notification, a rival VPN, low storage, airplane mode
 * and a long busy run. The helper app (testtraffic) plays "some app on your phone".
 *
 * The workflow clears the app's data first, so test 01 starts from a fresh install.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class E2eTest {
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(RetryOnce()).around(FailureCapture())

    /** Each test starts with the helper app free to go online, so one failure can't take the rest down with it. */
    @org.junit.Before fun freeTheHelperApp() {
        var changed = false
        for (r in graph.db.rules()) if ((r.target as? Target.App)?.packageName == TT || r.forApp == TT) { graph.db.deleteRule(r.id); changed = true }
        if (TT in graph.db.quarantined()) { graph.db.setQuarantine(TT, false, System.currentTimeMillis()); changed = true }
        graph.db.setBudget(TT, null)
        if (graph.settings.now.quarantineNewApps) graph.settings.update { it.copy(quarantineNewApps = false) }
        graph.notifyRulesChanged(); Thread.sleep(if (changed) 1_000 else 200)
    }

    private val google = "https://www.google.com/generate_204"
    private val facebook = "https://graph.facebook.com/"
    private val plainHttp = "http://example.com/"
    private val cloudflare = "https://www.cloudflare.com/cdn-cgi/trace"
    private val download = "https://speed.cloudflare.com/__down?bytes=600000"
    private val basic = listOf(google, plainHttp)

    private fun openDetail() {
        H.launch(app = TT)
        H.scrollToTop() // the same app's page keeps where it was left, as on a phone
        // The controls sit above every list on the page.
        find("Block always", 10_000, start = true)
    }

    /** The app's page with the finer controls unfolded. */
    private fun openControls() {
        openDetail()
        for (attempt in 1..4) {
            find("More controls", 10_000)
            if (H.has(By.text("Hide"))) return
            val b = runCatching { H.device.findObject(By.text("Show"))?.visibleBounds }.getOrNull()
            if (b == null || b.centerY() > H.device.displayHeight * 0.80) { H.nudgeUp(); continue }
            H.device.click(b.centerX(), b.centerY())
            if (H.device.wait(Until.hasObject(By.text("Hide")), 3_000)) return
        }
        throw AssertionError("More controls did not open")
    }

    private fun rulesFor(w: When) = graph.db.rules().any { !it.allow && (it.target as? Target.App)?.packageName == TT && it.whenever == w }

    private fun expectBlocked(why: String, background: Boolean = false) {
        val since = System.currentTimeMillis()
        val r = traffic(basic, background = background)
        assertTrue("$why: the helper app still got through: ${r.ok}", r.ok.isEmpty())
        // Nothing the app recorded as allowed may have received data.
        Thread.sleep(3_000)
        val fs = H.ttFlows(since)
        assertTrue("$why: a connection was let through: ${fs.filter { !it.blocked && it.bytesDown > 0 }.map { it.label }}",
            fs.none { !it.blocked && it.bytesDown > 0 })
    }

    private fun expectAllowed(why: String, background: Boolean = false) {
        // Networks on CI runners hiccup: allow one retry before calling it a failure.
        var r = traffic(basic, background = background)
        if (!r.allOk(basic)) { Thread.sleep(3_000); r = traffic(basic, background = background) }
        assertTrue("$why: requests failed: ${r.failed}", r.allOk(basic))
    }

    private fun wifiAvailable(): Boolean = H.ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI)

    private fun setWifi(on: Boolean) {
        sh("svc wifi " + if (on) "enable" else "disable")
        if (on) {
            // The Android 15 emulator on CI sometimes turns Wi-Fi back on without joining its network. Log what it
            // says, then switch it off and on once more, as a person would, before calling it a failure.
            val joined = runCatching { waitUntil("Wi-Fi connected", 30_000) { H.net() == NetType.WIFI } }.isSuccess
            if (!joined) {
                H.log("== emulator Wi-Fi did not rejoin after 30 s; switching it off and on again")
                sh("cmd wifi status")
                sh("svc wifi disable"); Thread.sleep(3_000); sh("svc wifi enable")
                waitUntil("Wi-Fi connected", 60_000) { H.net() == NetType.WIFI }
            }
        } else waitUntil("on mobile data", 45_000) { H.net() == NetType.MOBILE }
        Thread.sleep(2_000) // let the VPN's own view of the network settle
    }

    // ------------------------------------------------------------------------------------------------

    @Test fun t01_firstRunSetupAndVpnConsent() {
        H.onboardAndTurnOn(skipSetup = false)
        // A fresh install walks through the three setup steps, as a new person would.
        if (!graph.settings.now.setupDone) {
            val before = graph.settings.now
            find("Your phone company", 15_000, scroll = false)
            find("Phone company")
            H.tapExact("Next")
            find("Your data plan")
            H.tapExact("Not sure") // means unlimited, and moves on to the last step
            find("Keep it running")
            find("Runs without battery limits")
            assertEquals("Not sure should mean an unlimited plan", com.urujlabs.trackermap.core.insight.PlanKind.UNLIMITED, graph.settings.now.planKind)
            H.tapExact("Done")
            waitUntil("setup finished", 5_000) { graph.settings.now.setupDone }
            H.answerSystemDialogs(4_000) // a fresh install that skipped the notification button is asked now
            graph.settings.update { it.copy(planKind = before.planKind) }
        }
        find("Tracker Map", scroll = false)
        // On a slow phone the notification question can appear a few seconds after setup ends; answer it whenever it shows.
        var shown = false
        val end = System.currentTimeMillis() + 20_000
        while (!shown && System.currentTimeMillis() < end) {
            if (H.device.hasObject(By.pkg(Pattern.compile(".*permissioncontroller.*")))) H.answerSystemDialogs(2_000)
            shown = H.device.wait(Until.hasObject(By.desc("Monitoring on")), 1_000)
        }
        assertTrue("power button should say monitoring is on", shown)
        val nm = H.ctx.getSystemService(NotificationManager::class.java)
        // Notifications were only just allowed at the end of setup (the question can come late on a slow phone).
        val shownSoon = runCatching {
            waitUntil("status notification shown", 40_000) { H.clearPermissionQuestion(); nm.activeNotifications.any { it.id == Notifier.STATUS_ID } }
        }.isSuccess
        if (!shownSoon) {
            // The question never came up this time (seen once on a slow Android 13 emulator); the app asks again on its next
            // opening, so do what a person would: open it again and answer.
            H.log("no notification question after setup; reopening the app")
            H.launch()
            waitUntil("status notification shown after reopening", 40_000) { H.clearPermissionQuestion(); nm.activeNotifications.any { it.id == Notifier.STATUS_ID } }
        }
        assertTrue("land should be drawn on the globe", graph.intelOrEmpty.land.size > 1000)
    }

    @Test fun t02_seesTheOtherAppsConnectionsWithCompanyAndCountry() {
        H.ensureOn()
        val since = System.currentTimeMillis()
        val r = traffic(listOf(google, facebook, plainHttp, cloudflare), dns = listOf("app-measurement.com"))
        assertTrue("helper app could not reach the internet through the VPN: ${r.failed}", r.ok.size >= 3)
        // Byte counts are saved a little after the connection closes, so wait for them too.
        val fs = waitForFlows(since, "flows for google, facebook and example.com, with google's bytes counted", timeoutMs = 40_000) { fs ->
            val hosts = fs.mapNotNull { it.host }.toSet()
            "www.google.com" in hosts && "graph.facebook.com" in hosts && "example.com" in hosts &&
                fs.any { it.host == "www.google.com" && it.bytesDown > 0 }
        }
        val g = fs.first { it.host == "www.google.com" }
        assertEquals("Google", g.owner)
        assertTrue("google got no data", g.bytesDown > 0 || fs.any { it.host == "www.google.com" && it.bytesDown > 0 })
        assertEquals("edge networks show the phone's own country", graph.intelOrEmpty.homeCountry, g.countryCode)
        assertTrue(fs.first { it.host == "graph.facebook.com" }.owner.startsWith("Meta"))
        assertTrue("every flow should belong to the helper app", fs.all { it.packageName == TT })
        // On screen: the Apps tab lists it, and its detail shows who it talked to.
        H.launch()
        tab("Apps")
        find("Traffic Test")
        openDetail()
        find("Google")
    }

    @Test fun t03_mobileAndWifiDataAreCountedApart() {
        H.ensureOn()
        sh("svc data enable")
        val hasWifi = wifiAvailable()
        if (hasWifi) setWifi(false)
        assumeTrue("emulator has no mobile data network", H.net() == NetType.MOBILE)
        val m0 = graph.live.snapshot.value.today.mobileBytes
        var r = traffic(listOf(download))
        // Right after Wi-Fi goes off the mobile network can still be settling; a person would try again.
        if (r.ok.isEmpty()) { Thread.sleep(5_000); r = traffic(listOf(download)) }
        assertTrue("download failed on mobile data: ${r.failed}", r.ok.isNotEmpty())
        waitUntil("mobile data counted (was $m0)", 15_000) { graph.live.snapshot.value.today.mobileBytes > m0 + 300_000 }
        if (hasWifi) {
            setWifi(true)
            val t1 = graph.live.snapshot.value.today
            var r2 = traffic(listOf(download))
            // Same as on mobile: right after Wi-Fi comes back the network can still be settling.
            if (r2.ok.isEmpty()) { Thread.sleep(5_000); r2 = traffic(listOf(download)) }
            assertTrue("download failed on Wi-Fi after switching: ${r2.failed}", r2.ok.isNotEmpty())
            waitUntil("Wi-Fi data counted", 15_000) { graph.live.snapshot.value.today.bytes > t1.bytes + 300_000 }
            val grew = graph.live.snapshot.value.today.mobileBytes - t1.mobileBytes
            assertTrue("Wi-Fi traffic was counted as mobile data ($grew bytes)", grew < 100_000)
        }
    }

    @Test fun t04_blockAlways() {
        H.ensureOn()
        openDetail()
        H.toggle("Block always", "rule saved") { rulesFor(When.ALWAYS) }
        expectBlocked("Block always")
        openDetail()
        H.toggle("Block always", "rule removed") { !rulesFor(When.ALWAYS) }
        expectAllowed("after unblocking")
    }

    @Test fun t05_quarantine() {
        H.ensureOn()
        openControls()
        H.toggle("Quarantine", "quarantined") { TT in graph.db.quarantined() }
        expectBlocked("Quarantine")
        openControls()
        H.toggle("Quarantine", "let out") { TT !in graph.db.quarantined() }
        expectAllowed("after quarantine")
    }

    @Test fun t06_blockOnMobileDataOnly() {
        H.ensureOn()
        val hasWifi = wifiAvailable()
        openControls()
        H.toggle("Block on mobile data", "rule saved") { rulesFor(When.ON_MOBILE) }
        if (hasWifi) setWifi(false)
        if (H.net() == NetType.MOBILE) expectBlocked("Block on mobile data, on mobile")
        if (hasWifi) {
            setWifi(true)
            expectAllowed("Block on mobile data, on Wi-Fi")
        }
        openControls()
        H.toggle("Block on mobile data", "rule removed") { !rulesFor(When.ON_MOBILE) }
        expectAllowed("after removing the mobile rule")
    }

    @Test fun t07_dailyMobileDataLimit() {
        H.ensureOn()
        val hasWifi = wifiAvailable()
        openControls()
        H.toggle("50 MB", "limit saved") { graph.db.budgets()[TT] == 50_000_000L }
        // Pretend it already used 60 MB of mobile data today.
        val now = System.currentTimeMillis()
        graph.db.saveFlows(listOf(Flow(0, H.ttUid, TT, now - 60_000, now - 59_000, "used-today.test", "192.0.2.1", 443, 6, null, 0,
            "Test", null, null, false, 1_000_000, 59_000_000, true, NetType.MOBILE, false)), listOf(null))
        graph.notifyRulesChanged()
        if (hasWifi) setWifi(false)
        if (H.net() == NetType.MOBILE) expectBlocked("over its daily mobile limit")
        if (hasWifi) { setWifi(true); expectAllowed("over the mobile limit but on Wi-Fi") }
        openControls()
        H.toggle("None", "limit removed") { TT !in graph.db.budgets() }
        expectAllowed("after removing the limit")
    }

    @Test fun t08_blockWithTheScreenOff() {
        H.ensureOn()
        openControls()
        H.toggle("Block with the screen off", "rule saved") { rulesFor(When.SCREEN_OFF) }
        sh("input keyevent KEYCODE_SLEEP")
        waitUntil("screen off", 10_000) { !H.device.isScreenOn }
        Thread.sleep(1_500)
        try {
            expectBlocked("screen off", background = true)
        } finally {
            sh("input keyevent KEYCODE_WAKEUP"); sh("wm dismiss-keyguard"); Thread.sleep(1_500)
        }
        expectAllowed("screen back on", background = true)
        openControls()
        H.toggle("Block with the screen off", "rule removed") { !rulesFor(When.SCREEN_OFF) }
    }

    @Test fun t09_privateDnsStrictStillWorksAndNamesServers() {
        H.ensureOn()
        sh("settings put global private_dns_specifier dns.google")
        sh("settings put global private_dns_mode hostname")
        try {
            waitUntil("app notices Private DNS", 30_000) { graph.live.snapshot.value.privateDns }
            val since = System.currentTimeMillis()
            expectAllowed("with Private DNS on")
            waitForFlows(since, "server names still known with Private DNS") { fs -> fs.any { it.host == "www.google.com" } }
            // The note about it is calm and can be put away.
            graph.settings.update { it.copy(privateDnsNoteHidden = false) }
            H.launch(); H.scrollToTop()
            find("Private DNS is on")
            tap("Got it")
            waitUntil("note hidden", 5_000) { graph.settings.now.privateDnsNoteHidden }
        } finally {
            sh("settings put global private_dns_mode opportunistic")
            sh("settings delete global private_dns_specifier")
        }
    }

    @Test fun t10_ipv6() {
        H.ensureOn()
        val v6 = runCatching { Socket().use { it.connect(InetSocketAddress("2001:4860:4860::8888", 443), 4_000) }; true }.getOrDefault(false)
        assumeTrue("this emulator's network has no IPv6", v6)
        val since = System.currentTimeMillis()
        val r = traffic(listOf("https://ipv6.google.com/"))
        assertTrue("IPv6 request failed through the VPN: ${r.failed}", r.ok.isNotEmpty())
        waitForFlows(since, "an IPv6 flow") { fs -> fs.any { it.ip.contains(':') } }
    }

    @Test fun t11_installsUpdatesAndRemovalsWhileWatching() {
        H.ensureOn()
        assumeTrue("helper APK not pushed", sh("ls /data/local/tmp/tt.apk").contains("tt.apk"))
        assertTrue(sh("pm install -r -t /data/local/tmp/tt.apk").contains("Success"))
        Thread.sleep(2_000)
        assertTrue("monitoring stopped after an app update", H.vpnOn)
        expectAllowed("after the helper app was updated")

        // "Quarantine new apps": a freshly installed app stays offline.
        H.launch(); tab("More"); tab("More"); tap("Settings")
        H.toggle("Quarantine new apps", "setting on") { graph.settings.now.quarantineNewApps }
        try {
            assertTrue(sh("pm uninstall $TT").contains("Success"))
            Thread.sleep(2_000)
            assertTrue(sh("pm install -t /data/local/tmp/tt.apk").contains("Success"))
            waitUntil("new app quarantined", 30_000) { TT in graph.db.quarantined() }
            assertTrue("monitoring stopped after an install", H.vpnOn)
            expectBlocked("new app in quarantine")
            openControls()
            H.toggle("Quarantine", "let out") { TT !in graph.db.quarantined() }
            expectAllowed("reinstalled app let out (new uid)")
        } finally {
            // Whatever happened above, the helper app must not stay offline for the tests after this one.
            graph.settings.update { it.copy(quarantineNewApps = false) }
            if (TT in graph.db.quarantined()) {
                graph.db.setQuarantine(TT, false, System.currentTimeMillis())
                graph.notifyRulesChanged()
                Thread.sleep(1_500)
            }
        }
    }

    @Test fun t12_spywareScan() {
        H.ensureOn()
        H.launch(); tab("More"); tab("More"); tap("Spyware scan")
        H.click(By.text(Pattern.compile("Scan( again)?")))
        assertTrue("scan didn't finish", H.device.wait(Until.hasObject(By.text("Scan again")), 60_000))
    }

    @Test fun t13_todaysReceiptAndShare() {
        H.ensureOn()
        H.launch(); tab("More"); tab("More"); tap("Today's receipt")
        find("MY PHONE'S DAY", 20_000)
        tap("Share")
        val sheet = H.device.wait(Until.hasObject(By.pkg(Pattern.compile("android|com\\.android\\.intentresolver|com\\.google\\.android\\.intentresolver")).depth(0)), 10_000)
        assertTrue("share sheet didn't open", sheet)
        assertTrue("receipt image not written", File(H.ctx.cacheDir, "share/receipt.png").length() > 10_000)
        H.device.pressBack()
    }

    @Test fun t14_exportCsv() {
        H.ensureOn()
        H.launch(); tab("More"); tab("More"); tap("Settings")
        tap("Export CSV")
        val f = File(H.ctx.cacheDir, "share/trackermap-connections.csv")
        waitUntil("CSV written", 20_000) { f.length() > 100 }
        assertTrue(f.readLines().first().startsWith("time_ms,app,package"))
        assertTrue("CSV has no helper-app rows", f.readLines().any { it.contains(TT) })
        assertTrue("share sheet didn't open", H.device.wait(Until.hasObject(By.pkg(Pattern.compile("android|com\\.android\\.intentresolver|com\\.google\\.android\\.intentresolver")).depth(0)), 10_000))
        H.device.pressBack()
    }

    @Test fun t15_quickSettingsTile() {
        H.ensureOn()
        val tile = "${H.pkg}/com.urujlabs.trackermap.work.QuickTile"
        sh("cmd statusbar add-tile $tile")
        try {
            // A person opens Quick Settings first; the tile only answers while it's showing.
            sh("cmd statusbar expand-settings"); Thread.sleep(1_500)
            sh("cmd statusbar click-tile $tile")
            waitUntil("off from the tile", 15_000) { H.status == VpnStatus.OFF && !H.systemVpnUp() }
            sh("cmd statusbar expand-settings"); Thread.sleep(1_500)
            sh("cmd statusbar click-tile $tile")
            waitUntil("on from the tile", 20_000) { H.vpnOn && H.systemVpnUp() }
        } finally {
            sh("cmd statusbar collapse")
            sh("cmd statusbar remove-tile $tile")
        }
        expectAllowed("after the tile turned it back on")
    }

    @Test fun t16_turnOffFromTheNotification() {
        H.ensureOn()
        // Earlier tests leave alerts that push the status notification below the fold; clear them as a person would.
        val nm = H.ctx.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.id != Notifier.STATUS_ID }.forEach { nm.cancel(it.tag, it.id) }
        H.device.openNotification()
        var off = H.device.wait(Until.findObject(By.text(Pattern.compile("(?i)turn off"))), 4_000)
        if (off == null) {
            // Quiet notifications are collapsed: expand it like a person would (its arrow, or a swipe down).
            val title = H.device.wait(Until.findObject(By.textContains("Tracker Map is watching")), 6_000)
            var row = title; var arrow: androidx.test.uiautomator.UiObject2? = null
            repeat(6) { if (arrow == null && row != null) { arrow = row!!.findObject(By.res("android:id/expand_button")); row = row!!.parent } }
            if (arrow != null) arrow!!.click() else title?.swipe(Direction.DOWN, 0.8f)
            off = H.device.wait(Until.findObject(By.text(Pattern.compile("(?i)turn off"))), 4_000)
            // Grouped with another of our notifications: open each collapsed one, as a person would.
            if (off == null) for (e in H.device.findObjects(By.desc(Pattern.compile("(?i)expand")))) {
                runCatching { e.click() }
                off = H.device.wait(Until.findObject(By.text(Pattern.compile("(?i)turn off"))), 2_000)
                if (off != null) break
            }
        }
        if (off == null) { H.dump("notification-shade"); throw AssertionError("No \"Turn off\" button on the status notification") }
        H.click(By.text(Pattern.compile("(?i)turn off"))) // the notification redraws its numbers; tap by position
        // A tap while the shade is still sliding open can miss; a person would tap again.
        val gone = runCatching { waitUntil("off from the notification", 8_000) { H.status == VpnStatus.OFF && !H.systemVpnUp() } }.isSuccess
        if (!gone) {
            H.log("first Turn off tap didn't take; tapping again")
            H.device.wait(Until.findObject(By.text(Pattern.compile("(?i)turn off"))), 3_000)?.let { H.click(By.text(Pattern.compile("(?i)turn off"))) }
            waitUntil("off from the notification", 15_000) { H.status == VpnStatus.OFF && !H.systemVpnUp() }
        }
        sh("cmd statusbar collapse")
        // And on again with the power button in the app.
        H.launch(); H.scrollToTop()
        H.click(By.desc(Pattern.compile("Monitoring (on|off)")))
        H.answerSystemDialogs(4_000)
        waitUntil("on from the power button", 20_000) { H.vpnOn && H.systemVpnUp() }
    }

    @Test fun t17_anotherVpnTakesOver() {
        H.ensureOn()
        sh("appops set $TT ACTIVATE_VPN allow")
        sh("am start -n $TT/.RivalActivity --es cmd start")
        try {
            waitUntil("monitoring stops when another VPN starts", 20_000) { H.status == VpnStatus.OFF }
            val nm = H.ctx.getSystemService(NotificationManager::class.java)
            waitUntil("'Monitoring stopped' notification", 5_000) { nm.activeNotifications.any { it.id == Notifier.STOPPED_ID } }
            assertTrue("the app still thinks monitoring is wanted", !graph.settings.now.vpnWanted)
        } finally {
            sh("am start -n $TT/.RivalActivity --es cmd stop")
            Thread.sleep(2_000)
        }
        H.launch(); H.scrollToTop()
        tap("Turn on monitoring")
        H.answerSystemDialogs(5_000)
        waitUntil("back on after the other VPN", 20_000) { H.vpnOn && H.systemVpnUp() }
        val nm = H.ctx.getSystemService(NotificationManager::class.java)
        assertTrue("old 'stopped' notification should be cleared", nm.activeNotifications.none { it.id == Notifier.STOPPED_ID })
        expectAllowed("after taking the VPN back")
    }

    @Test fun t18_lowStorage() {
        H.ensureOn()
        sh("cmd devicestoragemonitor force-low -f")
        try {
            val since = System.currentTimeMillis()
            expectAllowed("phone low on storage")
            waitForFlows(since, "still recording with low storage") { it.isNotEmpty() }
            H.launch(); tab("Apps"); tab("Alerts"); tab("Pulse")
        } finally {
            sh("cmd devicestoragemonitor reset -f")
        }
    }

    @Test fun t19_airplaneModeAndBack() {
        H.ensureOn()
        assumeTrue("airplane mode command needs Android 11+", H.sdk >= 30)
        sh("cmd connectivity airplane-mode enable")
        try {
            Thread.sleep(4_000)
            traffic(listOf(google), timeoutMs = 60_000) // fails, and must not wedge anything
        } finally {
            sh("cmd connectivity airplane-mode disable")
        }
        waitUntil("network back", 60_000) { H.net() != NetType.NONE }
        Thread.sleep(3_000)
        assertTrue("monitoring didn't survive airplane mode", H.vpnOn)
        expectAllowed("after airplane mode")
    }

    @Test fun t20_longBusyRunKeepsMemoryFlat() {
        H.ensureOn()
        System.gc(); Thread.sleep(1_000)
        val pss0 = Debug.getPss()
        val c0 = graph.live.snapshot.value.today.connections
        repeat(6) { traffic(listOf(google, plainHttp, cloudflare, download), repeat = 5, timeoutMs = 120_000) }
        waitUntil("connections counted", 15_000) { graph.live.snapshot.value.today.connections >= c0 + 60 }
        System.gc(); Thread.sleep(2_000)
        val grownKb = Debug.getPss() - pss0
        H.log("PSS grew by ${grownKb / 1024} MB over ~120 requests")
        assertTrue("memory grew by ${grownKb / 1024} MB during a busy run", grownKb < 40_000)
        expectAllowed("after the busy run")
    }

    @Test fun t21_unlimited5gIsShownButNotCounted() {
        H.ensureOn()
        val hasWifi = wifiAvailable()
        // A real phone-access grant, so the real 5G watch starts on this Android version without crashing.
        sh("pm grant ${H.ctx.packageName} android.permission.READ_PHONE_STATE")
        graph.settings.update { it.copy(unlimited5g = true) }
        com.urujlabs.trackermap.vpn.DeviceState.forced5g = true // emulators can't show 5G
        try {
            if (hasWifi) setWifi(false)
            assumeTrue("emulator has no mobile data network", H.net() == NetType.MOBILE)
            Thread.sleep(2_000)
            assertTrue("monitoring stopped after turning on unlimited 5G", H.vpnOn && H.systemVpnUp())
            // 1. Traffic on 5G is recorded as 5G and shown apart.
            val since = System.currentTimeMillis()
            val t0 = graph.live.snapshot.value.today
            var r = traffic(listOf(download))
            if (r.ok.isEmpty()) { Thread.sleep(5_000); r = traffic(listOf(download)) }
            assertTrue("download failed on 5G: ${r.failed}", r.ok.isNotEmpty())
            waitUntil("5G data counted apart", 15_000) { graph.live.snapshot.value.today.mobile5gBytes > t0.mobile5gBytes + 300_000 }
            waitForFlows(since, "a flow saved as 5G", timeoutMs = 30_000) { fs -> fs.any { it.net == NetType.MOBILE_5G && it.bytes > 300_000 } }
            H.launch()
            tab("Pulse")
            find("not counted", 15_000)
            // 2. "Block on mobile data" still covers 5G.
            openControls()
            H.toggle("Block on mobile data", "rule saved") { rulesFor(When.ON_MOBILE) }
            expectBlocked("Block on mobile data, on 5G")
            openControls()
            H.toggle("Block on mobile data", "rule removed") { !rulesFor(When.ON_MOBILE) }
            expectAllowed("after removing the mobile rule, on 5G")
            // 3. A daily limit ignores free 5G, and counts it again once the setting is off.
            // Earlier tests left mobile data on the helper app today, so the limit sits 50 MB above what already counts.
            val now = System.currentTimeMillis()
            val dayStart = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val counted = graph.db.mobileBytesByApp(dayStart, count5g = false)[TT] ?: 0L
            graph.db.setBudget(TT, counted + 50_000_000L)
            graph.db.saveFlows(listOf(Flow(0, H.ttUid, TT, now - 60_000, now - 59_000, "used-on-5g.test", "192.0.2.1", 443, 6, null, 0,
                "Test", null, null, false, 1_000_000, 59_000_000, true, NetType.MOBILE_5G, false)), listOf(null))
            graph.notifyRulesChanged()
            Thread.sleep(1_500)
            expectAllowed("60 MB on free 5G, 50 MB left on the limit")
            graph.settings.update { it.copy(unlimited5g = false) }
            Thread.sleep(1_500)
            expectBlocked("60 MB on 5G, 50 MB left on the limit, 5G counted")
        } finally {
            graph.db.setBudget(TT, null)
            graph.settings.update { it.copy(unlimited5g = false) }
            com.urujlabs.trackermap.vpn.DeviceState.forced5g = null
            graph.notifyRulesChanged()
            if (hasWifi) setWifi(true)
        }
        expectAllowed("after the 5G test")
    }

    @Test fun t22_dataPlanAnywhere() {
        H.ensureOn()
        val before = graph.settings.now
        val zone = java.time.ZoneId.systemDefault()
        val yesterday = java.time.LocalDate.now(zone).minusDays(1)
        try {
            // A monthly plan in dollars that started again on or before yesterday, with 2 GB used yesterday.
            graph.settings.update {
                it.copy(planKind = com.urujlabs.trackermap.core.insight.PlanKind.PER_MONTH, planGbPerMonth = 10.0,
                    planResetDay = minOf(yesterday.dayOfMonth, 28), planRupees = 100.0, currency = "$")
            }
            val at = yesterday.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
            graph.db.saveFlows(listOf(Flow(0, H.ttUid, TT, at, at + 1_000, "used-yesterday.test", "192.0.2.1", 443, 6, null, 0,
                "Test", null, null, false, 1_000_000_000, 1_000_000_000, true, NetType.MOBILE, false)), listOf(null))
            H.launch(); tab("More"); tab("More"); tap("Settings")
            find("Per month")
            find("So 1 GB costs you", 10_000)
            find("$10", 10_000) // 100 dollars for 10 GB
            H.launch(); tab("Pulse")
            find("Mobile data this month", 15_000)
            // The ring counts yesterday's 2 GB because it's inside this month's allowance.
            val plan = graph.settings.now.plan
            val todayStart = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            val earlier = graph.db.bytesOn(NetType.entries.filter { plan.counts(it) }, plan.periodStart(System.currentTimeMillis(), zone), todayStart)
            assertTrue("this month's earlier mobile data not counted: $earlier", earlier >= 2_000_000_000L)
            // Unlimited: usage only, no ring and no money.
            H.launch(); tab("More"); tab("More"); tap("Settings")
            // The pill's own text exactly: "My plan has unlimited 5G" further down also says unlimited.
            H.scrollToTop()
            H.tapExact("Plan") // the shortcut at the top of Settings
            find("My data limit is", 10_000)
            H.click(By.text("Unlimited"))
            waitUntil("plan set to unlimited", 10_000) { graph.settings.now.planKind == com.urujlabs.trackermap.core.insight.PlanKind.UNLIMITED }
            H.launch(); tab("Pulse")
            find("unlimited plan", 15_000)
            assertTrue("monitoring stopped while changing the plan", H.vpnOn)
        } finally {
            graph.settings.update {
                it.copy(planKind = before.planKind, planGbPerMonth = before.planGbPerMonth, planResetDay = before.planResetDay,
                    planRupees = before.planRupees, currency = before.currency, unlimited5g = before.unlimited5g)
            }
        }
        expectAllowed("after changing the plan")
    }

    /** Taps the Block or Unblock at the end of a company's row on the app's page. */
    private fun tapCompanyButton(company: String, label: String) {
        val near = (30 * H.ctx.resources.displayMetrics.density).toInt() // half a row: never the button of the row above or below
        for (attempt in 1..12) {
            try {
                val y = find(company, 10_000, scroll = true).visibleBounds.centerY()
                val b = H.device.findObjects(By.text(label)).map { it.visibleBounds }.minByOrNull { Math.abs(it.centerY() - y) }
                // The list may still be moving, or the numbers in it changing the order: tap only when the row was in the
                // same place before and after its button was read.
                Thread.sleep(300)
                val still = find(company, 10_000, scroll = false).visibleBounds.centerY() == y
                if (b == null || !still || Math.abs(b.centerY() - y) > near) {
                    if (attempt == 12) throw AssertionError("no $label on the row of $company")
                    if (still) H.nudgeUp()
                    continue
                }
                H.device.click(b.centerX(), b.centerY()); H.device.waitForIdle(2_000)
                // Blocking a company the app also needs asks first.
                if (label == "Block" && H.device.wait(Until.hasObject(By.text("Block anyway")), 1_500)) tap("Block anyway")
                return
            } catch (e: androidx.test.uiautomator.StaleObjectException) { if (attempt == 12) throw e; Thread.sleep(200) }
        }
    }

    /** Taps the button labelled [label] on the same row as [text]. */
    private fun tapOnRow(text: String, label: String) {
        for (attempt in 1..10) {
            try {
                val y = find(text, 10_000, scroll = true).visibleBounds.centerY()
                val btn = H.device.findObjects(By.text(label)).minByOrNull { Math.abs(it.visibleBounds.centerY() - y) }
                val b = btn?.visibleBounds
                if (b == null || Math.abs(b.centerY() - y) >= 160) {
                    // The row's text is on screen but its button is still below the fold: scroll a little, as a person would.
                    if (attempt == 10) throw AssertionError(if (b == null) "no $label next to $text" else "the nearest $label is not on the row of $text")
                    val w = H.device.displayWidth / 2; val h = H.device.displayHeight
                    H.device.swipe(w, h * 3 / 5, w, h * 2 / 5, 20); Thread.sleep(500)
                    continue
                }
                H.device.click(b.centerX(), b.centerY()); H.device.waitForIdle(2_000); return
            } catch (e: androidx.test.uiautomator.StaleObjectException) { if (attempt == 10) throw e; Thread.sleep(200) }
        }
    }

    private fun alertDismissed(key: String) = graph.db.alerts(500, includeDismissed = true).none { it.key == key } ||
        graph.db.alerts(500, onlyDismissed = true).any { it.key == key }

    /** The app's page with every company showing, when it has more than fit unfolded. */
    private fun openCompanies() {
        openDetail()
        find("Who it talks to", 10_000)
        val companies = graph.db.flows(System.currentTimeMillis() - 7 * 86_400_000L, pkg = TT).map { it.owner }.distinct().size
        if (companies > 6 && !H.has(By.text(Pattern.compile("Show fewer")))) runCatching { tap("Show all", start = true) }
    }

    private fun companyRule() = graph.db.rules().any { !it.allow && it.forApp == TT && it.target is Target.Company }

    @Test fun t23_blockOneCompanyFromAnAppsPage() {
        H.ensureOn()
        assumeTrue("this edition can't block companies", com.urujlabs.trackermap.StoreConfig.blockingLevel == com.urujlabs.trackermap.core.rules.BlockingLevel.FULL)
        val since = System.currentTimeMillis()
        traffic(listOf(google, facebook))
        waitForFlows(since, "the app talked to Google and Meta", timeoutMs = 40_000) { fs ->
            fs.any { it.host == "graph.facebook.com" } && fs.any { it.host == "www.google.com" }
        }
        // On the app's page, block only Meta.
        openCompanies()
        tapCompanyButton("Meta", "Block")
        waitUntil("Meta blocked for this app", 10_000) { companyRule() }
        val blocked = graph.db.rules().mapNotNull { r -> (r.target as? Target.Company)?.name?.takeIf { r.forApp == TT } }
        assertTrue("the button on Meta's row blocked $blocked", blocked.size == 1 && blocked[0].startsWith("Meta"))
        Thread.sleep(1_000)
        var r = traffic(listOf(google, facebook))
        if (google !in r.ok) { Thread.sleep(3_000); r = traffic(listOf(google, facebook)) }
        assertTrue("Meta still reachable after blocking it: ${r.ok}", facebook !in r.ok)
        assertTrue("blocking Meta also cut off Google: ${r.failed}", google in r.ok)
        // Unblock it from the same row.
        openCompanies()
        tapCompanyButton("Meta", "Unblock")
        waitUntil("Meta unblocked", 10_000) { !companyRule() }
        Thread.sleep(1_000)
        var r2 = traffic(listOf(facebook))
        if (facebook !in r2.ok) { Thread.sleep(3_000); r2 = traffic(listOf(facebook)) }
        assertTrue("Meta still blocked after unblocking: ${r2.failed}", facebook in r2.ok)
    }

    @Test fun t24_ignoreAnAlertThenUndoAndRestore() {
        H.ensureOn()
        val key = "e2e-alert-" + System.currentTimeMillis()
        val title = "Test alert " + (System.currentTimeMillis() % 100_000)
        graph.db.addAlert(
            com.urujlabs.trackermap.core.model.Alert(
                key, com.urujlabs.trackermap.core.model.AlertKind.FIRST_CONTACT, com.urujlabs.trackermap.core.model.Severity.INFO,
                System.currentTimeMillis() + 60_000, TT, title, "Made by the test.", listOf(com.urujlabs.trackermap.core.model.AlertAction.IGNORE),
            ),
        )
        H.launch(); tab("Alerts"); H.scrollToTop()
        tap("To look at (")
        find(title, 25_000) // the list refreshes every 15 seconds
        tapOnRow(title, "Ignore")
        waitUntil("alert ignored", 5_000) { alertDismissed(key) }
        tap("Undo")
        waitUntil("alert back after Undo", 5_000) { !alertDismissed(key) }
        find(title)
        // Ignore it again and bring it back from the Ignored list.
        tapOnRow(title, "Ignore")
        waitUntil("alert ignored again", 5_000) { alertDismissed(key) }
        Thread.sleep(6_500) // let the Undo line go, so the title shows only on its row in the list
        tap("Ignored (")
        // On a small screen the list ends under the tab bar: bring the Restore button clear of it first.
        find("Restore", 10_000, scroll = true)
        tapOnRow(title, "Restore")
        waitUntil("alert restored from the Ignored list", 5_000) { !alertDismissed(key) }
        graph.db.dismissAlert(key)
    }

    @Test fun t25_backupRoundTripAndSetupFromSettings() {
        H.ensureOn()
        val db = graph.db
        val before = graph.settings.now
        db.addRule(Target.Domain("backup-test.example"), When.ALWAYS)
        graph.settings.update { it.copy(quietFromHour = 2, mutedApps = it.mutedApps + TT) }
        val text = com.urujlabs.trackermap.data.Backup.export(db, graph.settings, System.currentTimeMillis())
        db.rules().filter { (it.target as? Target.Domain)?.domain == "backup-test.example" }.forEach { db.deleteRule(it.id) }
        graph.settings.update { it.copy(quietFromHour = 1, mutedApps = it.mutedApps - TT) }
        val r = com.urujlabs.trackermap.data.Backup.import(text, db, graph.settings, System.currentTimeMillis())
        assertTrue("no blocks restored", r.rules >= 1)
        assertTrue("the test block didn't come back", db.rules().any { (it.target as? Target.Domain)?.domain == "backup-test.example" })
        assertEquals(2, graph.settings.now.quietFromHour)
        assertTrue("muted app didn't come back", TT in graph.settings.now.mutedApps)
        val again = com.urujlabs.trackermap.data.Backup.import(text, db, graph.settings, System.currentTimeMillis())
        assertEquals("importing twice made duplicate blocks", 1, db.rules().count { (it.target as? Target.Domain)?.domain == "backup-test.example" })
        assertTrue(again.rules >= 1)
        val bad = runCatching { com.urujlabs.trackermap.data.Backup.import("{\"hello\":1}", db, graph.settings, 0) }
        assertTrue("a file that isn't a backup was accepted", bad.isFailure)
        db.rules().filter { (it.target as? Target.Domain)?.domain == "backup-test.example" }.forEach { db.deleteRule(it.id) }
        graph.settings.update { it.copy(quietFromHour = before.quietFromHour, mutedApps = before.mutedApps) }
        graph.notifyRulesChanged()
        // Setup can be run again from Settings, and skipped.
        H.launch(); tab("More"); tab("More"); tap("Settings")
        tap("Run setup again")
        find("Your phone company", 10_000, scroll = false)
        H.tapExact("Skip setup")
        waitUntil("setup skipped again", 5_000) { graph.settings.now.setupDone }
        find("Run setup again")
    }

    @Test fun t26_screensForReview() {
        // Saves the share card (a normal day and a worst case) and a picture of each main screen, for a look by eye.
        fun save(name: String, r: com.urujlabs.trackermap.core.insight.Receipt) {
            val b = com.urujlabs.trackermap.share.Share.receiptBitmap(r)
            assertTrue("card should be at least 9:16", b.height * 9 >= b.width * 16)
            File(H.outDir, "review-$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val base = com.urujlabs.trackermap.core.insight.Receipt(
            dateLabel = "Mon 14 Dec", connections = 6220, appsOnline = 41, trackerConnections = 205, blocked = 24,
            companies = 50, countries = 12,
            topCompanies = listOf(
                com.urujlabs.trackermap.core.insight.Ranked("Google", 2740), com.urujlabs.trackermap.core.insight.Ranked("AdGuard (your Private DNS)", 1084),
                com.urujlabs.trackermap.core.insight.Ranked("Amazon AWS", 892), com.urujlabs.trackermap.core.insight.Ranked("Meta (Facebook)", 378)),
            topCountries = emptyList(), topTrackerApp = com.urujlabs.trackermap.core.insight.Ranked("Strava", 40), nightConnections = 312,
            mobileBytes = 1_200_000_000, mobileCost = 0.0, totalBytes = 3_000_000_000, phoneScore = 90,
        )
        save("card-normal", base)
        save("card-worst", base.copy(
            dateLabel = "Wednesday 30 September 2026", connections = 98_765_432, trackerConnections = 12_345_678, blocked = 1_234_567,
            companies = 1234, countries = 187, phoneScore = 100,
            topCompanies = listOf(
                com.urujlabs.trackermap.core.insight.Ranked("International Business Machines Corporation Cloud Services", 98_765_432),
                com.urujlabs.trackermap.core.insight.Ranked("Alibaba (Aliyun) Computing Co. Ltd. of Hangzhou", 12_345_678),
                com.urujlabs.trackermap.core.insight.Ranked("Deutsche Telekom", 9_999_999), com.urujlabs.trackermap.core.insight.Ranked("X", 1)),
            topTrackerApp = com.urujlabs.trackermap.core.insight.Ranked("Some Very Long App Name With Extra Words: Pro Edition 2026", 1),
            nightConnections = 4_567_890,
        ))
        save("card-quiet", base.copy(trackerConnections = 0, topCompanies = emptyList(), topTrackerApp = null, nightConnections = 0))
        H.ensureOn()
        H.launch()
        for (t in listOf("Pulse", "Apps", "Night", "Alerts", "More")) { tab(t); Thread.sleep(1_500); H.device.takeScreenshot(File(H.outDir, "review-tab-$t.png")) }
        tab("More"); // back to the menu if a page was left open
        tap("Settings"); Thread.sleep(1_500); H.device.takeScreenshot(File(H.outDir, "review-settings.png"))
        H.device.swipe(H.device.displayWidth / 2, H.device.displayHeight * 3 / 4, H.device.displayWidth / 2, H.device.displayHeight / 4, 30)
        Thread.sleep(800); H.device.takeScreenshot(File(H.outDir, "review-settings-2.png"))
        tap("Run setup again")
        for (i in 1..3) {
            Thread.sleep(1_200); H.device.takeScreenshot(File(H.outDir, "review-setup-$i.png"))
            if (i < 3) H.tapExact("Next") else H.tapExact("Done")
        }
        waitUntil("setup finished", 5_000) { graph.settings.now.setupDone }
        H.answerSystemDialogs(2_000)
        openDetail(); Thread.sleep(1_500)
        H.device.takeScreenshot(File(H.outDir, "review-app-detail.png"))
    }

    @Test fun t27_comesBackAfterAndroidStopsIt() {
        H.ensureOn()
        val js = H.ctx.getSystemService(android.app.job.JobScheduler::class.java)
        assertTrue("the restart check isn't scheduled", js.getPendingJob(WatchdogJob.PERIODIC_ID) != null)
        // Android (or a battery saver) ends the service while monitoring is meant to be on.
        assertTrue("monitoring wasn't running", TrackerVpnService.endAsAndroidWouldForTests())
        waitUntil("monitoring stopped as Android would stop it", 15_000) { !H.vpnOn }
        assertTrue("monitoring should still be wanted", graph.settings.now.vpnWanted)
        // The restart check runs by itself a few seconds later.
        val byItself = runCatching { waitUntil("back on by itself", 45_000) { H.vpnOn && H.systemVpnUp() } }.isSuccess
        if (!byItself) {
            H.log("not back after 45 s; running the restart check by hand, as a busy phone would later")
            sh("cmd jobscheduler run -f ${H.pkg} ${WatchdogJob.PERIODIC_ID}")
            waitUntil("back on after the restart check", 30_000) { H.vpnOn && H.systemVpnUp() }
            throw AssertionError("monitoring only came back when the check was run by hand, not by itself")
        }
        val stop = Recovery.lastStop(H.ctx)
        assertTrue("the stop wasn't recorded: $stop", stop != null && stop.backMs != null && stop.backMs!! >= stop.atMs)
        expectAllowed("after coming back by itself")

        // Turned off by the person: the restart check must leave it off.
        TrackerVpnService.stop(H.ctx)
        waitUntil("off", 15_000) { H.status == VpnStatus.OFF && !H.systemVpnUp() }
        sh("cmd jobscheduler run -f ${H.pkg} ${WatchdogJob.PERIODIC_ID}")
        Thread.sleep(8_000)
        assertTrue("the restart check turned monitoring on after the person turned it off", !H.vpnOn && !graph.settings.now.vpnWanted)
        H.ensureOn()
    }

    @Test fun t28_swipedAwayNotificationComesBack() {
        assumeTrue("only Android 14 and newer let people swipe this notification away", H.sdk >= 34)
        H.ensureOn()
        val nm = H.ctx.getSystemService(NotificationManager::class.java)
        waitUntil("status notification shown", 40_000) { nm.activeNotifications.any { it.id == Notifier.STATUS_ID } }
        nm.activeNotifications.filter { it.id != Notifier.STATUS_ID }.forEach { nm.cancel(it.tag, it.id) }
        val before = Notifier.repostedAfterSwipe
        H.device.openNotification()
        var swiped = false
        for (attempt in 1..3) {
            val title = H.device.wait(Until.findObject(By.textContains("Tracker Map is watching")), 6_000)
            if (title == null) { H.dump("notification-shade-swipe"); throw AssertionError("status notification not in the shade") }
            val y = title.visibleBounds.centerY()
            H.device.swipe(H.device.displayWidth / 10, y, H.device.displayWidth * 9 / 10, y, 15)
            swiped = runCatching { waitUntil("swipe seen", 4_000) { Notifier.repostedAfterSwipe > before } }.isSuccess
            if (swiped) break
        }
        if (!swiped) { H.dump("notification-shade-swipe"); throw AssertionError("swiping the notification away didn't reach the app") }
        waitUntil("status notification back right after the swipe", 3_000) { nm.activeNotifications.any { it.id == Notifier.STATUS_ID } }
        sh("cmd statusbar collapse")
    }

    @Test fun t29_settingsShowAlwaysOnAndThisPhonesSteps() {
        H.ensureOn()
        H.launch(); tab("More"); tab("More"); tap("Settings")
        find("Always-on VPN", 10_000, scroll = true)
        // While monitoring runs, Android says whether always-on is set: the row must say On or Off, never Unknown.
        waitUntil("Always-on VPN shown as On or Off", 10_000) {
            H.device.hasObject(By.text(Pattern.compile("On|Off"))) && !H.device.hasObject(By.text("Unknown"))
        }
        val maker = com.urujlabs.trackermap.core.insight.PhoneMakers.detect(android.os.Build.MANUFACTURER, android.os.Build.BRAND)
        val steps = com.urujlabs.trackermap.core.insight.PhoneMakers.steps(maker)
        H.log("phone maker ${android.os.Build.MANUFACTURER}/${android.os.Build.BRAND} -> $maker, ${steps.size} extra steps")
        if (steps.isNotEmpty()) {
            find("On your ${maker.label} phone", 10_000, scroll = true)
            find(steps.first().title, 10_000, scroll = true)
        } else {
            assertTrue("a phone with no maker limits shouldn't list maker steps", !H.device.hasObject(By.textStartsWith("On your ")))
        }
        H.device.pressBack()
    }

    @Test fun t30_restartAlarmBringsItBack() {
        H.ensureOn()
        assertTrue("the restart alarm isn't set", com.urujlabs.trackermap.work.WatchdogAlarm.isScheduled(H.ctx))
        assertTrue("monitoring wasn't running", TrackerVpnService.endAsAndroidWouldForTests())
        waitUntil("monitoring stopped as Android would stop it", 15_000) { !H.vpnOn }
        // Leave only the alarm: take away the quick job check, as a phone that holds back jobs would.
        val js = H.ctx.getSystemService(android.app.job.JobScheduler::class.java)
        js.cancel(WatchdogJob.SOON_ID)
        H.ctx.sendBroadcast(android.content.Intent(H.ctx, com.urujlabs.trackermap.work.WatchdogAlarm::class.java))
        waitUntil("back on after the restart alarm", 30_000) { H.vpnOn && H.systemVpnUp() }
        assertTrue("the alarm should set itself again", com.urujlabs.trackermap.work.WatchdogAlarm.isScheduled(H.ctx))
        assertEquals("the alarm's check should be the one that restarted it", "alarm: restarted", Recovery.lastCheck(H.ctx))
        val summary = Recovery.summary(H.ctx).orEmpty()
        assertTrue("Settings should say it came back: $summary", "back on" in summary)
    }

    @Test fun t31_largeTextStillFits() {
        // People who set big text in Android settings: every tab still opens and shows its main words.
        val before = sh("settings get system font_scale").trim()
        try {
            sh("settings put system font_scale 1.3")
            H.ensureOn()
            H.launch()
            tab("Pulse"); find("Pulse", 10_000)
            tab("Apps"); find("Apps", 10_000)
            tab("Night"); find("Night", 10_000)
            tab("Alerts"); find("Alerts", 10_000)
            tab("More"); tab("More"); tap("Settings"); find("Runs without battery limits", 10_000, scroll = true)
            H.device.pressBack()
        } finally {
            sh("settings put system font_scale ${if (before.isEmpty() || before == "null") "1.0" else before}")
        }
    }

    @Test fun t32_pulseNumbersOpenTheirLists() {
        // The four numbers on Pulse each open today's list behind them, and back returns to Pulse.
        H.ensureOn()
        val since = System.currentTimeMillis()
        traffic(listOf(google, facebook), dns = listOf("app-measurement.com"))
        waitForFlows(since, "test connections saved") { it.isNotEmpty() }
        H.launch(); tab("Pulse")
        fun tile(label: String) = Pattern.compile("[0-9]+ ${label.replace("ies", "(ies|y)").replace("connections", "connections?")} today\\. Opens the list\\.")
        val tiles = listOf(
            Triple("connections", "Connections today", "connections to"),
            Triple("to trackers", "To trackers today", "tracker connections to"),
            Triple("companies", "Companies today", "companies got data today"),
            Triple("countries", "Countries today", "countries today"),
        )
        for ((label, title, headline) in tiles) {
            H.tapDesc(tile(label))
            find(title, 10_000, scroll = false)
            find(headline, 15_000)
            H.device.pressBack()
            find(By.desc(tile(label)), label, 10_000)
        }
        // A row opens the app that made the connection, and back goes to the list, then to Pulse.
        H.tapDesc(tile("connections"))
        find("Connections today", 10_000, scroll = false)
        tap("graph.facebook.com", 15_000)
        find("Block always", 10_000)
        H.device.pressBack()
        find("Connections today", 10_000, scroll = false)
        H.device.pressBack()
        find(By.desc(tile("connections")), "connections", 10_000)
    }

    @Test fun t33_historyComesBackFromExportCsv() {
        // Import takes the file that Export CSV makes: rows come back once, and a second import adds nothing.
        val db = graph.db
        val now = System.currentTimeMillis()
        val t = now - 3_600_000L
        val csv = com.urujlabs.trackermap.core.util.HistoryCsv.HEADER + "\n" +
            "$t,\"Test app\",\"$TT\",\"restore-test.example\",192.0.2.7,443,\"Example, Inc\",US,false,,100,200,true,WIFI,false\n" +
            "not-a-time,\"broken\n"
        val cols = com.urujlabs.trackermap.core.util.HistoryCsv.columns(csv.lineSequence().first())!!
        val intel = kotlinx.coroutines.runBlocking { graph.intel() }
        fun restore() = csv.reader().buffered().use { r ->
            r.readLine()
            com.urujlabs.trackermap.data.HistoryRestore.restore(r, cols, db, intel, H.ctx.packageManager, now - 7 * 86_400_000L, now)
        }
        val first = restore()
        assertEquals("rows added", 1, first.added)
        assertEquals("damaged lines", 1, first.damaged)
        val back = db.flows(t, t + 1).filter { it.host == "restore-test.example" }
        assertEquals(1, back.size)
        assertEquals(TT, back[0].packageName)
        assertEquals("Example, Inc", back[0].owner)
        assertEquals(300L, back[0].bytes)
        val again = restore()
        assertEquals("a second import added rows twice", 0, again.added)
        assertEquals(1, again.skipped)
        assertEquals(1, db.flows(t, t + 1).count { it.host == "restore-test.example" })
    }

    @Test fun t34_localDiscoveryIsLabelledLocalNetwork() {
        // Spotify-style SSDP and Android-style mDNS packets: recorded as UDP to those ports, named "Local network",
        // and kept out of company, country and tracker counts.
        H.ensureOn()
        val since = System.currentTimeMillis()
        val r = traffic(emptyList(), udp = listOf("239.255.255.250:1900", "224.0.0.251:5353"))
        H.log("udp sends: " + r.raw.filter { it.contains("udp-") }.joinToString(" | "))
        fun both(fs: List<com.urujlabs.trackermap.core.model.Flow>) =
            fs.any { it.ip == "239.255.255.250" } && fs.any { it.ip == "224.0.0.251" }
        val viaTunnel = runCatching { waitForFlows(since, "discovery packets through the tunnel", 12_000) { both(it) } }.isSuccess
        H.log("== local discovery packets " + (if (viaTunnel) "went through the tunnel on this emulator" else "did not reach the tunnel on this emulator"))
        if (!viaTunnel) {
            // Some emulator networks route multicast straight out of the network card, past the VPN; a real phone
            // (Spotify and Android's own discovery, seen on a Moto) sends it through the tunnel. Log the route, then
            // hand the recorder the same flows the engine reports for such packets (the engine side is a unit test).
            H.sh("ip rule"); H.sh("ip route get 239.255.255.250 uid ${H.ttUid}"); H.sh("ip route get 224.0.0.251 uid ${H.ttUid}")
            val rec = com.urujlabs.trackermap.vpn.TrackerVpnService.recorderForTests() ?: error("monitoring not running")
            val src = com.urujlabs.trackermap.core.net.IpAddr.parse(com.urujlabs.trackermap.vpn.TrackerVpnService.TUN_V4)!!
            var id = 9_000_000_000L
            for ((ip, port) in listOf("239.255.255.250" to 1900, "224.0.0.251" to 5353)) {
                val now = System.currentTimeMillis()
                val fid = id++
                rec.onFlowStart(com.urujlabs.trackermap.core.engine.FlowStart(fid, H.ttUid, 17, src, 40_000 + port % 1000,
                    com.urujlabs.trackermap.core.net.IpAddr.parse(ip)!!, port, null, com.urujlabs.trackermap.core.engine.HostSource.NONE, now, false))
                rec.onFlowEnd(fid, if (port == 1900) 125 else 45, 0, now + 10)
            }
        }
        val flows = waitForFlows(since, "discovery packets recorded", 30_000) { both(it) }
        for ((ip, port) in listOf("239.255.255.250" to 1900, "224.0.0.251" to 5353)) {
            val f = flows.first { it.ip == ip }
            H.log("captured $ip: proto=${f.protocol} port=${f.port} up=${f.bytesUp} owner=${f.owner} category=${f.category} cc=${f.countryCode}")
            assertEquals("$ip protocol", 17, f.protocol)
            assertEquals("$ip port", port, f.port)
            assertEquals(com.urujlabs.trackermap.core.intel.LocalNet.OWNER, f.owner)
            assertTrue(f.isLocalNetwork)
            assertEquals(null, f.countryCode)
            assertTrue(!f.isTracker)
        }
        val today = graph.live.snapshot.value.today
        assertTrue("Local network counted as a company", com.urujlabs.trackermap.core.intel.LocalNet.OWNER !in today.companies)
        assertTrue("no first-contact entry for local discovery",
            graph.db.contacts(since - 1, 500).none { it.domain == "239.255.255.250" || it.domain == "224.0.0.251" })
        H.launch(); tab("Pulse")
        find("SSDP discovery", 15_000)
        find("mDNS discovery", 15_000)
    }

    @Test fun t35_topAppsTodayOnPulse() {
        // "Top apps today" on Pulse: the apps that reached trackers most today, with the same numbers the database
        // gives, in the same order; a row opens the app, and See all opens the Apps tab.
        H.ensureOn()
        val since = System.currentTimeMillis()
        traffic(listOf(google, facebook), dns = listOf("app-measurement.com"))
        waitForFlows(since, "tracker connection saved", 30_000) { fs -> fs.any { it.isTracker } }
        H.launch(); tab("Pulse")
        find("Top apps today", 15_000)
        val rowDesc = java.util.regex.Pattern.compile("(?s)(.+): (\\d+) connections to trackers today, (.+)\\. Opens the app\\.")
        fun visibleRows(): List<Pair<Int, String>> = H.device.findObjects(By.desc(rowDesc)).mapNotNull { o ->
            runCatching { o.visibleBounds.centerY() to o.contentDescription }.getOrNull()
        }.sortedBy { it.first }
        // Bring the whole list into view: drag its heading up near the top, as a person would.
        fun headingToTop() {
            val w = H.device.displayWidth / 2; val h = H.device.displayHeight
            val y = runCatching { find("Top apps today", 10_000).visibleBounds.top }.getOrDefault(h / 2)
            if (y > h / 5) { H.device.swipe(w, y, w, h / 8, 40); Thread.sleep(800) }
        }
        headingToTop()
        var lastSeen = ""
        waitUntil("Top apps today matches today's connections", 45_000) {
            val ranked = com.urujlabs.trackermap.core.insight.TopApps.rank(graph.db.flows(graph.analyzer.dayStart(System.currentTimeMillis())))
            val dbCount = ranked.associate { graph.catalog.label(it.packageName) to it.trackers }
            val got = visibleRows().mapNotNull { (_, d) -> rowDesc.matcher(d).takeIf { it.matches() }?.let { m -> m.group(1)!! to m.group(2)!!.toInt() } }
            lastSeen = "db=${ranked.take(8).map { graph.catalog.label(it.packageName) + "=" + it.trackers }} screen=$got"
            val tt = ranked.firstOrNull { it.packageName == TT }
            // Each row on screen has today's tracker count for its app, rows go from most trackers down,
            // no row has fewer trackers than an app left off the list, and our helper app is there.
            val fifth = ranked.getOrNull(com.urujlabs.trackermap.MainViewModel.TOP_APPS - 1)?.trackers ?: 0
            val ttInTop = ranked.indexOfFirst { it.packageName == TT } in 0 until com.urujlabs.trackermap.MainViewModel.TOP_APPS
            tt != null && tt.trackers > 0 && got.isNotEmpty() &&
                got.all { (label, n) -> dbCount[label] == n && n >= fifth } &&
                got.zipWithNext().all { (x, y) -> x.second >= y.second } &&
                (!ttInTop || got.any { it.first == "Traffic Test" && it.second == tt.trackers })
        }
        H.log("top apps: $lastSeen")
        // The row opens the app's page, and back comes home.
        val row = H.device.findObject(By.desc(java.util.regex.Pattern.compile("(?s)Traffic Test: \\d+ connections to trackers today.*")))
            ?: H.device.findObject(By.desc(rowDesc)) ?: throw AssertionError("no Top apps row on screen: $lastSeen")
        row.click(); H.device.waitForIdle(2_000)
        find("Who it talks to", 10_000)
        H.device.pressBack()
        // Back to the same place in the list, with no scrolling to find it again.
        find("Top apps today", 10_000, scroll = false)
        tap("See all")
        find("Most trackers", 10_000, scroll = false)
        find("Last 7 days", 10_000, scroll = false)
        tab("Pulse")
        // Big text, as on many phones: the row still shows its name and tracker count.
        val before = sh("settings get system font_scale").trim()
        try {
            sh("settings put system font_scale 1.3"); Thread.sleep(1_500)
            H.launch(); tab("Pulse")
            find("Top apps today", 15_000)
            headingToTop()
            waitUntil("rows still readable with big text", 20_000) {
                H.device.findObjects(By.desc(rowDesc)).any { o ->
                    val b = o.visibleBounds
                    b.width() > 0 && b.right <= H.device.displayWidth && b.left >= 0
                }
            }
        } finally {
            sh("settings put system font_scale ${if (before.isEmpty() || before == "null") "1.0" else before}")
        }
    }

    /** A connection of the helper app at [atMs], for tests that need history. */
    private fun past(atMs: Long, host: String, pkg: String = TT, owner: String = "Test", cc: String? = "US", tracker: Boolean = false, blocked: Boolean = false,
        up: Long = 1_000, down: Long = 9_000, net: NetType = NetType.WIFI, screenOn: Boolean = true) =
        Flow(0, 10_000, pkg, atMs, atMs + 1_000, host, "192.0.2.9", 443, 6, cc, 0, owner, null, null, tracker, up, down, screenOn, net, blocked)

    private fun dropPast(hostLike: String) {
        graph.db.writableDatabase.delete("flows", "host LIKE ?", arrayOf(hostLike)); graph.db.historyVersion.incrementAndGet()
    }

    @Test fun t36_nightSettingsStayAboveALongList() {
        H.ensureOn()
        val before = graph.settings.now
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        val night = (if (now.hour < 5) now.toLocalDate().minusDays(1) else now.toLocalDate()).atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
        try {
            graph.settings.update { it.copy(nightAuto = false, quietFromHour = 1, quietToHour = 5) }
            graph.db.saveFlows((1..12).map { past(night + it * 60_000L, "night$it.long-list.test", pkg = "com.example.night$it", screenOn = false, up = it * 10_000L) }, List(12) { null })
            H.launch(); tab("Night"); H.scrollToTop()
            // On screen without scrolling, however many apps were busy.
            find("When is night?", 10_000, scroll = false)
            val y = find("When is night?", scroll = false).visibleBounds.top
            assertTrue("night settings start $y px down a ${H.device.displayHeight} px screen", y < H.device.displayHeight / 3)
            H.tapExact("Change")
            find("Follow my sleep", 5_000, scroll = false)
            H.toggle("Follow my sleep", "following sleep") { graph.settings.now.nightAuto }
            H.toggle("Follow my sleep", "set hours again") { !graph.settings.now.nightAuto }
            H.toggle("11 PM", "night starts at 11 PM") { graph.settings.now.quietFromHour == 23 }
            H.toggle("6 AM", "night ends at 6 AM") { graph.settings.now.quietToHour == 6 }
            H.device.takeScreenshot(File(H.outDir, "review-night-open.png"))
            H.scrollToTop(); H.tapExact("Done")
            waitUntil("choices folded away", 5_000) { !H.has(By.textContains("Follow my sleep")) }
            // The list shows its first apps and one button for the rest.
            tap("Show all", 25_000, start = true) // worked out again every 15 seconds
            find("Show fewer", 15_000)
        } finally {
            dropPast("%.long-list.test")
            graph.settings.update { it.copy(nightAuto = before.nightAuto, quietFromHour = before.quietFromHour, quietToHour = before.quietToHour) }
        }
    }

    /** How bright the picture is on average, 0 to 1, over its top strip (status bar and page background). */
    private fun brightness(b: android.graphics.Bitmap, fromY: Int, toY: Int): Double {
        val soft = b.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        var sum = 0.0; var n = 0
        for (y in fromY until toY step 3) for (x in 0 until soft.width step 7) {
            val c = soft.getPixel(x, y)
            sum += (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 765.0; n++
        }
        return sum / n.coerceAtLeast(1)
    }

    @Test fun t37_looksFollowEverywhereAndStay() {
        H.ensureOn()
        val receipt = com.urujlabs.trackermap.core.insight.Receipt(
            dateLabel = "Mon 14 Dec", connections = 6220, appsOnline = 41, trackerConnections = 205, blocked = 24, companies = 50, countries = 12,
            topCompanies = listOf(com.urujlabs.trackermap.core.insight.Ranked("Google", 2740), com.urujlabs.trackermap.core.insight.Ranked("Amazon AWS", 892)), topCountries = emptyList(),
            topTrackerApp = com.urujlabs.trackermap.core.insight.Ranked("Strava", 40), nightConnections = 312,
            mobileBytes = 1_200_000_000, mobileCost = 0.0, totalBytes = 3_000_000_000, phoneScore = 90,
        )
        try {
            for (look in listOf("Light", "Geek", "Dark")) {
                H.launch(); tab("More"); tab("More"); tap("Settings"); H.scrollToTop()
                H.toggle(look, "$look look picked") { graph.settings.now.look == look.uppercase() }
                val saved = com.urujlabs.trackermap.data.Settings(H.ctx).now.look
                assertEquals("the look isn't saved for the next start", look.uppercase(), saved)
                for (t in listOf("Pulse", "Apps", "Night", "Alerts", "More")) {
                    tab(t); if (t == "Pulse") H.scrollToTop(); Thread.sleep(1_000)
                    val shot = H.instr.uiAutomation.takeScreenshot()
                    val light = brightness(shot, 0, shot.height / 30)
                    if (look == "Light") assertTrue("$t is dark in the Light look ($light)", light > 0.75) else assertTrue("$t is bright in the $look look ($light)", light < 0.25)
                    if (look != "Dark") File(H.outDir, "review-${look.lowercase()}-$t.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                // The picture people share follows too.
                val card = com.urujlabs.trackermap.share.Share.receiptBitmap(receipt)
                val b = brightness(card, 10, 60)
                if (look == "Light") assertTrue("share card is dark in Light ($b)", b > 0.75) else assertTrue("share card is bright in $look ($b)", b < 0.25)
                if (look != "Dark") File(H.outDir, "review-card-${look.lowercase()}.png").outputStream().use { card.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally {
            graph.settings.update { it.copy(look = "DARK") }
        }
    }

    /** The app's database code on a file of its own, so history tests can prune, clear and upgrade without touching the app's. */
    private class Elsewhere(base: android.content.Context, private val prefix: String) : android.content.ContextWrapper(base) {
        override fun getDatabasePath(name: String): File = baseContext.getDatabasePath(prefix + name)
        override fun getApplicationContext(): android.content.Context = this
    }

    private fun freshDb(name: String): com.urujlabs.trackermap.data.Db {
        H.ctx.deleteDatabase("$name-trackermap.db")
        return com.urujlabs.trackermap.data.Db(Elsewhere(H.ctx, "$name-"))
    }

    private val zone get() = java.time.ZoneId.systemDefault()
    private fun allDays(db: com.urujlabs.trackermap.data.Db) = com.urujlabs.trackermap.core.insight.HistoryTotals.merge(
        db.keptTotals(), com.urujlabs.trackermap.core.insight.HistoryTotals.byDay(db.quarterTotals(0, Long.MAX_VALUE), zone))
    private fun reached(db: com.urujlabs.trackermap.data.Db, now: Long): List<Int> {
        val today = com.urujlabs.trackermap.core.insight.HistoryTotals.day(now, zone)
        return listOf(0L, 6, 29, 200, 2_000).flatMap { d -> com.urujlabs.trackermap.data.Db.run { listOf(SEEN_COMPANY, SEEN_COUNTRY) }.map { db.distinctSince(it, today.minusDays(d), zone) } }
    }

    /** 200 days of made-up history: every day a few connections, companies that come and go, local network and unused ones in between. */
    private fun fillYear(db: com.urujlabs.trackermap.data.Db, now: Long): List<Flow> {
        val rnd = java.util.Random(5)
        val fs = (0 until 6_000).map { i ->
            val at = now - (rnd.nextDouble() * 200 * 86_400_000L).toLong()
            val local = i % 40 == 0
            past(at, "h${rnd.nextInt(300)}.year.test", pkg = "com.example.y${rnd.nextInt(9)}", owner = if (local) com.urujlabs.trackermap.core.intel.LocalNet.OWNER else "Company ${rnd.nextInt(25) + (now - at) / 86_400_000L / 20}",
                cc = if (local) null else listOf("US", "IN", "IE", "SG", "DE", "JP", "BR")[rnd.nextInt(7)], tracker = !local && i % 3 == 0, blocked = i % 11 == 0,
                up = rnd.nextInt(5_000).toLong(), down = rnd.nextInt(90_000).toLong(), net = listOf(NetType.WIFI, NetType.MOBILE, NetType.MOBILE_5G)[rnd.nextInt(3)])
                .let { if (local) it.copy(category = com.urujlabs.trackermap.core.intel.LocalNet.CATEGORY) else if (i % 97 == 0) it.copy(host = null, bytesUp = 0, blocked = false) else it }
        }
        db.saveFlows(fs, List(fs.size) { null })
        return fs
    }

    @Test fun t38_totalsOutliveTheConnections() {
        val db = freshDb("totals")
        try {
            val now = System.currentTimeMillis()
            val fs = fillYear(db, now)
            val days = allDays(db); val seen = reached(db, now)
            val today = com.urujlabs.trackermap.core.insight.HistoryTotals.day(now, zone)
            fun total(p: com.urujlabs.trackermap.core.insight.Period) = com.urujlabs.trackermap.core.insight.HistoryTotals.view(p, today, allDays(db)).totals
            // Counted as Pulse counts: without connections that never carried anything.
            val counted = fs.filter { !it.neverUsed }
            val byHand = com.urujlabs.trackermap.core.insight.Totals(counted.size.toLong(), counted.count { it.isTracker }.toLong(), counted.count { it.blocked }.toLong(),
                counted.sumOf { it.bytes }, counted.filter { it.net.isMobile }.sumOf { it.bytes })
            H.log("history: ${fs.size} rows, $byHand")
            assertEquals("all-time totals", byHand, total(com.urujlabs.trackermap.core.insight.Period.ALL))
            // Removing old connections, twice and in the middle of a day, changes no total.
            db.prune(now - 90 * 86_400_000L, zone)
            assertTrue("old connections should be gone", db.firstFlowAt()!! >= now - 90 * 86_400_000L)
            assertTrue("no permanent days", db.keptTotals().size > 100)
            assertEquals("totals after pruning", days, allDays(db)); assertEquals("companies and countries after pruning", seen, reached(db, now))
            db.prune(now - 90 * 86_400_000L, zone); assertEquals("totals after pruning again", days, allDays(db))
            db.prune(now - 45 * 86_400_000L - 7 * 3_600_000L, zone)
            assertEquals("totals after a later prune", days, allDays(db)); assertEquals(seen, reached(db, now))

            // The whole history comes back from a CSV file, over days already moved to the permanent rows: nothing counts twice.
            val csv = com.urujlabs.trackermap.share.Share.writeCsv(H.ctx, fs) { it.orEmpty() }
            val intel = kotlinx.coroutines.runBlocking { graph.intel() }
            fun restore() = csv.bufferedReader().use { r ->
                val cols = com.urujlabs.trackermap.core.util.HistoryCsv.columns(r.readLine())!!
                com.urujlabs.trackermap.data.HistoryRestore.restore(r, cols, db, intel, H.ctx.packageManager, 0, now + 1)
            }
            val first = restore()
            H.log("history restore: $first")
            assertTrue("nothing restored: $first", first.added > 3_000)
            assertEquals("totals after a CSV import", days, allDays(db))
            restore(); assertEquals("totals after the same import twice", days, allDays(db))
            db.prune(now - 90 * 86_400_000L, zone); assertEquals("totals after import and prune", days, allDays(db))

            // A backup carries the totals to a new phone, once, and changes nothing when read back here.
            val backup = com.urujlabs.trackermap.data.Backup.export(db, graph.settings, now)
            com.urujlabs.trackermap.data.Backup.import(backup, db, graph.settings, now)
            assertEquals("totals after reading its own backup", days, allDays(db)); assertEquals(seen, reached(db, now))
            val other = freshDb("newphone")
            try {
                com.urujlabs.trackermap.data.Backup.import(backup, other, graph.settings, now)
                assertEquals("totals on a new phone", days, allDays(other)); assertEquals(seen, reached(other, now))
                com.urujlabs.trackermap.data.Backup.import(backup, other, graph.settings, now)
                assertEquals("totals on a new phone after importing twice", days, allDays(other))
            } finally { other.close(); H.ctx.deleteDatabase("newphone-trackermap.db") }

            db.clearHistory()
            assertTrue("Clear history left totals behind", allDays(db).isEmpty() && reached(db, now).all { it == 0 })
        } finally { db.close(); H.ctx.deleteDatabase("totals-trackermap.db") }
    }

    /** The day of a move to this app: both apps saw part of it, two files bring the old one's part, in any order and more than once. */
    @Test fun t43_onTheDayOfAMoveBothAppsCount() {
        val old = freshDb("moveold"); val intel = kotlinx.coroutines.runBlocking { graph.intel() }
        try {
            val now = System.currentTimeMillis()
            val fs = fillYear(old, now)
            // Two blocked in the same millisecond, alike in everything, which both count.
            val twin = past(now - 60_000, "twin.year.test", pkg = "com.example.y1", owner = "Twins", up = 0, down = 0, blocked = true)
            old.saveFlows(listOf(twin, twin), listOf(null, null))
            // Written before the clean-up, so it also has connections too old to come back one by one.
            val csv = com.urujlabs.trackermap.share.Share.writeCsv(H.ctx, { "An app\nwith two lines" }) { old.eachFlow(0, it) }.first.readText()
            old.prune(now - 90 * 86_400_000L, zone)
            val oldDays = allDays(old); val seen = reached(old, now)
            // As build 17 writes it: without the number that tells this app its own backups.
            val backup = org.json.JSONObject(com.urujlabs.trackermap.data.Backup.export(old, graph.settings, now)).apply { remove("install") }.toString()
            fun here() = (0 until 30).map { past(now - 1_000L * it, "here$it.year.test", pkg = "com.example.y2", owner = "Company 3", cc = "US", up = 7, down = 9) }
            val mine = com.urujlabs.trackermap.core.insight.HistoryTotals.byDay(
                here().groupBy { it.startMs / com.urujlabs.trackermap.core.insight.HistoryTotals.QUARTER_MS }.mapValues { (_, v) -> v.fold(com.urujlabs.trackermap.core.insight.Totals()) { t, f -> t + com.urujlabs.trackermap.core.insight.Totals.of(f) } }, zone)
            val want = com.urujlabs.trackermap.core.insight.HistoryTotals.merge(oldDays, mine)
            for (order in listOf("c", "bbc", "cbc", "bcbc", "ccb")) {
                val db = freshDb("movenew")
                try {
                    db.saveFlows(here(), List(30) { null })
                    for (step in order) {
                        if (step == 'b') com.urujlabs.trackermap.data.Backup.import(backup, db, graph.settings, now)
                        else csv.reader().buffered().use { r ->
                            val res = com.urujlabs.trackermap.data.HistoryRestore.restore(r, com.urujlabs.trackermap.core.util.HistoryCsv.columns(r.readLine())!!, db, intel, H.ctx.packageManager, now - 90 * 86_400_000L, now)
                            H.log("move $order: $step added=${res.added} skipped=${res.skipped} damaged=${res.damaged} old=${res.tooOld}")
                            assertEquals("damaged rows", 0, res.damaged)
                        }
                    }
                    assertEquals("days after $order", want, allDays(db)); assertEquals("companies and countries after $order", seen, reached(db, now))
                } finally { db.close(); H.ctx.deleteDatabase("movenew-trackermap.db") }
            }
            assertTrue("nothing made up to test with", fs.isNotEmpty())
        } finally { old.close(); H.ctx.deleteDatabase("moveold-trackermap.db") }
    }

    /** A connection saved while a long history is being read: this app's export has every row once, and a file where build 17 wrote some twice is put right. */
    @Test fun t44_monitoringDuringAnExportCountsNothingTwice() {
        val db = freshDb("longread"); val intel = kotlinx.coroutines.runBlocking { graph.intel() }
        try {
            val now = System.currentTimeMillis()
            val rows = 14_000
            fun fill() {
                db.clearHistory()
                for (piece in (0 until rows).chunked(2_000)) db.saveFlows(piece.map { past(now - 10_000L - it * 60_000L, "r$it.long.test", pkg = "com.example.y${it % 9}", up = 1L + it % 700, down = 2) }, List(piece.size) { null })
            }
            fill()
            var saved = 0
            fun saveOne() { db.saveFlows(listOf(past(now - 5_000L + saved, "new$saved.long.test")), listOf(null)); saved++ }
            val mine = ArrayList<Flow>()
            db.eachFlow(0) { mine += it; if (mine.size % 500 == 0) repeat(3) { saveOne() } }
            assertEquals("rows read while $saved new ones were saved", rows, mine.size)
            assertEquals("rows that came twice", rows, mine.map { it.id }.toSet().size)
            assertEquals("the list isn't the newest first", mine.sortedByDescending { it.startMs }, mine)
            assertEquals("a short list", 2_500, db.flows(0, limit = 2_500).size)

            // The way build 17 reads it.
            fill(); saved = 0
            val theirs = ArrayList<Flow>()
            val ids = db.flows(0).associateBy { it.id }
            db.readableDatabase.query("flows", null, "start >= ?", arrayOf("0"), null, null, "start DESC", "100000").use { c ->
                val col = c.getColumnIndexOrThrow("id")
                while (c.moveToNext()) { ids[c.getLong(col)]?.let { theirs += it }; if (theirs.size % 500 == 0) repeat(3) { saveOne() } }
            }
            val twice = theirs.size - theirs.toSet().size
            H.log("read the old way: ${theirs.size} rows, $twice of them twice")
            val csv = com.urujlabs.trackermap.share.Share.writeCsv(H.ctx, theirs) { "App" }.readText()
            val to = freshDb("longread2")
            try {
                val r = csv.reader().buffered().use { com.urujlabs.trackermap.data.HistoryRestore.restore(it, com.urujlabs.trackermap.core.util.HistoryCsv.columns(it.readLine())!!, to, intel, H.ctx.packageManager, now - 90 * 86_400_000L, now) }
                assertEquals("connections that came in", theirs.size - twice, r.rows)
                assertEquals("connections counted", (theirs.size - twice).toLong(), allDays(to).values.sumOf { it.connections })
            } finally { to.close(); H.ctx.deleteDatabase("longread2-trackermap.db") }
            assertTrue("nothing came twice, so this proves nothing", twice > 0)
        } finally { db.close(); H.ctx.deleteDatabase("longread-trackermap.db") }
    }

    @Test fun t39_upgradeFromBuild16KeepsEverything() {
        // The database as build 16 leaves it (version 3, without the totals), opened by this build, more than once.
        var db = freshDb("upgrade")
        try {
            val now = System.currentTimeMillis()
            fillYear(db, now); val days = allDays(db); val seen = reached(db, now)
            db.writableDatabase.apply { execSQL("DROP TABLE daily"); execSQL("DROP TABLE seen"); version = 3 }
            db.close()
            repeat(3) {
                db = com.urujlabs.trackermap.data.Db(Elsewhere(H.ctx, "upgrade-"))
                assertEquals("days after opening ${it + 1}", days, allDays(db)); assertEquals(seen, reached(db, now))
                db.prune(now - 90 * 86_400_000L, zone)
                assertEquals("days after opening ${it + 1} and pruning", days, allDays(db))
                db.close()
            }
        } finally { db.close(); H.ctx.deleteDatabase("upgrade-trackermap.db") }
    }

    @Test fun t40_periodsOnPulseMatchTheHistory() {
        H.ensureOn()
        val now = System.currentTimeMillis(); val day = 86_400_000L
        try {
            graph.db.saveFlows(
                listOf(3L, 20L, 60L, 150L).flatMap { d -> (1..(10 * d).toInt()).map { past(now - d * day + it, "p.periods.test", tracker = it % 2 == 0, blocked = it % 5 == 0) } },
                List(2_330) { null },
            )
            graph.db.historyVersion.incrementAndGet()
            H.launch(); tab("Pulse"); H.scrollToTop()
            for (p in listOf(com.urujlabs.trackermap.core.insight.Period.WEEK, com.urujlabs.trackermap.core.insight.Period.MONTH, com.urujlabs.trackermap.core.insight.Period.YEAR, com.urujlabs.trackermap.core.insight.Period.ALL)) {
                H.scrollToTop()
                tap(p.label, start = true)
                H.nudgeUp()
                var seen = ""
                waitUntil("${p.label} on Pulse shows the history's own total", 45_000) {
                    val n = System.currentTimeMillis()
                    val v = com.urujlabs.trackermap.core.insight.HistoryTotals.view(p, com.urujlabs.trackermap.core.insight.HistoryTotals.day(n, zone), allDays(graph.db))
                    seen = com.urujlabs.trackermap.core.insight.Format.count(v.totals.connections)
                    H.device.wait(Until.hasObject(By.text(seen)), 2_000)
                }
                H.log("pulse ${p.label}: $seen connections on screen and in the history")
                H.nudgeUp()
                H.device.takeScreenshot(File(H.outDir, "review-period-${p.name.lowercase()}.png"))
            }
            // Big text: every figure still whole.
            val before = sh("settings get system font_scale").trim()
            try {
                sh("settings put system font_scale 1.3"); Thread.sleep(1_500)
                H.launch(); tab("Pulse"); H.scrollToTop(); H.swipeUp(); Thread.sleep(1_000)
                find("connections", 10_000); find("data used", 10_000)
                H.device.takeScreenshot(File(H.outDir, "review-period-bigtext.png"))
            } finally { sh("settings put system font_scale ${if (before.isEmpty() || before == "null") "1.0" else before}") }
            H.launch(); tab("Pulse"); H.scrollToTop(); tap("Today", start = true)
            find(By.desc(Pattern.compile("[0-9]+ connections? today\\. Opens the list\\.")), "today's tiles", 10_000)
        } finally { dropPast("p.periods.test") }
    }

    @Test fun t42_keepsUpdatingAfterTheScreenTurns() {
        // Turning the phone makes a new activity; the numbers on Pulse must go on counting in it.
        H.ensureOn()
        H.launch(); tab("Pulse")
        try {
            H.device.setOrientationLeft(); Thread.sleep(2_500)
            H.device.setOrientationNatural(); Thread.sleep(2_500)
            H.scrollToTop()
            val label = Pattern.compile("([0-9]+) connections? today\\. Opens the list\\.")
            fun shown(): Int = runCatching { label.matcher(find(By.desc(label), "connections", 10_000).contentDescription).let { it.find(); it.group(1)!!.toInt() } }.getOrDefault(-1)
            val before = shown()
            traffic(basic, background = true, repeat = 3)
            waitUntil("Pulse counts on after a turn (was $before)", 30_000) { shown() > before }
        } finally { H.device.unfreezeRotation() }
    }

    private fun frames(): Int = Regex("Total frames rendered: (\\d+)").find(sh("dumpsys gfxinfo ${H.pkg}"))?.groupValues?.get(1)?.toInt() ?: -1

    @Test fun t41_nothingMovesWhenNobodyLooks() {
        // With Android's animations on: the map turns for a short while after Pulse opens, then rests, and nothing is drawn at all
        // once the app is off screen.
        H.ensureOn()
        sh("settings put global animator_duration_scale 1")
        try {
            H.device.pressHome(); Thread.sleep(1_500)
            H.launch(); tab("Pulse"); H.scrollToTop(); tab("Night"); tab("Pulse"); Thread.sleep(1_000)
            sh("dumpsys gfxinfo ${H.pkg} reset"); Thread.sleep(8_000)
            val turning = frames()
            Thread.sleep(22_000) // it rests by now
            var resting = Int.MAX_VALUE
            // Another app's traffic can redraw the numbers now and then; three goes find a quiet stretch.
            repeat(3) { if (resting > 60) { sh("dumpsys gfxinfo ${H.pkg} reset"); Thread.sleep(10_000); resting = frames() } }
            tab("Night"); Thread.sleep(2_000)
            sh("dumpsys gfxinfo ${H.pkg} reset"); Thread.sleep(10_000)
            val night = frames()
            H.device.pressHome(); Thread.sleep(3_000)
            sh("dumpsys gfxinfo ${H.pkg} reset"); Thread.sleep(10_000)
            val hidden = frames()
            H.log("FRAMES turning(8s)=$turning pulse resting(10s)=$resting night(10s)=$night off screen(10s)=$hidden")
            assertTrue("the map never turned ($turning frames in 8 s)", turning > 20)
            assertTrue("Pulse keeps drawing while nothing happens: $resting frames in 10 s", resting in 0..60)
            assertTrue("Night keeps drawing: $night frames in 10 s", night in 0..30)
            assertEquals("frames drawn with the app off screen", 0, hidden)
        } finally { sh("settings put global animator_duration_scale 0"); H.launch() }
    }

    @Test fun t99_leaveMonitoringOn() {
        // The workflow then kills the app, reboots the phone and checks monitoring comes back.
        H.ensureOn()
        assertTrue(graph.settings.now.vpnWanted)
    }
}
