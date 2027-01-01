package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.util.HistoryCsv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCsvTest {
    private val cols = HistoryCsv.columns(HistoryCsv.HEADER)!!

    @Test fun readsWhatExportWrites() {
        val line = "1765880000000,\"Instagram, by Meta\",\"com.instagram.android\",\"graph.instagram.com\",157.240.1.35,443," +
            "\"Meta (Facebook)\",IN,true,advertising,1200,5400,true,MOBILE_5G,false"
        val r = HistoryCsv.parse(line, cols)!!
        assertEquals(1765880000000L, r.startMs)
        assertEquals("com.instagram.android", r.packageName)
        assertEquals("graph.instagram.com", r.host)
        assertEquals(443, r.port)
        assertEquals("Meta (Facebook)", r.owner)
        assertEquals("IN", r.countryCode)
        assertTrue(r.isTracker)
        assertEquals(NetType.MOBILE_5G, r.net)
        assertEquals(5400L, r.bytesDown)
        assertFalse(r.blocked)
    }

    @Test fun quotesInsideNamesAndEmptyFields() {
        val line = "1765880000000,\"The \"\"Best\"\" App\",\"\",\"\",10.0.0.1,53,\"Unknown\",,false,,0,0,false,WIFI,true"
        val r = HistoryCsv.parse(line, cols)!!
        assertNull(r.packageName)
        assertNull(r.host)
        assertNull(r.countryCode)
        assertTrue(r.blocked)
        assertEquals(listOf("a", "b \"c\"", ""), HistoryCsv.split("a,\"b \"\"c\"\"\","))
    }

    @Test fun damagedLinesAreSkipped() {
        assertNull(HistoryCsv.parse("not,a,row", cols))
        assertNull(HistoryCsv.parse("1765880000000,\"open quote,x", cols))
        assertNull(HistoryCsv.parse("abc,\"x\",\"p\",\"h\",1.2.3.4,443,\"o\",US,false,,1,1,true,WIFI,false", cols))
    }

    @Test fun recognisesTheFile() {
        assertTrue(HistoryCsv.looksLike("﻿" + HistoryCsv.HEADER))
        assertFalse(HistoryCsv.looksLike("{\"format\":\"trackermap-backup\"}"))
        assertFalse(HistoryCsv.looksLike(null))
    }

    @Test fun unknownNetworkFallsBack() {
        val line = "1765880000000,\"A\",\"a.b\",\"x.com\",1.2.3.4,443,\"X\",US,false,,1,1,true,SATELLITE,false"
        assertEquals(NetType.OTHER, HistoryCsv.parse(line, cols)!!.net)
    }

    @Test fun aLineCutShortIsDamagedNotZeros() {
        val whole = "1765880000000,\"A\",\"a.b\",\"x.com\",1.2.3.4,443,\"X\",US,false,,120,340,true,WIFI,false"
        assertNotNull(HistoryCsv.parse(whole, cols))
        for (cut in listOf(whole.substringBeforeLast(","), whole.substringBefore(",120"), whole.take(40))) assertNull(cut, HistoryCsv.parse(cut, cols))
    }

    @Test fun namesWithLineBreaksStayOneRow() {
        val row = "1765880000000,\"Two\nlines\",\"a.b\",\"x.com\",1.2.3.4,443,\"X\",US,false,,120,340,true,WIFI,false"
        val plain = row.replace("\n", " ")
        val rows = HistoryCsv.records("$plain\n$row\n$plain".lineSequence()).toList()
        assertEquals(listOf(plain, row, plain), rows)
        assertTrue(rows.all { HistoryCsv.parse(it, cols) != null })
    }

    @Test fun aQuoteThatNeverClosesCostsOneRow() {
        val good = "1765880000000,\"A\",\"a.b\",\"x.com\",1.2.3.4,443,\"X\",US,false,,1,1,true,WIFI,false"
        val bad = "1765880000000,\"A,\"a.b\",\"x.com\",1.2.3.4,443,\"X\",US,false,,1,1,true,WIFI,false"
        for (text in listOf("$bad\n$good\n$good\n$good", "$good\n$bad\n$bad\n$good\n$good", "$good\n$good\n$good\n$bad", "$good\n$good\n$good\n${good.take(20)}")) {
            val rows = HistoryCsv.records(text.lineSequence()).toList()
            assertEquals(text.lines(), rows)
            assertEquals(3, rows.count { HistoryCsv.parse(it, cols) != null })
        }
    }

    private fun row(at: Long, up: Long = at % 900, port: Int = 443, pkg: String = "com.a") =
        HistoryCsv.Row(at, pkg, "h.test", "192.0.2.1", port, "O", "US", false, null, up, 5, true, NetType.WIFI, false)

    /** What build 17 writes when [saved] new connections arrive each time it starts on another piece of [piece] rows. */
    private fun oldExport(all: List<HistoryCsv.Row>, piece: Int, saved: Int): List<HistoryCsv.Row> {
        val out = ArrayList<HistoryCsv.Row>()
        var shift = 0
        while (out.size < all.size) {
            val from = out.size - shift
            out += all.subList(from, minOf(from + minOf(piece, all.size - out.size), all.size))
            shift += saved
        }
        return out
    }

    @Test fun rowsThatCameTwiceCountOnce() {
        val all = (0 until 20_000).map { row(2_000_000_000L - it * 700L) }
        for (saved in listOf(1, 2, 3, 25, 400)) {
            val file = oldExport(all, 4_800, saved)
            assertEquals(all.size, file.size)
            assertTrue("saved=$saved: nothing came twice, so this proves nothing", file.toSet().size < file.size)
            val clean = HistoryCsv.withoutRepeats(file)
            assertEquals("saved=$saved", clean.toSet().size, clean.size)
            assertEquals("saved=$saved", all.take(clean.size), clean)
        }
        // One that was still open moved more data by the time it was written again.
        val moved = all.take(10) + all.subList(7, 10).map { it.copy(bytesUp = it.bytesUp + 1) } + all.subList(10, 20)
        assertEquals(all.take(20), HistoryCsv.withoutRepeats(moved))
    }

    @Test fun connectionsThatAreMerelyAlikeStay() {
        // Opened in the same millisecond to the same place: different data, or blocked before any.
        val four = listOf(row(1000, 1), row(1000, 2), row(1000, 1), row(1000, 2))
        val blocked = List(3) { row(900, 0).copy(bytesDown = 0, blocked = true) }
        val all = listOf(row(1100)) + four + blocked + row(800)
        assertEquals(all, HistoryCsv.withoutRepeats(all))
        // Oldest first, or sorted by something else in a spreadsheet: nothing is taken for a repeat.
        assertEquals(all.reversed(), HistoryCsv.withoutRepeats(all.reversed()))
        val mixed = (0 until 3_000).map { row(1_000_000L + it * 37L) }.shuffled(java.util.Random(3))
        assertEquals(mixed, HistoryCsv.withoutRepeats(mixed))
        assertEquals(emptyList<HistoryCsv.Row>(), HistoryCsv.withoutRepeats(emptyList()))
    }
}
