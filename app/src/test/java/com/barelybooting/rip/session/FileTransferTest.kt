package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.protocol.Wire
import com.barelybooting.rip.protocol.Zmodem
import com.barelybooting.rip.protocol.ZmodemSender
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

internal class MemorySink(override val free: Long? = null, val broken: Boolean = false, val removable: Boolean = true) : TransferSink {
    val bytes = ByteArrayOutputStream()
    var opened = false
    var committed = false
    var discarded = false
    override fun open() { if (broken) throw IOException("no"); opened = true; bytes.reset() }
    override fun write(buf: ByteArray, len: Int) = bytes.write(buf, 0, len)
    override fun commit() { committed = true }
    override fun discard(): Boolean { discarded = true; return removable }
}

internal class MemorySource(val bytes: ByteArray, override val name: String = "up.zip") : TransferSource {
    override val size = bytes.size.toLong()
    override fun open(): InputStream = ByteArrayInputStream(bytes)
}

/** The session's transfer rules (#9): consent, what reaches the terminal, and how every ending settles. */
class FileTransferTest {

    private class Rig(clean: Boolean = true, partials: Partials? = null) {
        var now = 1_000L
        val sent = ByteArrayOutputStream()
        val terminal = ByteArrayOutputStream()
        val states = ArrayList<TransferState?>()
        val state get() = states.lastOrNull()
        val t = FileTransfer({ sent.write(it) }, {}, { terminal.write(it) }, { clean }, { states += it }, { now }, partials = partials)
        fun feed(s: String) = t.receive(s.toByteArray(Charsets.ISO_8859_1))
        fun shown() = String(terminal.toByteArray(), Charsets.ISO_8859_1).also { terminal.reset() }
        fun wire() = String(sent.toByteArray(), Charsets.ISO_8859_1).also { sent.reset() }
        fun pass(ms: Long) { now += ms; t.tick() }
    }

    private val zrqinit = String(Zmodem.hexHeader(Zmodem.ZRQINIT), Charsets.ISO_8859_1)
    private val zrinit = String(Zmodem.hexHeader(Zmodem.ZRINIT, 0x23L shl 24), Charsets.ISO_8859_1)
    private val zfin = String(Zmodem.hexHeader(Zmodem.ZFIN), Charsets.ISO_8859_1)
    private val cancel = String(Zmodem.CANCEL, Charsets.ISO_8859_1)

    private fun zfile(name: String, size: Int, left: Int = 1): ByteArray = ByteArrayOutputStream().also {
        val info = "$name\u0000$size 0 0 0 $left $size\u0000".toByteArray(Charsets.ISO_8859_1)
        Zmodem.binHeader(it, Zmodem.ZFILE, 0, true)
        Zmodem.subpacket(it, info, info.size, Zmodem.END_WAIT, true)
    }.toByteArray()

    private fun zdata(at: Long, b: ByteArray, end: Int = Zmodem.END_FRAME): ByteArray = ByteArrayOutputStream().also {
        Zmodem.binHeader(it, Zmodem.ZDATA, at, true)
        Zmodem.subpacket(it, b, b.size, end, true)
    }.toByteArray()

    private fun receiving(sink: MemorySink, size: Int = 100): Rig = Rig().also {
        it.feed(zrqinit)
        it.t.acceptDownload()
        it.t.receive(zfile("a.zip", size))
        assertTrue(it.t.saveTo(sink))
        it.wire(); it.shown()
    }

    @Test
    fun nothingIsAnsweredUntilThePersonAgrees() {
        val r = Rig()
        r.feed("rz\r$zrqinit")
        assertEquals(TransferState.Offer(upload = false), r.state)
        r.feed("still a terminal")
        assertEquals("rz\rstill a terminal", r.shown())
        assertEquals("", r.wire())
        assertFalse(r.state!!.busy)
        assertFalse(r.t.active)
        // The repeated header is the same offer, not a second dialog.
        r.feed(zrqinit)
        assertEquals(1, r.states.size)
        // Nor can any other step be taken from here.
        assertFalse(r.t.saveTo(MemorySink()))
        assertFalse(r.t.upload(MemorySource(ByteArray(1))))
        assertEquals("", r.wire())
        r.t.acceptDownload()
        assertTrue(r.wire().startsWith("**\u0018B01"))
        assertTrue(r.state!!.busy)
    }

