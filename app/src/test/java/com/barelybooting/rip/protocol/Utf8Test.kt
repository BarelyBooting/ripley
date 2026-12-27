package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** UTF-8 boards: decoding, double-width characters, combining marks, copying, and the raw-byte protocols. JVM tests. */
class Utf8Test {
    private fun decode(b: ByteArray): String {
        val out = StringBuilder()
        val d = Utf8Decoder()
        for (x in b) d.feed(x.toInt() and 255) { out.appendCodePoint(it) }
        return out.toString()
    }

    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    private fun utf8(cols: Int = 80, rows: Int = 25) = Ansi(cols, rows, utf8 = true) { }
    private fun Ansi.feed(b: ByteArray) = b.forEach { accept(it.toInt() and 255) }
    private fun Ansi.feed(s: String) = feed(s.replace("^[", "\u001b").toByteArray(Charsets.UTF_8))
    private fun Ansi.row(r: Int) = Cells.text(chars, ext, r * cols, (r + 1) * cols).trimEnd()

    @Test
    fun brokenInput_givesTheReplacementCharacter_andNeverEatsAControlByte() {
        val r = "\ufffd"
        assertEquals("$r\u001b[1m", decode(hex("E2 82 1B 5B 31 6D")))
        assertEquals("$r\r\n", decode(hex("F0 9F 0D 0A")))
        assertEquals("$r${r}A", decode(hex("C0 AF 41")), "overlong slash")
        assertEquals("$r$r$r", decode(hex("ED A0 80")), "surrogate")
        assertEquals("$r$r$r$r", decode(hex("F4 90 80 80")), "past U+10FFFF")
        assertEquals("$r$r${r}x", decode(hex("E0 80 80 78")), "overlong NUL")
        assertEquals("$r\u00e9", decode(hex("E2 C3 A9")), "a new lead byte starts afresh")
        assertEquals("$r$r", decode(hex("80 FF")))
    }

    /** How many replacements one broken stretch gives is a choice (Java merges a surrogate's bytes); the text is not. */
    @Test
    fun agreesWithJavasDecoder_onRandomBytes() {
        val runs = Regex("\ufffd+")
        val rnd = Random(20261227)
        val lead = intArrayOf(0xC3, 0xE0, 0xE2, 0xED, 0xEF, 0xF0, 0xF4, 0xC1, 0xF5, 0x80, 0x9F, 0xA0, 0xBF, 0x1B, 0x41)
        repeat(20_000) {
            // A sequence cut by the end of input is still waiting here, so both sides get an ending.
            val b = ByteArray(12) { (if (rnd.nextInt(3) == 0) rnd.nextInt(256) else lead[rnd.nextInt(lead.size)]).toByte() } + 'z'.code.toByte()
            assertEquals(String(b, Charsets.UTF_8).replace(runs, "\ufffd"), decode(b).replace(runs, "\ufffd"), b.joinToString(" ") { "%02X".format(it) })
        }
    }

    @Test
    fun textSplitAnywhere_isTheSameText() {
        val bytes = "\u001b[1;32mGrüße 漢字 😀 e\u0301 ┌─┐\r\n".toByteArray(Charsets.UTF_8)
        val whole = utf8().also { it.feed(bytes) }
        assertEquals("Grüße 漢字 😀 e\u0301 ┌─┐", whole.row(0))
        // Through the whole chain, flushed after every packet as the session does.
        for (packet in 1..5) {
            val a = utf8()
            val m = RipMux("RIPSCRIP015410", { a.accept(it) }, { }, { })
            for (p in bytes.toList().chunked(packet)) { p.forEach { m.accept(it.toInt() and 255) }; m.flush() }
            assertArrayEquals(whole.chars, a.chars)
            assertArrayEquals(whole.ext, a.ext)
            assertArrayEquals(whole.fg, a.fg)
        }
    }

