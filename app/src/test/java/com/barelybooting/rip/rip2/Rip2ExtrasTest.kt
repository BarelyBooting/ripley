package com.barelybooting.rip.rip2

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The mode "RIP 2.0 with extras". One pixel for one unit throughout. */
class Rip2ExtrasTest {
    private fun on(vararg c: String) = Rip2Bench(extras = true).flat(*c)
    private fun off(vararg c: String) = Rip2Bench().flat(*c)

    /** One good example of each command. */
    private val good = listOf(
        "28" + megas(100, 100, 40, 20, 1, 15, 0), "28" + megas(100, 100, 40, 20, 1, 15, 1), "28" + megas(100, 100, 40, 20, 1, 15, 2),
        "28" + megas(50, 100, 40, 20, 1, 15, 0), "29" + megas(100, 100, 40, 20, 15, 18),
        "&" + megas(200, 200, 60, 20, 30), "-" + megas(200, 200, 60, 20, 30), "]" + megas(200, 200, 60, 20, 0, 90, 30),
        "[" + megas(200, 200, 60, 20, 0, 90, 30), "+" + megas(200, 200, 60, 20, 0, 90, 30), "_" + megas(200, 200, 0, 90, 60, 20),
        "<" + megas(2, 4, 10, 10, 90, 10, 90, 90, 10, 90, 3, 30, 30, 60, 30, 30, 60), "j" + megas(5, 6),
    )

    @Test
    fun everyCommandDraws_onlyWithExtras_andTheStreamGoesOn() {
        for (c in good) {
            assertTrue(on(c).count() > 0, c)
            val plain = off(c, "X" + megas(3, 3))
            assertEquals(1, plain.count(), "$c in plain 2.0")
            assertEquals(0xFFFFFF, on(c, "X" + megas(3, 3)).at(3, 3), c)
        }
        // The stack does nothing in plain 2.0 either.
        assertEquals(off().entry(9), off("c09", "^", "c0C", "~", "c09", "X0000").at(0, 0))
        assertEquals(off().entry(12), off("c09", "^", "c0C", "~", "X0000").at(0, 0))
    }

    @Test
    fun ripver_namesTheMode() {
        fun ask(b: Rip2Bench) = b.send("1\u001b0000\$RIPVER\$").engine.drain()!!.toString(Charsets.ISO_8859_1)
        assertEquals("RIPSCRIP020091", ask(on()))
        assertEquals("RIPSCRIP020000", ask(off()))
    }

    @Test
    fun shortOrDamagedCommands_drawNothing() {
        for (c in good) {
            // Two digits less is a field less.
            assertEquals(0, on(c.dropLast(2)).count(), "$c cut short")
            assertEquals(0, on(c.dropLast(1) + "!").count(), "$c damaged")
        }
        val box = "28" + megas(100, 100)
        assertEquals(0, on(box + megas(0, 20, 1, 15, 0), box + megas(20, 0, 1, 15, 0), box + megas(20, 20, 1, 15, 3)).count())
        assertEquals(400, on("29" + megas(100, 100, 20, 20, 15, 35)).count())
        assertEquals(0, on("29" + megas(100, 100, 20, 20, 15, 36), "29" + megas(100, 100, 20, 20, 15, 0)).count())
    }

    @Test
    fun gradient_mixesInTheBox() {
        for (how in 0..1) {
            val b = on("28" + megas(100, 50, 101, 101, 0, 15, how))
            assertEquals(listOf(100, 50, 200, 150), b.box()?.let { listOf(if (how == 0) 100 else it[0], if (how == 1) 50 else it[1], it[2], it[3]) })
            assertEquals(0, b.at(100, 50))
            assertEquals(0xFFFFFF, b.at(200, 150))
            val mid = b.at(150, 100)
            assertTrue((mid and 255) in 0x70..0x90 && (mid shr 16) == (mid and 255), "the middle is ${mid.toString(16)}")
            assertEquals(mid, if (how == 0) b.at(150, 50) else b.at(100, 100))
            assertEquals(0, b.at(201, 100))
            assertEquals(0, b.at(150, 151))
        }
        val r = on("28" + megas(100, 50, 101, 101, 15, 0, 2))
        assertEquals(0xFFFFFF, r.at(150, 100))
        assertEquals(0, r.at(100, 50))
        assertEquals(r.at(120, 100), r.at(180, 100))
        assertTrue((r.at(150, 60) and 255) in 0x80..0xC0, "linear in the squared distance")
    }