    @Test
    fun aDownloadIsStoredAndTheTerminalResumesOnTheNextByte() {
        val file = Random(1).nextBytes(3000)
        val sink = MemorySink(free = 3000)
        val r = Rig()
        r.feed("Sending\r\n$zrqinit")
        r.t.acceptDownload()
        r.t.receive(zfile("../../etc/evil\u202e.zip", 3000))
        assertEquals("evil_.zip", (r.state as TransferState.File).name)
        r.t.saveTo(sink)
        r.t.receive(zdata(0, file) + Zmodem.hexHeader(Zmodem.ZEOF, 3000))
        assertTrue(sink.committed)
        r.feed(zfin)
        r.feed("OO\r\nMenu: ")
        assertEquals(TransferState.Ended(false, "evil_.zip", 1, null, TransferState.Partial.NONE), r.state)
        assertEquals("Sending\r\n\r\nMenu: ", r.shown())
        assertFalse(r.t.active)
        assertArrayEquals(file, sink.bytes.toByteArray())
        assertFalse(sink.discarded)
    }

    @Test
    fun aBatchAsksForEachFile() {
        val r = Rig()
        r.feed(zrqinit)
        r.t.acceptDownload()
        r.t.receive(zfile("one", 1, left = 2))
        assertEquals(1, (r.state as TransferState.File).filesAfter)
        val one = MemorySink()
        r.t.saveTo(one)
        r.t.receive(zdata(0, byteArrayOf(1)) + Zmodem.hexHeader(Zmodem.ZEOF, 1))
        r.t.receive(zfile("two", 1))
        assertEquals("two", (r.state as TransferState.File).name)
        r.wire()
        r.t.skipFile()
        assertTrue(r.wire().startsWith("**\u0018B05"))
        r.feed(zfin + "OO")
        assertEquals(1, (r.state as TransferState.Ended).files)
        assertTrue(one.committed)
    }

    @Test
    fun refusingSendsACancelAndDoesNotNag() {
        val r = Rig()
        r.feed(zrqinit)
        r.t.refuse()
        assertEquals(cancel, r.wire())
        assertNull(r.state)
        r.feed("$zrqinit${cancel}Aborted\u0008\r\n")
        assertNull(r.state, "the board's leftover header must not bring the dialog back")
        assertEquals("Aborted\u0008\r\n", r.shown())
        r.now += FileTransfer.QUIET_MS
        r.feed(zrqinit)
        assertEquals(TransferState.Offer(false), r.state)
    }

    @Test
    fun anOfferTheBoardWithdrawsGoesAway() {
        val r = Rig()
        r.feed(zrinit)
        assertEquals(TransferState.Offer(true), r.state)
        r.feed("${cancel}Timed out\r\n")
        assertNull(r.state)
        assertEquals("Timed out\r\n", r.shown())
        assertFalse(r.t.upload(MemorySource(ByteArray(1))))
    }

    @Test
    fun cancelRemovesThePartialFileAndThrowsAwayWhatIsStillComing() {
        val sink = MemorySink()
        val r = receiving(sink)
        r.t.receive(zdata(0, ByteArray(50), Zmodem.END_MORE))
        r.t.cancel()
        assertEquals(cancel, r.wire())
        assertTrue(sink.discarded)
        assertEquals(TransferState.Stopping, r.state)
        r.t.receive(Random(3).nextBytes(5000).filter { it.toInt() != 24 }.toByteArray())
        assertEquals("", r.shown())
        r.feed("${cancel}Transfer aborted.\r\nMenu: ")
        assertEquals("Transfer aborted.\r\nMenu: ", r.shown())
        assertEquals(TransferState.Ended(false, "a.zip", 0, TransferFault.CANCELLED_HERE, TransferState.Partial.REMOVED), r.state)
        assertFalse(r.t.active)
    }

    @Test
    fun aBoardThatDoesNotCancelBackStillGetsItsMenuOnScreen() {
        val r = receiving(MemorySink(removable = false))
        r.t.cancel()
        r.t.receive(byteArrayOf(1, 2, -1) + "\r\nMain menu: ".toByteArray())
        assertEquals("", r.shown())
        r.pass(FileTransfer.DRAIN_QUIET_MS)
        assertEquals("\r\nMain menu: ", r.shown())
        assertEquals(TransferState.Partial.LEFT_BEHIND, (r.state as TransferState.Ended).partial)
    }

    @Test
    fun aBoardThatNeverStopsCannotHoldTheTerminal() {
        val r = receiving(MemorySink())
        r.t.cancel()
        var ms = 0L
        while (r.t.active && ms < 120_000) { r.t.receive(byteArrayOf(-1)); r.pass(500); ms += 500 }
        assertFalse(r.t.active)
        assertTrue(ms <= FileTransfer.DRAIN_MAX_MS + 1000)
    }

