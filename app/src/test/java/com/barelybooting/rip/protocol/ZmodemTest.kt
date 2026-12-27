package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

/** ZMODEM framing, start detection and the two engines (#9), without a connection. Interop is in ZmodemInteropTest. */
class ZmodemTest {

    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun text(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    // ---- framing ----

    @Test
    fun crcAndHexHeadersMatchKnownValues() {
        assertEquals(0x31c3, ascii("123456789").fold(0) { c, b -> Zmodem.crc16(c, b.toInt()) })
        // The two headers every BBS user has seen on a screen without ZMODEM support.
        assertEquals("**\u0018B00000000000000\r\n\u0011", text(Zmodem.hexHeader(Zmodem.ZRQINIT)))
        assertEquals("**\u0018B0100000023be50\r\n\u0011", text(Zmodem.hexHeader(Zmodem.ZRINIT, 0x23L shl 24)))
        assertEquals("**\u0018B0800000000022d\r\n", text(Zmodem.hexHeader(Zmodem.ZFIN)))
    }

    @Test
    fun escapedDataHoldsNothingTelnetCanChange() {
        val out = ByteArrayOutputStream()
        val all = ByteArray(256) { it.toByte() }
        for (crc32 in listOf(false, true)) {
            Zmodem.binHeader(out, Zmodem.ZDATA, 0xff0d00ffL, crc32)
            Zmodem.subpacket(out, all, all.size, Zmodem.END_ACK, crc32)
        }
        for (b in out.toByteArray().map { it.toInt() and 255 }) {
            assertTrue(b == Zmodem.ZDLE || (b and 0x60 != 0 && b != 0xff && b != 0x7f), "raw byte $b on the wire")
        }
    }

    private class Log : ZmodemParser.Events {
        val seen = ArrayList<String>()
        lateinit var parser: ZmodemParser
        override fun header(type: Int, arg: Long) {
            seen += "h$type:$arg"
            if (type == Zmodem.ZDATA || type == Zmodem.ZFILE) parser.expectData()
        }
        override fun badHeader() { seen += "badHeader" }
        override fun data(buf: ByteArray, len: Int, end: Int) { seen += "d$end:" + buf.copyOf(len).contentHashCode() + ":$len" }
        override fun badData() { seen += "badData" }
        override fun cancelled() { seen += "cancelled" }
    }

    private fun parse(bytes: ByteArray) = Log().also { l ->
        l.parser = ZmodemParser(l)
        for (b in bytes) l.parser.accept(b.toInt())
    }.seen

    @Test
    fun parserReadsEveryByteValueInBothCrcForms() {
        val all = ByteArray(1024) { (it * 7).toByte() }
        for (crc32 in listOf(false, true)) {
            val out = ByteArrayOutputStream()
            Zmodem.binHeader(out, Zmodem.ZDATA, 0xfffefd18L, crc32)
            Zmodem.subpacket(out, all, all.size, Zmodem.END_MORE, crc32)
            // Flow control inserted by the line is not data.
            out.write(Zmodem.XON); out.write(0x93)
            Zmodem.subpacket(out, all, 0, Zmodem.END_FRAME, crc32)
            out.write(Zmodem.hexHeader(Zmodem.ZEOF, 1024))
            assertEquals(
                listOf("h10:${0xfffefd18L}", "d105:${all.contentHashCode()}:1024", "d104:${ByteArray(0).contentHashCode()}:0", "h11:1024"),
                parse(out.toByteArray()),
            )
        }
    }

    @Test
    fun parserBoundsAndCancel() {
        val out = ByteArrayOutputStream()
        Zmodem.binHeader(out, Zmodem.ZDATA, 0, true)
        repeat(1_000_000) { out.write('A'.code) }
        assertEquals(listOf("h10:0", "badData"), parse(out.toByteArray()), "an endless subpacket must be cut off")
        assertEquals(emptyList<String>(), parse(ByteArray(4) { 24 }))
        assertEquals(listOf("cancelled"), parse(ByteArray(5) { 24 }))
        assertEquals(listOf("cancelled"), parse(Zmodem.CANCEL))
    }

    // ---- start detection ----

    private class Found {
        val text = ByteArrayOutputStream()
        val starts = ArrayList<Pair<Int, Long>>()
        val d = ZmodemStart({ text.write(it) }, { t, a -> starts += t to a })
    }

    @Test
    fun startIsFoundAtEverySplitAndTheTextAroundItIsUntouched() {
        val before = "\u001b[1;33m** Download ***\r\nrz\r"
        val after = "Menu: *"
        for ((type, arg) in listOf(Zmodem.ZRQINIT to 0L, Zmodem.ZRINIT to (0x23L shl 24))) {
            for (lf in listOf("\n", "\u008a")) {
                val h = text(Zmodem.hexHeader(type, arg)).replace("\n", lf)
                val all = ascii(before + h + after)
                for (cut in 0..all.size) {
                    val f = Found()
                    f.d.accept(all.copyOf(cut))
                    f.d.accept(all.copyOfRange(cut, all.size))
                    assertEquals(listOf(type to arg), f.starts, "cut at $cut")
                    // A read that ends on the pads shows them: ordinary asterisks must not wait for the next read.
                    val shown = text(f.text.toByteArray())
                    assertEquals(before + after, shown.replace(Regex("rz\r\\*{0,2}Menu"), "rz\rMenu"), "cut at $cut")
                }
                val f = Found()
                for (b in all) f.d.accept(byteArrayOf(b))
                assertEquals(1, f.starts.size)
            }
        }
    }

    @Test
    fun ordinaryTextRipAndNearMissesPassThroughUnchanged() {
        val good = text(Zmodem.hexHeader(Zmodem.ZRQINIT)).trimEnd('\n', '\r', '\u0011')
        val near = listOf(
            "Password: ********", "***", "**\u0018", "**\u0018B", "**\u0018B0", "*\u0018B00000000000000", good.dropLast(1),
            good.dropLast(1) + "1",                    // CRC does not match
            good.replace("B00", "B04"),                // a frame type that does not start a session
            good.replace("\u0018", "^X"), good.replace("**", "* *"), "**\u0018C0000000", "**\u0018**\u0018B0z",
            "!|*|c0F|R0A0AHA90|@0K0K** B00000000000000|\r\n!|1K|#|#|#\r\n",
        )
        val rnd = Random(9_001)
        for (s in near) repeat(20) {
            val f = Found()
            val b = ascii(s)
            var i = 0
            while (i < b.size) {
                val n = minOf(b.size - i, 1 + rnd.nextInt(6))
                f.d.accept(b.copyOfRange(i, i + n))
                i += n
            }
            f.d.finish()
            assertEquals(s, text(f.text.toByteArray()))
            assertTrue(f.starts.isEmpty(), "misfire on $s")
        }
    }

    @Test
    fun randomStreamsNeverMisfireAndLoseNothing() {
        val rnd = Random(20261226)
        val alphabet = byteArrayOf(42, 42, 42, 24, 24, 'B'.code.toByte(), 48, 48, 48, 49, 'a'.code.toByte(), 13, 10, 27, 33, 124)
        repeat(300) {
            val b = ByteArray(2000) { if (rnd.nextInt(8) == 0) rnd.nextInt().toByte() else alphabet[rnd.nextInt(alphabet.size)] }
            val f = Found()
            var i = 0
            while (i < b.size) {
                val n = minOf(b.size - i, 1 + rnd.nextInt(64))
                f.d.accept(b.copyOfRange(i, i + n))
                i += n
            }
            f.d.finish()
            // A random valid header needs 12 hex digits and a CRC to line up; if one ever did, the text would differ.
            assertTrue(f.starts.isEmpty())
            assertArrayEquals(b, f.text.toByteArray())
        }
    }

    @Test
    fun asterisksAreNotHeldBackAndAnUnfinishedHeaderIsReleasedAtTheEnd() {
        val f = Found()
        f.d.accept(ascii("Password: **"))
        assertEquals("Password: **", text(f.text.toByteArray()))
        f.d.accept(ascii("\u0018B00"))
        assertEquals("Password: **", text(f.text.toByteArray()))
        f.d.finish()
        assertEquals("Password: **\u0018B00", text(f.text.toByteArray()))
    }

    @Test
    fun tailSwallowsOnlyWhatBelongsToTheProtocol() {
        fun run(signOff: Boolean, s: String): String {
            val t = ZmodemTail(signOff)
            val out = StringBuilder()
            for (c in s) {
                if (t.accept(c.code)) continue
                if (out.isEmpty()) out.append(text(t.leftover))
                out.append(c)
            }
            return out.toString()
        }
        assertEquals("\r\nMenu", run(true, "\r\u008aOO\r\nMenu"))
        assertEquals("Menu", run(true, "OOMenu"))
        assertEquals("OK then", run(true, "\r\nOK then"))
        assertEquals("Menu", run(true, "\r\nMenu"))
        assertEquals("OOps", run(false, "\r\n\u0011OOps"))
        assertEquals("\r\nMenu", run(false, "\r\n\u0011\r\nMenu"))
    }

    // ---- engines against each other ----

    /** Both engines joined by two queues; [toReceiver] and [toSender] may damage what passes. */
    private class Pair2(
        val file: ByteArray,
        declared: Long? = file.size.toLong(),
        capabilities: Long? = null,
        max: Long = 1L shl 30,
        val accept: Boolean = true,
        val toReceiver: (ByteArray) -> ByteArray = { it },
        val toSender: (ByteArray) -> ByteArray = { it },
    ) {
        val got = ByteArrayOutputStream()
        var offered: OfferedFile? = null
        var done = 0
        var sent = 0
        var receiverEnd: Any? = null
        var senderEnd: Any? = null
        var now = 0L
        private val down = ArrayDeque<ByteArray>()
        private val up = ArrayDeque<ByteArray>()

        val receiver: ZmodemReceiver = ZmodemReceiver({ up.addLast(it) }, object : ZmodemReceiver.Host {
            override fun offered(file: OfferedFile) { offered = file }
            override fun write(buf: ByteArray, len: Int) { got.write(buf, 0, len) }
            override fun fileDone(): Boolean { done++; return true }
            override fun sessionDone() { receiverEnd = "done" }
            override fun failed(fault: TransferFault) { receiverEnd = fault }
        }, escapeControls = false, maxSize = max)

        val sender = ZmodemSender("FILE.ZIP", declared, { ByteArrayInputStream(file) }, { down.addLast(it) }, object : ZmodemSender.Host {
            override fun dropBlocks() { down.clear() }
            override fun fileDone() { sent++ }
            override fun sessionDone() { senderEnd = "done" }
            override fun failed(fault: TransferFault) { senderEnd = fault }
        }, max)

        init {
            receiver.start(0)
            up.clear()
            sender.start(capabilities ?: ((Zmodem.CANFDX or Zmodem.CANOVIO or Zmodem.CANFC32).toLong() shl 24), 0)
        }

        fun run(steps: Int = 200_000): Pair2 {
            repeat(steps) {
                if (receiverEnd != null && senderEnd != null) return this
                val block = if (down.size < 4) sender.nextBlock(now) else null
                if (block != null) down.addLast(block)
                var moved = block != null
                down.removeFirstOrNull()?.let { moved = true; toReceiver(it).let { b -> receiver.accept(b, 0, now) } }
                if (offered != null) { if (accept) receiver.acceptFile(now) else receiver.skipFile(now) }
                up.removeFirstOrNull()?.let { moved = true; toSender(it).let { b -> sender.accept(b, 0, now) } }
                now += if (moved) 1 else 1_000
                receiver.tick(now)
                sender.tick(now)
            }
            throw AssertionError("no end after $steps steps: receiver=$receiverEnd sender=$senderEnd got=${got.size()}")
        }
    }

    @Test
    fun wholeFilesOfEveryAwkwardSizeArriveUnchanged() {
        val rnd = Random(4)
        val caps = listOf(
            null,                                                             // streaming, CRC-32
            (Zmodem.CANFDX or Zmodem.CANOVIO).toLong() shl 24,                // streaming, CRC-16
            Zmodem.CANFDX.toLong() shl 24,                                    // cannot receive while storing
            ((Zmodem.CANFDX or Zmodem.CANOVIO).toLong() shl 24) or 1500L,     // names a small buffer
        )
        for (c in caps) for (n in listOf(0, 1, 1023, 1024, 1025, 8191, 8192, 8193, 300_000)) {
            val file = rnd.nextBytes(n)
            val p = Pair2(file, capabilities = c).run()
            assertEquals("done", p.receiverEnd, "size $n")
            assertEquals("done", p.senderEnd, "size $n")
            assertArrayEquals(file, p.got.toByteArray())
            assertEquals("FILE.ZIP", text(p.offered!!.rawName))
            assertEquals(n.toLong(), p.offered!!.size)
            assertEquals(0, p.offered!!.filesAfter)
            assertEquals(1, p.done)
            assertEquals(1, p.sent)
        }
    }

    @Test
    fun aSkippedFileStoresNothingAndTheSenderSaysWhy() {
        val p = Pair2(ByteArray(5000), accept = false).run()
        assertEquals("done", p.receiverEnd)
        assertEquals(TransferFault.REFUSED_BY_BOARD, p.senderEnd)
        assertEquals(0, p.got.size())
    }

    /** rz asks again for every few KB of stale data. One burst of requests gets one answer, once it is over. */
    @Test
    fun aBurstOfGoBackRequestsIsAnsweredOnce() {
        val s = ZmodemSender("a", 100_000, { ByteArrayInputStream(ByteArray(100_000)) }, {}, object : ZmodemSender.Host {
            override fun dropBlocks() {}
            override fun fileDone() {}
            override fun sessionDone() {}
            override fun failed(fault: TransferFault) = throw AssertionError("$fault")
        }, 1L shl 30)
        fun goBack(to: Long, now: Long) = Zmodem.hexHeader(Zmodem.ZRPOS, to).let { s.accept(it, 0, now) }
        s.start((Zmodem.CANFDX or Zmodem.CANOVIO or Zmodem.CANFC32).toLong() shl 24, 0)
        goBack(0, 1)
        assertTrue(s.nextBlock(1) != null && s.nextBlock(1) != null, "the first start does not wait")
        for (t in 100L..1000L step 100) {
            goBack(1024, t)
            assertNull(s.nextBlock(t + 50), "sent into the burst at $t")
        }
        assertNull(s.nextBlock(1000 + ZmodemSender.QUIET_MS - 1))
        assertTrue(s.nextBlock(1000 + ZmodemSender.QUIET_MS) != null)
        // Data went out since: the same position again is a new error.
        goBack(1024, 2000)
        assertNull(s.nextBlock(2000))
        assertTrue(s.nextBlock(2000 + ZmodemSender.QUIET_MS) != null)
    }

    @Test
    fun damageBothWaysIsRepairedOrReportedNeverStored() {
        val file = Random(5).nextBytes(200_000)
        var repaired = 0
        for (seed in 1..60) {
            val rnd = Random(seed)
            fun damage(b: ByteArray, oneIn: Int): ByteArray {
                if (rnd.nextInt(oneIn) != 0 || b.isEmpty()) return b
                val i = rnd.nextInt(b.size)
                return when (rnd.nextInt(3)) {
                    0 -> b.copyOf().also { it[i] = (it[i].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
                    1 -> b.copyOf(i)
                    else -> b.copyOf(i) + rnd.nextBytes(20) + b.copyOfRange(i, b.size)
                }
            }
            val p = Pair2(file, toReceiver = { damage(it, 6) }, toSender = { damage(it, 12) }).run()
            if (p.done == 1) {
                repaired++
                assertArrayEquals(file, p.got.toByteArray(), "seed $seed")
            } else {
                assertTrue(p.receiverEnd is TransferFault, "seed $seed ended without a file and without a fault")
            }
        }
        assertTrue(repaired >= 40, "recovery hardly ever worked: $repaired of 60")
    }

    @Test
    fun sizesThatDoNotAgreeAreFaults() {
        val file = ByteArray(10_000) { it.toByte() }
        assertEquals(TransferFault.SIZE_MISMATCH, Pair2(file, declared = 9_999).run().receiverEnd)
        assertEquals(TransferFault.SIZE_MISMATCH, Pair2(file, declared = 10_001).run().receiverEnd)
        assertEquals("done", Pair2(file, declared = null).run().receiverEnd)
        // Both ends hold their own limit; here the sender's trips first.
        assertEquals(TransferFault.TOO_LARGE, Pair2(file, declared = null, max = 9_000).run().senderEnd)
    }

    // ---- receiver rules ----

    private class Rx(max: Long = 1L shl 30, val failWrites: Boolean = false, escape: Boolean = false) {
        val sent = ByteArrayOutputStream()
        val events = ArrayList<String>()
        val got = ByteArrayOutputStream()
        val r = ZmodemReceiver({ sent.write(it) }, object : ZmodemReceiver.Host {
            override fun offered(file: OfferedFile) { events += "offer ${String(file.rawName, Charsets.ISO_8859_1)} ${file.size} +${file.filesAfter}" }
            override fun write(buf: ByteArray, len: Int) { if (failWrites) throw IOException("full"); got.write(buf, 0, len) }
            override fun fileDone(): Boolean { events += "file"; return true }
            override fun prefixChecked(crc: Long?) { events += "prefix $crc" }
            override fun sessionDone() { events += "done" }
            override fun failed(fault: TransferFault) { events += fault.name }
        }, escape, max).also { it.start(0) }

        fun feed(b: ByteArray, now: Long = 0) = r.accept(b, 0, now)
        fun file(info: String): ByteArray = frame(Zmodem.ZFILE, 0, info.toByteArray(Charsets.ISO_8859_1), Zmodem.END_WAIT)
        fun sentText() = String(sent.toByteArray(), Charsets.ISO_8859_1).also { sent.reset() }
        companion object {
            fun frame(type: Int, arg: Long, data: ByteArray, end: Int): ByteArray = ByteArrayOutputStream().also {
                Zmodem.binHeader(it, type, arg, true)
                Zmodem.subpacket(it, data, data.size, end, true)
            }.toByteArray()
        }
    }

    @Test
    fun nothingIsStoredBeforeTheFileIsAccepted() {
        val x = Rx()
        x.feed(x.file("a.zip\u0000100 0 0 0 1 100\u0000"))
        x.feed(Rx.frame(Zmodem.ZDATA, 0, ByteArray(100), Zmodem.END_FRAME) + Zmodem.hexHeader(Zmodem.ZEOF, 100))
        assertEquals(listOf("offer a.zip 100 +0"), x.events)
        assertEquals(0, x.got.size())
        x.sentText()
        x.r.acceptFile(1)
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZRPOS, 0)), x.sentText())
    }