    @Test
    fun gradient_andDots_keepToViewportPortAndWriteMode() {
        for (c in listOf("280000ZZZZ0F0F00", "290000ZZZZ0F0Z")) {
            assertEquals(listOf(10, 20, 30, 40), on("v" + megas(10, 20, 30, 40), c).box())
            assertEquals(0, on("v00000000", c).count())
            assertEquals(0, on("W01", c, c).count(), "twice in XOR is nothing")
            val port = on("2P1" + megas(100, 100, 151, 141) + "00020000", c)
            assertEquals(listOf(100, 100, 150, 140), port.box())
        }
    }

    @Test
    fun dots_growWithAlpha_andLeaveTheRestAlone() {
        val counts = (0..35).map { on("29" + megas(8, 8, 64, 64, 15, it)).count() }
        assertEquals(counts.map { it / 64 }, (0..35).map { (it * 64 + 17) / 35 })
        assertEquals(4096, counts.last())
        val b = on("S010C", "B" + megas(0, 0, 63, 63), "29" + megas(0, 0, 64, 64, 15, 18))
        val seen = (0 until 64).flatMap { y -> (0 until 64).map { x -> b.at(x, y) } }.groupingBy { it }.eachCount()
        assertEquals(setOf(b.entry(12), 0xFFFFFF), seen.keys)
        // Boxes side by side join up.
        val whole = on("29" + megas(3, 5, 50, 30, 15, 11)).picture()
        assertEquals(whole, on("29" + megas(3, 5, 21, 30, 15, 11), "29" + megas(24, 5, 29, 30, 15, 11)).picture())
    }

    @Test
    fun ovals_turnCounterclockwise() {
        assertEquals(listOf(140, 180, 260, 220), on("&" + megas(200, 200, 60, 20, 0)).box())
        assertEquals(listOf(180, 140, 220, 260), on("&" + megas(200, 200, 60, 20, 90)).box())
        val b = on("-" + megas(200, 200, 60, 10, 45))
        assertNotEquals(0, b.at(235, 165), "up on the right")
        assertEquals(0, b.at(235, 235))
        assertEquals(b.picture(), on("-" + megas(200, 200, 60, 10, 405)).picture())
        // From three to twelve o'clock, then turned by 90 degrees: from twelve to nine.
        for (c in listOf("]", "[", "+")) {
            val box = on("N00", c + megas(200, 200, 40, 40, 0, 90, 90)).box()!!
            assertTrue(box[2] <= 200 && box[3] <= 200 && box[0] in 160..161 && box[1] in 160..161, "$c $box")
        }
        // The pie holds the centre's side, the chord does not.
        assertNotEquals(0, on("[" + megas(200, 200, 40, 40, 0, 90, 0)).at(205, 195))
        assertEquals(0, on("+" + megas(200, 200, 40, 40, 0, 90, 0)).at(205, 195))
        assertEquals(on("+" + megas(200, 200, 60, 20, 10, 130, 0)).picture(), on("_" + megas(200, 200, 10, 130, 60, 20)).picture())
        assertEquals(0, on("]" + megas(200, 200, 40, 40, 30, 30, 0), "[" + megas(200, 200, 40, 40, 30, 30, 0)).count())
        assertEquals(on("-" + megas(200, 200, 60, 20, 9)).picture(), on("[" + megas(200, 200, 60, 20, 0, 360, 9)).picture())
    }

    @Test
    fun ovals_followFillAndBorder() {
        val c = "-" + megas(200, 200, 60, 20, 30)
        val with = on("S010C", "c0E", "N01", c)
        val without = on("S010C", "c0E", "N00", c)
        assertEquals(with.entry(12), with.at(200, 200))
        assertEquals(without.entry(12), without.at(200, 200))
        val edge = (150..250).firstNotNullOf { x -> with.at(x, 200).takeIf { it != 0 } }
        assertEquals(with.entry(14), edge)
        assertEquals(with.entry(12), (150..250).firstNotNullOf { x -> without.at(x, 200).takeIf { it != 0 } })
    }

    @Test
    fun polygonWithHoles() {
        val outer = megas(4, 10, 10, 90, 10, 90, 90, 10, 90)
        val a = megas(4, 20, 20, 40, 20, 40, 40, 20, 40)
        val c = megas(4, 60, 60, 80, 60, 80, 80, 60, 80)
        val b = on("N00", "S010C", "<03$outer$a$c")
        assertEquals(80 * 80 - 2 * 400, b.count())
        assertEquals(0, b.at(30, 30))
        assertEquals(0, b.at(70, 70))
        assertEquals(b.entry(12), b.at(50, 50))
        val lined = on("N01", "S010C", "c0E", "<03$outer$a$c")
        for ((x, y) in listOf(10 to 50, 20 to 30, 60 to 70)) assertEquals(lined.entry(14), lined.at(x, y), "$x,$y")
        assertEquals(0, on("N00", "W01", "<03$outer$a$c", "<03$outer$a$c").count())
    }

