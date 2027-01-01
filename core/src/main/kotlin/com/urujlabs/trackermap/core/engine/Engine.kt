package com.urujlabs.trackermap.core.engine

import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.net.IpPacket
import com.urujlabs.trackermap.core.net.IpProto
import com.urujlabs.trackermap.core.net.PacketBuilder
import com.urujlabs.trackermap.core.net.TcpFlags
import com.urujlabs.trackermap.core.proto.Dns
import com.urujlabs.trackermap.core.proto.SniffResult
import com.urujlabs.trackermap.core.proto.Sniffer
import com.urujlabs.trackermap.core.util.ByteQueue
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.random.Random

data class FlowKey(val protocol: Int, val src: IpAddr, val srcPort: Int, val dst: IpAddr, val dstPort: Int)

private fun seqAdd(a: Long, n: Long) = (a + n) and 0xffffffffL
/** Signed distance a - b in 32-bit sequence space. */
private fun seqDiff(a: Long, b: Long): Int = (a - b).toInt()

/**
 * The user-space network relay. Packets that apps send into the tunnel arrive through [submit]; the engine
 * terminates each TCP connection locally, opens a real (protected) socket to the destination and copies bytes both
 * ways, building reply packets for the app. UDP is relayed datagram by datagram; DNS is parsed on the way.
 *
 * Everything runs on one thread around a NIO selector, so sessions need no locking. The tunnel is lossless in
 * practice, but the engine still keeps unacknowledged data and resends it if the app's TCP stack asks again.
 */
