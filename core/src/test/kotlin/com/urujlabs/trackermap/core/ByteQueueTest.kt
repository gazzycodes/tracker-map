package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.util.ByteQueue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.channels.Channels
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ByteQueueTest {
    @Test fun startsSmallAndGrowsOnlyWhenNeeded() {
        val q = ByteQueue(256 * 1024)
        assertEquals(ByteQueue.INITIAL, q.allocated)
        q.write(ByteArray(100), 0, 100)
        assertEquals(ByteQueue.INITIAL, q.allocated)
        q.write(ByteArray(200_000), 0, 200_000)
        assertTrue(q.allocated in 200_100..256 * 1024)
        assertEquals(256 * 1024 - 200_100, q.free)
        // Never more than the capacity.
        assertEquals(256 * 1024 - 200_100, q.write(ByteArray(300_000), 0, 300_000))
        assertEquals(256 * 1024, q.allocated)
        assertEquals(0, q.free)
    }

    /** Random writes, reads, peeks and drops agree with a plain list of bytes, across growth and wrap-around. */
    @Test fun behavesLikeASimpleQueue() {
        val rnd = Random(7)
        repeat(40) { round ->
            val cap = listOf(1000, 8192, 20_000, 65_536, 262_144)[round % 5]
            val q = ByteQueue(cap, initial = listOf(16, 512, 8192)[round % 3])
            val ref = ArrayDeque<Byte>()
            var counter = 0
            repeat(3000) {
                when (rnd.nextInt(5)) {
                    0, 1 -> {
                        val len = rnd.nextInt(0, cap / 3 + 2)
                        val src = ByteArray(len + 4) { (counter + it).toByte() }
                        val n = q.write(src, 4, len)
                        assertEquals(minOf(len, cap - ref.size), n)
                        for (i in 0 until n) ref.addLast(src[4 + i])
                        counter += 7
                    }
                    2 -> {
                        val bytes = ByteArray(rnd.nextInt(0, cap / 2 + 2)) { (it * 31 + counter).toByte() }
                        val n = q.readFrom(Channels.newChannel(ByteArrayInputStream(bytes)))
                        if (bytes.isEmpty()) assertTrue(n <= 0) else if (n > 0) for (i in 0 until n) ref.addLast(bytes[i])
                        counter += 3
                    }
                    3 -> {
                        if (ref.isNotEmpty()) {
                            val off = rnd.nextInt(0, ref.size)
                            val len = rnd.nextInt(0, ref.size - off + 1)
                            val out = ByteArray(len)
                            q.peek(off, out, 0, len)
                            assertArrayEquals(ref.subList(off, off + len).toByteArray(), out)
                        }
                    }
                    else -> {
                        val k = rnd.nextInt(0, ref.size + 3)
                        q.drop(k)
                        repeat(minOf(k, ref.size)) { ref.removeFirst() }
                    }
                }
                assertEquals(ref.size, q.size)
                assertEquals(cap - ref.size, q.free)
                assertTrue(q.allocated <= cap)
            }
            val out = ByteArrayOutputStream()
            q.writeTo(Channels.newChannel(out))
            assertArrayEquals(ref.toByteArray(), out.toByteArray())
            assertTrue(q.isEmpty())
        }
    }
}
