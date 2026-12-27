package com.barelybooting.rip.device

import android.net.Uri
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.session.TransferFiles
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.TRANSFER_ACCEPT_TAG
import com.barelybooting.rip.ui.TRANSFER_CANCEL_TAG
import com.barelybooting.rip.ui.TRANSFER_CLOSE_TAG
import com.barelybooting.rip.ui.TRANSFER_REFUSE_TAG
import com.barelybooting.rip.ui.TransferText
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * #9 on the device: the transfer dialogs against a scripted Telnet board on loopback, and the document code on the
 * app's own files. The system picker itself is another app and is not driven here; that step needs a hand test.
 */
class TransferDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val heard = ByteArrayOutputStream()
    @Volatile private var board: Socket? = null

    @Before
    fun connect() {
        Thread {
            runCatching {
                val s = server.accept().also { board = it }
                val buf = ByteArray(1024)
                while (true) {
                    val n = s.getInputStream().read(buf)
                    if (n < 0) break
                    synchronized(heard) { heard.write(buf, 0, n) }
                }
            }
        }.start()
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.waitForIdle()
        compose.typeInto("BBS host or IP", "127.0.0.1")
        compose.typeInto("Port", server.localPort.toString())
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitText("Connected ·", substring = true)
    }

    @After
    fun stop() {
        runCatching { board?.close() }
        server.close()
    }

    private fun say(s: String) = board!!.getOutputStream().run { write(s.toByteArray(Charsets.ISO_8859_1)); flush() }
    private fun heard() = synchronized(heard) { String(heard.toByteArray(), Charsets.ISO_8859_1) }
    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun anOfferIsAnsweredOnlyByAButton_andTheSessionGoesOn() {
        say("rz\r$ZRQINIT")
        compose.waitUntil(10_000) { shows(TRANSFER_ACCEPT_TAG) }
        Thread.sleep(1_000)
        assertFalse("the board was answered before a choice", '\u0018' in heard())
        compose.onNodeWithTag(TRANSFER_REFUSE_TAG).performClick()
        compose.waitUntil(10_000) { heard().contains("\u0018".repeat(8)) }
        assertFalse(shows(TRANSFER_ACCEPT_TAG))
        compose.onNodeWithTag(DISCONNECT_TAG).assertExists()
        assertTrue(compose.textVisible("Connected ·", substring = true))
    }

    @Test
    fun receiveThenCancel_endsWithAPlainMessage() {
        say(ZRQINIT)
        compose.waitUntil(10_000) { shows(TRANSFER_ACCEPT_TAG) }
        compose.onNodeWithTag(TRANSFER_ACCEPT_TAG).performClick()
        compose.waitUntil(10_000) { heard().contains("**\u0018B01") }
        compose.onNodeWithTag(TRANSFER_CANCEL_TAG).performClick()
        compose.waitUntil(10_000) { shows(TRANSFER_CLOSE_TAG) }
        assertTrue(compose.textVisible("You cancelled the transfer.", substring = true))
        compose.onNodeWithTag(TRANSFER_CLOSE_TAG).performClick()
        compose.waitUntil(10_000) { !shows(TRANSFER_CLOSE_TAG) }
    }

    @Test
    fun aBoardReadyToReceive_offersTheFileChoice() {
        say(ZRINIT)
        compose.awaitText(TransferText.UPLOAD_TITLE)
        compose.onNodeWithText(TransferText.CHOOSE_UPLOAD).assertExists()
        compose.onNodeWithTag(TRANSFER_REFUSE_TAG).performClick()
    }

    @Test
    fun documentsAreWrittenReadAndMeasured() {
        val f = File(appContext.filesDir, "transfer-test.bin").apply { writeBytes(ByteArray(10) { 9 }) }
        try {
            val files = TransferFiles(appContext)
            val uri = Uri.fromFile(f)
            val sink = files.sink(uri)
            assertTrue((sink.free ?: 0) > 0)
            assertEquals("asking for free space must not empty the document", 10L, f.length())
            sink.open()
            sink.write(byteArrayOf(1, 2, 3, 4), 3)
            sink.commit()
            assertArrayEquals(byteArrayOf(1, 2, 3), f.readBytes())
            assertArrayEquals(byteArrayOf(1, 2, 3), files.source(uri).open().use { it.readBytes() })
        } finally {
            f.delete()
        }
    }

    private companion object {
        const val ZRQINIT = "**\u0018B00000000000000\r\n\u0011"
        const val ZRINIT = "**\u0018B0100000023be50\r\n\u0011"
    }
}