    @Test
    fun everyWayABoardCanStopShortIsPartialAndRemoved() {
        val endings = mapOf<TransferFault, (Rig) -> Unit>(
            TransferFault.CANCELLED_BY_BOARD to { it.feed(cancel + "Menu") },
            TransferFault.ENDED_EARLY to { it.feed(zfin) },
            TransferFault.CONNECTION_LOST to { it.t.connectionEnded() },
            TransferFault.NO_ANSWER to { r -> repeat(80) { r.pass(1000) } },
            TransferFault.SIZE_MISMATCH to { it.t.receive(Zmodem.hexHeader(Zmodem.ZEOF, 50)) },
        )
        for ((fault, act) in endings) {
            val sink = MemorySink()
            val r = receiving(sink)
            r.t.receive(zdata(0, ByteArray(50)))
            act(r)
            repeat(3) { r.pass(1000) }
            val e = r.state as TransferState.Ended
            assertEquals(fault, e.fault)
            assertEquals(TransferState.Partial.REMOVED, e.partial)
            assertTrue(sink.discarded && !sink.committed, "$fault")
            assertFalse(r.t.active)
            r.shown()
            r.feed("Hello")
            assertEquals("Hello", r.shown(), "$fault")
        }
    }

    @Test
    fun aPlaceWithoutRoomOrAccessIsRefusedBeforeAnyData() {
        val r = Rig()
        r.feed(zrqinit)
        r.t.acceptDownload()
        r.t.receive(zfile("a", 1000))
        r.wire()
        val small = MemorySink(free = 999)
        assertFalse(r.t.saveTo(small))
        assertFalse(small.opened, "a document must not be emptied for a file that cannot fit")
        assertEquals(TransferNotice.NO_SPACE, (r.state as TransferState.File).notice)
        assertFalse(r.t.saveTo(MemorySink(broken = true)))
        assertEquals(TransferNotice.CANNOT_OPEN, (r.state as TransferState.File).notice)
        assertEquals("", r.wire())
        assertTrue(r.t.saveTo(MemorySink(free = 1000)))
    }

    @Test
    fun aFileOverTheLimitCannotBeAccepted() {
        val r = Rig()
        r.feed(zrqinit)
        r.t.acceptDownload()
        r.t.receive(ByteArrayOutputStream().also {
            val info = "big\u0000${FileTransfer.MAX_FILE + 1}\u0000".toByteArray()
            Zmodem.binHeader(it, Zmodem.ZFILE, 0, true)
            Zmodem.subpacket(it, info, info.size, Zmodem.END_WAIT, true)
        }.toByteArray())
        assertTrue((r.state as TransferState.File).tooLarge)
        assertFalse(r.t.saveTo(MemorySink()))
    }

    @Test
    fun truncationAtEveryPointIsNeverASavedFile() {
        val file = Random(6).nextBytes(600)
        val stream = zfile("a", 600) + zdata(0, file) + Zmodem.hexHeader(Zmodem.ZEOF, 600)
        val eofEnds = stream.size - 3 // the header is complete before its CR LF XON
        for (cut in 0 until stream.size) {
            val r = Rig()
            val sink = MemorySink()
            r.feed(zrqinit)
            r.t.acceptDownload()
            for (b in stream.copyOf(cut)) {
                r.t.receive(byteArrayOf(b))
                if (r.t.wantsSink) r.t.saveTo(sink)
            }
            r.t.connectionEnded()
            assertEquals(cut >= eofEnds, sink.committed, "cut $cut")
            if (sink.opened && !sink.committed) assertTrue(sink.discarded, "cut $cut")
        }
    }

    // ---- both directions through real Telnet framing ----

    /** How the far side treats CR and NUL. */
    private enum class Far { RFC, NAIVE }

    /**
     * A Telnet board that never negotiates binary. RFC: adds NUL after a bare CR and removes it. NAIVE: does neither,
     * which RFC 854 does not allow but boards do; RIPley's side still removes a NUL after CR.
     */
    private fun farEncode(b: ByteArray, far: Far) = ByteArrayOutputStream().also { o ->
        for (i in b.indices) {
            o.write(b[i].toInt())
            if (b[i].toInt() == -1) o.write(255)
            if (far == Far.RFC && b[i].toInt() == 13 && b.getOrNull(i + 1)?.toInt() != 10) o.write(0)
        }
    }.toByteArray()

