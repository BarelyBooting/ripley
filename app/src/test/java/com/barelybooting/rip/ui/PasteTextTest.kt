package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Paste sends only what the preview shows. JVM tests. */
class PasteTextTest {
    @Test
    fun plainTextIsSentAsItIs() {
        assertEquals(PasteText.Ready("hello world", 1, false), PasteText.prepare("hello world"))
        assertEquals("é█", PasteText.prepare("é█")!!.text)
    }

    @Test
    fun everyKindOfLineBreakIsOneEnter() {
        val r = PasteText.prepare("a\r\nb\nc\rd\u2028e")!!
        assertEquals("a\rb\rc\rd\re", r.text)
        assertEquals(5, r.lines)
        assertEquals("a\nb\nc\nd\ne", PasteText.preview(r))
        assertEquals(1, PasteText.prepare("one\n")!!.lines)
    }

    @Test
    fun hiddenKeysNeverGetThrough() {
        assertEquals("[A[2Jx", PasteText.prepare("\u001b[A\u001b[2J\u0000\u0003\u007f\u009b\u202e\u200bx")!!.text)
        val rnd = Random(5)
        repeat(300) {
            val s = String(CharArray(rnd.nextInt(200)) { rnd.nextInt(0x3000).toChar() })
            val t = PasteText.prepare(s)?.text ?: return@repeat
            assertTrue(t.all { it == '\r' || (!it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()) })
        }
    }

    @Test
    fun nothingUseful_isNull_andLongTextIsCutAndSaysSo() {
        assertNull(PasteText.prepare(""))
        assertNull(PasteText.prepare("  \t "))
        assertNull(PasteText.prepare("\u001b\u0007"))
        val long = PasteText.prepare("x".repeat(PasteText.MAX + 1))!!
        assertEquals(PasteText.MAX, long.text.length)
        assertTrue(long.cut)
        assertFalse(PasteText.prepare("x".repeat(PasteText.MAX))!!.cut)
    }
}
