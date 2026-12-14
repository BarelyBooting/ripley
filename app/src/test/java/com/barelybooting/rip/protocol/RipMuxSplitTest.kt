package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.nio.charset.StandardCharsets
import kotlin.random.Random

/**
 * RipMux split invariance and the RIP portion handed to the renderer (M3 correction, item 4).
 *
 * The app calls accept() for every byte of a network packet and then flush() once per packet
 * (SessionViewModel, Connection.Listener.data). The cut sets below model those packet boundaries.
 * Each expected output is written from the framing rules, not by running RipMux on itself:
 *  - a RIP line starts at "!|" at line start (or 0x01 "|") and runs to the first unescaped CR or LF;
 *    its CR is part of the RIP output, and the LF that follows a CR is consumed (not emitted);
 *  - everything else is ANSI text, and a lone "!" or ESC held at a packet end is emitted by finish().
 * Corpus files are private: they are read only when RIPLEY_CORPUS_DIR is set, and are never copied.
 * Without it the corpus test is skipped, which JUnit reports as skipped (could-not-run), not passed.
 */
class RipMuxSplitTest {
    private val version = "RIPSCRIP015410"
    private val b36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private var checks = 0

    private class Out {
        val text = ByteArrayOutputStream()
        val rip = ByteArrayOutputStream()
        val tx = ByteArrayOutputStream()
    }

    private fun ascii(s: String): ByteArray = s.toByteArray(StandardCharsets.US_ASCII)

    /** Feeds the stream, flushing at each cut (cut = number of bytes fed before the flush), then finish(). */
    private fun run(stream: ByteArray, cuts: Set<Int>): Out {
        val o = Out()
        val m = RipMux(version, { o.text.write(it) }, { o.rip.writeBytes(it) }, { o.tx.writeBytes(it) })
        for (i in stream.indices) {
            m.accept(stream[i].toInt() and 255)
            if (i + 1 in cuts) m.flush()
        }
        m.finish()
        return o
    }

    /** Cut sets: whole, every byte, fixed sizes, seeded random sizes, and every split inside a token. */
    private fun cutSets(stream: ByteArray): List<Pair<String, Set<Int>>> {
        val n = stream.size
        val out = ArrayList<Pair<String, Set<Int>>>()
        out += "whole" to emptySet()
        out += "byte" to (1..n).toSet()
        for (s in listOf(1, 2, 3, 7, 64, 4096, 8192)) out += "fixed:$s" to (s until n step s).toSet()
        for (seed in 1..5) {
            val r = Random(seed)
            val cuts = sortedSetOf<Int>()
            var p = 0
            while (true) {
                p += 1 + r.nextInt(16384)
                if (p >= n) break
                cuts += p
            }
            out += "rand:$seed" to cuts
        }
        val inToken = sortedSetOf<Int>()
        for (i in 0 until n - 1) {
            if (stream[i].toInt().toChar().isLetterOrDigit() && stream[i + 1].toInt().toChar().isLetterOrDigit()) {
                inToken += i + 1
            }
        }
        out += "inside-token" to inToken
        return out
    }

    private fun mega2(v: Int): String {
        require(v in 0..1295)
        return "" + b36[v / 36] + b36[v % 36]
    }

    private fun unitPos(k: Int): Pair<Int, Int> = Pair(2 + (k % 300) * 2, 2 + (k / 300) * 2)

    private fun unitBytes(k: Int): String {
        val (x, y) = unitPos(k)
        return "c0" + b36[k % 16] + "|X" + mega2(x) + mega2(y) + "|"
    }

    /** Exactly n bytes, the same stream make_synthetic.pixel_stream(n) writes. */
    private fun pixelStream(n: Int): ByteArray {
        if (n < 2) return if (n == 1) ascii("!") else ByteArray(0)
        val sb = StringBuilder("!|")
        var count = 0
        while (sb.length + 10 <= n) {
            sb.append(unitBytes(count))
            count++
        }
        val rest = n - sb.length
        if (rest > 0) sb.append(unitBytes(count).substring(0, rest))
        check(sb.length == n)
        return ascii(sb.toString())
    }

    /** Stream, expected RIP output, expected text output for count units on their own lines. */
    private fun mixed(count: Int): Triple<ByteArray, ByteArray, ByteArray> {
        val s = StringBuilder()
        val rip = StringBuilder()
        val text = StringBuilder()
        for (k in 0 until count) {
            val sgr = "\u001b[3${k % 8}m"
            val plain = "plain text $k\r\n"
            s.append(sgr).append("\r\n").append(plain).append("!|").append(unitBytes(k)).append("\r\n")
            text.append(sgr).append("\r\n").append(plain)
            rip.append("!|").append(unitBytes(k)).append("\r")
        }
        return Triple(ascii(s.toString()), ascii(rip.toString()), ascii(text.toString()))
    }

