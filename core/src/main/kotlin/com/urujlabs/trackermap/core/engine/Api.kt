package com.urujlabs.trackermap.core.engine

import com.urujlabs.trackermap.core.net.IpAddr
import java.net.DatagramSocket
import java.net.Socket

/** Where the engine writes packets destined for apps (the tun device on Android). */
fun interface PacketSink {
    fun write(packet: ByteArray, off: Int, len: Int)
}

/**
 * Marks our own outgoing sockets so they bypass the VPN (VpnService.protect on Android).
 * Without this, our relayed traffic would loop back into the tunnel.
 */
interface SocketProtector {
    fun protect(socket: Socket): Boolean
    fun protect(socket: DatagramSocket): Boolean

    object None : SocketProtector {
        override fun protect(socket: Socket) = true
        override fun protect(socket: DatagramSocket) = true
    }
}

/** Finds the Android app (uid) that owns a connection. Returns [UNKNOWN_UID] when it can't tell. */
fun interface UidResolver {
    fun resolve(protocol: Int, src: IpAddr, srcPort: Int, dst: IpAddr, dstPort: Int): Int

    companion object {
        const val UNKNOWN_UID = -1
    }
}

enum class Verdict { ALLOW, BLOCK }

/** Decides whether a flow may go out. Called on the engine thread, so it must be fast (no I/O). */
interface FlowPolicy {
    /** At connection start. [host] is the name from DNS if we already know it. */
    fun onConnect(uid: Int, protocol: Int, dst: IpAddr, dstPort: Int, host: String?): Verdict = Verdict.ALLOW
    /** Once a name is read from the TLS/HTTP handshake. Blocking here resets the connection. */
    fun onHost(uid: Int, host: String): Verdict = Verdict.ALLOW
    /** For each DNS question. Blocking answers 0.0.0.0 / :: without asking the real server. */
    fun onDnsQuery(uid: Int, name: String): Verdict = Verdict.ALLOW

    object AllowAll : FlowPolicy
}

enum class HostSource { DNS, TLS_SNI, HTTP_HOST, NONE }

data class FlowStart(
    val flowId: Long,
    val uid: Int,
    val protocol: Int,
    val src: IpAddr,
    val srcPort: Int,
    val dst: IpAddr,
    val dstPort: Int,
    val host: String?,
    val hostSource: HostSource,
    val startedAtMs: Long,
    val blocked: Boolean,
)

/**
 * Receives what the engine sees. Called on the engine thread: implementations must only queue the
 * data and return, never block or do I/O.
 */
interface FlowObserver {
    fun onFlowStart(flow: FlowStart) {}
    fun onFlowHost(flowId: Long, host: String, source: HostSource, protocolLabel: String, blocked: Boolean) {}
    /** Byte counters since the previous call for this flow. Sent about every [EngineConfig.statsIntervalMs]. */
    fun onFlowProgress(flowId: Long, upDelta: Long, downDelta: Long) {}
    fun onFlowEnd(flowId: Long, totalUp: Long, totalDown: Long, endedAtMs: Long) {}
    fun onDns(uid: Int, name: String, answers: List<IpAddr>, cnames: List<String>, blocked: Boolean, atMs: Long) {}
}

/** Gives the DNS servers to use for queries sent to the tunnel's virtual DNS address. */
fun interface UpstreamDns {
    fun servers(): List<IpAddr>
}

data class EngineConfig(
    /** The DNS address we hand to Android for the VPN. Queries to it go to [UpstreamDns]. */
    val virtualDns: List<IpAddr>,
    /** Drop QUIC (UDP 443) so apps fall back to TCP, where we can read the server name. */
    val blockQuic: Boolean = true,
    val mtu: Int = 1500,
    val statsIntervalMs: Long = 2_000,
    val tcpIdleTimeoutMs: Long = 30 * 60_000,
    val udpIdleTimeoutMs: Long = 60_000,
    val dnsIdleTimeoutMs: Long = 15_000,
    val connectTimeoutMs: Long = 20_000,
    val maxSessions: Int = 4_096,
    /** Port of the real resolvers. Always 53 on a phone; tests point it elsewhere. */
    val upstreamDnsPort: Int = 53,
)

/** Optional raw packet tap for PCAP export. [fromApp] is true for packets the app sent. */
fun interface PacketTap {
    fun onPacket(buf: ByteArray, off: Int, len: Int, fromApp: Boolean, atMs: Long)
}
