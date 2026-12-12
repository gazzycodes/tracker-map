package com.ailegr.trackermap

import android.content.Context
import com.ailegr.trackermap.apps.AppCatalog
import com.ailegr.trackermap.core.intel.Intel
import com.ailegr.trackermap.data.Db
import com.ailegr.trackermap.data.Settings
import com.ailegr.trackermap.notify.Notifier
import com.ailegr.trackermap.vpn.LiveHub
import com.ailegr.trackermap.work.Analyzer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/**
 * The app's shared objects, created once in [TrackerMapApp]. Kept as a plain object graph so
 * there's no dependency-injection framework to learn.
 */
class Graph(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(context)
    val db = Db(context)
    val catalog = AppCatalog(context)
    val live = LiveHub()
    val notifier = Notifier(context)
    val entitlements: Entitlements = StoreConfig.entitlements(context)
    private val intelReady = CompletableDeferred<Intel>()
    val analyzer by lazy { Analyzer(this) }

    private val rulesSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires when rules, budgets, quarantine or blocking settings change, so the VPN rebuilds its rule book. */
    val rulesChanged: SharedFlow<Unit> = rulesSignal
    fun notifyRulesChanged() { rulesSignal.tryEmit(Unit) }

    /** Offline data, available once copied out of the APK and mapped (well under a second). */
    suspend fun intel(): Intel = intelReady.await()
    @Volatile private var intelCache: Intel? = null
    val intelOrEmpty: Intel get() = intelCache ?: Intel.EMPTY

    init {
        scope.launch(Dispatchers.IO) {
            val i = runCatching { loadIntel() }.getOrElse { Intel.EMPTY }
            i.homeCountry = homeCountry()
            intelCache = i
            intelReady.complete(i)
        }
        scope.launch(Dispatchers.IO) { catalog.refresh() }
        scope.launch {
            settings.prefs.map { it.blockTrackers to it.quarantineNewApps }.distinctUntilChanged().drop(1).collect { notifyRulesChanged() }
        }
    }

    /** Two-letter country of the phone: mobile network, then SIM, then the language setting. */
    private fun homeCountry(): String? {
        val tm = context.getSystemService(android.telephony.TelephonyManager::class.java)
        val candidates = listOf(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            java.util.Locale.getDefault().country,
        )
        return candidates.firstOrNull { it != null && it.length == 2 }?.uppercase(java.util.Locale.ROOT)
    }

    /**
     * Assets inside the APK are compressed, so the data files are copied to private storage once
     * (and again after each app update) and memory-mapped from there.
     */
    private fun loadIntel(): Intel {
        val dir = File(context.filesDir, "intel")
        val stamp = File(dir, ".version")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (!stamp.exists() || stamp.readText() != version) {
            dir.mkdirs()
            for (name in Intel.FILES) {
                runCatching {
                    context.assets.open("intel/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
                }
            }
            stamp.writeText(version)
        }
        return Intel.loadDir(dir)
    }
}
