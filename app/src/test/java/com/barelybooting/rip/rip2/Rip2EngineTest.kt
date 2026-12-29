package com.barelybooting.rip.rip2

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Positions and rules here are RIPterm 2.30's, measured from its pictures of our own scenes, or the 2.00 reference's. */
class Rip2EngineTest {
    private fun bench() = Rip2Bench()
    private fun ByteArray?.text() = this?.toString(Charsets.ISO_8859_1)

    // ---- numbers, coordinates, colours ----

    @Test
    fun a350LinePicture_isStretchedTo480() {
        val b = bench().send("X" + megas(5, 31), "X" + megas(5, 349))
        assertEquals(b.entry(15), b.at(5, 42))
        assertEquals(b.entry(15), b.at(5, 478))
        assertEquals(2, b.count())
    }

    @Test
    fun coordinateSize_andUltraNums() {
        val b = bench().flat("n4", "X" + mega(300, 4) + mega(200, 4), "n9", "X" + megas(10, 11), "J1S", "X4&10", "J10", "X" + megas(12, 13))
        for ((x, y) in listOf(300 to 200, 10 to 11, 4 * 64 + 63 to 64, 12 to 13)) assertEquals(b.entry(15), b.at(x, y), "$x,$y")
        assertEquals(4, b.count())
    }

    @Test
    fun worldFrame_scalesPositions_andCirclesStayRound() {
        val b = bench().send("n3", "f" + mega(1280, 3) + mega(960, 3), "C" + mega(400, 3) + mega(400, 3) + mega(100, 3))
        assertEquals(listOf(150, 150, 250, 250), b.box())
    }

    @Test
    fun defaultPalette() {
        val p = Rip2Palette.defaults()
        assertEquals(listOf(0x000000, 0x0000AA, 0xAA5500, 0x555555, 0xFFFFFF), listOf(0, 1, 6, 8, 15).map { p[it] })
        assertEquals(0xFFFFFF, p[31])
        assertEquals(0xFFFFFF, p[255])
        assertEquals(256, p.size)
    }

    @Test
    fun paletteCommands() {
        val b = bench().flat("c01", "X0000", "a01" + mega(63), "c02", "X0100", "d2" + "8" + "0Fu0") // d: entry 2 written "02"? no: short, ignored
        assertEquals(0xFFFFFF, b.at(0, 0))
        assertEquals(b.entry(2), b.at(1, 0))
        b.send("d028" + "3m00") // 3 * 64^3 + 48 * 64^2 = 0x0F0000
        assertEquals(0x0C0000, b.at(1, 0))
        b.send("d027" + "0000")
        assertEquals(0x0C0000, b.at(1, 0), "only 8 bits is taken")
        b.send("D02018" + "00000003")
        assertEquals(0x000000, b.at(0, 0))
        b.send("Q" + (0 until 16).joinToString("") { mega(if (it == 1) 4 else 0) })
        assertEquals(0xAA0000, b.at(0, 0))
    }

    @Test
    fun directColour_takesTheNearestEntry() {
        val p = Rip2Palette.defaults()
        assertEquals(15, Rip2Palette.nearest(p, 0xFFFFFF))
        assertEquals(0, Rip2Palette.nearest(p, 0))
        val b = bench().flat("M18", "cF&00", "X0000", "M0", "c04", "X0100")
        assertEquals(p[Rip2Palette.nearest(p, Rip2Palette.direct(15 * 64 * 64 * 64 + 63 * 64 * 64))], b.at(0, 0))
        assertEquals(p[4], b.at(1, 0))
    }

    @Test
    fun writeModes() {
        // Over a bar of colour 5, with colour 3.
        for ((mode, want) in mapOf("00" to 3, "01" to 6, "02" to 7, "03" to 1, "04" to 252, "05" to 3)) {
            val b = bench().flat("S0105", "B" + megas(0, 0, 20, 20), "W$mode", "c03", "X0303", "S0103", "B" + megas(5, 5, 9, 9))
            assertEquals(b.entry(want), b.at(3, 3), "pixel, mode $mode")
            assertEquals(b.entry(want), b.at(6, 6), "bar, mode $mode")
        }
        // One object touches a pixel once, also where its own lines cross.
        val b = bench().flat("W01", "R" + megas(5, 5, 9, 9))
        assertEquals(16, b.count())
    }

