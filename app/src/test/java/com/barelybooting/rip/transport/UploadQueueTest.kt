package com.barelybooting.rip.transport

import com.barelybooting.rip.protocol.Zmodem
import com.barelybooting.rip.session.FileTransfer
import com.barelybooting.rip.session.MemorySource
import com.barelybooting.rip.session.TransferState
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** #9: an upload waits for the line; it neither ends the session nor leaves stale file bytes behind a cancel. */
class UploadQueueTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun blocksHaveTheirOwnLimitAndKeepOrderWithTypedKeys() {
        val o = Outbox(userLimit = 2, blockLimit = 2)
        val e = o.blockEpoch
        assertEquals(Outbox.Block.QUEUED, o.offerBlock(byteArrayOf(1), e, 0))
        assertTrue(o.offerUser(byteArrayOf(2)))
        assertEquals(Outbox.Block.QUEUED, o.offerBlock(byteArrayOf(3), e, 0))
        assertEquals(Outbox.Block.FULL, o.offerBlock(byteArrayOf(4), e, 20))
        assertTrue(o.offerUser(byteArrayOf(5)), "a full upload must not use up the keyboard's places")
        assertEquals(listOf(1, 2, 3, 5), List(4) { o.take(0)!![0].toInt() })
        assertEquals(Outbox.Block.QUEUED, o.offerBlock(byteArrayOf(6), e, 0))
    }

    @Test
    fun droppedBlocksCanNeverBeWrittenLater() {
        val o = Outbox(blockLimit = 1)
        val e = o.blockEpoch
        o.offerBlock(byteArrayOf(1), e, 0)
        val result = arrayOfNulls<Outbox.Block>(1)
        val waiting = Thread { result[0] = o.offerBlock(byteArrayOf(2), e, 10_000) }.apply { start() }
        while (waiting.state != Thread.State.TIMED_WAITING) Thread.sleep(1)
        o.dropBlocks()
        o.offerUser(byteArrayOf(24))
        waiting.join(5_000)
        assertEquals(Outbox.Block.STALE, result[0])
        assertEquals(Outbox.Block.STALE, o.offerBlock(byteArrayOf(3), e, 0))
        assertArrayEquals(byteArrayOf(24), o.take(0))
        assertEquals(0, o.size())
    }

    /** 4 MB to a board that reads slowly at first: far more than 128 writes, over a real socket and Telnet framing. */
    @Test
    @Timeout(120)
    fun aLargeUploadToASlowBoardKeepsTheSessionAlive() {
        val file = Random(12).nextBytes(4_000_000)
        val stored = ByteArrayOutputStream()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val board = Thread {
            server.use { it.accept() }.use { s ->
                val out = s.getOutputStream()
                val now = { System.nanoTime() / 1_000_000 }
                val rx = FileTransfer({ out.write(it); out.flush() }, {}, {}, { true }, {}, now)
                rx.receive(Zmodem.hexHeader(Zmodem.ZRQINIT))
                rx.acceptDownload()
                val buf = ByteArray(65536)
                var reads = 0
                while (true) {
                    val n = s.getInputStream().read(buf)
                    if (n < 0) break
                    if (reads++ < 40) Thread.sleep(25)
                    rx.receive(buf.copyOf(n))
                    if (rx.wantsSink) rx.saveTo(object : com.barelybooting.rip.session.TransferSink {
                        override val free: Long? = null
                        override fun open() {}
                        override fun write(buf: ByteArray, len: Int) = stored.write(buf, 0, len)
                        override fun commit() {}
                        override fun discard() = true
                    })
                }
            }
        }.apply { start() }

        val lock = Any()
        val statuses = ArrayList<String>()
        val ended = CountDownLatch(1)
        var last: TransferState? = null
        lateinit var c: Connection
        lateinit var t: FileTransfer
        c = Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), object : Connection.Listener {
            override fun status(s: String) { synchronized(statuses) { statuses += s } }
            override fun data(b: ByteArray) = synchronized(lock) { t.receive(b) }
            override fun trust(message: String) = false
        })
        t = FileTransfer(c::send, c::dropBlocks, {}, { c.receivesBinary }, { last = it; if (it is TransferState.Ended) ended.countDown() }, { System.nanoTime() / 1_000_000 })
        c.start()
        while (synchronized(lock) { !t.upload(MemorySource(file)) }) Thread.sleep(5)
        while (ended.count > 0 && !c.closed) {
            var epoch = 0
            val b = synchronized(lock) { t.tick(); epoch = c.blockEpoch; t.nextBlock() }
            if (b == null) Thread.sleep(1) else c.sendBlock(b, epoch)
        }
        assertTrue(ended.await(1, TimeUnit.SECONDS), "$statuses")
        assertEquals(null, (last as TransferState.Ended).fault)
        assertFalse(c.closed, "$statuses")
        c.close()
        board.join(10_000)
        assertArrayEquals(file, stored.toByteArray())
    }
}
