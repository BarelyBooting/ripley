package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.random.Random

/** #15: each Telnet message reaches the stream in one write, with the escaping unchanged. */
class WireSendTest {

    /** Records each write call, however it is made. */
    private class Writes : OutputStream() {
        val writes = ArrayList<ByteArray>()
        override fun write(b: Int) { writes += byteArrayOf(b.toByte()) }
        override fun write(b: ByteArray, off: Int, len: Int) { writes += b.copyOfRange(off, off + len) }
        fun all(): ByteArray = writes.fold(ByteArray(0)) { a, b -> a + b }
    }

    private fun Wire.feed(vararg b: Int) = b.forEach { accept(it) }

    /** The byte-by-byte encoding send() used before #15, kept here as the reference. */
    private fun reference(bytes: ByteArray, binary: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 255
            out.write(b)
            if (b == 255) out.write(255)
            if (b == 13 && !binary &&
                (i + 1 == bytes.size || (bytes[i + 1].toInt() != 10 && bytes[i + 1].toInt() != 0))
            ) {
                out.write(0)
            }
        }
        return out.toByteArray()
    }

    @Test
    fun sendEncodesExactlyAsBeforeAndInOneWrite() {
        val rnd = Random(15)
        // Weighted towards the bytes the rules are about: IAC, CR, LF and NUL.
        val special = intArrayOf(255, 13, 10, 0)
        for (binary in listOf(false, true)) {
            val out = Writes()
            val w = Wire(out) {}
            if (binary) w.feed(255, 253, 0) // DO BINARY
            repeat(5_000) {
                val input = ByteArray(1 + rnd.nextInt(40)) {
                    (if (rnd.nextBoolean()) special[rnd.nextInt(special.size)] else rnd.nextInt(256)).toByte()
                }
                out.writes.clear()
                w.send(input)
                assertEquals(1, out.writes.size, "writes for one send (binary=$binary)")
                assertArrayEquals(reference(input, binary), out.writes.single(), "binary=$binary ${input.toList()}")
            }
        }
    }

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test
    fun eachNegotiationReplyIsOneWrite() {
        val out = Writes()
        val w = Wire(out) {}
        fun replies(vararg input: Int): List<List<Byte>> {
            out.writes.clear()
            w.feed(*input)
            return out.writes.map { it.toList() }
        }
        assertEquals(listOf(bytes(255, 251, 24).toList()), replies(255, 253, 24))
        assertEquals(
            listOf(bytes(255, 250, 24, 0, 'A'.code, 'N'.code, 'S'.code, 'I'.code, 255, 240).toList()),
            replies(255, 250, 24, 1, 255, 240),
        )
        assertEquals(
            listOf(bytes(255, 251, 31).toList(), bytes(255, 250, 31, 0, 80, 0, 25, 255, 240).toList()),
            replies(255, 253, 31),
        )
        assertEquals(listOf(bytes(255, 252, 99).toList()), replies(255, 253, 99))
        assertEquals(listOf(bytes(255, 253, 1).toList()), replies(255, 251, 1))
        assertEquals(listOf(bytes(255, 254, 1).toList()), replies(255, 252, 1))
    }
}
