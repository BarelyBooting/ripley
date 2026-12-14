package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RipRegionWatchTest {
    private fun count(stream: String, split: Int = 0): Long {
        val w = RipRegionWatch()
        val b = stream.toByteArray(Charsets.ISO_8859_1)
        if (split <= 0) w.feed(b) else b.toList().chunked(split).forEach { w.feed(it.toByteArray()) }
        return w.revision
    }

    @Test
    fun regionCommandsCount_drawingDoesNot() {
        assertEquals(0, count("!|c0F|L0000HR9P|B00000A0A|o0A0A0505|@0A0AHELLO\r\n"))
        assertEquals(1, count("!|*\r\n"))
        assertEquals(1, count("!|1K\r\n"))
        assertEquals(1, count("!|1M0114146O2S1000000RGN-A\r\n"))
        assertEquals(1, count("!|1U14146O2S0000<>BTN<>BTN-HOST\r\n"))
        assertEquals(3, count("!|*|c04|1M0114146O2S1000000A|1U14146O2S0000<>B<>X\r\n"))
        // level-1 commands that do not touch regions
        assertEquals(0, count("!|1B00000000000000|1T00000000|1C0000HR9P000000\r\n"))
    }

    @Test
    fun escapedBarInTextIsNotACommand() {
        assertEquals(0, count("!|@0A0Aa\\|1Mb\\|*c\r\n"))
        assertEquals(1, count("!|@0A0Aa\\\\|1M0114146O2S1000000X\r\n"))   // an escaped backslash, then a real |1M
    }

    @Test
    fun sameCountForEverySplit() {
        val s = "!|*|c0F|1M0114146O2S1000000RGN-A|L0000HR9P|1U14146O2S0000<>B<>H\r\n!|1K|@0A0Ax\\|1My\r\n"
        val whole = count(s)
        assertEquals(4, whole)
        for (n in listOf(1, 2, 3, 5, 7, 64)) assertEquals(whole, count(s, n), "split $n")
    }
}
