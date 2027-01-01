package com.urujlabs.trackermap.core.util

import com.urujlabs.trackermap.core.model.NetType

/**
 * Reads the connections file that "Export CSV" writes, so history can be brought back after a reinstall
 * or a move to a new phone. Pure Kotlin, so it can be tested without a phone.
 */
object HistoryCsv {
    const val HEADER = "time_ms,app,package,destination,ip,port,owner,country,tracker,category,bytes_up,bytes_down,screen_on,network,blocked"

    data class Row(
        val startMs: Long,
        val packageName: String?,
        val host: String?,
        val ip: String,
        val port: Int,
        val owner: String,
        val countryCode: String?,
        val isTracker: Boolean,
        val category: String?,
        val bytesUp: Long,
        val bytesDown: Long,
        val screenOn: Boolean,
        val net: NetType,
        val blocked: Boolean,
    )

    /** True when [firstLine] is the header of a Tracker Map connections file (any column order). */
    fun looksLike(firstLine: String?): Boolean {
        val cols = firstLine?.let { split(it.removePrefix("﻿")) } ?: return false
        return REQUIRED.all { it in cols }
    }

    /** Column positions from the header line, or null when this isn't our file. */
    fun columns(headerLine: String): Map<String, Int>? {
        val cols = split(headerLine.removePrefix("﻿").trimEnd('\r')) ?: return null
        if (!REQUIRED.all { it in cols }) return null
        return cols.withIndex().associate { (i, c) -> c.trim() to i }
    }

    /** One data line to a row; null when the line is damaged, so one bad line doesn't stop the rest. */
    fun parse(line: String, cols: Map<String, Int>): Row? {
        val f = split(line.trimEnd('\r')) ?: return null
        // A line cut short (the file didn't finish copying) would otherwise come in with zeros where its data was.
        if (f.size != cols.size) return null
        fun s(name: String): String? = cols[name]?.let { f.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }
        fun b(name: String) = s(name).equals("true", ignoreCase = true) || s(name) == "1"
        fun l(name: String) = s(name)?.toLongOrNull() ?: 0L
        val start = s("time_ms")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val ip = s("ip").orEmpty()
        val host = s("destination")
        if (ip.isEmpty() && host == null) return null
        return Row(
            startMs = start,
            packageName = s("package"),
            host = host,
            ip = ip,
            port = s("port")?.toIntOrNull()?.takeIf { it in 0..65535 } ?: 0,
            owner = s("owner") ?: "Unknown",
            countryCode = s("country")?.uppercase()?.takeIf { it.length == 2 },
            isTracker = b("tracker"),
            category = s("category"),
            bytesUp = l("bytes_up").coerceAtLeast(0),
            bytesDown = l("bytes_down").coerceAtLeast(0),
            screenOn = b("screen_on"),
            net = s("network")?.let { n -> NetType.entries.firstOrNull { it.name == n } } ?: NetType.OTHER,
            blocked = b("blocked"),
        )
    }

    /**
     * The rows of a file, one text each. A name with a line break inside its quotes takes up two lines or more; they are
     * put back together. A quote that never closes is damage, so after a few lines the first one is given back alone and
     * reading goes on with the next, instead of swallowing the rest of the file.
     */
    fun records(lines: Sequence<String>): Sequence<String> = sequence {
        val waiting = ArrayDeque<String>()
        val from = lines.iterator()
        fun next(): String? = waiting.removeFirstOrNull() ?: if (from.hasNext()) from.next() else null
        while (true) {
            val first = next() ?: break
            if (!openQuote(first)) { yield(first); continue }
            val taken = ArrayList<String>()
            var whole = first
            while (openQuote(whole) && taken.size < MAX_JOINED) { val more = next() ?: break; taken += more; whole += "\n" + more }
            // A row that is put together from two starts is two damaged rows, not one.
            if (!openQuote(whole) && taken.none { STARTS_ROW.containsMatchIn(it) }) yield(whole)
            else { yield(first); for (t in taken.asReversed()) waiting.addFirst(t) }
        }
    }

    /**
     * [rows], in the order of the file, without the ones build 17 and older wrote twice.
     *
     * Those read the history in pieces of a few thousand rows, newest first. When monitoring saved new connections in
     * between, the next piece started that many rows too early, and the last few of the piece before came again. In a file
     * that only ever goes back in time that shows as a step forward, to a row seen just before, followed by the same rows.
     *
     * A single row written twice looks like two connections alike in everything. That is how it is read when data went
     * over it, as two real ones with the same bytes to the last are far rarer; without data (two blocked at once, say) both stay.
     */
    fun withoutRepeats(rows: List<Row>): List<Row> {
        val out = ArrayList<Row>(rows.size)
        var i = 0
        while (i < rows.size) {
            val r = rows[i]
            val last = out.lastOrNull()
            val again = when {
                last == null || r.startMs < last.startMs -> 0
                r.startMs == last.startMs -> if (r == last && r.bytesUp + r.bytesDown > 0) 1 else 0
                // A step forward: does the piece just before come again from here?
                else -> (2..minOf(out.size, MAX_REPEAT)).asSequence().takeWhile { out[out.size - it].startMs <= r.startMs }.firstOrNull { repeats(out, rows, i, it) } ?: 0
            }
            if (again > 0) { i += again; continue }
            out += r
            i++
        }
        return out
    }

    /** Whether the [k] rows from [at] on are the last [k] of [out] again. A connection still open can have moved more data since. */
    private fun repeats(out: List<Row>, rows: List<Row>, at: Int, k: Int): Boolean {
        if (at + k > rows.size) return false
        for (j in 0 until k) {
            val a = out[out.size - k + j]; val b = rows[at + j]
            if (a.startMs != b.startMs || a.port != b.port || a.ip != b.ip || a.packageName != b.packageName) return false
        }
        return true
    }

    private const val MAX_REPEAT = 2_000
    private const val MAX_JOINED = 4
    private val STARTS_ROW = Regex("^\\d{12,14},")
    /** An odd number of quote marks: a quoted name goes on in the next line. */
    private fun openQuote(line: String) = line.count { it == '"' } % 2 == 1

    /** Splits one CSV line, with "quoted, fields" and "" for a quote inside. Null if a quote is left open. */
    fun split(line: String): List<String>? {
        val out = ArrayList<String>(16)
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') { cur.append('"'); i++ } else quoted = false
                } else cur.append(c)
            } else when (c) {
                '"' -> quoted = true
                ',' -> { out += cur.toString(); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        if (quoted) return null
        out += cur.toString()
        return out
    }

    private val REQUIRED = listOf("time_ms", "package", "destination", "ip", "port", "owner")
}
