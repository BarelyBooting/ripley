package com.barelybooting.rip.rip2

import com.barelybooting.rip.data.RipIcons
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** |1I, |1b and |1U with icon files. All icons here are made here. */
class Rip2IconTest {
    private fun icon(w: Int, h: Int, extra: Int = 2, colour: (Int, Int) -> Int): ByteArray {
        val stride = (w + 7) / 8
        val d = ByteArray(4 + stride * 4 * h + extra)
        d[0] = (w - 1).toByte()
        d[1] = ((w - 1) shr 8).toByte()
        d[2] = (h - 1).toByte()
        d[3] = ((h - 1) shr 8).toByte()
        for (y in 0 until h) for (x in 0 until w) for (p in 0..3) if ((colour(x, y) shr (3 - p)) and 1 != 0) {
            val i = 4 + (y * 4 + p) * stride + x / 8
            d[i] = (d[i].toInt() or (0x80 ushr (x and 7))).toByte()
        }
        return d
    }

    private val four = icon(15, 20) { x, y -> if (y < 10) (if (x < 8) 12 else 9) else (if (x < 8) 2 else 5) }
    private fun bench(vararg files: Pair<String, ByteArray>) = Rip2Bench(icons = mapOf(*files))
    private fun load(name: String, x: Int = 100, y: Int = 100, tail: String = "00000") = "1I" + megas(x, y) + tail + name

    private val missing = bench().flat(load("OWN")).picture()

    @Test
    fun anIcon_isDrawnByName_unscaledPixelForPixel() {
        for ((file, ask) in listOf("OWN.ICN" to "OWN", "OWN.ICN" to "own.icn", "OWN.HIC" to "OWN.HIC", "OWN.MSK" to "own.msk")) {
            val b = bench(file to four).flat(load(ask))
            assertEquals(listOf(100, 100, 114, 119), b.box(), ask)
            assertEquals(listOf(12, 9, 2, 5).map(b::entry), listOf(b.at(107, 109), b.at(108, 109), b.at(107, 110), b.at(108, 110)))
        }
    }

    @Test
    fun withoutAGoodFile_thePlaceholderStays() {
        val bad = listOf(
            four.copyOf(four.size - 3), four + 0, ByteArray(0), ByteArray(7), icon(8, 351) { _, _ -> 1 }, icon(641, 8) { _, _ -> 1 },
        )
        for (f in bad) assertEquals(missing, bench("OWN.ICN" to f).flat(load("OWN")).picture(), "${f.size} bytes")
        assertEquals(missing, bench("OWN.HIC" to four).flat(load("OWN")).picture(), "a .HIC is not used for a plain name")
        for (name in listOf("", "OTHER", "../OWN.ICN", "OWN.ICN.ICN", "OWN.BMP", "TOOLONGNAME")) {
            assertEquals(missing, bench("OWN.ICN" to four).flat(load(name)).picture(), name)
        }
        assertEquals(15 * 20, Rip2Icon.parse(four.copyOf(four.size - 2))!!.px.size, "the unused bytes may be missing")
        assertNull(Rip2Icon.key("a.b.icn"))
    }

    @Test
    fun scaled_isAsOnA350LineScreen_andPiecesJoin() {
        val solid = icon(10, 35) { _, _ -> 15 }
        val b = bench("A.ICN" to solid).send(load("A", 0, 0, "00010"))
        assertEquals(listOf(0, 0, 9, 47), b.box())
        for (y in 0..40) {
            val two = bench("A.ICN" to solid).send(load("A", 0, y, "00010"), load("A", 0, y + 35, "00010"))
            assertEquals(((y + 70) * 480 / 350 - y * 480 / 350) * 10, two.count(), "from row $y")
        }
    }

    @Test
    fun modes_viewport_andBadModeDigits() {
        val b = bench("OWN.ICN" to four).flat(load("OWN", tail = "01000"), load("OWN", tail = "01000"))
        assertEquals(0, b.count(), "twice in XOR")
        val v = bench("OWN.ICN" to four).flat("v" + megas(50, 50, 60, 55), load("OWN", 5, 0))
        assertEquals(listOf(55, 50, 60, 55), v.box())
        assertEquals(0, bench("OWN.ICN" to four).flat("v00000000", load("OWN")).count())
    }

