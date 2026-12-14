package com.barelybooting.rip.transport

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * End-to-end Telnet against a local server socket. The server sends a negotiation, data with an
 * escaped 0xFF, and reads what the client writes. Gate: IAC escaping and CR NUL handling work in
 * both directions. Result label: JVM test, not device.
 */
class TelnetConnectionTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun telnetNegotiatesEscapesAndRoundTrips() {
        val server = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        val fromClient = ByteArrayOutputStream()
        val serverDone = CountDownLatch(1)
        val toClient = byteArrayOf(255.toByte(), 251.toByte(), 1) + // IAC WILL ECHO
            "Hello\r\n".toByteArray() + byteArrayOf(255.toByte(), 255.toByte()) + "!".toByteArray()

        val serverThread = Thread {
            server.use { s ->
                val sock = s.accept()
                sock.use { c ->
                    c.getOutputStream().write(toClient)
                    c.getOutputStream().flush()
                    // Read until the client's reply arrives, then stop.
                    val input = c.getInputStream()
                    val buf = ByteArray(64)
                    val deadline = System.currentTimeMillis() + 5_000
                    while (System.currentTimeMillis() < deadline && fromClient.size() < 7) {
                        val n = input.read(buf)
                        if (n < 0) break
                        fromClient.write(buf, 0, n)
                    }
                }
            }
            serverDone.countDown()
        }
        serverThread.start()

        val received = ByteArrayOutputStream()
        val gotData = CountDownLatch(1)
        val listener = object : Connection.Listener {
            override fun status(s: String) {}
            override fun data(b: ByteArray) {
                received.write(b)
                if (received.size() >= 9) gotData.countDown()
            }
            override fun trust(message: String): Boolean = false
        }
        val conn = Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), listener)
        conn.start()

        assertTrue(gotData.await(10, TimeUnit.SECONDS), "client received no data")
        // Negotiated data: text with CR LF, and the escaped 0xFF delivered as one byte.
        assertArrayEquals("Hello\r\n".toByteArray() + byteArrayOf(255.toByte()) + "!".toByteArray(), received.toByteArray())

        conn.send("ok\r".toByteArray())
        assertTrue(serverDone.await(10, TimeUnit.SECONDS), "server did not finish")
        conn.close()
        // The client answers WILL ECHO with DO ECHO, then sends "ok" and CR followed by NUL.
        assertArrayEquals(byteArrayOf(255.toByte(), 253.toByte(), 1, 'o'.code.toByte(), 'k'.code.toByte(), 13, 0), fromClient.toByteArray())
        serverThread.join(TimeUnit.SECONDS.toMillis(5))
    }
}
