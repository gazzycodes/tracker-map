package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.engine.Engine
import com.urujlabs.trackermap.core.engine.EngineConfig
import com.urujlabs.trackermap.core.engine.FlowObserver
import com.urujlabs.trackermap.core.engine.SocketProtector
import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.net.IpPacket
import com.urujlabs.trackermap.core.net.PacketBuilder
import com.urujlabs.trackermap.core.net.TcpFlags
import com.urujlabs.trackermap.core.proto.Dns
import com.urujlabs.trackermap.core.proto.SniffResult
import com.urujlabs.trackermap.core.proto.Sniffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Property tests: whatever bytes an app (or a broken network stack, or an attacker on the phone) pushes
 * into the tunnel, the parsers never throw, never read past the buffer, and the relay keeps working.
 */
class FuzzTest {
    private val rnd = Random(20261212)
    private val a4 = IpAddr.parse("10.215.173.1")!!
    private val b4 = IpAddr.parse("142.250.183.46")!!
    private val a6 = IpAddr.parse("fd00:1:fd00:1:fd00:1:fd00:1")!!
    private val b6 = IpAddr.parse("2404:6800:4009:82b::200e")!!

    private fun clientHello(host: String): ByteArray {
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS"); ctx.init(null, null, null)
        val engine = ctx.createSSLEngine(host, 443)
        engine.useClientMode = true
        engine.sslParameters = engine.sslParameters.apply { serverNames = listOf(javax.net.ssl.SNIHostName(host)) }
        val out = java.nio.ByteBuffer.allocate(engine.session.packetBufferSize)
        engine.wrap(java.nio.ByteBuffer.allocate(0), out)
        return out.array().copyOf(out.position())
    }

    /** Valid packets of every kind we parse: the seeds that mutations start from. */
    private val seeds: List<ByteArray> by lazy {
        val hello = clientHello("graph.facebook.com")
        val http = "GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: x\r\n\r\n".toByteArray()
        val dnsQ = Dns.buildQuery(7, "app-measurement.com", Dns.TYPE_A)
        val dnsQ6 = Dns.buildQuery(8, "www.google.com", Dns.TYPE_AAAA)
        buildList {
            for ((s, d) in listOf(a4 to b4, a6 to b6)) {
                add(PacketBuilder.tcp(s, d, 40000, 443, 1, 0, TcpFlags.SYN, 65535, ByteArray(0), 0, 0, mss = 1460))
                add(PacketBuilder.tcp(s, d, 40000, 443, 2, 9, TcpFlags.ACK or TcpFlags.PSH, 65535, hello, 0, hello.size))
                add(PacketBuilder.tcp(s, d, 40001, 80, 2, 9, TcpFlags.ACK or TcpFlags.PSH, 65535, http, 0, http.size))
                add(PacketBuilder.udp(s, d, 5353, 53, dnsQ))
                add(PacketBuilder.udp(s, d, 5354, 53, dnsQ6))
                add(PacketBuilder.udp(s, d, 5000, 443, ByteArray(1200) { it.toByte() }))
            }
        }
    }

