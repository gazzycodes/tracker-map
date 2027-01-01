package com.urujlabs.trackermap.testtraffic

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Runs the requests named in the extras and logs one line per result under the tag "TrafficTest":
 *   TT <run> ok <url> <http code> <bytes>
 *   TT <run> fail <url> <exception>
 *   TT <run> dns-ok <name> <addresses> / dns-fail <name> <exception>
 *   TT <run> done
 */
object Traffic {
    const val TAG = "TrafficTest"

    fun run(extras: Bundle?) {
        val run = extras?.getString("run") ?: "0"
        val urls = extras?.getString("urls")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val names = extras?.getString("dns")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val repeat = extras?.getString("repeat")?.toIntOrNull() ?: 1
        // "address:port" pairs that get one small datagram each, like the discovery packets apps send on Wi-Fi.
        val datagrams = extras?.getString("udp")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val pool = Executors.newFixedThreadPool(4)
        repeat(repeat) {
            for (n in names) pool.execute {
                try {
                    val a = InetAddress.getAllByName(n).joinToString(";") { it.hostAddress ?: "?" }
                    Log.i(TAG, "TT $run dns-ok $n $a")
                } catch (e: Exception) {
                    Log.i(TAG, "TT $run dns-fail $n ${e.javaClass.simpleName}")
                }
            }
            for (u in urls) pool.execute { fetch(run, u) }
            for (d in datagrams) pool.execute { datagram(run, d) }
        }
        pool.shutdown()
        pool.awaitTermination(60, TimeUnit.SECONDS)
        Log.i(TAG, "TT $run done")
    }

    private fun datagram(run: String, target: String) {
        try {
            val host = target.substringBeforeLast(':')
            val port = target.substringAfterLast(':').toInt()
            // A real SSDP search or mDNS question, so the packet looks like what Spotify or Android sends.
            val payload = if (port == 1900) {
                "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n".toByteArray()
            } else {
                byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0) +
                    "_googlecast._tcp.local".split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }.toByteArray() +
                    byteArrayOf(0, 0, 12, 0, 1)
            }
            java.net.DatagramSocket().use { s -> s.send(java.net.DatagramPacket(payload, payload.size, InetAddress.getByName(host), port)) }
            Log.i(TAG, "TT $run udp-ok $target")
        } catch (e: Exception) {
            Log.i(TAG, "TT $run udp-fail $target ${e.javaClass.simpleName}")
        }
    }

    private fun fetch(run: String, u: String) {
        var c: HttpURLConnection? = null
        try {
            c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("Connection", "close")
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            var total = 0L
            stream?.use { s -> val b = ByteArray(16_384); while (total < 2_000_000) { val n = s.read(b); if (n < 0) break; total += n } }
            Log.i(TAG, "TT $run ok $u $code $total")
        } catch (e: Exception) {
            Log.i(TAG, "TT $run fail $u ${e.javaClass.simpleName}")
        } finally {
            c?.disconnect()
        }
    }
}

class TrafficActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val extras = intent.extras
        thread { Traffic.run(extras); runOnUiThread { finish() } }
    }
}

class TrafficReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val extras = intent.extras
        thread { try { Traffic.run(extras) } finally { pending.finish() } }
    }
}

/** "cmd" = start | stop. Starting needs the VPN consent, which the tests grant with appops. */
class RivalActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cmd = intent.getStringExtra("cmd") ?: "start"
        val svc = Intent(this, RivalVpn::class.java).setAction(cmd)
        if (cmd == "start") {
            val ask = VpnService.prepare(this)
            if (ask != null) { Log.i(Traffic.TAG, "TT rival needs-consent"); startActivityForResult(ask, 1); return }
            startForegroundService(svc)
        } else startService(svc)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK) startForegroundService(Intent(this, RivalVpn::class.java).setAction("start"))
        finish()
    }
}

class RivalVpn : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            tun?.close(); tun = null
            Log.i(Traffic.TAG, "TT rival stopped")
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rival", "Rival VPN", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "rival").setContentTitle("Rival VPN").setSmallIcon(android.R.drawable.stat_sys_warning).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(9, n)
        if (tun == null) {
            tun = Builder().setSession("Rival").addAddress("10.99.0.1", 32).addRoute("10.99.0.0", 16).establish()
            Log.i(Traffic.TAG, "TT rival started ${tun != null}")
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() { tun?.close(); tun = null; stopSelf() }
    override fun onDestroy() { tun?.close(); tun = null; super.onDestroy() }
}
