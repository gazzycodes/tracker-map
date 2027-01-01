package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.engine.Engine
import com.urujlabs.trackermap.core.engine.EngineConfig
import com.urujlabs.trackermap.core.engine.FlowObserver
import com.urujlabs.trackermap.core.engine.FlowPolicy
import com.urujlabs.trackermap.core.engine.FlowStart
import com.urujlabs.trackermap.core.engine.HostSource
import com.urujlabs.trackermap.core.engine.SocketProtector
import com.urujlabs.trackermap.core.engine.Verdict
import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.net.IpPacket
import com.urujlabs.trackermap.core.net.PacketBuilder
import com.urujlabs.trackermap.core.net.TcpFlags
import com.urujlabs.trackermap.core.proto.Dns
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Drives the engine with a tiny scripted TCP client (built from raw packets) against real local servers,
 * the same way an app's packets arrive from the Android tunnel.
 */
class EngineTest {
    private val app = IpAddr.parse("10.215.173.1")!!
    private val loopback = IpAddr.parse("127.0.0.1")!!
    private val virtualDns = IpAddr.parse("10.215.173.2")!!
    private val fromEngine = LinkedBlockingQueue<IpPacket>()
    private val events = CopyOnWriteArrayList<String>()
    private val starts = CopyOnWriteArrayList<FlowStart>()
    private val ended = CountDownLatch(1)
    private var totals = LongArray(2)
    private val closeables = mutableListOf<AutoCloseable>()
    private lateinit var engine: Engine

    private val observer = object : FlowObserver {
        override fun onFlowStart(flow: FlowStart) { starts += flow; events += "start uid=${flow.uid} port=${flow.dstPort} blocked=${flow.blocked}" }
        override fun onFlowHost(flowId: Long, host: String, source: HostSource, protocolLabel: String, blocked: Boolean) {
            events += "host $host $source blocked=$blocked"
        }
        override fun onFlowEnd(flowId: Long, totalUp: Long, totalDown: Long, endedAtMs: Long) {
            totals = longArrayOf(totalUp, totalDown); events += "end"; ended.countDown()
        }
        override fun onDns(uid: Int, name: String, answers: List<IpAddr>, cnames: List<String>, blocked: Boolean, atMs: Long) {
            events += "dns $name ${answers.joinToString()} blocked=$blocked"
        }
    }

    private fun startEngine(policy: FlowPolicy = FlowPolicy.AllowAll, dnsPort: Int = 53) {
        engine = Engine(
            EngineConfig(virtualDns = listOf(virtualDns), upstreamDnsPort = dnsPort),
            sink = { b, o, l -> fromEngine.add(IpPacket.parse(b.copyOfRange(o, o + l))!!) },
            protector = SocketProtector.None,
            uidResolver = { _, _, _, _, _ -> 10_123 },
            upstreamDns = { listOf(loopback) },
            policy = policy,
            observer = observer,
        )
        engine.start()
    }

    @After fun tearDown() {
        engine.stop()
        closeables.forEach { runCatching { it.close() } }
    }

    private fun send(pkt: ByteArray) = engine.submit(pkt, pkt.size)
    private val nextPort = java.util.concurrent.atomic.AtomicInteger(40_000 + Random.nextInt(1000))

    private fun next(): IpPacket = fromEngine.poll(5, TimeUnit.SECONDS) ?: error("no packet from engine; events=$events")

