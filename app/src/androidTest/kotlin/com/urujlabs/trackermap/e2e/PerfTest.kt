package com.urujlabs.trackermap.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.e2e.H.graph
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

/**
 * A heavy user's phone: a week of history, 300,000 connections across 80 apps. Every screen's data must still load
 * in reasonable time on an emulator (real phones are faster), and nothing may crash or stall.
 */
@RunWith(AndroidJUnit4::class)
class PerfTest {
    @get:Rule val capture = FailureCapture()

    private fun memory() = Runtime.getRuntime().run { "${(totalMemory() - freeMemory()) / 1_000_000} of ${maxMemory() / 1_000_000} MB" }

    private inline fun <T> timed(what: String, limitMs: Long, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = try { block() } catch (e: OutOfMemoryError) { H.log("PERF $what ran out of memory: ${memory()}"); throw e }
        val ms = (System.nanoTime() - t0) / 1_000_000
        H.log("PERF $what: $ms ms (limit $limitMs), memory ${memory()}")
        assertTrue("$what took $ms ms (limit $limitMs ms)", ms <= limitMs)
        return r
    }

    @Test fun bigHistoryStaysFast() {
        val rnd = Random(7)
        val now = System.currentTimeMillis()
        val week = 7L * 24 * 3600 * 1000
        val apps = (1..80).map { "com.example.perf.app$it" }
        val hosts = listOf("graph.facebook.com", "app-measurement.com", "www.google.com", "api.mixpanel.com", "cdn.example.net",
            "ads.mopub.com", "sdk.appsflyer.com", "i.ytimg.com", "api.example.org", "telemetry.example.io")
        val owners = listOf("Meta", "Google", "Google", "Mixpanel", "Example CDN", "MoPub", "AppsFlyer", "Google", "Example", "Example")
        timed("insert 300k flows", 240_000) {
            repeat(60) { batch ->
                val fs = (0 until 5_000).map {
                    val h = rnd.nextInt(hosts.size)
                    val start = now - rnd.nextLong(week)
                    Flow(0, 10_000 + rnd.nextInt(80), apps[rnd.nextInt(apps.size)], start, start + rnd.nextLong(60_000), hosts[h],
                        "198.51.100.${rnd.nextInt(255)}", 443, 6, listOf("US", "IN", "IE", "SG", "DE")[rnd.nextInt(5)], 32934,
                        owners[h], null, if (h % 2 == 0) "Advertising" else null, h % 2 == 0, rnd.nextLong(20_000), rnd.nextLong(400_000),
                        rnd.nextBoolean(), if (rnd.nextInt(3) == 0) NetType.MOBILE else NetType.WIFI, rnd.nextInt(20) == 0)
                }
                graph.db.saveFlows(fs, List(fs.size) { null })
                if (batch % 10 == 0) H.log("inserted ${(batch + 1) * 5_000}")
            }
        }
        try {
            timed("app totals for a week", 8_000) { graph.db.appTotals(now - week) }.also { assertTrue(it.size >= 80) }
            timed("mobile data per app today", 3_000) { graph.db.mobileBytesByApp(now - 24 * 3600 * 1000) }
            timed("one app's history", 3_000) { graph.db.flows(now - week, pkg = apps[0]) }
            val zone = java.time.ZoneId.systemDefault()
            val history = com.urujlabs.trackermap.data.History(graph.db)
            timed("all-time totals, first look", 6_000) { history.days(now, zone) }.also { assertTrue(it.values.sumOf { t -> t.connections } > 250_000) }
            timed("all-time totals, again", 2_000) { history.days(now, zone) }
            timed("companies and countries this year", 6_000) { listOf(com.urujlabs.trackermap.data.Db.SEEN_COMPANY, com.urujlabs.trackermap.data.Db.SEEN_COUNTRY).map { graph.db.distinctSince(it, java.time.LocalDate.now().minusYears(1), zone) } }
            timed("recent feed", 3_000) { graph.db.recentFlows(200) }
            timed("full analysis", 90_000) { graph.analyzer.run(full = true) }
            timed("spyware scan", 60_000) { graph.analyzer.scan() }

            // The screens still open and show data.
            H.launch()
            H.tab("Apps")
            H.waitUntil("Apps tab shows apps with a big history", 20_000) { H.device.findObjects(androidx.test.uiautomator.By.textContains("MB")).isNotEmpty() }
            H.tab("Alerts"); H.device.waitForIdle(3_000)
            H.tab("More"); H.tap("Today's receipt"); H.find("MY PHONE'S DAY", 30_000)
            H.tab("Pulse")
            assertTrue("app stopped responding", H.device.hasObject(androidx.test.uiautomator.By.pkg(H.pkg)))
        } finally {
            timed("clear history", 60_000) { graph.db.clearHistory() }
        }
    }
}
