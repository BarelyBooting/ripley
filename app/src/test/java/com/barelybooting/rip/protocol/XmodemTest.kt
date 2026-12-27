package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

/** XMODEM and YMODEM (both directions) without a connection. Against another implementation: ZmodemInteropTest. */
class XmodemTest {

    private class Rx(val batch: Boolean, val max: Long = 1L shl 30, val broken: Boolean = false) : ReceiveHost {
        val sent = ByteArrayOutputStream()
        val events = ArrayList<String>()
        val got = ByteArrayOutputStream()
        val wholeFiles = ArrayList<ByteArray>()
        var trouble = 0
        var now = 0L
        val r = XmodemReceiver({ sent.write(it) }, this, batch, max) { trouble++ }.also { it.start(0) }
        override fun offered(file: OfferedFile) { events += "offer ${String(file.rawName, Charsets.ISO_8859_1)} ${file.size} +${file.filesAfter}" }
        override fun begun() { events += "begun" }
        override fun write(buf: ByteArray, len: Int) { if (broken) throw IOException("full"); got.write(buf, 0, len) }
        override fun fileDone(): Boolean { events += "file"; wholeFiles += got.toByteArray(); got.reset(); return true }
        override fun sessionDone() { events += "done" }
        override fun failed(fault: TransferFault) { events += fault.name }
        fun feed(b: ByteArray) = r.accept(b, 0, now)
        fun wire() = sent.toByteArray().joinToString("") { NAMES[it.toInt()] ?: "?" }.also { sent.reset() }
        fun pass(ms: Long, step: Long = 100) { val end = now + ms; while (now < end) { now += step; r.tick(now) } }
        val last get() = events.lastOrNull()
    }

    private class Tx(files: List<ByteArray>, batch: Boolean, large: Boolean, sizes: List<Long?> = files.map { it.size.toLong() }, max: Long = 1L shl 30) : SendHost {
        val events = ArrayList<String>()
        var trouble = 0
        val s = XmodemSender(
            files.mapIndexed { i, b -> UploadFile("F$i.BIN", sizes[i]) { ByteArrayInputStream(b) } }, batch, large, this, max,
        ) { trouble++ }.also { it.start(0) }
        override fun fileStarted(index: Int) { events += "start $index" }
        override fun dropBlocks() {}
        override fun fileDone() { events += "file" }
        override fun sessionDone() { events += "done" }
        override fun failed(fault: TransferFault) { events += fault.name }
        fun say(vararg b: Int, now: Long = 0) = s.accept(ByteArray(b.size) { b[it].toByte() }, 0, now)
    }

    private fun block(n: Int, data: ByteArray, size: Int = 128, crc: Boolean = true) = Xmodem.block(n, data, data.size, size, crc)
    private fun header(info: String) = info.toByteArray(Charsets.ISO_8859_1).let { Xmodem.block(0, it, it.size, 128, true, 0) }
    private val eot = byteArrayOf(4)

    @Test
    fun blocksMatchTheProtocolDescription() {
        val b = Xmodem.block(1, "123456789".toByteArray(), 9, 128, crc = false)
        assertEquals(3 + 128 + 1, b.size)
        assertEquals(listOf(1, 1, 254), b.take(3).map { it.toInt() and 255 })
        assertEquals((477 + 119 * 0x1a) and 255, b.last().toInt() and 255)
        val large = Xmodem.block(255, ByteArray(1024), 1024, 1024, crc = true)
        assertEquals(listOf(2, 255, 0), large.take(3).map { it.toInt() and 255 })
        assertEquals(1029, large.size)
    }

