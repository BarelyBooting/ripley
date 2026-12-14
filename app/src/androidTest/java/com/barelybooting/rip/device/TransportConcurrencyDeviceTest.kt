package com.barelybooting.rip.device

import com.barelybooting.rip.transport.Connection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Concurrent connections at the Connection layer on device: three simultaneous SSH sessions,
 * each with its own trust prompt and its own known_hosts entry. Below the UI, so it does not use
 * the dialog; the single-session UI path is covered by TrustDialogDeviceTest.
 */
class TransportConcurrencyDeviceTest {

    private class Rec(var answer: Boolean) : Connection.Listener {
        val statuses = CopyOnWriteArrayList<String>()
        val trustCalls = AtomicInteger(0)
        override fun status(s: String) { statuses += s }
        override fun data(b: ByteArray) {}
        override fun trust(message: String): Boolean {
            trustCalls.incrementAndGet()
            return answer
        }
        fun connected() = statuses.any { it.startsWith("Connected ·") }
    }

    private val servers = mutableListOf<DeviceSshServer>()
    private val conns = mutableListOf<Connection>()

    @Before
    fun reset() {
        resetKnownHosts()
    }

    @After
    fun stop() {
        conns.forEach { it.close() }
        conns.clear()
        servers.forEach { it.stop() }
        servers.clear()
    }

    private fun await(timeoutMs: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(100)
        }
    }

    private fun connectAll(ports: List<Int>, listeners: List<Rec>) {
        ports.zip(listeners).forEach { (port, l) ->
            val c = Connection(true, "127.0.0.1", port, USER, PASSWORD, knownHostsFile(), l)
            conns += c
            c.start()
        }
    }

    @Test
    fun concurrentFirstUse_threeServers_eachTrustedSeparately() {
        val keys = listOf("A", "B", "C").map { HostKeys.pair(it) }
        val ports = keys.map { freePort() }
        ports.zip(keys).forEach { (p, k) -> servers += DeviceSshServer(p, k).start() }
        val listeners = ports.map { Rec(answer = true) }
        connectAll(ports, listeners)
        await(30_000) { listeners.all { it.connected() || it.statuses.any { s -> s.startsWith("Connection ended") } } }

        listeners.forEachIndexed { i, l ->
            assertTrue("session $i did not connect: ${l.statuses}", l.connected())
            assertEquals("session $i trust prompts", 1, l.trustCalls.get())
        }
        val lines = knownHostsText().lines().filter { it.isNotBlank() }
        assertEquals("known_hosts entries after concurrent first use", 3, lines.size)
        ports.forEach { p -> assertTrue("missing entry for port $p", lines.any { it.startsWith("[127.0.0.1]:$p ") }) }
        log("concurrent first use: 3 sessions connected, known_hosts has ${lines.size} entries")
    }

    @Test
    fun concurrentChangedKeys_allRefusedNoPromptNoPassword() {
        val keys = listOf("A", "B", "C").map { HostKeys.pair(it) }
        val ports = keys.map { freePort() }
        ports.zip(keys).forEach { (p, k) -> servers += DeviceSshServer(p, k).start() }
        // Trust all three through the normal path first (matching keys: control).
        val firstRound = ports.map { Rec(answer = true) }
        connectAll(ports, firstRound)
        await(30_000) { firstRound.all { it.connected() } }
        assertTrue("control: matching concurrent sessions did not all connect", firstRound.all { it.connected() })
        conns.forEach { it.close() }
        conns.clear()
        servers.forEach { it.stop() }
        servers.clear()

        // Swap every key on the same ports. Each session must be refused.
        val swapped = listOf(keys[1], keys[2], keys[0])
        val counts = ports.zip(swapped).map { (p, k) -> DeviceSshServer(p, k).start().also { servers += it } }
        val secondRound = ports.map { Rec(answer = true) }
        connectAll(ports, secondRound)
        await(30_000) { secondRound.all { l -> l.statuses.any { it.startsWith("Connection ended") } } }
        secondRound.forEachIndexed { i, l ->
            assertFalse("changed session $i connected", l.connected())
            assertEquals("changed session $i prompted the user", 0, l.trustCalls.get())
            assertTrue("changed session $i not reported: ${l.statuses}", l.statuses.any { it.contains("host key changed", ignoreCase = true) })
            assertEquals("changed session $i sent a password", 0, counts[i].passwordAttempts.get())
        }
        val lines = knownHostsText().lines().filter { it.isNotBlank() }
        assertEquals("known_hosts changed by refused sessions", 3, lines.size)
    }
}
