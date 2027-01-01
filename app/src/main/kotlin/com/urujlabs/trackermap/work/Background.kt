package com.urujlabs.trackermap.work

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.urujlabs.trackermap.R
import com.urujlabs.trackermap.TrackerMapApp
import com.urujlabs.trackermap.vpn.TrackerVpnService
import com.urujlabs.trackermap.vpn.VpnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Runs the full analysis about every 6 hours, even when the app isn't open (prune, daily receipt, checks). */
class AnalyzerJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val graph = TrackerMapApp.graph
        graph.scope.launch(Dispatchers.IO) {
            runCatching { graph.analyzer.run(full = true) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val ID = 4201

        fun schedule(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(context, AnalyzerJob::class.java))
                    .setPeriodic(6 * 60 * 60 * 1000L)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

/** Turns the VPN back on after a reboot or an app update, if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = TrackerMapApp.graph
        if (graph.settings.now.vpnWanted) Watchdog.check(context, "phone start")
        AnalyzerJob.schedule(context)
        WatchdogJob.schedule(context)
        WatchdogAlarm.schedule(context)
    }
}

/** A quick-settings tile to turn monitoring on and off. */
class QuickTile : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        val on = TrackerMapApp.graph.live.snapshot.value.status == VpnStatus.ON
        if (on) TrackerVpnService.stop(this)
        else if (!TrackerVpnService.start(this)) {
            // First time: the VPN permission dialog needs an activity.
            val i = Intent(this, com.urujlabs.trackermap.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(i)
            }
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = TrackerMapApp.graph.live.snapshot.value.status == VpnStatus.ON
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_notification)
        tile.subtitle = if (on) "Watching" else "Off"
        tile.updateTile()
    }
}
