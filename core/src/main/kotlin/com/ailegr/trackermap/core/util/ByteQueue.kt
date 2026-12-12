package com.ailegr.trackermap.core.util

import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel

/**
 * A bounded FIFO of bytes backed by a ring buffer. Used for the data waiting to go to a server,
 * and for data from a server that the app hasn't acknowledged yet (so it can be resent).
 */
class ByteQueue(val capacity: Int) {
    private val buf = ByteArray(capacity)
    private var head = 0
    var size = 0
        private set

    val free: Int get() = capacity - size
    fun isEmpty() = size == 0

    /** Appends up to [len] bytes; returns how many fitted. */
    fun write(src: ByteArray, off: Int, len: Int): Int {
        val n = minOf(len, free)
        var tail = (head + size) % capacity
        var copied = 0
        while (copied < n) {
            val chunk = minOf(n - copied, capacity - tail)
            System.arraycopy(src, off + copied, buf, tail, chunk)
            copied += chunk
            tail = (tail + chunk) % capacity
        }
        size += n
        return n
    }

    /** Reads from [ch] into free space. Returns bytes read, or -1 on end of stream. */
    fun readFrom(ch: java.nio.channels.ReadableByteChannel): Int {
        if (free == 0) return 0
        val tail = (head + size) % capacity
        val chunk = minOf(free, capacity - tail)
        val n = ch.read(ByteBuffer.wrap(buf, tail, chunk))
        if (n > 0) size += n
        return n
    }

    /** Copies [len] bytes starting [offset] bytes after the head into [dst], without removing them. */
    fun peek(offset: Int, dst: ByteArray, dstOff: Int, len: Int) {
        require(offset + len <= size)
        var p = (head + offset) % capacity
        var copied = 0
        while (copied < len) {
            val chunk = minOf(len - copied, capacity - p)
            System.arraycopy(buf, p, dst, dstOff + copied, chunk)
            copied += chunk
            p = (p + chunk) % capacity
        }
    }

    fun drop(n: Int) {
        val k = minOf(n, size)
        head = (head + k) % capacity
        size -= k
        if (size == 0) head = 0
    }

    /** Writes as much as the channel accepts from the head; returns bytes written. */
    fun writeTo(ch: WritableByteChannel): Int {
        var total = 0
        while (size > 0) {
            val chunk = minOf(size, capacity - head)
            val n = ch.write(ByteBuffer.wrap(buf, head, chunk))
            if (n <= 0) break
            drop(n)
            total += n
            if (n < chunk) break
        }
        return total
    }
}