class Engine(
    private val config: EngineConfig,
    private val sink: PacketSink,
    private val protector: SocketProtector,
    private val uidResolver: UidResolver,
    private val upstreamDns: UpstreamDns,
    @Volatile var policy: FlowPolicy = FlowPolicy.AllowAll,
    @Volatile var observer: FlowObserver = object : FlowObserver {},
    @Volatile var tap: PacketTap? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = Logger.getLogger("TrackerMapEngine")
    private val selector: Selector = Selector.open()
    private val inbox = ConcurrentLinkedQueue<ByteArray>()
    private val inboxSize = java.util.concurrent.atomic.AtomicInteger(0)
    /** Packets dropped because the engine fell behind (apps' TCP stacks resend them). */
    @Volatile var dropped = 0L; private set
    private val wakePending = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val nextFlowId = AtomicLong(1)
    private var thread: Thread? = null

    private val tcp = HashMap<FlowKey, TcpSession>()
    private val udp = HashMap<FlowKey, UdpSession>()
    val dnsCache = DnsCache()

    private val readBuf = ByteBuffer.allocate(65_535)
    private var lastStats = 0L
    private var lastSweep = 0L

    /** Live counts, readable from any thread (for the notification and debug screen). */
    @Volatile var activeTcp = 0; private set
    @Volatile var activeUdp = 0; private set

    fun start() {
        check(running.compareAndSet(false, true)) { "already running" }
        thread = Thread(::loop, "tracker-engine").apply { isDaemon = true; start() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        selector.wakeup()
        thread?.join(3_000)
    }

    /** Hands a packet read from the tunnel to the engine. Copies [len] bytes, so [buf] may be reused. Thread-safe. */
    fun submit(buf: ByteArray, len: Int) {
        // Never let a flood (or a stalled engine) eat the phone's memory: past the cap, drop like a
        // full router queue would. TCP resends; UDP apps expect loss.
        if (inboxSize.get() >= MAX_QUEUED_PACKETS) { dropped++; return }
        inboxSize.incrementAndGet()
        inbox.add(buf.copyOf(len))
        if (wakePending.compareAndSet(false, true)) selector.wakeup()
    }

    /** Reads packets from [input] until it closes or the engine stops. Blocks; run it on its own thread. */
    fun pumpTun(input: InputStream) {
        val buf = ByteArray(config.mtu + 100)
        while (running.get()) {
            val n = try { input.read(buf) } catch (_: IOException) { -1 }
            if (n < 0) break
            if (n > 0) submit(buf, n)
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private fun loop() {
        try {
            while (running.get()) {
                selector.select(250)
                wakePending.set(false)
                while (true) {
                    val pkt = inbox.poll() ?: break
                    inboxSize.decrementAndGet()
                    try {
                        handleFromApp(pkt)
                    } catch (e: Exception) {
                        log.log(Level.WARNING, "packet handling failed", e)
                    }
                }
                val keys = selector.selectedKeys().iterator()
                while (keys.hasNext()) {
                    val k = keys.next()
                    keys.remove()
                    // One misbehaving connection (or observer) must never take the whole relay down.
                    when (val s = k.attachment()) {
                        is TcpSession -> guard("tcp io") { if (k.isValid) s.onReady(k) else s.close(resetApp = true) }
                        is UdpSession -> guard("udp io") { if (k.isValid) s.onReadable() else s.close() }
                    }
                }
                val now = clock()
                tcp.values.toList().forEach { s -> guard("tcp timer") { s.onTimer(now) } }
                if (now - lastStats >= config.statsIntervalMs) {
                    lastStats = now
                    guard("stats") { reportStats() }
                }
                if (now - lastSweep >= 5_000) {
                    lastSweep = now
                    guard("sweep") { sweep(now) }
                }
                activeTcp = tcp.size
                activeUdp = udp.size
            }
        } finally {
            tcp.values.toList().forEach { it.close(resetApp = false) }
            udp.values.toList().forEach { it.close() }
            try { selector.close() } catch (_: IOException) {}
        }
    }

    private inline fun guard(what: String, block: () -> Unit) {
        try { block() } catch (e: Exception) { log.log(Level.WARNING, "$what failed", e) }
    }

    private fun emit(pkt: ByteArray) {
        tap?.onPacket(pkt, 0, pkt.size, false, clock())
        try {
            sink.write(pkt, 0, pkt.size)
        } catch (e: IOException) {
            log.log(Level.WARNING, "tunnel write failed, stopping", e)
            running.set(false)
        }
    }

    private fun handleFromApp(raw: ByteArray) {
        tap?.onPacket(raw, 0, raw.size, true, clock())
        val p = IpPacket.parse(raw) ?: return
        when (p.protocol) {
            IpProto.TCP -> handleTcp(p)
            IpProto.UDP -> handleUdp(p)
            // ICMP can't be relayed without raw sockets; ping simply won't work while the VPN is on.
        }
    }

    private fun isVirtualDns(ip: IpAddr) = config.virtualDns.any { it == ip }

    /** Where to really connect: queries sent to our virtual DNS address go to the network's resolver. */
    private fun target(dst: IpAddr, port: Int): InetSocketAddress {
        if (isVirtualDns(dst)) {
            val servers = upstreamDns.servers().ifEmpty { FALLBACK_DNS }
            val pick = servers.firstOrNull { it.isV4 == dst.isV4 } ?: servers.first()
            return InetSocketAddress(pick.toInet(), config.upstreamDnsPort)
        }
        return InetSocketAddress(dst.toInet(), port)
    }

    private fun reportStats() {
        val obs = observer
        for (s in tcp.values) s.reportProgress(obs)
        for (s in udp.values) s.reportProgress(obs)
    }

    private fun sweep(now: Long) {
        for (s in tcp.values.toList()) {
            val idle = now - s.lastActivity
            val halfClosed = s.appFin || s.serverEof
            when {
                s.state == TcpState.CONNECTING && now - s.createdAt > config.connectTimeoutMs -> s.close(resetApp = true)
                halfClosed && idle > 60_000 -> s.close(resetApp = true)
                idle > config.tcpIdleTimeoutMs -> s.close(resetApp = true)
            }
        }
        for (s in udp.values.toList()) {
            val limit = if (s.isDns) config.dnsIdleTimeoutMs else config.udpIdleTimeoutMs
            if (now - s.lastActivity > limit) s.close()
        }
    }

    // ---------------------------------------------------------------------------------------------- TCP ----

    private enum class TcpState { CONNECTING, ESTABLISHED, CLOSED }

    private fun handleTcp(p: IpPacket) {
        val key = FlowKey(IpProto.TCP, p.src, p.srcPort, p.dst, p.dstPort)
        val s = tcp[key]
        if (s == null) {
            if (p.has(TcpFlags.SYN) && !p.has(TcpFlags.ACK)) openTcp(p, key)
            else if (!p.has(TcpFlags.RST)) resetUnknown(p)
            return
        }
        s.onPacket(p)
    }

    /** Replies with RST to a segment that belongs to no session (e.g. after the VPN restarted). */
    private fun resetUnknown(p: IpPacket) {
        val segLen = p.payloadLength.toLong() + (if (p.has(TcpFlags.SYN)) 1 else 0) + (if (p.has(TcpFlags.FIN)) 1 else 0)
        val pkt = if (p.has(TcpFlags.ACK)) {
            PacketBuilder.tcp(p.dst, p.src, p.dstPort, p.srcPort, p.ack, 0, TcpFlags.RST, 0)
        } else {
            PacketBuilder.tcp(p.dst, p.src, p.dstPort, p.srcPort, 0, seqAdd(p.seq, segLen), TcpFlags.RST or TcpFlags.ACK, 0)
        }
        emit(pkt)
    }

    private fun openTcp(p: IpPacket, key: FlowKey) {
        if (tcp.size >= config.maxSessions) {
            // Full: drop the connection that has been idle longest, so a new one (a page the person just opened)
            // still works. Only refuse when every slot is busy right now.
            val idlest = tcp.values.minByOrNull { it.lastActivity }
            if (idlest == null || clock() - idlest.lastActivity < 1_000) { resetUnknown(p); return }
            idlest.close(resetApp = true)
        }
        val now = clock()
        val uid = uidResolver.resolve(IpProto.TCP, p.src, p.srcPort, p.dst, p.dstPort)
        val dnsName = if (isVirtualDns(p.dst)) null else dnsCache.lookup(p.dst, now)
        val verdict = policy.onConnect(uid, IpProto.TCP, p.dst, p.dstPort, dnsName)
        val flowId = nextFlowId.getAndIncrement()
        observer.onFlowStart(
            FlowStart(flowId, uid, IpProto.TCP, p.src, p.srcPort, p.dst, p.dstPort, dnsName,
                if (dnsName != null) HostSource.DNS else HostSource.NONE, now, verdict == Verdict.BLOCK)
        )
        if (verdict == Verdict.BLOCK) {
            resetUnknown(p)
            observer.onFlowEnd(flowId, 0, 0, now)
            return
        }
        val s = TcpSession(key, flowId, uid, now)
        s.host = dnsName
        s.clientNext = seqAdd(p.seq, 1)
        s.appWindow = p.window
        val ourMss = config.mtu - (if (p.src.isV4) 40 else 60)
        s.ourMss = ourMss
        s.mss = minOf(if (p.mssOption > 0) p.mssOption else 536, ourMss)
        tcp[key] = s
        try {
            val ch = SocketChannel.open()
            s.channel = ch
            ch.configureBlocking(false)
            ch.socket().tcpNoDelay = true
            if (!protector.protect(ch.socket())) throw IOException("protect failed")
            val connected = ch.connect(target(p.dst, p.dstPort))
            s.selKey = ch.register(selector, SelectionKey.OP_CONNECT, s)
            if (connected) s.onConnected()
        } catch (e: Exception) {
            s.close(resetApp = true)
        }
    }

    private inner class TcpSession(val key: FlowKey, val flowId: Long, val uid: Int, val createdAt: Long) {
        var state = TcpState.CONNECTING
        var channel: SocketChannel? = null
        var selKey: SelectionKey? = null
        var host: String? = null

        // Sequence state, from the engine's point of view as "the server".
        var clientNext = 0L          // next sequence number expected from the app
        val ourIsn = Random.nextLong(0, 0xffffffffL)
        var ourNext = 0L             // next sequence number we will send
        var appAcked = 0L            // oldest byte the app has not acknowledged
        var sentData = 0             // bytes of toApp already sent (unacknowledged)
        var appWindow = 65_535
        var mss = 536
        var ourMss = 1460

        val toServer = ByteQueue(64 * 1024)
        val toApp = ByteQueue(256 * 1024)

        var appFin = false
        var serverEof = false
        var finSent = false
        var finAcked = false
        var outputShut = false
        var advertisedWindow = 65_535

        var lastActivity = createdAt
        var lastAckProgress = createdAt
        var rto = 1_000L
        var retries = 0
        var dupAcks = 0

        private var sniffBuf: ByteArray? = ByteArray(0)
        var up = 0L; var down = 0L
        private var upReported = 0L; private var downReported = 0L

        fun ourWindow() = minOf(toServer.free, 65_535)

        fun send(flags: Int, seq: Long = ourNext, payload: ByteArray? = null, len: Int = 0, mssOpt: Int = 0) {
            val w = ourWindow()
            advertisedWindow = w
            emit(PacketBuilder.tcp(key.dst, key.src, key.dstPort, key.srcPort, seq, clientNext, flags, w,
                payload, 0, len, mssOpt))
        }

        fun sendAck() = send(TcpFlags.ACK)

        fun onConnected() {
            state = TcpState.ESTABLISHED
            ourNext = seqAdd(ourIsn, 1)
            appAcked = ourNext
            send(TcpFlags.SYN or TcpFlags.ACK, seq = ourIsn, mssOpt = ourMss)
            updateInterest()
        }

        fun onPacket(p: IpPacket) {
            lastActivity = clock()
            if (p.has(TcpFlags.RST)) {
                close(resetApp = false)
                return
            }
            if (p.has(TcpFlags.SYN)) {
                // A retransmitted SYN: repeat our SYN-ACK if the server already answered.
                if (state == TcpState.ESTABLISHED && seqDiff(ourNext, seqAdd(ourIsn, 1)) == 0) {
                    send(TcpFlags.SYN or TcpFlags.ACK, seq = ourIsn, mssOpt = ourMss)
                }
                return
            }
            if (state != TcpState.ESTABLISHED) return
            if (p.has(TcpFlags.ACK)) onAck(p.ack, p.window, p.payloadLength == 0 && !p.has(TcpFlags.FIN))
            if (state == TcpState.CLOSED) return
            if (p.payloadLength > 0) onData(p)
            if (state == TcpState.CLOSED) return
            if (p.has(TcpFlags.FIN)) onFin(p)
            if (state == TcpState.CLOSED) return
            flushToServer()
            pump()
            maybeFinish()
        }

        private fun onAck(ack: Long, window: Int, pureAck: Boolean) {
            appWindow = window
            val advance = seqDiff(ack, appAcked)
            val outstanding = sentData + (if (finSent && !finAcked) 1 else 0)
            if (advance > 0 && advance <= outstanding) {
                val dataAcked = minOf(advance, sentData)
                toApp.drop(dataAcked)
                sentData -= dataAcked
                if (advance > dataAcked) finAcked = true
                appAcked = ack
                lastAckProgress = clock()
                retries = 0
                rto = 1_000
                dupAcks = 0
                updateInterest()
            } else if (advance == 0 && pureAck && sentData > 0) {
                if (++dupAcks == 3) retransmit()
            }
        }

        private fun onData(p: IpPacket) {
            val d = seqDiff(p.seq, clientNext)
            var off = p.payloadOffset
            var len = p.payloadLength
            if (d > 0) { // a gap: something before this was lost; ask again
                sendAck()
                return
            }
            if (d < 0) { // starts with bytes we already have
                if (-d >= len) { sendAck(); return }
                off += -d
                len -= -d
            }
            if (outputShut) { sendAck(); return }
            val n = toServer.write(p.buf, off, len)
            if (n > 0) {
                clientNext = seqAdd(clientNext, n.toLong())
                up += n
                sniff(p.buf, off, n)
                if (state == TcpState.CLOSED) return
            }
            sendAck()
        }

        private fun sniff(buf: ByteArray, off: Int, n: Int) {
            val prev = sniffBuf ?: return
            val joined = if (prev.isEmpty()) buf.copyOfRange(off, off + n) else prev + buf.copyOfRange(off, off + n)
            when (val r = Sniffer.sniff(joined, joined.size)) {
                SniffResult.NeedMore -> sniffBuf = if (joined.size >= Sniffer.MAX_BYTES) null else joined
                SniffResult.Unknown -> sniffBuf = null
                is SniffResult.Host -> {
                    sniffBuf = null
                    host = r.host
                    val verdict = policy.onHost(uid, r.host)
                    val source = if (r.protocol.startsWith("HTTP")) HostSource.HTTP_HOST else HostSource.TLS_SNI
                    val label = if (r.encryptedHello) "${r.protocol}+ECH" else r.protocol
                    observer.onFlowHost(flowId, r.host, source, label, verdict == Verdict.BLOCK)
                    if (verdict == Verdict.BLOCK) close(resetApp = true)
                }
            }
        }

        private fun onFin(p: IpPacket) {
            val finSeq = seqAdd(p.seq, p.payloadLength.toLong())
            if (!appFin && seqDiff(finSeq, clientNext) == 0) {
                appFin = true
                clientNext = seqAdd(clientNext, 1)
                sendAck()
            } else if (appFin) {
                sendAck() // retransmitted FIN
            }
        }

        fun flushToServer() {
            val ch = channel ?: return
            if (state != TcpState.ESTABLISHED) return
            val before = advertisedWindow
            try {
                toServer.writeTo(ch)
                if (toServer.isEmpty() && appFin && !outputShut) {
                    ch.shutdownOutput()
                    outputShut = true
                }
            } catch (e: IOException) {
                close(resetApp = true)
                return
            }
            // Tell the app there's room again if we had squeezed its window.
            if (before < mss && ourWindow() >= mss) sendAck()
            updateInterest()
        }

        /** Sends as much buffered server data as the app's window allows, then our FIN if the server is done. */
        fun pump() {
            if (state != TcpState.ESTABLISHED) return
            while (sentData < toApp.size) {
                val room = appWindow - sentData
                if (room <= 0) break
                val n = minOf(mss, toApp.size - sentData, room)
                val payload = ByteArray(n)
                toApp.peek(sentData, payload, 0, n)
                if (sentData == 0) lastAckProgress = clock()
                send(TcpFlags.ACK or TcpFlags.PSH, payload = payload, len = n)
                sentData += n
                ourNext = seqAdd(ourNext, n.toLong())
            }
            if (serverEof && !finSent && sentData == toApp.size) {
                if (sentData == 0) lastAckProgress = clock()
                send(TcpFlags.FIN or TcpFlags.ACK)
                ourNext = seqAdd(ourNext, 1)
                finSent = true
            }
        }

        private fun retransmit() {
            // Go back to the oldest unacknowledged byte and send again.
            ourNext = appAcked
            sentData = 0
            if (finSent && !finAcked) finSent = false
            dupAcks = 0
            lastAckProgress = clock()
            pump()
        }

        fun onTimer(now: Long) {
            if (state != TcpState.ESTABLISHED) return
            val outstanding = sentData > 0 || (finSent && !finAcked)
            if (outstanding && now - lastAckProgress > rto) {
                if (++retries > 8) {
                    close(resetApp = true)
                    return
                }
                rto = minOf(rto * 2, 8_000)
                retransmit()
            }
        }

        private fun maybeFinish() {
            if (appFin && finSent && finAcked && toServer.isEmpty()) close(resetApp = false)
        }

        fun onReady(k: SelectionKey) {
            if (!k.isValid) return
            val ch = channel ?: return
            try {
                if (k.isConnectable) {
                    if (ch.finishConnect()) onConnected() else return
                }
                if (k.isValid && k.isWritable) flushToServer()
                if (state == TcpState.CLOSED) return
                if (k.isValid && k.isReadable) {
                    var gotData = false
                    while (toApp.free > 0) {
                        val n = toApp.readFrom(ch)
                        if (n > 0) { down += n; gotData = true; continue }
                        if (n < 0) serverEof = true
                        break
                    }
                    if (gotData || serverEof) {
                        lastActivity = clock()
                        pump()
                    }
                    updateInterest()
                    maybeFinish()
                }
            } catch (e: IOException) {
                close(resetApp = true)
            }
        }

        fun updateInterest() {
            val k = selKey ?: return
            if (!k.isValid) return
            var ops = 0
            if (state == TcpState.CONNECTING) ops = SelectionKey.OP_CONNECT
            else {
                if (!serverEof && toApp.free > 0) ops = ops or SelectionKey.OP_READ
                if (!toServer.isEmpty()) ops = ops or SelectionKey.OP_WRITE
            }
            k.interestOps(ops)
        }

        fun reportProgress(obs: FlowObserver) {
            val du = up - upReported
            val dd = down - downReported
            if (du != 0L || dd != 0L) {
                upReported = up
                downReported = down
                obs.onFlowProgress(flowId, du, dd)
            }
        }

        fun close(resetApp: Boolean) {
            if (state == TcpState.CLOSED) return
            if (resetApp) {
                emit(PacketBuilder.tcp(key.dst, key.src, key.dstPort, key.srcPort, ourNext, clientNext,
                    TcpFlags.RST or TcpFlags.ACK, 0))
            }
            state = TcpState.CLOSED
            selKey?.cancel()
            try { channel?.close() } catch (_: IOException) {}
            tcp.remove(key)
            reportProgress(observer)
            observer.onFlowEnd(flowId, up, down, clock())
        }
    }

    // ---------------------------------------------------------------------------------------------- UDP ----

    private fun handleUdp(p: IpPacket) {
        val key = FlowKey(IpProto.UDP, p.src, p.srcPort, p.dst, p.dstPort)
        val isDns = p.dstPort == 53
        if (!isDns && p.dstPort == 443 && config.blockQuic) return
        var s = udp[key]
        if (s == null) {
            if (udp.size >= config.maxSessions) {
                // Full (an app spraying UDP): drop the idlest non-DNS session, so DNS for every app keeps working.
                val idlest = udp.values.filter { it.key.dstPort != 53 }.minByOrNull { it.lastActivity }
                    ?: udp.values.minByOrNull { it.lastActivity }
                if (idlest == null || (!isDns && clock() - idlest.lastActivity < 1_000)) return
                idlest.close()
            }
            s = openUdp(p, key, isDns) ?: return
        }
        s.lastActivity = clock()
        if (s.blocked) return
        if (isDns) {
            val q = Dns.parse(p.buf, p.payloadOffset, p.payloadLength)
            val name = q?.queryName
            if (name != null && policy.onDnsQuery(s.uid, name) == Verdict.BLOCK) {
                // Record before answering, so anyone who sees the reply also sees the record.
                observer.onDns(s.uid, name, emptyList(), emptyList(), true, clock())
                val reply = Dns.buildBlockedResponse(p.buf, p.payloadOffset, p.payloadLength)
                if (reply != null) emit(PacketBuilder.udp(key.dst, key.src, key.dstPort, key.srcPort, reply))
                return
            }
        }
        try {
            s.channel.write(ByteBuffer.wrap(p.buf, p.payloadOffset, p.payloadLength))
            s.up += p.payloadLength
        } catch (e: IOException) {
            s.close()
        }
    }

    private fun openUdp(p: IpPacket, key: FlowKey, isDns: Boolean): UdpSession? {
        val now = clock()
        val uid = uidResolver.resolve(IpProto.UDP, p.src, p.srcPort, p.dst, p.dstPort)
        val flowId = nextFlowId.getAndIncrement()
        var blocked = false
        if (!isDns) {
            val host = dnsCache.lookup(p.dst, now)
            blocked = policy.onConnect(uid, IpProto.UDP, p.dst, p.dstPort, host) == Verdict.BLOCK
            observer.onFlowStart(FlowStart(flowId, uid, IpProto.UDP, p.src, p.srcPort, p.dst, p.dstPort, host,
                if (host != null) HostSource.DNS else HostSource.NONE, now, blocked))
        }
        return try {
            val ch = DatagramChannel.open()
            ch.configureBlocking(false)
            if (!protector.protect(ch.socket())) throw IOException("protect failed")
            ch.connect(target(p.dst, p.dstPort))
            val s = UdpSession(key, flowId, uid, isDns, ch, now)
            s.blocked = blocked
            s.selKey = ch.register(selector, SelectionKey.OP_READ, s)
            udp[key] = s
            s
        } catch (e: Exception) {
            if (!isDns) observer.onFlowEnd(flowId, 0, 0, now)
            null
        }
    }

    private inner class UdpSession(
        val key: FlowKey, val flowId: Long, val uid: Int, val isDns: Boolean,
        val channel: DatagramChannel, createdAt: Long,
    ) {
        var selKey: SelectionKey? = null
        var blocked = false
        var lastActivity = createdAt
        var up = 0L; var down = 0L
        private var upReported = 0L; private var downReported = 0L
        private var closed = false

        fun onReadable() {
            try {
                while (true) {
                    readBuf.clear()
                    val n = channel.read(readBuf)
                    if (n <= 0) break
                    lastActivity = clock()
                    down += n
                    val data = readBuf.array()
                    if (isDns) onDnsResponse(data, n)
                    emit(PacketBuilder.udp(key.dst, key.src, key.dstPort, key.srcPort, data, 0, n))
                }
            } catch (e: IOException) {
                close()
            }
        }

        private fun onDnsResponse(data: ByteArray, n: Int) {
            val msg = Dns.parse(data, 0, n) ?: return
            val name = msg.queryName ?: return
            val now = clock()
            for (a in msg.answers) {
                val ip = a.address ?: continue
                dnsCache.put(ip, name, a.ttl, now)
            }
            observer.onDns(uid, name, msg.addresses, msg.answers.mapNotNull { it.cname }, false, now)
        }

        fun reportProgress(obs: FlowObserver) {
            if (isDns) return
            val du = up - upReported
            val dd = down - downReported
            if (du != 0L || dd != 0L) {
                upReported = up
                downReported = down
                obs.onFlowProgress(flowId, du, dd)
            }
        }

        fun close() {
            if (closed) return
            closed = true
            selKey?.cancel()
            try { channel.close() } catch (_: IOException) {}
            udp.remove(key)
            if (!isDns) {
                reportProgress(observer)
                observer.onFlowEnd(flowId, up, down, clock())
            }
        }
    }

    companion object {
        val FALLBACK_DNS = listOf(IpAddr.parse("1.1.1.1")!!, IpAddr.parse("8.8.8.8")!!)
        /** About 30 MB of 1500-byte packets: far beyond what a phone sends while the engine keeps up. */
        const val MAX_QUEUED_PACKETS = 20_000
    }
}