    @Test
    fun wideCharactersTakeTwoCells_andMarksTakeNone() {
        val a = utf8().also { it.feed("漢a😀b") }
        assertEquals(6, a.x)
        assertEquals('漢', a.chars[0])
        assertEquals(Cells.TAIL, a.chars[1])
        assertEquals("😀", a.ext!![3])
        val m = utf8().also { it.feed("e\u0301\u0302x") }
        assertEquals(2, m.x)
        assertEquals("e\u0301\u0302", m.ext!![0])
        // A mark after a double-width character, and one after the last column, find their character.
        assertEquals("漢\u3099", utf8().also { it.feed("漢\u3099") }.row(0))
        assertEquals("o\u0308", utf8().also { it.feed("^[[1;80Ho\u0308") }.ext!![79])
        assertNull(utf8().also { it.feed("\u0301plain") }.ext, "nothing to put it on")
    }

    @Test
    fun marksPerCell_areCapped() {
        val a = utf8().also { it.feed("Z" + "\u0335".repeat(100_000) + "y") }
        assertEquals(1 + Cells.MAX_MARKS, a.ext!![0]!!.length)
        assertEquals('y', a.chars[1])
    }

    @Test
    fun aWideCharacterThatDoesNotFit_goesToTheNextLine() {
        val a = utf8().also { it.feed("^[[1;80H漢") }
        assertEquals(' ', a.chars[79])
        assertEquals('漢', a.chars[80])
        val off = utf8().also { it.feed("^[[?7l^[[1;80H漢") }
        assertEquals('漢', off.chars[78])
        assertEquals(0, off.y)
    }

    @Test
    fun overwritingOrMovingHalfACharacter_removesTheOtherHalf() {
        for ((script, want) in listOf(
            "漢字^[[1;2HX" to " X字", "漢字^[[1;1HX" to "X 字", "漢字^[[1;2H語" to " 語",
            "漢字^[[1;2H^[[K" to "", "漢字^[[1;2H^[[X" to "  字", "漢字^[[1;2H^[[@" to "   字", "漢字^[[1;1H^[[P" to " 字",
            "漢字^[[1;2H^[[1K" to "  字", "漢字^[[1;2H^[[J" to "",
        )) {
            val a = utf8().also { it.feed(script) }
            assertEquals(want, a.row(0), script)
            assertWhole(a)
        }
    }

    /** Every right half has its left half, and the other way round. */
    private fun assertWhole(a: Ansi) {
        for (i in a.chars.indices) {
            val w = CharWidth.of(a.ext?.get(i)?.codePointAt(0) ?: a.chars[i].code)
            val tail = i % a.cols < a.cols - 1 && a.chars[i + 1] == Cells.TAIL
            if (a.chars[i] == Cells.TAIL) assertTrue(i % a.cols > 0 && a.chars[i - 1] != Cells.TAIL, "lone right half at $i")
            else assertEquals(w == 2, tail, "cell $i holds ${a.chars[i].code} of width $w")
        }
    }

    @Test
    fun invisibleFormatting_neverReachesTheGrid() {
        val a = utf8().also { it.feed("a\u202Eb\u200Bc\u2066d\u2028e\u0085f\ufeffg") }
        assertEquals("abcdefg", a.row(0))
        assertEquals("👩\u200D💻", utf8().also { it.feed("👩\u200D💻") }.row(0), "a joiner stays")
    }

    @Test
    fun historyKeepsTheText_andRedrawsAreStillFoundEqual() {
        val a = utf8()
        a.feed("漢字 😀 e\u0301\r\n" + "\r\n".repeat(30))
        assertEquals("漢字 😀 e\u0301", a.history().text(0))
        val b = utf8()
        repeat(5) { b.feed("^[[2J^[[Hmenu 😀") }
        assertEquals(1, b.scrollback.size)
        b.feed("^[[2J^[[Hmenu 😺^[[2J")
        assertEquals(2, b.scrollback.size, "a different emoji is a different line")
    }

    @Test
    fun charsetsDoNotMix() {
        assertEquals("├⌐", Ansi { }.also { it.feed("é".toByteArray(Charsets.UTF_8)) }.row(0), "CP437 is as before")
        assertArrayEquals("é漢😀\r".toByteArray(Charsets.UTF_8), encodeText("é漢😀\r", utf8 = true))
        assertArrayEquals(byteArrayOf(0x82.toByte(), 13), encodeText("é\r", utf8 = false))
        assertArrayEquals("?".toByteArray(), encodeText("\ud83d", utf8 = true), "half a character")
    }

