package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BoardProbeTest {
    private val esc = "\u001b"

    /** One character is one byte. */
    private fun seen(s: String, replies: StringBuilder = StringBuilder()): BoardSeen {
        val p = BoardProbe { replies.append(String(it, Charsets.ISO_8859_1)) }
        s.forEach { p.accept(it.code) }
        return p.finish()
    }

    private fun utf8(s: String) = String(s.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)

    @Test
    fun plainText_showsNothing() {
        assertEquals(BoardSeen(), seen("Welcome to Example BBS!\r\nLogin: "))
        assertEquals(BoardSeen(), seen(""))
    }

    @Test
    fun ripIsSeenWhenAskedFor_inBothForms_andAnswered() {
        for (q in listOf("$esc[!", "$esc[0!")) {
            val sent = StringBuilder()
            assertEquals(BoardSeen(rip = true), seen("Hello\r\n$q", sent))
            assertEquals("RIPSCRIP020000", sent.toString())
        }
    }

    @Test
    fun ripLines_countAtTheStartOfALineOnly() {
        assertEquals(BoardSeen(rip = true), seen("!|*|w0000270M10|c0F\r\n"))
        assertEquals(BoardSeen(rip = true), seen("Hi\r\n$esc[K!|*"), "no line end yet")
        assertEquals(BoardSeen(), seen("Wow!|this is text\r\n"))
    }

    @Test
    fun ripTwo_needsACommandThatOnlyRip2Has() {
        assertEquals(BoardSeen(rip = true, ripTwo = true), seen("!|*|2P1000000000\r\n"))
        assertEquals(BoardSeen(rip = true, ripTwo = true), seen("!|*|2s1"), "no line end yet")
        assertEquals(BoardSeen(rip = true), seen("!|1K|c0F|L00001A1A|T2P text\r\n"))
    }

    @Test
    fun colorIsAnSgrSequence_notJustAnyEscape() {
        assertEquals(BoardSeen(color = true), seen("$esc[1;33mHi"))
        assertEquals(BoardSeen(color = true), seen("$esc[m"))
        assertEquals(BoardSeen(), seen("$esc[2J$esc[10;5H$esc[?25h mm $esc[>4m"))
    }

    @Test
    fun sixelIsAPicture_notAnotherDeviceString() {
        assertEquals(BoardSeen(sixel = true), seen("${esc}P0;1;0q#1~~$esc\\"))
        assertEquals(BoardSeen(), seen("${esc}P\$qm$esc\\ ${esc}P1|q$esc\\"))
    }

    @Test
    fun askingForTheCharacterSize_meansSixel() {
        assertEquals(BoardSeen(rip = true, sixel = true), seen("$esc[!_\r$esc[K$esc[16t$esc[c"))
        assertEquals(BoardSeen(), seen("$esc[c$esc[6n$esc[18t$esc[1;16t$esc[16m".replace("$esc[16m", "")), "other questions")
    }

    @Test
    fun highBytes_areUtf8OnlyWhenAllOfThemFit() {
        assertEquals(BoardSeen.Text.UTF_8, seen(utf8("Caf\u00e9 \u2500\u2500")).text)
        assertEquals(BoardSeen.Text.CLASSIC, seen("\u00c9\u00cd\u00cd\u00bb").text)
        assertEquals(BoardSeen.Text.CLASSIC, seen(utf8("\u00e9") + "\u00db\u00db").text, "one bad byte decides")
        assertEquals(BoardSeen.Text.UTF_8, seen(utf8("\u00e9\u2500").dropLast(1)).text, "cut off at the end of the call")
    }

    @Test
    fun splitAnywhere_givesTheSameAnswer() {
        val s = "$esc[0!$esc[6n\r\n!|*|2P10000|c0F\r\n$esc[1;31m" + utf8("\u2588\u00e9") + "${esc}Pq#1~$esc\\$esc[c"
        val whole = StringBuilder()
        val all = BoardSeen(rip = true, ripTwo = true, color = true, sixel = true, text = BoardSeen.Text.UTF_8)
        assertEquals(all, seen(s, whole))
        // Byte by byte is the only way in; through Wire, any cut of the packets comes to the same.
        for (cut in 1 until s.length) {
            val sent = StringBuilder()
            val p = BoardProbe { sent.append(String(it, Charsets.ISO_8859_1)) }
            val w = Wire(java.io.ByteArrayOutputStream()) { p.accept(it) }
            listOf(s.take(cut), "\u00ff\u00f1", s.drop(cut)).forEach { part -> part.forEach { w.accept(it.code) } }
            assertEquals(all, p.finish(), "cut at $cut")
            assertEquals(whole.toString(), sent.toString(), "cut at $cut")
        }
    }

    @Test
    fun answersCursorAndDeviceQueries_andNothingElse() {
        val sent = StringBuilder()
        seen("Press ESC twice or type your name: $esc[6n$esc[5n$esc[c\u0005", sent)
        assertEquals("$esc[1;36R$esc[0n$esc[?62;4;22c", sent.toString())
    }
}
