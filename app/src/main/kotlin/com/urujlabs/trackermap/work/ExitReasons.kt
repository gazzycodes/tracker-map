package com.urujlabs.trackermap.work

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.ApplicationExitInfo
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Android 11+ keeps a short record of why each of an app's processes ended. Reading it at every start tells the
 * person (and us) whether the phone closed Tracker Map like a Force stop, for memory, for battery, or a crash.
 */
object ExitReasons {
    data class Exit(val atMs: Long, val reason: Int, val detail: String)

    private fun prefs(c: Context) = c.getSharedPreferences("vpn_alive", Context.MODE_PRIVATE)

    /** Notes the newest end of the app's main process that wasn't seen before. Call when the process starts. */
    fun record(c: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = c.getSystemService(ActivityManager::class.java) ?: return
            val seen = prefs(c).getLong("exit_seen", 0L)
            val newest = am.getHistoricalProcessExitReasons(c.packageName, 0, 10)
                .filter { it.processName == c.packageName && it.timestamp > seen }
                .maxByOrNull { it.timestamp } ?: return
            val detail = (newest.description ?: "").take(120)
            prefs(c).edit()
                .putLong("exit_seen", newest.timestamp)
                .putLong("exit_at", newest.timestamp)
                .putInt("exit_reason", newest.reason)
                .putString("exit_detail", detail)
                .apply()
            Log.i("TrackerMap", "exit reason ${newest.reason} at ${newest.timestamp}: $detail")
        }
    }

    fun last(c: Context): Exit? {
        val p = prefs(c)
        val at = p.getLong("exit_at", 0L).takeIf { it > 0 } ?: return null
        return Exit(at, p.getInt("exit_reason", 0), p.getString("exit_detail", "") ?: "")
    }

    /** What Android's reason means, in plain words. */
    fun plain(e: Exit): String {
        val d = e.detail.lowercase()
        return when (e.reason) {
            10 -> if ("remove task" in d || "swipe" in d) "it was swiped away and the phone closed it fully"
                  else "the phone closed it the way Force stop does, which also cancels its restart checks"
            3 -> "the phone was low on memory"
            2 -> "the phone's system closed it"
            4, 5 -> "Tracker Map crashed"
            6 -> "Tracker Map stopped responding"
            9 -> "Android said it used too much battery in the background"
            14 -> "Android froze it in the background"
            16 -> "it was updated"
            8 -> "one of its permissions changed"
            1 -> "it closed itself"
            else -> "Android didn't say why"
        }
    }
}

/** A second way to run the restart check, for phones that hold back background jobs: an alarm about every 15 minutes. */
class WatchdogAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Watchdog.check(context, "alarm")
        schedule(context)
    }

    companion object {
        private const val EVERY_MS = 15 * 60_000L

        private fun pending(c: Context) = PendingIntent.getBroadcast(
            c, 4204, Intent(c, WatchdogAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun schedule(c: Context) {
            runCatching {
                c.getSystemService(AlarmManager::class.java)
                    ?.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, pending(c))
            }
        }

        /** For the end-to-end tests. */
        fun isScheduled(c: Context): Boolean = PendingIntent.getBroadcast(
            c, 4204, Intent(c, WatchdogAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) != null
    }
}