    private fun farDecode(b: ByteArray, far: Far) = ByteArrayOutputStream().also { o ->
        var i = 0
        while (i < b.size) {
            o.write(b[i].toInt())
            if (b[i].toInt() == -1 && b.getOrNull(i + 1)?.toInt() == -1) i++
            if (far == Far.RFC && b[i].toInt() == 13 && b.getOrNull(i + 1)?.toInt() == 0) i++
            i++
        }
    }.toByteArray()

    /** Bytes chosen to hurt: CR NUL pairs, 0xff, CAN, flow control, then noise. */
    private fun nasty(): ByteArray {
        val rnd = Random(11)
        return ByteArray(150_000) { if (it < 100_000) byteArrayOf(13, 0, -1, 24, 17, 19, 10, 0x7f)[rnd.nextInt(8)] else rnd.nextInt().toByte() }
    }

    @Test
    fun uploadSurvivesATelnetBoardThatNeverAgreesToBinary() {
        val file = nasty()
        for (far in Far.entries) {
            val out = ByteArrayOutputStream()
            var now = 0L
            var state: TransferState? = null
            lateinit var up: FileTransfer
            val wire = Wire(out) { up.receive(byteArrayOf(it.toByte())) }
            up = FileTransfer(wire::send, {}, {}, { wire.receivesBinary }, { state = it }, { now })
            // The board's end is a second RIPley receiving, reached through the far side's framing.
            val sink = MemorySink()
            val back = ByteArrayOutputStream()
            val board = FileTransfer({ back.write(it) }, {}, {}, { true }, {}, { now })
            board.receive(Zmodem.hexHeader(Zmodem.ZRQINIT))
            board.acceptDownload()
            var i = 0
            while (state !is TransferState.Ended && i++ < 20_000) {
                val b = back.toByteArray(); back.reset()
                for (x in farEncode(b, far)) wire.accept(x.toInt())
                if (state is TransferState.Offer) up.upload(MemorySource(file))
                up.nextBlock()?.let(wire::send)
                val a = out.toByteArray(); out.reset()
                assertFalse(a.any { it.toInt() == -1 }, "a file must put no 0xff on the line")
                board.receive(farDecode(a, far))
                if (board.wantsSink) board.saveTo(sink)
                now++
            }
            assertEquals(null, (state as TransferState.Ended).fault, "$far")
            assertArrayEquals(file, sink.bytes.toByteArray(), "$far")
        }
    }

    @Test
    fun downloadOverTelnetWithoutBinaryAsksForEscapedControls() {
        val out = ByteArrayOutputStream()
        val wire = Wire(out) {}
        val t = FileTransfer(wire::send, {}, {}, { wire.receivesBinary }, {}, { 0L })
        t.receive(Zmodem.hexHeader(Zmodem.ZRQINIT))
        t.acceptDownload()
        assertTrue(String(out.toByteArray(), Charsets.ISO_8859_1).startsWith("**\u0018B0100000063"))
        // After the board agrees to binary (IAC WILL BINARY) it is no longer needed.
        for (b in intArrayOf(255, 251, 0)) wire.accept(b)
        assertTrue(wire.receivesBinary)
        for (b in intArrayOf(255, 252, 0)) wire.accept(b)
        assertFalse(wire.receivesBinary)
    }

    @Test
    fun anUploadReportsConfirmedBytesAndItsWindowIsBounded() {
        val r = Rig()
        r.feed(zrinit)
        r.t.upload(MemorySource(ByteArray(2_000_000)))
        assertNull(r.t.nextBlock(), "no data before the board asks for it")
        r.t.receive(Zmodem.hexHeader(Zmodem.ZRPOS, 0))
        var blocks = 0
        while (r.t.nextBlock() != null) blocks++
        assertEquals((ZmodemSender.WINDOW / ZmodemSender.BLOCK).toInt(), blocks)
        r.now += 1000
        r.t.receive(Zmodem.hexHeader(Zmodem.ZACK, ZmodemSender.BLOCK.toLong()))
        assertEquals(ZmodemSender.BLOCK.toLong(), (r.state as TransferState.Running).done)
        assertTrue(r.t.nextBlock() != null)
        assertNull(r.t.nextBlock())
    }

