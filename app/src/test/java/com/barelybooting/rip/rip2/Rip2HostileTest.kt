package com.barelybooting.rip.rip2

import java.time.Duration
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The bytes come from strangers: the engine may draw nonsense, but it must not fail, hang or grow. */
class Rip2HostileTest {
    private var now = 0L
    private var slowest = 0L to "none"
    private fun engine(extras: Boolean = false) = Rip2Engine(extras = extras, clock = { now })

    /** Feeds in network-sized pieces and lets no single step take long. */
    private fun survive(e: Rip2Engine, bytes: ByteArray, what: String, piece: Int = 8192) {
        for (i in bytes.indices step piece) {
            val t = System.nanoTime()
            e.feed(bytes.copyOfRange(i, minOf(i + piece, bytes.size)))
            val ms = (System.nanoTime() - t) / 1_000_000
            slowest = if (ms > slowest.first) ms to what else slowest
            assertTrue(ms < STEP_MS, "$what: a step took $ms ms")
        }
        assertEquals(0, e.faults, what)
        assertTrue((e.drain()?.size ?: 0) <= 1024, what)
        assertTrue((e.drainText()?.length ?: 0) <= 8192, what)
        // The engine still works after a hard reset once its input is done.
        var turns = 0
        while (e.nextWakeMillis() >= 0) {
            now = maxOf(now + 1, e.nextWakeMillis())
            e.tick(now)
            assertTrue(++turns < 200_000, "$what never ends")
        }
        assertEquals(0, e.faults, what)
        e.feed("\r\n!|h20000G00\r\n!|X0505\r\n".toByteArray())
        val px = IntArray(640 * 480).also(e::snapshot)
        assertEquals(1, px.count { it != -0x1000000 }, "$what: the next picture is wrong")
    }

    @Test
    fun randomStreams() = random(false)

    @Test
    fun randomStreams_withExtras() = random(true)

    private fun random(extras: Boolean) = assertTimeoutPreemptively(Duration.ofSeconds(60)) {
        val end = System.nanoTime() + 15_000_000_000
        var seed = 0
        while (seed < 4000 && System.nanoTime() < end) {
            val r = Random(seed)
            val e = engine(extras)
            repeat(3) {
                val b = if (r.nextInt(8) == 0) r.nextBytes(4000) else Rip2Fuzz.stream(r, 60, extras)
                e.feed(b)
                repeat(5) { e.tap(r.nextInt(-10, 700), r.nextInt(-10, 500)) }
                now += 5000
                e.tick(now)
            }
            survive(e, ByteArray(0), "seed $seed")
            seed++
        }
        assertTrue(seed >= 50, "only $seed streams were tried")
        println("Rip2HostileTest: $seed random streams")
    }

    private fun many(command: String, bytes: Int = 60_000): ByteArray =
        ("!|" + "$command|".repeat(bytes / (command.length + 1)) + "\r\n").toByteArray(Charsets.ISO_8859_1)

    @Test
    fun heavyCommands_overAndOver() = assertTimeoutPreemptively(Duration.ofSeconds(120)) {
        val zz = "ZZ".repeat(4)
        val star = "p" + mega(512) + (0 until 512).joinToString("") { megas(if (it % 2 == 0) 0 else 639, it * 349 / 511) }
        val cases = listOf(
            "*", "E", "B0000HR9P", "G8C4U$zz", "C$zz", "o8C4U$zz", "i8C4U" + megas(0, 359) + zz, "F0000ZZ", "L0000$zz", "=00000" + "0ZZ|L0000HR9P",
            star, "z" + mega(1295) + "ZZ" + zz.repeat(20), "2PZ0000HR9P00030000|2p000", "2P10000${zz}00010000", "2C00000HR9P00000HR9P0000000", "1C0000HR9P0|1P0000000",
            "1G0000HR9P400A", "1g0000HR9P010140", "3DZZZZ", "3D0001", "1M00${zz}0000000x", "1U0000HR9P0000<>L<>h", "TWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW", "Q" + "0".repeat(32),
            "1\u001b0000\$RIPVER\$", "b0000HR9P505020000", "2Y10|2Y20|2E05|2E00", "e",
        )
        for (c in cases) survive(engine(), many(c), c.take(20))
        println("Rip2HostileTest: slowest step ${slowest.first} ms, ${slowest.second}")
    }

    @Test
    fun heavyExtras_overAndOver() = assertTimeoutPreemptively(Duration.ofSeconds(120)) {
        val zz = "ZZ".repeat(4)
        val star = (0 until 512).joinToString("") { megas(if (it % 2 == 0) 0 else 639, it * 349 / 511) }
        val cases = listOf(
            "280000${zz}02", "280000HR9P010F02", "2800000101010F02", "290000${zz}", "290000HR9P0F0H", "-8C4U${zz}ZZ", "&${zz}ZZ", "W01|-8C4UZZZZ0A",
            "[8C4UZZZZ005A0A", "+8C4UZZZZ005A0A", "_8C4U005AZZZZ", "]8C4UZZZZ009Z0A", "=00000" + "0ZZ|&8C4U8C4U0A",
            "<01" + mega(512) + star, "<08" + (mega(512) + star).repeat(8), "^", "~", "^|~", "j8C4U",
        )
        for (c in cases) survive(engine(true), many(c), c.take(20))
        println("Rip2HostileTest: slowest step with extras ${slowest.first} ms, ${slowest.second}")
    }

    @Test
    fun everyLimit_dropsTheCommand_notTheSession() {
        val e = engine()
        // Off-screen ports of nearly the largest size, all 35 of them: the memory limit refuses most.
        val ports = "123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".map { "2P${it}0000ZKP000010000" }.joinToString("|")
        e.feed("!|$ports\r\n".toByteArray())
        assertTrue(e.offscreenPixels in 9_000_000..12_000_000, "${e.offscreenPixels} pixels off the screen")
        e.feed(many("1M00000005051000000x"))
        assertEquals(128, e.regionCount)
        survive(e, "!|$ports\r\n!|T${"x".repeat(100_000)}\r\n!|${"9".repeat(50)}\r\n".toByteArray(), "limits")
    }

    /** A flood of heavy commands is drawn over many turns, so the app stays alive between them. */
    @Test
    fun workPerTurn_isBounded() {
        val e = engine()
        e.feed(many("B0000HR9P", 50_000))
        assertTrue(e.nextWakeMillis() >= 0, "5000 full screens were drawn in one turn")
        survive(e, ByteArray(0), "work")
    }

    @Test
    fun inputBehindADelay_isBounded() {
        val e = engine()
        e.feed("!|3DZZZZ\r\n".toByteArray())
        val line = "!|3DZZZZ|X0101\r\n".toByteArray()
        val block = ByteArray(line.size * 4096) { line[it % line.size] }
        val before = e.revision
        repeat(64) { e.feed(block) }
        assertTrue(e.revision > before, "the delays were given up")
        assertTrue(e.nextWakeMillis() <= now + 10_000)
    }

    private companion object {
        /** Generous for a busy build machine; the usual step is far below it. */
        const val STEP_MS = 3000
    }
}