    @Test
    fun theClipboardFlag_keepsACopy_andAMissingIconClearsIt() {
        val b = bench("OWN.ICN" to four).flat(load("OWN", tail = "00100"), "1P" + megas(300, 200) + "000")
        assertEquals(listOf(100, 100, 314, 219), b.box())
        assertEquals(2 * 300, b.count())
        assertEquals(300, bench("OWN.ICN" to four).flat(load("OWN"), "1P" + megas(300, 200) + "000").count(), "not without the flag")
        val gone = bench("OWN.ICN" to four).flat(load("OWN", tail = "00100"), load("NO"), "E", "1P" + megas(300, 200) + "000")
        assertEquals(0, gone.count())
        // Cut at the edge of the screen, and wholly outside the viewport.
        assertEquals(150 + 10 * 5, bench("OWN.ICN" to four).flat(load("OWN", 630, 465, "00100"), "1P" + megas(300, 200) + "000").count() - 100)
        assertEquals(0, bench("OWN.ICN" to four).flat("v" + megas(0, 0, 50, 50), load("OWN", 60, 0, "00100"), "1P0000000").count())
    }

    @Test
    fun loadBitmap_stretches_copiesAndLeavesAColourOut() {
        fun at(x1: Int, y1: Int, dup: Int = 0, flags: Int = 0, clear: Int = 0) =
            "1b" + megas(100, 100, x1, y1) + dup.toString() + "0" + megas(flags, clear) + "0000OWN.ICN"
        val files = "OWN.ICN" to four
        assertEquals(listOf(100, 100, 114, 119), bench(files).flat(at(0, 0)).box())
        val big = bench(files).flat(at(129, 139))
        assertEquals(listOf(100, 100, 129, 139), big.box())
        assertEquals(big.entry(12), big.at(114, 119))
        assertEquals(300 - 80, bench(files).flat(at(0, 0, flags = 8, clear = 12)).count())
        val port = bench(files).flat(at(0, 0, dup = 3, flags = 1), "2C3" + "0".repeat(8) + "0" + megas(200, 200, 0, 0) + "0")
        assertEquals(600, port.count())
        assertNotEquals(300, bench().flat(at(0, 0)).count())
    }

    private fun button(flags: Int, x: Int, y: Int, x1: Int = 0, y1: Int = 0, w: Int = 0, h: Int = 0, text: String) = arrayOf(
        "1B" + megas(w, h, 2) + mega(flags, 4) + megas(0, 15, 0, 15, 8, 7, 0, 0, 14, 7) + "000000", "1U" + megas(x, y, x1, y1, 0) + "00" + text,
    )

    /** The sizes are RIPterm 2.30's: its own when none is given (as on a 350-line screen), or stretched. */
    @Test
    fun anIconButton_hasTheIcon_andTheMouseFieldFits() {
        val flags = 128 or 1024
        for (name in listOf("OWN", "own.icn")) {
            val b = bench("OWN.ICN" to four).flat(*button(flags, 100, 100, text = "$name<><>GO"))
            assertEquals(listOf(100, 100, 114, 127), b.box(), "20 rows of 350 are 28 of 480 here")
            assertEquals(listOf(12, 9, 2, 5).map(b::entry), listOf(b.at(107, 100), b.at(108, 100), b.at(107, 127), b.at(108, 127)))
            assertEquals("GO", b.engine.tap(114, 127)?.toString(Charsets.ISO_8859_1))
            assertNull(b.engine.tap(115, 127))
            assertNull(b.engine.tap(114, 128))
        }
        val files = "OWN.ICN" to four
        assertEquals(listOf(100, 100, 140, 150), bench(files).flat(*button(flags, 100, 100, 140, 150, text = "OWN<><>")).box())
        assertEquals(listOf(100, 100, 140, 150), bench(files).flat(*button(flags, 140, 150, 100, 100, text = "OWN<><>")).box(), "corners the other way")
        assertEquals(listOf(100, 100, 129, 109), bench(files).flat(*button(flags, 100, 100, w = 30, h = 10, text = "OWN<><>")).box())
        val plain = bench(files).flat(*button(256, 100, 100, 140, 150, text = "OWN<><>"))
        assertEquals(plain.entry(7), plain.at(120, 120), "a plain button has no icon")
        val label = bench(files).flat(*button(flags, 100, 100, 140, 150, text = "OWN<>HI<>"))
        assertEquals(listOf(100, 100, 140, 150), label.box(), "the label is on the icon")
        assertNotEquals(bench(files).flat(*button(flags, 100, 100, 140, 150, text = "OWN<><>")).picture(), label.picture())
    }

