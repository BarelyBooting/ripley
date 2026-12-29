package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** 1.0: the sequences modern and classic boards use beyond the alpha's set. JVM tests. */
class AnsiSequencesTest {
    private val replies = ArrayList<String>()

    /** `^[` stands for ESC in the scripts below. */
    private fun screen(s: String) = Ansi { replies.add(it) }.also { it.feed(s) }
    private fun Ansi.feed(s: String) = s.replace("^[", "\u001b").forEach { accept(it.code) }
    private fun Ansi.row(r: Int) = String(chars, r * Ansi.W, Ansi.W).trimEnd()
    private fun Ansi.rows(n: Int) = (0 until n).map { row(it) }
    private fun Ansi.kept() = history().let { h -> (0 until h.lines).map(h::text) }

    private val five = "one\r\ntwo\r\nthree\r\nfour\r\nfive"

    @Test
    fun insertAndDeleteLine_moveTheLinesBelow() {
        assertEquals(listOf("one", "", "", "two", "three"), screen("$five^[[2;1H^[[2L").rows(5))
        assertEquals(listOf("one", "four", "five", ""), screen("$five^[[2;1H^[[2M").rows(4))
        assertEquals(listOf("one", ""), screen("$five^[[2;1H^[[9999M").rows(2))
    }

    @Test
    fun insertDeleteAndEraseCharacter_stayOnTheLine() {
        assertEquals(listOf("ab  cdef", "next"), screen("abcdef\r\nnext^[[1;3H^[[2@").rows(2))
        assertEquals(listOf("abef", "next"), screen("abcdef\r\nnext^[[1;3H^[[2P").rows(2))
        assertEquals(listOf("ab  ef", "next"), screen("abcdef\r\nnext^[[1;3H^[[2X").rows(2))
        for (c in "@PX") assertEquals(listOf("ab", "next"), screen("abcdef\r\nnext^[[1;3H^[[9999$c").rows(2), "$c")
    }

    @Test
    fun insertedCells_takeTheCurrentBackground() {
        val a = screen("abc^[[1;2H^[[44m^[[2@")
        assertEquals(listOf(0, 4, 4, 0), a.bg.take(4))
    }

    @Test
    fun scrollUpAndDown_leaveTheCursor() {
        val up = screen("$five^[[3;2H^[[2S")
        assertEquals(listOf("three", "four", "five", ""), up.rows(4))
        assertEquals(1 to 2, up.x to up.y)
        assertEquals(listOf("one", "two"), up.kept().take(2), "what scrolls off the top is kept")
        assertEquals(listOf("", "", "one", "two"), screen("$five^[[2T").rows(4))
        assertEquals(listOf("one", "two"), screen("$five^[[1;2;3;4;5T").rows(2), "mouse tracking form, not a scroll")
    }

    @Test
    fun scrollRegion_scrollsOnlyItsOwnLines() {
        val a = screen("$five^[[2;4r")
        assertEquals(0 to 0, a.x to a.y, "setting the region homes the cursor")
        a.feed("^[[4;1H\nnew")
        assertEquals(listOf("one", "three", "four", "new", "five"), a.rows(5))
        assertEquals(0, a.scrollback.size, "lines leaving a region below the top are not history")
        a.feed("^[[2;1H^[M")
        assertEquals(listOf("one", "", "three", "four", "five"), a.rows(5))
        a.feed("^[[2;1H^[M^[[r^[[25;1H\n")
        assertEquals("", a.row(0), "the full screen scrolls again")
        assertEquals(1, a.scrollback.size)
    }

    @Test
    fun scrollRegion_badValuesAreIgnored_andInsertLineRespectsIt() {
        for (bad in listOf("5;5", "9;2", "26;30")) {
            val a = screen("$five^[[${bad}r")
            assertEquals(4 to 4, a.x to a.y, bad)
        }
        assertEquals(listOf("one", "", "two", "three", "five"), screen("$five^[[1;4r^[[2;1H^[[L").rows(5))
        assertEquals(listOf("one", "two", "three", "four", "five"), screen("$five^[[1;2r^[[4;1H^[[L").rows(5), "outside the region")
    }

    @Test
    fun lineAboveAStatusLine_goesToHistory() {
        val a = screen("^[[1;24r^[[25;1Hstatus^[[24;1Hlast\r\n\n")
        assertEquals("status", a.row(24))
        assertEquals(2, a.scrollback.size)
    }

    @Test
    fun indexNextLineAndReverseIndex() {
        assertEquals(listOf("ab", "  c", "d"), screen("ab^[Dc^[Ed").rows(3))
        val a = screen("ab\r\ncd^[Me")
        assertEquals(listOf("abe", "cd"), a.rows(2))
        assertEquals(listOf("", "ab"), screen("ab^[M").rows(2))
    }

