package com.barelybooting.rip.device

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

/**
 * Diagnostic since issue 13: the timing that was the responsiveness gate up to 0.9.2, taken with Compose's test
 * helpers. Its numbers include the helpers' waits for an idle UI, which a board that never stops drawing keeps busy, so
 * they are logged and not limited. The gate is HostileStreamFramesDeviceTest. The stall limit and that every step
 * happens at all are still asserted here.
 */
@RunWith(AndroidJUnit4::class)
class HostileStreamDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val board = HostileBoard()

    @Before
    fun start() {
        resetKnownHosts()
        board.start()
    }

    @After fun stop() { board.stop() }

    private fun connectToHostileBoard() {
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.typeInto("BBS host or IP", "127.0.0.1")
        compose.typeInto("Port", board.port.toString())
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
    }

    /** The timing used up to 0.9.2. Its numbers include Compose's idle waits, so only the stall limit is asserted. */
    @Test
    fun composeHelperTiming_diagnosticOnly() {
        connectToHostileBoard()
        compose.awaitText("Connected ·", substring = true)
        val watch = StallWatch()

        Thread.sleep(12_000)   // the stream runs flat out meanwhile

        compose.openTools()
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
        watch.stop()

        log("HOSTILE-STREAM (diagnostic) worst main-thread stall ${watch.worst.get()} ms; input-to-result $inputMs ms; Disconnect-to-question $dialogMs ms; confirm-to-home $disconnectMs ms")
        assertTrue("main thread stalled ${watch.worst.get()} ms (ANR threshold 5000)", watch.worst.get() < 2000)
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
