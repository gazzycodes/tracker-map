package com.urujlabs.trackermap.core.net

/** IP protocol numbers we care about. */
object IpProto {
    const val ICMP = 1
    const val TCP = 6
    const val UDP = 17
    const val ICMPV6 = 58
}

object TcpFlags {
    const val FIN = 0x01
    const val SYN = 0x02
    const val RST = 0x04
    const val PSH = 0x08
    const val ACK = 0x10
    const val URG = 0x20

    fun describe(f: Int): String = buildString {
        if (f and SYN != 0) append('S')
        if (f and ACK != 0) append('A')
        if (f and FIN != 0) append('F')
        if (f and RST != 0) append('R')
        if (f and PSH != 0) append('P')
    }
}

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xff
internal fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.u32(i: Int): Long = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
internal fun ByteArray.put16(i: Int, v: Int) { this[i] = (v ushr 8).toByte(); this[i + 1] = v.toByte() }
internal fun ByteArray.put32(i: Int, v: Long) { put16(i, (v ushr 16).toInt() and 0xffff); put16(i + 2, v.toInt() and 0xffff) }

/**
 * A parsed IPv4/IPv6 packet carrying TCP or UDP. Holds offsets into the original buffer, so the payload is not copied.
 * Fragments and unknown extension headers are rejected (parse returns null): apps on a phone practically never
 * send fragmented TCP/UDP through the tunnel, and the MTU we set keeps it that way.
 */
class IpPacket private constructor(
    val buf: ByteArray,
    val length: Int,
    val version: Int,
    val protocol: Int,
    val src: IpAddr,
    val dst: IpAddr,
    val transportOffset: Int,
) {
    // Transport fields (valid for TCP/UDP).
    var srcPort = 0; private set
    var dstPort = 0; private set
    var payloadOffset = 0; private set
    var payloadLength = 0; private set

    // TCP only.
    var seq = 0L; private set
    var ack = 0L; private set
    var flags = 0; private set
    var window = 0; private set
    /** MSS option from a SYN, or 0. */
    var mssOption = 0; private set

    val isTcp get() = protocol == IpProto.TCP
    val isUdp get() = protocol == IpProto.UDP
    fun has(flag: Int) = flags and flag != 0

    override fun toString(): String {
        val p = when (protocol) { IpProto.TCP -> "TCP[${TcpFlags.describe(flags)}]"; IpProto.UDP -> "UDP"; else -> "proto$protocol" }
        return "$p $src:$srcPort -> $dst:$dstPort seq=$seq ack=$ack len=$payloadLength"
    }

    companion object {
        fun parse(buf: ByteArray, length: Int = buf.size): IpPacket? {
            if (length < 20) return null
            val version = buf.u8(0) ushr 4
            val pkt: IpPacket
            when (version) {
                4 -> {
                    val ihl = (buf.u8(0) and 0x0f) * 4
                    val total = buf.u16(2)
                    if (ihl < 20 || total > length || total < ihl) return null
                    val fragField = buf.u16(6)
                    val moreFragments = fragField and 0x2000 != 0
                    val fragOffset = fragField and 0x1fff
                    if (moreFragments || fragOffset != 0) return null
                    pkt = IpPacket(
                        buf, total, 4, buf.u8(9),
                        IpAddr(buf.copyOfRange(12, 16)), IpAddr(buf.copyOfRange(16, 20)), ihl,
                    )
                }
                6 -> {
                    if (length < 40) return null
                    val total = 40 + buf.u16(4)
                    if (total > length) return null
                    var next = buf.u8(6)
                    var off = 40
                    // Walk the extension header chain (hop-by-hop, routing, destination options).
                    while (next == 0 || next == 43 || next == 60) {
                        if (off + 8 > total) return null
                        val extLen = (buf.u8(off + 1) + 1) * 8
                        next = buf.u8(off)
                        off += extLen
                    }
                    if (off > total) return null // an extension header claimed more bytes than the packet has
                    if (next == 44) return null // fragment
                    pkt = IpPacket(
                        buf, total, 6, next,
                        IpAddr(buf.copyOfRange(8, 24)), IpAddr(buf.copyOfRange(24, 40)), off,
                    )
                }
                else -> return null
            }
            return if (pkt.parseTransport()) pkt else null
        }
    }

    private fun parseTransport(): Boolean {
        val t = transportOffset
        when (protocol) {
            IpProto.TCP -> {
                if (t + 20 > length) return false
                srcPort = buf.u16(t)
                dstPort = buf.u16(t + 2)
                seq = buf.u32(t + 4)
                ack = buf.u32(t + 8)
                val dataOffset = (buf.u8(t + 12) ushr 4) * 4
                if (dataOffset < 20 || t + dataOffset > length) return false
                flags = buf.u8(t + 13)
                window = buf.u16(t + 14)
                payloadOffset = t + dataOffset
                payloadLength = length - payloadOffset
                if (flags and TcpFlags.SYN != 0) parseTcpOptions(t + 20, t + dataOffset)
            }
            IpProto.UDP -> {
                if (t + 8 > length) return false
                srcPort = buf.u16(t)
                dstPort = buf.u16(t + 2)
                val udpLen = buf.u16(t + 4)
                if (udpLen < 8 || t + udpLen > length) return false
                payloadOffset = t + 8
                payloadLength = udpLen - 8
            }
            else -> {
                payloadOffset = t
                payloadLength = length - t
            }
        }
        return true
    }

    private fun parseTcpOptions(from: Int, to: Int) {
        var i = from
        while (i < to) {
            val kind = buf.u8(i)
            if (kind == 0) break
            if (kind == 1) { i++; continue }
            if (i + 1 >= to) break
            val len = buf.u8(i + 1)
            if (len < 2 || i + len > to) break
            if (kind == 2 && len == 4) mssOption = buf.u16(i + 2)
            i += len
        }
    }
}