    @Test
    fun nextAndPreviousLine() {
        val a = screen("^[[5;9H^[[2E")
        assertEquals(0 to 6, a.x to a.y)
        a.feed("^[[4C^[[3F")
        assertEquals(0 to 3, a.x to a.y)
        a.feed("^[[99E")
        assertEquals(24, a.y)
    }

    @Test
    fun autowrapOff_overwritesTheLastColumn() {
        val a = screen("^[[?7l^[[1;79Habcd")
        assertEquals('d', a.chars[79])
        assertEquals(0, a.y)
        a.feed("^[[?7h^[[1;80Hxy")
        assertEquals('x', a.chars[79])
        assertEquals('y', a.chars[80])
    }

    /** A full line and then a colour change is how most BBS art is drawn: its 80th character must survive. */
    @Test
    fun colourOrReportAfterAFullLine_keepsTheLastColumn() {
        for (between in listOf("^[[0m", "^[[1;33;44m", "^[[6n", "^[[c", "^[[?25l", "^[[9z", "^[[0*r")) {
            val a = screen("x".repeat(79) + "Z" + between + "a")
            assertEquals(listOf("x".repeat(79) + "Z", "a"), a.rows(2), between)
        }
        // Where the cursor waits at the edge, a move ends the wait.
        assertEquals("x".repeat(78) + "aZ", screen("^[[=4h" + "x".repeat(79) + "Z^[[Da").row(0))
        val u = Ansi(utf8 = true) { }
        ("x".repeat(79) + "Z\u001b[Da").forEach { u.accept(it.code) }
        assertEquals("x".repeat(78) + "aZ", String(u.chars, 0, 80))
    }

    /** BBS terminals (ANSI.SYS, SyncTERM) are on the next line as soon as column 80 is written. */
    @Test
    fun dosText_wrapsAtOnce() {
        val full = "x".repeat(80)
        assertEquals(listOf(full, "", "b"), screen("$full\r\nb").rows(3), "a line end after a full row leaves a blank row")
        assertEquals(listOf(full, "b"), screen("$full\rb").rows(2), "a return")
        assertEquals(listOf(full, "b"), screen("$full^[[Db").rows(2), "left, already at the edge")
        assertEquals(listOf("b" + "x".repeat(79), ""), screen("$full^[[Ab").rows(2), "up")
        assertEquals(listOf("x".repeat(79) + "b", ""), screen("^[[?7l${full}b").rows(2), "autowrap off")
    }

    /** SyncTERM's switch for boards that want the VT way: ESC [ = 4 h, and = 4 l back. */
    @Test
    fun dosText_canBeToldToWait() {
        val full = "x".repeat(80)
        assertEquals(listOf(full, "b"), screen("^[[=4h$full\r\nb").rows(2), "waits")
        assertEquals(listOf(full, "", "b"), screen("^[[=4h^[[=4l$full\r\nb").rows(3), "and back")
        assertEquals(listOf(full, "b"), screen("^[[=5h^[[=4l^[c$full\r\nb").rows(2), "forced")
    }

    /** DOS art fills a row, then skips blanks on the next one: the cursor has already wrapped by then. */
    @Test
    fun moveRightAfterAFullLine_countsFromTheNextLine() {
        val full = "x".repeat(80)
        assertEquals(listOf(full, "   ab"), screen("$full^[[3Cab").rows(2))
        assertEquals(listOf(full, "   ab"), screen("$full^[[0m^[[3Cab").rows(2), "with a colour change between")
        assertEquals(listOf("x".repeat(79) + "b", ""), screen("^[[?7l$full^[[3Cb").rows(2), "autowrap off")
        assertEquals(listOf(full, "   b"), screen("^[[=4h$full^[[3Cb").rows(2), "waiting at the edge too")
        assertEquals(3 to 24, screen("^[[25;1H$full^[[3C").let { it.x to it.y }, "on the bottom line it scrolls")
    }

    @Test
    fun hiddenText_isStoredAsBlanks_untilRevealedOrReset() {
        assertEquals("a    b", screen("a^[[8mGONE^[[28mb").row(0))
        assertEquals("a    b", screen("a^[[1;8;33mGONE^[[0mb").row(0))
        assertEquals("a   c", screen("a^[[8m^[7^[[0mb^[8zzz^[[mc").row(0), "ESC 7 saves it")
        val u = Ansi(utf8 = true) { }
        "a\u001b[8m日e\u0301\u001b[0mb".toByteArray().forEach { u.accept(it.toInt() and 255) }
        assertEquals("a   b", String(u.chars, 0, 80).trimEnd())
    }