    @Test
    fun theSenderIsKeptWaitingWhileThePersonChoosesButNotForEver() {
        val x = Rx()
        val offer = x.file("a.zip\u0000100 0 0 0 1 100\u0000")
        x.feed(offer)
        x.sentText()
        x.r.tick(ZmodemReceiver.KEEPALIVE_MS)
        assertTrue(x.sentText().startsWith("**\u0018B01"))
        x.feed(offer, ZmodemReceiver.KEEPALIVE_MS)
        assertEquals(1, x.events.size, "the same offer again is not a new question")
        x.r.tick(ZmodemReceiver.DECIDE_MS)
        assertEquals("NO_ANSWER", x.events.last())
        // Swapping the file under the open dialog is refused.
        val y = Rx()
        y.feed(y.file("a.zip\u0000100\u0000") + y.file("b.exe\u0000999\u0000"))
        assertEquals(listOf("offer a.zip 100 +0", "PROTOCOL"), y.events)
    }

    @Test
    fun aRequestToRunACommandEndsTheSession() {
        val x = Rx()
        x.feed(Rx.frame(Zmodem.ZCOMMAND, 0, ascii("rm -rf /\u0000"), Zmodem.END_WAIT))
        assertEquals(listOf("COMMAND_REFUSED"), x.events)
    }

