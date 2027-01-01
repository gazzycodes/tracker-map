package com.urujlabs.trackermap.data

import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.Totals
import java.time.LocalDate
import java.time.ZoneId

/**
 * Totals for every day so far. Days before today are added up once and remembered, since only today still changes, so
 * switching between week, month and year is quick even with a big history.
 */
class History(private val db: Db) {
    private class Past(val today: LocalDate, val zone: ZoneId, val version: Int, val atMs: Long, val days: Map<LocalDate, Totals>)

    private var past: Past? = null

    @Synchronized
    fun days(nowMs: Long, zone: ZoneId): Map<LocalDate, Totals> {
        val today = HistoryTotals.day(nowMs, zone)
        val todayMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val version = db.historyVersion.get()
        val p = past?.takeIf {
            // A connection that started before midnight can still be running after it, so yesterday settles a little later.
            it.today == today && it.zone == zone && it.version == version && nowMs - it.atMs in 0..REUSE_MS
        } ?: Past(today, zone, version, nowMs, db.atOneMoment { HistoryTotals.merge(db.keptTotals(), HistoryTotals.byDay(db.quarterTotals(0, todayMs), zone)) })
            .also { past = it }
        return HistoryTotals.merge(p.days, HistoryTotals.byDay(db.quarterTotals(todayMs, Long.MAX_VALUE), zone))
    }

    private companion object { const val REUSE_MS = 10 * 60_000L }
}
