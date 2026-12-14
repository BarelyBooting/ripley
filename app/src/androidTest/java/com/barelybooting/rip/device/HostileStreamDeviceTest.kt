package com.barelybooting.rip.device

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.barelybooting.rip.MainActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicLong

/**
 * Security gate (Tony, rc4): the app stays responsive during a hostile RIP stream and Disconnect returns promptly.
 * An in-process Telnet server pushes filled shapes, floods, scaled text and fuzz-found slow input without pause.
 * Measured and asserted: the longest main-thread stall while it runs (an ANR is 5000 ms), the time a tap on the
 * typing-mode button takes to show its result, and the time from tapping Disconnect to the home screen.
 */
@RunWith(AndroidJUnit4::class)
class HostileStreamDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var closed = false

    private fun mega(n: Int): String { val d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"; return "" + d[(n / 36) % 36] + d[n % 36] }
    private fun xy(vararg v: Int) = v.joinToString("") { mega(it) }
    private fun rip(vararg c: String) = "!|" + c.joinToString("|") + "\r\n"

    /** One block of expensive-to-render commands, different every time (colours and positions vary). */
    private fun block(k: Int): ByteArray {
        val sb = StringBuilder()
        sb.append(rip("c" + mega(k % 16), "S" + mega(1 + k % 11) + mega(k % 16)))
        sb.append(rip("B" + xy(0, 0, 639, 349)))                       // full-screen bar
        sb.append(rip("o" + xy(320, 175, 300, 170)))                   // filled ellipse
        sb.append(rip("F" + xy(5 + k % 300, 5 + k % 150) + mega((k + 3) % 16)))   // flood fill
        sb.append(rip("Z" + xy(0, 0, 600, 40, 40, 300, 639, 349) + mega(30)))     // bezier
        sb.append(rip("@" + xy(10, 10) + "HOSTILE-" + k))                // text
        sb.append(rip("1C" + xy(0, 0, 639, 349) + "00" + "00" + "00"))   // clipboard-ish copy; invalid on purpose
        // fuzz-found slowest input (tests/fuzz), verbatim
        sb.append("!|*\r\n!|1\u001b00000\$APP3\$\r\n!|1\u001b00000\$APP4\$\r\n!|1\u001b00000\$MYVAR\$\r\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            val out = c.getOutputStream()
            try {
                out.write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); out.flush()
                Thread.sleep(500)
                var k = 0
                while (!closed) {
                    val big = java.io.ByteArrayOutputStream()
                    repeat(40) { big.write(block(k++)) }
                    out.write(big.toByteArray()); out.flush()
                }
            } catch (e: Exception) { /* app closed the socket */ }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { closed = true; server.close() }

    @Test
    fun uiStaysResponsive_andDisconnectIsPrompt_duringHostileStream() {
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

        // Main-thread watchdog: posts a ping every 20 ms and records how late each one runs.
        val handler = Handler(Looper.getMainLooper())
        val worst = AtomicLong(0)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val watcher = Thread {
            while (running.get()) {
                val t0 = System.nanoTime()
                val ran = java.util.concurrent.CountDownLatch(1)
                handler.post { ran.countDown() }
                ran.await()
                val late = (System.nanoTime() - t0) / 1_000_000
                if (late > worst.get()) worst.set(late)
                Thread.sleep(20)
            }
        }.apply { isDaemon = true; start() }

        Thread.sleep(12_000)   // the stream runs flat out meanwhile

        val t1 = System.nanoTime()
        log("HOSTILE-STREAM Instant at ${compose.onNodeWithText("Instant").fetchSemanticsNode().boundsInRoot}")
        compose.onNodeWithText("Instant").performClick()
        diagnoseOnTimeout("instant") { compose.awaitText("Compose", timeoutMs = 10_000) }
        val inputMs = (System.nanoTime() - t1) / 1_000_000

        // rc7: a live session asks first. Two numbers (owner requirement 2026-12-13), no decision time in either:
        // the Disconnect tap to the question on screen, and the confirming tap to the BBS list.
        val t2 = System.nanoTime()
        log("HOSTILE-STREAM Disconnect at ${compose.onNodeWithTag(com.barelybooting.rip.ui.DISCONNECT_TAG).fetchSemanticsNode().boundsInRoot}")
        compose.onNodeWithTag(com.barelybooting.rip.ui.DISCONNECT_TAG).performClick()
        diagnoseOnTimeout("disconnect") { compose.waitUntil(10_000) { compose.disconnectAsked() } }
        val dialogMs = (System.nanoTime() - t2) / 1_000_000
        val t3 = System.nanoTime()
        compose.onNodeWithTag(com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG).performClick()
        compose.awaitText("Add BBS", timeoutMs = 10_000)
        val disconnectMs = (System.nanoTime() - t3) / 1_000_000
        running.set(false); watcher.join(2000)

        log("HOSTILE-STREAM worst main-thread stall ${worst.get()} ms; input-to-result $inputMs ms; Disconnect-to-question $dialogMs ms; confirm-to-home $disconnectMs ms")
        assertTrue("main thread stalled ${worst.get()} ms (ANR threshold 5000)", worst.get() < 2000)
        assertTrue("input took $inputMs ms", inputMs < 3000)
        assertTrue("the Disconnect question took $dialogMs ms", dialogMs < 3000)
        assertTrue("Disconnect took $disconnectMs ms after confirming", disconnectMs < 3000)
    }

    /** 0.9.0 diagnosis only (dev2 and A/B runs: a tap here did nothing, 1 run in 3). Saves what the screen showed. */
    private fun diagnoseOnTimeout(name: String, wait: () -> Unit) {
        try {
            wait()
        } catch (e: Throwable) {
            log("HOSTILE-STREAM $name timed out; tree and screenshot follow")
            runCatching { log("HOSTILE-STREAM panel now ${compose.onNodeWithTag(com.barelybooting.rip.ui.SESSION_PANEL_TAG).fetchSemanticsNode().boundsInRoot}") }
            compose.dumpAllRoots()
            runCatching {
                val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
                val bmp = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                val dir = java.io.File(ctx.filesDir, "diag-shots").apply { mkdirs() }
                java.io.File(dir, "hostile-$name.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
            throw e
        }
    }
}