    private fun expectOutputs(
        name: String,
        stream: ByteArray,
        expRip: ByteArray,
        expText: ByteArray,
        expTx: ByteArray = ByteArray(0),
    ) {
        for ((label, cuts) in cutSets(stream)) {
            val o = run(stream, cuts)
            assertArrayEquals(expRip, o.rip.toByteArray(), "$name $label: RIP bytes to renderer")
            assertArrayEquals(expText, o.text.toByteArray(), "$name $label: ANSI text")
            assertArrayEquals(expTx, o.tx.toByteArray(), "$name $label: tx")
            checks += 3
        }
    }

    private fun sha256(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** SHA-256 of the files make_synthetic.py writes (sha256sum of the qualify_m3 fixtures, 2026-11-30). */
    private val pinnedPixels = mapOf(
        0 to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        1 to "bb7208bc9b5d7c04f1236a82a0093a5e33f40423d5ba8d4266f7092c3ba43b62",
        4095 to "87e4cbd541a1f2759acf7f92fc8210fb9992682ac2c177a1aaf529d5fa7809d5",
        4096 to "986e59addf99b977a4725522b61bc88915ae1f93f1d126f49df28c14f1201d49",
        4097 to "b99d8fe22463731647d6837407381cbe2ac4ef4566d76862c538136ca61a7555",
        8191 to "9d2a6238fb66166f49e181bb50d2dadb162ea34232b9c8f19fb66dbcc886a336",
        8192 to "103abfcaa5ff0d80f5248663a339e307ba17ad918758dfd6c70a0c98e3723cc3",
        8193 to "53d3fde684ced886b8b88c15d19daa89d25b452b99042d8e3cedced8ab0e74fb",
        16384 to "d1b3998f2f77546ae5895bafc90c3deff749bf3674ade5cf4f1ba1cd1b48c2fc",
    )

    @Test
    fun pixelStreamsAtRendererBoundarySizes() {
        for ((n, want) in pinnedPixels) {
            val stream = pixelStream(n)
            assertEquals(want, sha256(stream), "pixels-$n: generator differs from make_synthetic.py")
            // A RIP stream with no line end is all RIP output; a lone "!" is ANSI text, released by finish().
            val expRip = if (n >= 2) stream else ByteArray(0)
            val expText = if (n == 1) stream else ByteArray(0)
            expectOutputs("pixels-$n", stream, expRip, expText)
        }
        val empty = pixelStream(0)
        expectOutputs("pixels-0", empty, ByteArray(0), ByteArray(0))
    }

    @Test
    fun mixedAnsiAndRipLines() {
        val (stream, expRip, expText) = mixed(600)
        assertEquals(22090, stream.size)
        assertEquals("a7329319aed9b62f518b3ef24a31d84582d12896c23d603ca173a18e5c957a6e", sha256(stream),
            "mixed-ansi: generator differs from make_synthetic.py")
        expectOutputs("mixed-ansi", stream, expRip, expText)
    }

    @Test
    fun protocolTestStream() {
        val stream = ascii("hello! world\r\n\u001b[!\u001b[31mRed\r\n!|c0F|L0000\\\r\n0A0A|\r\nnext\r\n\u0001|*|\n")
        // Same expectations as ProtocolTest.mux(), but with the cut sets used here.
        val expRip = ascii("!|c0F|L0000\\\r\n0A0A|\r\u0001|*|\n")
        val expText = ascii("hello! world\r\n\u001b[31mRed\r\nnext\r\n")
        // The ESC[! probe in the stream is answered with the version string, exactly once (as in ProtocolTest).
        expectOutputs("protocol-stream", stream, expRip, expText, ascii(version))
    }

    @Test
    fun corpusStreamsInvariantUnderSplits() {
        val dir = System.getenv("RIPLEY_CORPUS_DIR")
        assumeTrue(!dir.isNullOrEmpty(), "RIPLEY_CORPUS_DIR not set: corpus split test could-not-run")
        val files = File(dir!!).listFiles { f -> f.name.uppercase().endsWith(".RIP") }?.sortedBy { it.name }.orEmpty()
        assumeTrue(files.isNotEmpty(), "no .RIP files in RIPLEY_CORPUS_DIR: could-not-run")
        for (f in files) {
            val data = f.readBytes()
            val whole = run(data, emptySet())
            for ((label, cuts) in cutSets(data)) {
                val o = run(data, cuts)
                assertArrayEquals(whole.rip.toByteArray(), o.rip.toByteArray(), "${f.name} $label: RIP bytes")
                assertArrayEquals(whole.text.toByteArray(), o.text.toByteArray(), "${f.name} $label: text")
                assertArrayEquals(whole.tx.toByteArray(), o.tx.toByteArray(), "${f.name} $label: tx")
                checks += 3
            }
        }
    }

    /** Guard in both directions: a planted wrong RIP expectation must make the comparison fail. */
    @Test
    fun plantedWrongExpectationIsDetected() {
        val (stream, expRip, _) = mixed(40)
        val o = run(stream, (1..stream.size).toSet())
        assertArrayEquals(expRip, o.rip.toByteArray())
        val planted = expRip + ascii("\n")
        assertThrows(AssertionError::class.java) {
            assertArrayEquals(planted, o.rip.toByteArray(), "planted: extra LF after RIP CR")
        }
    }
}
