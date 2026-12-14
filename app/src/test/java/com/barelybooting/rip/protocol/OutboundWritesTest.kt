package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * sec-chain task 4: what the Kotlin parsers can write to the socket when the BBS sends hostile bytes.
 * Each test drives a parser with BBS-controlled input and checks that every outbound byte is one of the
 * fixed, protocol-defined replies, and that the amount is bounded by the input. Labelled JVM tests.
 */
class OutboundWritesTest {

    // ---- ANSI replies ------------------------------------------------------------------------

    private val ansiReply = Regex("""\u001b\[\d{1,2};\d{1,2}R|\u001b\[0n|\u001b\[\?1;0c""")

    @Test
    fun ansiRepliesAreFixedFormsBuiltFromClientStateOnly() {
        val replies = ArrayList<String>()
        val a = Ansi { replies.add(it) }
        val rnd = Random(20261206)
        // Hostile alphabet: query finals, parameters, intermediates, and printable text the BBS might hope is echoed.
        val alphabet = "\u001b[]?>;0123456789nc6 \"ECHOME!|\\\r\n".toCharArray() + charArrayOf('\u0007', 'R', 'H', 'm')
        var input = 0
        repeat(300_000) {
            a.accept(alphabet[rnd.nextInt(alphabet.size)].code)
            input++
        }
        // Targeted: parameters that contain text must not appear in a reply.
        for (b in "\u001b[6;ECHOME;n\u001b[5;ECHOME n\u001b[xyzc\u001b[?6n\u001b[>c\u001b[ECHOMEc".toByteArray()) a.accept(b.toInt() and 255)
        assertTrue(replies.isNotEmpty(), "population empty: the test never provoked a reply")
        for (r in replies) assertTrue(ansiReply.matches(r), "unexpected ANSI reply: ${r.replace("\u001b", "ESC")}")
        // Bounded: a reply needs at least the 3 bytes of ESC [ c, and is at most 10 bytes.
        assertTrue(replies.sumOf { it.length } <= (input + 100) * 4, "reply volume exceeds 4x the input")
    }

    @Test
    fun ansiNeverEchoesAnOscOrDcsPayload() {
        val replies = ArrayList<String>()
        val a = Ansi { replies.add(it) }
        // Title-set, DCS, APC and PM strings are swallowed whole; an unterminated one swallows the rest and answers nothing.
        for (s in listOf("\u001b]0;evil title\u0007", "\u001bP1\$rpayload\u001b\\", "\u001b_payload\u001b\\", "\u001b^payload\u001b\\", "\u001b]52;c;cGF5bG9hZA==\u0007", "\u001b]unterminated")) {
            for (b in s.toByteArray()) a.accept(b.toInt() and 255)
        }
        assertEquals(0, replies.size)
        assertTrue(a.chars.all { it == ' ' }, "an escape-string payload reached the grid")
    }

    @Test
    fun ansiStateStaysInsideTheGridUnderHostileInput() {
        val a = Ansi { }
        val rnd = Random(7)
        repeat(500_000) {
            // Mostly escape-heavy bytes with huge numeric parameters.
            val r = rnd.nextInt(100)
            val b = when {
                r < 12 -> 27
                r < 24 -> '['.code
                r < 50 -> '0'.code + rnd.nextInt(10)
                r < 60 -> ';'.code
                r < 85 -> "ABCDGHJKdfmnsu".random(rnd).code
                else -> rnd.nextInt(256)
            }
            a.accept(b)
            assertTrue(a.x in 0 until Ansi.W && a.y in 0 until Ansi.H, "cursor left the grid: ${a.x},${a.y}")
        }
        assertEquals(Ansi.W * Ansi.H, a.chars.size)
        assertEquals(Ansi.W * Ansi.H, a.fg.size)
    }

    // ---- Telnet negotiation ------------------------------------------------------------------

    private fun telnet(input: ByteArray): Pair<ByteArray, ByteArray> {
        val out = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        val w = Wire(out) { data.write(it) }
        for (b in input) w.accept(b.toInt() and 255)
        return out.toByteArray() to data.toByteArray()
    }

