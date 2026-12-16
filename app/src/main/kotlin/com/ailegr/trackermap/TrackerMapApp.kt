package com.ailegr.trackermap

import android.app.Application
import com.ailegr.trackermap.work.AnalyzerJob

class TrackerMapApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        instance = this
        graph.notifier.createChannels()
        AnalyzerJob.schedule(this)
        com.ailegr.trackermap.work.WatchdogJob.schedule(this)
        com.ailegr.trackermap.work.WatchdogAlarm.schedule(this)
        // Why did the last process end? And if monitoring is meant to be on, any start of the app is a chance to bring it back.
        Thread {
            // Android may note the last process's end a moment after this one starts: look again shortly after.
            com.ailegr.trackermap.work.ExitReasons.record(this)
            Thread.sleep(15_000)
            com.ailegr.trackermap.work.ExitReasons.record(this)
        }.apply { isDaemon = true }.start()
        android.os.Handler(mainLooper).postDelayed({ runCatching { com.ailegr.trackermap.work.Watchdog.check(this, "app start") } }, 3_000)
    }

    companion object {
        lateinit var instance: TrackerMapApp
            private set
        val graph: Graph get() = instance.graph
    }
}
