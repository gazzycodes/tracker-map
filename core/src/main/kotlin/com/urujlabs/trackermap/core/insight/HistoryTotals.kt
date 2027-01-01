package com.urujlabs.trackermap.core.insight

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What connections added up to over some stretch of time. Counted the way Pulse counts today. */
data class Totals(
    val connections: Long = 0,
    /** Connections to trackers, blocked ones included. */
    val trackers: Long = 0,
    val blocked: Long = 0,
    /** All data, sent and received, on any network. */
    val bytes: Long = 0,
    /** The part of [bytes] on mobile data, 5G and roaming included. */
    val mobileBytes: Long = 0,
) {
    val isEmpty get() = connections == 0L && bytes == 0L

    operator fun plus(o: Totals) = Totals(connections + o.connections, trackers + o.trackers, blocked + o.blocked, bytes + o.bytes, mobileBytes + o.mobileBytes)

    /** Each figure less [o]'s, never below zero. */
    operator fun minus(o: Totals) = Totals(
        (connections - o.connections).coerceAtLeast(0), (trackers - o.trackers).coerceAtLeast(0), (blocked - o.blocked).coerceAtLeast(0),
        (bytes - o.bytes).coerceAtLeast(0), (mobileBytes - o.mobileBytes).coerceAtLeast(0),
    )

    /** The larger of each figure. */
    fun atLeast(o: Totals) = Totals(
        maxOf(connections, o.connections), maxOf(trackers, o.trackers), maxOf(blocked, o.blocked), maxOf(bytes, o.bytes), maxOf(mobileBytes, o.mobileBytes),
    )

    companion object {
        fun of(f: com.urujlabs.trackermap.core.model.Flow) =
            Totals(1, if (f.isTracker) 1 else 0, if (f.blocked) 1 else 0, f.bytes, if (f.net.isMobile) f.bytes else 0)
    }
}

/** The stretches of time Pulse can add up. All of them end today. */
enum class Period(val label: String) { TODAY("Today"), WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All time") }

/** One bar of the chart: a day, or a run of days when there are too many to draw one by one. */
data class PeriodBar(
    val from: LocalDate,
    val to: LocalDate,
    /** Short text under the bar; blank where a label would crowd its neighbours. */
    val label: String,
    val totals: Totals,
    /** False for days before the first recorded one, which are unknown rather than zero. */
    val recorded: Boolean,
)

data class PeriodView(
    val period: Period,
    /** First and last day the totals cover: never before the first recorded day. */
    val from: LocalDate,
    val to: LocalDate,
    val totals: Totals,
    val bars: List<PeriodBar>,
    /** The first day with anything recorded, or null with no history at all. */
    val firstDay: LocalDate?,
    /** The period asked for starts before anything was recorded, so the totals cover less than its name says. */
    val partial: Boolean,
)

/**
 * Totals per local day, and the weeks, months and years made from them.
 *
 * Connections are kept for a limited time (see Entitlements.historyDays). When old ones are removed, what they added up
 * to moves into a small permanent row for their day ("kept" below). A day's total is always
 *
 *     what the kept row says  +  what the connections still stored add up to
 *
 * and a connection is in exactly one of the two, so nothing is counted twice or lost.
 */
object HistoryTotals {
    /** Every time zone in use is a whole number of quarter hours from UTC, so a quarter hour never straddles two local days. */
    const val QUARTER_MS = 15 * 60_000L

    /** A phone whose clock was wrong for a while would otherwise claim history since 1970. */
    val EARLIEST: LocalDate = LocalDate.of(2020, 1, 1)

    fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** Adds quarter-hour sums (keyed by start time / [QUARTER_MS]) up into local days. */
    fun byDay(quarters: Map<Long, Totals>, zone: ZoneId): Map<LocalDate, Totals> {
        val out = HashMap<LocalDate, Totals>()
        for ((q, t) in quarters) out.merge(day(q * QUARTER_MS, zone), t, Totals::plus)
        return out
    }

    fun merge(a: Map<LocalDate, Totals>, b: Map<LocalDate, Totals>): Map<LocalDate, Totals> {
        val out = HashMap(a)
        for ((d, t) in b) out.merge(d, t, Totals::plus)
        return out
    }

    /**
     * The kept row for a day after an import put [back] connections. They were already in the total, so the row gives up
     * that much; what is left is only what no stored connection shows.
     */
    fun keptAfterImport(kept: Totals, back: Totals): Totals = kept - back

