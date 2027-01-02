package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.BoardSeen
import com.barelybooting.rip.protocol.BoardSeen.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoardModesTest {
    @Test
    fun best_isRip154WhenAskedForOrWithoutAClue_rip2OnlyWhenSeen() {
        assertEquals(BoardMode.RIP_154, BoardMode.best(BoardSeen(rip = true, color = true, sixel = true, text = Text.UTF_8)))
        assertEquals(BoardMode.RIP_20, BoardMode.best(BoardSeen(rip = true, ripTwo = true)))
        assertEquals(BoardMode.SIXEL, BoardMode.best(BoardSeen(sixel = true, color = true)))
        assertEquals(BoardMode.UTF_8, BoardMode.best(BoardSeen(color = true, text = Text.UTF_8)))
        // Many boards ask about RIP only after login: RIP 1.54 shows their ANSI and keeps that open.
        assertEquals(BoardMode.RIP_154, BoardMode.best(BoardSeen(color = true, text = Text.CLASSIC)))
        assertEquals(BoardMode.RIP_154, BoardMode.best(BoardSeen()))
    }

    @Test
    fun found_marksWhatWasSeen_andTheBestIsFoundOrTheSafeDefault() {
        fun found(s: BoardSeen) = BoardMode.entries.filter { it.found(s) }
        assertEquals(emptyList<BoardMode>(), found(BoardSeen()))
        assertEquals(listOf(BoardMode.RIP_154, BoardMode.ANSI), found(BoardSeen(rip = true, color = true)))
        assertEquals(listOf(BoardMode.UTF_8), found(BoardSeen(color = true, text = Text.UTF_8)))
        for (r in listOf(false, true)) for (c in listOf(false, true)) for (x in listOf(false, true)) for (t in Text.entries) {
            val s = BoardSeen(r, false, c, x, t)
            assertTrue(BoardMode.best(s).let { it.found(s) || it == BoardMode.RIP_154 }, "$s")
        }
    }

    @Test
    fun charset_followsWhatWasSeen_andIsKeptWithoutAClue() {
        assertEquals(Charset.UTF_8, BoardMode.RIP_154.charset(BoardSeen(text = Text.UTF_8), Charset.CP437))
        assertEquals(Charset.CP437, BoardMode.RIP_154.charset(BoardSeen(text = Text.CLASSIC), Charset.UTF_8))
        assertEquals(Charset.UTF_8, BoardMode.RIP_154.charset(BoardSeen(), Charset.UTF_8))
        assertEquals(Charset.UTF_8, BoardMode.UTF_8.charset(BoardSeen(), Charset.CP437))
        assertEquals(Charset.CP437, BoardMode.ANSI.charset(BoardSeen(text = Text.UTF_8), Charset.UTF_8))
    }

    @Test
    fun everyGraphicsMode_hasAChoice_andAPickShowsAsSelected() {
        for (g in GraphicsMode.entries) for (c in Charset.entries) assertEquals(g, BoardMode.of(g, c).graphics)
        for (m in BoardMode.entries) assertEquals(m, BoardMode.of(m.graphics, m.charset(BoardSeen(), Charset.CP437)))
    }

    @Test
    fun summary_neverSaysNotSupported() {
        assertEquals("This board answers. Only plain text was seen.", BoardMode.summary(BoardSeen()))
        val s = BoardMode.summary(BoardSeen(rip = true, color = true, text = Text.CLASSIC))
        assertEquals("This board answers. Seen: RIP graphics, ANSI color, classic BBS characters.", s)
        assertFalse(s.contains("support"))
    }
}
