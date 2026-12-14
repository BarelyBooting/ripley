package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Port of the alpha's tests/ProtocolTest.java. Every eq() below is one of the original 191
 * assertions, in the same order. The total is checked in allAssertions(), so the port
 * cannot pass by running fewer checks than the alpha did.
 */
class ProtocolTest {
    private var checks = 0

    private fun eq(a: Any?, b: Any?) {
        checks++
        assertEquals(a, b)
    }

    private fun bytes(a: ByteArray, vararg b: Int) {
        eq(a.contentToString(), b.map { it.toByte() }.toByteArray().contentToString())
    }

    private fun ascii(s: String): ByteArray = s.toByteArray(StandardCharsets.US_ASCII)

    private fun mux() {
        val stream = "hello! world\r\n\u001b[!\u001b[31mRed\r\n!|c0F|L0000\\\r\n0A0A|\r\nnext\r\n\u0001|*|\n"
        for (chunk in 1 until stream.length) {
            val text = ByteArrayOutputStream()
            val rip = ByteArrayOutputStream()
            val tx = ByteArrayOutputStream()
            val m = RipMux("RIPSCRIP015410", { text.write(it) }, { rip.writeBytes(it) }, { tx.writeBytes(it) })
            val raw = ascii(stream)
            for (i in raw.indices) {
                m.accept(raw[i].toInt())
                if (i % chunk == 0) m.flush()
            }
            m.finish()
            eq(text.toString(StandardCharsets.US_ASCII), "hello! world\r\n\u001b[31mRed\r\nnext\r\n")
            eq(rip.toString(StandardCharsets.US_ASCII), "!|c0F|L0000\\\r\n0A0A|\r\u0001|*|\n")
            eq(tx.toString(StandardCharsets.US_ASCII), "RIPSCRIP015410")
        }
        val text = ByteArrayOutputStream()
        val rip = ByteArrayOutputStream()
        val tx = ByteArrayOutputStream()
        val m = RipMux("", { text.write(it) }, { rip.writeBytes(it) }, { tx.writeBytes(it) })
        for (b in ascii("!|c0F\r\n\u001b[!")) m.accept(b.toInt() and 255)
        m.finish()
        eq(text.toString(StandardCharsets.US_ASCII), "!|c0F\r\n")
        eq(rip.size(), 0)
        eq(tx.size(), 0)
    }

    private fun telnet() {
        val out = ByteArrayOutputStream()
        val input = ByteArrayOutputStream()
        val w = Wire(out) { input.write(it) }
        for (b in intArrayOf(255, 251, 1, 255, 253, 24, 255, 250, 24, 1, 255, 240, 255, 253, 31, 255, 251, 99, 65, 13, 0, 255, 255, 66)) {
            w.accept(b)
        }
        bytes(input.toByteArray(), 65, 13, 255, 66)
        bytes(
            out.toByteArray(),
            255, 253, 1, 255, 251, 24, 255, 250, 24, 0, 65, 78, 83, 73, 255, 240, 255, 251, 31, 255, 250, 31, 0, 80, 0, 25, 255, 240, 255, 254, 99,
        )
        out.reset()
        w.send(byteArrayOf(65, 13, 255.toByte()))
        bytes(out.toByteArray(), 65, 13, 0, 255, 255)
        out.reset()
        w.accept(255)
        w.accept(253)
        w.accept(0)
        bytes(out.toByteArray(), 255, 251, 0)
        out.reset()
        w.send(byteArrayOf(13, 255.toByte()))
        bytes(out.toByteArray(), 13, 255, 255)
        w.accept(255)
        w.accept(250)
        w.accept(24)
        for (i in 0 until 5000) w.accept(88)
        w.accept(255)
        w.accept(240)
        w.accept(90)
        eq(input.toByteArray()[input.size() - 1], 90.toByte())
    }

    private fun ansi() {
        val replies = ArrayList<String>()
        val a = Ansi { replies.add(it) }
        for (b in ascii("\u001b[2J\u001b[1;31mX\u001b[3;4HY\u001b[6n")) a.accept(b.toInt() and 255)
        eq(a.chars[0], 'X')
        eq(a.fg[0], 9)
        eq(a.chars[163], 'Y')
        eq(replies[0], "\u001b[3;5R")
        a.accept(0xdb)
        eq(a.chars[164], '█')
        for (i in 0 until 10000) a.accept(10)
        eq(a.y, 24)
        for (b in ascii("\u001b[999999999999999999999999H")) a.accept(b.toInt() and 255)
        eq(a.y, 0)
        eq(a.x, 0)
    }

    @Test
    fun muxSplitsAtEveryChunkBoundary() {
        mux()
    }

    @Test
    fun telnetNegotiationAndEscaping() {
        telnet()
    }

    @Test
    fun ansiGridColourCursorAndCp437() {
        ansi()
    }

    /** The alpha's 191 assertions, run as one suite. */
    @Test
    fun allAssertions() {
        mux()
        telnet()
        ansi()
        assertEquals(191, checks)
    }
}
