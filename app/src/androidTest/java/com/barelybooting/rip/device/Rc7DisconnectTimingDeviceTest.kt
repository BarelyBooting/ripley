package com.barelybooting.rip.device

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG
import com.barelybooting.rip.ui.DISCONNECT_TAG
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

/**
 * rc7 Disconnect timing (owner requirement 2026-12-13), two numbers, no user decision time in either:
 *  - dialog: from the Disconnect tap to the "Disconnect?" question on screen;
 *  - teardown: from the confirming tap to the board seeing the socket closed (EOF on its side), and, separately,
 *    to the app showing the BBS list.
 * A Telnet board on loopback in the test process, idle (no hostile stream; HostileStreamDeviceTest covers that).
 */
class Rc7DisconnectTimingDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var eofAt = 0L

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            val out = c.getOutputStream()
            out.write("Welcome to the timing board.\r\nCommand: ".toByteArray()); out.flush()
            val b = ByteArray(256)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) { eofAt = System.nanoTime(); break }
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun stop() = server.close()

    @Test
    fun disconnect_dialogAndTeardownTimes() {
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.typeInto("BBS host or IP", "127.0.0.1")
        compose.typeInto("Port", server.localPort.toString())
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitText("Connected ·", substring = true)
        Thread.sleep(2_000)   // the board's greeting has arrived and the screen is idle

        val t0 = System.nanoTime()
        compose.onNodeWithTag(DISCONNECT_TAG).performClick()
        compose.waitUntil(5_000) { compose.disconnectAsked() }
        val dialogMs = (System.nanoTime() - t0) / 1_000_000

        val t2 = System.nanoTime()
        compose.onNodeWithTag(DISCONNECT_CONFIRM_TAG).performClick()
        val end = System.currentTimeMillis() + 10_000
        while (eofAt == 0L && System.currentTimeMillis() < end) Thread.sleep(5)
        val socketMs = if (eofAt == 0L) -1 else (eofAt - t2) / 1_000_000
        compose.awaitHome(timeoutMs = 10_000, confirmDisconnect = false)
        val homeMs = (System.nanoTime() - t2) / 1_000_000

        log("DISCONNECT-TIMING dialog=${dialogMs}ms socketClosed=${socketMs}ms home=${homeMs}ms")
        assertTrue("the board never saw the socket close", socketMs >= 0)
        assertTrue("dialog took $dialogMs ms", dialogMs < 1_000)
        assertTrue("teardown to closed socket took $socketMs ms", socketMs < 3_000)
        assertTrue("teardown to the BBS list took $homeMs ms", homeMs < 3_000)
    }
}
