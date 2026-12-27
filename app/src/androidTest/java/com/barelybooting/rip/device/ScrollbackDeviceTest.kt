package com.barelybooting.rip.device

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.PASTE_BUTTON_TAG
import com.barelybooting.rip.ui.PASTE_PREVIEW_TAG
import com.barelybooting.rip.ui.PasteText
import com.barelybooting.rip.ui.SCROLLBACK_BUTTON_TAG
import com.barelybooting.rip.ui.SCROLLBACK_VIEW_TAG
import com.barelybooting.rip.ui.ScrollbackWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/** Scrollback and Paste against an in-process Telnet board on loopback. */
@RunWith(AndroidJUnit4::class)
class ScrollbackDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            c.getOutputStream().apply {
                write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); flush()
                Thread.sleep(500)
                val s = StringBuilder()
                for (i in 1..120) s.append("\u001b[1;3${i % 7 + 1}mMessage $i\u001b[0m of the evening, long gone\r\n")
                s.append("\u001b[2J\u001b[H\u001b[1;37;44m\u00c9\u00cd\u00cd MAIN MENU \u00cd\u00cd\u00bb\u001b[0m\r\nYour choice: ")
                write(s.toString().toByteArray(Charsets.ISO_8859_1)); flush()
            }
            val b = ByteArray(1024)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) break
                synchronized(rx) { rx.write(b, 0, n) }
            }
        }.apply { isDaemon = true }.start()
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
        compose.waitUntil(20_000) {
            compose.onNodeWithTag(com.barelybooting.rip.ui.TERMINAL_TAG).fetchSemanticsNode().config
                .toString().contains("MAIN MENU")
        }
    }

    @After fun stop() { server.close() }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(800)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val dir = java.io.File(appContext.filesDir, "layout-shots").apply { mkdirs() }
        java.io.File(dir, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun clip(text: String) = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        appContext.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("t", text))
    }

    @Test
    fun linesThatScrolledAway_andTheClearedScreen_areInTheScrollback() {
        shot("sb-session")
        compose.openTools()
        compose.onNodeWithTag(SCROLLBACK_BUTTON_TAG).performClick()
        compose.waitUntil(10_000) { compose.textVisible("Message 1 of", substring = true) }
        assertTrue(compose.textVisible("Message 120 of", substring = true))
        assertTrue(compose.textVisible("MAIN MENU", substring = true))
        shot("sb-open")
        compose.onNodeWithText(ScrollbackWords.LARGER).performClick()
        shot("sb-larger")
        // Still at the newest line: changing the size keeps the place.
        val menu = compose.onNodeWithText("MAIN MENU", substring = true).fetchSemanticsNode().boundsInRoot
        val view = compose.onNodeWithTag(SCROLLBACK_VIEW_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("the newest text ends at ${menu.bottom}, the view at ${view.bottom}", menu.bottom <= view.bottom + 2f)
        compose.onNodeWithTag(SCROLLBACK_VIEW_TAG).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(60f, height / 2f)) }
        shot("sb-select")
        compose.onNodeWithText(ScrollbackWords.CLOSE).performClick()
        compose.onNodeWithTag(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    fun paste_showsTheText_andSendsNothingUntilAsked() {
        clip("hello\u001b[A\nworld")
        val before = synchronized(rx) { rx.size() }
        compose.onNodeWithTag(PASTE_BUTTON_TAG).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithTag(PASTE_PREVIEW_TAG).assertIsDisplayed()
        assertTrue(compose.textVisible("hello[A\nworld"))
        shot("paste")
        compose.onNodeWithText(PasteText.CANCEL).performClick()
        compose.waitForIdle()
        Thread.sleep(500)
        assertEquals("Cancel sent something", before, synchronized(rx) { rx.size() })
        compose.onNodeWithTag(PASTE_BUTTON_TAG).performClick()
        compose.waitUntil(5_000) { compose.textVisible(PasteText.SEND) }
        compose.onNodeWithText(PasteText.SEND).performClick()
        val want = "hello[A\r\u0000world"
        val end = System.currentTimeMillis() + 5_000
        fun got() = synchronized(rx) { String(rx.toByteArray(), Charsets.ISO_8859_1) }
        while (System.currentTimeMillis() < end && !got().endsWith(want)) Thread.sleep(100)
        assertTrue("the board got ${got()}", got().endsWith(want))
    }
}
