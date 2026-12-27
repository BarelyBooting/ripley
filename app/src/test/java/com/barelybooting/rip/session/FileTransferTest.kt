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
    override fun open() { if (broken) throw IOException("no"); opened = true }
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

    private class Rig(clean: Boolean = true) {
        var now = 1_000L
        val sent = ByteArrayOutputStream()
        val terminal = ByteArrayOutputStream()
        val states = ArrayList<TransferState?>()
        val state get() = states.lastOrNull()
        val t = FileTransfer({ sent.write(it) }, {}, { terminal.write(it) }, { clean }, { states += it }, { now })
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
}
