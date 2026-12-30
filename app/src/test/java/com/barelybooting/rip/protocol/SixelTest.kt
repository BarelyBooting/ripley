package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SixelTest {
    private val esc = "\u001b"
    private val st = "\u001b\\"
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    private fun decode(s: String, transparent: Boolean = true) =
        SixelDecoder(transparent).also { d -> s.forEach { d.accept(it.code) } }.finish()

    private fun screen(replies: MutableList<String> = mutableListOf(), sixel: Boolean = true) = Ansi(sixel = sixel) { replies += it }

    private fun Ansi.send(s: String) = s.forEach { accept(it.code) }

    /** Which cells of row [r] show a picture. */
    private fun Ansi.row(r: Int) =
        (0 until cols).joinToString("") { if (pictures!!.cells[r * cols + it] == 0) "." else "#" }.trimEnd('.')

    /** A solid red picture. */
    private fun solid(w: Int, h: Int) = "${esc}P0;1q#1;2;100;0;0" + "!$w~-".repeat(h / 6) + st

    @Test
    fun colorsRepeatsAndLines() {
        val p = decode("#1;2;100;0;0!3~$#2;2;0;0;100?@-#1A")!!
        assertEquals(3 to 8, p.width to p.height)
        assertEquals(listOf(red, blue, red), p.pixels.take(3))
        assertEquals(red, p.pixels[3 * 5])
        assertEquals(0, p.pixels[3 * 6]) // "A" is the second dot down
        assertEquals(red, p.pixels[3 * 7])
        assertEquals(0, p.pixels[3 * 7 + 1])
    }

    @Test
    fun backgroundFillsTheClaimedSize_unlessTransparent() {
        val s = "\"1;1;2;8#1;2;100;0;0~"
        val p = decode(s, transparent = false)!!
        assertEquals(2 to 8, p.width to p.height)
        assertEquals(0xff000000.toInt(), p.pixels.last())
        assertEquals(0, decode(s)!!.pixels.last())
    }

    @Test
    fun hueCountsFromBlue_asDecDid() {
        assertEquals(blue, decode("#1;1;0;50;100~")!!.pixels[0])
        assertEquals(red, decode("#1;1;120;50;100~")!!.pixels[0])
        assertEquals(0xff00ff00.toInt(), decode("#1;1;240;50;100~")!!.pixels[0])
    }

    @Test
    fun hostilePictures_stayInsideTheLimits() {
        assertNull(decode(""))
        assertNull(decode("\"1;1;99999;99999"))
        assertTrue(decode("\"1;1;99999;99999#1~")!!.pixels.size <= 24, "a claim alone reserves nothing")
        val huge = decode("#999999999999;2;999;999;999!999999999~-".repeat(400))!!
        assertEquals(SixelDecoder.MAX_W to SixelDecoder.MAX_H, huge.width to huge.height)
        val r = java.util.Random(6)
        repeat(300) { decode(String(CharArray(400) { (32 + r.nextInt(95)).toChar() })) }
        val a = screen()
        repeat(100) {
            a.send("$esc[${r.nextInt(30)};${r.nextInt(90)}H" + solid(1 + r.nextInt(1400), 6 * (1 + r.nextInt(180))))
            assertTrue(a.x in 0 until a.cols && a.y in 0 until a.rows)
            val s = a.pictures!!.snapshot()!!
            for (c in s.cells) if (c != 0) s.picture(c)!!.let { p -> assertTrue(s.tile(c) < p.cols * p.rows) }
        }
    }

    @Test
    fun aPictureTakesCells_andTheCursorEndsOnItsLastRow() {
        val a = screen()
        a.send("$esc[3;5H" + solid(20, 36))
        assertEquals(listOf("", "....###", "....###", "....###", ""), (1..5).map { a.row(it) })
        assertEquals(4 to 4, a.x to a.y)
        a.send("$esc[4;6HX")
        assertEquals("....#.#", a.row(3))
        assertEquals('X', a.chars[3 * 80 + 5])
        a.send("$esc[2J")
        assertNull(a.pictures!!.snapshot())
    }

    @Test
    fun itScrollsWithTheText() {
        val a = screen()
        a.send("$esc[25;1H" + solid(8, 48))
        assertEquals(listOf("", "#", "#", "#"), (21..24).map { a.row(it) })
        a.send("\r\n")
        assertEquals(listOf("#", "#", "#", ""), (21..24).map { a.row(it) })
        val s = a.pictures!!.snapshot()!!
        assertEquals(listOf(0, 1, 2), (21..23).map { s.tile(s.cells[it * 80]) })
    }

    @Test
    fun withoutScrolling_itGoesToTheTopLeft_andNothingMoves() {
        val a = screen()
        a.send("text$esc[?80h$esc[10;10H" + solid(16, 24))
        assertEquals(listOf("##", "##", ""), (0..2).map { a.row(it) })
        assertEquals(9 to 9, a.x to a.y)
    }

    @Test
    fun oldPicturesAreLetGo() {
        val a = screen()
        for (i in 0 until 12) a.send("$esc[${i + 1};1H" + solid(8, 12))
        assertEquals(SixelLayer.SLOTS, (0 until 12).count { a.row(it) == "#" })
        assertEquals("#", a.row(11))
        assertEquals("", a.row(0))
    }

    @Test
    fun boardsAreTold_onlyWhenPicturesAreOn() {
        val on = mutableListOf<String>()
        screen(on).send("$esc[c$esc[16t$esc[14t$esc[18t$esc[?1;1;0S$esc[?2;1;0S")
        assertEquals(listOf("[?62;4;22c", "[6;16;8t", "[4;400;640t", "[8;25;80t", "[?1;0;256S", "[?2;0;640;400S").map { esc + it }, on)
        val off = mutableListOf<String>()
        screen(off, sixel = false).send("$esc[c$esc[16t$esc[?1;1;0S")
        assertEquals(listOf("$esc[?1;0c"), off)
    }

    @Test
    fun turnedOff_orAnotherString_nothingIsShown() {
        val off = screen(sixel = false)
        off.send(solid(8, 12) + "ok")
        assertNull(off.pictures)
        assertEquals("ok", String(off.chars, 0, 2))
        val a = screen()
        a.send("${esc}P1\$r0m$st${esc}P0;1qabc\u0018ok")
        assertNull(a.pictures!!.snapshot())
        assertEquals("ok", String(a.chars, 0, 2))
        a.send("${esc}P0;1q#1~~$esc[1;1HZ")
        assertEquals('Z', a.chars[0])
    }
}