    /** Minimal client side of TCP: handshake, stop-and-wait sending, in-order receiving with acks. */
    private inner class Client(val serverPort: Int, val srcPort: Int = nextPort.getAndIncrement()) {
        var seq = 1_000L
        var rcvNext = 0L
        val received = ByteArrayOutputStream()
        var finReceived = false

        fun tcp(flags: Int, payload: ByteArray = ByteArray(0)) =
            send(PacketBuilder.tcp(app, loopback, srcPort, serverPort, seq, rcvNext, flags, 65_535, payload, 0, payload.size))

        fun connect(): IpPacket {
            send(PacketBuilder.tcp(app, loopback, srcPort, serverPort, seq, 0, TcpFlags.SYN, 65_535, mss = 1460))
            var synAck = next()
            while (synAck.dstPort != srcPort) synAck = next() // packets for another test client
            assertTrue("expected SYN-ACK, got $synAck", synAck.has(TcpFlags.SYN) && synAck.has(TcpFlags.ACK))
            assertEquals(seq + 1, synAck.ack)
            assertTrue(PacketBuilder.verifyTransportChecksum(synAck))
            seq += 1
            rcvNext = (synAck.seq + 1) and 0xffffffffL
            tcp(TcpFlags.ACK)
            return synAck
        }

        /** Handles one packet from the engine; returns it. */
        fun handle(p: IpPacket): IpPacket {
            assertTrue(PacketBuilder.verifyTransportChecksum(p))
            if (p.payloadLength > 0 && p.seq == rcvNext) {
                received.write(p.buf, p.payloadOffset, p.payloadLength)
                rcvNext = (rcvNext + p.payloadLength) and 0xffffffffL
                tcp(TcpFlags.ACK)
            }
            if (p.has(TcpFlags.FIN) && ((p.seq + p.payloadLength) and 0xffffffffL) == rcvNext) {
                rcvNext = (rcvNext + 1) and 0xffffffffL
                finReceived = true
                tcp(TcpFlags.ACK)
            }
            return p
        }

        /** Sends [data] in MSS chunks, waiting for each to be acknowledged, while consuming echoed data. */
        fun sendAll(data: ByteArray) {
            var off = 0
            while (off < data.size) {
                val n = minOf(1400, data.size - off)
                tcp(TcpFlags.ACK or TcpFlags.PSH, data.copyOfRange(off, off + n))
                val want = seq + n
                while (true) {
                    val p = handle(next())
                    if (p.has(TcpFlags.RST)) error("reset")
                    if (p.has(TcpFlags.ACK) && p.ack == want) break
                }
                seq = want
                off += n
            }
        }

        fun receiveUntil(bytes: Int) {
            while (received.size() < bytes) handle(next())
        }
    }