    /** Both engines joined; [hurt] may change what goes either way. Returns the events of both ends and the files. */
    private fun exchange(
        files: List<ByteArray>, batch: Boolean, large: Boolean, sizes: List<Long?> = files.map { it.size.toLong() },
        hurt: (ByteArray) -> ByteArray = { it },
    ): Pair<Tx, Rx> {
        val rx = Rx(batch)
        val tx = Tx(files, batch, large, sizes)
        var now = 0L
        repeat(400_000) {
            if (rx.r.over && tx.s.over) return tx to rx
            rx.now = now
            val down = tx.s.nextBlock(now)
            if (down != null) rx.feed(hurt(down))
            if (rx.last?.startsWith("offer") == true) rx.r.acceptFile(now)
            val up = rx.sent.toByteArray()
            rx.sent.reset()
            if (up.isNotEmpty()) tx.s.accept(hurt(up), 0, now)
            now += if (down != null || up.isNotEmpty()) 1 else 100
            rx.r.tick(now)
            tx.s.tick(now)
        }
        throw AssertionError("no end: ${rx.events.takeLast(5)} ${tx.events.takeLast(5)}")
    }

    @Test
    fun filesOfEveryAwkwardSizeArriveAndOnlyFillerIsAdded() {
        val rnd = Random(3)
        for (large in listOf(false, true)) for (n in listOf(0, 1, 127, 128, 129, 896, 897, 1023, 1024, 1025, 40_000)) {
            val f = ByteArray(n) { (rnd.nextInt(255) + 1).let { b -> if (b == 0x1a) 0 else b }.toByte() }
            val (tx, rx) = exchange(listOf(f), batch = false, large = large)
            assertEquals(listOf("begun", "file", "done"), rx.events, "size $n")
            assertEquals(listOf("start 0", "file", "done"), tx.events, "size $n")
            val got = rx.wholeFiles.single()
            assertArrayEquals(f, got.copyOf(n))
            assertTrue(got.drop(n).all { it.toInt() == Xmodem.PAD })
            assertEquals(got.size - n, rx.r.filler, "the filler is reported, not cut off")
            assertEquals(got.size - n, tx.s.filler)
            assertTrue(got.size - n < 128)
        }
    }

    @Test
    fun aYmodemBatchArrivesExactly() {
        val files = listOf(0, 1, 128, 1024, 5000, 300_000).map { Random(it).nextBytes(it) } + ByteArray(50) { 0x1a }
        val (tx, rx) = exchange(files, batch = true, large = true)
        assertEquals("done", rx.last)
        assertEquals("done", tx.events.last())
        assertEquals("offer F0.BIN 0 +6", rx.events.first())
        assertEquals(files.size, rx.wholeFiles.size)
        for (i in files.indices) assertArrayEquals(files[i], rx.wholeFiles[i], "file $i")
    }

    @Test
    fun aYmodemFileWithoutASizeKeepsItsFiller() {
        val (_, rx) = exchange(listOf(ByteArray(100) { 7 }), batch = true, large = true, sizes = listOf(null))
        assertEquals(128, rx.wholeFiles.single().size)
        assertEquals(28, rx.r.filler)
    }