    @Test
    fun namesAreOnlyEverACleanSuggestion() {
        val cases = mapOf(
            "FILE.ZIP" to "FILE.ZIP", "/etc/passwd" to "passwd", "..\\..\\x.exe" to "x.exe", "C:evil.bat" to "evil.bat",
            "" to TransferName.FALLBACK, ".." to TransferName.FALLBACK, "a/" to TransferName.FALLBACK, "***" to TransferName.FALLBACK,
            ".hidden" to "hidden", "a\u0000b\nc" to "a_b_c", "caf\u00e9.txt" to "caf_.txt", "trail. . " to "trail", "-rf" to "rf",
        )
        for ((raw, want) in cases) assertEquals(want, TransferName.clean(raw))
        val long = TransferName.clean("x".repeat(500) + ".tar")
        assertEquals(TransferName.MAX, long.length)
        assertTrue(long.endsWith(".tar"))
        val rnd = Random(2)
        repeat(5000) {
            val n = TransferName.clean(rnd.nextBytes(rnd.nextInt(100)))
            assertTrue(n.length in 1..TransferName.MAX && n.none { it in "/\\:\"<>|*?" || it.code !in 0x20..0x7e } && !n.startsWith("."), n)
        }
    }

    // ---- several files ----

    private class MemoryFolder(val broken: Boolean = false) : TransferFolder {
        val made = LinkedHashMap<String, MemorySink>()
        override fun create(name: String): TransferSink {
            if (broken) throw IOException("no")
            return MemorySink().also { made["${made.size} $name"] = it }
        }
    }

    private fun Rig.file(name: String, b: ByteArray, left: Int = 1) {
        t.receive(zfile(name, b.size, left))
        if (t.wantsSink) return
        t.receive(zdata(0, b) + Zmodem.hexHeader(Zmodem.ZEOF, b.size.toLong()))
    }

    @Test
    fun oneFolderAnswersForAsManyFilesAsTheBoardAnnouncedAndNoMore() {
        val r = Rig()
        val folder = MemoryFolder()
        r.feed(zrqinit)
        r.t.acceptDownload()
        r.t.receive(zfile("../a", 5, left = 3))
        assertTrue(r.t.saveAllIn(folder))
        assertEquals(TransferState.Batch(1, 3, 0, 5), (r.state as TransferState.Running).batch)
        r.t.receive(zdata(0, ByteArray(5)) + Zmodem.hexHeader(Zmodem.ZEOF, 5))
        r.file("b", ByteArray(6), left = 2)
        r.file("c", ByteArray(7))
        assertEquals(listOf("0 a", "1 b", "2 c"), folder.made.keys.toList())
        assertEquals(listOf(5, 6, 7), folder.made.values.map { it.bytes.size() })
        assertTrue(folder.made.values.all { it.committed })
        // A fourth was not part of the question.
        r.t.receive(zfile("d", 5))
        assertEquals("d", (r.state as TransferState.File).name)
        assertEquals(3, folder.made.size)
        r.t.skipFile()
        r.feed(zfin + "OO")
        assertEquals(3, (r.state as TransferState.Ended).files)
    }

    @Test
    fun oneFolderAnswersForNoMoreThanTheLimitAndAsksWhenItCannotBeUsed() {
        val now = 1_000L
        val states = ArrayList<TransferState?>()
        val t = FileTransfer({}, {}, {}, { true }, { states += it }, { now }, maxSize = 10)
        t.receive(zrqinit.toByteArray(Charsets.ISO_8859_1))
        t.acceptDownload()
        t.receive(zfile("a", 8, left = 3))
        val folder = MemoryFolder()
        assertTrue(t.saveAllIn(folder))
        t.receive(zdata(0, ByteArray(8)) + Zmodem.hexHeader(Zmodem.ZEOF, 8))
        t.receive(zfile("b", 3, left = 2))
        assertEquals("b", (states.last() as TransferState.File).name, "8 and 3 are more than 10")
        assertFalse(t.saveAllIn(MemoryFolder(broken = true)))
        assertEquals(TransferNotice.CANNOT_OPEN, (states.last() as TransferState.File).notice)
        assertTrue(t.saveTo(MemorySink()))
    }

    @Test
    fun anUploadBatchCountsFilesAndBytesAndNamesEachOnce() {
        val r = Rig()
        r.feed(zrinit)
        assertTrue(r.t.upload(listOf(MemorySource(ByteArray(10), "caf\u00e9.txt"), MemorySource(ByteArray(20), "caf\u00e8.TXT"))))
        assertEquals(TransferState.Batch(1, 2, 0, 30), (r.state as TransferState.Running).batch)
        r.t.receive(Zmodem.hexHeader(Zmodem.ZRPOS, 0)); r.t.nextBlock()
        r.wire()
        r.t.receive(Zmodem.hexHeader(Zmodem.ZRINIT, 0x23L shl 24))
        val run = r.state as TransferState.Running
        assertEquals("caf_-2.TXT", run.name)
        assertEquals(TransferState.Batch(2, 2, 10, 30), run.batch)
        r.t.receive(Zmodem.hexHeader(Zmodem.ZSKIP) + Zmodem.hexHeader(Zmodem.ZFIN))
        val e = r.state as TransferState.Ended
        assertEquals(1, e.files); assertEquals(1, e.skipped); assertNull(e.fault)
        // One file over the limit stops the batch before anything is sent.
        val big = object : TransferSource {
            override val name = "big"
            override val size = FileTransfer.MAX_FILE + 1
            override fun open(): InputStream = throw IOException()
        }
        val q = Rig()
        q.feed(zrinit)
        q.t.upload(listOf(MemorySource(ByteArray(1)), big))
        assertEquals(cancel, q.wire())
        q.pass(5000)
        assertEquals(TransferFault.TOO_LARGE, (q.state as TransferState.Ended).fault)
        assertEquals("big", (q.state as TransferState.Ended).name)
    }

