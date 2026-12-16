package com.uruj.trackermap

import android.app.Application
import com.uruj.trackermap.work.AnalyzerJob

class TrackerMapApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        instance = this
        graph.notifier.createChannels()
        AnalyzerJob.schedule(this)
        com.uruj.trackermap.work.WatchdogJob.schedule(this)
        com.uruj.trackermap.work.WatchdogAlarm.schedule(this)
        // Why did the last process end? And if monitoring is meant to be on, any start of the app is a chance to bring it back.
        Thread {
            // Android may note the last process's end a moment after this one starts: look again shortly after.
            com.uruj.trackermap.work.ExitReasons.record(this)
            Thread.sleep(15_000)
            com.uruj.trackermap.work.ExitReasons.record(this)
        }.apply { isDaemon = true }.start()
        android.os.Handler(mainLooper).postDelayed({ runCatching { com.uruj.trackermap.work.Watchdog.check(this, "app start") } }, 3_000)
    }

    companion object {
        lateinit var instance: TrackerMapApp
            private set
        val graph: Graph get() = instance.graph
    }
}
