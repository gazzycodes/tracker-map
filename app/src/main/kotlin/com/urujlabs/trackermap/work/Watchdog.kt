package com.urujlabs.trackermap.work

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import com.urujlabs.trackermap.TrackerMapApp
import com.urujlabs.trackermap.vpn.TrackerVpnService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Brings monitoring back when Android (or a phone maker's battery saver) killed it while it was meant to be on.
 * Runs every 15 minutes, and shortly after the service dies or the app is swiped away. It never turns monitoring
 * on if the person turned it off: that clears "wanted".
 */
class WatchdogJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Watchdog.check(this, params.extras.getString("from") ?: "job")
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        const val PERIODIC_ID = 4202
        const val SOON_ID = 4203
        const val SILENCE_ID = 4205

        fun schedule(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(PERIODIC_ID) != null) return
            runCatching {
                js.schedule(
                    JobInfo.Builder(PERIODIC_ID, ComponentName(context, WatchdogJob::class.java))
                        .setPeriodic(15 * 60_000L)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        /**
         * Pushed back every minute while monitoring runs, so it only fires if monitoring went quiet:
         * when Android kills the whole app with no warning and doesn't restart it, this brings it back
         * within a few minutes instead of waiting for the 15-minute check.
         */
        fun armAfterSilence(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            runCatching {
                js.schedule(
                    JobInfo.Builder(SILENCE_ID, ComponentName(context, WatchdogJob::class.java))
                        .setMinimumLatency(3 * 60_000L)
                        .setOverrideDeadline(5 * 60_000L)
                        .setExtras(android.os.PersistableBundle().apply { putString("from", "after silence") })
                        .build(),
                )
            }
        }

        fun disarmAfterSilence(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            runCatching { js.cancel(SILENCE_ID) }
        }

        /** A one-off check a few seconds from now, e.g. right after the service died. */
        fun runSoon(context: Context, delayMs: Long = 5_000) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            runCatching {
                js.schedule(
                    JobInfo.Builder(SOON_ID, ComponentName(context, WatchdogJob::class.java))
                        .setMinimumLatency(delayMs)
                        .setOverrideDeadline(delayMs + 60_000)
                        .build(),
                )
            }
        }
    }
}

object Watchdog {
    /** Restarts monitoring if it is wanted and not running. Returns true if it is running (or now starting). */
    fun check(context: Context, from: String = "check"): Boolean {
        val graph = TrackerMapApp.graph
        if (!graph.settings.now.vpnWanted) { Recovery.noteCheck(context, from, "off by choice"); return false }
        if (TrackerVpnService.isRunning()) { Recovery.noteCheck(context, from, "on"); return true }
        // The VPN permission was taken away: only the app can ask again, when it's opened.
        if (VpnService.prepare(context) != null) { Recovery.noteCheck(context, from, "no VPN permission"); return false }
        val started = try {
            TrackerVpnService.start(context)
        } catch (e: Exception) {
            // Android 12+ refuses to start a foreground service from the background unless the app may run
            // without battery limits (or Android's own always-on VPN starts it).
            Log.w("TrackerMap", "watchdog couldn't restart monitoring", e)
            false
        }
        Recovery.noteCheck(context, from, if (started) "restarted" else "restart refused")
        if (!started) {
            val at = Recovery.lastStop(context)?.let { Recovery.describeTime(it.atMs) }
            graph.notifier.postStopped(
                if (at != null) "Monitoring stopped at $at" else "Monitoring stopped",
                "Android stopped Tracker Map in the background, probably to save battery. Tap to turn it back on. " +
                    "To stop this happening, let it run without battery limits (Settings in the app).",
            )
        }
        return started
    }
}

/** Remembers when monitoring last stopped without the person turning it off, and when it came back. */
object Recovery {
    enum class Cause { ANDROID, RESTART }

    data class Stop(val atMs: Long, val backMs: Long?, val cause: Cause)

    private fun prefs(c: Context) = c.getSharedPreferences("vpn_alive", Context.MODE_PRIVATE)