    @Test
    fun viewport_movesAndClips() {
        val b = bench().flat("v" + megas(100, 50, 119, 69), "S010F", "B" + megas(0, 0, 200, 200))
        assertEquals(listOf(100, 50, 119, 69), b.box())
        b.send("v00000000", "S0104", "B" + megas(0, 0, 200, 200))
        assertEquals(b.entry(15), b.at(110, 60), "no drawing while the viewport is off")
        b.send("v" + megas(110, 60, 200, 200), "k04", "E")
        assertEquals(0, b.at(110, 60), "erase is to colour 0")
        assertEquals(b.entry(15), b.at(109, 59))
    }

    // ---- shapes ----

    @Test
    fun thickLines_areASquarePen() {
        for ((t, from, to) in listOf(Triple(1, 0, 0), Triple(2, -1, 0), Triple(3, -1, 1), Triple(4, -2, 1), Triple(5, -2, 2))) {
            val b = bench().flat("=000000" + mega(t), "L" + megas(50, 50, 60, 50))
            assertEquals(listOf(50 + from, 50 + from, 60 + to, 50 + to), b.box(), "thickness $t")
        }
    }

    @Test
    fun linePatterns() {
        fun row(vararg c: String) = bench().flat(*c, "L" + megas(0, 0, 15, 0)).let { b -> (0..15).joinToString("") { if (b.at(it, 0) != 0) "#" else "." } }
        assertEquals("..##..##..##..##", row("=01000001"))
        assertEquals("...####...######", row("=02000001"))
        assertEquals("...#####...#####", row("=03000001"))
        assertEquals("#...............", row("=04000101")) // a user pattern starts at its lowest bit
        assertEquals("################", row("k01", "=11000001"))
    }

    @Test
    fun circle_isTheMeasuredWalk() {
        val b = bench().flat("C" + megas(50, 50, 40))
        assertEquals(listOf(10, 10, 90, 90), b.box())
        assertEquals(4 * (40 + 40), b.count())
        for (r in listOf(0, 1, 2, 7, 33)) assertEquals(maxOf(1, 8 * r), bench().flat("C" + megas(50, 50, r)).count(), "radius $r")
    }

    @Test
    fun arcs_goCounterclockwise() {
        val b = bench().flat("A" + megas(100, 100, 0, 90, 40))
        val box = b.box()!!
        assertTrue(box[0] >= 100 && box[3] <= 100, "$box")
        assertNull(bench().flat("A" + megas(100, 100, 45, 45, 40)).box())
        assertEquals(bench().flat("C" + megas(100, 100, 40)).picture(), bench().flat("A" + megas(100, 100, 0, 360, 40)).picture())
        val wrap = bench().flat("A" + megas(100, 100, 270, 90, 40)).box()!!
        assertTrue(wrap[0] >= 99 && wrap[1] < 62 && wrap[3] > 138, "$wrap")
    }

    @Test
    fun twoThickHalves_makeAWholeRing() {
        val ring = bench().flat("=00000005", "C" + megas(100, 100, 40))
        val halves = bench().flat("=00000005", "A" + megas(100, 100, 0, 180, 40), "A" + megas(100, 100, 180, 360, 40))
        assertEquals(ring.picture(), halves.picture())
    }

    @Test
    fun filledShapes_withoutBorder_areOneShort() {
        val q = megas(10, 10, 30, 40)
        assertEquals(listOf(10, 10, 30, 40), bench().flat("B$q").box())
        assertEquals(listOf(10, 10, 30, 40), bench().flat("K$q").box())
        assertEquals(listOf(10, 10, 29, 39), bench().flat("N00", "K$q").box())
        assertEquals(listOf(10, 10, 29, 29), bench().flat("N00", "G" + megas(20, 20, 10)).box())
        assertEquals(listOf(10, 10, 29, 39), bench().flat("N00", "u" + q + "04").box())
        assertEquals(listOf(10, 10, 29, 39), bench().flat("N00", "p04" + megas(10, 10, 30, 10, 30, 40, 10, 40)).box())
    }

