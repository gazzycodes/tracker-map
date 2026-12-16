package com.uruj.trackermap.core

import com.uruj.trackermap.core.model.NetType
import com.uruj.trackermap.core.util.HistoryCsv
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
}