    @Test
    fun ripLinesAndTheQuery_areStillReadAsRawBytes() {
        val rip = ByteArrayOutputStream()
        val tx = ByteArrayOutputStream()
        val a = utf8()
        val m = RipMux("RIPSCRIP015410", { a.accept(it) }, { rip.write(it) }, { tx.write(it) })
        val line = "!|@0000".toByteArray() + byteArrayOf(0x82.toByte(), 0xE2.toByte()) + "|\r\n".toByteArray()
        // A character cut short right before the query, and before a RIP line.
        val stream = "é".toByteArray() + hex("E2 82") + "\u001b[!".toByteArray() + "\r\n".toByteArray() + line + "ü".toByteArray()
        for (b in stream) m.accept(b.toInt() and 255)
        m.finish()
        assertEquals("RIPSCRIP015410", tx.toString())
        assertArrayEquals(line.copyOf(line.size - 1), rip.toByteArray())
        assertEquals("é\ufffd", a.row(0))
        assertEquals("ü", a.row(1))
    }

    @Test
    fun widths() {
        for (c in listOf('漢', '한', 'カ', '（', '。')) assertEquals(2, CharWidth.of(c.code), "$c")
        for (c in listOf('a', 'é', 'я', 'ض', '─', '█', '€', '☺')) assertEquals(1, CharWidth.of(c.code), "$c")
        assertEquals(2, CharWidth.of(0x1F600))
        assertEquals(1, CharWidth.of(0x1FB00), "legacy computing blocks")
        assertEquals(0, CharWidth.of(0x0301))
        assertEquals(0, CharWidth.of(0xFE0F))
        for (cp in 0..0x10FFFF) assertTrue(CharWidth.of(cp) in -1..2)
    }

    /** Escape-heavy random input at every size in both encodings: no exception, and a sound grid afterwards. */
    @Test
    fun hostileInput_atEverySize_inBothEncodings() {
        val sizes = com.barelybooting.rip.session.TermSize.entries.map { it.cols to it.rows } + listOf(2 to 2, 3 to 5)
        val some = listOf("漢", "😀", "\u0301", "\ufe0f", "é").map { it.toByteArray(Charsets.UTF_8) }
        for ((cols, rows) in sizes) for (utf8 in listOf(false, true)) {
            val rnd = Random(cols * 1000 + rows + if (utf8) 1 else 0)
            val a = Ansi(cols, rows, utf8) { }
            val feed: (Int) -> Unit = { b ->
                a.accept(b)
                if (a.x !in 0 until cols || a.y !in 0 until rows) throw AssertionError("cursor ${a.x},${a.y} in $cols x $rows")
            }
            repeat(150_000) {
                when (rnd.nextInt(10)) {
                    in 0..3 -> {
                        feed(27); feed('['.code)
                        if (rnd.nextInt(6) == 0) feed('?'.code)
                        repeat(rnd.nextInt(4)) { i ->
                            if (i > 0) feed(if (rnd.nextInt(9) == 0) ':'.code else ';'.code)
                            val n = when (rnd.nextInt(6)) {
                                0 -> 99999999
                                1 -> rnd.nextInt(rows + 3)
                                2 -> listOf(38, 48, 2, 5, 7, 25, 33).random(rnd)
                                else -> rnd.nextInt(cols + 3)
                            }
                            "$n".forEach { feed(it.code) }
                        }
                        feed("ABCDEFGHJKLMPSTXZ@bdfhlmnrsu".random(rnd).code)
                    }
                    4 -> { feed(27); feed("78DEMc(#[]".random(rnd).code) }
                    5 -> feed(rnd.nextInt(256))
                    6 -> feed(intArrayOf(7, 8, 9, 10, 12, 13, 27, 92).random(rnd))
                    else -> some.random(rnd).forEach { feed(it.toInt() and 255) }
                }
            }
            if (utf8) assertWhole(a) else assertNull(a.ext)
            assertEquals(cols * rows, a.chars.size)
            assertTrue((a.fg + a.bg).all { it in 0..15 || it ushr 24 == 0xff })
            a.ext?.forEach { assertTrue((it?.length ?: 0) <= 2 + 2 * Cells.MAX_MARKS) }
            val h = a.history()
            assertTrue(h.lines <= a.scrollback.capacity + rows)
            for (i in 0 until h.lines) assertTrue(Cells.TAIL !in h.text(i))
        }
    }
}
