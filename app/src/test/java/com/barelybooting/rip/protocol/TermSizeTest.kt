package com.barelybooting.rip.protocol

import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.PasswordPrompt
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.session.TermSize
import com.barelybooting.rip.ui.TerminalKeys
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

/** 1.0: the text grid in every size, and what the board is told about it. JVM tests. */
class TermSizeTest {
    private fun grid(s: TermSize, reply: (String) -> Unit = {}) = Ansi(s.cols, s.rows, reply = reply)
    private fun Ansi.feed(s: String) = s.replace("^[", "\u001b").forEach { accept(it.code) }
    private fun Ansi.row(r: Int) = String(chars, r * cols, cols).trimEnd()

    @Test
    fun aBoardThatAsksForTheCorner_learnsTheSize() {
        for (s in TermSize.entries) {
            val r = ArrayList<String>()
            grid(s) { r.add(it) }.feed("^[[255B^[[255C^[[6n^[[H^[[999;999H^[[6n")
            assertEquals(List(2) { "\u001b[${s.rows};${s.cols}R" }, r)
        }
    }

    @Test
    fun wrapScrollAndHistory_followTheSize() {
        for (s in TermSize.entries) {
            val a = grid(s)
            a.feed("x".repeat(s.cols) + "y")
            assertEquals("x".repeat(s.cols), a.row(0))
            assertEquals("y", a.row(1))
            a.feed("^[[2J^[[H" + (1..s.rows + 3).joinToString("\r\n") { "line $it" })
            assertEquals("line 4", a.row(0))
            assertEquals("line ${s.rows + 3}", a.row(s.rows - 1))
            val h = a.history()
            assertEquals(s.cols, h.cols)
            assertEquals(listOf("x".repeat(s.cols), "y", "line 1"), (0 until 3).map(h::text))
            assertEquals("line ${s.rows + 3}", h.text(h.lines - 1))
        }
    }

    @Test
    fun screenReaderAndPasswordPrompt_readLongLines() {
        val a = grid(TermSize.S132X50)
        a.feed("^[[1;100Hright side^[[40;100HPassword: ")
        assertEquals(" ".repeat(99) + "right side\n" + " ".repeat(99) + "Password:", TerminalKeys.screenText(a.chars, a.cols))
        assertTrue(PasswordPrompt.detect(PasswordPrompt.rows(a.chars, a.cols), a.y))
    }

    private fun naws(cols: Int, rows: Int): List<Int> {
        val out = ByteArrayOutputStream()
        val w = Wire(out, cols, rows) {}
        for (b in intArrayOf(255, 253, 31)) w.accept(b)
        return out.toByteArray().drop(3).map { it.toInt() and 255 }
    }

    @Test
    fun telnetWindowSize_isSixteenBit_withByte255Doubled() {
        for (s in TermSize.entries) assertEquals(listOf(255, 250, 31, 0, s.cols, 0, s.rows, 255, 240), naws(s.cols, s.rows))
        assertEquals(listOf(255, 250, 31, 0, 255, 255, 1, 44, 255, 240), naws(255, 300))
        assertEquals(listOf(255, 250, 31, 255, 255, 0, 0, 25, 255, 240), naws(0xff00, 25))
    }

    /** RIP text sits in a window on a picture made for 80x25, whatever size the board has saved. */
    @Test
    fun aRipSessionIsAlways80x25() {
        for (s in TermSize.entries) {
            fun grid(g: GraphicsMode) = Profile("h", "23", "", false, g, size = s).grid
            assertEquals(s, grid(GraphicsMode.ANSI_ONLY))
            assertEquals(TermSize.S80X25, grid(GraphicsMode.RIP_154))
            assertEquals(TermSize.S80X25, grid(GraphicsMode.RIP_20))
            assertEquals(TermSize.S80X25, grid(GraphicsMode.RIP_20X))
        }
    }

    @Test
    fun theDefaultGridIsUnchanged() {
        val a = Ansi { }
        assertEquals(80 to 25, a.cols to a.rows)
        assertArrayEquals(CharArray(2000) { ' ' }, a.chars)
        assertTrue(a.cursorVisible)
        a.feed("^[[?25l")
        assertEquals(false, a.cursorVisible)
        a.feed("^[[?12;25h")
        assertEquals(true, a.cursorVisible)
    }
}