    @Test
    fun polygonFill_isEvenOdd() {
        // Two squares, one inside the other, joined by an edge there and back.
        val pts = megas(10, 10, 50, 10, 50, 50, 10, 50, 10, 10, 20, 20, 40, 20, 40, 40, 20, 40, 20, 20)
        val b = bench().flat("N00", "S0104", "p0A$pts")
        assertEquals(b.entry(4), b.at(12, 30))
        assertEquals(0, b.at(30, 30))
    }

    @Test
    fun fillPatterns_sitOnTheScreenGrid() {
        val b = bench().flat("k01", "S0304", "B" + megas(8, 8, 23, 23)) // 01 02 04 08 10 20 40 80
        for (i in 0..7) for (j in 0..7) assertEquals(b.entry(if (j == 7 - i) 4 else 1), b.at(8 + j, 8 + i), "$j,$i")
        b.send("s80000000000000000E", "B" + megas(8, 8, 23, 23)) // 80 in base 36 is 288: the low 8 bits count
        assertEquals(b.entry(1), b.at(9, 8))
    }

    @Test
    fun bezier_startsAndEndsOnItsPoints() {
        val b = bench().flat("Z" + megas(10, 10, 60, 10, 60, 50, 10, 70, 10))
        assertEquals(b.entry(15), b.at(10, 10))
        assertEquals(b.entry(15), b.at(10, 70))
        assertTrue(b.box()!![2] in 40..50)
        val z = bench().flat("z0204" + megas(10, 10) + "0" + megas(60, 10) + "1" + megas(60, 30, 40, 60, 10, 60))
        assertEquals(z.entry(15), z.at(10, 35), "closed")
        val t = bench().flat("t0204" + megas(10, 10) + "0" + megas(60, 10) + "1" + megas(60, 30, 40, 60, 10, 60))
        assertEquals(0, t.at(10, 35), "open")
        val x = bench().flat("S0104", "x0204" + megas(10, 10) + "0" + megas(60, 10) + "1" + megas(60, 30, 40, 60, 10, 60))
        assertEquals(x.entry(4), x.at(20, 30), "filled")
    }

    @Test
    fun floodFill_stopsAtTheBorder() {
        val b = bench().flat("R" + megas(10, 10, 50, 50), "S0104", "F" + megas(20, 20) + "0F")
        assertEquals(b.entry(4), b.at(11, 11))
        assertEquals(b.entry(4), b.at(49, 49))
        assertEquals(b.entry(15), b.at(50, 50))
        assertEquals(0, b.at(51, 51))
    }

    // ---- text ----

    @Test
    fun text_goesOnWhereItEnded() {
        val one = bench().flat("@" + megas(10, 10) + "AB").picture()
        assertEquals(one, bench().flat("m" + megas(10, 10), "TA", "TB").picture())
        for (font in 0..10) assertTrue(bench().flat("Y" + mega(font) + "000400", "@" + megas(100, 100) + "Ag").count() > 20, "font $font")
    }

    @Test
    fun text_justification() {
        fun box(flags: Int) = bench().flat("Y010004" + mega(flags), "@" + megas(200, 200) + "HHHH").box()!!
        val left = box(0)
        assertTrue(left[0] >= 200 && left[1] >= 200)
        assertTrue(box(2)[2] <= 200)
        assertTrue(box(4).let { it[0] < 200 && it[2] > 200 })
        assertTrue(box(16)[3] <= 200)
        assertTrue(box(32)[3] in 198..200)
        assertTrue(bench().flat("Y01010400", "@" + megas(200, 200) + "HHHH").box()!!.let { it[3] - it[1] > it[2] - it[0] }, "vertical")
        assertEquals(bench().flat("@" + megas(200, 200) + "H").picture(), bench().flat("Y00000103", "@" + megas(200, 200) + "H").picture(), "right and centre together: ignored")
    }

