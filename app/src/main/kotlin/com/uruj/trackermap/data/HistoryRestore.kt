package com.uruj.trackermap.data

import android.content.pm.PackageManager
import com.uruj.trackermap.core.intel.Domains
import com.uruj.trackermap.core.intel.Intel
import com.uruj.trackermap.core.model.Flow
import com.uruj.trackermap.core.net.IpAddr
import com.uruj.trackermap.core.util.HistoryCsv
import java.io.BufferedReader

/**
 * Puts back the history from a file made by Export CSV, for example after moving to a new app ID or phone.
 * Rows that are already here are skipped, so restoring the same file twice adds nothing.
 */
object HistoryRestore {
    data class Result(val added: Int, val skipped: Int, val damaged: Int, val tooOld: Int, val fromMs: Long, val toMs: Long)

    /** [reader] is positioned after the header line, whose columns are [cols]. */
    fun restore(
        reader: BufferedReader,
        cols: Map<String, Int>,
        db: Db,
        intel: Intel,
        pm: PackageManager,
        keepFromMs: Long,
        nowMs: Long,
    ): Result = db.importingHistory(java.time.ZoneId.systemDefault()) { read(reader, cols, db, intel, pm, keepFromMs, nowMs) }

    private fun read(
        reader: BufferedReader,
        cols: Map<String, Int>,
        db: Db,
        intel: Intel,
        pm: PackageManager,
        keepFromMs: Long,
        nowMs: Long,
    ): Result {
        val rows = ArrayList<HistoryCsv.Row>()
        var damaged = 0
        var tooOld = 0
        reader.lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            val r = HistoryCsv.parse(line, cols)
            when {
                r == null -> damaged++
                r.startMs < keepFromMs || r.startMs > nowMs + 60_000 -> tooOld++
                else -> rows += r
            }
        }
        if (rows.isEmpty()) return Result(0, 0, damaged, tooOld, 0, 0)
        val from = rows.minOf { it.startMs }
        val to = rows.maxOf { it.startMs }
        val have = db.flowKeys(from, to)
        val uids = HashMap<String, Int>()
        fun uid(pkg: String?): Int = if (pkg == null) -1 else uids.getOrPut(pkg) {
            runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)
        }
        var added = 0
        var skipped = 0
        val batch = ArrayList<Flow>(1000)
        val seenContacts = HashSet<String>()
        fun flush() {
            if (batch.isEmpty()) return
            db.saveFlows(batch, List(batch.size) { "restored" })
            batch.clear()
        }
        // Oldest first, so each app's first contact with a domain gets the earliest time.
        for (r in rows.sortedBy { it.startMs }) {
            val key = Db.flowKey(r.startMs, r.ip, r.port, r.packageName)
            if (!have.add(key)) { skipped++; continue }
            val d = intel.describe(r.host, IpAddr.parse(r.ip))
            val flow = com.uruj.trackermap.core.intel.LocalNet.label(Flow(
                id = 0, uid = uid(r.packageName), packageName = r.packageName, startMs = r.startMs, endMs = r.startMs,
                host = r.host, ip = r.ip, port = r.port, protocol = if (r.port == 443 || r.port == 80) 6 else 0,
                // Keep what the app showed at the time; fill in what the file doesn't carry from the offline data.
                countryCode = r.countryCode ?: d.countryCode, asn = d.asn, owner = r.owner, companyId = d.companyId,
                category = r.category ?: d.category, isTracker = r.isTracker, bytesUp = r.bytesUp, bytesDown = r.bytesDown,
                screenOn = r.screenOn, net = r.net, blocked = r.blocked, randomName = d.randomName, stalkerware = d.stalkerware != null,
            ))
            batch += flow
            added++
            val pkg = r.packageName
            if (pkg != null && !flow.isLocalNetwork) {
                val domain = r.host?.let(Domains::registrable) ?: r.ip
                if (seenContacts.add("$pkg|$domain")) {
                    runCatching { db.addOldContact(pkg, domain, r.startMs, r.owner, r.countryCode, r.isTracker) }
                }
            }
            if (batch.size >= 1000) flush()
        }
        flush()
        return Result(added, skipped, damaged, tooOld, from, to)
    }
}