    // ---- going on with a broken download ----

    /** Kept parts in memory; files and folders are PartialFilesTest's subject. */
    private class MemoryPartials : Partials {
        class One(var bytes: ByteArray, var kept: Boolean) : Partial {
            var gone = false
            override val length get() = bytes.size.toLong()
            override fun input(): InputStream = ByteArrayInputStream(bytes)
            override fun write(buf: ByteArray, len: Int) { bytes += buf.copyOf(len) }
            override fun truncate(length: Long) { bytes = bytes.copyOf(length.toInt()) }
            override fun keep(): Boolean { kept = true; return true }
            override fun delete() { gone = true }
            override fun abandon() { if (!kept) gone = true }
        }
        var one: One? = null
        override fun find(key: PartialKey) = one?.takeIf { it.kept && !it.gone }?.length
        override fun start(key: PartialKey) = One(ByteArray(0), false).also { one?.gone = true; one = it }
        override fun resume(key: PartialKey) = one?.takeIf { it.kept && !it.gone }
    }

    private val whole = Random(21).nextBytes(5000)

    private fun rigWith(p: Partials): Rig = Rig(partials = p).also {
        it.feed(zrqinit)
        it.t.acceptDownload()
        it.t.receive(zfile("a.zip", whole.size))
    }

    private fun broken(p: MemoryPartials, keep: Boolean = true) {
        val sink = MemorySink()
        val r = rigWith(p)
        r.t.saveTo(sink)
        r.t.receive(zdata(0, whole.copyOf(3000), Zmodem.END_MORE))
        r.t.connectionEnded()
        val e = r.state as TransferState.Ended
        assertEquals(3000L, e.keep)
        assertEquals(TransferState.Partial.REMOVED, e.partial)
        assertTrue(sink.discarded)
        if (keep) r.t.keepPartial() else r.t.deletePartial()
        assertNull(r.state)
        assertEquals(keep, p.find(PartialKey(ByteArray(0), 0, "")) != null)
    }

    private fun crc(n: Int) = java.util.zip.CRC32().apply { update(whole, 0, n) }.value