/** Internet checksum helpers (RFC 1071). */
object Checksum {
    fun sum(buf: ByteArray, off: Int, len: Int, initial: Long = 0): Long {
        var s = initial
        var i = off
        val end = off + len
        while (i + 1 < end) {
            s += ((buf[i].toInt() and 0xff) shl 8) or (buf[i + 1].toInt() and 0xff)
            i += 2
        }
        if (i < end) s += (buf[i].toInt() and 0xff) shl 8
        return s
    }

    fun fold(sum: Long): Int {
        var s = sum
        while (s ushr 16 != 0L) s = (s and 0xffff) + (s ushr 16)
        return (s.inv() and 0xffff).toInt()
    }

    /** Pseudo-header sum for TCP/UDP over IPv4 or IPv6. */
    fun pseudo(src: ByteArray, dst: ByteArray, proto: Int, length: Int): Long {
        var s = sum(src, 0, src.size) + sum(dst, 0, dst.size)
        s += proto.toLong()
        s += length.toLong()
        return s
    }
}

/** Builds the packets we write back into the tunnel (replies that appear to come from the real server). */
object PacketBuilder {
    private var ipId = 0

    /**
     * @param src the address the packet appears to come from (the remote server), [dst] the app's address.
     */
    fun tcp(
        src: IpAddr, dst: IpAddr, srcPort: Int, dstPort: Int,
        seq: Long, ack: Long, flags: Int, window: Int,
        payload: ByteArray? = null, payloadOff: Int = 0, payloadLen: Int = 0,
        mss: Int = 0,
    ): ByteArray {
        val optLen = if (mss > 0) 4 else 0
        val tcpLen = 20 + optLen + payloadLen
        val ipLen = if (src.isV4) 20 else 40
        val out = ByteArray(ipLen + tcpLen)
        writeIpHeader(out, src, dst, IpProto.TCP, tcpLen)
        val t = ipLen
        out.put16(t, srcPort)
        out.put16(t + 2, dstPort)
        out.put32(t + 4, seq and 0xffffffffL)
        out.put32(t + 8, ack and 0xffffffffL)
        out[t + 12] = (((20 + optLen) / 4) shl 4).toByte()
        out[t + 13] = flags.toByte()
        out.put16(t + 14, window.coerceIn(0, 65535))
        if (mss > 0) {
            out[t + 20] = 2; out[t + 21] = 4; out.put16(t + 22, mss)
        }
        if (payloadLen > 0) System.arraycopy(payload!!, payloadOff, out, t + 20 + optLen, payloadLen)
        val sum = Checksum.sum(out, t, tcpLen, Checksum.pseudo(src.bytes, dst.bytes, IpProto.TCP, tcpLen))
        out.put16(t + 16, Checksum.fold(sum))
        return out
    }

    fun udp(src: IpAddr, dst: IpAddr, srcPort: Int, dstPort: Int, payload: ByteArray, off: Int = 0, len: Int = payload.size): ByteArray {
        val udpLen = 8 + len
        val ipLen = if (src.isV4) 20 else 40
        val out = ByteArray(ipLen + udpLen)
        writeIpHeader(out, src, dst, IpProto.UDP, udpLen)
        val t = ipLen
        out.put16(t, srcPort)
        out.put16(t + 2, dstPort)
        out.put16(t + 4, udpLen)
        System.arraycopy(payload, off, out, t + 8, len)
        val sum = Checksum.sum(out, t, udpLen, Checksum.pseudo(src.bytes, dst.bytes, IpProto.UDP, udpLen))
        var c = Checksum.fold(sum)
        if (c == 0) c = 0xffff
        out.put16(t + 6, c)
        return out
    }

    private fun writeIpHeader(out: ByteArray, src: IpAddr, dst: IpAddr, proto: Int, payloadLen: Int) {
        require(src.isV4 == dst.isV4) { "address family mismatch" }
        if (src.isV4) {
            out[0] = 0x45
            out.put16(2, 20 + payloadLen)
            out.put16(4, (ipId++) and 0xffff)
            out.put16(6, 0x4000) // don't fragment
            out[8] = 64
            out[9] = proto.toByte()
            System.arraycopy(src.bytes, 0, out, 12, 4)
            System.arraycopy(dst.bytes, 0, out, 16, 4)
            out.put16(10, Checksum.fold(Checksum.sum(out, 0, 20)))
        } else {
            out[0] = 0x60
            out.put16(4, payloadLen)
            out[6] = proto.toByte()
            out[7] = 64
            System.arraycopy(src.bytes, 0, out, 8, 16)
            System.arraycopy(dst.bytes, 0, out, 24, 16)
        }
    }

    /** Verifies the transport checksum of a parsed packet. Used by tests and debug builds. */
    fun verifyTransportChecksum(p: IpPacket): Boolean {
        val len = p.length - p.transportOffset
        val s = Checksum.sum(p.buf, p.transportOffset, len, Checksum.pseudo(p.src.bytes, p.dst.bytes, p.protocol, len))
        return Checksum.fold(s) == 0
    }
}
