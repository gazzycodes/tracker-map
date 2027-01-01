package com.urujlabs.trackermap.move

import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.urujlabs.trackermap.Graph
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.util.HistoryCsv
import com.urujlabs.trackermap.data.Backup
import com.urujlabs.trackermap.data.HistoryRestore
import com.urujlabs.trackermap.ui.model.ArrivedUi
import com.urujlabs.trackermap.ui.model.MoveUi
import com.urujlabs.trackermap.vpn.TrackerVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Brings history and settings in from files: from the app under its earlier ID (Android treats that one as another app, so
 * nothing can be handed over directly), from another phone, or from a copy kept somewhere.
 *
 * Files are copied into the app first and read from there. So an import goes on when the screen is left, and one that was
 * cut short because the phone closed the app starts again by itself; reading a file twice never counts anything twice.
 */
class Mover(private val graph: Graph) {
    private val context = graph.context
    private val sp = context.getSharedPreferences("move", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "incoming")
    private val oneAtATime = Mutex()
    @Volatile private var stop = false

    private val _state = MutableStateFlow(MoveUi(backup = read("backup"), history = read("history"), note = sp.getString("note", null), hidden = sp.getBoolean("hidden", false)))
    val state: StateFlow<MoveUi> = _state.asStateFlow()

    private val _arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    /** Something came in: every screen that reads the database is out of date. */
    val arrived: SharedFlow<Unit> = _arrived

