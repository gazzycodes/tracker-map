package com.urujlabs.trackermap

import android.content.Context
import com.urujlabs.trackermap.apps.AppCatalog
import com.urujlabs.trackermap.core.intel.Intel
import com.urujlabs.trackermap.data.Db
import com.urujlabs.trackermap.data.Settings
import com.urujlabs.trackermap.notify.Notifier
import com.urujlabs.trackermap.vpn.LiveHub
import com.urujlabs.trackermap.work.Analyzer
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
    /** Brings history and settings in from files. Made at the end of start-up, since it may go on with an import. */
    val mover by lazy { com.urujlabs.trackermap.move.Mover(this) }

    private val rulesSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires when rules, budgets, quarantine or blocking settings change, so the VPN rebuilds its rule book. */
    val rulesChanged: SharedFlow<Unit> = rulesSignal
    fun notifyRulesChanged() { rulesSignal.tryEmit(Unit) }

    /** Offline data, available once copied out of the APK and mapped (well under a second). */
    suspend fun intel(): Intel = intelReady.await()
    @Volatile private var intelCache: Intel? = null
    val intelOrEmpty: Intel get() = intelCache ?: Intel.EMPTY

    private val appsReady = CompletableDeferred<Unit>()
    /** True once the names of the installed apps and the offline data are in, a moment after the app starts. */
    val namesReady: Boolean get() = appsReady.isCompleted && intelReady.isCompleted
    suspend fun awaitNames() { intelReady.await(); appsReady.await() }

    init {
        scope.launch(Dispatchers.IO) {
            // A failed load must never leave the app without company and country data for good:
            // log it, copy the files out again and retry once; only then fall back to an empty set.
            val i = runCatching { loadIntel(fresh = false) }
                .recoverCatching { e -> android.util.Log.e("TrackerMap", "offline data failed to load, copying again", e); loadIntel(fresh = true) }
                .getOrElse { e -> android.util.Log.e("TrackerMap", "offline data unavailable", e); Intel(
                    com.urujlabs.trackermap.core.intel.TrackerDb.EMPTY, com.urujlabs.trackermap.core.intel.IpIntel.EMPTY,
                    com.urujlabs.trackermap.core.intel.Countries.EMPTY, com.urujlabs.trackermap.core.intel.LandDots.EMPTY,
                    com.urujlabs.trackermap.core.intel.StalkerwareDb.EMPTY) }
            i.homeCountry = homeCountry()
            android.util.Log.i("TrackerMap", "offline data: ${i.trackers.companies.size} tracker companies, ${i.land.size} land dots, home=${i.homeCountry}")
            intelCache = i
            intelReady.complete(i)
            // Once per data or rules version: bring saved history up to date (see Db.retagHistory).
            val upkeep = context.getSharedPreferences("upkeep", android.content.Context.MODE_PRIVATE)
            if (i.trackers.companies.isNotEmpty() && upkeep.getInt("retag", 0) < RETAG_VERSION) {
                runCatching { db.retagHistory(i) }
                    .onSuccess { upkeep.edit().putInt("retag", RETAG_VERSION).apply(); android.util.Log.i("TrackerMap", "history brought up to date") }
                    .onFailure { e -> android.util.Log.e("TrackerMap", "could not update history", e) }
            }
        }
        scope.launch(Dispatchers.IO) { try { catalog.refresh() } finally { appsReady.complete(Unit) } }
        scope.launch {
            settings.prefs.map { Triple(it.blockTrackers, it.quarantineNewApps, it.unlimited5g) }.distinctUntilChanged().drop(1).collect { notifyRulesChanged() }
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
    private fun loadIntel(fresh: Boolean): Intel {
        val dir = File(context.filesDir, "intel")
        val stamp = File(dir, ".version")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (fresh || !stamp.exists() || stamp.readText() != version) {
            stamp.delete()
            dir.mkdirs()
            var allCopied = true
            for (name in Intel.FILES) {
                // Write to a temporary name and rename, so a copy cut short (app killed, storage full)
                // never leaves a half file that a later start would trust.
                val ok = runCatching {
                    val tmp = File(dir, "$name.tmp")
                    context.assets.open("intel/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    check(tmp.renameTo(File(dir, name))) { "rename failed" }
                }.onFailure { android.util.Log.e("TrackerMap", "copying $name failed", it) }.isSuccess
                allCopied = allCopied && ok
            }
            if (allCopied) stamp.writeText(version)
        }
        return Intel.loadDir(dir)
    }
}

/** Raise when Db.retagHistory should run again over saved history (new offline data or tracker rules). */
private const val RETAG_VERSION = 1
