package com.barelybooting.rip.transport

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The listener's ended() fires exactly once, after the last data, when the remote closes. This is what lets
 * the session deliver a trailing RIPscrip command or a held ESC (RipMux.finish). Label: JVM test, not device.
 */
class ConnectionEndedTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun endedFiresOnceAfterLastDataWhenRemoteCloses() {
        val server = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        Thread {
            server.use { s ->
                s.accept().use { c ->
                    c.getOutputStream().write("tail!".toByteArray())
                    c.getOutputStream().flush()
                }
            }
        }.start()
        val events = CopyOnWriteArrayList<String>()
        val ended = CountDownLatch(1)
        val listener = object : Connection.Listener {
            override fun status(s: String) {}
            override fun data(b: ByteArray) { events.add("data:" + String(b)) }
            override fun trust(message: String): Boolean = false
            override fun ended() { events.add("ended"); ended.countDown() }
        }
        Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), listener).start()
        assertTrue(ended.await(10, TimeUnit.SECONDS), "ended() never fired")
        Thread.sleep(300)
        assertEquals(1, events.count { it == "ended" }, "ended() must fire exactly once: $events")
        assertEquals("ended", events.last(), "ended() must come after all data: $events")
        assertTrue(events.any { it.startsWith("data:") }, "no data seen: $events")
    }
}
