package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.insight.Coverage
import com.urujlabs.trackermap.core.insight.DeviceEvent
import com.urujlabs.trackermap.core.insight.DeviceEventKind.SCREEN_OFF
import com.urujlabs.trackermap.core.insight.DeviceEventKind.SCREEN_ON
import com.urujlabs.trackermap.core.insight.DeviceEventKind.WATCH_START
import com.urujlabs.trackermap.core.insight.DeviceEventKind.WATCH_STOP
import com.urujlabs.trackermap.core.insight.NightTimeline
import com.urujlabs.trackermap.core.insight.Sleep
import com.urujlabs.trackermap.core.insight.Span
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SleepTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val morning = LocalDate.of(2026, 12, 13)
    private fun at(day: LocalDate, h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val eve = morning.minusDays(1)
    private val window get() = Sleep.nightWindow(morning, zone)

    @Test fun findsTheNightAcrossMidnightAndIgnoresAGlanceAtTheClock() {
        val ev = listOf(
            DeviceEvent(at(eve, 20), WATCH_START),
            DeviceEvent(at(eve, 21), SCREEN_OFF), DeviceEvent(at(eve, 21, 30), SCREEN_ON), // a short evening break
            DeviceEvent(at(eve, 23, 40), SCREEN_OFF),
            DeviceEvent(at(morning, 3, 10), SCREEN_ON), DeviceEvent(at(morning, 3, 12), SCREEN_OFF), // checked the time
            DeviceEvent(at(morning, 7, 5), SCREEN_ON),
        )
        assertEquals(Span(at(eve, 23, 40), at(morning, 7, 5)), Sleep.find(ev, window))
        assertEquals(Coverage.FULL, Sleep.coverage(ev, Span(at(eve, 23, 40), at(morning, 7, 5))))
    }

    @Test fun noNightWhenMonitoringWasOffOrTheScreenStayedOn() {
        assertNull(Sleep.find(emptyList(), window))
        val awake = listOf(DeviceEvent(at(eve, 20), WATCH_START), DeviceEvent(at(eve, 23), SCREEN_OFF), DeviceEvent(at(eve, 23, 50), SCREEN_ON))
        assertNull(Sleep.find(awake, window))
        // Screen went off, but monitoring stopped soon after: we don't know when they woke.
        val stopped = listOf(DeviceEvent(at(eve, 20), WATCH_START), DeviceEvent(at(eve, 23), SCREEN_OFF), DeviceEvent(at(eve, 23, 30), WATCH_STOP))
        assertNull(Sleep.find(stopped, window))
        assertEquals(Coverage.PARTIAL, Sleep.coverage(stopped, Span(at(eve, 23), at(morning, 6))))
        assertEquals(Coverage.NONE, Sleep.coverage(emptyList(), Span(at(eve, 23), at(morning, 6))))
    }

    @Test fun stillAsleepCountsUpToNow() {
        val ev = listOf(DeviceEvent(at(eve, 18, 30), WATCH_START), DeviceEvent(at(morning, 0, 15), SCREEN_OFF))
        val now = at(morning, 4)
        assertEquals(Span(at(morning, 0, 15), now), Sleep.find(ev, Span(window.startMs, now)))
    }

    @Test fun fixedQuietHoursCanCrossMidnight() {
        assertEquals(Span(at(morning, 1), at(morning, 5)), Sleep.fixedWindow(morning, zone, 1, 5))
        assertEquals(Span(at(eve, 23), at(morning, 6)), Sleep.fixedWindow(morning, zone, 23, 6))
    }

    @Test fun nightReportUsesTheSleepNotFixedHours() {
        fun f(ms: Long, screenOn: Boolean, up: Long) = Flow(0, 1, "a.b", ms, ms + 1000, "x.com", "1.1.1.1", 443, 6, "US", 1, "X", null, null,
            false, up, 0, screenOn, NetType.WIFI, false)
        val sleep = Span(at(eve, 23, 40), at(morning, 7, 5))
        val flows = listOf(f(at(eve, 23, 50), false, 100), f(at(morning, 6, 30), false, 200), f(at(morning, 8), false, 999), f(at(eve, 22), true, 5))
        val r = NightTimeline.build(flows, window, sleep, zone)
        assertEquals(300L, r.quietHourApps.single().bytesUp)
        assertEquals(23, r.quietFrom); assertEquals(7, r.quietTo)
        assertEquals(5L, r.hours[22].screenOnBytes)
    }
}