    init {
        graph.scope.launch(Dispatchers.IO) {
            lookForOldApp()
            // Offered but never answered before the app closed: forget them. Accepted ones go on.
            files(WAITING).forEach { it.delete() }
            work()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The old app

    /** Checks whether the app under its earlier ID is still installed. Called whenever the app comes to the front. */
    fun lookForOldApp() {
        val old = EARLIER_IDS.firstNotNullOfOrNull { id ->
            runCatching { context.packageManager.getPackageInfo(id, 0) }.getOrNull()?.let { id to it.longVersionCode }
        }
        _state.update { it.copy(oldId = old?.first, oldBuild = old?.second?.toInt() ?: 0, hadOld = it.hadOld || old != null || sp.getBoolean("had_old", false)) }
        if (old != null && !sp.getBoolean("had_old", false)) sp.edit().putBoolean("had_old", true).apply()
    }

    fun open(open: Boolean) {
        if (open) lookForOldApp()
        _state.update { it.copy(open = open, problem = if (open) it.problem else null) }
    }

    fun hideCard() { sp.edit().putBoolean("hidden", true).apply(); _state.update { it.copy(hidden = true) } }

    fun clearProblem() = _state.update { it.copy(problem = null) }

    // ---------------------------------------------------------------------------------------------
    // Files coming in

    /** Files another app sent here. They wait for a yes, since they can change blocks and settings. */
    fun offer(uris: List<Uri>) {
        _state.update { it.copy(open = true, problem = null) }
        graph.scope.launch(Dispatchers.IO) {
            val names = uris.mapNotNull { take(it, WAITING) }
            if (names.isNotEmpty()) _state.update { it.copy(offered = it.offered + names) }
        }
    }

    fun answerOffer(yes: Boolean) {
        _state.update { it.copy(offered = emptyList()) }
        graph.scope.launch(Dispatchers.IO) {
            for (f in files(WAITING)) if (!yes || !f.renameTo(File(dir, f.name.replaceFirst(WAITING, ACCEPTED + "0")))) f.delete()
            if (yes) work()
        }
    }

    /** Files the person picked themselves. */
    fun bring(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { it.copy(open = true, problem = null, busy = it.busy ?: "Opening the file…") }
        graph.scope.launch(Dispatchers.IO) {
            for (u in uris) take(u, ACCEPTED + "0")
            work()
        }
    }

    /** Stops an import that is running. What came in so far stays; the same file again brings the rest. */
    fun stop() { stop = true }

    /** Copies [uri] into the app under [prefix]. Returns the name it goes by, or null if that failed (and says so). */
    private fun take(uri: Uri, prefix: String): String? {
        val name = nameOf(uri)
        // Only files another app hands over: never a path, and never one of this app's own files played back to it.
        if (uri.scheme != "content" || uri.authority?.startsWith(context.packageName) == true) { problem("$name can't be opened from there."); return null }
        dir.mkdirs()
        val to = File(dir, "$prefix-${System.nanoTime()}-${name.replace(Regex("[^A-Za-z0-9._ ()-]"), "_").takeLast(80)}")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("nothing to read")
            input.use { i ->
                to.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) { to.delete(); problem("$name is too big to be from Tracker Map."); return null }
                        o.write(buf, 0, n)
                    }
                }
            }
            return name
        } catch (e: Exception) {
            to.delete()
            Log.w(TAG, "couldn't copy the file in", e)
            problem(if (noSpace(e)) NO_SPACE else "Couldn't open $name. Save it on the phone and pick it again.")
            return null
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() }?.take(80) ?: "That file"

    private fun files(prefix: String) = dir.listFiles { f -> f.name.startsWith(prefix) }.orEmpty().sortedBy { it.name.substringAfter('-') }

    /** Reads everything that was accepted, one file after the other. */
    private suspend fun work() = oneAtATime.withLock {
        try {
            while (true) {
                val next = files(ACCEPTED).firstOrNull() ?: break
                val tries = next.name[ACCEPTED.length].digitToIntOrNull() ?: 9
                val name = next.name.split('-', limit = 3).getOrElse(2) { "The file" }
                if (tries >= MAX_TRIES) { next.delete(); problem("$name couldn't be read: the app closed each time. Save it again and pick it once more."); continue }
                // Counted before it starts, so a file that brings the app down isn't tried for ever.
                val f = File(dir, next.name.replaceFirst("$ACCEPTED$tries", "$ACCEPTED${tries + 1}"))
                if (!next.renameTo(f)) { next.delete(); continue }
                stop = false
                try {
                    read(f, name)
                } catch (e: Exception) {
                    Log.w(TAG, "import failed", e)
                    problem(if (noSpace(e)) NO_SPACE else (e as? IllegalArgumentException)?.message?.replace("This file", name) ?: "Couldn't read $name. Save it again and pick it once more.")
                } catch (e: OutOfMemoryError) {
                    problem("$name is too big for this phone to read in one go.")
                }
                f.delete()
            }
        } finally {
            _state.update { it.copy(busy = null, done = 0, total = 0) }
        }
    }

    private suspend fun read(f: File, name: String) {
        val head = f.inputStream().use { i -> val b = ByteArray(4_096); val n = i.read(b); if (n <= 0) "" else String(b, 0, n) }.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        when {
            head.isEmpty() -> throw IllegalArgumentException("$name is empty.")
            HistoryCsv.looksLike(head.lineSequence().first()) -> readHistory(f, name)
            head.startsWith("{") -> readBackup(f, name)
            else -> throw IllegalArgumentException("$name isn't a Tracker Map file. Pick one that the app's Export or Export CSV made.")
        }
        _arrived.emit(Unit)
    }

    private fun readBackup(f: File, name: String) {
        busy("Reading blocks, settings and totals…")
        val now = System.currentTimeMillis()
        require(f.length() < Backup.MAX_CHARS) { "$name is too big to be a Tracker Map backup." }
        val r = Backup.import(f.readText(), graph.db, graph.settings, now, context.packageName)
        graph.notifyRulesChanged()
        val zone = ZoneId.systemDefault()
        val short = HistoryTotals.missing(r.days, graph.db.allDays(zone))
        val parts = listOfNotNull(
            Format.plural(r.rules, "block").takeIf { r.rules > 0 }, Format.plural(r.budgets, "data limit").takeIf { r.budgets > 0 },
            Format.plural(r.quarantined, "quarantined app").takeIf { r.quarantined > 0 }, "your plan, night hours, alerts and look".takeIf { r.hadSettings },
        )
        val detail = buildString {
            append(if (r.days.isEmpty()) "No daily totals in this file. Your connections bring their own." else "Totals for ${span(r.days.keys)}.")
            if (r.days.isNotEmpty()) append(' ').append(checked(r.days.size, short))
            if (r.savedAtMs > 0) append(" Saved ").append(time(r.savedAtMs, zone)).append('.')
        }
        Log.i(TAG, "backup in: ${r.rules} blocks, ${r.budgets} limits, ${r.quarantined} quarantined, ${r.days.size} days, short ${short.size}")
        save("backup", ArrivedUi(sentence(parts), detail, short.isEmpty()))
        noteGap(zone)
    }

    private suspend fun readHistory(f: File, name: String) {
        busy("Reading your connections…")
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val keep = graph.entitlements.historyDays
        val intel = graph.intel()
        val r = f.bufferedReader().use { reader ->
            val cols = HistoryCsv.columns(reader.readLine().orEmpty()) ?: throw IllegalArgumentException("$name isn't a Tracker Map history file.")
            HistoryRestore.restore(reader, cols, graph.db, intel, context.packageManager, now - keep * DAY, now) { done, total ->
                _state.update { it.copy(busy = if (total == 0) "Reading your connections…" else "Bringing in your connections…", done = done, total = total) }
                !stop
            }
        }
        val short = if (r.stopped) emptyList() else HistoryTotals.missing(r.days, graph.db.allDays(zone))
        Log.i(TAG, "history in: added=${r.added} skipped=${r.skipped} damaged=${r.damaged} tooOld=${r.tooOld} future=${r.future} twice=${r.inFile - r.rows} stopped=${r.stopped} days=${r.days.size} short=${short.size}")
        val n = java.text.NumberFormat.getIntegerInstance()
        fun many(x: Int) = if (x == 1) "1 connection" else "${n.format(x)} connections"
        val detail = ArrayList<String>()
        if (r.stopped) {
            detail += "You stopped it. Bring the same file in again for the rest; nothing counts twice."
        } else {
            if (r.days.isNotEmpty()) detail += "From ${span(r.days.keys)}. ${checked(r.days.size, short)}"
            if (r.skipped > 0) detail += if (r.added == 0) "They were all here already, so nothing was added." else "${n.format(r.skipped)} of them were here already."
            if (r.tooOld > 0) detail += "${many(r.tooOld)} older than $keep days went into the daily totals, as single ones are kept for $keep days."
            if (r.inFile == OLD_EXPORT_LIMIT) detail += "The old app puts at most ${n.format(OLD_EXPORT_LIMIT)} in a file, the newest ones. Older days keep their totals from the other file."
            if (r.damaged > 0) detail += "${if (r.damaged == 1) "1 line" else "${n.format(r.damaged)} lines"} couldn't be read, as if the file was cut short. Export it again to get everything."
            if (r.future > 0) detail += "${many(r.future)} dated in the future were left out."
        }
        val headline = when {
            r.stopped -> "${many(r.added + r.skipped)} so far"
            r.rows == 0 -> if (r.damaged > 0) "No connections could be read" else "No connections in the file"
            else -> many(r.rows)
        }
        if (r.rows == 0 && r.damaged == 0 && !r.stopped) detail += "The old app had none to give, so there is nothing to miss."
        save("history", ArrivedUi(headline, detail.joinToString(" "), !r.stopped && r.damaged == 0 && short.isEmpty()))
        sp.edit().putBoolean("history.full", r.inFile == OLD_EXPORT_LIMIT).apply()
        noteGap(zone)
        if (r.added > 0) {
            TrackerVpnService.countTodayAgain()
            // The old app already told about these days: what the checks find again goes on the Alerts page, without a notification.
            runCatching { graph.analyzer.run(full = false, quietly = true) }
        }
    }

    /** With both files in: days whose totals count more connections than came in one by one, as with an older CSV. */
    private fun noteGap(zone: ZoneId) {
        val s = _state.value
        val first = HistoryTotals.day(System.currentTimeMillis() - graph.entitlements.historyDays * DAY, zone).plusDays(1)
        // A file with as many as the old app puts in one leaves the rest to the totals, and says so: exporting again gives no more.
        val only = if (s.backup == null || s.history == null || sp.getBoolean("history.full", false)) 0L else graph.db.keptTotals().filterKeys { it >= first }.values.sumOf { it.connections }
        // A few are normal: the old app can skip some when it saves new connections while it writes the file. The totals have them.
        val note = if (only < 50L) null else "${java.text.NumberFormat.getIntegerInstance().format(only)} more connections are in the totals but not in the list of single ones. " +
            "If that looks like a lot, export the CSV again and bring it in."
        sp.edit().putString("note", note).apply()
        _state.update { it.copy(note = note) }
    }

    // ---------------------------------------------------------------------------------------------

    private fun busy(what: String) = _state.update { it.copy(busy = what, done = 0, total = 0) }
    private fun problem(text: String) = _state.update { it.copy(problem = text) }

    private fun save(key: String, a: ArrivedUi) {
        sp.edit().putString("$key.head", a.headline).putString("$key.detail", a.detail).putBoolean("$key.ok", a.ok).apply()
        _state.update { if (key == "backup") it.copy(backup = a) else it.copy(history = a) }
    }

    private fun read(key: String): ArrivedUi? = sp.getString("$key.head", null)?.let { ArrivedUi(it, sp.getString("$key.detail", "").orEmpty(), sp.getBoolean("$key.ok", false)) }

    private fun checked(days: Int, short: List<LocalDate>) = when {
        short.isEmpty() && days == 1 -> "Checked: that day matches the file."
        short.isEmpty() -> "Checked day by day: all $days days match the file."
        else -> "${Format.plural(short.size, "day")} came in short (${short.take(3).joinToString(", ") { it.format(DAY_MONTH) }}). Bring the file in again."
    }

    private fun span(days: Collection<LocalDate>): String {
        val a = days.min(); val b = days.max()
        return when {
            a == b -> a.format(FULL)
            a.year == b.year -> "${a.format(DAY_MONTH)} to ${b.format(FULL)}"
            else -> "${a.format(FULL)} to ${b.format(FULL)}"
        }
    }

    private fun time(ms: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val clock = t.format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.ENGLISH))
        return if (t.toLocalDate() == LocalDate.now(zone)) "today at $clock" else "${t.toLocalDate().format(FULL)} at $clock"
    }

    private fun sentence(parts: List<String>) = when (parts.size) {
        0 -> "Nothing but totals"
        1 -> parts[0]
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }.replaceFirstChar { it.uppercase() }

    private fun noSpace(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { it is SQLiteFullException || it.message?.contains("ENOSPC") == true }

    companion object {
        /** What Tracker Map was called to Android before it moved to URUJ Labs. The builds on GitHub had the longer one. */
        val EARLIER_IDS = listOf("com.uruj.trackermap.debug", "com.uruj.trackermap")
        private const val TAG = "TrackerMap"
        private const val WAITING = "ask"
        private const val ACCEPTED = "go"
        private const val MAX_TRIES = 2
        private const val MAX_BYTES = 400_000_000L
        private const val OLD_EXPORT_LIMIT = 100_000
        private const val DAY = 86_400_000L
        private const val NO_SPACE = "The phone is out of free space. Make some room, then bring the file in again."
        private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        private val FULL = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    }
}
