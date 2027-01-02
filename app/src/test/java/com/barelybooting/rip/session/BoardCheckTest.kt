package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.BoardSeen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class BoardCheckTest {
    private val esc = "\u001b"
    private fun bytes(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    /** A board on this PC. [play] sends; afterwards everything the caller sends is collected until it hangs up. */
    private class Board(private val play: (Socket) -> Unit) : AutoCloseable {
        private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val port = server.localPort
        private val got = ByteArrayOutputStream()
        private val hungUp = CountDownLatch(1)
        @Volatile var calls = 0
        private val worker = thread(isDaemon = true) {
            runCatching {
                while (true) server.accept().use { c ->
                    calls++
                    val ear = thread(isDaemon = true) {
                        runCatching { while (true) { val b = c.getInputStream().read(); if (b < 0) break; synchronized(got) { got.write(b) } } }
                        hungUp.countDown()
                    }
                    runCatching { play(c) }
                    ear.join()
                }
            }
        }

        /** Waits for the caller to hang up. */
        fun received(): String {
            assertTrue(hungUp.await(5, TimeUnit.SECONDS), "the call was not closed")
            return synchronized(got) { got.toString("ISO-8859-1") }
        }

        override fun close() = server.close()
    }

    private fun Board(text: String) = Board { it.getOutputStream().write(bytes(text)) }

    private fun check(port: Int, ssh: Boolean = false, quiet: Int = 300, hard: Long = 5_000, max: Int = 64 * 1024) =
        BoardCheck("127.0.0.1", port, ssh, BoardCheck.Limits(2_000, quiet, hard, max))

    private fun took(work: () -> Unit): Long {
        val t = System.nanoTime()
        work()
        return (System.nanoTime() - t) / 1_000_000
    }

    @Test
    fun sendsOnlyNegotiationAndTerminalReplies() {
        val iac = "\u00ff"
        val hello = "$iac\u00fd\u0018$iac\u00fa\u0018\u0001$iac\u00f0" + // DO TTYPE, and asks for it
            "$iac\u00fb\u0001$iac\u00fd\u0022" + // WILL ECHO, DO LINEMODE
            "$esc[!$esc[6n$esc[1;32mPress any key. Name: "
        Board(hello).use { b ->
            assertEquals(CheckReport.Seen(BoardSeen(rip = true, color = true)), check(b.port).run())
            val expected = "$iac\u00fb\u0018$iac\u00fa\u0018\u0000ANSI$iac\u00f0$iac\u00fd\u0001$iac\u00fc\u0022RIPSCRIP020000$esc[1;1R"
            assertEquals(expected, b.received())
            assertEquals(1, b.calls)
        }
    }

    @Test
    fun aFloodOfQueries_getsALimitedNumberOfAnswers() {
        Board("$esc[!".repeat(2_000)).use { b ->
            assertEquals(CheckReport.Seen(BoardSeen(rip = true)), check(b.port).run())
            assertEquals("RIPSCRIP020000".repeat(BoardCheck.MAX_REPLIES), b.received())
        }
    }

    @Test
    fun waitsForASlowStart_thenEndsWhenItIsQuiet() {
        Board { Thread.sleep(900); it.getOutputStream().write(bytes("Hi")) }.use { b ->
            val ms = took { assertEquals(CheckReport.Seen(BoardSeen()), check(b.port).run()) }
            assertTrue(ms in 1_100..3_500, "$ms ms")
            assertEquals("", b.received())
        }
    }

    @Test
    fun aBoardThatNeverStops_endsAtTheHardLimit_andStillCounts() {
        Board { while (true) { it.getOutputStream().write(bytes("$esc[1mx")); Thread.sleep(50) } }.use { b ->
            val ms = took { assertEquals(CheckReport.Seen(BoardSeen(color = true)), check(b.port, hard = 800).run()) }
            assertTrue(ms in 700..3_000, "$ms ms")
        }
    }

    @Test
    fun aBoardThatSaysNothing_failsAtTheHardLimit() {
        Board("").use { b ->
            val ms = took { assertEquals(CheckReport.Failed(BoardCheck.SILENT), check(b.port, hard = 800).run()) }
            assertTrue(ms in 700..3_000, "$ms ms")
            assertEquals("", b.received())
        }
    }

    @Test
    fun readsNoMoreThanTheSizeLimit() {
        // The color comes after the limit, so it must not be seen.
        Board("x".repeat(5_000) + "$esc[1m").use { b ->
            assertEquals(CheckReport.Seen(BoardSeen()), check(b.port, max = 5_000).run())
        }
        Board("x".repeat(5_000) + "$esc[1m").use { b ->
            assertEquals(CheckReport.Seen(BoardSeen(color = true)), check(b.port, max = 5_004).run())
        }
    }

    @Test
    fun aBoardThatHangsUp_isReportedFromWhatItSent() {
        Board { it.getOutputStream().write(bytes("$esc[0mBusy")); it.shutdownOutput() }.use { b ->
            assertEquals(CheckReport.Seen(BoardSeen(color = true)), check(b.port, quiet = 4_000).run())
        }
        Board { it.shutdownOutput() }.use { b -> assertEquals(CheckReport.Failed(BoardCheck.HUNG_UP), check(b.port).run()) }
    }

    @Test
    fun cancel_endsTheCallAtOnce_andBeforeItStartsThereIsNone() {
        Board("Hi").use { b ->
            val c = check(b.port, quiet = 10_000, hard = 20_000)
            val t = thread { c.run() }
            Thread.sleep(500)
            val ms = took { c.cancel(); t.join(5_000) }
            assertTrue(ms < 1_000, "$ms ms")
            assertEquals("", b.received())
        }
        Board("Hi").use { b ->
            check(b.port).apply { cancel(); run() }
            Thread.sleep(200)
            assertEquals(0, b.calls)
        }
    }

    @Test
    fun anSshPort_isNamed_whicheverProtocolTheFormHas() {
        Board { c -> bytes("SSH-2.0-Example\r\n").forEach { c.getOutputStream().write(it.toInt()); Thread.sleep(5) } }.use { b ->
            assertEquals(CheckReport.SshPort, check(b.port).run())
            assertEquals("", b.received())
        }
        Board("Notice first\r\nSSH-2.0-Example\r\n").use { b ->
            assertEquals(CheckReport.SshAnswers, check(b.port, ssh = true).run())
            assertEquals("", b.received())
        }
        Board("Welcome to Example BBS, not SSH-2.0\r\n").use { b ->
            assertEquals(CheckReport.Failed(BoardCheck.NOT_SSH), check(b.port, ssh = true).run())
            assertEquals("", b.received())
        }
    }

    @Test
    fun refusal_saysWhyInOneLine() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val r = check(port).run() as CheckReport.Failed
        assertEquals("The server refused the connection. Check the host and port.", r.why)
    }
}
