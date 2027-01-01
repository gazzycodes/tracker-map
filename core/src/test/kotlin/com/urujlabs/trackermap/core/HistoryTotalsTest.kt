package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.Period
import com.urujlabs.trackermap.core.insight.Totals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

class HistoryTotalsTest {
    private val kolkata = ZoneId.of("Asia/Kolkata")
    private fun ms(z: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, z).toInstant().toEpochMilli()
    private fun quarters(vararg at: Long) = at.toList().groupBy { it / HistoryTotals.QUARTER_MS }.mapValues { Totals(connections = it.value.size.toLong()) }
    private fun c(n: Long) = Totals(n, n / 2, n / 4, n * 100, n * 10)

    @Test fun midnightSplitsDaysInHalfHourAndQuarterHourZones() {
        for (z in listOf("Asia/Kolkata", "Asia/Kathmandu", "Australia/Eucla", "UTC", "America/New_York", "Pacific/Apia").map(ZoneId::of)) {
            val days = HistoryTotals.byDay(quarters(ms(z, 2026, 12, 21, 23, 59), ms(z, 2026, 12, 22, 0, 0), ms(z, 2026, 12, 22, 0, 1)), z)
            assertEquals("$z", 1L, days[LocalDate.of(2026, 12, 21)]?.connections)
            assertEquals("$z", 2L, days[LocalDate.of(2026, 12, 22)]?.connections)
        }
    }