    private fun mutate(seed: ByteArray): ByteArray {
        val b = seed.copyOf()
        when (rnd.nextInt(6)) {
            0 -> repeat(1 + rnd.nextInt(8)) { val i = rnd.nextInt(b.size); b[i] = (b[i].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
            1 -> return b.copyOf(rnd.nextInt(b.size + 1)) // truncated
            2 -> repeat(1 + rnd.nextInt(4)) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            3 -> { // lie in a length field: IPv4 total length, IPv6 payload length, UDP length
                val at = listOf(2, 4, 24, 44).filter { it + 1 < b.size }.random(rnd)
                b[at] = rnd.nextInt(256).toByte(); b[at + 1] = rnd.nextInt(256).toByte()
            }
            4 -> return b + ByteArray(rnd.nextInt(64)) { rnd.nextInt(256).toByte() } // trailing junk
            else -> return ByteArray(rnd.nextInt(1600)) { rnd.nextInt(256).toByte() } // pure noise
        }
        return b
    }

    @Test fun packetParserNeverThrowsOrOverreads() {
        repeat(200_000) {
            val raw = mutate(seeds.random(rnd))
            val p = IpPacket.parse(raw) ?: return@repeat
            assertTrue("payload past end", p.payloadOffset >= 0 && p.payloadLength >= 0 && p.payloadOffset + p.payloadLength <= raw.size)
            PacketBuilder.verifyTransportChecksum(p)
        }
    }

    @Test fun dnsParserNeverThrows() {
        val dnsSeeds = listOf(
            Dns.buildQuery(1, "a.b.c.example.co.in", Dns.TYPE_A),
            Dns.buildQuery(2, "x".repeat(63) + ".com", Dns.TYPE_AAAA),
        )
        repeat(200_000) {
            val raw = mutate(dnsSeeds.random(rnd))
            val m = Dns.parse(raw)
            if (m != null) m.queryName
            Dns.buildBlockedResponse(raw, 0, raw.size)
        }
        // A compression pointer that points at itself must not loop forever.
        val loop = byteArrayOf(0, 1, 0x81.toByte(), 0x80.toByte(), 0, 1, 0, 1, 0, 0, 0, 0, 0xc0.toByte(), 12, 0, 1, 0, 1)
        Dns.parse(loop)
    }

    @Test fun snifferNeverThrowsAndKeepsRealNames() {
        val hello = clientHello("graph.facebook.com")
        assertEquals("graph.facebook.com", (Sniffer.sniff(hello, hello.size) as SniffResult.Host).host)
        val http = "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n".toByteArray()
        repeat(100_000) {
            val raw = mutate(if (rnd.nextBoolean()) hello else http)
            val r = Sniffer.sniff(raw, raw.size)
            if (r is SniffResult.Host) assertTrue(r.host, Sniffer.looksLikeHostname(r.host))
        }
        // Lengths larger than the buffer, and every prefix of a real hello.
        for (n in 0..hello.size) Sniffer.sniff(hello, n)
    }

    @Test fun relaySurvivesGarbageAndStillAnswersDns() {
        // A tiny resolver on loopback that answers every A query with 93.184.216.34.
        val server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            val buf = ByteArray(1500)
            while (!server.isClosed) {
                val pk = DatagramPacket(buf, buf.size)
                runCatching { server.receive(pk) }.getOrNull() ?: break
                val q = buf.copyOf(pk.length)
                val r = q.copyOf() + byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 93, 184.toByte(), 216.toByte(), 34)
                r[2] = 0x81.toByte(); r[3] = 0x80.toByte(); r[7] = 1
                runCatching { server.send(DatagramPacket(r, r.size, pk.socketAddress)) }
            }
        }
        val out = LinkedBlockingQueue<ByteArray>()
        val vdns = IpAddr.parse("10.215.173.2")!!
        val engine = Engine(
            EngineConfig(virtualDns = listOf(vdns), upstreamDnsPort = server.localPort, maxSessions = 64),
            sink = { b, o, l -> out.add(b.copyOfRange(o, o + l)) },
            protector = SocketProtector.None,
            uidResolver = { _, _, _, _, _ -> 10_001 },
            upstreamDns = { listOf(IpAddr.parse("127.0.0.1")!!) },
            observer = object : FlowObserver {},
        )
        engine.start()
        try {
            // Garbage aimed at unroutable test addresses so nothing leaves this machine.
            val junkDst = listOf(IpAddr.parse("192.0.2.1")!!, IpAddr.parse("2001:db8::1")!!)
            repeat(30_000) {
                val raw = mutate(seeds.random(rnd))
                if (raw.size >= 20 && (raw[0].toInt() ushr 4) == 4) junkDst[0].bytes.copyInto(raw, 16)
                if (raw.size >= 40 && (raw[0].toInt() ushr 4) == 6) junkDst[1].bytes.copyInto(raw, 24)
                engine.submit(raw, raw.size)
            }
            Thread.sleep(500)
            out.clear()
            val q = Dns.buildQuery(0x4242, "still-alive.example", Dns.TYPE_A)
            engine.submit(PacketBuilder.udp(a4, vdns, 41000, 53, q).let { it }, PacketBuilder.udp(a4, vdns, 41000, 53, q).size)
            var answered = false
            val deadline = System.currentTimeMillis() + 5_000
            while (!answered && System.currentTimeMillis() < deadline) {
                val pkt = out.poll(200, TimeUnit.MILLISECONDS) ?: continue
                val p = IpPacket.parse(pkt) ?: continue
                if (p.isUdp && p.srcPort == 53 && p.dstPort == 41000) {
                    val m = Dns.parse(p.buf, p.payloadOffset, p.payloadLength)
                    answered = m?.isResponse == true && m.queryName == "still-alive.example"
                }
            }
            assertTrue("relay stopped answering after garbage", answered)
        } finally {
            engine.stop(); server.close()
        }
    }

    @Test fun floodIsCappedNotBuffered() {
        val engine = Engine(
            EngineConfig(virtualDns = listOf(IpAddr.parse("10.215.173.2")!!)),
            sink = { _, _, _ -> }, protector = SocketProtector.None,
            uidResolver = { _, _, _, _, _ -> 1 }, upstreamDns = { emptyList() },
        )
        // Not started: nothing drains the queue, the worst case for memory.
        val pkt = ByteArray(1500)
        repeat(Engine.MAX_QUEUED_PACKETS + 5_000) { engine.submit(pkt, pkt.size) }
        assertEquals(5_000L, engine.dropped)
    }
}