    @Test
    fun telnetReplyVolumeIsBoundedByTheNegotiationsReceived() {
        // 100 000 negotiations: every command (DO/DONT/WILL/WONT) with every option, repeated.
        val rnd = Random(99)
        val bos = ByteArrayOutputStream()
        var negotiations = 0
        // Model of RFC 854/855/1073 behaviour: NAWS data is sent only when DO NAWS newly enables it, so a repeated
        // DO NAWS never re-sends, and the count of NAWS blocks is exactly the number of off-to-on transitions.
        // (R2 2026-12-12: the old "at most one" bound was wrong: DONT NAWS then DO NAWS is a legitimate re-enable.)
        var nawsOn = false
        var expectedNaws = 0
        repeat(100_000) {
            val cmd = 251 + rnd.nextInt(4)
            val opt = rnd.nextInt(256)
            bos.write(255); bos.write(cmd); bos.write(opt)
            negotiations++
            if (opt == 31 && cmd == 253 && !nawsOn) { nawsOn = true; expectedNaws++ }
            if (opt == 31 && cmd == 254) nawsOn = false
        }
        val (out, data) = telnet(bos.toByteArray())
        assertEquals(0, data.size, "negotiation bytes leaked into the data stream")
        // Each received command yields at most one 3-byte reply, plus the one-off NAWS block (9 bytes) for option 31.
        // A NAWS block is only emitted together with the 3-byte WILL reply, so the total is bounded by 3 bytes per
        // negotiation plus 9 per effective enable, and amplification stays below 4x whatever the server sends.
        assertTrue(out.size <= negotiations * 3 + 9 * expectedNaws, "replies ${out.size} exceed the per-negotiation bound")
        assertTrue(out.size <= negotiations * 3 * 4, "amplification above 4x")
        // Every reply is IAC WILL/WONT/DO/DONT opt, or the NAWS block.
        var i = 0
        var naws = 0
        while (i < out.size) {
            assertEquals(255, out[i].toInt() and 255, "reply does not start with IAC at $i")
            val c = out[i + 1].toInt() and 255
            if (c == 250) {
                assertEquals(31, out[i + 2].toInt() and 255)
                i += 9; naws++
            } else {
                assertTrue(c in 251..254, "unexpected reply command $c")
                i += 3
            }
        }
        assertEquals(expectedNaws, naws, "NAWS blocks must equal the number of off-to-on transitions of option 31")
        assertTrue(expectedNaws > 1, "population guard: the random stream must exercise re-enable (got $expectedNaws)")
    }

    @Test
    fun nawsIsSentOncePerEnableAndNeverForARepeatedDo() {
        val doN = byteArrayOf(255.toByte(), 253.toByte(), 31)
        val dont = byteArrayOf(255.toByte(), 254.toByte(), 31)
        val blocks = { b: ByteArray -> b.toList().windowed(3).count { it[0] == 255.toByte() && it[1] == 250.toByte() && it[2] == 31.toByte() } }
        fun rep(x: ByteArray, n: Int) = ByteArray(0).let { var a = it; repeat(n) { a += x }; a }
        assertEquals(1, blocks(telnet(rep(doN, 5000)).first), "5000 repeated DO NAWS")
        assertEquals(3, blocks(telnet(rep(doN + dont, 3)).first), "three enable cycles")
        assertEquals(1, blocks(telnet(rep(dont, 500) + doN + doN).first), "DONT while off must not arm a resend")
    }

    @Test
    fun telnetRepeatedAcceptedOptionIsAnsweredOnlyOnce() {
        val one = byteArrayOf(255.toByte(), 253.toByte(), 31) // DO NAWS
        val (once, _) = telnet(one)
        val (many, _) = telnet(ByteArray(0).let { var x = it; repeat(1000) { x += one }; x })
        assertTrue(once.isNotEmpty())
        assertEquals(once.toList(), many.toList(), "a repeated DO must not be answered again (negotiation loop)")
    }

    @Test
    fun telnetSubnegotiationBufferIsBoundedAndDataResumesAfterIt() {
        // 1 MB of subnegotiation payload: the parser keeps at most 1024 bytes and then skips to IAC SE.
        val bos = ByteArrayOutputStream()
        bos.write(byteArrayOf(255.toByte(), 250.toByte(), 24))
        repeat(1_000_000) { bos.write(65) }
        bos.write(byteArrayOf(255.toByte(), 240.toByte()))
        bos.write("after".toByteArray())
        val (out, data) = telnet(bos.toByteArray())
        assertEquals("after", String(data))
        assertEquals(0, out.size, "an oversized TTYPE subnegotiation must not be answered")
    }

    @Test
    fun telnetTtypeIsAnsweredOnlyAfterTheClientAgreedToIt() {
        val send = byteArrayOf(255.toByte(), 250.toByte(), 24, 1, 255.toByte(), 240.toByte())
        val (cold, _) = telnet(send)
        assertEquals(0, cold.size, "TTYPE SEND before DO TTYPE must not produce a reply")
        val (warm, _) = telnet(byteArrayOf(255.toByte(), 253.toByte(), 24) + send)
        val text = String(warm, Charsets.ISO_8859_1)
        assertTrue(text.contains("ANSI"))
        assertTrue(text.endsWith("ÿð"))
        assertEquals(1, Regex("ANSI").findAll(text).count())
    }
}
