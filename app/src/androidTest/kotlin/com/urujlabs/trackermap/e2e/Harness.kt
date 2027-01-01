package com.urujlabs.trackermap.e2e

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.urujlabs.trackermap.MainActivity
import com.urujlabs.trackermap.TrackerMapApp
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.vpn.VpnStatus
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.util.UUID
import java.util.regex.Pattern

/** Everything the end-to-end tests need: shell, waiting, the screen, the helper app and the app's own state. */
object H {
    const val TAG = "TrackerMapE2E"
    const val TT = "com.urujlabs.trackermap.testtraffic"

    val instr get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice by lazy { UiDevice.getInstance(instr) }
    val ctx: Context get() = instr.targetContext
    val pkg: String get() = ctx.packageName
    val graph get() = TrackerMapApp.graph
    val sdk get() = android.os.Build.VERSION.SDK_INT
    val outDir: File by lazy { File(ctx.getExternalFilesDir(null), "e2e").apply { mkdirs() } }

    fun log(msg: String) { Log.i(TAG, msg) }

    /** Runs a command as the shell user (like adb shell) and returns its output. */
    fun sh(cmd: String): String {
        log("$ $cmd")
        val pfd = instr.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }.also {
            if (it.isNotBlank()) log(it.trim().take(600))
        }
    }

    fun waitUntil(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching(cond).getOrDefault(false)) return
            Thread.sleep(250)
        }
        val s = graph.live.snapshot.value
        throw AssertionError("Timed out after ${timeoutMs / 1000}s waiting for: $what (vpn=${s.status} error=${s.error})")
    }

    // ------------------------------------------------------------------------------------ screen

    fun launch(app: String? = null) {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (app != null) i.putExtra(MainActivity.EXTRA_APP, app)
        ctx.startActivity(i)
        if (!device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 10_000) && dismissSystemAnr()) device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 10_000)
    }

    fun has(sel: BySelector) = device.hasObject(sel)

    /** Finds on-screen text (Compose merges a row's texts, so this matches by "contains"), scrolling down if needed. */
    fun find(text: String, timeoutMs: Long = 8_000, scroll: Boolean = true, start: Boolean = false): UiObject2 =
        // Section labels are drawn in capitals, so match the words whatever their case.
        find(By.text(Pattern.compile((if (start) "(?is)" else "(?is).*") + Pattern.quote(text) + ".*")), text, timeoutMs, scroll)

    fun find(sel: BySelector, text: String, timeoutMs: Long = 8_000, scroll: Boolean = true): UiObject2 {
        clearPermissionQuestion()
        device.wait(Until.findObject(sel), timeoutMs)?.let { return it }
        if (clearPermissionQuestion()) device.wait(Until.findObject(sel), timeoutMs)?.let { return it }
        if (dismissSystemAnr()) device.wait(Until.findObject(sel), timeoutMs)?.let { return it }
        if (scroll) repeat(12) {
            swipeUp()
            if (device.wait(Until.hasObject(sel), 1_000)) runCatching { settled(sel) }.getOrNull()?.let { return it }
        }
        // A fling can carry the list past the text: look back up too, slowly enough to pass nothing by.
        if (scroll) repeat(26) {
            swipeDown()
            if (device.wait(Until.hasObject(sel), 1_000)) runCatching { settled(sel) }.getOrNull()?.let { return it }
        }
        dump("missing-" + text.take(20).replace(Regex("[^A-Za-z0-9]"), "_"))
        throw AssertionError("Text not on screen: \"$text\"")
    }

    /**
     * After a swipe the list is still gliding, and a tap on a gliding list only stops it, as on a real phone.
     * Let it come to rest, and keep the target clear of the bottom tab bar, before handing it back.
     */
    private fun settled(sel: androidx.test.uiautomator.BySelector): UiObject2 {
        val first = device.findObject(sel)
        Thread.sleep(700); device.waitForIdle(2_000)
        var o = device.findObject(sel)
        if (o == null) { // it glided past the edge: bring it back a little
            val w = device.displayWidth; val h = device.displayHeight
            device.swipe(w / 2, (h * 0.40).toInt(), w / 2, (h * 0.60).toInt(), 30)
            Thread.sleep(700); device.waitForIdle(2_000)
            o = device.findObject(sel) ?: first ?: throw AssertionError("Text left the screen: $sel")
        }
        if (runCatching { o.visibleBounds.centerY() }.getOrDefault(0) > device.displayHeight * 0.75) {
            val w = device.displayWidth; val h = device.displayHeight
            device.swipe(w / 2, (h * 0.60).toInt(), w / 2, (h * 0.40).toInt(), 30)
            Thread.sleep(700); device.waitForIdle(2_000)
            o = device.findObject(sel) ?: o
        }
        return o
    }

    /** Live numbers redraw the screen often; a row found a moment ago can be redrawn before the tap lands. */
    fun tap(text: String, timeoutMs: Long = 8_000, start: Boolean = false) {
        // On a busy screen several finds in a row can each be redrawn before their place is read, so try for a while.
        for (attempt in 1..20) {
            try {
                var b = find(text, timeoutMs, start = start).visibleBounds
                // Under the tab bar a tap would land on a tab: bring it up first, as a person would.
                if (start && b.centerY() > device.displayHeight * 0.80) { nudgeUp(); b = find(text, timeoutMs, start = true).visibleBounds }
                device.click(b.centerX(), b.centerY()); device.waitForIdle(2_000); return
            }
            catch (e: androidx.test.uiautomator.StaleObjectException) {
                // A screen that keeps redrawing (a list settling on a slow phone) can outrun every find.
                // Then look the text up and press it in one step, the way the older test API does.
                if (attempt >= 3) {
                    val o = device.findObject(androidx.test.uiautomator.UiSelector().textMatches((if (start) "(?is)" else "(?is).*") + Pattern.quote(text) + ".*"))
                    if (runCatching { o.exists() && o.click() }.getOrDefault(false)) { device.waitForIdle(2_000); return }
                }
                if (attempt == 20) throw e; Thread.sleep(100L * minOf(attempt, 5))
            }
        }
    }

    /** Moves the list up by a small, known amount and lets it rest. */
    fun nudgeUp() {
        val w = device.displayWidth; val h = device.displayHeight
        device.swipe(w / 2, (h * 0.60).toInt(), w / 2, (h * 0.35).toInt(), 40)
        Thread.sleep(700); device.waitForIdle(2_000)
    }

    /** Finds something by its spoken label, such as a Pulse number, scrolling to it and clear of the tab bar, and taps it. */
    fun tapDesc(desc: Pattern, timeoutMs: Long = 10_000) {
        for (attempt in 1..10) {
            try {
                var b = find(By.desc(desc), desc.pattern(), timeoutMs).visibleBounds
                if (b.centerY() > device.displayHeight * 0.80) { nudgeUp(); b = find(By.desc(desc), desc.pattern(), timeoutMs).visibleBounds }
                device.click(b.centerX(), b.centerY()); device.waitForIdle(2_000); return
            } catch (e: androidx.test.uiautomator.StaleObjectException) { if (attempt == 10) throw e; Thread.sleep(200) }
        }
    }

    fun swipeDown() {
        val w = device.displayWidth; val h = device.displayHeight
        device.swipe(w / 2, (h * 0.30).toInt(), w / 2, (h * 0.72).toInt(), 60)
    }

    fun swipeUp() {
        val w = device.displayWidth; val h = device.displayHeight
        device.swipe(w / 2, (h * 0.70).toInt(), w / 2, (h * 0.30).toInt(), 20)
    }

    fun scrollToTop() {
        repeat(6) {
            val w = device.displayWidth; val h = device.displayHeight
            device.swipe(w / 2, (h * 0.25).toInt(), w / 2, (h * 0.80).toInt(), 10)
        }
        // A tap on a list that is still gliding only stops it; wait until it rests.
        Thread.sleep(700); device.waitForIdle(2_000)
    }

    /**
     * Taps where the element is. The live numbers redraw the screen several times a second, so the
     * element's node can be replaced between finding it and tapping it; its place on screen doesn't move.
     */
    fun click(sel: BySelector, timeoutMs: Long = 8_000) {
        repeat(8) { attempt ->
            val o = device.wait(Until.findObject(sel), timeoutMs) ?: throw AssertionError("Not on screen: $sel")
            val b = runCatching { o.visibleBounds }.getOrNull()
            if (b != null) { device.click(b.centerX(), b.centerY()); device.waitForIdle(2_000); return }
            if (attempt == 7) throw AssertionError("Kept changing under the tap: $sel")
            Thread.sleep(150L * (attempt + 1))
        }
    }

    /**
     * The CI emulators are slow and Android sometimes shows "<some system app> isn't responding" over
     * everything (not our app). A person would press Wait; so do we. Returns true if one was dismissed.
     */
    fun dismissSystemAnr(): Boolean {
        var any = false
        // Android writes these with a curly apostrophe on some versions, so match any character there.
        val stopped = By.text(Pattern.compile("(?is).*(keeps stopping|has stopped).*"))
        val notResponding = By.text(Pattern.compile("(?is).*isn.t responding.*"))
        repeat(4) {
            val crash = device.findObject(stopped)
            val anr = if (crash == null) device.findObject(notResponding) else null
            val notice = crash ?: anr ?: return any
            val aboutUs = runCatching { notice.text.contains("Tracker Map") }.getOrDefault(false)
            // Another app's notice (the emulator's launcher, usually): close that app. Ours: press Wait, as a person would.
            val button = if (crash != null) "(?i)close app|ok" else if (aboutUs) "(?i)wait" else "(?i)close app"
            val b = device.findObject(By.text(Pattern.compile(button))) ?: return any
            runCatching { b.click() }; any = true; Thread.sleep(1_500)
        }
        return any
    }

    /** Bottom-bar tab: the lowest element on screen that carries the label. */
    fun tab(label: String) {
        clearPermissionQuestion()
        if (!device.wait(Until.hasObject(By.textContains(label)), 5_000) && dismissSystemAnr()) device.wait(Until.hasObject(By.textContains(label)), 5_000)
        for (attempt in 1..8) {
            val b = device.findObjects(By.textContains(label))
                .mapNotNull { runCatching { it.visibleBounds }.getOrNull() }
                .maxByOrNull { it.centerY() }
            if (b != null) { device.click(b.centerX(), b.centerY()); device.waitForIdle(2_000); return }
            Thread.sleep(150L * attempt)
        }
        throw AssertionError("No tab $label")
    }

    /** Taps a toggle row or a choice (its words start with [title]) and waits until [check] says the app's data changed. */
    fun toggle(title: String, what: String, check: () -> Boolean) {
        tap(title, start = true)
        waitUntil(what, 8_000, check)
    }

    fun dump(name: String) {
        runCatching { device.takeScreenshot(File(outDir, "$name.png")) }
        runCatching { device.dumpWindowHierarchy(File(outDir, "$name.xml")) }
        // The saved files are not always reachable afterwards, so also say in the log what was on screen.
        runCatching {
            val seen = device.findObjects(By.text(Pattern.compile("(?s).+"))).mapNotNull { o ->
                runCatching { "${o.applicationPackage}: ${o.text.take(40)}" }.getOrNull()
            }.distinct().take(25)
            log("on screen at $name: " + seen.joinToString(" | ").ifEmpty { "(no text)" })
        }
    }

    /** Answers the system dialogs a person sees on first run: notifications permission and VPN consent. */
    /**
     * On a slow phone the app's notification question can appear seconds after the step that asked it, over
     * whatever the next step looks for. A person answers it when they see it; so do we.
     */
    fun clearPermissionQuestion(): Boolean =
        if (device.hasObject(By.pkg(Pattern.compile(".*permissioncontroller.*")))) answerSystemDialogs(2_000) else false

    fun answerSystemDialogs(timeoutMs: Long = 6_000): Boolean {
        var any = false
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val perm = device.findObject(By.pkg(Pattern.compile(".*permissioncontroller.*")).text(Pattern.compile("(?i)allow")))
            if (perm != null) { perm.click(); any = true; Thread.sleep(800); continue }
            val vpnOk = device.findObject(By.pkg("com.android.vpndialogs").res("android:id/button1"))
                ?: device.findObject(By.pkg("com.android.vpndialogs").text(Pattern.compile("(?i)ok|allow")))
            if (vpnOk != null) { vpnOk.click(); any = true; Thread.sleep(800); continue }
            Thread.sleep(300)
        }
        return any
    }

    // ------------------------------------------------------------------------------------ state

    val status get() = graph.live.snapshot.value.status
    val vpnOn get() = status == VpnStatus.ON

    fun systemVpnUp(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    fun onboardAndTurnOn(skipSetup: Boolean = true) {
        launch()
        if (!graph.settings.now.onboarded) {
            answerSystemDialogs(3_000) // notifications permission (Android 13+) comes first
            tap("Next"); tap("Next")
            find("Before you turn it on")
            tap("Agree and turn on")
        } else if (!vpnOn) {
            powerButton()?.click() ?: tap("Turn on monitoring")
        }
        answerSystemDialogs(5_000)
        waitUntil("monitoring on", 30_000) { vpnOn }
        waitUntil("Android shows a VPN network", 15_000) { systemVpnUp() }
        // A fresh install then shows the network, plan and battery setup; most tests skip it.
        if (skipSetup) skipSetupIfShown()
    }

    /** Leaves the setup steps if they're showing, so one test stopping halfway through setup doesn't hold up the rest. */
    fun skipSetupIfShown() {
        if (graph.settings.now.setupDone) return
        launch()
        tapExact("Skip setup")
        waitUntil("setup skipped", 5_000) { graph.settings.now.setupDone }
        answerSystemDialogs(3_000) // the app asks for notifications once setup ends
    }

    fun ensureOn() {
        if (!vpnOn || !systemVpnUp()) onboardAndTurnOn() else skipSetupIfShown()
        // A permission question left on screen by an earlier test would cover the app.
        if (device.hasObject(By.pkg(Pattern.compile(".*permissioncontroller.*")))) answerSystemDialogs(2_000)
    }

    /** Taps the element whose whole text is exactly this, for buttons whose words also appear inside longer text. */
    fun tapExact(text: String, timeoutMs: Long = 8_000) {
        val sel = By.text(text)
        for (attempt in 1..20) {
            try {
                val o = device.wait(Until.findObject(sel), timeoutMs) ?: throw AssertionError("Button not on screen: \"$text\"")
                val b = o.visibleBounds
                device.click(b.centerX(), b.centerY()); device.waitForIdle(2_000); return
            } catch (e: androidx.test.uiautomator.StaleObjectException) { if (attempt == 20) throw e; Thread.sleep(100L * minOf(attempt, 5)) }
        }
    }

    fun powerButton(): UiObject2? = device.findObject(By.desc(Pattern.compile("Monitoring (on|off)")))

    /** The network the phone itself is on (this test runs inside the app, which is outside its own VPN). */
    fun net(): NetType {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return NetType.NONE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetType.MOBILE
            else -> NetType.OTHER
        }
    }

    // ------------------------------------------------------------------------------------ helper app

    val ttUid: Int get() = ctx.packageManager.getApplicationInfo(TT, 0).uid

    data class Result(val ok: Map<String, Int>, val failed: Set<String>, val dnsOk: Set<String>, val dnsFailed: Set<String>, val raw: List<String>) {
        fun allFailed(urls: Collection<String>) = urls.all { it in failed }
        fun allOk(urls: Collection<String>) = urls.all { it in ok }
    }

    /** Has the helper app fetch [urls] (and resolve [dns]) and returns what happened, as the helper app saw it. */
    fun traffic(urls: List<String>, dns: List<String> = emptyList(), background: Boolean = false, repeat: Int = 1, timeoutMs: Long = 90_000, udp: List<String> = emptyList()): Result {
        val run = UUID.randomUUID().toString().take(8)
        val extras = buildString {
            append(" --es run $run")
            if (urls.isNotEmpty()) append(" --es urls ${urls.joinToString(",")}")
            if (dns.isNotEmpty()) append(" --es dns ${dns.joinToString(",")}")
            if (udp.isNotEmpty()) append(" --es udp ${udp.joinToString(",")}")
            if (repeat > 1) append(" --es repeat $repeat")
        }
        if (background) sh("am broadcast -f 32 -n $TT/.TrafficReceiver$extras")
        else sh("am start -W -n $TT/.TrafficActivity$extras")
        var lines = emptyList<String>()
        waitUntil("helper app run $run to finish", timeoutMs) {
            lines = sh("logcat -d -s TrafficTest:I").lines().filter { it.contains("TT $run ") }
            lines.any { it.contains("TT $run done") }
        }
        val ok = HashMap<String, Int>(); val failed = HashSet<String>(); val dOk = HashSet<String>(); val dFail = HashSet<String>()
        for (l in lines) {
            val p = l.substringAfter("TT $run ").split(' ')
            when (p.getOrNull(0)) {
                "ok" -> ok[p[1]] = p.getOrNull(2)?.toIntOrNull() ?: 0
                "fail" -> failed += p[1]
                "dns-ok" -> dOk += p[1]
                "dns-fail" -> dFail += p[1]
            }
        }
        return Result(ok, failed, dOk, dFail, lines).also { log("traffic $run: ok=${it.ok.keys} failed=${it.failed} dns=${it.dnsOk}/${it.dnsFailed}") }
    }

    /** Flows the app recorded for the helper app since [sinceMs] (saved about 1.5 s after they start). */
    fun ttFlows(sinceMs: Long): List<Flow> = graph.db.flows(sinceMs, pkg = TT)

    fun waitForFlows(sinceMs: Long, what: String, timeoutMs: Long = 20_000, cond: (List<Flow>) -> Boolean): List<Flow> {
        var last = emptyList<Flow>()
        try {
            waitUntil(what, timeoutMs) { last = ttFlows(sinceMs); cond(last) }
        } catch (e: AssertionError) {
            throw AssertionError(e.message + "\nflows seen: " + last.joinToString("\n") { "${it.label}:${it.port} blocked=${it.blocked} net=${it.net} up=${it.bytesUp} down=${it.bytesDown}" })
        }
        return last
    }
}

