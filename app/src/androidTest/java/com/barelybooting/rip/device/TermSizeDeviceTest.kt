package com.barelybooting.rip.device

import android.app.UiAutomation
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.TermSize
import com.barelybooting.rip.ui.ADVANCED_TAG
import com.barelybooting.rip.ui.TERMINAL_TAG
import com.barelybooting.rip.ui.choiceTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/** 1.0: a 132x50 UTF-8 board, chosen in the form, against an in-process Telnet board on loopback. */
@RunWith(AndroidJUnit4::class)
class TermSizeDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()

    @Before
    fun start() {
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            c.getOutputStream().apply {
                write(byteArrayOf(0xFF.toByte(), 0xFD.toByte(), 31)) // DO NAWS
                write("\u001b[2J\u001b[1;120HRIGHT\u001b[50;1Hbottom 漢字 😀".toByteArray(Charsets.UTF_8)); flush()
            }
            val b = ByteArray(1024)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) break
                synchronized(rx) { rx.write(b, 0, n) }
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun stop() {
        server.close()
        ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    private fun pick(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun terminal() = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().config.toString()

    @Test
    fun largeUtf8Board_isToldItsSize_andKeepsItsGridThroughRotation() {
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.typeInto("BBS host or IP", "127.0.0.1")
        compose.typeInto("Port", server.localPort.toString())
        com.barelybooting.rip.device.lab.hideIme()
        pick(ADVANCED_TAG)
        compose.onNodeWithTag(choiceTag(TermSize.S132X50)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(choiceTag(TermSize.S80X25)).assertIsSelected()
        compose.onNodeWithText(GraphicsMode.ANSI_ONLY.label).performScrollTo().performClick()
        pick(choiceTag(TermSize.S132X50))
        compose.onNodeWithTag(choiceTag(TermSize.S132X50)).assertIsSelected()
        pick(choiceTag(Charset.UTF_8))
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(20_000) { terminal().let { "RIGHT" in it && "bottom 漢字 😀" in it } }
        ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
        Thread.sleep(2_000)
        compose.waitUntil(20_000) { terminal().let { "RIGHT" in it && "bottom 漢字 😀" in it } }
        // WILL NAWS and one window size, 132 x 50: turning the phone tells the board nothing new.
        val want = listOf(255, 251, 31, 255, 250, 31, 0, 132, 0, 50, 255, 240)
        assertEquals(want, synchronized(rx) { rx.toByteArray() }.map { it.toInt() and 255 })
    }
}