    @Test
    fun outlineFont_isDrawnWithOurs() {
        val b = bench().flat("y00000W0L000000001a1a000000Dixon", "@" + megas(50, 50) + "Text")
        assertTrue(b.count() > 50)
    }

    // ---- images and ports ----

    @Test
    fun getAndPut() {
        val b = bench().flat("S0104", "B" + megas(10, 10, 19, 19), "1C" + megas(10, 10, 19, 19) + "0", "1P" + megas(100, 100) + "000")
        assertEquals(b.entry(4), b.at(100, 100))
        assertEquals(b.entry(4), b.at(109, 109))
        assertEquals(0, b.at(110, 110))
        b.send("1P" + megas(100, 100) + "010")
        assertEquals(0, b.at(105, 105), "XOR takes it away")
        b.send("*", "1P" + megas(1, 1) + "000")
        assertNull(b.box(), "a reset forgets the clipboard")
    }

    @Test
    fun copyAndScroll() {
        val b = bench().flat("S0104", "B" + megas(10, 10, 19, 19), "S0102", "1G" + megas(10, 10, 19, 19) + "30" + mega(15))
        assertEquals(b.entry(4), b.at(12, 24))
        assertEquals(b.entry(2), b.at(12, 12))
        b.send("1g" + megas(10, 15, 20, 25, 300, 300) + "00")
        assertEquals(b.entry(4), b.at(305, 305))
    }

    @Test
    fun ports_haveTheirOwnPixels_andCopyBetween() {
        val b = bench().flat("2P1" + megas(0, 0, 50, 40) + "00030000", "S0104", "B" + megas(0, 0, 99, 99))
        assertNull(b.box(), "off screen")
        b.send("2s00000", "2C1" + megas(0, 0, 0, 0) + "0" + megas(200, 100, 0, 0) + "000000")
        assertEquals(listOf(200, 100, 249, 139), b.box())
        b.send("E", "2C1" + megas(0, 0, 0, 0) + "0" + megas(200, 100, 300, 180) + "000000")
        assertEquals(listOf(200, 100, 299, 179), b.box())
        b.send("E", "2p10", "2C1" + megas(0, 0, 0, 0) + "0" + megas(200, 100, 0, 0) + "000000")
        assertNull(b.box(), "deleted")
        // A screen port moves the origin; the last port has the number Z.
        b.send("2PZ" + megas(300, 200, 310, 210) + "00020000", "B" + megas(0, 0, 99, 99))
        assertEquals(listOf(300, 200, 309, 209), b.box())
        b.send("2s50000", "X0000")
        assertNotEquals(0, b.at(0, 0), "a port that is not there selects port 0")
    }

    @Test
    fun protectedPorts_surviveAReset() {
        val b = bench().flat("2P1" + megas(0, 0, 20, 20) + "00030000", "S0104", "B" + megas(0, 0, 99, 99), "2s004000", "*")
        b.send("f" + megas(640, 480), "2C1" + megas(0, 0, 0, 0) + "0" + megas(200, 100, 0, 0) + "000000")
        assertEquals(b.entry(4), b.at(205, 105))
        b.send("h2" + "000G") // too short to be a header: nothing
        b.send("h20" + "000G" + "00", "f" + megas(640, 480), "2C1" + megas(0, 0, 0, 0) + "0" + megas(200, 100, 0, 0) + "000000")
        assertNull(b.box(), "a hard reset takes them too")
    }

    @Test
    fun tables_keepTheirOwnSettings() {
        val b = bench().flat("c04", "2Y10", "c02", "X0000", "2Y00", "X0100", "2Y10", "X0200")
        assertEquals(listOf(2, 4, 2).map(b::entry), (0..2).map { b.at(it, 0) })
        b.send("2A05", "a02" + mega(63), "2A00")
        assertEquals(b.entry(2), b.at(0, 0))
        b.send("2A05")
        assertEquals(0xFFFFFF, b.at(0, 0))
        b.send("2A00", "2E03", "J1S", "n4", "2E00", "X" + megas(9, 9))
        assertNotEquals(0, b.at(9, 9))
    }

