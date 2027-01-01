package com.urujlabs.trackermap.data

import android.content.pm.PackageManager
import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.Totals
import com.urujlabs.trackermap.core.intel.Domains
import com.urujlabs.trackermap.core.intel.Intel
import com.urujlabs.trackermap.core.intel.LocalNet
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.util.HistoryCsv
import java.io.BufferedReader
import java.time.LocalDate
import java.time.ZoneId

/**
 * Puts back the history from a file made by Export CSV, for example after moving to a new app ID or phone.
 * Rows that are already here are skipped, so restoring the same file twice adds nothing, and one that was stopped
 * halfway can simply be read again.
 */
object HistoryRestore {
    data class Result(
        val added: Int,
        /** Already here. */
        val skipped: Int,
        /** Lines that can't be read, such as one cut short. */
        val damaged: Int,
        /** Older than single connections are kept: they went into their day's totals instead. */
        val tooOld: Int,
        val fromMs: Long,
        val toMs: Long,
        /** What the file adds up to per day, to check afterwards that it all arrived. */
        val days: Map<LocalDate, Totals> = emptyMap(),
        /** Left out because their time is still to come. */
        val future: Int = 0,
        val stopped: Boolean = false,
        /** Connections in the file as it came, and how many of those it held twice. */
        val inFile: Int = 0,
        val twice: Int = 0,
    ) {
        val rows get() = added + skipped + tooOld
    }

    /**
     * [reader] is positioned after the header line, whose columns are [cols]. [progress] hears how many of how many
     * connections are done, with a total of 0 while the file is still being read, and stops the restore by answering false.
     */
    fun restore(
        reader: BufferedReader,
        cols: Map<String, Int>,
        db: Db,
        intel: Intel,
        pm: PackageManager,
        keepFromMs: Long,
        nowMs: Long,
        progress: (done: Int, total: Int) -> Boolean = { _, _ -> true },
    ): Result {
        val zone = ZoneId.systemDefault()
        var rows = ArrayList<HistoryCsv.Row>()
        var damaged = 0
        var future = 0
        // The same few hundred names come back in every row: keep one copy of each, which a big file needs to fit in memory.
        val names = HashMap<String, String>()
        fun one(s: String): String = names.getOrPut(s) { s }
        var n = 0
        for (line in HistoryCsv.records(reader.lineSequence())) {
            if (line.isBlank()) continue
            val r = HistoryCsv.parse(line, cols)
            when {
                r == null -> damaged++
                r.startMs > nowMs + 60_000 -> future++
                else -> rows += r.copy(packageName = r.packageName?.let(::one), host = r.host?.let(::one), ip = one(r.ip), owner = one(r.owner), category = r.category?.let(::one), countryCode = r.countryCode?.let(::one))
            }
            if (++n % 2_000 == 0 && !progress(0, 0)) return Result(0, 0, damaged, 0, 0, 0, future = future, stopped = true)
        }
        if (rows.isEmpty()) return Result(0, 0, damaged, 0, 0, 0, future = future)
        val inFile = rows.size
        rows = ArrayList(HistoryCsv.withoutRepeats(rows))
        // Oldest first, so each app's first contact with a domain gets the earliest time.
        rows.sortBy { it.startMs }
        val from = rows.first().startMs
        val to = rows.last().startMs
        val have = db.flowKeys(maxOf(from, keepFromMs), to)
        val uids = HashMap<String, Int>()
        fun uid(pkg: String?): Int = if (pkg == null) -1 else uids.getOrPut(pkg) {
            runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)
        }
        val days = HashMap<LocalDate, Totals>()
        val old = ArrayList<Flow>()
        var added = 0
        var skipped = 0
        var done = 0
        var stopped = false
        val batch = ArrayList<Flow>(BATCH)
        val contacts = ArrayList<Db.Contact>()
        val seenContacts = HashSet<String>()
        fun flush() {
            if (batch.isEmpty()) return
            db.restoreFlows(batch, zone, contacts)
            added += batch.size
            batch.clear(); contacts.clear()
        }
        for (r in rows) {
            if (done++ % 500 == 0 && !progress(done - 1, rows.size)) { stopped = true; break }
            val d = intel.describe(r.host, IpAddr.parse(r.ip))
            val flow = LocalNet.label(Flow(
                id = 0, uid = uid(r.packageName), packageName = r.packageName, startMs = r.startMs, endMs = r.startMs,
                host = r.host, ip = r.ip, port = r.port, protocol = if (r.port == 443 || r.port == 80) 6 else 0,
                // Keep what the app showed at the time; fill in what the file doesn't carry from the offline data.
                countryCode = r.countryCode ?: d.countryCode, asn = d.asn, owner = r.owner, companyId = d.companyId,
                category = r.category ?: d.category, isTracker = r.isTracker, bytesUp = r.bytesUp, bytesDown = r.bytesDown,
                screenOn = r.screenOn, net = r.net, blocked = r.blocked, randomName = d.randomName, stalkerware = d.stalkerware != null,
            ))
            if (!flow.neverUsed) days.merge(HistoryTotals.day(flow.startMs, zone), Totals.of(flow), Totals::plus)
            if (r.startMs < keepFromMs) { old += flow; continue }
            val key = Db.flowKey(r.startMs, r.ip, r.port, r.packageName)
            val here = have[key] ?: 0
            if (here > 0) { have[key] = here - 1; skipped++; continue }
            batch += flow
            val pkg = r.packageName
            if (pkg != null && !flow.isLocalNetwork) {
                val domain = r.host?.let(Domains::registrable) ?: r.ip
                if (seenContacts.add("$pkg|$domain")) contacts += Db.Contact(pkg, domain, r.startMs, r.owner, flow.countryCode, r.isTracker)
            }
            if (batch.size >= BATCH) flush()
        }
        flush()
        if (!stopped) { db.mergeTooOld(old, zone); progress(rows.size, rows.size) }
        return Result(added, skipped, damaged, old.size, from, to, days, future, stopped, inFile, inFile - rows.size)
    }

    private const val BATCH = 1_000
}