    private fun echoServer(): ServerSocket {
        val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        closeables += ss
        thread(isDaemon = true) {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use {
                        val buf = ByteArray(8192)
                        val input = it.getInputStream(); val output = it.getOutputStream()
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                        }
                    }
                }
            }
        }
        return ss
    }

    @Test fun tcpEchoBulkAndClose() {
        startEngine()
        val ss = echoServer()
        val c = Client(ss.localPort)
        c.connect()
        val data = Random(7).nextBytes(300_000)
        c.sendAll(data)
        c.receiveUntil(data.size)
        assertArrayEquals(data, c.received.toByteArray())
        // Client closes; the echo server closes back; engine sends FIN.
        c.tcp(TcpFlags.FIN or TcpFlags.ACK)
        c.seq += 1
        while (!c.finReceived) c.handle(next())
        assertTrue("flow did not end: $events", ended.await(5, TimeUnit.SECONDS))
        assertEquals(data.size.toLong(), totals[0])
        assertEquals(data.size.toLong(), totals[1])
        assertTrue(events.first().startsWith("start uid=10123"))
    }

    private fun clientHello(host: String): ByteArray {
        val ctx = SSLContext.getInstance("TLS"); ctx.init(null, null, null)
        val e = ctx.createSSLEngine(host, 443); e.useClientMode = true
        val p = e.sslParameters; p.serverNames = listOf(SNIHostName(host)); e.sslParameters = p
        e.beginHandshake()
        val out = ByteBuffer.allocate(e.session.packetBufferSize)
        e.wrap(ByteBuffer.allocate(0), out); out.flip()
        return ByteArray(out.remaining()).also { out.get(it) }
    }

    @Test fun sniIsReportedAndCanBeBlocked() {
        startEngine(policy = object : FlowPolicy {
            override fun onHost(uid: Int, host: String) = if (host.endsWith("doubleclick.net")) Verdict.BLOCK else Verdict.ALLOW
        })
        val ss = echoServer()
        val ok = Client(ss.localPort)
        ok.connect()
        ok.sendAll(clientHello("api.example.com"))
        assertTrue(events.any { it == "host api.example.com TLS_SNI blocked=false" })

        val bad = Client(ss.localPort)
        bad.connect()
        bad.tcp(TcpFlags.ACK or TcpFlags.PSH, clientHello("ad.doubleclick.net"))
        var sawReset = false
        repeat(5) {
            val p = fromEngine.poll(2, TimeUnit.SECONDS) ?: return@repeat
            if (p.dstPort == bad.srcPort && p.has(TcpFlags.RST)) sawReset = true
        }
        assertTrue("blocked SNI must reset; events=$events", sawReset)
    }

    @Test fun connectFailureResets() {
        startEngine()
        val port = ServerSocket(0).use { it.localPort } // closed port
        val c = Client(port)
        send(PacketBuilder.tcp(app, loopback, c.srcPort, port, 1, 0, TcpFlags.SYN, 65_535))
        val p = next()
        assertTrue(p.has(TcpFlags.RST))
    }

    @Test fun strayPacketGetsReset() {
        startEngine()
        send(PacketBuilder.tcp(app, loopback, 41_000, 443, 5, 99, TcpFlags.ACK, 65_535))
        val p = next()
        assertTrue(p.has(TcpFlags.RST))
        assertEquals(99L, p.seq)
    }

    @Test fun udpEcho() {
        startEngine()
        val sock = DatagramSocket(0, InetAddress.getByName("127.0.0.1")); closeables += sock
        thread(isDaemon = true) {
            val buf = ByteArray(2048)
            while (!sock.isClosed) {
                val dp = DatagramPacket(buf, buf.size)
                runCatching { sock.receive(dp) }.onFailure { return@thread }
                sock.send(DatagramPacket(dp.data, dp.length, dp.socketAddress))
            }
        }
        send(PacketBuilder.udp(app, loopback, 50_000, sock.localPort, "ping".toByteArray()))
        val p = next()
        assertEquals(loopback, p.src); assertEquals(app, p.dst)
        assertEquals(sock.localPort, p.srcPort); assertEquals(50_000, p.dstPort)
        assertEquals("ping", String(p.buf, p.payloadOffset, p.payloadLength))
    }

    @Test fun multicastDiscoveryIsRecordedAsUdpWithItsPort() {
        // What Spotify (SSDP) and Android (mDNS) send: the engine must record them as UDP to that address and port.
        startEngine()
        send(PacketBuilder.udp(app, IpAddr.parse("239.255.255.250")!!, 50_010, 1900, "M-SEARCH * HTTP/1.1\r\n\r\n".toByteArray()))
        send(PacketBuilder.udp(app, IpAddr.parse("224.0.0.251")!!, 50_011, 5353, ByteArray(30)))
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && starts.size < 2) Thread.sleep(20)
        val got = starts.map { "${it.protocol} ${it.dst} ${it.dstPort}" }.toSet()
        assertEquals(setOf("17 239.255.255.250 1900", "17 224.0.0.251 5353"), got)
    }

    @Test fun dnsToVirtualServerIsForwardedParsedAndCached() {
        val fake = DatagramSocket(0, InetAddress.getByName("127.0.0.1")); closeables += fake
        thread(isDaemon = true) {
            val buf = ByteArray(512)
            while (!fake.isClosed) {
                val dp = DatagramPacket(buf, buf.size)
                runCatching { fake.receive(dp) }.onFailure { return@thread }
                // Answer every A query with 203.0.113.7
                val q = buf.copyOf(dp.length)
                q[2] = 0x81.toByte(); q[3] = 0x80.toByte(); q[7] = 1
                val ans = byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4, (203).toByte(), 0, 113, 7)
                val r = q + ans
                fake.send(DatagramPacket(r, r.size, dp.socketAddress))
            }
        }
        startEngine(dnsPort = fake.localPort, policy = object : FlowPolicy {
            override fun onDnsQuery(uid: Int, name: String) = if (name == "blocked.example") Verdict.BLOCK else Verdict.ALLOW
        })
        val q = Dns.buildQuery(42, "tracker.example", Dns.TYPE_A)
        send(PacketBuilder.udp(app, virtualDns, 50_001, 53, q))
        val p = next()
        assertEquals(virtualDns, p.src)
        val m = Dns.parse(p.buf, p.payloadOffset, p.payloadLength)!!
        assertEquals(IpAddr.parse("203.0.113.7"), m.addresses.single())
        assertEquals("tracker.example", engine.dnsCache.lookup(IpAddr.parse("203.0.113.7")!!, System.currentTimeMillis()))

        val bq = Dns.buildQuery(43, "blocked.example", Dns.TYPE_A)
        send(PacketBuilder.udp(app, virtualDns, 50_002, 53, bq))
        val bp = next()
        val bm = Dns.parse(bp.buf, bp.payloadOffset, bp.payloadLength)!!
        assertEquals(IpAddr.parse("0.0.0.0"), bm.addresses.single())
        assertNotNull(events.find { it == "dns blocked.example  blocked=true" })
    }
}
