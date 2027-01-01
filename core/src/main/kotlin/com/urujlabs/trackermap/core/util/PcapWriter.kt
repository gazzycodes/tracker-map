package com.urujlabs.trackermap.core.util

import java.io.OutputStream

/**
 * Writes raw IP packets as a .pcap file (link type RAW, 101) that Wireshark opens directly.
 * Not thread safe; the app feeds it from one queue.
 */
class PcapWriter(private val out: OutputStream, private val snapLen: Int = 65535) : AutoCloseable {
    private val hdr = ByteArray(16)

    init {
        val h = ByteArray(24)
        le32(h, 0, 0xa1b2c3d4.toInt()); le16(h, 4, 2); le16(h, 6, 4)
        le32(h, 8, 0); le32(h, 12, 0); le32(h, 16, snapLen); le32(h, 20, 101)
        out.write(h)
    }

    fun write(packet: ByteArray, off: Int, len: Int, atMs: Long) {
        val cap = minOf(len, snapLen)
        le32(hdr, 0, (atMs / 1000).toInt())
        le32(hdr, 4, ((atMs % 1000) * 1000).toInt())
        le32(hdr, 8, cap)
        le32(hdr, 12, len)
        out.write(hdr)
        out.write(packet, off, cap)
    }

    override fun close() = out.close()

    private fun le16(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
    private fun le32(b: ByteArray, o: Int, v: Int) { le16(b, o, v); le16(b, o + 2, v ushr 16) }
}