    /** Called when an unexpected stop is found (at start-up, or when the service is destroyed by Android). */
    fun noteStop(c: Context, atMs: Long) {
        val bootMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val cause = if (atMs < bootMs) Cause.RESTART else Cause.ANDROID
        prefs(c).edit().putLong("stop_at", atMs).remove("back_at").putString("stop_cause", cause.name).apply()
    }

    /** Called whenever monitoring starts: closes an open stop. */
    fun noteBack(c: Context, atMs: Long) {
        val p = prefs(c)
        if (p.getLong("stop_at", 0L) > 0L && p.getLong("back_at", 0L) == 0L) p.edit().putLong("back_at", atMs).apply()
    }

    fun lastStop(c: Context): Stop? {
        val p = prefs(c)
        val at = p.getLong("stop_at", 0L).takeIf { it > 0 } ?: return null
        val cause = runCatching { Cause.valueOf(p.getString("stop_cause", null) ?: "") }.getOrDefault(Cause.ANDROID)
        return Stop(at, p.getLong("back_at", 0L).takeIf { it > 0 }, cause)
    }

    /** Keeps the last few restart checks, so Settings can say whether any ran while monitoring was off. */
    fun noteCheck(c: Context, from: String, result: String) {
        val now = System.currentTimeMillis()
        val p = prefs(c)
        val times = (p.getString("checks", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }.takeLast(47) + now
        p.edit().putString("checks", times.joinToString(",")).putLong("check_at", now)
            .putString("check_result", "$from: $result").apply()
        android.util.Log.i("TrackerMap", "restart check from $from: $result")
    }

    /** The last restart check: where it came from and what it found. */
    fun lastCheck(c: Context): String? = prefs(c).getString("check_result", null)

    fun checksBetween(c: Context, fromMs: Long, toMs: Long): Int =
        (prefs(c).getString("checks", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }.count { it in fromMs..toMs }

    /** Android's own always-on VPN setting, as last seen while monitoring was running. */
    fun noteAlwaysOn(c: Context, on: Boolean) {
        val p = prefs(c)
        if (!p.contains("always_on") || p.getBoolean("always_on", false) != on) p.edit().putBoolean("always_on", on).apply()
    }

    fun lastAlwaysOn(c: Context): Boolean? = prefs(c).takeIf { it.contains("always_on") }?.getBoolean("always_on", false)

    /** "3:02 AM", or "Dec 14, 3:02 AM" when it wasn't today. */
    fun describeTime(ms: Long, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val time = t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
        return if (t.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) time
        else t.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())) + ", " + time
    }

    /** One sentence for Settings, or null if monitoring has never been stopped by Android. */
    fun summary(c: Context): String? {
        val s = lastStop(c) ?: return null
        val who = if (s.cause == Cause.RESTART) "Monitoring paused when the phone restarted" else "Android last stopped monitoring"
        val back = s.backMs?.let { " It was back on at ${describeTime(it)}." } ?: " It isn't back on yet."
        val sb = StringBuilder("$who at ${describeTime(s.atMs)}.$back")
        if (s.cause == Cause.ANDROID) {
            // Android's own reason, if it ended the app around then.
            val end = s.backMs ?: System.currentTimeMillis()
            ExitReasons.last(c)?.takeIf { it.atMs in (s.atMs - 3 * 60_000)..end }?.let { e ->
                sb.append(" Why: ").append(ExitReasons.plain(e)).append('.')
                if (e.detail.isNotBlank()) sb.append(" (Android: ").append(e.detail.take(60)).append(')')
            }
            // Only worth saying for a long gap: checks run every 15 minutes, so none in a long gap means the phone held them back.
            if (end - s.atMs > 20 * 60_000) {
                val checks = checksBetween(c, s.atMs + 60_000, end - 1)
                sb.append(if (checks == 0) " No restart check could run while it was off, so the phone held the app back." else " Restart checks while it was off: $checks.")
            }
        }
        return sb.toString()
    }
}