    private fun zcrc(value: Long) = Zmodem.hexHeader(Zmodem.ZCRC, value)
    private fun text(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    @Test
    fun aKeptPartIsConfirmedByTheBoardAndThenGoneOnFrom() {
        // The second answer leaves out the last byte, as the first sz did: then that byte is fetched again.
        for ((answer, from) in listOf(3000 to 3000, 2999 to 2999)) {
            val p = MemoryPartials()
            broken(p)
            val r = rigWith(p)
            assertEquals(3000L, (r.state as TransferState.File).keptBytes)
            r.wire()
            val sink = MemorySink()
            assertTrue(r.t.saveTo(sink, resume = true))
            assertEquals("", r.wire())
            r.t.tick()
            assertEquals(text(Zmodem.hexHeader(Zmodem.ZCRC, 3000)), r.wire())
            assertEquals(TransferNote.CHECKING, (r.state as TransferState.Running).note)
            r.t.receive(zcrc(crc(answer)))
            assertEquals(text(Zmodem.hexHeader(Zmodem.ZRPOS, from.toLong())), r.wire())
            assertEquals(TransferNote.CONTINUED, (r.state as TransferState.Running).note)
            r.t.receive(zdata(from.toLong(), whole.copyOfRange(from, 5000)) + Zmodem.hexHeader(Zmodem.ZEOF, 5000))
            assertTrue(sink.committed)
            assertArrayEquals(whole, sink.bytes.toByteArray())
            assertTrue(p.one!!.gone, "a finished file needs no copy")
        }
    }

    @Test
    fun aPartTheBoardDoesNotConfirmIsThrownAwayAndSaidSo() {
        for (answer in listOf(zcrc(crc(3000) xor 1), ByteArray(0))) {
            val p = MemoryPartials()
            broken(p)
            val old = p.one!!
            val r = rigWith(p)
            val sink = MemorySink()
            r.t.saveTo(sink, resume = true)
            r.t.tick()
            r.wire()
            if (answer.isEmpty()) repeat(40) { r.pass(1000) } else r.t.receive(answer)
            assertTrue(r.wire().endsWith(text(Zmodem.hexHeader(Zmodem.ZRPOS, 0))))
            assertEquals(TransferNote.RESTARTED, (r.state as TransferState.Running).note)
            assertTrue(old.gone)
            r.t.receive(zdata(0, whole) + Zmodem.hexHeader(Zmodem.ZEOF, 5000))
            assertArrayEquals(whole, sink.bytes.toByteArray())
        }
    }

    @Test
    fun aPartIsOnlyOfferedAfterAYesAndOnlyUsedOnAsking() {
        val p = MemoryPartials()
        broken(p, keep = false)
        assertNull((rigWith(p).state as TransferState.File).keptBytes)
        broken(p)
        val r = rigWith(p)
        r.wire()
        r.t.saveTo(MemorySink())
        assertEquals(text(Zmodem.hexHeader(Zmodem.ZRPOS, 0)), r.wire())
    }

    @Test
    fun whatAFaultSaysAboutTheBytesDecidesWhetherTheyCanBeKept() {
        fun keepAfter(act: (Rig) -> Unit): Long? {
            val r = rigWith(MemoryPartials())
            r.t.saveTo(MemorySink())
            r.t.receive(zdata(0, whole.copyOf(1000)))
            act(r)
            repeat(3) { r.pass(1000) }
            return (r.state as TransferState.Ended).keep
        }
        assertEquals(1000L, keepAfter { it.t.cancel() })
        assertEquals(1000L, keepAfter { it.feed(cancel) })
        assertEquals(1000L, keepAfter { it.feed(zfin) })
        assertNull(keepAfter { it.t.receive(Zmodem.hexHeader(Zmodem.ZEOF, 1000)) }, "the size was a lie")
        assertNull(keepAfter { it.t.receive(zfile("other", 5)) })
        // Nothing arrived, nothing to keep.
        val r = rigWith(MemoryPartials())
        r.t.saveTo(MemorySink())
        r.t.connectionEnded()
        assertNull((r.state as TransferState.Ended).keep)
    }

    // ---- XMODEM and YMODEM ----

    private fun block(n: Int, b: ByteArray, fill: Int = 0x1a) = com.barelybooting.rip.protocol.Xmodem.block(n, b, b.size, 128, true, fill)
    private fun yheader(info: String) = block(0, info.toByteArray(), 0)

    @Test
    fun xmodemStartsOnlyByHandAndOpensTheDocumentWithTheFirstBlock() {
        val r = Rig()
        val sink = MemorySink()
        assertTrue(r.t.receiveXmodem(sink))
        assertEquals("C", r.wire())
        assertEquals(TransferState.Waiting, r.state)
        assertFalse(sink.opened, "an existing document is not emptied for a board that may never send")
        assertFalse(r.t.receiveXmodem(MemorySink()))
        r.t.receive(block(1, "hello".toByteArray()))
        assertTrue(sink.opened)
        r.feed("\u0004\u0004Menu: ")
        val e = r.state as TransferState.Ended
        assertEquals(1, e.files); assertEquals(123, e.filler); assertNull(e.fault)
        assertEquals(128, sink.bytes.size())
        assertEquals("Menu: ", r.shown())
        assertFalse(r.t.active)
    }

    @Test
    fun aStandingOfferOrAnEndedSessionLeavesNothingToStart() {
        val r = Rig()
        r.feed(zrqinit)
        assertFalse(r.t.receiveYmodem())
        assertFalse(r.t.uploadWith(com.barelybooting.rip.protocol.ManualProtocol.YMODEM, listOf(MemorySource(ByteArray(1)))))
        val q = Rig()
        q.t.connectionEnded()
        assertFalse(q.t.receiveYmodem())
        assertFalse(q.t.receiveXmodem(MemorySink()))
        assertEquals("", r.wire() + q.wire())
    }

    @Test
    fun aYmodemBatchUsesTheSameQuestionsAndCannotSkip() {
        val r = Rig()
        r.t.receiveYmodem()
        r.t.receive(yheader("../x/a.txt\u00003 0 0 0 2 7"))
        val f = r.state as TransferState.File
        assertEquals("a.txt", f.name); assertEquals(1, f.filesAfter); assertFalse(f.canSkip)
        r.wire()
        r.t.skipFile()
        assertEquals(f, r.state)
        val folder = MemoryFolder()
        assertTrue(r.t.saveAllIn(folder))
        r.t.receive(block(1, "abc".toByteArray()) + byteArrayOf(4))
        r.t.receive(yheader("b.txt\u00004 0 0 0 1 4"))
        assertEquals(TransferState.Batch(2, 2, 3, 7), (r.state as TransferState.Running).batch)
        r.t.receive(block(1, "defg".toByteArray()) + byteArrayOf(4))
        r.t.receive(yheader("") + "\r\nMenu: ".toByteArray())
        assertEquals("\r\nMenu: ", r.shown())
        assertEquals(listOf("abc", "defg"), folder.made.values.map { it.bytes.toByteArray().decodeToString() })
        assertEquals(0, (r.state as TransferState.Ended).filler)
    }

    @Test
    fun cancellingXmodemRemovesTheFileAndTellsTheBoard() {
        val r = Rig()
        val sink = MemorySink()
        r.t.receiveXmodem(sink)
        r.t.receive(block(1, ByteArray(128)))
        r.wire()
        r.t.cancel()
        assertEquals(cancel, r.wire())
        assertTrue(sink.discarded)
        r.feed("\r\nMain menu: ")
        r.pass(FileTransfer.DRAIN_QUIET_MS)
        assertEquals("\r\nMain menu: ", r.shown())
        assertEquals(TransferState.Partial.REMOVED, (r.state as TransferState.Ended).partial)
        // Before the first block there is no incomplete file to speak of.
        val q = Rig()
        q.t.receiveXmodem(MemorySink())
        q.t.cancel()
        q.pass(FileTransfer.DRAIN_QUIET_MS)
        assertEquals(TransferState.Partial.NONE, (q.state as TransferState.Ended).partial)
    }

    /** RFC boards add and remove a NUL after CR and double 0xff; NAIVE ones do only the second; a RAW one does neither. */
    private enum class Line { RFC, NAIVE, RAW }

    @Test
    fun rawBlocksGetThroughEveryKindOfTelnetBoardBothWays() {
        val file = nasty().copyOf(20_000)
        for (line in Line.entries) for (upload in listOf(false, true)) for (protocol in com.barelybooting.rip.protocol.ManualProtocol.entries) {
            fun toRipley(b: ByteArray) = if (line == Line.RAW) b else farEncode(b, if (line == Line.RFC) Far.RFC else Far.NAIVE)
            fun toBoard(b: ByteArray) = if (line == Line.RAW) b else farDecode(b, if (line == Line.RFC) Far.RFC else Far.NAIVE)
            val batch = protocol == com.barelybooting.rip.protocol.ManualProtocol.YMODEM
            val out = ByteArrayOutputStream()
            var now = 0L
            var mine: TransferState? = null
            var other: TransferState? = null
            lateinit var here: FileTransfer
            val decoded = ByteArrayOutputStream()
            val wire = Wire(out) { decoded.write(it) }
            here = FileTransfer(wire::send, {}, {}, { wire.receivesBinary }, { mine = it }, { now }, frame = { wire.framing = it })
            val back = ByteArrayOutputStream()
            val board = FileTransfer({ back.write(it) }, {}, {}, { true }, { other = it }, { now })
            val sink = MemorySink()
            val (rx, tx) = if (upload) board to here else here to board
            if (batch) rx.receiveYmodem() else rx.receiveXmodem(sink)
            tx.uploadWith(protocol, listOf(MemorySource(file)))
            var i = 0
            while ((mine !is TransferState.Ended || other !is TransferState.Ended) && i++ < 100_000) {
                board.nextBlock()?.let(back::write)
                here.nextBlock()?.let(wire::send)
                val b = back.toByteArray(); back.reset()
                for (x in toRipley(b)) wire.accept(x.toInt())
                val d = decoded.toByteArray(); decoded.reset()
                if (d.isNotEmpty()) here.receive(d)
                val a = out.toByteArray(); out.reset()
                if (a.isNotEmpty()) board.receive(toBoard(a))
                if (rx.wantsSink) rx.saveTo(sink)
                now += 20
                here.tick(); board.tick()
            }
            val what = "$line upload=$upload $protocol"
            assertEquals(null, (mine as TransferState.Ended).fault, what)
            assertEquals(null, (other as TransferState.Ended).fault, what)
            assertArrayEquals(file, sink.bytes.toByteArray().copyOf(file.size), what)
            assertEquals(Wire.Framing.TERMINAL, wire.framing, "$what: the terminal gets its Telnet back")
        }
    }
}