    @Test
    fun damageIsRepairedOrReportedNeverStored() {
        val file = Random(5).nextBytes(60_000)
        var repaired = 0
        for (seed in 1..60) {
            val rnd = Random(seed)
            val (_, rx) = exchange(listOf(file), batch = true, large = seed % 2 == 0) { b ->
                if (rnd.nextInt(12) != 0) return@exchange b
                val i = rnd.nextInt(b.size)
                when (rnd.nextInt(3)) {
                    0 -> b.copyOf().also { it[i] = (it[i].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
                    1 -> b.copyOf(i)
                    else -> b.copyOf(i) + rnd.nextBytes(20) + b.copyOfRange(i, b.size)
                }
            }
            if (rx.wholeFiles.isNotEmpty()) {
                repaired++
                assertArrayEquals(file, rx.wholeFiles[0], "seed $seed")
            } else {
                assertTrue(TransferFault.entries.any { it.name in rx.events }, "seed $seed: ${rx.events}")
            }
        }
        assertTrue(repaired >= 30, "recovery hardly ever worked: $repaired of 60")
    }

    // ---- receiver rules ----

    @Test
    fun theReceiverAsksForCrcThenChecksumAndGivesUp() {
        val x = Rx(false)
        x.pass(XmodemReceiver.ASK_MS * 9)
        assertEquals("CCCCNNNNCC", x.wire())
        x.pass(200_000)
        assertEquals("NO_ANSWER", x.last)
        // A sender that only knows checksums.
        val y = Rx(false)
        y.pass(XmodemReceiver.ASK_MS * 4)
        y.wire()
        y.feed(block(1, ByteArray(128) { 9 }, crc = false))
        y.feed(eot); y.feed(eot)
        assertEquals("ANA", y.wire())
        assertEquals("done", y.last)
        assertEquals(128, y.wholeFiles.single().size)
    }

    @Test
    fun aRepeatedBlockIsStoredOnceAndAMissingOneEndsIt() {
        val x = Rx(false)
        x.wire()
        x.feed(block(1, ByteArray(128) { 1 }))
        x.feed(block(1, ByteArray(128) { 1 }))
        x.feed(block(2, ByteArray(128) { 2 }))
        assertEquals("AAA", x.wire())
        assertEquals(256, x.r.received)
        x.feed(block(4, ByteArray(128)))
        assertEquals("PROTOCOL", x.last)
        // For ever is not allowed.
        val y = Rx(false)
        y.feed(block(1, ByteArray(128)))
        repeat(1000) { y.feed(block(1, ByteArray(128))) }
        assertEquals("TOO_MANY_ERRORS", y.last)
        assertEquals(128, y.r.received)
    }

    @Test
    fun badBlocksAreRefusedOnceTheLineIsQuietAndCounted() {
        val good = block(1, ByteArray(128) { 5 })
        for (i in listOf(1, 2, 3, 77, 131, 132)) {
            val x = Rx(false)
            x.wire()
            x.feed(good.copyOf().also { it[i] = (it[i] + 1).toByte() })
            assertEquals("", x.wire(), "nothing is asked while the rest may still be coming")
            x.pass(XmodemReceiver.QUIET_MS)
            assertEquals("C", x.wire(), "byte $i")
            assertEquals(1, x.trouble)
            assertEquals(0, x.r.received)
            x.feed(good)
            assertEquals("A", x.wire())
            x.feed(good.copyOf().also { it[1] = 2; it[2] = 9 })
            x.pass(XmodemReceiver.QUIET_MS)
            assertEquals("N", x.wire())
        }
        val y = Rx(false)
        repeat(XmodemReceiver.MAX_ERRORS + 1) { y.feed(ByteArray(133) { 1 }); y.pass(1000) }
        assertEquals("TOO_MANY_ERRORS", y.last)
    }

    @Test
    fun floodsTricklesAndSilenceEndByThemselves() {
        val flood = Rx(false)
        var ms = 0L
        while (!flood.r.over && ms < 1_000_000) { flood.feed(ByteArray(500) { 1 }); flood.pass(100); ms += 100 }
        assertTrue(flood.r.over, "a flood of block starts")
        val trickle = Rx(false)
        trickle.feed(block(1, ByteArray(128)))
        ms = 0
        while (!trickle.r.over && ms < 1_000_000) { trickle.feed(byteArrayOf(2)); trickle.pass(2_000); ms += 2_000 }
        assertEquals("NO_ANSWER", trickle.last)
        assertTrue(ms <= 2 * XmodemReceiver.BLOCK_MS)
        val silent = Rx(false)
        silent.feed(block(1, ByteArray(128)))
        silent.pass(100_000)
        assertEquals("NO_ANSWER", silent.last)
        assertTrue(silent.wholeFiles.isEmpty())
    }

    @Test
    fun oneEotIsNotBelievedUnlessTheSizeAgrees() {
        val x = Rx(false)
        x.feed(block(1, ByteArray(128)))
        x.wire()
        x.feed(eot)
        assertEquals("N", x.wire())
        x.feed(block(2, ByteArray(128)))
        x.feed(eot)
        assertEquals("AN", x.wire())
        assertTrue(x.wholeFiles.isEmpty())
        x.feed(eot)
        assertEquals(256, x.wholeFiles.single().size)
        // YMODEM: a file shorter than its header said is never whole.
        val y = Rx(true)
        y.feed(header("A.ZIP\u0000200"))
        y.r.acceptFile(0)
        y.feed(block(1, ByteArray(128)))
        y.feed(eot); y.feed(eot)
        assertEquals("SIZE_MISMATCH", y.last)
        // Nor is one that goes on after its end.
        val z = Rx(true)
        z.feed(header("A.ZIP\u0000100"))
        z.r.acceptFile(0)
        z.feed(block(1, ByteArray(128)) + block(2, ByteArray(128)))
        assertEquals("SIZE_MISMATCH", z.last)
        assertEquals(100, z.got.size())
    }

    @Test
    fun theHeaderIsAnOfferThatNothingAnswersButThePerson() {
        val x = Rx(true)
        x.wire()
        val h = header("../../etc/passwd\u0000300 0 0 0 2 500")
        x.feed(h); x.feed(h)
        assertEquals(listOf("offer ../../etc/passwd 300 +1"), x.events)
        assertEquals("", x.wire())
        x.r.acceptFile(0)
        assertEquals("AC", x.wire())
        val y = Rx(true)
        y.feed(h + header("other\u0000300"))
        assertEquals("PROTOCOL", y.last)
        val z = Rx(true)
        z.feed(h)
        z.pass(ZmodemReceiver.DECIDE_MS + 1000, 1000)
        assertEquals("NO_ANSWER", z.last)
    }

    @Test
    fun theOtherProtocolIsNamedNotStored() {
        val x = Rx(false)
        x.feed(header("A.ZIP\u0000300"))
        assertEquals("WRONG_PROTOCOL", x.last)
        val y = Rx(true)
        y.feed(block(1, ByteArray(128)))
        assertEquals("WRONG_PROTOCOL", y.last)
        assertEquals(0, y.got.size())
    }

    @Test
    fun twoCansCancelOneDoesNotAndCansInsideABlockAreData() {
        val x = Rx(false)
        x.feed(byteArrayOf(24))
        x.feed(block(1, ByteArray(128) { 24 }))
        assertEquals(128, x.r.received)
        x.feed(byteArrayOf(24)); x.feed(byteArrayOf(24))
        assertEquals("CANCELLED_BY_BOARD", x.last)
    }

    @Test
    fun limitsAndStorageFailuresStopAtOnce() {
        val x = Rx(false, max = 200)
        x.feed(block(1, ByteArray(128)) + block(2, ByteArray(128)))
        assertEquals("TOO_LARGE", x.last)
        val y = Rx(false, broken = true)
        y.feed(block(1, ByteArray(128)))
        assertEquals("STORAGE", y.last)
    }

    @Test
    fun aBoardThatGoesBackToItsMenuAfterTheFileGetsItsTextThrough() {
        val x = Rx(true)
        x.feed(header("A\u00003"))
        x.r.acceptFile(0)
        x.feed(block(1, "abc".toByteArray()) + eot)
        val text = "Menu: ".toByteArray()
        assertEquals(0, x.feed(text))
        assertEquals("done", x.last)
        assertEquals("abc", x.wholeFiles.single().decodeToString())
        // The same when it just goes quiet: a file that is whole stays whole.
        val y = Rx(true)
        y.feed(header("A\u00003"))
        y.r.acceptFile(0)
        y.feed(block(1, "abc".toByteArray()) + eot)
        y.pass(60_000)
        assertEquals("done", y.last)
    }

    // ---- sender rules ----

    @Test
    fun theSenderWaitsForARequestThatStandsAlone() {
        val x = Tx(listOf(ByteArray(300)), batch = false, large = false)
        x.s.accept("Choose a file, or Ctrl-X to Cancel\r\nC".toByteArray(), 0, 0)
        assertEquals(null, x.s.nextBlock(0))
        assertEquals(emptyList<String>(), x.events)
        x.say('C'.code, 'C'.code)
        assertEquals(133, x.s.nextBlock(0)!!.size)
        val y = Tx(listOf(ByteArray(300)), batch = false, large = true)
        y.say(0x15)
        assertEquals(132, y.s.nextBlock(0)!!.size, "checksum blocks are small ones")
        val z = Tx(listOf(ByteArray(300)), batch = false, large = true)
        z.s.tick(XmodemSender.START_MS)
        assertEquals("NO_ANSWER", z.events.last())
        val c = Tx(listOf(ByteArray(300)), batch = false, large = true)
        c.say(24, 24)
        assertEquals("CANCELLED_BY_BOARD", c.events.last())
    }

    @Test
    fun answersThatWereNotAskedForMoveNothing() {
        val x = Tx(listOf(ByteArray(10_000)), batch = false, large = true)
        x.say('C'.code)
        val first = x.s.nextBlock(0)
        x.say(*IntArray(500) { 6 })
        assertEquals(1024, x.s.confirmed)
        assertEquals(2, x.s.nextBlock(0)!![1].toInt())
        assertEquals(null, x.s.nextBlock(0))
        assertEquals(1, first!![1].toInt())
        repeat(XmodemSender.MAX_ERRORS + 1) { x.say(0x15); x.s.nextBlock(0) }
        assertEquals("TOO_MANY_ERRORS", x.events.last())
        assertTrue(x.trouble in 1..XmodemSender.MAX_ERRORS)
    }

    /** Found with a Telnet board that keeps the added NUL: a header whose CRC held a CR never got through. */
    @Test
    fun anotherRequestForTheHeaderIsARefusalOnceTheOldRequestsAreThrough() {
        val x = Tx(listOf(ByteArray(300)), batch = true, large = true)
        x.say('C'.code)
        val header = x.s.nextBlock(0)
        x.say('C'.code, 'C'.code, now = 50)
        assertEquals(null, x.s.nextBlock(50))
        x.say('C'.code, now = XmodemSender.ASKED_AGAIN_MS)
        assertEquals(1, x.trouble)
        assertArrayEquals(header, x.s.nextBlock(2000))
    }

    @Test
    fun aFileThatChangedOrIsTooLargeIsNotFinished() {
        for (claimed in listOf(299L, 301L)) {
            val x = Tx(listOf(ByteArray(300)), batch = false, large = false, sizes = listOf(claimed))
            x.say('C'.code)
            repeat(5) { x.s.nextBlock(0); x.say(6) }
            assertEquals("UNREADABLE", x.events.last(), "claimed $claimed")
        }
        val y = Tx(listOf(ByteArray(3000)), batch = false, large = true, sizes = listOf(null), max = 2000)
        y.say('C'.code)
        repeat(5) { y.s.nextBlock(0); y.say(6) }
        assertEquals("TOO_LARGE", y.events.last())
    }

    @Test
    fun fuzzedInputEndsInABoundedWay() {
        for (seed in 1..300) {
            val rnd = Random(seed)
            val x = Rx(seed % 2 == 0, max = 100_000)
            repeat(300) {
                val b = when (rnd.nextInt(5)) {
                    0 -> rnd.nextBytes(rnd.nextInt(200))
                    1 -> header("n$it\u0000${rnd.nextInt(3000)}")
                    2 -> byteArrayOf(listOf(4, 24, 1, 2, 6)[rnd.nextInt(5)].toByte())
                    else -> block(rnd.nextInt(6), rnd.nextBytes(128))
                }
                x.feed(b)
                x.r.acceptFile(x.now)
                x.pass(rnd.nextLong(500))
            }
            x.pass(1_000_000, 1000)
            assertTrue(x.r.over, "seed $seed: ${x.events.takeLast(3)}")
            val s = Tx(listOf(ByteArray(5000)), seed % 2 == 0, seed % 3 == 0)
            repeat(300) { s.s.accept(ByteArray(1 + rnd.nextInt(3)) { byteArrayOf(6, 0x15, 67, 24, 65)[rnd.nextInt(5)] }, 0, it.toLong()); s.s.nextBlock(it.toLong()) }
            var now = 1000L
            while (!s.s.over && now < 2_000_000) { now += 1000; s.s.tick(now); s.s.nextBlock(now) }
            assertTrue(s.s.over, "sender seed $seed")
        }
    }

    private companion object {
        val NAMES = mapOf(6 to "A", 0x15 to "N", 0x43 to "C")
    }
}