    // ---- mouse, time, host ----

    @Test
    fun mouseFields_answerATap() {
        val b = bench().flat("1M00" + megas(10, 10, 30, 30) + "0000000" + "one^M", "1M00" + megas(20, 20, 40, 40) + "0000000" + "two^^\$RIPVER\$\$NOPE\$")
        assertEquals("one\r", b.engine.tap(10, 10).text())
        assertEquals("two^RIPSCRIP020000", b.engine.tap(25, 25).text(), "the newest on top")
        assertNull(b.engine.tap(41, 41))
        val before = b.engine.regionRevision
        b.send("1K")
        assertNull(b.engine.tap(25, 25))
        assertTrue(b.engine.regionRevision > before)
    }

    @Test
    fun buttons_areDrawn_andAnswer() {
        // Plain, bevelled 2 wide, mouse, surface 7, bright 15, dark 8.
        val style = "1B" + megas(0, 0, 2) + mega(256 or 512 or 1024, 4) + megas(2, 15, 0, 15, 8, 7, 0, 0, 14, 7) + "000000"
        val b = bench().flat(style, "1U" + megas(100, 100, 200, 130, 0) + "00<>Go<>G^m")
        assertEquals(listOf(98, 98, 201, 131), b.box())
        assertEquals(b.entry(7), b.at(110, 110))
        assertEquals(b.entry(15), b.at(150, 98))
        assertEquals(b.entry(8), b.at(150, 131))
        assertEquals("G\r", b.engine.tap(99, 99).text())
        b.send("1k" + megas(90, 90, 210, 140) + "000100000000".take(4))
        assertNull(b.engine.tap(99, 99))
    }

    /** Rows and columns as RIPterm 2.30 drew the same faces (tests/rip2/scenes_i.py). Font 1 is 22 wide a letter there too. */
    @Test
    fun buttonLabels_standWhereRiptermPutsThem() {
        fun label(font: Int, h: Int, orient: Int = 2, flags: Int = 0, text: String = "H", frame: Int = 480): List<Int> {
            // A black face, so that only the label shows.
            val style = "1B" + megas(0, 0, orient) + mega(256 or flags, 4) + megas(0, 15, 0, 15, 8, 0, 0, 0, 14, 7) + "000000"
            val y = if (frame == 480) 79 else 58
            return bench().send("w0000000000", "f" + megas(640, frame), "Y" + megas(font, 0, 4, 0), style,
                "1U" + megas(255, y, 315, y + h, 0) + "00<>$text<>").box()!!
        }
        assertEquals(listOf(89, 110), label(1, 40).let { listOf(it[1], it[3]) })
        assertEquals(listOf(90, 111), label(1, 42).let { listOf(it[1], it[3]) })
        assertEquals(85, label(1, 30, frame = 350)[1], "the default frame")
        assertEquals(listOf(88, 268), label(0, 40).let { listOf(it[1], it[0]) }, "font 0")
        assertEquals(label(1, 40), label(1, 40, flags = 8192), "no descender: the flag changes nothing")
        assertTrue(label(1, 40, flags = 8192, text = "Hg")[1] < label(1, 40, text = "Hg")[1])
    }

    @Test
    fun aButtonThatResets_clearsTheScreen() {
        val style = "1B" + megas(0, 0, 2) + mega(256 or 1024 or 4, 4) + megas(0, 15, 0, 15, 8, 7, 0, 0, 14, 7) + "000000"
        val b = bench().flat(style, "1U" + megas(100, 100, 200, 130, 0) + "00<>Go<>x")
        assertEquals("x", b.engine.tap(150, 110).text())
        assertNull(b.tick().box())
        assertNull(b.engine.tap(150, 110))
    }

    @Test
    fun delays_holdBackWhatFollows() {
        val b = bench().flat("X0000", "3D" + mega(30, 4), "X0100")
        assertEquals(1, b.count())
        assertEquals(1500, b.engine.nextWakeMillis())
        b.send("X0200")
        assertEquals(1, b.count(), "later input waits too")
        b.now = 1499
        assertEquals(1, b.tick().count())
        b.now = 1500
        assertEquals(3, b.tick().count())
        assertEquals(-1, b.engine.nextWakeMillis())
    }

