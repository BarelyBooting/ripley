package com.barelybooting.rip.transport

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * sec-chain: server-chosen text (an exception message built from an SSH disconnect reason) reaches the status
 * line. It must be one bounded line with no control, format or bidi characters. JVM test.
 * R2 triage 2026-12-12: the original line 20 failed because Connection.kt held a stray 0x85 byte where the
 * ellipsis belongs (appended U+FFFD); every class below is now asserted by code point, source kept ASCII.
 */
class SanitizeStatusTest {
    @Test
    fun controlAndBidiCharactersAreReplacedAndLengthIsCapped() {
        assertEquals("plain text", sanitizeStatus("plain text"))
        assertEquals("a?b?c?d", sanitizeStatus("a\u001bb\nc\u0000d"))
        assertEquals("x?y", sanitizeStatus("x‮y")) // right-to-left override
        assertEquals("x?y", sanitizeStatus("x\u0085y")) // C1 NEL
        val long = sanitizeStatus("A".repeat(100_000))
        assertEquals(121, long.length)
        assertTrue(long.endsWith("…"), "cap marker must be exactly U+2026, got U+%04X".format(long.last().code))
        assertEquals("", sanitizeStatus(""))
        // exactly at the cap: no ellipsis
        assertEquals("B".repeat(120), sanitizeStatus("B".repeat(120)))
    }

    private fun assertEveryReplaced(label: String, cps: List<Int>) {
        for (cp in cps) {
            assertEquals("a?b", sanitizeStatus("a" + cp.toChar() + "b"), "$label U+%04X passed through".format(cp))
        }
    }

    @Test
    fun everyClassOfControlAndFormatCharacterIsReplaced() {
        assertEveryReplaced("C0", (0..0x1F).toList() + 0x7F)
        assertEveryReplaced("C1 incl NEL", (0x80..0x9F).toList())
        assertEveryReplaced("line/paragraph separators", listOf(0x2028, 0x2029))
        assertEveryReplaced("bidi marks, embeddings, overrides", listOf(0x200E, 0x200F, 0x061C) + (0x202A..0x202E))
        assertEveryReplaced("bidi isolates", (0x2066..0x2069).toList())
        assertEveryReplaced("zero width, joiners, word joiner, invisible operators", (0x200B..0x200D).toList() + (0x2060..0x2064))
        assertEveryReplaced("soft hyphen, mongolian vowel sep, BOM", listOf(0x00AD, 0x180E, 0xFEFF))
        assertEveryReplaced("interlinear annotation", (0xFFF9..0xFFFB).toList())
        assertEveryReplaced("private use", listOf(0xE000, 0xF8FF))
        assertEveryReplaced("lone surrogate", listOf(0xD800, 0xDFFF))
    }

    @Test
    fun astralFormatCharactersAreReplacedAsSurrogates() {
        // U+E0001 language tag and U+E0041 tag A are format chars outside the BMP: both halves must go.
        assertEquals("x??y", sanitizeStatus("x" + String(Character.toChars(0xE0041)) + "y"))
    }

    @Test
    fun ordinaryTextSurvives() {
        for (s in listOf("Connection refused", "café · SSH", "日本語", "tab-free 100%")) {
            assertEquals(s, sanitizeStatus(s))
        }
        assertFalse(isUnsafeStatusChar('A'))
    }
}
