package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.net.IpAddr
import com.urujlabs.trackermap.core.net.IpPacket
import com.urujlabs.trackermap.core.net.PacketBuilder
import com.urujlabs.trackermap.core.net.TcpFlags
import com.urujlabs.trackermap.core.proto.Dns
import com.urujlabs.trackermap.core.proto.SniffResult
import com.urujlabs.trackermap.core.proto.Sniffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext

class ParsingTest {
    private val a4 = IpAddr.parse("10.215.173.1")!!
    private val b4 = IpAddr.parse("142.250.183.46")!!
    private val a6 = IpAddr.parse("fd00:1:fd00:1:fd00:1:fd00:1")!!
    private val b6 = IpAddr.parse("2404:6800:4009:82b::200e")!!

    @Test fun ipv6Formatting() {
        assertEquals("2404:6800:4009:82b::200e", b6.toString())
        assertTrue(a6.isPrivateOrLocal)
        assertFalse(b6.isPrivateOrLocal)
        assertTrue(IpAddr.parse("192.168.1.5")!!.isPrivateOrLocal)
    }

    @Test fun tcpRoundTripV4AndV6() {
        for ((s, d) in listOf(a4 to b4, a6 to b6)) {
            val payload = "hello".toByteArray()
            val raw = PacketBuilder.tcp(s, d, 40000, 443, 0xfffffff0L, 12345, TcpFlags.SYN or TcpFlags.ACK, 29200, payload, 0, payload.size, mss = 1400)
            val p = IpPacket.parse(raw)!!
            assertEquals(s, p.src); assertEquals(d, p.dst)
            assertEquals(40000, p.srcPort); assertEquals(443, p.dstPort)
            assertEquals(0xfffffff0L, p.seq); assertEquals(12345L, p.ack)
            assertTrue(p.has(TcpFlags.SYN) && p.has(TcpFlags.ACK))
            assertEquals(1400, p.mssOption)
            assertEquals("hello", String(p.buf, p.payloadOffset, p.payloadLength))
            assertTrue(PacketBuilder.verifyTransportChecksum(p))
        }
    }

    @Test fun udpRoundTrip() {
        val raw = PacketBuilder.udp(a4, b4, 5353, 53, byteArrayOf(1, 2, 3))
        val p = IpPacket.parse(raw)!!
        assertTrue(p.isUdp)
        assertEquals(3, p.payloadLength)
        assertTrue(PacketBuilder.verifyTransportChecksum(p))
    }

    @Test fun dnsQueryAndBlockedAnswer() {
        val q = Dns.buildQuery(0x1234, "graph.facebook.com", Dns.TYPE_A)
        val m = Dns.parse(q)!!
        assertEquals("graph.facebook.com", m.queryName)
        assertFalse(m.isResponse)
        val r = Dns.buildBlockedResponse(q, 0, q.size)!!
        val rm = Dns.parse(r)!!
        assertTrue(rm.isResponse)
        assertEquals(0x1234, rm.id)
        assertEquals(listOf(IpAddr.parse("0.0.0.0")), rm.addresses)
        // Never cached: Android shares one DNS cache between all apps on the VPN.
        assertEquals(0L, rm.answers.single().ttl)
    }

    @Test fun dnsAnswerWithCompressionAndCname() {
        // Hand-built response: graph.facebook.com CNAME star.c10r.facebook.com, A 157.240.16.35
        val q = Dns.buildQuery(7, "graph.facebook.com", Dns.TYPE_A)
        val out = java.io.ByteArrayOutputStream()
        out.write(q)
        val hdr = out.toByteArray()
        hdr[2] = 0x81.toByte(); hdr[3] = 0x80.toByte(); hdr[7] = 2
        val body = java.io.ByteArrayOutputStream()
        body.write(hdr)
        // CNAME record, name = pointer to 12
        val cnameTarget = byteArrayOf(4) + "star".toByteArray() + byteArrayOf(4) + "c10r".toByteArray() + byteArrayOf(0xc0.toByte(), 18)
        body.write(byteArrayOf(0xc0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0, 60, 0, cnameTarget.size.toByte()))
        body.write(cnameTarget)
        val cnameOffset = hdr.size + 12
        body.write(byteArrayOf(0xc0.toByte(), cnameOffset.toByte(), 0, 1, 0, 1, 0, 0, 1, 0, 0, 4, 157.toByte(), 240.toByte(), 16, 35))
        val m = Dns.parse(body.toByteArray())!!
        assertEquals(2, m.answers.size)
        assertEquals("star.c10r.facebook.com", m.answers[0].cname)
        assertEquals("star.c10r.facebook.com", m.answers[1].name)
        assertEquals(IpAddr.parse("157.240.16.35"), m.answers[1].address)
        assertEquals(256L, m.answers[1].ttl)
    }

    @Test fun dnsRejectsGarbage() {
        assertEquals(null, Dns.parse(ByteArray(5)))
        val loop = ByteArray(20); loop[5] = 1; loop[12] = 0xc0.toByte(); loop[13] = 12
        assertEquals(null, Dns.parse(loop))
    }

    /** Builds a real ClientHello with the JDK's TLS stack. */
    private fun clientHello(host: String): ByteArray {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, null, null)
        val engine = ctx.createSSLEngine(host, 443)
        engine.useClientMode = true
        val params = engine.sslParameters
        params.serverNames = listOf(SNIHostName(host))
        params.applicationProtocols = arrayOf("h2", "http/1.1")
        engine.sslParameters = params
        engine.beginHandshake()
        val out = ByteBuffer.allocate(engine.session.packetBufferSize)
        engine.wrap(ByteBuffer.allocate(0), out)
        out.flip()
        return ByteArray(out.remaining()).also { out.get(it) }
    }

    @Test fun sniFromRealClientHello() {
        val hello = clientHello("app-measurement.com")
        val r = Sniffer.sniff(hello, hello.size)
        assertEquals(SniffResult.Host("app-measurement.com", "TLS/h2"), r)
        // Split delivery: the first 50 bytes aren't enough.
        assertEquals(SniffResult.NeedMore, Sniffer.sniff(hello, 50))
    }

    @Test fun httpHost() {
        val req = "GET /track?id=1 HTTP/1.1\r\nHost: ads.example.in:8080\r\nUser-Agent: x\r\n\r\n".toByteArray()
        val r = Sniffer.sniff(req, req.size) as SniffResult.Host
        assertEquals("ads.example.in", r.host)
        assertEquals(SniffResult.Unknown, Sniffer.sniff(byteArrayOf(0x17, 3, 3), 3))
        assertNotNull(r)
    }
}
