package com.uruj.trackermap.core.util

import com.uruj.trackermap.core.model.NetType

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