    @Test fun clockChangeDaysStillEndAtMidnight() {
        val ny = ZoneId.of("America/New_York")
        // 1 Nov 2026 has 25 hours there, 8 March 2026 has 23.
        for (d in listOf(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 3, 8))) {
            val start = d.atStartOfDay(ny).toInstant().toEpochMilli()
            val end = d.plusDays(1).atStartOfDay(ny).toInstant().toEpochMilli()
            val days = HistoryTotals.byDay(quarters(start, end - 1, end), ny)
            assertEquals(2L, days[d]?.connections)
            assertEquals(1L, days[d.plusDays(1)]?.connections)
        }
    }

    @Test fun changingTimeZoneMovesDaysButLosesNothing() {
        val at = (0 until 500).map { ms(kolkata, 2026, 12, 1, 0, 0) + it * 1_234_567L }.toLongArray()
        for (z in listOf("Asia/Kolkata", "America/Los_Angeles", "Pacific/Kiritimati").map(ZoneId::of))
            assertEquals(500L, HistoryTotals.byDay(quarters(*at), z).values.sumOf { it.connections })
    }

    @Test fun importingTheSameHistoryAnyWayAnyNumberOfTimesNeverDoubles() {
        // A day that was 100 on the old phone: 60 already removed from its list, 40 still in it.
        val full = c(100); val still = c(40)
        // New phone, backup first, then the connections file, then both again.
        var kept = HistoryTotals.keptAfterBackup(Totals(), Totals(), full)
        assertEquals(full, kept)
        kept = HistoryTotals.keptAfterImport(kept, still)
        assertEquals(full, kept + still)
        kept = HistoryTotals.keptAfterBackup(kept, still, full)
        kept = HistoryTotals.keptAfterImport(kept, Totals()) // every row is already here, so none comes back
        assertEquals(full, kept + still)
        // The other order.
        var k2 = HistoryTotals.keptAfterImport(Totals(), still)
        assertEquals(Totals(), k2)
        k2 = HistoryTotals.keptAfterBackup(k2, still, full)
        assertEquals(full, k2 + still)
    }

    @Test fun aSmallerBackupNeverShrinksWhatIsHere() {
        val kept = HistoryTotals.keptAfterBackup(c(10), c(90), c(50))
        assertEquals(c(10), kept)
    }

    @Test fun pruningInSmallStepsKeepsTheTotal() {
        // The same steps the database takes: some connections move from the list to the kept rows, a few at a time.
        val rnd = Random(3)
        val at = List(5_000) { ms(kolkata, 2026, 9, 1, 0, 0) + rnd.nextLong(120L * 86_400_000L) }.sorted()
        val whole = HistoryTotals.byDay(quarters(*at.toLongArray()), kolkata)
        var kept: Map<LocalDate, Totals> = emptyMap(); var list = at
        var cut = at.first()
        while (cut < at.last()) {
            cut += 6 * 3_600_000L
            val (old, rest) = list.partition { it < cut }
            kept = HistoryTotals.merge(kept, HistoryTotals.byDay(quarters(*old.toLongArray()), kolkata)); list = rest
            if (rnd.nextInt(40) == 0) assertEquals(whole, HistoryTotals.merge(kept, HistoryTotals.byDay(quarters(*list.toLongArray()), kolkata)))
        }
        assertEquals(whole, HistoryTotals.merge(kept, HistoryTotals.byDay(quarters(*list.toLongArray()), kolkata)))
    }

    private val today: LocalDate = LocalDate.of(2026, 12, 22)
    private fun daily(from: LocalDate, n: Long = 10): Map<LocalDate, Totals> = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.associateWith { c(n) }

    @Test fun weekOnANewPhoneShowsSevenPlacesAndSaysItIsPartial() {
        val v = HistoryTotals.view(Period.WEEK, today, daily(today.minusDays(2)))
        assertEquals(7, v.bars.size)
        assertEquals(listOf(false, false, false, false, true, true, true), v.bars.map { it.recorded })
        assertEquals(30L, v.totals.connections)
        assertEquals(today.minusDays(2), v.from)
        assertTrue(v.partial)
        assertEquals("Tue", v.bars.last().label)
    }

    @Test fun fullPeriodsAreNotPartialAndBarsAddUpToTheTotal() {
        val days = daily(LocalDate.of(2024, 5, 9))
        for (p in listOf(Period.WEEK, Period.MONTH, Period.YEAR, Period.ALL)) {
            val v = HistoryTotals.view(p, today, days)
            assertFalse("$p", v.partial)
            assertEquals("$p", v.totals, v.bars.fold(Totals()) { a, b -> a + b.totals })
            assertTrue("$p has ${v.bars.size} bars", v.bars.size in 7..36)
            assertEquals("$p", today, v.bars.last().to)
            // No gaps and no overlaps.
            for ((a, b) in v.bars.zipWithNext()) assertEquals(a.to.plusDays(1), b.from)
            assertTrue("$p labels ${v.bars.map { it.label }}", v.bars.count { it.label.isNotEmpty() } in 2..12 && v.bars.last().label.isNotEmpty())
        }
        assertEquals(LocalDate.of(2026, 1, 1), HistoryTotals.view(Period.YEAR, today, days).from)
    }

    @Test fun everyAgeOfHistoryAddsUp() {
        for (age in 0L..1500L step 7) {
            val v = HistoryTotals.view(Period.ALL, today, daily(today.minusDays(age)))
            assertEquals(age + 1, v.totals.connections / 10)
            assertEquals(v.totals, v.bars.fold(Totals()) { a, b -> a + b.totals })
            assertTrue("age $age: ${v.bars.size}", v.bars.size <= 37)
        }
    }

    @Test fun nothingRecordedAndWrongClocks() {
        val none = HistoryTotals.view(Period.ALL, today, emptyMap())
        assertEquals(null, none.firstDay); assertTrue(none.partial); assertEquals(Totals(), none.totals)
        assertEquals(1, none.bars.size); assertFalse(none.bars[0].recorded)
        val odd = daily(today) + mapOf(LocalDate.of(1970, 1, 1) to c(5), today.plusYears(3) to c(7))
        val v = HistoryTotals.view(Period.ALL, today, odd)
        assertEquals(today, v.firstDay)
        assertEquals(10L, v.totals.connections)
    }

    @Test fun onTheDayOfAMoveBothAppsCount() {
        // The old app saw 100 until noon. This one has seen 30 since, before the files came in.
        val old = c(100); val own = c(30)
        // The backup first: none of this app's own connections are in it, so they aren't compared with it.
        var kept = HistoryTotals.keptAfterBackup(Totals(), Totals(), old)
        assertEquals(c(130), kept + own)
        // Then the connections, which give the kept row back as much, and the backup once more.
        kept = HistoryTotals.keptAfterImport(kept, old)
        assertEquals(c(130), kept + old + own)
        kept = HistoryTotals.keptAfterBackup(kept, old, old)
        assertEquals(c(130), kept + old + own)
    }

    @Test fun missingFindsOnlyDaysThatFallShort() {
        val d = LocalDate.of(2026, 12, 20)
        val file = mapOf(d to c(10), d.plusDays(1) to c(20), d.plusDays(2) to c(30))
        assertEquals(emptyList<LocalDate>(), HistoryTotals.missing(file, file.mapValues { it.value + c(4) }))
        assertEquals(listOf(d.plusDays(1), d.plusDays(2)), HistoryTotals.missing(file, mapOf(d to c(10), d.plusDays(1) to c(20).copy(bytes = 1))))
    }
}
