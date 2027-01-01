package com.urujlabs.trackermap.core.util

import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel

/**
 * A bounded FIFO of bytes backed by a ring buffer. Used for the data waiting to go to a server,
 * and for data from a server that the app hasn't acknowledged yet (so it can be resent).
 *
 * [capacity] is the most it may hold. The memory behind it starts small and grows only as a connection
 * actually needs it: most connections (a tracker ping, an API call) never use more than a few kilobytes,
 * and reserving the full size for each one made a busy phone hold tens of megabytes for nothing.
 */
class ByteQueue(val capacity: Int, initial: Int = INITIAL) {
    private var buf = ByteArray(minOf(capacity, initial))
    private var head = 0
    var size = 0
        private set

    val free: Int get() = capacity - size
    fun isEmpty() = size == 0

    /** Memory used right now, for tests and diagnostics. */
    val allocated: Int get() = buf.size

    /** Makes sure [n] more bytes fit in memory (up to [capacity]), keeping the bytes in order. */
    private fun ensureRoom(n: Int) {
        val phys = buf.size
        if (phys - size >= n || phys >= capacity) return
        var newSize = phys
        while (newSize - size < n && newSize < capacity) newSize = minOf(capacity, newSize * 2)
        val next = ByteArray(newSize)
        val first = minOf(size, phys - head)
        System.arraycopy(buf, head, next, 0, first)
        if (size > first) System.arraycopy(buf, 0, next, first, size - first)
        buf = next
        head = 0
    }

    /** Appends up to [len] bytes; returns how many fitted. */
    fun write(src: ByteArray, off: Int, len: Int): Int {
        val n = minOf(len, free)
        if (n <= 0) return 0
        ensureRoom(n)
        val phys = buf.size
        var tail = (head + size) % phys
        var copied = 0
        while (copied < n) {
            val chunk = minOf(n - copied, phys - tail)
            System.arraycopy(src, off + copied, buf, tail, chunk)
            copied += chunk
            tail = (tail + chunk) % phys
        }
        size += n
        return n
    }

    /** Reads from [ch] into free space. Returns bytes read, or -1 on end of stream. */
    fun readFrom(ch: java.nio.channels.ReadableByteChannel): Int {
        if (free == 0) return 0
        ensureRoom(minOf(free, READ_CHUNK))
        val phys = buf.size
        val tail = (head + size) % phys
        val chunk = minOf(phys - size, phys - tail)
        if (chunk <= 0) return 0
        val n = ch.read(ByteBuffer.wrap(buf, tail, chunk))
        if (n > 0) size += n
        return n
    }

    /** Copies [len] bytes starting [offset] bytes after the head into [dst], without removing them. */
    fun peek(offset: Int, dst: ByteArray, dstOff: Int, len: Int) {
        require(offset + len <= size)
        val phys = buf.size
        var p = (head + offset) % phys
        var copied = 0
        while (copied < len) {
            val chunk = minOf(len - copied, phys - p)
            System.arraycopy(buf, p, dst, dstOff + copied, chunk)
            copied += chunk
            p = (p + chunk) % phys
        }
    }

    fun drop(n: Int) {
        val k = minOf(n, size)
        head = (head + k) % buf.size
        size -= k
        if (size == 0) head = 0
    }

    /** Writes as much as the channel accepts from the head; returns bytes written. */
    fun writeTo(ch: WritableByteChannel): Int {
        var total = 0
        while (size > 0) {
            val chunk = minOf(size, buf.size - head)
            val n = ch.write(ByteBuffer.wrap(buf, head, chunk))
            if (n <= 0) break
            drop(n)
            total += n
            if (n < chunk) break
        }
        return total
    }

    companion object {
        const val INITIAL = 8 * 1024
        private const val READ_CHUNK = 16 * 1024
    }
}
