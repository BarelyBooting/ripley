package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class ModemPaceTest {
    private var now = 1000L
    private val got = ByteArrayOutputStream()
    private var parts = 0
    private fun pace(bps: Int) = ModemPace(bps, { now }, { now += it })
    private fun data(n: Int) = ByteArray(n) { (it * 7).toByte() }
    private fun ModemPace.run(b: ByteArray, live: () -> Boolean = { true }, hurry: () -> Boolean = { false }) =
        feed(b, live, hurry) { got.write(it); parts++ }

    @Test fun fullSpeedHandsOnTheSameBytesAtOnce() {
        pace(0).run(data(5000))
        assertEquals(1000L, now)
        assertEquals(1, parts)
    }

    @Test fun aModemTakesTenBitsForEachByteAndKeepsTheOrder() {
        for (bps in listOf(2400, 9600, 14_400, 28_800)) {
            now = 1000; got.reset()
            pace(bps).run(data(4800))
            assertArrayEquals(data(4800), got.toByteArray())
            val want = 48_000_000L / bps
            assertTrue(now - 1000 in want * 9 / 10..want * 11 / 10, "$bps took ${now - 1000}, want about $want")
        }
    }

    @Test fun aQuietLineSavesNothingUp() {
        val p = pace(2400)
        p.run(data(240)); now += 60_000
        val t = now
        p.run(data(240))
        assertTrue(now - t >= 900)
    }

    @Test fun aTransferGoesAtOnce() {
        pace(2400).run(data(4000), hurry = { got.size() >= 80 })
        assertArrayEquals(data(4000), got.toByteArray())
        assertTrue(now - 1000 < 1000)
    }

    @Test fun nothingIsHandedOnAfterTheSessionEnds() {
        pace(2400).run(data(4000), live = { got.size() < 80 })
        assertEquals(80, got.size())
    }
}
