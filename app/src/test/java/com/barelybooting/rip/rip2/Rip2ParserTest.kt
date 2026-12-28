package com.barelybooting.rip.rip2

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Rip2ParserTest {
    private fun parse(s: String, p: Rip2Parser = Rip2Parser()): List<String> =
        s.toByteArray(Charsets.ISO_8859_1).toList().mapNotNull { p.accept(it.toInt()) }.map { "${it.level}:${it.type}:${it.body}" }

    @Test
    fun levels_andSeveralCommandsOnALine() {
        assertEquals(listOf(":c:0F", "1:K:", "2:s:000", "13:x:9", "1:\u001b:0000"), parse("!|c0F|1K|2s000|13x9|1\u001b0000\r\n"))
    }

    @Test
    fun startsOnlyAtLineStart_orWithSohOrStx() {
        assertEquals(emptyList<String>(), parse("Hi!|c0F\r\n"))
        assertEquals(emptyList<String>(), parse("!c0F|c0F\r\n"))
        assertEquals(listOf(":c:0F"), parse("text\r\n!|c0F\r\n"))
        assertEquals(listOf(":c:0F"), parse("Hi\u0001|c0F\n"))
        assertEquals(listOf(":c:0F"), parse("Hi\u0002|c0F\n"))
    }

    @Test
    fun escapes_andContinuedLines() {
        val e = Rip2Parser.ESCAPED
        assertEquals(listOf(":T:a" + ('|'.code + e).toChar() + ('\\'.code + e).toChar() + "b"), parse("!|Ta\\|\\\\b\r\n"))
        for (end in listOf("\r\n", "\n", "\r")) assertEquals(listOf(":L:00010203"), parse("!|L0001\\${end}0203\r\n"))
    }

    @Test
    fun everySplit_givesTheSameCommands() {
        val s = "Hello\r\n!|*|c0F|T a\\|b\\\r\n c|1U00000101000<><>OK^M|#\r\nmore\r\n\u0001|e\n!|X0101\u000c"
        val whole = parse(s)
        assertEquals(7, whole.size)
        for (cut in 0..s.length) {
            val p = Rip2Parser()
            assertEquals(whole, parse(s.substring(0, cut), p) + parse(s.substring(cut), p), "cut at $cut")
        }
    }

    @Test
    fun aCommandThatIsTooLong_isDropped_andTheNextOneIsNot() {
        val p = Rip2Parser()
        assertEquals(listOf(":c:0F"), parse("!|T" + "x".repeat(Rip2Parser.MAX_COMMAND + 10) + "|c0F\r\n", p))
        assertEquals(1, p.dropped)
        assertEquals(1, parse("!|T" + "x".repeat(Rip2Parser.MAX_COMMAND - 1) + "\r\n").size)
    }

    @Test
    fun numbers() {
        with(Rip2Args("0A1Z", false, 2)) {
            assertEquals(10, num(2))
            assertEquals(71, num(2))
            assertFalse(bad)
            num(1)
            assertTrue(bad)
        }
        with(Rip2Args("1z#&", true, 2)) {
            assertEquals(64 + 61, num(2))
            assertEquals(62 * 64 + 63, num(2))
        }
        // The last number may have lost its leading zeros.
        with(Rip2Args("0A5", false, 2)) {
            num(2)
            assertEquals(5, num(2))
            assertFalse(bad)
        }
        assertTrue(Rip2Args("0z", false, 2).apply { num(2) }.bad, "small letters are digits in base 64 only")
        assertTrue(Rip2Args("0-", false, 2).apply { num(2) }.bad)
        assertTrue(Rip2Args("" + ('1'.code + Rip2Parser.ESCAPED).toChar(), false, 2).apply { num(2) }.bad)
    }
}
