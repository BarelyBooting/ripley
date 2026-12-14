package com.barelybooting.rip.transport

import com.barelybooting.rip.protocol.RipMux
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

/**
 * Owner ruling D-037, end to end on a real Connection and RipMux wired as the session wires them (version replies
 * go to reply(), typed input to send()). Before D-037 the first test ended with "Send queue full; disconnected"
 * after one 14-byte reply (measured 2026-12-14, three runs of the same flood).
 */
class QueryFloodConnectionTest {
    @TempDir
    lateinit var dir: File

    private val esc = 27.toChar()
    private val version = "RIPSCRIP015410"

    /** The lab's h9 shape: about 1,000 ESC[! queries and their variants in one burst, then one more query later. */
    @Test
    fun queryFloodKeepsTheSessionUp_withTypingDuringIt_andALaterQueryIsAnswered() {
        val flood = ("$esc[!".repeat(1000) + "$esc[1!".repeat(400) + "$esc[2!".repeat(400) + "$esc[!\r\n".repeat(400))
            .toByteArray(Charsets.ISO_8859_1)
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val fromClient = ByteArrayOutputStream()
        val statuses = Collections.synchronizedList(ArrayList<String>())
        val answered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        lateinit var conn: Connection
        val mux = RipMux(version, {}, {}, { conn.reply(it) })
        val t = Thread {
            server.use { s ->
                s.accept().use { c ->
                    val out = c.getOutputStream()
                    out.write(flood); out.flush()
                    val input = c.getInputStream()
                    val b = ByteArray(4096)
                    var probed = false
                    val start = System.currentTimeMillis()
                    c.soTimeout = 200
                    while (System.currentTimeMillis() - start < 8_000) {
                        val n = try { input.read(b) } catch (e: java.net.SocketTimeoutException) { 0 }
                        if (n < 0) break
                        synchronized(fromClient) { fromClient.write(b, 0, n) }
                        if (!probed && System.currentTimeMillis() - start > 1_500) {
                            synchronized(fromClient) { fromClient.reset() }
                            out.write("\r\n$esc[!".toByteArray(Charsets.ISO_8859_1)); out.flush()
                            probed = true
                        }
                        if (probed && synchronized(fromClient) { String(fromClient.toByteArray(), Charsets.ISO_8859_1) }.contains(version)) {
                            answered.countDown()
                            break
                        }
                    }
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS)   // keep the connection open until checked
                }
            }
        }.apply { start() }
        conn = Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), object : Connection.Listener {
            override fun status(s: String) { statuses.add(s) }
            override fun data(b: ByteArray) { synchronized(mux) { b.forEach { mux.accept(it.toInt()) } } }
            override fun trust(message: String) = false
        })
        conn.start()
        Thread.sleep(700)
        for (i in 0 until 20) conn.send("key$i;".toByteArray())
        val ok = answered.await(12, java.util.concurrent.TimeUnit.SECONDS)
        val closedDuring = conn.closed
        val seen = ArrayList(statuses)
        release.countDown()
        t.join(5_000)
        conn.close()
        assertFalse(closedDuring, "the session ended: $seen")
        assertEquals(1, seen.size, "status changed: $seen")
        assertTrue(ok, "the query after the flood was not answered")
    }

    /** 100 writes in one burst: inside the 128-write bound, so all of them must arrive, in order. */
    @Test
    fun typedInputIsSentInOrderBetweenReplies() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val fromClient = ByteArrayOutputStream()
        lateinit var conn: Connection
        val mux = RipMux(version, {}, {}, { conn.reply(it) })
        val t = Thread {
            server.use { s ->
                s.accept().use { c ->
                    c.getOutputStream().write("$esc[!".repeat(50).toByteArray(Charsets.ISO_8859_1)); c.getOutputStream().flush()
                    val b = ByteArray(4096)
                    val end = System.currentTimeMillis() + 5_000
                    c.soTimeout = 200
                    while (System.currentTimeMillis() < end) {
                        val n = try { c.getInputStream().read(b) } catch (e: java.net.SocketTimeoutException) { 0 }
                        if (n < 0) break
                        synchronized(fromClient) { fromClient.write(b, 0, n) }
                    }
                }
            }
        }.apply { start() }
        conn = Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), object : Connection.Listener {
            override fun status(s: String) {}
            override fun data(b: ByteArray) { synchronized(mux) { b.forEach { mux.accept(it.toInt()) } } }
            override fun trust(message: String) = false
        })
        conn.start()
        Thread.sleep(500)
        val typed = (0 until 100).map { if (it % 4 == 0) "x" else "k$it" }
        typed.forEach { conn.send(it.toByteArray()) }
        t.join(8_000)
        conn.close()
        val got = String(synchronized(fromClient) { fromClient.toByteArray() }, Charsets.ISO_8859_1).replace(version, "")
        assertEquals(typed.joinToString(""), got, "typed input lost, merged or reordered")
    }

    /** Point 4: a connection that takes no writes ends the session with a status, instead of buffering input. */
    @Test
    fun unwritableConnectionEndsTheSessionVisibly() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val statuses = Collections.synchronizedList(ArrayList<String>())
        val hold = Thread {
            server.use { s -> s.accept().use { Thread.sleep(15_000) } }   // accepts and never reads
        }.apply { isDaemon = true; start() }
        val conn = Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), object : Connection.Listener {
            override fun status(s: String) { statuses.add(s) }
            override fun data(b: ByteArray) {}
            override fun trust(message: String) = false
        })
        conn.start()
        val end = System.currentTimeMillis() + 5_000
        while (statuses.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(50)
        val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
        var offered = 0
        while (!conn.closed && offered < 4_000) { conn.send(chunk); offered++ }
        assertTrue(conn.closed, "still open after $offered writes of 64 KB to a peer that never reads")
        assertTrue(statuses.any { it == "Send queue full; disconnected" }, "no visible status: $statuses")
        assertFalse(statuses.last() == "Send failed", "the reason was overwritten: $statuses")
        hold.interrupt()
    }
}