    @Test
    fun hostileFileInfoIsReadWithoutTrust() {
        fun p(s: String) = ZmodemReceiver.parse(ascii(s))
        assertEquals(null, p("a").size)
        assertEquals(null, p("a\u0000-5 0").size)
        assertEquals(null, p("a\u000099999999999999999999999999").size)
        assertEquals(7L, p("a\u00007").size)
        assertEquals(9_999, p("a\u00007 0 0 0 999999999 1").filesAfter)
        assertEquals(0, p("a\u00007 0 0 0 0 1").filesAfter)
        assertEquals(0, p("").rawName.size)
    }

    @Test
    fun storageFailureAndTooManyBytesStopAtOnce() {
        val x = Rx(failWrites = true)
        x.feed(x.file("a\u0000100\u0000")); x.r.acceptFile(0)
        x.feed(Rx.frame(Zmodem.ZDATA, 0, ByteArray(10), Zmodem.END_MORE))
        assertEquals("STORAGE", x.events.last())
        val y = Rx(max = 50)
        y.feed(y.file("a\u0000")); y.r.acceptFile(0)
        y.feed(Rx.frame(Zmodem.ZDATA, 0, ByteArray(51), Zmodem.END_MORE))
        assertEquals("TOO_LARGE", y.events.last())
        assertEquals(0, y.got.size())
    }

