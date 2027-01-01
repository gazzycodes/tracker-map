package com.urujlabs.trackermap.core.insight

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

/** Things the phone did that the Night view needs: screen on/off, and when monitoring started and stopped. */
enum class DeviceEventKind { SCREEN_ON, SCREEN_OFF, WATCH_START, WATCH_STOP }

data class DeviceEvent(val atMs: Long, val kind: DeviceEventKind)

/** A stretch of time in milliseconds, [startMs, endMs). */
data class Span(val startMs: Long, val endMs: Long) {
    val length get() = endMs - startMs
    fun overlap(o: Span) = maxOf(0L, minOf(endMs, o.endMs) - maxOf(startMs, o.startMs))
}

enum class Coverage { FULL, PARTIAL, NONE }

object Sleep {
    /**
     * The longest time the screen stayed off inside [window]: that's when the person slept. A glance at the
     * phone shorter than [blipMs] (checking the time) doesn't end the night. Null if no stretch is at least
     * [minMs] long, or the screen state isn't known because monitoring wasn't running.
     */
    fun find(events: List<DeviceEvent>, window: Span, minMs: Long = 2 * HOUR, blipMs: Long = 10 * MIN): Span? {
        val offs = offSpans(events, window)
        if (offs.isEmpty()) return null
        val merged = ArrayList<Span>()
        for (s in offs) {
            val last = merged.lastOrNull()
            if (last != null && s.startMs - last.endMs < blipMs) merged[merged.size - 1] = Span(last.startMs, s.endMs)
            else merged += s
        }
        return merged.filter { it.length >= minMs }.maxByOrNull { it.length }
    }

    /** Screen-off stretches clipped to [window]. The screen state is only known while monitoring runs. */
    fun offSpans(events: List<DeviceEvent>, window: Span): List<Span> {
        val out = ArrayList<Span>()
        var watching = false
        var offSince: Long? = null
        fun close(at: Long) {
            val s = offSince ?: return
            offSince = null
            val a = maxOf(s, window.startMs); val b = minOf(at, window.endMs)
            if (b > a) out += Span(a, b)
        }
        for (e in events.sortedBy { it.atMs }) {
            if (e.atMs >= window.endMs) break
            when (e.kind) {
                DeviceEventKind.WATCH_START -> watching = true
                DeviceEventKind.WATCH_STOP -> { close(e.atMs); watching = false }
                DeviceEventKind.SCREEN_OFF -> if (watching && offSince == null) offSince = e.atMs
                DeviceEventKind.SCREEN_ON -> close(e.atMs)
            }
        }
        close(window.endMs)
        return out
    }

    /** How much of [span] monitoring was running for. */
    fun coverage(events: List<DeviceEvent>, span: Span): Coverage {
        if (span.length <= 0) return Coverage.NONE
        var watching = false
        var since = 0L
        var covered = 0L
        for (e in events.sortedBy { it.atMs }) {
            if (e.atMs >= span.endMs) break
            when (e.kind) {
                DeviceEventKind.WATCH_START -> if (!watching) { watching = true; since = e.atMs }
                DeviceEventKind.WATCH_STOP -> if (watching) { covered += Span(since, e.atMs).overlap(span); watching = false }
                else -> Unit
            }
        }
        if (watching) covered += Span(since, span.endMs).overlap(span)
        val share = covered.toDouble() / span.length
        return when {
            share >= 0.95 -> Coverage.FULL
            share > 0.0 -> Coverage.PARTIAL
            else -> Coverage.NONE
        }
    }

    /**
     * Fixed quiet hours for the night that ends on the morning of [morning]: [fromHour] to [toHour] local time.
     * Hours may cross midnight (23 to 6 starts the evening before).
     */
    fun fixedWindow(morning: LocalDate, zone: ZoneId, fromHour: Int, toHour: Int): Span {
        val end = morning.atTime(toHour.coerceIn(0, 23), 0).atZone(zone).toInstant().toEpochMilli()
        val startDay = if (fromHour < toHour) morning else morning.minusDays(1)
        val start = startDay.atTime(fromHour.coerceIn(0, 23), 0).atZone(zone).toInstant().toEpochMilli()
        return Span(start, end)
    }

    /** Where to look for the night that ends on [morning]: 6 PM the evening before to noon. */
    fun nightWindow(morning: LocalDate, zone: ZoneId): Span = Span(
        morning.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli(),
        morning.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
    )

    /** Local hour as a fraction (11:30 PM is 23.5), for drawing the night on a 24-hour dial. */
    fun hourOfDay(ms: Long, zone: ZoneId): Float {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        return t.hour + t.minute / 60f
    }
}
