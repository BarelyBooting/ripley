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

    @Test
    fun wideTextAndMarks_areCopiedAsTheyWereSent_inTheirColours() {
        val a = Ansi(132, 50, utf8 = true) { }
        val text = "\u6f22\u5b57 \ud83d\ude00 e\u0301"
        "\u001b[38;2;1;2;3m$text\r\n".toByteArray(Charsets.UTF_8).forEach { a.accept(it.toInt() and 255) }
        val t = ScrollbackRender.blocks(a.history()).single()
        assertEquals(text, t.text)
        assertEquals(androidx.compose.ui.graphics.Color(0xff010203), t.spanStyles.single().item.color)
    }
}