    @Test
    fun queries_sendOnlyKnownValues() {
        val b = bench().send("1\u001b0000\$RIPVER\$^M")
        assertEquals("RIPSCRIP020000\r", b.engine.drain().text())
        assertNull(b.engine.drain())
        b.send("1\u001b0000rm -rf /^M", "1\u001b0000\$FULL_NAME\$^M", "1\u001b0000type me \$COLORS\$^M")
        assertEquals("  256\r", b.engine.drain().text(), "the board's own words are never typed back")
        b.send("1F000000any.icn", "1F010000any.icn")
        assertEquals("00\r", b.engine.drain().text())
    }

    @Test
    fun featureQuery_answersForWhatRipleyDoes() {
        fun ask(q: String) = bench().send("1\u001b0000\$IFS($q)\$^m").engine.drain()?.text()
        assertEquals("0\r", ask("JPEG"), "a 1995 weather door waits for this answer")
        assertEquals("1\r", ask("ZMODEM"))
        assertEquals("1\r", ask("ansi"))
        assertEquals("0\r", ask("NOPE"))
        assertEquals("_EMULATIONS,_LANGUAGES,_PROTOCOLS\r", ask("LIST"))
        assertEquals("ANSI,RIPSCRIP\r", ask("LIST, _EMULATIONS"))
        assertEquals("ANSI,ENG,RIPSCRIP,XMODEM,XMODEM1K,XMODEMCRC,YMODEM,ZMODEM,ZMODEMCR\r", ask("LIST, ALL"))
        assertEquals("\r", ask("LIST,_AUDIO"))
        for (bad in listOf("", "LIST,ALL,X")) assertNull(ask(bad), bad)
    }

    @Test
    fun fileCommands_drawAPlaceholder_orNothing() {
        val b = bench().flat("1I" + megas(100, 100) + "00010" + "MISSING")
        assertEquals(100, b.box()!![0])
        assertEquals(0, b.at(120, 120))
        assertNull(bench().flat("1W0X.ICN", "1R00000000X.RIP", "1w0000X.WAV", "1D00000A,1:B?C?", "9\u001b0000000X<>", "3e1234").box())
    }

    @Test
    fun textWindow_isGivenInPicturePixels() {
        val b = bench()
        assertNull(b.engine.textWindow)
        b.send("w" + megas(10, 5, 49, 14) + "12")
        assertEquals(Rip2TextWindow(80, 96, 399, 285, 40, 10), b.engine.textWindow)
        assertEquals(false, b.send("w00000000" + "00").engine.textWindow!!.active)
        assertNull(b.send("*").engine.textWindow)
        b.engine.drainText()
        b.send("g" + megas(4, 2), ">")
        assertEquals("\u001b[3;5H\u001b[K", b.engine.drainText())
        assertNull(b.engine.drainText())
    }

    @Test
    fun reset_isANewEngine() {
        val b = bench().flat("X0000", "1M00" + megas(10, 10, 30, 30) + "0000000one", "3D0010", "X0100", "c0")
        b.engine.reset()
        assertEquals(-1, b.engine.nextWakeMillis())
        assertNull(b.engine.tap(20, 20))
        assertEquals(bench().send("X0909").picture(), b.send("X0909").picture())
    }

    @Test
    fun anySplit_drawsTheSamePicture() {
        val scene = Rip2Fuzz.scene().toByteArray(Charsets.ISO_8859_1)
        val whole = bench().raw(scene)
        assertTrue(whole.count() > 1000)
        for (size in listOf(1, 2, 3, 7, 64)) {
            val b = bench()
            for (i in scene.indices step size) b.engine.feed(scene.copyOfRange(i, minOf(i + size, scene.size)))
            assertEquals(whole.picture(), b.tick().picture(), "pieces of $size")
        }
        assertArrayEquals(null, whole.engine.drain())
    }
}
