package com.urujlabs.trackermap.e2e

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.urujlabs.trackermap.core.insight.Totals
import com.urujlabs.trackermap.core.util.HistoryCsv

import com.urujlabs.trackermap.e2e.H.find
import com.urujlabs.trackermap.e2e.H.graph
import com.urujlabs.trackermap.e2e.H.sh
import com.urujlabs.trackermap.e2e.H.tap
import com.urujlabs.trackermap.e2e.H.waitUntil
import com.urujlabs.trackermap.move.Mover
import com.urujlabs.trackermap.vpn.VpnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.regex.Pattern

/**
 * The switch from the app under its earlier ID, done by hand on screen as a person does it: the released old build and this
 * one side by side, files through Android's own pickers and share sheet, and the old app removed at the end.
 * tools/e2e/switch.sh runs these one at a time and compares both apps' databases in between.
 */
@RunWith(AndroidJUnit4::class)
class SwitchTest {
    @get:Rule val capture = FailureCapture()

    private val old = Mover.EARLIER_IDS[0]
    private val move get() = graph.mover.state.value
    private val zone get() = ZoneId.systemDefault()
    private val big get() = InstrumentationRegistry.getArguments().getString("big") == "true"

    private fun shot(name: String) {
        Thread.sleep(700)
        File(H.outDir, "review-switch-$name.png").outputStream().use { H.instr.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun front(pkg: String) = assertTrue("$pkg didn't come to the front", H.device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 20_000))

    /** The button of the last step, and not the heading above it, which reads the same. */
    private val removeButton = By.clickable(true).hasDescendant(By.text("Remove the old app"))

    /** Scrolls in small steps until the element whose whole text is [text] is on screen and clear of the bottom bar, then taps it. */
    private fun press(text: String, sel: BySelector = By.text(text), tries: Int = 18) {
        H.device.wait(Until.hasObject(sel), 6_000)
        var last: android.graphics.Rect? = null
        repeat(tries * 2) { round ->
            val n = round % tries
            // A busy emulator can be too slow to answer the whole way down: once more from the top, in its own time.
            if (round == tries) { H.device.waitForIdle(5_000); H.scrollToTop(); Thread.sleep(2_000); H.device.wait(Until.hasObject(sel), 10_000); last = null }
            val b = runCatching { H.device.findObject(sel)?.visibleBounds }.getOrNull()
            // Where it stays after a scroll is where the page ends: then a low place is as good as it gets.
            val rests = b != null && b == last; last = b
            if (b != null && (rests || b.centerY() in (H.device.displayHeight / 12)..(H.device.displayHeight * 4 / 5))) { H.device.click(b.centerX(), b.centerY()); H.device.waitForIdle(2_000); return }
            // Down the page first; the second half looks back up, in case a step went past it.
            if (b != null) H.nudgeUp() else if (n < tries * 2 / 3) { if (round < tries) H.nudgeUp() else H.swipeUp() } else H.swipeDown()
            Thread.sleep(500)
        }
        H.dump("press-" + text.take(20).replace(' ', '_'))
        throw AssertionError("No \"$text\" to press")
    }

    /** In the old app: More, Settings, Your data, where both export buttons are. */
    private fun oldAppsExportButtons() {
        front(old)
        H.clearPermissionQuestion()
        if (!H.has(By.text("Export CSV"))) {
            H.tab("More"); if (!H.device.wait(Until.hasObject(By.textStartsWith("Settings")), 3_000)) H.tab("More")
            tap("Settings", start = true)
            H.tapExact("Your data"); Thread.sleep(1_500)
        }
        assertTrue("the old app's export buttons aren't there", H.device.wait(Until.hasObject(By.text("Export CSV")), 10_000))
    }

    /** Android's "save as" screen: keep the name and the place it suggests. */
    private fun saveHere() {
        val button = By.pkg(Pattern.compile(".*documentsui.*")).text(Pattern.compile("(?i)save"))
        val save = H.device.wait(Until.findObject(button), 20_000) ?: run { H.dump("no-save"); throw AssertionError("no Save button") }
        save.click()
        // Android 10 ignores the first tap while it is still listing the folder.
        if (!H.device.wait(Until.gone(By.pkg(Pattern.compile(".*documentsui.*")).depth(0)), 6_000)) runCatching { H.device.findObject(button)?.click() }
        assertTrue("the save screen stayed", H.device.wait(Until.gone(By.pkg(Pattern.compile(".*documentsui.*")).depth(0)), 15_000))
    }

    /** Android's file picker: the file by its name, in Recent or else in Downloads. */
    private fun pick(name: String) {
        val docs = Pattern.compile(".*documentsui.*")
        assertTrue("the picker didn't open", H.device.wait(Until.hasObject(By.pkg(docs).depth(0)), 20_000))
        val sel = By.pkg(docs).text(Pattern.compile("(?s).*" + Pattern.quote(name) + ".*"))
        var f: UiObject2? = H.device.wait(Until.findObject(sel), 6_000)
        if (f == null) {
            (H.device.findObject(By.desc(Pattern.compile("(?i)show roots"))) ?: H.device.findObject(By.desc(Pattern.compile("(?i).*(menu|navigation|drawer).*"))))?.click()
            H.device.wait(Until.findObject(By.pkg(docs).text(Pattern.compile("(?i)downloads?"))), 5_000)?.click()
            f = H.device.wait(Until.findObject(sel), 10_000)
        }
        (f ?: run { H.dump("no-file"); throw AssertionError("$name isn't in the picker") }).click()
    }

    private fun waitForImport(what: String, ms: Long = 60_000, done: () -> Boolean) {
        waitUntil(what, ms) { move.busy == null && done() }
        Thread.sleep(500)
    }

    // ------------------------------------------------------------------------------------------------

    /** From the first opening of the new app to both files being in. The old app keeps its place until then. */
    @Test fun s1_bringAcross() {
        H.launch()
        find("Bring your history across", 20_000, scroll = false)
        shot("1-first-screen")
        tap("Bring your history across")
        find("Move from the old app", scroll = false)
        shot("2-move-start")
        assertFalse("nothing is in yet, but it counts as complete", move.complete)
        find("This opens once both files are in")
        assertFalse("the old app can be removed before anything came across", H.has(removeButton))
        H.scrollToTop()

        press("Open the old app")
        oldAppsExportButtons()
        press("Export")
        saveHere()
        front(old); Thread.sleep(1_500)
        H.launch(); front(H.pkg)
        press("Pick the file")
        pick("tracker-map-backup")
        waitForImport("blocks and totals in") { move.backup != null }
        H.log("== switch backup: ${move.backup}")
        assertTrue("the backup came in short: ${move.backup}", move.backup!!.ok)
        assertFalse("complete with only one file in", move.complete)
        H.scrollToTop(); shot("3-settings-in")

        press("Open the old app")
        oldAppsExportButtons()
        press("Export CSV")
        // Android's share sheet: this app is there under its own name, and the old one isn't, as it takes no files.
        fun inSheet() = H.device.findObjects(By.text("Tracker Map")).filter { it.applicationPackage != old && it.applicationPackage != H.pkg }
        var target: androidx.test.uiautomator.UiObject2? = null
        val until = System.currentTimeMillis() + if (big) 120_000 else 40_000
        while (target == null && System.currentTimeMillis() < until) {
            target = runCatching { inSheet().also { assertTrue("more than one Tracker Map to choose from", it.size < 2) }.firstOrNull() }.getOrElse { if (it is AssertionError) throw it else null }
            Thread.sleep(500)
        }
        if (target == null) { H.swipeUp(); Thread.sleep(2_000); target = inSheet().firstOrNull() }
        shot("4-share-sheet")
        if (target == null) { H.dump("share-sheet"); throw AssertionError("Tracker Map isn't in the share sheet") }
        target.click()
        front(H.pkg)
        find("Bring in this file?", 20_000, scroll = false)
        shot("5-question")
        val t0 = System.currentTimeMillis()
        H.tapExact("Bring in")
        if (big) { waitUntil("progress showing", 60_000) { move.total > 0 }; shot("6-progress") }
        waitForImport("connections in", 300_000) { move.history != null }
        H.log("== switch history: ${move.history} after ${(System.currentTimeMillis() - t0) / 1000.0} s, memory ${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_000_000} MB of ${Runtime.getRuntime().maxMemory() / 1_000_000}")
        H.log("== switch note: ${move.note}")
        assertTrue("the connections came in short: ${move.history}", move.history!!.ok)
        assertTrue("both files are in, but it isn't complete: $move", move.complete)
        H.scrollToTop(); shot("7-all-in")
        H.find(removeButton, "the button to remove the old app"); shot("8-last-step")
        assertTrue("the old app went away by itself", installed(old))
        // It carries on where it was, on the first screens.
        press("Done")
        find("Your history is in", scroll = false)
        assertEquals("the plan price came across", 349.0, graph.settings.now.planRupees, 0.01)
    }

    /** Turning on here takes the VPN from the old app, which then knows it was turned off and doesn't fight back. */
    @Test fun s2_turnOnHere() {
        H.onboardAndTurnOn()
        assertEquals("the look from the old app", "LIGHT", graph.settings.now.look)
        val vpn = sh("dumpsys connectivity").lines().filter { it.contains("VPN") && it.contains("CONNECTED") }
        H.log("vpn networks: ${vpn.size}")
        find("Your history is in", 15_000)
        shot("9-pulse")
        // Old history shows where it is looked for.
        press("All time"); waitUntil("all-time numbers", 30_000) { H.has(By.textContains(" to ")) }; shot("10-all-time")
        val r = H.traffic(listOf("https://www.google.com/generate_204"))
        assertTrue("the helper app can't get online: ${r.failed}", r.ok.isNotEmpty())
        H.waitForFlows(System.currentTimeMillis() - 60_000, "a new connection recorded here") { it.any { f -> f.host == "www.google.com" } }
    }

    /** The same files again, damaged ones, wrong ones, and imports that are called off: no number may change, and the app says what happened. */
    @Test fun s3_filesAgainAndBadOnes() {
        graph.mover.open(true)
        kotlinx.coroutines.runBlocking { graph.intel() }
        val before = days()
        assertTrue("no history to compare", before.isNotEmpty())
        val backup = downloads("tracker-map-backup"); val csvFile = File(H.ctx.cacheDir, "again.csv")
        // This app's own export has every row, the ones from the old app among them.
        csvFile.bufferedWriter().use { w ->
            w.write(HistoryCsv.HEADER + "\n")
            graph.db.eachFlow(0) { f -> if (f.startMs < System.currentTimeMillis() - 3_600_000) w.write("${f.startMs},\"x\",\"${f.packageName.orEmpty()}\",\"${f.host.orEmpty()}\",${f.ip},${f.port},\"${f.owner}\",${f.countryCode.orEmpty()},${f.isTracker},${f.category.orEmpty()},${f.bytesUp},${f.bytesDown},${f.screenOn},${f.net},${f.blocked}\n") }
        }
        val text = csvFile.readText()
        val csv = put("again.csv", "text/csv", text.toByteArray())

        bring(backup); assertSame("the same backup again", before)
        bring(csv); assertSame("the same connections again", before)
        assertTrue("says nothing about them being here: ${move.history}", move.history!!.detail.contains("already"))
        bring(csv, backup); assertSame("both again at once", before)
        val good = move.history!!

        // Cut short in the middle of a line, as when a copy didn't finish: what can be read is here already, and it says so.
        bring(put("cut.csv", "text/csv", text.take(text.indexOf('\n', text.length / 2) + 40).toByteArray()))
        assertSame("a CSV cut short", before)
        assertFalse("a file cut short passes as whole: ${move.history}", move.history!!.ok)
        assertFalse("the old app could be removed after a file cut short", move.complete)
        H.launch(); find("couldn't be read", 10_000); shot("11-cut-short")
        bring(csv); assertTrue("the whole file afterwards: ${move.history}", move.history!!.ok)

        fun refused(what: String, uri: Uri, says: String) {
            bring(uri)
            assertTrue("$what: ${move.problem}", move.problem.orEmpty().contains(says))
            assertSame(what, before)
            assertTrue("$what changed what was in: ${move.history}", move.history!!.ok && move.backup!!.ok)
        }
        val json = H.ctx.contentResolver.openInputStream(backup)!!.use { it.readBytes() }
        val rules = graph.db.rules().size
        refused("half a backup", put("half.json", "application/json", json.copyOf(json.size / 2)), "damaged")
        refused("another app's JSON", put("other.json", "application/json", "{\"hello\":1}".toByteArray()), "isn't a Tracker Map")
        refused("a picture", put("photo.csv", "text/csv", ByteArray(50_000) { (it * 31).toByte() }), "isn't a Tracker Map file")
        refused("an empty file", put("empty.csv", "text/csv", ByteArray(0)), "is empty")
        refused("a spreadsheet", put("bills.csv", "text/csv", "date,amount\n2026-01-01,5\n".toByteArray()), "isn't a Tracker Map file")
        assertEquals("a refused file changed the blocks", rules, graph.db.rules().size)
        H.launch(); H.scrollToTop(); find("That didn't work", 10_000, scroll = false); shot("12-wrong-file")
        H.tapExact("OK"); waitUntil("the note went away", 5_000) { move.problem == null }

        // The picker closed without a choice.
        val was = move
        press("Pick it again")
        assertTrue("the picker didn't open", H.device.wait(Until.hasObject(By.pkg(Pattern.compile(".*documentsui.*")).depth(0)), 20_000))
        H.device.pressBack(); if (!H.device.wait(Until.hasObject(By.pkg(H.pkg).depth(0)), 4_000)) H.device.pressBack()
        front(H.pkg); Thread.sleep(1_000)
        assertEquals("closing the picker changed something", was.copy(open = true), move.copy(open = true))

        // A file from another app, turned down.
        graph.mover.offer(listOf(csv))
        H.launch(); find("Bring in this file?", 15_000)
        H.tapExact("Not now"); waitUntil("question gone", 5_000) { move.offered.isEmpty() }
        assertTrue("a file turned down was kept", File(H.ctx.filesDir, "incoming").listFiles().orEmpty().isEmpty())
        assertSame("a file turned down", before)
    }

    /** Stopped halfway, then finished; and one the app was closed in the middle of, which goes on by itself. Into an emptied history. */
    @Test fun s4_stoppedAndFinished() {
        graph.mover.open(true)
        kotlinx.coroutines.runBlocking { graph.intel() }
        val now = System.currentTimeMillis()
        val rows = 30_000
        val text = buildString {
            append(HistoryCsv.HEADER).append('\n')
            for (i in 0 until rows) append("${now - 86_400_000L - i * 60_000L},\"App\",\"com.example.a${i % 30}\",\"s${i % 400}.stop.test\",192.0.2.${i % 200},443,\"Owner ${i % 50}\",US,${i % 3 == 0},,10,20,true,WIFI,false\n")
        }
        // Monitoring may be on: what it sees today isn't counted here.
        fun brought() = days().filterKeys { it < LocalDate.now(zone) }.values.sumOf { it.connections }
        val uri = put("stop.csv", "text/csv", text.toByteArray())
        graph.db.clearHistory()
        graph.mover.bring(listOf(uri))
        waitUntil("some of it in", 60_000) { move.done in 2_000 until rows - 2_000 }
        graph.mover.stop()
        waitForImport("stopped") { move.history?.headline.orEmpty().contains("so far") }
        val part = brought()
        H.log("== switch stopped after $part of $rows: ${move.history}")
        assertTrue("stopped with $part in", part in 1 until rows)
        assertFalse(move.history!!.ok)
        bring(uri)
        assertEquals("connections after finishing", rows.toLong(), brought())
        assertTrue("finished but not ok: ${move.history}", move.history!!.ok)

        // As the app finds it after being closed in the middle: an accepted file still waiting to be read.
        graph.db.clearHistory()
        File(H.ctx.filesDir, "incoming").apply { mkdirs() }.resolve("go1-1-stop.csv").writeText(text)
        val again = Mover(graph)
        waitUntil("the import went on by itself", 90_000) { again.state.value.busy == null && brought() == rows.toLong() }
        // One that brought the app down twice is given up, not tried for ever.
        File(H.ctx.filesDir, "incoming").resolve("go2-1-bad.csv").writeText(text)
        val third = Mover(graph)
        waitUntil("given up", 20_000) { third.state.value.problem.orEmpty().contains("couldn't be read") }
        assertTrue(File(H.ctx.filesDir, "incoming").listFiles().orEmpty().isEmpty())
    }

    /** The old app goes through this app's button and Android's question; this one keeps its history and goes on watching. */
    @Test fun s5_removeTheOldApp() {
        H.ensureOn()
        val before = days().filterKeys { it < LocalDate.now(zone) }
        H.launch(); H.scrollToTop()
        press("See the last step")
        press("Remove the old app", removeButton)
        val ok = H.device.wait(Until.findObject(By.pkg(Pattern.compile(".*packageinstaller.*")).text(Pattern.compile("(?i)ok|uninstall"))), 20_000)
        shot("13-android-asks")
        (ok ?: run { H.dump("no-uninstall"); throw AssertionError("Android didn't ask about removing the old app") }).click()
        waitUntil("the old app is gone", 30_000) { !installed(old) }
        H.launch()
        waitUntil("this app noticed", 15_000) { move.oldId == null }
        find("You're all moved", 10_000); shot("14-moved")
        press("Done")
        waitUntil("still watching", 20_000) { H.vpnOn && H.systemVpnUp() }
        assertEquals("history after the old app went", before, days().filterKeys { it < LocalDate.now(zone) })
        assertFalse("the card is still on Pulse", H.has(By.textContains("old Tracker Map is still here")))
        val since = System.currentTimeMillis()
        val r = H.traffic(listOf("https://www.google.com/generate_204"))
        assertTrue("the helper app can't get online: ${r.failed}", r.ok.isNotEmpty())
        H.waitForFlows(since, "connections still recorded") { it.any { f -> f.host == "www.google.com" } }
    }

    /** The old app is Android's Always-on VPN: Android turns this one down without asking, and the app says what to do. */
    @Test fun s6_oldAppIsAlwaysOn() {
        H.launch()
        tap("Next"); tap("Next"); find("Before you turn it on"); tap("Agree and turn on")
        waitUntil("told why", 20_000) { H.status == VpnStatus.ERROR || H.device.hasObject(By.pkg("com.android.vpndialogs")) }
        H.log("== switch always-on: status=${H.status} error=${graph.live.snapshot.value.error} dialog=${H.device.hasObject(By.pkg("com.android.vpndialogs"))}")
        assertEquals("Android asked although the old app is Always-on", VpnStatus.ERROR, H.status)
        H.skipSetupIfShown(); H.launch()
        find("Always-on VPN", 10_000); shot("15-always-on")
    }

    /** Every new screen in each look, and at the largest text, for a look by eye. */
    @Test fun s7_pictures() {
        val before = sh("settings get system font_scale").trim()
        graph.settings.update { it.copy(onboarded = true, disclosureAccepted = true, setupDone = true) }
        try {
            for (look in listOf("DARK", "LIGHT", "GEEK")) {
                graph.settings.update { it.copy(look = look) }
                graph.mover.open(true); H.launch(); Thread.sleep(1_500); H.scrollToTop()
                shot("look-${look.lowercase()}-1"); H.swipeUp(); Thread.sleep(600); shot("look-${look.lowercase()}-2"); H.swipeUp(); Thread.sleep(600); shot("look-${look.lowercase()}-3")
            }
            graph.settings.update { it.copy(look = "DARK") }
            sh("settings put system font_scale 2.0"); Thread.sleep(2_000)
            H.launch(); Thread.sleep(1_500); H.scrollToTop(); shot("big-1")
            for (i in 2..6) { H.swipeUp(); Thread.sleep(600); shot("big-$i") }
            graph.mover.open(false); Thread.sleep(800); H.scrollToTop(); shot("big-pulse")
        } finally {
            sh("settings put system font_scale ${if (before.isEmpty() || before == "null") "1.0" else before}")
        }
    }

    // ------------------------------------------------------------------------------------------------

    private fun installed(id: String) = runCatching { H.ctx.packageManager.getPackageInfo(id, 0) }.isSuccess

    private fun days(): Map<LocalDate, Totals> = graph.db.allDays(zone)

    /** Past days to the last byte; today only grows, as monitoring may be on. */
    private fun assertSame(what: String, before: Map<LocalDate, Totals>) {
        val now = days(); val today = LocalDate.now(zone)
        assertEquals("$what changed past days", before.filterKeys { it < today }, now.filterKeys { it < today })
        val a = before[today] ?: Totals(); val b = now[today] ?: Totals()
        assertTrue("$what changed today from $a to $b", b.atLeast(a) == b && b.connections - a.connections < 400)
    }

    private fun bring(vararg uris: Uri) {
        graph.mover.bring(uris.toList())
        Thread.sleep(300)
        waitForImport("import done", 120_000) { File(H.ctx.filesDir, "incoming").listFiles().orEmpty().isEmpty() }
    }

    /** A file in Downloads, as another app would leave it. */
    private fun put(name: String, mime: String, bytes: ByteArray): Uri {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/") }
        val uri = H.ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
        H.ctx.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        return uri
    }

    /** The newest file in Downloads whose name starts with [name], read through the shell as this app may not see others' files. */
    private fun downloads(name: String): Uri {
        val path = sh("ls -t /sdcard/Download").lines().first { it.startsWith(name) }.trim()
        val text = sh("cat \"/sdcard/Download/$path\"".replace("\"", ""))
        assertTrue("couldn't read $path", text.trim().startsWith("{") && text.trim().endsWith("}"))
        return put("copy-of-$path", "application/json", text.toByteArray())
    }
}
