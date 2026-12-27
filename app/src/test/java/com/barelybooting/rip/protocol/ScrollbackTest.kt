package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Scrollback: what leaves the 80x25 grid is kept, in order, bounded, and only what the BBS sent. JVM tests. */
class ScrollbackTest {
    private fun Ansi.feed(s: String) = s.forEach { accept(it.code) }
    private fun Ansi.all(): List<String> = history().let { h -> (0 until h.lines).map(h::text) }

    @Test
    fun linesThatScrollOffAreKeptInOrder_thenTheScreenFollows() {
        val a = Ansi { }
        a.feed((1..60).joinToString("\r\n") { "line $it" })
        assertEquals((1..60).map { "line $it" }, a.all())
        assertEquals(35, a.scrollback.size)
    }

    @Test
    fun coloursAreKept() {
        val a = Ansi { }
        a.feed("\u001b[1;33;44mX\u001b[0m" + "\r\n".repeat(30))
        val h = a.history()
        assertEquals('X', h.chars[0])
        assertEquals(11, h.fg[0].toInt())
        assertEquals(4, h.bg[0].toInt())
    }

    @Test
    fun aClearedScreenIsKept_byEveryKindOfFullClear() {
        for (clear in listOf("\u001b[2J", "\u001b[3J", "\u000c", "\u001bc", "\u001b[H\u001b[J")) {
            val a = Ansi { }
            a.feed("\r\nmenu one\r\n\r\nchoice$clear\u001b[Hmenu two")
            assertEquals(listOf("menu one", "", "choice", "menu two"), a.all(), "clear ${clear.replace("\u001b", "ESC")}")
        }
    }

    @Test
    fun anEmptyScreen_aPartialClear_andAnUnchangedRedrawAddNothing() {
        val a = Ansi { }
        a.feed("\u001b[2J".repeat(5))
        assertEquals(0, a.scrollback.size)
        a.feed("abc\r\ndef\u001b[J\u001b[K\u001b[1K")
        assertEquals(0, a.scrollback.size)
        val b = Ansi { }
        repeat(20) { b.feed("\u001b[2J\u001b[Hsame menu\r\nsame line") }
        assertEquals(2, b.scrollback.size)
    }

    @Test
    fun theOldestLinesGoFirst_andMemoryStaysBounded() {
        val a = Ansi { }
        a.feed((1..5000).joinToString("\r\n") { "n$it" })
        assertEquals(a.scrollback.capacity, a.scrollback.size)
        val all = a.all()
        assertEquals("n5000", all.last())
        assertEquals("n${5000 - all.size + 1}", all.first())
        assertEquals(a.scrollback.capacity + Ansi.H, all.size)
    }

    @Test
    fun hostileInputNeverBreaksTheBound_orTheGrid() {
        val a = Ansi { }
        val rnd = Random(20261226)
        repeat(400_000) {
            val r = rnd.nextInt(100)
            a.accept(if (r < 8) 27 else if (r < 14) 12 else if (r < 30) 10 else if (r < 40) '['.code else if (r < 50) 'J'.code else rnd.nextInt(256))
        }
        assertTrue(a.scrollback.size <= a.scrollback.capacity)
        val h = a.history()
        assertTrue(h.lines <= a.scrollback.capacity + Ansi.H)
        assertTrue(h.fg.all { it in 0..15 } && h.bg.all { it in 0..15 })
    }

    @Test
    fun theGridItselfIsUnchangedByKeepingHistory() {
        val a = Ansi { }
        a.feed((1..30).joinToString("\r\n") { "r$it" })
        a.history()
        assertArrayEquals("r6".toCharArray(), a.chars.copyOfRange(0, 2))
        a.feed("\u001b[2J")
        assertTrue(a.chars.all { it == ' ' })
    }
}