    /** RIPterm 2.30 draws its box for a missing icon also when there is a label; the label is our addition. */
    @Test
    fun anIconButtonWithoutItsFile_hasTheBoxAndTheLabel() {
        val none = bench().flat(*button(128 or 1024, 100, 100, text = "OWN<><>GO"))
        assertEquals(missing, none.picture())
        val label = bench().flat(*button(128 or 1024, 100, 100, text = "OWN<>HI<>GO"))
        assertEquals(none.box(), label.box())
        assertTrue(label.count() > none.count())
        assertEquals("GO", label.engine.tap(150, 120)?.toString(Charsets.ISO_8859_1))
    }

    @Test
    fun aClipboardButton_hasTheSizeOfThePicture_orIsStretched() {
        val copy = arrayOf(load("OWN", tail = "00100"), "E")
        val files = "OWN.ICN" to four
        assertEquals(listOf(200, 200, 214, 219), bench(files).flat(*copy, *button(1, 200, 200, text = "<><>")).box())
        assertEquals(listOf(200, 200, 239, 229), bench(files).flat(*copy, *button(1, 200, 200, 240, 230, text = "<><>")).box())
        assertEquals(listOf(200, 200, 259, 209), bench(files).flat(*copy, *button(1, 200, 200, w = 60, h = 10, text = "<><>")).box())
    }

    @Test
    fun theUsersFile_comesBeforeOurMap() {
        assertEquals(listOf("WORLD-1.ICN", "WORLD-2.ICN", "WORLD-3.ICN"), RipIcons.standIns.keys.toList())
        val own = mapOf("WORLD-2.ICN" to four, "OWN.ICN" to four)
        val all = RipIcons.withStandIns(own)
        assertEquals(setOf("WORLD-1.ICN", "WORLD-2.ICN", "WORLD-3.ICN", "OWN.ICN"), all.keys)
        assertSame(four, all["WORLD-2.ICN"])
        assertEquals(listOf("WORLD-2.ICN", "OWN.ICN"), all.keys.take(2), "the user's come first")
    }

    /** The three pieces fill the screen without a gap or a seam. */
    @Test
    fun ourMap_joins() {
        val parts = RipIcons.standIns.values.map { Rip2Icon.parse(it)!! }
        assertEquals(listOf(110, 113, 127), parts.map { it.h })
        assertTrue(parts.all { it.w == 640 })
        val whole = parts.fold(ByteArray(0)) { s, p -> s + p.px }
        assertEquals(setOf(0, 9, 15), whole.map { it.toInt() }.toSet())
        val b = Rip2Bench(icons = RipIcons.standIns).send(
            load("WORLD-1.ICN", 0, 0, "00110"), load("WORLD-2.ICN", 0, 110, "00110"), load("WORLD-3.ICN", 0, 223, "00110"),
        )
        // Every row of the screen is the row of the map that belongs there, or the one beside it.
        val rows = (0 until 480).map { y -> IntArray(640) { x -> b.at(x, y) } }
        val source = (0 until 350).map { y -> IntArray(640) { x -> b.entry(whole[y * 640 + x].toInt()) } }
        for ((y, r) in rows.withIndex()) {
            val k = y * 350 / 480
            assertTrue((k - 1..k + 1).any { it in 0..349 && r.contentEquals(source[it]) }, "row $y")
        }
        assertEquals(b.entry(9), b.at(320, 300), "sea")
        assertEquals(0xFFFFFF, b.at(320, 200), "land")
        // The sea goes to all four edges: along them black is only where a coast meets the edge.
        val edges = rows.map { it[0] } + rows.map { it[639] }
        assertTrue(edges.count { it == 0 } < 40 && edges.count { it == b.entry(9) } > 800, "left and right")
        for (y in listOf(0, 479)) assertTrue(rows[y].all { it == b.entry(9) }, "row $y")
    }
}
