package com.ailegr.trackermap.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PowerManager
import com.ailegr.trackermap.core.model.NetType
import com.ailegr.trackermap.core.net.IpAddr
import java.util.concurrent.ConcurrentHashMap

/**
 * Screen on/off, Wi-Fi vs mobile data, and the real DNS servers, watched while the VPN runs.
 * Fields are read from the engine thread, so they're plain volatiles.
 */
class DeviceState(private val context: Context) {
    @Volatile var screenOn = true; private set
    @Volatile var net = NetType.OTHER; private set
    @Volatile var dnsServers: List<IpAddr> = emptyList(); private set
    @Volatile var privateDnsActive = false; private set
    /** Called when the screen turns on or off (e.g. to refresh permission snapshots). */
    var onScreenChange: ((Boolean) -> Unit)? = null

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val networks = ConcurrentHashMap<Network, Pair<NetworkCapabilities?, LinkProperties?>>()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val on = i.action == Intent.ACTION_SCREEN_ON || i.action == Intent.ACTION_USER_PRESENT
            if (on != screenOn) { screenOn = on; onScreenChange?.invoke(on) }
        }
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            networks[network] = caps to networks[network]?.second; recompute()
        }
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            networks[network] = networks[network]?.first to lp; recompute()
        }
        override fun onLost(network: Network) { networks.remove(network); recompute() }
    }

    fun start() {
        screenOn = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(screenReceiver, f)
        // The real networks underneath our VPN.
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        cm.registerNetworkCallback(req, netCallback)
    }

    fun stop() {
        runCatching { context.unregisterReceiver(screenReceiver) }
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        networks.clear()
    }

    private fun recompute() {
        // Prefer Wi-Fi, like Android does when both are up.
        val entries = networks.values.filter { it.first != null }
        val wifi = entries.firstOrNull { it.first!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.first!!.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
        val cell = entries.firstOrNull { it.first!!.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
        val active = wifi ?: cell ?: entries.firstOrNull()
        net = when {
            active == null -> NetType.NONE
            active === wifi -> NetType.WIFI
            active === cell -> NetType.MOBILE
            else -> NetType.OTHER
        }
        val lp = active?.second
        dnsServers = lp?.dnsServers?.map { IpAddr.of(it) }?.filter { !it.isV6 || !it.toString().startsWith("fe80") }.orEmpty()
        privateDnsActive = lp?.isPrivateDnsActive == true && lp.privateDnsServerName != null
    }
}
