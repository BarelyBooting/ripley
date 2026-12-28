package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * RI-J (2026-12-13): RIP after an ANSI control sequence on the same line.
 *
 * Fixture synthetic-login-rip.bin (0.9.0, tools/fixtures/make_synthetic_login.py, CC0) is an original stand-in for
 * the byte stream a local board sent during login (the private capture this test first used, removed for the public
 * release): the query ESC[!_ CR ESC[K, then, straight after the ESC[K, a welcome scene "!|*|1K|v...". A real RIP terminal
 * (SyncTERM 1.9 RIPv1 drew the same board's scenes on 2026-12-01) takes a "!" that follows only non-printing
 * control sequences at the start of a line as the start of a RIP line. RipMux before this fix treated the
 * ESC[K's final byte as printed text, so lineStart was false, the whole scene went to the ANSI grid as text and
 * the renderer never saw a RIP byte: the rc3 symptom "ANSI throughout".
 */
class RipMuxBoardCaptureTest {
    private class Out {
        val text = ByteArrayOutputStream()
        val rip = ByteArrayOutputStream()
        val replies = ArrayList<String>()
    }

    private fun run(input: ByteArray, version: String = "RIPSCRIP015410"): Out {
        val o = Out()
        val m = RipMux(version, { o.text.write(it) }, { o.rip.writeBytes(it) }, { o.replies.add(String(it, StandardCharsets.US_ASCII)) })
        for (b in input) m.accept(b.toInt() and 255)
        m.finish()
        return o
    }

    private fun ascii(s: String) = s.toByteArray(StandardCharsets.ISO_8859_1)

    private fun fixture(): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/fixtures/synthetic-login-rip.bin")) { "fixture missing" }.readBytes()

    @Test
    fun boardLoginCaptureIsAnsweredOnceAndDrawnAsRip() {
        val o = run(fixture())
        assertEquals(listOf("RIPSCRIP015410"), o.replies, "the board's one ESC[! gets exactly one RIP 1.54 reply")
        val rip = String(o.rip.toByteArray(), StandardCharsets.ISO_8859_1)
        val text = String(o.text.toByteArray(), StandardCharsets.ISO_8859_1)
        assertTrue(rip.startsWith("!|*|1K"), "the welcome scene reaches the renderer: ${rip.take(80)}")
        assertTrue(rip.contains("!|#|#|#"), "the scene's end reaches the renderer")
        assertFalse(text.contains("!|"), "no RIP command is left on the ANSI grid as text")
        assertFalse(text.contains("RIPSCRIP"), "the reply is not echoed into the text")
    }

    @Test
    fun ripAfterControlSequencesAtLineStart() {
        for (lead in listOf("\r\u001b[K", "\u001b[0m", "\r\n\u001b[1;37m\u001b[K", "\u001b[2J\u001b[H")) {
            val o = run(ascii("${lead}!|c0F|L00000A0A|\r\nafter\r\n"))
            assertEquals("!|c0F|L00000A0A|\r", String(o.rip.toByteArray(), StandardCharsets.ISO_8859_1), "lead ${lead.toByteArray().contentToString()}")
        }
    }

    @Test
    fun midLineBangStaysText() {
        // A "!" after printed text is text, with or without a control sequence between (ProtocolTest's rule).
        for (s in listOf("hi !|c0F\r\n", "hi \u001b[31m!|c0F\r\n", "\u001b[31mhi!|c0F\r\n")) {
            val o = run(ascii(s))
            assertEquals(0, o.rip.size(), "mid-line: ${s.replace("\u001b", "ESC")}")
            assertTrue(String(o.text.toByteArray(), StandardCharsets.ISO_8859_1).contains("!|c0F"))
        }
    }

    @Test
    fun zeroFormOfTheQueryIsAnswered() {
        // RIPscrip 1.54: "ESC[!" or "ESC[0!" asks for the version. Other ESC[0... sequences pass unchanged.
        val o = run(ascii("a\u001b[0!b"))
        assertEquals(listOf("RIPSCRIP015410"), o.replies)
        assertEquals("ab", String(o.text.toByteArray(), StandardCharsets.ISO_8859_1))
        val m = run(ascii("\u001b[0mX\u001b[0;31mY\u001b[0"))
        assertEquals(0, m.replies.size)
        assertEquals("\u001b[0mX\u001b[0;31mY\u001b[0", String(m.text.toByteArray(), StandardCharsets.ISO_8859_1))
        assertEquals(0, run(ascii("\u001b[0!"), version = "").replies.size, "text-only profile never answers")
    }

    @Test
    fun controlSequenceBytesStillReachTheAnsiGrid() {
        val o = run(ascii("\u001b[1;31mX\r\n"))
        assertEquals("\u001b[1;31mX\r\n", String(o.text.toByteArray(), StandardCharsets.ISO_8859_1))
        val off = run(ascii("\r\u001b[K!|c0F\r\n"), version = "")
        assertEquals(0, off.rip.size(), "text-only profile: no RIP at all")
    }

    /** STX starts a RIP line for 2.0 only; for 1.54 it stays a character like any other. */
    @Test
    fun stx_startsALine_onlyWhenAskedFor() {
        fun rip(stx: Boolean): String {
            val o = Out()
            val m = RipMux("RIPSCRIP020000", { o.text.write(it) }, { o.rip.writeBytes(it) }, { }, stx)
            for (b in ascii("text\u0002|*\r\nmore")) m.accept(b.toInt() and 255)
            m.finish()
            return o.rip.toString("ISO-8859-1")
        }
        assertEquals("", rip(false))
        assertTrue("|*" in rip(true))
    }
}
