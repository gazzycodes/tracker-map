package com.urujlabs.trackermap.vpn

import android.content.Context
import com.urujlabs.trackermap.core.engine.PacketTap
import com.urujlabs.trackermap.core.util.PcapWriter
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Optional raw capture to a .pcap file for Wireshark, for people who want to dig deeper.
 * Off by default; stops by itself at [MAX_BYTES]. The file stays on the phone until shared.
 */
class PcapCapture private constructor(val file: File) : PacketTap, AutoCloseable {
    private class Pkt(val data: ByteArray, val at: Long)

    private val queue = ArrayBlockingQueue<Pkt>(4096)
    private val written = AtomicLong(0)
    @Volatile private var open = true
    private val writer = PcapWriter(BufferedOutputStream(FileOutputStream(file), 64 * 1024))
    private val worker = thread(name = "pcap", isDaemon = true) {
        try {
            while (open || queue.isNotEmpty()) {
                val p = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                writer.write(p.data, 0, p.data.size, p.at)
            }
        } finally {
            runCatching { writer.close() }
        }
    }

    override fun onPacket(buf: ByteArray, off: Int, len: Int, fromApp: Boolean, atMs: Long) {
        if (!open || written.addAndGet(len.toLong() + 16) > MAX_BYTES) return
        queue.offer(Pkt(buf.copyOfRange(off, off + len), atMs)) // drop when full rather than slow the tunnel
    }

    override fun close() {
        open = false
        worker.join(2_000)
    }

    companion object {
        const val MAX_BYTES = 50L * 1024 * 1024

        fun dir(context: Context) = File(context.cacheDir, "share").apply { mkdirs() }

        fun start(context: Context): PcapCapture {
            val name = "trackermap-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".pcap"
            return PcapCapture(File(dir(context), name))
        }
    }
}
