package com.ailegr.trackermap.vpn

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
import com.ailegr.trackermap.MainActivity
import com.ailegr.trackermap.R
import com.ailegr.trackermap.TrackerMapApp
import com.ailegr.trackermap.core.engine.Engine
import com.ailegr.trackermap.core.engine.EngineConfig
import com.ailegr.trackermap.core.engine.PacketSink
import com.ailegr.trackermap.core.engine.SocketProtector
import com.ailegr.trackermap.core.engine.UpstreamDns
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.core.net.IpAddr
import com.ailegr.trackermap.core.rules.RuleBook
import com.ailegr.trackermap.core.rules.Target
import com.ailegr.trackermap.core.rules.When
import com.ailegr.trackermap.core.rules.Rule
import com.ailegr.trackermap.StoreConfig
import com.ailegr.trackermap.lan.LanServer
import com.ailegr.trackermap.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            graph.settings.update { it.copy(vpnWanted = false) }
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat(Notifier.statusNotification(this, "Starting…", null))
        if (engine == null) scope.launch { start() }
        return START_STICKY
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
        thread(name = "tun-reader", isDaemon = true) { eng.pumpTun(FileInputStream(pfd.fileDescriptor)) }

        val pf = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED); addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageReceiver, pf, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(packageReceiver, pf)
        dev.onScreenChange = { on -> if (on) scope.launch(Dispatchers.IO) { graph.analyzer.snapshotApps() } }

        graph.live.setStatus(VpnStatus.ON)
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
            while (isActive) {
                val t = graph.live.snapshot.value.today
                val text = "${t.connections} connections · ${t.trackers} to trackers · ${Format.bytes(t.bytes)}"
                graph.notifier.updateStatus(this@TrackerVpnService, text, t.blocked.takeIf { it > 0 }?.let { "$it blocked" })
                delay(30_000)
            }
        }
        jobs += scope.launch { graph.rulesChanged.collectLatest { rebuildRules() } }
        jobs += scope.launch {
            graph.settings.prefs.collectLatest { p ->
                if (p.desktopServer && lan == null) lan = LanServer(graph).also { it.start() }
                if (!p.desktopServer) { lan?.stop(); lan = null }
            }
        }
    }

    /** Rebuilds the rule book from the database. Cheap; called when anything changes. */
    private fun rebuildRules() {
        val p = policy ?: return
        val prefs = graph.settings.now
        val rules = graph.db.rules().toMutableList()
        if (prefs.blockTrackers) rules += Rule(-1, Target.AllTrackers, When.ALWAYS)
        val today = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val over = com.ailegr.trackermap.core.insight.Budgets.check(graph.db.budgets(), graph.db.flows(today), today)
            .filter { it.exceeded }.map { it.packageName }.toSet()
        p.book = RuleBook(rules, StoreConfig.blockingLevel, graph.db.quarantined(), over, setOf(packageName))
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.STATUS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notifier.STATUS_ID, n)
    }

    private fun shutdown() {
        jobs.forEach { it.cancel() }; jobs.clear()
        runCatching { unregisterReceiver(packageReceiver) }
        engine?.stop(); engine = null
        recorder?.let { r -> runCatching { r.flush(System.currentTimeMillis()) } }
        recorder = null
        pcap?.close(); pcap = null
        lan?.stop(); lan = null
        device?.stop(); device = null
        runCatching { tun?.close() }; tun = null
        graph.live.setStatus(VpnStatus.OFF)
    }

    override fun onRevoke() {
        // Another VPN took over, or the person turned us off in Settings.
        graph.settings.update { it.copy(vpnWanted = false) }
        shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ailegr.trackermap.START"
        const val ACTION_STOP = "com.ailegr.trackermap.STOP"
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

        fun stop(context: Context) {
            context.startService(Intent(context, TrackerVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}
