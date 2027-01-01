package com.urujlabs.trackermap.vpn

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PowerManager
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.net.IpAddr
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Screen on/off, Wi-Fi vs mobile data, and the real DNS servers, watched while the VPN runs.
 * Fields are read from the engine thread, so they're plain volatiles.
 */
class DeviceState(private val context: Context) {
    @Volatile var screenOn = true; private set
    /** The network underneath, with mobile data split into 5G and the rest. */
    val net: NetType get() = if (baseNet == NetType.MOBILE && (forced5g ?: on5g)) NetType.MOBILE_5G else baseNet
    @Volatile private var baseNet = NetType.OTHER
    /** The status bar shows 5G on the SIM that carries mobile data. Needs phone access to know. */
    @Volatile private var on5g = false
    @Volatile var dnsServers: List<IpAddr> = emptyList(); private set
    @Volatile var privateDnsActive = false; private set
    /** The Private DNS server the person chose in Android's settings, when one is set and working. */
    @Volatile var privateDnsName: String? = null; private set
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

    // Tracker Map leaves itself out of its own VPN, so its default network is the real one that
    // Android sends traffic over (Wi-Fi or mobile data), not the VPN.
    @Volatile private var defaultNetwork: Network? = null
    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { defaultNetwork = network; recompute() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { defaultNetwork = network; recompute() }
        }
        override fun onLost(network: Network) { if (defaultNetwork == network) defaultNetwork = null; recompute() }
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
        runCatching { cm.registerDefaultNetworkCallback(defaultCallback) }
    }

    // --- 5G, from the same signal the status bar uses -------------------------------------------

    private val tmBase = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager?
    private val telephonyExecutor by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "tm-5g").apply { isDaemon = true } } }
    private var listeningSub = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    private var listening: Any? = null

    private fun hasPhoneAccess() = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts or moves the 5G watch: when phone access is granted and the person turned on "unlimited 5G",
     * and again when the data SIM changes on a dual-SIM phone. Safe to call often.
     */
    @Volatile private var want5g = false

    @Synchronized fun refreshTelephony(wanted: Boolean) {
        want5g = wanted
        val tm = tmBase ?: return
        val sub = SubscriptionManager.getDefaultDataSubscriptionId()
        if (!wanted || !hasPhoneAccess()) { stopTelephony(); return }
        if (listening != null && sub == listeningSub) return
        stopTelephony()
        val t = if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) tm.createForSubscriptionId(sub) else tm
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val cb = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                    override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) { on5g = is5g(info.networkType, info.overrideNetworkType) }
                }
                t.registerTelephonyCallback(telephonyExecutor, cb)
                listening = t to cb
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener(telephonyExecutor) {
                    override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) { on5g = is5g(info.networkType, info.overrideNetworkType) }
                    override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
                        if (Build.VERSION.SDK_INT < 30) on5g = networkType == TelephonyManager.NETWORK_TYPE_NR
                    }
                }
                @Suppress("DEPRECATION")
                val events = if (Build.VERSION.SDK_INT >= 30) PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED else PhoneStateListener.LISTEN_DATA_CONNECTION_STATE
                @Suppress("DEPRECATION")
                t.listen(l, events)
                listening = t to l
            }
            listeningSub = sub
        }.onFailure { listening = null; on5g = false }
    }

    @Synchronized private fun stopTelephony() {
        when (val l = listening) {
            is Pair<*, *> -> runCatching {
                val t = l.first as TelephonyManager
                if (Build.VERSION.SDK_INT >= 31 && l.second is TelephonyCallback) t.unregisterTelephonyCallback(l.second as TelephonyCallback)
                else @Suppress("DEPRECATION") t.listen(l.second as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
            }
        }
        listening = null; listeningSub = SubscriptionManager.INVALID_SUBSCRIPTION_ID; on5g = false
    }

    fun stop() {
        stopTelephony()
        runCatching { context.unregisterReceiver(screenReceiver) }
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        runCatching { cm.unregisterNetworkCallback(defaultCallback) }
        networks.clear()
    }

    private fun recompute() {
        val entries = networks.values.filter { it.first != null }
        fun Pair<NetworkCapabilities?, LinkProperties?>.isWifi() =
            first!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || first!!.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        fun Pair<NetworkCapabilities?, LinkProperties?>.isCell() = first!!.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        fun Pair<NetworkCapabilities?, LinkProperties?>.validated() = first!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        // 1. The network Android actually uses. 2. Otherwise a working (validated) one, Wi-Fi first,
        // because a Wi-Fi with no internet (a hotspot that dropped, a captive portal) is often still "connected".
        val fromDefault = defaultNetwork?.let { networks[it] }?.takeIf { it.first != null }
        val active = fromDefault
            ?: entries.firstOrNull { it.isWifi() && it.validated() }
            ?: entries.firstOrNull { it.isCell() && it.validated() }
            ?: entries.firstOrNull { it.isCell() }
            ?: entries.firstOrNull()
        val wifi = active?.takeIf { it.isWifi() }
        val cell = active?.takeIf { it.isCell() }
        baseNet = when {
            active == null -> NetType.NONE
            // Another phone's hotspot or a pay-per-use Wi-Fi: Android marks it metered.
            active === wifi -> if (active.first!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) NetType.WIFI else NetType.WIFI_METERED
            active === cell -> if (active.first!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)) NetType.MOBILE else NetType.MOBILE_ROAMING
            else -> NetType.OTHER
        }
        if (baseNet == NetType.MOBILE && want5g) runCatching { refreshTelephony(true) }  // the data SIM may have changed
        val lp = active?.second
        dnsServers = lp?.dnsServers?.map { IpAddr.of(it) }?.filter { !it.isV6 || !it.toString().startsWith("fe80") }.orEmpty()
        privateDnsActive = lp?.isPrivateDnsActive == true && lp.privateDnsServerName != null
        privateDnsName = if (privateDnsActive) lp?.privateDnsServerName?.lowercase() else null
    }

    companion object {
        /** NR is 5G on its own; the overrides are 5G next to 4G (NSA) and 5G+ (mmWave or carrier aggregation). */
        fun is5g(networkType: Int, overrideType: Int) =
            networkType == TelephonyManager.NETWORK_TYPE_NR || overrideType == 3 || overrideType == 4 || overrideType == 5

        /** Tests only: pretends the phone is (or isn't) on 5G. Emulators can't show 5G. */
        @Volatile var forced5g: Boolean? = null
    }
}
