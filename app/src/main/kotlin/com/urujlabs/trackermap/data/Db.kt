package com.urujlabs.trackermap.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.urujlabs.trackermap.core.insight.DeviceEvent
import com.urujlabs.trackermap.core.insight.DeviceEventKind
import com.urujlabs.trackermap.core.insight.PermissionGrant
import com.urujlabs.trackermap.core.model.Alert
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.AppInfo
import com.urujlabs.trackermap.core.model.AppVersion
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.core.rules.Rule
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.Totals
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/**
 * Everything is stored on the phone in one SQLite file, using the framework API (no extra libraries).
 * Writes come from the recorder thread in batches; reads come from the UI and the analyzer.
 */
class Db(context: Context) : SQLiteOpenHelper(context, "trackermap.db", null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE flows(
                id INTEGER PRIMARY KEY AUTOINCREMENT, uid INTEGER, pkg TEXT, start INTEGER, end_ INTEGER,
                host TEXT, ip TEXT, port INTEGER, proto INTEGER, cc TEXT, asn INTEGER, owner TEXT, company TEXT,
                category TEXT, tracker INTEGER, up INTEGER, down INTEGER, screen INTEGER, net INTEGER,
                blocked INTEGER, random INTEGER, stalker INTEGER, reason TEXT)""",
        )
        db.execSQL("CREATE INDEX flows_start ON flows(start)")
        db.execSQL("CREATE INDEX flows_pkg ON flows(pkg, start)")
        db.execSQL(
            """CREATE TABLE apps(
                pkg TEXT PRIMARY KEY, uid INTEGER, label TEXT, version_code INTEGER, version_name TEXT,
                first_install INTEGER, last_update INTEGER, system INTEGER, perms TEXT, hidden INTEGER,
                installer TEXT, cert TEXT, removed INTEGER DEFAULT 0)""",
        )
        db.execSQL("CREATE TABLE versions(pkg TEXT, version_code INTEGER, version_name TEXT, since INTEGER, PRIMARY KEY(pkg, version_code))")
        db.execSQL(
            """CREATE TABLE alerts(
                key TEXT PRIMARY KEY, kind TEXT, severity INTEGER, at INTEGER, pkg TEXT, title TEXT, body TEXT,
                actions TEXT, company TEXT, read INTEGER DEFAULT 0, dismissed INTEGER DEFAULT 0)""",
        )
        db.execSQL("CREATE INDEX alerts_at ON alerts(at)")
        db.execSQL(
            """CREATE TABLE rules(
                id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, value TEXT, name TEXT, when_ TEXT,
                for_app TEXT, allow INTEGER)""",
        )
        db.execSQL("CREATE TABLE contacts(pkg TEXT, domain TEXT, first_at INTEGER, owner TEXT, cc TEXT, tracker INTEGER, PRIMARY KEY(pkg, domain))")
        db.execSQL("CREATE INDEX contacts_at ON contacts(first_at)")
        db.execSQL("CREATE TABLE grants(pkg TEXT, perm TEXT, at INTEGER)")
        db.execSQL("CREATE TABLE budgets(pkg TEXT PRIMARY KEY, limit_bytes INTEGER)")
        db.execSQL("CREATE TABLE quarantine(pkg TEXT PRIMARY KEY, since INTEGER)")
        createDeviceEvents(db)
        createTotals(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createDeviceEvents(db)
        if (oldVersion < 3) relabelLocalNetwork(db)
        if (oldVersion < 4) createTotals(db)
    }

    /**
     * Rows saved before build 15 show multicast and broadcast (device discovery on the local network) as "Unknown".
     * Give them the same label new rows get, and drop their first-contact entries, which weren't new servers.
     */
    private fun relabelLocalNetwork(db: SQLiteDatabase) {
        val ips = db.rawQuery("SELECT DISTINCT ip FROM flows WHERE ip LIKE '2__.%' OR ip LIKE 'ff%' OR ip LIKE 'FF%'", null)
            .use { c -> c.list { it.getString(0) } }
            .filter { t -> com.urujlabs.trackermap.core.net.IpAddr.parse(t.orEmpty())?.let { com.urujlabs.trackermap.core.intel.LocalNet.isMulticast(it) || com.urujlabs.trackermap.core.intel.LocalNet.isBroadcast(it) } == true }
        for (ip in ips) {
            db.execSQL(
                "UPDATE flows SET owner = ?, category = ?, cc = NULL, company = NULL, asn = 0, tracker = 0 WHERE ip = ?",
                arrayOf(com.urujlabs.trackermap.core.intel.LocalNet.OWNER, com.urujlabs.trackermap.core.intel.LocalNet.CATEGORY, ip),
            )
            db.execSQL("DELETE FROM contacts WHERE domain = ?", arrayOf(ip))
        }
    }

    /**
     * What removed connections added up to, so week, year and all-time totals outlive them (see HistoryTotals).
     * An upgrade needs no copying: the connections still stored are their own record until [prune] moves them here.
     *  daily: one row per local day.  seen: each company and country reached, with the last day it was.
     */
    private fun createTotals(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS daily(day TEXT PRIMARY KEY, connections INTEGER, trackers INTEGER, blocked INTEGER, bytes INTEGER, mobile INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS seen(kind TEXT, value TEXT, last_day TEXT, PRIMARY KEY(kind, value))")
    }

    private fun createDeviceEvents(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS device_events(at INTEGER, kind TEXT)")
        db.execSQL("CREATE INDEX IF NOT EXISTS device_events_at ON device_events(at)")
    }

    // ---------------------------------------------------------------------------------------------
    // Screen on/off and monitoring on/off, for the Night view

    fun addDeviceEvent(e: DeviceEvent) {
        writableDatabase.insert("device_events", null, ContentValues().apply { put("at", e.atMs); put("kind", e.kind.name) })
    }

    fun deviceEvents(fromMs: Long, toMs: Long): List<DeviceEvent> = readableDatabase.query(
        "device_events", null, "at >= ? AND at < ?", arrayOf(fromMs.toString(), toMs.toString()), null, null, "at",
    ).use { c ->
        c.list { r -> runCatching { DeviceEvent(r.long("at"), DeviceEventKind.valueOf(r.str("kind")!!)) }.getOrNull() }.filterNotNull()
    }

    fun lastDeviceEvent(): DeviceEvent? =
        readableDatabase.query("device_events", null, null, null, null, null, "at DESC", "1").use { c ->
            c.list { r -> runCatching { DeviceEvent(r.long("at"), DeviceEventKind.valueOf(r.str("kind")!!)) }.getOrNull() }.firstOrNull()
        }

    // ---------------------------------------------------------------------------------------------
    // Flows

    /** Inserts new flows (id == 0) and updates the others; returns the row ids in the same order. */
    fun saveFlows(flows: List<Flow>, reasons: List<String?>): LongArray {
        val ids = LongArray(flows.size)
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((i, f) in flows.withIndex()) {
                val cv = ContentValues(24).apply {
                    put("uid", f.uid); put("pkg", f.packageName); put("start", f.startMs); put("end_", f.endMs)
                    put("host", f.host); put("ip", f.ip); put("port", f.port); put("proto", f.protocol)
                    put("cc", f.countryCode); put("asn", f.asn); put("owner", f.owner); put("company", f.companyId)
                    put("category", f.category); put("tracker", f.isTracker.int); put("up", f.bytesUp); put("down", f.bytesDown)
                    put("screen", f.screenOn.int); put("net", f.net.ordinal); put("blocked", f.blocked.int)
                    put("random", f.randomName.int); put("stalker", f.stalkerware.int); put("reason", reasons[i])
                }
                ids[i] = if (f.id == 0L) db.insert("flows", null, cv) else {
                    db.update("flows", cv, "id=?", arrayOf(f.id.toString())); f.id
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return ids
    }

    /**
     * How many connections there are of each "start|ip|port|pkg" in a time range, so a restore skips the ones already here.
     * A count, since an app can open two alike in the same millisecond and both belong in the totals.
     */
    fun flowKeys(fromMs: Long, toMs: Long): HashMap<String, Int> {
        val out = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT start, ip, port, pkg FROM flows WHERE start >= ? AND start <= ?",
            arrayOf(fromMs.toString(), toMs.toString()),
        ).use { c -> while (c.moveToNext()) out.merge(flowKey(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3)), 1, Int::plus) }
        return out
    }

    /** Hands every connection since [fromMs] to [each], newest first, without holding them all in memory. */
    fun eachFlow(fromMs: Long, each: (Flow) -> Unit) = eachFlow(fromMs, Long.MAX_VALUE, null, Int.MAX_VALUE, each)

    /**
     * Newest first, in pieces that each go on below the last row of the one before. Android reads a long result in pieces
     * too, but by counting rows from the top: a connection saved in between moved them all down, and some came twice.
     */
    private fun eachFlow(fromMs: Long, toMs: Long, pkg: String?, limit: Int, each: (Flow) -> Unit) {
        val where = "start >= ? AND start <= ? AND (start < ? OR id < ?)" + if (pkg != null) " AND pkg = ?" else ""
        var at = toMs - 1
        var id = Long.MAX_VALUE
        var left = limit
        while (left > 0) {
            val args = arrayListOf(fromMs.toString(), at.toString(), at.toString(), id.toString())
            if (pkg != null) args += pkg
            val piece = minOf(left, PIECE)
            val got = readableDatabase.query("flows", null, where, args.toTypedArray(), null, null, "start DESC, id DESC", piece.toString()).use { c -> c.list { it.flow() } }
            got.forEach(each)
            if (got.size < piece) return
            at = got.last().startMs; id = got.last().id; left -= got.size
        }
    }

    fun flows(fromMs: Long, toMs: Long = Long.MAX_VALUE, pkg: String? = null, limit: Int = 100_000): List<Flow> {
        val out = ArrayList<Flow>()
        eachFlow(fromMs, toMs, pkg, limit) { out += it }
        return out
    }

    fun recentFlows(limit: Int): List<Flow> =
        readableDatabase.query("flows", null, null, null, null, null, "start DESC", limit.toString()).use { c -> c.list { it.flow() } }

    /** Upload per app per local day, for the "normal pattern" check. Keys: pkg -> (dayIndex -> bytes). */
    fun dailyUpload(fromMs: Long, dayStartOffsetMs: Long): Map<String, Map<Long, Long>> {
        val out = HashMap<String, HashMap<Long, Long>>()
        readableDatabase.rawQuery(
            "SELECT pkg, (start + ?) / 86400000 AS d, SUM(up) FROM flows WHERE start >= ? AND pkg IS NOT NULL GROUP BY pkg, d",
            arrayOf(dayStartOffsetMs.toString(), fromMs.toString()),
        ).use { c -> while (c.moveToNext()) out.getOrPut(c.getString(0)) { HashMap() }[c.getLong(1)] = c.getLong(2) }
        return out
    }

    data class AppTotals(val pkg: String, val up: Long, val down: Long, val connections: Int, val trackers: Int, val companies: Int, val lastMs: Long, val blocked: Int)

    fun appTotals(fromMs: Long): List<AppTotals> = readableDatabase.rawQuery(
        """SELECT pkg, SUM(up), SUM(down), COUNT(*), SUM(tracker), COUNT(DISTINCT CASE WHEN category = 'local_network' THEN NULL ELSE owner END), MAX(start), SUM(blocked)
           FROM flows WHERE start >= ? AND pkg IS NOT NULL GROUP BY pkg""",
        arrayOf(fromMs.toString()),
    ).use { c -> c.list { AppTotals(it.getString(0), it.getLong(1), it.getLong(2), it.getInt(3), it.getInt(4), it.getInt(5), it.getLong(6), it.getInt(7)) } }

    data class SearchRow(val pkg: String?, val host: String?, val ip: String, val owner: String, val tracker: Boolean, val count: Int, val lastMs: Long)

    /** Servers and companies in the history whose name, owner or address contains [text]. */
    fun searchFlows(text: String, fromMs: Long, limit: Int = 80): List<SearchRow> {
        val like = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return readableDatabase.rawQuery(
            """SELECT pkg, host, ip, owner, MAX(tracker), COUNT(*), MAX(start) FROM flows
               WHERE start >= ? AND (host LIKE ? ESCAPE '\' OR owner LIKE ? ESCAPE '\' OR ip LIKE ? ESCAPE '\')
               GROUP BY pkg, IFNULL(host, ip) ORDER BY COUNT(*) DESC LIMIT ?""",
            arrayOf(fromMs.toString(), like, like, like, limit.toString()),
        ).use { c -> c.list { SearchRow(it.getString(0), it.getString(1), it.getString(2) ?: "", it.getString(3) ?: "", it.getInt(4) == 1, it.getInt(5), it.getLong(6)) } }
    }

    /** When the oldest connection still kept started, or null with no history. */
    fun firstFlowAt(): Long? = readableDatabase.rawQuery("SELECT MIN(start) FROM flows", null)
        .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    /** Bytes per [slotMs] slot for one app, for its sparkline. */
    fun appSparkline(pkg: String, fromMs: Long, slots: Int, slotMs: Long): LongArray {
        val out = LongArray(slots)
        readableDatabase.rawQuery(
            "SELECT (start - ?) / ? AS s, SUM(up + down) FROM flows WHERE pkg = ? AND start >= ? GROUP BY s",
            arrayOf(fromMs.toString(), slotMs.toString(), pkg, fromMs.toString()),
        ).use { c -> while (c.moveToNext()) { val s = c.getInt(0); if (s in 0 until slots) out[s] = c.getLong(1) } }
        return out
    }

    /**
     * Removes connections older than [olderThanMs]. What they add up to goes into the permanent daily rows in the same
     * transaction, so a crash or a kill halfway can neither lose a connection from the totals nor count it twice.
     */
    fun prune(olderThanMs: Long, zone: ZoneId = ZoneId.systemDefault()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val old = HistoryTotals.byDay(quarterTotals(0, olderThanMs), zone)
            if (old.isNotEmpty()) {
                val kept = keptTotals()
                for ((d, t) in old) putKept(d, (kept[d] ?: Totals()) + t)
                keepSeen(db, olderThanMs, zone)
            }
            db.delete("flows", "start < ?", arrayOf(olderThanMs.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        historyChanged()
        writableDatabase.delete("alerts", "at < ? AND dismissed = 1", arrayOf(olderThanMs.toString()))
        writableDatabase.delete("device_events", "at < ?", arrayOf(olderThanMs.toString()))
    }

    // ---------------------------------------------------------------------------------------------
    // Totals per day, beyond the connections still stored

    /** Goes up whenever stored history changes other than by new connections coming in: totals worked out earlier are out of date. */
    val historyVersion = AtomicInteger()
    private fun historyChanged() { historyVersion.incrementAndGet() }

    /** Sums of the stored connections that started in a time range, per quarter hour. Counts what Pulse counts. */
    fun quarterTotals(fromMs: Long, toMs: Long, only: String = "1"): Map<Long, Totals> = readableDatabase.rawQuery(
        """SELECT start / ${HistoryTotals.QUARTER_MS} AS q, COUNT(*), SUM(tracker), SUM(blocked), SUM(up + down),
           SUM(CASE WHEN net IN ${netsIn(NetType.entries.filter { it.isMobile })} THEN up + down ELSE 0 END)
           FROM flows WHERE start >= ? AND start < ? AND $COUNTED AND $only GROUP BY q""",
        arrayOf(fromMs.toString(), toMs.toString()),
    ).use { c -> c.list { it.getLong(0) to Totals(it.getLong(1), it.getLong(2), it.getLong(3), it.getLong(4), it.getLong(5)) }.toMap() }

    /** What connections that are no longer stored added up to, per day. */
    fun keptTotals(): Map<LocalDate, Totals> = readableDatabase.query("daily", null, null, null, null, null, null).use { c ->
        c.list { r ->
            runCatching { LocalDate.parse(r.str("day")) }.getOrNull()?.let {
                it to Totals(r.long("connections"), r.long("trackers"), r.long("blocked"), r.long("bytes"), r.long("mobile"))
            }
        }.filterNotNull().toMap()
    }

    private fun putKept(day: LocalDate, t: Totals) {
        if (t == Totals()) { writableDatabase.delete("daily", "day = ?", arrayOf(day.toString())); return }
        writableDatabase.insertWithOnConflict("daily", null, ContentValues().apply {
            put("day", day.toString()); put("connections", t.connections); put("trackers", t.trackers); put("blocked", t.blocked)
            put("bytes", t.bytes); put("mobile", t.mobileBytes)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Remembers the companies and countries of connections about to be removed, with the last day each was reached. */
    private fun keepSeen(db: SQLiteDatabase, olderThanMs: Long, zone: ZoneId) {
        for ((kind, column) in SEEN_COLUMNS) {
            val rows = db.rawQuery(
                "SELECT $column, MAX(start) FROM flows WHERE start < ? AND ${reached(kind)} GROUP BY $column", arrayOf(olderThanMs.toString()),
            ).use { c -> c.list { it.getString(0) to HistoryTotals.day(it.getLong(1), zone) } }
            for ((value, day) in rows) putSeen(kind, value, day)
        }
    }

    private fun putSeen(kind: String, value: String, day: LocalDate) {
        // Days are written year first, so comparing the text compares the dates.
        writableDatabase.execSQL("INSERT OR IGNORE INTO seen(kind, value, last_day) VALUES(?, ?, ?)", arrayOf(kind, value, day.toString()))
        writableDatabase.execSQL("UPDATE seen SET last_day = ? WHERE kind = ? AND value = ? AND last_day < ?", arrayOf(day.toString(), kind, value, day.toString()))
    }

    /** How many different companies ([SEEN_COMPANY]) or countries ([SEEN_COUNTRY]) were reached since [from], each counted once. */
    fun distinctSince(kind: String, from: LocalDate, zone: ZoneId): Int {
        val column = SEEN_COLUMNS.getValue(kind)
        val fromMs = from.atStartOfDay(zone).toInstant().toEpochMilli()
        return readableDatabase.rawQuery(
            """SELECT COUNT(*) FROM (SELECT $column AS v FROM flows WHERE start >= ? AND ${reached(kind)}
               UNION SELECT value AS v FROM seen WHERE kind = ? AND last_day >= ?)""",
            arrayOf(fromMs.toString(), kind, from.toString()),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    /** Every company or country reached, with the last day: for a backup file. */
    fun allSeen(kind: String, zone: ZoneId): Map<String, LocalDate> {
        val out = HashMap<String, LocalDate>()
        readableDatabase.rawQuery("SELECT value, last_day FROM seen WHERE kind = ?", arrayOf(kind)).use { c ->
            while (c.moveToNext()) runCatching { LocalDate.parse(c.getString(1)) }.getOrNull()?.let { out[c.getString(0)] = it }
        }
        val column = SEEN_COLUMNS.getValue(kind)
        readableDatabase.rawQuery("SELECT $column, MAX(start) FROM flows WHERE ${reached(kind)} GROUP BY $column", null).use { c ->
            while (c.moveToNext()) { val d = HistoryTotals.day(c.getLong(1), zone); out.merge(c.getString(0), d) { a, b -> maxOf(a, b) } }
        }
        return out
    }

    /**
     * Saves connections that an import brings back. Their day may already be in the permanent rows, from before they were
     * removed: those rows give up as much in the same transaction, so a restored day isn't counted twice.
     * One batch at a time, so that monitoring can go on saving new connections in between.
     */
    fun restoreFlows(flows: List<Flow>, zone: ZoneId, firstContacts: List<Contact> = emptyList()) {
        inTransaction {
            saveFlows(flows, List(flows.size) { RESTORED })
            for (c in firstContacts) addOldContact(c.pkg, c.domain, c.atMs, c.owner, c.cc, c.tracker)
            val kept = keptTotals()
            if (kept.isEmpty()) return@inTransaction
            val back = HashMap<LocalDate, Totals>()
            for (f in flows) if (!f.neverUsed) back.merge(HistoryTotals.day(f.startMs, zone), Totals.of(f), Totals::plus)
            for ((d, t) in back) kept[d]?.let { putKept(d, HistoryTotals.keptAfterImport(it, t)) }
        }
        historyChanged()
    }

    /** Reads several things as they were at one moment, with nothing removed or added in between. */
    fun <T> atOneMoment(read: () -> T): T = inTransaction(read)

    /**
     * Takes in the daily totals of a backup file. Reading the same file again, or one from this phone, changes nothing.
     * [ownUntilMs] is when this app itself saved the file, or null for a file from another app or phone, which can't have
     * counted the connections seen here (see HistoryTotals.keptAfterBackup).
     */
    fun mergeTotals(days: Map<LocalDate, Totals>, seen: Map<String, Map<String, LocalDate>>, zone: ZoneId, ownUntilMs: Long?) {
        inTransaction {
            val kept = keptTotals()
            val known = HistoryTotals.byDay(quarterTotals(0, Long.MAX_VALUE, "(reason = '$RESTORED'" + (if (ownUntilMs != null) " OR start <= $ownUntilMs" else "") + ")"), zone)
            for ((d, t) in days) putKept(d, HistoryTotals.keptAfterBackup(kept[d] ?: Totals(), known[d] ?: Totals(), t))
            for ((kind, values) in seen) if (kind in SEEN_COLUMNS) for ((v, d) in values) putSeen(kind, v, d)
        }
        historyChanged()
    }

    /** Adds what connections too old to store add up to. Once per day's worth: the same file again changes nothing. */
    fun mergeTooOld(flows: List<Flow>, zone: ZoneId) {
        if (flows.isEmpty()) return
        inTransaction {
            val kept = keptTotals()
            val counted = flows.filter { !it.neverUsed }
            for ((d, fs) in counted.groupBy { HistoryTotals.day(it.startMs, zone) }) {
                var t = Totals(); for (f in fs) t += Totals.of(f)
                putKept(d, (kept[d] ?: Totals()).atLeast(t))
            }
            for (f in counted) if (!f.blocked) {
                val d = HistoryTotals.day(f.startMs, zone)
                if (!f.isLocalNetwork) putSeen(SEEN_COMPANY, f.owner, d)
                f.countryCode?.let { putSeen(SEEN_COUNTRY, it, d) }
            }
        }
        historyChanged()
    }

    /** Totals of every day so far: the permanent rows plus what is stored. */
    fun allDays(zone: ZoneId): Map<LocalDate, Totals> =
        atOneMoment { HistoryTotals.merge(keptTotals(), HistoryTotals.byDay(quarterTotals(0, Long.MAX_VALUE), zone)) }

    private inline fun <T> inTransaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { return block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    // ---------------------------------------------------------------------------------------------
    // Apps, versions, permission grants

    fun saveApp(a: AppInfo) {
        val cv = ContentValues().apply {
            put("pkg", a.packageName); put("uid", a.uid); put("label", a.label); put("version_code", a.versionCode)
            put("version_name", a.versionName); put("first_install", a.firstInstallMs); put("last_update", a.lastUpdateMs)
            put("system", a.isSystem.int); put("perms", a.permissions.sorted().joinToString(",")); put("hidden", a.hiddenFromLauncher.int)
            put("installer", a.installer); put("cert", a.certSha1); put("removed", 0)
        }
        writableDatabase.insertWithOnConflict("apps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun storedApps(): Map<String, AppInfo> = readableDatabase.query("apps", null, "removed = 0", null, null, null, null).use { c ->
        c.list {
            AppInfo(
                it.int("uid"), it.str("pkg")!!, it.str("label") ?: "", it.long("version_code"), it.str("version_name") ?: "",
                it.long("first_install"), it.long("last_update"), it.int("system") == 1,
                it.str("perms")?.split(',')?.filter { p -> p.isNotEmpty() }?.toSet() ?: emptySet(),
                it.int("hidden") == 1, it.str("installer"), it.str("cert"),
            )
        }.associateBy { it.packageName }
    }

    fun markRemoved(pkg: String) {
        writableDatabase.update("apps", ContentValues().apply { put("removed", 1) }, "pkg = ?", arrayOf(pkg))
    }

    fun addVersion(v: AppVersion) {
        val cv = ContentValues().apply { put("pkg", v.packageName); put("version_code", v.versionCode); put("version_name", v.versionName); put("since", v.sinceMs) }
        writableDatabase.insertWithOnConflict("versions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun versions(pkg: String? = null, sinceMs: Long = 0): List<AppVersion> {
        val (where, args) = if (pkg == null) "since >= ?" to arrayOf(sinceMs.toString()) else "pkg = ?" to arrayOf(pkg)
        return readableDatabase.query("versions", null, where, args, null, null, "since").use { c ->
            c.list { AppVersion(it.str("pkg")!!, it.long("version_code"), it.str("version_name") ?: "", it.long("since")) }
        }
    }

    fun addGrant(g: PermissionGrant) {
        writableDatabase.insert("grants", null, ContentValues().apply { put("pkg", g.packageName); put("perm", g.permission); put("at", g.atMs) })
    }

    fun grants(sinceMs: Long): List<PermissionGrant> =
        readableDatabase.query("grants", null, "at >= ?", arrayOf(sinceMs.toString()), null, null, "at").use { c ->
            c.list { PermissionGrant(it.str("pkg")!!, it.str("perm")!!, it.long("at")) }
        }

    // ---------------------------------------------------------------------------------------------
    /**
     * Works out company, country and tracker status again for everything already saved, with the
     * offline data and rules of this version. Older versions saved a registry country for Google's and
     * Meta's addresses (Australia, Ireland), named one company two ways, and counted a maker's own
     * services as trackers; without this the history would keep showing that.
     * Runs in small batches so new connections can still be saved meanwhile.
     */
    fun retagHistory(intel: com.urujlabs.trackermap.core.intel.Intel) {
        val db = writableDatabase
        fun describe(pkg: String?, host: String?, ip: String?): Pair<com.urujlabs.trackermap.core.intel.Destination, Boolean> {
            val addr = ip?.takeIf { it.isNotEmpty() }?.let { com.urujlabs.trackermap.core.net.IpAddr.parse(it) }
            val d = intel.describe(host, addr)
            return d to com.urujlabs.trackermap.core.intel.FirstParty.isTracker(pkg, d)
        }
        var lastId = 0L
        // What each company was called before and is called now, to rename it in the permanent list too.
        val oldNames = HashMap<Long, String>()
        val renamed = HashMap<String, HashSet<String?>>()
        while (true) {
            oldNames.clear()
            val rows = db.query("flows", arrayOf("id", "pkg", "host", "ip", "owner"), "id>?", arrayOf(lastId.toString()), null, null, "id", "2000").use { c ->
                c.list { r -> r.str(4)?.let { oldNames[r.getLong(0)] = it }; Triple(r.getLong(0), r.str(1), r.str(2) to r.str(3)) }
            }
            if (rows.isEmpty()) break
            db.beginTransaction()
            try {
                for ((id, pkg, hostIp) in rows) {
                    val (d, tracker) = describe(pkg, hostIp.first, hostIp.second)
                    val cv = ContentValues(5).apply {
                        put("cc", d.countryCode); put("owner", d.owner); put("company", d.companyId)
                        put("category", d.category); put("tracker", tracker.int)
                    }
                    db.update("flows", cv, "id=?", arrayOf(id.toString()))
                    oldNames[id]?.let { renamed.getOrPut(it) { HashSet() } += d.owner }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            lastId = rows.last().first
        }
        inTransaction {
            for ((old, now) in renamed) {
                // Only when every connection agrees: a name that now means two companies says nothing about older ones.
                val new = now.singleOrNull() ?: continue
                if (new == old) continue
                val last = db.rawQuery("SELECT last_day FROM seen WHERE kind = ? AND value = ?", arrayOf(SEEN_COMPANY, old)).use { if (it.moveToFirst()) it.getString(0) else null } ?: continue
                runCatching { LocalDate.parse(last) }.getOrNull()?.let { putSeen(SEEN_COMPANY, new, it) }
                db.delete("seen", "kind = ? AND value = ?", arrayOf(SEEN_COMPANY, old))
            }
        }
        historyChanged()
        val contacts = db.query("contacts", arrayOf("pkg", "domain"), null, null, null, null, null).use { c ->
            c.list { it.getString(0) to it.getString(1) }
        }
        db.beginTransaction()
        try {
            for ((pkg, domain) in contacts) {
                val isIp = com.urujlabs.trackermap.core.net.IpAddr.parse(domain) != null
                val (d, tracker) = describe(pkg, if (isIp) null else domain, if (isIp) domain else null)
                val cv = ContentValues(3).apply { put("owner", d.owner); put("cc", d.countryCode); put("tracker", tracker.int) }
                db.update("contacts", cv, "pkg=? AND domain=?", arrayOf(pkg, domain))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)

    // First contacts

    /** Adds an (app, domain) pair seen in restored history, or moves its first-seen time earlier. */
    fun addOldContact(pkg: String, domain: String, atMs: Long, owner: String, cc: String?, tracker: Boolean) {
        if (!addContact(pkg, domain, atMs, owner, cc, tracker)) {
            writableDatabase.execSQL(
                "UPDATE contacts SET first_at = ? WHERE pkg = ? AND domain = ? AND first_at > ?",
                arrayOf<Any>(atMs, pkg, domain, atMs),
            )
        }
    }

    /** Records an (app, domain) pair; returns true if it was never seen before. */
    fun addContact(pkg: String, domain: String, atMs: Long, owner: String, cc: String?, tracker: Boolean): Boolean {
        val cv = ContentValues().apply {
            put("pkg", pkg); put("domain", domain); put("first_at", atMs); put("owner", owner); put("cc", cc); put("tracker", tracker.int)
        }
        return writableDatabase.insertWithOnConflict("contacts", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    data class Contact(val pkg: String, val domain: String, val atMs: Long, val owner: String, val cc: String?, val tracker: Boolean)

    fun contacts(sinceMs: Long, limit: Int = 500): List<Contact> =
        readableDatabase.query("contacts", null, "first_at >= ?", arrayOf(sinceMs.toString()), null, null, "first_at DESC", limit.toString())
            .use { c -> c.list { Contact(it.str("pkg")!!, it.str("domain")!!, it.long("first_at"), it.str("owner") ?: "", it.str("cc"), it.int("tracker") == 1) } }

    /** When each app first went online while we were watching: the start of its baseline. */
    fun firstContactByApp(): Map<String, Long> = readableDatabase.rawQuery("SELECT pkg, MIN(first_at) FROM contacts GROUP BY pkg", null)
        .use { c -> c.list { it.getString(0) to it.getLong(1) }.toMap() }

    /** Apps we saw change version (we knew an older version first), with the time of the newest change. */
    fun versionChanges(sinceMs: Long): Map<String, Long> = readableDatabase.rawQuery(
        """SELECT v.pkg, MAX(v.since) FROM versions v WHERE v.since >= ?
           AND EXISTS (SELECT 1 FROM versions o WHERE o.pkg = v.pkg AND o.since < v.since) GROUP BY v.pkg""",
        arrayOf(sinceMs.toString()),
    ).use { c -> c.list { it.getString(0) to it.getLong(1) }.toMap() }

    fun hasContacts(pkg: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM contacts WHERE pkg = ? LIMIT 1", arrayOf(pkg)).use { it.moveToFirst() }

    // ---------------------------------------------------------------------------------------------
    // Alerts

    /** Saves an alert unless one with the same key exists; returns true when it is new. */
    fun addAlert(a: Alert): Boolean {
        val cv = ContentValues().apply {
            put("key", a.key); put("kind", a.kind.name); put("severity", a.severity.ordinal); put("at", a.atMs)
            put("pkg", a.packageName); put("title", a.title); put("body", a.body)
            put("actions", a.actions.joinToString(",") { it.name }); put("company", a.companyId)
        }
        return writableDatabase.insertWithOnConflict("alerts", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun alerts(limit: Int = 200, includeDismissed: Boolean = false, onlyDismissed: Boolean = false): List<Alert> =
        readableDatabase.query(
            "alerts", null, when { onlyDismissed -> "dismissed = 1"; includeDismissed -> null; else -> "dismissed = 0" },
            null, null, null, "at DESC", limit.toString(),
        )
            .use { c ->
                c.list {
                    Alert(
                        it.str("key")!!, runCatching { AlertKind.valueOf(it.str("kind")!!) }.getOrDefault(AlertKind.FIRST_CONTACT),
                        Severity.entries[it.int("severity").coerceIn(0, Severity.entries.size - 1)], it.long("at"), it.str("pkg"),
                        it.str("title") ?: "", it.str("body") ?: "",
                        it.str("actions")?.split(',')?.mapNotNull { n -> runCatching { AlertAction.valueOf(n) }.getOrNull() } ?: emptyList(),
                        it.str("company"),
                    )
                }
            }

    fun dismissAlert(key: String) {
        writableDatabase.update("alerts", ContentValues().apply { put("dismissed", 1) }, "key = ?", arrayOf(key))
    }

    fun restoreAlert(key: String) {
        writableDatabase.update("alerts", ContentValues().apply { put("dismissed", 0) }, "key = ?", arrayOf(key))
    }

    fun markAlertsRead() {
        writableDatabase.update("alerts", ContentValues().apply { put("read", 1) }, "read = 0", null)
    }

    fun unreadAlerts(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM alerts WHERE read = 0 AND dismissed = 0", null)
        .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    // ---------------------------------------------------------------------------------------------
    // Rules, budgets, quarantine

    fun rules(): List<Rule> = readableDatabase.query("rules", null, null, null, null, null, "id").use { c ->
        c.list {
            val v = it.str("value") ?: ""
            val target = when (it.str("kind")) {
                "app" -> Target.App(v)
                "company" -> Target.Company(v, it.str("name") ?: v)
                "category" -> Target.Category(v)
                "domain" -> Target.Domain(v)
                else -> Target.AllTrackers
            }
            Rule(it.long("id"), target, runCatching { When.valueOf(it.str("when_")!!) }.getOrDefault(When.ALWAYS), it.str("for_app"), it.int("allow") == 1)
        }
    }

    fun addRule(target: Target, whenever: When, forApp: String? = null, allow: Boolean = false): Long {
        val (kind, value, name) = when (target) {
            is Target.App -> Triple("app", target.packageName, target.packageName)
            is Target.Company -> Triple("company", target.companyId, target.name)
            is Target.Category -> Triple("category", target.category, target.category)
            is Target.Domain -> Triple("domain", target.domain, target.domain)
            Target.AllTrackers -> Triple("all_trackers", "", "All trackers")
        }
        // Replace an existing identical rule instead of stacking duplicates.
        writableDatabase.delete(
            "rules", "kind = ? AND value = ? AND IFNULL(for_app, '') = ? AND when_ = ?",
            arrayOf(kind, value, forApp ?: "", whenever.name),
        )
        return writableDatabase.insert("rules", null, ContentValues().apply {
            put("kind", kind); put("value", value); put("name", name); put("when_", whenever.name)
            put("for_app", forApp); put("allow", allow.int)
        })
    }

    fun deleteRule(id: Long) { writableDatabase.delete("rules", "id = ?", arrayOf(id.toString())) }

    fun budgets(): Map<String, Long> = readableDatabase.query("budgets", null, null, null, null, null, null)
        .use { c -> c.list { it.str("pkg")!! to it.long("limit_bytes") }.toMap() }

    fun setBudget(pkg: String, limitBytes: Long?) {
        if (limitBytes == null || limitBytes <= 0) writableDatabase.delete("budgets", "pkg = ?", arrayOf(pkg))
        else writableDatabase.insertWithOnConflict("budgets", null, ContentValues().apply { put("pkg", pkg); put("limit_bytes", limitBytes) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun netsIn(nets: Collection<NetType>) = nets.joinToString(",", "(", ")") { it.ordinal.toString() }.ifEmpty { "(-1)" }

    /**
     * Mobile-data bytes per app since [fromMs] for the per-app daily limits, in SQL so it stays cheap
     * with big histories. Free 5G (an unlimited-5G plan) is left out; roaming counts.
     */
    fun mobileBytesByApp(fromMs: Long, count5g: Boolean = true): Map<String, Long> {
        val nets = NetType.entries.filter { it.isMobile && (count5g || it != NetType.MOBILE_5G) }
        return readableDatabase.rawQuery(
            "SELECT pkg, SUM(up + down) FROM flows WHERE start >= ? AND net IN ${netsIn(nets)} AND pkg IS NOT NULL GROUP BY pkg",
            arrayOf(fromMs.toString()),
        ).use { c -> c.list { it.getString(0) to it.getLong(1) }.toMap() }
    }

    /** All bytes on the given networks between two times: the month so far for a monthly plan. */
    fun bytesOn(nets: Collection<NetType>, fromMs: Long, toMs: Long): Long = readableDatabase.rawQuery(
        "SELECT COALESCE(SUM(up + down), 0) FROM flows WHERE start >= ? AND start < ? AND net IN ${netsIn(nets)}",
        arrayOf(fromMs.toString(), toMs.toString()),
    ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    fun quarantined(): Set<String> = readableDatabase.query("quarantine", null, null, null, null, null, null)
        .use { c -> c.list { it.str("pkg")!! }.toSet() }

    fun setQuarantine(pkg: String, on: Boolean, atMs: Long) {
        if (on) writableDatabase.insertWithOnConflict("quarantine", null, ContentValues().apply { put("pkg", pkg); put("since", atMs) }, SQLiteDatabase.CONFLICT_IGNORE)
        else writableDatabase.delete("quarantine", "pkg = ?", arrayOf(pkg))
    }

    /** Deletes all connection history, its totals and alerts. Rules and settings stay. */
    fun clearHistory() {
        val db = writableDatabase
        db.delete("flows", null, null); db.delete("alerts", null, null); db.delete("contacts", null, null); db.delete("grants", null, null)
        db.delete("daily", null, null); db.delete("seen", null, null)
        historyChanged()
    }

    // ---------------------------------------------------------------------------------------------

    private fun Cursor.flow() = Flow(
        long("id"), int("uid"), str("pkg"), long("start"), long("end_"), str("host"), str("ip") ?: "", int("port"), int("proto"),
        str("cc"), int("asn"), str("owner") ?: "", str("company"), str("category"), int("tracker") == 1, long("up"), long("down"),
        int("screen") == 1, NetType.entries[int("net").coerceIn(0, NetType.entries.size - 1)], int("blocked") == 1,
        int("random") == 1, int("stalker") == 1,
    )

    companion object {
        const val VERSION = 4
        /** Rows read at once: few enough for one of Android's own pieces, which hold 2 MB. */
        private const val PIECE = 2_000
        /** In a connection's reason column: an import brought it here. */
        const val RESTORED = "restored"
        const val SEEN_COMPANY = "company"
        const val SEEN_COUNTRY = "country"
        private val SEEN_COLUMNS = mapOf(SEEN_COMPANY to "owner", SEEN_COUNTRY to "cc")

        /**
         * The connections Pulse counts. Left out are ones that never gave a name or sent a byte: the slower half of an
         * app trying IPv6 and IPv4 at once, which it drops without using. Same test as Flow.neverUsed.
         */
        const val COUNTED = "NOT (host IS NULL AND up = 0 AND blocked = 0)"

        /** Connections that got through to a company or country, as Pulse counts those: not blocked, not the local network. */
        private fun reached(kind: String) =
            if (kind == SEEN_COMPANY) "$COUNTED AND blocked = 0 AND owner IS NOT NULL AND IFNULL(category, '') <> '${com.urujlabs.trackermap.core.intel.LocalNet.CATEGORY}'"
            else "$COUNTED AND blocked = 0 AND cc IS NOT NULL"

        fun flowKey(start: Long, ip: String?, port: Int, pkg: String?) = "$start|${ip.orEmpty()}|$port|${pkg.orEmpty()}"
    }
}

private val Boolean.int get() = if (this) 1 else 0
private fun Cursor.str(col: String): String? = getColumnIndex(col).let { if (it < 0 || isNull(it)) null else getString(it) }
private fun Cursor.long(col: String): Long = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0L else getLong(it) }
private fun Cursor.int(col: String): Int = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0 else getInt(it) }
private inline fun <T> Cursor.list(map: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += map(this)
    return out
}
