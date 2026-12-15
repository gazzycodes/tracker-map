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
    }

    companion object {
        lateinit var instance: TrackerMapApp
            private set
        val graph: Graph get() = instance.graph
    }
}
