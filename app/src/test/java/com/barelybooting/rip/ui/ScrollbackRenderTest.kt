package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.Ansi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The scrollback view's text and colours. JVM tests. */
class ScrollbackRenderTest {
    private fun history(s: String) = Ansi { }.also { a -> s.forEach { a.accept(it.code) } }.history()

    @Test
    fun textIsWhatTheScreenShowed_withOneRunPerColour() {
        val t = ScrollbackRender.blocks(history("\u001b[31mred\u001b[32mgreen\r\nplain")).single()
        assertEquals("redgreen\nplain", t.text)
        assertEquals(3, t.spanStyles.size)
        assertEquals(listOf("red", "green", "plain"), t.spanStyles.map { t.text.substring(it.start, it.end) })
    }

    @Test
    fun aColouredBarKeepsItsBlanks_andPlainBlanksAreDropped() {
        val t = ScrollbackRender.blocks(history("\u001b[44m  \u001b[0m   \r\nx")).single()
        assertEquals("  \nx", t.text)
    }

    @Test
    fun longHistoryIsSplitIntoBlocks_withNoLineLost() {
        val h = history((1..500).joinToString("\r\n") { "line $it" })
        val b = ScrollbackRender.blocks(h)
        assertTrue(b.size > 5)
        assertEquals((1..500).map { "line $it" }, b.joinToString("\n") { it.text }.lines())
    }
}