    @Test
    fun oldSymbols_arePrintedInCp437Only() {
        assertEquals("\u2665 \u25BA\u2191\u2193", screen("\u0003 \u0010\u0018\u0019").row(0))
        assertEquals("ab", screen("a\u000e\u000f\u0007\u0000b").row(0), "character set, bell and filler")
        val u = Ansi(utf8 = true) { }
        "a\u0003\u0010b".forEach { u.accept(it.code) }
        assertEquals("ab", String(u.chars, 0, 80).trimEnd())
    }

    @Test
    fun saveAndRestore_keepPosition_andTheEscFormColoursToo() {
        val a = screen("^[[1;31m^[[3;4H^[7^[[0m^[[9;9H^[8X")
        assertEquals('X', a.chars[2 * 80 + 3])
        assertEquals(9, a.fg[2 * 80 + 3])
        val s = screen("^[[3;4H^[[s^[[32m^[[9;9H^[[uX")
        assertEquals(2, s.fg[2 * 80 + 3], "the ANSI.SYS form is the position only")
    }

    @Test
    fun indexedAndTrueColour() {
        val a = screen("^[[38;5;9ma^[[38;5;196mb^[[48;5;232mc^[[0;38;2;1;2;3;48;2;4;5;6md^[[0;38:5:196me^[[0;38:2::1:2:3mf")
        assertEquals(9, a.fg[0])
        assertEquals(0xffff0000.toInt(), a.fg[1])
        assertEquals(0xff080808.toInt(), a.bg[2])
        assertEquals(0xff010203.toInt() to 0xff040506.toInt(), a.fg[3] to a.bg[3])
        assertEquals(0xffff0000.toInt(), a.fg[4])
        assertEquals(0xff010203.toInt(), a.fg[5])
        // The parameters are used up: 5 is not blink and 1 is not bold. Out of range, or cut short: no change.
        assertEquals(2 to 0, screen("^[[32;48;5;0mx").let { it.fg[0] to it.bg[0] })
        for (bad in listOf("38;5;256", "38;2;1;2;300", "38;5", "38;2;1", "38", "38;9;1", "38:5", "4:3")) {
            assertEquals(2 to 0, screen("^[[32m^[[${bad}mx").let { it.fg[0] to it.bg[0] }, bad)
        }
    }

    @Test
    fun blink_isABrightBackground_neverFlashing() {
        assertEquals(12, screen("^[[5;44mx").bg[0])
        assertEquals(4, screen("^[[5;44m^[[25mx").bg[0])
        assertEquals(4, screen("^[[5m^[[0;44mx").bg[0])
        // Blinking text on black is a prompt far more often than it is art: only iCE mode (?33) turns that grey.
        assertEquals(0, screen("^[[5mx").bg[0])
        assertEquals(8, screen("^[[?33h^[[5mx").bg[0])
        assertEquals(0, screen("^[[?33h^[[?33l^[[5mx").bg[0])
    }

    @Test
    fun sequencesWithIntermediates_andCharacterSetChoices_printNothing() {
        // CSI 0*r sets an emulated line speed on some boards: it is not a scroll region.
        val a = screen("$five^[[2;4*r^[(B^[)0^[%G^[[>0c!")
        assertEquals("five!", a.row(4))
        assertEquals(0, replies.size)
    }

    @Test
    fun reset_undoesEveryMode() {
        val a = screen("^[[2;4r^[[?7l^[[?33h^[[5;41m^[cx^[[25;80Hyz")
        assertEquals(0, a.bg[0])
        assertEquals('z', a.chars[24 * 80])
        assertNotEquals('x', a.chars[0], "the full screen scrolled")
    }

    /** The default for boards without music: ESC[M is delete line. The music filter sits in front of this class. */
    @Test
    fun escM_isDeleteLine_andTheOtherMusicOpenersDoNothing() {
        assertEquals(listOf("two", "three"), screen("$five^[[1;1H^[[M").rows(2))
        for (c in "N|") assertEquals(listOf("one", "two"), screen("$five^[[1;1H^[[$c").rows(2), "$c")
    }

    /** A RIP text window in small type: 31 lines fit, and none of them has scrolled away. */
    @Test
    fun fit_holdsAWindowTallerThanTheGrid() {
        val a = screen("")
        a.fit(31)
        a.feed((1..31).joinToString("\r\n") { "line $it" })
        assertEquals((1..31).map { "line $it" }, a.rows(31))
        assertEquals(0, a.scrollback.size)
        a.fit(0)
        assertEquals(25, a.rows)
        assertEquals((7..31).map { "line $it" }, a.rows(25), "the lines up to the cursor stay")
        assertEquals(24, a.y)
        assertEquals((1..31).map { "line $it" }, a.kept())
        a.feed("\r\nmore")
        assertEquals("more", a.row(24))
        a.fit(3)
        assertEquals(25, a.rows, "a small window leaves the grid as it is")
    }
}
