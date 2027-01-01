package com.urujlabs.trackermap.vpn

import com.urujlabs.trackermap.core.insight.DeviceEvent
import com.urujlabs.trackermap.core.insight.DeviceEventKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.urujlabs.trackermap.MainActivity
import com.urujlabs.trackermap.R
import com.urujlabs.trackermap.TrackerMapApp
import com.urujlabs.trackermap.core.engine.Engine
import com.urujlabs.trackermap.core.engine.EngineConfig
import com.urujlabs.trackermap.core.engine.PacketSink
import com.urujlabs.trackermap.core.engine.SocketProtector
import com.urujlabs.trackermap.core.engine.UpstreamDns
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.rules.RuleBook
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.core.rules.Rule
import com.urujlabs.trackermap.StoreConfig
import com.urujlabs.trackermap.lan.LanServer
import com.urujlabs.trackermap.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * The local VPN. All traffic is routed into this app, relayed to the internet by [Engine] through
 * ordinary sockets, and labelled on the way. Nothing is sent to any server of ours.
 */
class TrackerVpnService : VpnService() {
    private val graph get() = TrackerMapApp.graph
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tun: ParcelFileDescriptor? = null
    private var engine: Engine? = null
    private var device: DeviceState? = null
    private var policy: Policy? = null
    private var recorder: Recorder? = null
    private var pcap: PcapCapture? = null
    private var lan: LanServer? = null
    private var jobs = ArrayList<Job>()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val pkg = i.data?.schemeSpecificPart ?: return
            scope.launch(Dispatchers.IO) { graph.analyzer.onPackageChanged(pkg, i.action ?: "", i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) }
        }
    }

    /** Start and stop never overlap: a tap on the tile during start-up waits for it to finish. */
    private val lifecycleLock = Mutex()
    private var startJob: Job? = null
    /** Counts start requests (main thread only), so a stop that finishes late never cancels a newer start. */
    @Volatile private var startRequests = 0
    @Volatile private var watching = false

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopFromApp()
            return START_NOT_STICKY
        }
        // A null intent means Android restarted us after the process died; the always-on VPN
        // setting starts us with the plain VpnService action. Both mean "run".
        try {
            startForegroundCompat(Notifier.statusNotification(this, "Starting…", null))
        } catch (e: Exception) {
            // Android 12+ can refuse a foreground start from the background (an app under battery limits being
            // restarted after a kill). Crashing here would only loop; say so and let the person turn it back on.
            android.util.Log.w("TrackerMap", "foreground start refused", e)
            graph.notifier.postStopped(
                "Monitoring stopped",
                "Android didn't let Tracker Map restart in the background, probably to save battery. Tap to turn it back on. " +
                    "To stop this happening, let it run without battery limits (Settings in the app).",
            )
            stopSelf()
            return START_NOT_STICKY
        }
        startRequests++
        if (engine == null && startJob?.isActive != true) {
            startJob = scope.launch {
                lifecycleLock.withLock {
                    if (engine != null) return@withLock
                    try {
                        start()
                    } catch (e: CancellationException) {
                        shutdown() // a stop arrived mid-start: release whatever was set up
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.e("TrackerMap", "VPN start failed", e)
                        shutdown()
                        graph.live.setStatus(VpnStatus.ERROR, "Monitoring couldn't start: ${e.javaClass.simpleName}. Try again.")
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    /** Turned off from the app, the tile or the notification. */
    internal fun stopFromApp() {
        graph.settings.update { it.copy(vpnWanted = false) }
        com.urujlabs.trackermap.work.WatchdogJob.disarmAfterSilence(this)
        startJob?.cancel()
        val gen = startRequests
        scope.launch {
            lifecycleLock.withLock { if (startRequests == gen) shutdown() }
            withContext(Dispatchers.Main) {
                if (startRequests == gen) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun start() {
        graph.live.setStatus(VpnStatus.STARTING)
        if (prepare(this) != null) {
            graph.live.setStatus(VpnStatus.NEEDS_PERMISSION)
            stopSelf(); return
        }
        val intel = graph.intel()
        graph.catalog.refresh()
        val prefs = graph.settings.now
        val dev = DeviceState(this).also { it.start(); device = it }
        val pol = Policy(graph, dev).also { policy = it }
        rebuildRules()

        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress(TUN_V4, 32)
            .addAddress(TUN_V6, 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer(VIRTUAL_DNS_V4)
            .addDnsServer(VIRTUAL_DNS_V6)
            .setMtu(MTU)
            .setBlocking(true)
            .setMetered(false) // inherit metered-ness from Wi-Fi / mobile underneath
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        // Our own traffic (and the relayed sockets) must not loop back into the tunnel.
        runCatching { builder.addDisallowedApplication(packageName) }
        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            null
        } ?: run {
            graph.live.setStatus(VpnStatus.ERROR, "Android didn't let the VPN start. Another VPN may be on.")
            dev.stop(); stopSelf(); return
        }
        tun = pfd

        val out = FileOutputStream(pfd.fileDescriptor)
        val sink = PacketSink { packet, off, len -> synchronized(out) { runCatching { out.write(packet, off, len) } } }
        val protector = object : SocketProtector {
            override fun protect(socket: Socket) = this@TrackerVpnService.protect(socket)
            override fun protect(socket: DatagramSocket) = this@TrackerVpnService.protect(socket)
        }
        val rec = Recorder(graph, dev) { uid, host -> pol.reasonFor(uid, host) }.also { recorder = it }
        scope.launch(Dispatchers.IO) { rec.restoreToday(System.currentTimeMillis()) }
        val cfg = EngineConfig(
            virtualDns = listOf(IpAddr.parse(VIRTUAL_DNS_V4)!!, IpAddr.parse(VIRTUAL_DNS_V6)!!),
            blockQuic = prefs.blockQuic,
            mtu = MTU,
        )
        val eng = Engine(
            cfg, sink, protector,
            AndroidUidResolver(getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager),
            UpstreamDns { dev.dnsServers },
            policy = pol, observer = rec,
        )
        engine = eng
        if (prefs.capturePcap) pcap = PcapCapture.start(this).also { eng.tap = it }
        eng.start()
        readerRunning = true
        reader = thread(name = "tun-reader", isDaemon = true) { readTun(pfd, eng) }

        val pf = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED); addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageReceiver, pf, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(packageReceiver, pf)
        markWatching(dev.screenOn)
        dev.onScreenChange = { on ->
            event(if (on) DeviceEventKind.SCREEN_ON else DeviceEventKind.SCREEN_OFF)
            if (on) scope.launch(Dispatchers.IO) { graph.analyzer.snapshotApps() }
        }

        graph.live.setStatus(VpnStatus.ON)
        graph.notifier.clearStopped()
        com.urujlabs.trackermap.work.WatchdogJob.schedule(this)
        com.urujlabs.trackermap.work.WatchdogAlarm.schedule(this)
        graph.settings.update { it.copy(vpnWanted = true) }

        // Recorder flush once a second; analysis every 10 minutes; notification text every 30 s.
        jobs += scope.launch(Dispatchers.IO) {
            while (isActive) { runCatching { rec.flush(System.currentTimeMillis()) }; delay(1_000) }
        }
        jobs += scope.launch(Dispatchers.IO) {
            delay(30_000)
            while (isActive) { runCatching { graph.analyzer.run(full = false) }; delay(10 * 60_000L) }
        }
        jobs += scope.launch {
            delay(3_000) // today's totals load from history first; "0 connections" right after a restart misleads
            while (isActive) {
                val t = graph.live.snapshot.value.today
                val text = "${t.connections} connections · ${t.trackers} to trackers · ${Format.bytes(t.bytes)}"
                graph.notifier.updateStatus(this@TrackerVpnService, text, t.blocked.takeIf { it > 0 }?.let { "$it blocked" })
                delay(30_000)
            }
        }
        jobs += scope.launch { graph.rulesChanged.collectLatest { rebuildRules() } }
        // Data limits fill up as apps use data, and reset at midnight, with no rule changing: re-check them.
        jobs += scope.launch {
            var last = overBudget()
            while (isActive) {
                delay(BUDGET_CHECK_MS)
                val now = runCatching { overBudget() }.getOrDefault(last)
                if (now != last) { last = now; rebuildRules() }
            }
        }
        jobs += scope.launch {
            graph.settings.prefs.collectLatest { p ->
                if (p.desktopServer && lan == null) lan = LanServer(graph).also { it.start() }
                if (!p.desktopServer) { lan?.stop(); lan = null }
            }
        }
    }

    @Volatile private var readerRunning = false
    private var reader: Thread? = null

    /**
     * Reads packets from the tunnel. It waits with poll() and a short timeout instead of a plain blocking
     * read: a thread stuck in read() keeps the old tunnel alive after it is closed, and on some Android
     * versions the next tunnel then gets no traffic (turning monitoring off and on again broke the internet).
     */
    private fun readTun(pfd: ParcelFileDescriptor, eng: Engine) {
        val tunFd = pfd.fileDescriptor
        val buf = ByteArray(MTU + 100)
        val pfds = arrayOf(android.system.StructPollfd().apply { fd = tunFd; events = android.system.OsConstants.POLLIN.toShort() })
        while (readerRunning) {
            try {
                pfds[0].revents = 0
                if (android.system.Os.poll(pfds, 500) <= 0) continue
                val ev = pfds[0].revents.toInt()
                if (ev and (android.system.OsConstants.POLLERR or android.system.OsConstants.POLLHUP or android.system.OsConstants.POLLNVAL) != 0) break
                val n = android.system.Os.read(tunFd, buf, 0, buf.size)
                if (n > 0) eng.submit(buf, n)
            } catch (e: android.system.ErrnoException) {
                if (e.errno == android.system.OsConstants.EINTR || e.errno == android.system.OsConstants.EAGAIN) continue
                android.util.Log.w("TrackerMap", "tunnel read stopped", e)
                break
            } catch (e: Exception) {
                android.util.Log.w("TrackerMap", "tunnel read stopped", e)
                break
            }
        }
    }

    /** Rebuilds the rule book from the database. Cheap; called when anything changes. */
    private fun rebuildRules() {
        val p = policy ?: return
        val prefs = graph.settings.now
        device?.refreshTelephony(prefs.unlimited5g)
        val rules = graph.db.rules().toMutableList()
        if (prefs.blockTrackers) rules += Rule(-1, Target.AllTrackers, When.ALWAYS)
        p.book = RuleBook(rules, StoreConfig.blockingLevel, graph.db.quarantined(), overBudget(), setOf(packageName))
    }

    /** Apps over their daily mobile data limit right now. */
    private fun overBudget(): Set<String> {
        val limits = graph.db.budgets()
        if (limits.isEmpty()) return emptySet()
        val used = graph.db.mobileBytesByApp(todayStartMs(), count5g = !graph.settings.now.unlimited5g)
        return limits.filter { (pkg, limit) -> (used[pkg] ?: 0L) >= limit }.keys
    }

    private fun todayStartMs() = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.STATUS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notifier.STATUS_ID, n)
    }

    /**
     * Notes for the Night view that monitoring started, and the screen's state. If the app was killed last
     * time (no stop was written), the stop is put at the last moment it was known to be alive.
     */
    private fun markWatching(screenOn: Boolean) {
        runCatching {
            val last = graph.db.lastDeviceEvent()
            val alive = alivePrefs().getLong("alive", 0L)
            if (last != null && last.kind != DeviceEventKind.WATCH_STOP) {
                val at = maxOf(last.atMs, alive)
                graph.db.addDeviceEvent(DeviceEvent(at, DeviceEventKind.WATCH_STOP))
                // Killed without a word (battery saver, low memory, a crash): keep when, for Settings and the alert.
                com.urujlabs.trackermap.work.Recovery.noteStop(this, at)
            }
        }
        event(DeviceEventKind.WATCH_START)
        com.urujlabs.trackermap.work.Recovery.noteBack(this, System.currentTimeMillis())
        event(if (screenOn) DeviceEventKind.SCREEN_ON else DeviceEventKind.SCREEN_OFF)
        watching = true
        jobs += scope.launch(Dispatchers.IO) {
            while (isActive) {
                alivePrefs().edit().putLong("alive", System.currentTimeMillis()).apply()
                runCatching { com.urujlabs.trackermap.work.Recovery.noteAlwaysOn(this@TrackerVpnService, isAlwaysOn) }
                com.urujlabs.trackermap.work.WatchdogJob.armAfterSilence(this@TrackerVpnService)
                delay(60_000)
            }
        }
    }

    private fun alivePrefs() = getSharedPreferences("vpn_alive", MODE_PRIVATE)

    private fun event(kind: DeviceEventKind) {
        runCatching { graph.db.addDeviceEvent(DeviceEvent(System.currentTimeMillis(), kind)) }
    }

    private fun shutdown() {
        if (watching) { watching = false; event(DeviceEventKind.WATCH_STOP) }
        jobs.forEach { it.cancel() }; jobs.clear()
        runCatching { unregisterReceiver(packageReceiver) }
        // Stop reading before the tunnel is closed, so nothing holds the old tunnel open.
        readerRunning = false
        reader?.let { t -> runCatching { t.join(2_000) } }; reader = null
        engine?.stop(); engine = null
        recorder?.let { r -> runCatching { r.flush(System.currentTimeMillis()) } }
        recorder = null
        pcap?.close(); pcap = null
        lan?.stop(); lan = null
        device?.stop(); device = null
        runCatching { tun?.close() }; tun = null
        graph.live.setStatus(VpnStatus.OFF)
        graph.notifier.forgetStatus()
    }

    override fun onRevoke() {
        // Another VPN took over, or the person turned us off in Android's VPN settings.
        graph.settings.update { it.copy(vpnWanted = false) }
        startJob?.cancel()
        runBlocking { withTimeoutOrNull(3_000) { lifecycleLock.withLock { shutdown() } } }
        graph.notifier.postStopped(
            "Monitoring stopped",
            "Another VPN app turned on, or the VPN was turned off in Android settings. Tap to turn monitoring back on.",
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * The app was swiped away from recent apps. Monitoring keeps running, but some phones (Motorola, Xiaomi and
     * others) kill the whole app soon after: ask for a check shortly, which brings it back if it died.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (graph.settings.now.vpnWanted) com.urujlabs.trackermap.work.WatchdogJob.runSoon(this, 10_000)
        super.onTaskRemoved(rootIntent)
    }

    /** Android ended the service while monitoring was meant to be on: note it and come back soon. */
    private fun stoppedByAndroid() {
        com.urujlabs.trackermap.work.Recovery.noteStop(this, System.currentTimeMillis())
        com.urujlabs.trackermap.work.WatchdogJob.runSoon(this, 5_000)
    }

    /** For the end-to-end tests: ends the service the way Android does when it stops it, without the person asking. */
    internal fun endAsAndroidWould() {
        startJob?.cancel()
        scope.launch {
            val wasRunning = lifecycleLock.withLock { (engine != null).also { shutdown() } }
            withContext(Dispatchers.Main) {
                if (wasRunning && graph.settings.now.vpnWanted) stoppedByAndroid()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        startJob?.cancel()
        val unexpected = engine != null && graph.settings.now.vpnWanted
        runBlocking { withTimeoutOrNull(3_000) { lifecycleLock.withLock { shutdown() } } }
        if (unexpected) stoppedByAndroid()
        scope.cancel()
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.urujlabs.trackermap.START"
        const val ACTION_STOP = "com.urujlabs.trackermap.STOP"
        const val BUDGET_CHECK_MS = 60_000L
        const val TUN_V4 = "10.215.173.1"
        const val TUN_V6 = "fd00:1:fd00:1:fd00:1:fd00:1"
        const val VIRTUAL_DNS_V4 = "10.215.173.2"
        const val VIRTUAL_DNS_V6 = "fd00:1:fd00:1:fd00:1:fd00:2"
        const val MTU = 1500

        /** Starts the VPN if permission was already granted; returns false if the person must be asked. */
        fun start(context: Context): Boolean {
            if (prepare(context) != null) return false
            val i = Intent(context, TrackerVpnService::class.java).setAction(ACTION_START)
            context.startForegroundService(i)
            return true
        }

        @Volatile private var current: TrackerVpnService? = null

        /**
         * For the emulator tests only: what the engine reports to, so a test can hand it a flow exactly as the
         * engine would when an emulator's network sends a packet past the tunnel (as some do with multicast).
         */
        fun recorderForTests(): com.urujlabs.trackermap.core.engine.FlowObserver? = current?.recorder

        /** An import put back connections of today: the running counters take them in. */
        fun countTodayAgain() { current?.recorder?.countAgain = true }

        /** True while monitoring is on or starting in this process. */
        fun isRunning(): Boolean = current?.let { it.engine != null || it.startJob?.isActive == true } ?: false

        /** Whether Android's own "Always-on VPN" is set for Tracker Map; null when monitoring isn't running. */
        fun alwaysOn(): Boolean? = current?.let { runCatching { it.isAlwaysOn }.getOrNull() }
            ?: com.urujlabs.trackermap.work.Recovery.lastAlwaysOn(TrackerMapApp.instance)

        /** For the end-to-end tests. */
        internal fun endAsAndroidWouldForTests(): Boolean {
            val s = current ?: return false
            android.os.Handler(android.os.Looper.getMainLooper()).post { s.endAsAndroidWould() }
            return true
        }

        /** One line on the relay's insides, for bug reports and the end-to-end tests' failure logs. */
        fun debugState(): String {
            val s = current ?: return "service not running"
            val e = s.engine; val d = s.device
            return "tun=${s.tun != null} engine=${e != null} tcp=${e?.activeTcp} udp=${e?.activeUdp} dropped=${e?.dropped} " +
                "net=${d?.net} dns=${d?.dnsServers} privateDns=${d?.privateDnsActive} screenOn=${d?.screenOn}"
        }

        fun stop(context: Context) {
            // Talk to the running service directly: starting a service from the background (for a
            // tile tap or a stale screen) is not allowed on Android 8+ and would crash.
            val s = current
            if (s != null) { s.stopFromApp(); return }
            TrackerMapApp.graph.settings.update { it.copy(vpnWanted = false) }
            TrackerMapApp.graph.live.setStatus(VpnStatus.OFF)
        }
    }
}