    /**
     * The kept row for a day after reading [file]'s total for it from a backup. The same history can reach a phone more
     * than once (the same file twice, or a backup and a connections file), so the larger figure wins instead of the sum.
     *
     * [known] is what the stored connections that the file could also have counted add up to: ones an import brought here,
     * and in this app's own backup those from before it was saved. Connections this app saw itself and the file can't know
     * about stay out of the comparison, so on the day of a move both halves count: the old app's morning and this one's evening.
     */
    fun keptAfterBackup(kept: Totals, known: Totals, file: Totals): Totals = (kept + known).atLeast(file) - known

    /** Days on which [have] falls short of [file] in any figure, for checking an import. */
    fun missing(file: Map<LocalDate, Totals>, have: Map<LocalDate, Totals>): List<LocalDate> =
        file.filter { (d, t) -> val h = have[d] ?: Totals(); h.atLeast(t) != h }.keys.sorted()

    /** First day of [period] when it ends on [today]: 7 days, 30 days, or 12 calendar months with this one included. */
    fun start(period: Period, today: LocalDate, firstDay: LocalDate?): LocalDate = when (period) {
        Period.TODAY -> today
        Period.WEEK -> today.minusDays(6)
        Period.MONTH -> today.minusDays(29)
        Period.YEAR -> today.withDayOfMonth(1).minusMonths(11)
        Period.ALL -> firstDay ?: today
    }

    fun view(period: Period, today: LocalDate, days: Map<LocalDate, Totals>, locale: Locale = Locale.ENGLISH): PeriodView {
        // Days after today come from a clock that was once set ahead; they aren't part of "until today".
        val known = days.filter { (d, t) -> !t.isEmpty && !d.isBefore(EARLIEST) && !d.isAfter(today) }
        val first = known.keys.minOrNull()
        val asked = start(period, today, first)
        val from = if (first != null && first.isAfter(asked)) first else asked
        var sum = Totals()
        for ((d, t) in known) if (!d.isBefore(from)) sum += t
        return PeriodView(
            period, from, today, sum, bars(period, asked, from, today, first, known, locale), first,
            partial = first == null || first.isAfter(asked),
        )
    }

    private fun bars(period: Period, asked: LocalDate, from: LocalDate, today: LocalDate, first: LocalDate?, days: Map<LocalDate, Totals>, locale: Locale): List<PeriodBar> {
        if (period == Period.TODAY) return emptyList()
        // Week and Month always show their 7 or 30 places. Longer periods start at the first recorded day, so a
        // new phone's year isn't one bar and eleven gaps.
        val start = if (period == Period.WEEK || period == Period.MONTH) asked else from
        val span = ChronoUnit.DAYS.between(start, today) + 1
        val runs = ArrayList<Pair<LocalDate, LocalDate>>()
        fun fill(next: (LocalDate) -> LocalDate) {
            var d = start
            while (!d.isAfter(today)) {
                val n = next(d)
                runs += d to minOf(n.minusDays(1), today)
                d = n
            }
        }
        val months = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), today.withDayOfMonth(1)) + 1
        when {
            span <= 31 -> fill { it.plusDays(1) }
            // Weeks end today, so the last bar is always a full week and only the first can be short.
            span <= 26 * 7 -> { val lead = (span % 7).toInt().let { if (it == 0) 7 else it }; fill { if (it == start) it.plusDays(lead.toLong()) else it.plusDays(7) } }
            months <= 36 -> fill { it.withDayOfMonth(1).plusMonths(1) }
            else -> fill { it.withDayOfYear(1).plusYears(1) }
        }
        val every = ((runs.size + 5) / 6).coerceAtLeast(1)
        val labels = runs.mapIndexed { i, (a, b) ->
            val wanted = runs.size <= 7 || (runs.size - 1 - i) % every == 0
            when {
                !wanted -> ""
                span <= 31 && runs.size <= 7 -> a.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                span <= 26 * 7 -> "${a.dayOfMonth} ${a.month.getDisplayName(TextStyle.SHORT, locale)}"
                months <= 36 -> b.month.getDisplayName(TextStyle.SHORT, locale)
                else -> a.year.toString()
            }
        }
        return runs.mapIndexed { i, (a, b) ->
            var t = Totals()
            var d = a
            while (!d.isAfter(b)) { days[d]?.let { t += it }; d = d.plusDays(1) }
            PeriodBar(a, b, labels[i], t, recorded = first != null && !b.isBefore(first))
        }
    }
}