    @Test
    fun aFloodOfTinyAcknowledgedPiecesCostsOneReplyPerRead() {
        val x = Rx()
        x.feed(x.file("a\u0000")); x.r.acceptFile(0)
        x.sentText()
        val b = ByteArrayOutputStream()
        Zmodem.binHeader(b, Zmodem.ZDATA, 0, true)
        repeat(500) { Zmodem.subpacket(b, byteArrayOf(65), 1, Zmodem.END_ACK, true) }
        x.feed(b.toByteArray())
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZACK, 500)), x.sentText())
    }

    @Test
    fun emptyPiecesDoNotKeepAStalledTransferAlive() {
        val x = Rx()
        x.feed(x.file("a\u0000100\u0000")); x.r.acceptFile(0)
        val empty = Rx.frame(Zmodem.ZDATA, 0, ByteArray(0), Zmodem.END_FRAME)
        var now = 0L
        while (x.events.last() != "NO_ANSWER" && now < 600_000) { now += 1000; x.feed(empty, now); x.r.tick(now) }
        assertEquals("NO_ANSWER", x.events.last())
    }

    @Test
    fun escapedControlsAreRequestedOnlyWhenAsked() {
        assertTrue(Rx(escape = false).sentText().startsWith("**\u0018B0100000023"))
        assertTrue(Rx(escape = true).sentText().startsWith("**\u0018B0100000063"))
    }

    // ---- hostile input ----

    @Test
    fun fuzzedStreamsEndInABoundedWay() {
        val good = ByteArrayOutputStream()
        val file = Random(8).nextBytes(20_000)
        good.write(Rx().file("a.zip\u000020000 0 0 0 1 20000\u0000"))
        Zmodem.binHeader(good, Zmodem.ZDATA, 0, true)
        for (i in 0 until 20) Zmodem.subpacket(good, file.copyOfRange(i * 1000, (i + 1) * 1000), 1000, if (i == 19) Zmodem.END_FRAME else Zmodem.END_MORE, true)
        good.write(Zmodem.hexHeader(Zmodem.ZEOF, 20_000))
        val whole = good.toByteArray()
        val began = System.nanoTime()
        for (seed in 1..400) {
            val rnd = Random(seed)
            var b = whole.copyOf()
            repeat(rnd.nextInt(6)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }
            if (rnd.nextBoolean()) b = b.copyOf(rnd.nextInt(b.size))
            val x = Rx()
            var i = 0
            while (i < b.size) {
                val n = minOf(b.size - i, 1 + rnd.nextInt(700))
                x.feed(b.copyOfRange(i, i + n), i.toLong())
                x.r.acceptFile(i.toLong())
                i += n
            }
            val stored = x.got.toByteArray()
            assertArrayEquals(file.copyOf(stored.size), stored, "seed $seed stored bytes the board never sent whole")
            if ("file" in x.events) assertEquals(20_000, stored.size)
            // Then silence: the engine must give up by itself.
            var now = 100_000L
            while (!x.r.over && now < 1_000_000) { now += 1000; x.r.tick(now) }
            assertTrue(x.r.over, "seed $seed never ended")
        }
        for (seed in 1..200) {
            val rnd = Random(seed)
            val x = Rx()
            val s = ZmodemSender("a", 10, { ByteArrayInputStream(ByteArray(10)) }, {}, object : ZmodemSender.Host {
                override fun dropBlocks() {}
                override fun fileDone() {}
                override fun sessionDone() {}
                override fun failed(fault: TransferFault) {}
            }, 1000)
            s.start(0, 0)
            val junk = ByteArrayOutputStream()
            repeat(200) {
                when (rnd.nextInt(3)) {
                    0 -> junk.write(rnd.nextBytes(30))
                    1 -> junk.write(Zmodem.hexHeader(rnd.nextInt(20), rnd.nextLong(0, 1L shl 32)))
                    else -> junk.write(Rx.frame(rnd.nextInt(20), rnd.nextLong(0, 100), rnd.nextBytes(rnd.nextInt(50)), 0x68 + rnd.nextInt(4)))
                }
            }
            x.feed(junk.toByteArray())
            s.accept(junk.toByteArray(), 0, 0)
            repeat(50) { s.nextBlock(it.toLong()) }
        }
        val seconds = (System.nanoTime() - began) / 1e9
        assertTrue(seconds < 60, "took $seconds s")
    }

    @Test
    fun aSenderAskedForAnImpossiblePositionStops() {
        val p = Pair2(ByteArray(100))
        assertFalse(p.sender.over)
        p.sender.accept(Zmodem.hexHeader(Zmodem.ZRPOS, 101), 0, 0)
        assertEquals(TransferFault.PROTOCOL, p.senderEnd)
    }

    /** Found against rz: it asked twice for the same place, went on, and then asked for a later one. */
    @Test
    fun aLateRepeatedPositionDoesNotEndTheUpload() {
        val p = Pair2(ByteArray(100_000))
        fun ask(at: Long) = p.sender.accept(Zmodem.hexHeader(Zmodem.ZRPOS, at), 0, 0)
        ask(0)
        repeat(5) { p.sender.nextBlock(0) }
        ask(8192)
        repeat(3) { p.sender.nextBlock(0) }
        ask(8192)
        ask(4 * 8192L)
        assertEquals(null, p.senderEnd)
        ask(5 * 8192L + 1)
        assertEquals(TransferFault.PROTOCOL, p.senderEnd)
    }

    @Test
    fun aBurstOfTheSameRequestIsOneError() {
        val p = Pair2(ByteArray(100_000))
        repeat(200) { p.sender.accept(Zmodem.hexHeader(Zmodem.ZRPOS, 0), 0, 0) }
        assertEquals(null, p.senderEnd)
        // With data in between each one is a real failure, and those are counted.
        repeat(ZmodemSender.MAX_ERRORS + 1) {
            val t = it * ZmodemSender.QUIET_MS
            assertTrue(p.sender.nextBlock(t) != null || p.senderEnd != null)
            p.sender.accept(Zmodem.hexHeader(Zmodem.ZRPOS, 0), 0, t)
        }
        assertEquals(TransferFault.TOO_MANY_ERRORS, p.senderEnd)
    }

    @Test
    fun aFileQuestionedByCrcIsAnswered() {
        val out = ByteArrayOutputStream()
        val s = ZmodemSender("a", 9, { ByteArrayInputStream(ascii("123456789")) }, { out.write(it) }, object : ZmodemSender.Host {
            override fun dropBlocks() {}
            override fun fileDone() {}
            override fun sessionDone() {}
            override fun failed(fault: TransferFault) {}
        }, 1000)
        s.start(0, 0)
        out.reset()
        s.accept(Zmodem.hexHeader(Zmodem.ZCRC, 0), 0, 0)
        assertEquals(null, s.nextBlock(0))
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZCRC, 0xcbf43926L)), text(out.toByteArray()))
    }

    // ---- several files, and going on with a broken one ----

    private class Batch(files: List<UploadFile>, val wire: ByteArrayOutputStream = ByteArrayOutputStream()) : ZmodemSender.Host {
        val events = ArrayList<String>()
        val s = ZmodemSender(files, { wire.write(it) }, this, 1L shl 30)
        override fun fileStarted(index: Int) { events += "start $index" }
        override fun dropBlocks() {}
        override fun fileDone() { events += "done" }
        override fun fileSkipped() { events += "skip" }
        override fun sessionDone() { events += "end" }
        override fun failed(fault: TransferFault) { events += fault.name }
        fun say(type: Int, arg: Long = 0) = s.accept(Zmodem.hexHeader(type, arg), 0, 0)
    }

    private fun file(name: String, n: Int) = UploadFile(name, n.toLong()) { ByteArrayInputStream(ByteArray(n)) }

    @Test
    fun aBatchGoesInOneSessionAndARefusedFileDoesNotEndIt() {
        val b = Batch(listOf(file("A", 10), file("B", 20), file("C", 30)))
        b.s.start(0, 0)
        assertTrue("10 0 0 0 3 60" in text(b.wire.toByteArray()))
        b.say(Zmodem.ZRPOS)
        b.s.nextBlock(0)
        b.wire.reset()
        b.say(Zmodem.ZRINIT)
        assertTrue("20 0 0 0 2 50" in text(b.wire.toByteArray()))
        b.say(Zmodem.ZSKIP)
        b.say(Zmodem.ZRPOS)
        assertEquals(0, b.s.confirmed)
        b.s.nextBlock(0)
        b.wire.reset()
        b.say(Zmodem.ZRINIT)
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZFIN)), text(b.wire.toByteArray()))
        b.say(Zmodem.ZFIN)
        assertEquals(listOf("start 0", "done", "start 1", "skip", "start 2", "done", "end"), b.events)
        // Nothing taken at all is still a refusal.
        val none = Batch(listOf(file("A", 1), file("B", 1)))
        none.s.start(0, 0)
        none.say(Zmodem.ZSKIP); none.say(Zmodem.ZSKIP); none.say(Zmodem.ZFIN)
        assertEquals("REFUSED_BY_BOARD", none.events.last())
    }

    @Test
    fun anUploadStartsWhereTheBoardAsks() {
        val bytes = Random(1).nextBytes(20_000)
        val b = Batch(listOf(UploadFile("A", 20_000) { ByteArrayInputStream(bytes) }))
        b.s.start((Zmodem.CANFDX or Zmodem.CANOVIO or Zmodem.CANFC32).toLong() shl 24, 0)
        b.say(Zmodem.ZRPOS, 15_000)
        assertEquals(15_000, b.s.startedAt)
        assertEquals(15_000, b.s.confirmed)
        val x = Rx()
        x.feed(x.file("A\u000020000\u0000")); x.r.checkPrefix(15_000, 0); x.r.resumeAt(15_000, 0)
        x.feed(b.s.nextBlock(0)!!)
        assertArrayEquals(bytes.copyOfRange(15_000, 20_000), x.got.toByteArray())
        assertEquals("file", x.events.last())
    }

    @Test
    fun aPrefixIsCheckedBeforeAnythingIsAskedFor() {
        val offer = "a.zip\u0000100 0 0 0 1 100\u0000"
        val x = Rx()
        x.feed(x.file(offer)); x.sentText()
        x.r.checkPrefix(40, 0)
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZCRC, 40)), x.sentText())
        // Data that nobody asked for yet goes nowhere.
        x.feed(Rx.frame(Zmodem.ZDATA, 0, ByteArray(10), Zmodem.END_FRAME))
        assertEquals(0, x.got.size())
        x.feed(Zmodem.hexHeader(Zmodem.ZCRC, 0xfedcba98L))
        assertEquals("prefix ${0xfedcba98L}", x.events.last())
        x.r.resumeAt(40, 0)
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZRPOS, 40)), x.sentText())
        x.feed(Rx.frame(Zmodem.ZDATA, 40, ByteArray(60), Zmodem.END_FRAME) + Zmodem.hexHeader(Zmodem.ZEOF, 100))
        assertEquals("file", x.events.last())
        assertEquals(60, x.got.size())
    }

    @Test
    fun aSenderThatCannotCheckIsAskedAFewTimesOnly() {
        val offer = "a.zip\u0000100 0 0 0 1 100\u0000"
        // One stays silent, one offers the file again each time.
        val silent = Rx()
        silent.feed(silent.file(offer)); silent.r.checkPrefix(40, 0)
        for (t in 1..ZmodemReceiver.CHECK_TRIES) silent.r.tick(t * ZmodemReceiver.RETRY_MS)
        assertEquals("prefix null", silent.events.last())
        val again = Rx()
        again.feed(again.file(offer)); again.r.checkPrefix(40, 0)
        repeat(ZmodemReceiver.CHECK_TRIES) { again.feed(again.file(offer)) }
        assertEquals("prefix null", again.events.last())
        again.r.resumeAt(0, 0)
        again.feed(Rx.frame(Zmodem.ZDATA, 0, ByteArray(100), Zmodem.END_FRAME) + Zmodem.hexHeader(Zmodem.ZEOF, 100))
        assertEquals("file", again.events.last())
    }
}