/** Saves a screenshot and the screen's layout when a test fails, for the CI artifacts. */
class FailureCapture : TestWatcher() {
    override fun failed(e: Throwable?, d: Description) {
        H.log("FAILED ${d.methodName}: ${e?.message}")
        runCatching { H.log("STATE vpn=${H.status} systemVpn=${H.systemVpnUp()} phoneNet=${H.net()} relay: ${com.urujlabs.trackermap.vpn.TrackerVpnService.debugState()}") }
        H.dump("FAIL-${d.methodName}")
    }
    override fun starting(d: Description) { H.log("START ${d.methodName}") }
    override fun succeeded(d: Description) { H.log("PASS ${d.methodName}") }
}

/**
 * The CI emulators are slow and shared, and a tap now and then lands while the screen is redrawing. A test that
 * fails gets one more try from a clean screen; a real bug fails both times. Every retry is logged ("RETRY"), and
 * the workflow lists them, so a test that keeps needing one is seen.
 */
class RetryOnce : org.junit.rules.TestRule {
    override fun apply(base: org.junit.runners.model.Statement, d: Description) = object : org.junit.runners.model.Statement() {
        override fun evaluate() {
            try {
                base.evaluate()
            } catch (e: org.junit.AssumptionViolatedException) {
                throw e
            } catch (e: Throwable) {
                H.log("RETRY ${d.methodName}: ${e.message?.take(200)}")
                runCatching { H.sh("cmd statusbar collapse") }
                runCatching { H.answerSystemDialogs(3_000) }
                runCatching { repeat(3) { H.device.pressBack() } }
                Thread.sleep(2_000)
                base.evaluate()
            }
        }
    }
}
