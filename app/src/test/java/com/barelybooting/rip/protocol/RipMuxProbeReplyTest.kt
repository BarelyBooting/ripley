package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * sec-chain task 1: one ESC[! probe gets exactly one reply, and that reply is RipMux's.
 *
 * Two parties could answer: RipMux (the reply for the mode the user chose) and RIPlib, which answers an ESC[!
 * it sees in its idle state with a fixed "RIPSCRIP032001\n". RipMux gives RIPlib only RIP lines, so this
 * test pins the RipMux half: for every cut of the stream there is exactly one RipMux reply per probe, and no
 * ESC[! probe is handed to the renderer outside a RIP line. The RIPlib half (the renderer must not answer
 * at all) is the native regression fixtures tests/fuzz/regress/sec-host-ripdetect-*.rip, run by
 * tests/fuzz/check_regress.py. The test below ties the two together: the fixture bytes are exactly what
 * RipMux hands to the renderer for that input, and their expected native output is empty.
 * Result label: JVM test (RipMux only; the native half needs the host build, see docs/SEC-CHAIN-STATUS.md).
 */
class RipMuxProbeReplyTest {
    private val version = "RIPSCRIP015410"
    private val esc = 27.toByte()

    private class Out {
        val text = ByteArrayOutputStream()
        val rip = ByteArrayOutputStream()
        val replies = ArrayList<String>()
    }

    private fun run(stream: ByteArray, cuts: Set<Int>, ver: String = version): Out {
        val o = Out()
        val m = RipMux(ver, { o.text.write(it) }, { o.rip.writeBytes(it) }, { o.replies.add(String(it, StandardCharsets.US_ASCII)) })
        for (i in stream.indices) {
            m.accept(stream[i].toInt() and 255)
            if (i + 1 in cuts) m.flush()
        }
        m.finish()
        return o
    }

    private fun cutsFor(n: Int): List<Set<Int>> =
        listOf(emptySet(), (1..n).toSet()) + (1 until n).map { setOf(it) }

    private fun ascii(s: String) = s.toByteArray(StandardCharsets.US_ASCII)

    @Test
    fun oneProbeGetsExactlyOneReplyAtEveryCut() {
        val streams = listOf(
            "\u001b[!",
            "hello\u001b[!",
            "\r\n\u001b[!",
            "text\r\n\u001b[!more text\r\n",
            "!|*|\r\n\u001b[!",
            "\u001b[31m\u001b[!\u001b[0m",
            "\u001b[\u001b[!",
            "line one\r\nline two\r\nline three\r\n\u001b[!",
            "\u001b[1;37;44mbold on blue\u001b[0m\u001b[!tail",
            "a\u001b[!b",
            "\r\n\r\n\r\n\u001b[!\r\n",
            "0123456789\u001b[!0123456789",
        )
        var checked = 0
        // Derived, not typed: cutsFor(n) yields n + 1 cut sets, so the population is the sum over the streams.
        // (R2 2026-12-12: the original guard "> 100" could never hold for the 7 original streams, which give 69.)
        val expected = streams.sumOf { ascii(it).size + 1 }
        for (s in streams) {
            val raw = ascii(s)
            for (cuts in cutsFor(raw.size)) {
                val o = run(raw, cuts)
                assertEquals(listOf(version), o.replies, "stream ${s.replace("\u001b", "ESC")} cuts=$cuts")
                // The probe itself is consumed: nothing of it reaches the renderer.
                assertTrue(o.rip.toByteArray().none { it == esc }, "ESC reached the renderer for ${s.replace("\u001b", "ESC")}")
                checked++
            }
        }
        assertEquals(expected, checked, "every stream x every cut must run")
        assertTrue(checked > 100, "population too small: $checked")
    }

    @Test
    fun nProbesGetNReplies() {
        for (n in listOf(0, 1, 2, 5, 40)) {
            val o = run(ascii("a\u001b[!b".repeat(n)), emptySet())
            assertEquals(n, o.replies.size)
            assertTrue(o.replies.all { it == version })
        }
    }

    @Test
    fun noReplyInAnsiOnlyMode() {
        val o = run(ascii("x\u001b[!y"), emptySet(), ver = "")
        assertEquals(0, o.replies.size)
        assertEquals(0, o.rip.size())
        // In this mode RipMux still consumes the probe silently (no reply, nothing handed to the renderer).
        assertEquals("xy", o.text.toString(StandardCharsets.ISO_8859_1))
    }

    /** Finds a file under the repository root from the Gradle test working directory (app/) or the root. */
    private fun repoFile(rel: String): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, rel)
            if (f.exists()) return f
            d = d.parentFile
        }
        throw AssertionError("fixture not found: $rel (a missing fixture is a failure, not a skip)")
    }

    @Test
    fun probeInsideRipLineIsNotRepliedToByRipMuxAndFixturesMatchTheNativeInput() {
        val dir = repoFile("tests/fuzz/regress")
        val fixtures = dir.listFiles { f -> f.name.startsWith("sec-host-ripdetect-") && f.name.endsWith(".rip") }!!.sortedBy { it.name }
        assertTrue(fixtures.size >= 3, "expected the sec-host-ripdetect fixtures, found ${fixtures.size}")
        for (f in fixtures) {
            val raw = f.readBytes()
            val expectFile = File(f.path.removeSuffix(".rip") + ".expect")
            assertEquals(0L, expectFile.length(), "${f.name}: the native fixture must expect no outbound bytes")
            for (cuts in cutsFor(raw.size)) {
                val o = run(raw, cuts)
                if (f.name.contains("plain")) {
                    // Bare probe: RipMux answers it, and the renderer never sees it.
                    assertEquals(listOf(version), o.replies, f.name)
                    assertEquals(0, o.rip.size(), f.name)
                } else {
                    // A probe that sits inside what RipMux frames as a RIP line: RipMux does not answer, and the
                    // renderer receives exactly the fixture bytes (the bytes tests/fuzz/check_regress.py feeds it).
                    assertEquals(0, o.replies.size, f.name)
                    assertArrayEquals(raw, o.rip.toByteArray(), f.name)
                }
            }
        }
    }
}