    @Test
    fun polygonWithHoles_limits() {
        fun ring(n: Int) = mega(n) + (0 until n).joinToString("") { megas(100 + it % 2 * 50, 100 + it % 3 * 40) }
        assertTrue(on("<04" + ring(1024).repeat(4)).count() > 0, "4096 points are drawn")
        assertEquals(0, on("<05" + ring(1024).repeat(4) + ring(1)).count(), "4097 are not")
        assertEquals(0, on("<00", "<0100", "<02" + ring(4), "<02" + ring(4) + "00").count())
    }

    @Test
    fun point_usesTheCoordinateSize() {
        assertEquals(listOf(300, 200, 300, 200), on("n3", "j" + mega(300, 3) + mega(200, 3)).box())
        assertEquals(listOf(200, 200, 260, 200), on("n3", "&" + megas(230, 200, 30, 0, 0)).box(), "the others stay at two digits")
    }

    // ---- the state stack ----

    @Test
    fun stack_bringsBackStyleViewportAndPosition() {
        val b = on(
            "c09", "S010C", "N00", "=00000003", "m" + megas(50, 60), "v" + megas(10, 10, 300, 300), "m" + megas(50, 60), "^",
            "c0E", "S0302", "N01", "=00000001", "W01", "Y01000400", "v" + megas(0, 0, 20, 20), "m0000", "~",
        )
        val same = on("c09", "S010C", "N00", "=00000003", "v" + megas(10, 10, 300, 300), "m" + megas(50, 60))
        for (x in listOf(b, same)) x.send("K" + megas(5, 5, 40, 40), "L" + megas(60, 5, 90, 30), "TAbc")
        assertEquals(same.picture(), b.picture())
    }

    @Test
    fun stack_isEightDeep() {
        // Colours 1 to 9 are saved; the ninth does not fit.
        val b = on(*(1..9).flatMap { listOf("c" + mega(it), "^") }.toTypedArray(), "c0F")
        for (i in 0..9) b.send("~", "X" + megas(i, 0))
        assertEquals((8 downTo 1).map { b.entry(it) } + List(2) { b.entry(1) }, (0..9).map { b.at(it, 0) })
        assertEquals(b.entry(14), on("c0E", "~", "~", "X0000").at(0, 0), "nothing saved, nothing changed")
    }

    @Test
    fun stack_isClearedByAReset_andKeepsToItsPort() {
        val b = on("c09", "^", "*", "f" + megas(640, 480), "c0E", "~", "X0000")
        assertEquals(b.entry(14), b.at(0, 0))
        // Saved in port 1; by the time it is restored another port has that number.
        val p = "2P1" + megas(100, 100, 200, 200) + "00020000"
        val q = on(p, "v" + megas(0, 0, 90, 90), "^", "2p1", "2P1" + megas(300, 300, 310, 310) + "00020000", "~", "S010F", "B0000ZZZZ")
        assertEquals(listOf(300, 300, 309, 309), q.box())
        assertEquals(0, q.engine.faults)
    }

    /** Our own demo pictures: they draw, without a fault, the same however they are cut, and need the extras. */
    @Test
    fun demoScenes() {
        val dir = File(javaClass.getResource("/rip2/extras")!!.toURI())
        val scenes = dir.listFiles { f -> f.extension == "rip" }!!.sorted()
        assertTrue(scenes.size >= 6, "${scenes.size} scenes")
        for (f in scenes) {
            val bytes = f.readBytes()
            val e = Rip2Png.draw(bytes, extras = true)
            assertEquals(0, e.faults, f.name)
            val a = IntArray(640 * 480).also(e::snapshot)
            assertNotEquals(a.contentHashCode(), IntArray(640 * 480).also(Rip2Png.draw(bytes)::snapshot).contentHashCode(), f.name)
            val cut = Rip2Bench(extras = true)
            for (i in bytes.indices step 7) cut.engine.feed(bytes.copyOfRange(i, minOf(i + 7, bytes.size)))
            assertEquals(a.contentHashCode(), cut.raw(ByteArray(0)).picture(), f.name)
        }
    }
}
