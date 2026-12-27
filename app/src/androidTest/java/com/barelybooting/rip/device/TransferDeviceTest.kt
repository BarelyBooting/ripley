package com.barelybooting.rip.device

import android.net.Uri
import androidx.compose.ui.test.assertIsSelected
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
import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.session.PartialFiles
import com.barelybooting.rip.session.PartialKey
import com.barelybooting.rip.session.TransferFiles
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.TRANSFER_ACCEPT_TAG
import com.barelybooting.rip.ui.TRANSFER_BUTTON_TAG
import com.barelybooting.rip.ui.TRANSFER_CANCEL_TAG
import com.barelybooting.rip.ui.TRANSFER_CLOSE_TAG
import com.barelybooting.rip.ui.TRANSFER_MENU_CLOSE_TAG
import com.barelybooting.rip.ui.TRANSFER_MENU_RECEIVE_TAG
import com.barelybooting.rip.ui.TRANSFER_PROTOCOL_TAG
import com.barelybooting.rip.ui.TRANSFER_REFUSE_TAG
import com.barelybooting.rip.ui.TRANSFER_SAVE_ALL_TAG
import com.barelybooting.rip.ui.TRANSFER_SKIP_TAG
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

    /** XMODEM and YMODEM have no start of their own: the button, a protocol, a direction, and only then an answer. */
    @Test
    fun theTransferMenuStartsYmodemByHand_andCancelEndsIt() {
        compose.openTools()
        compose.onNodeWithTag(TRANSFER_BUTTON_TAG).performClick()
        compose.waitUntil(10_000) { shows(TRANSFER_MENU_RECEIVE_TAG) }
        compose.onNodeWithTag(TRANSFER_MENU_CLOSE_TAG).performScrollTo().performClick()
        compose.waitUntil(10_000) { !shows(TRANSFER_MENU_RECEIVE_TAG) }
        assertFalse("the menu alone sends nothing", 'C' in heard())
        compose.openTools()
        compose.onNodeWithTag(TRANSFER_BUTTON_TAG).performClick()
        compose.waitUntil(10_000) { shows(TRANSFER_MENU_RECEIVE_TAG) }
        compose.onNodeWithTag(TRANSFER_PROTOCOL_TAG + ManualProtocol.XMODEM.name).performScrollTo().performClick()
        compose.onNodeWithTag(TRANSFER_PROTOCOL_TAG + ManualProtocol.YMODEM.name).performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag(TRANSFER_MENU_RECEIVE_TAG).performScrollTo().performClick()
        compose.waitUntil(10_000) { heard().endsWith("C") }
        // The header of a batch of two: the one-folder choice is there and "Skip" is not.
        // This is Telnet, so a 255 byte in the block goes out twice, as every board sends it.
        val header = ymodemHeader("GAME.ZIP\u0000300 0 0 0 2 900").flatMap { if (it == (-1).toByte()) listOf(it, it) else listOf(it) }
        board!!.getOutputStream().run { write(header.toByteArray()); flush() }
        compose.waitUntil(10_000) { shows(TRANSFER_SAVE_ALL_TAG) }
        assertTrue(compose.textVisible("GAME.ZIP", substring = true))
        assertFalse(shows(TRANSFER_SKIP_TAG))
        compose.onNodeWithTag(TRANSFER_CANCEL_TAG).performScrollTo().performClick()
        compose.waitUntil(10_000) { shows(TRANSFER_CLOSE_TAG) }
        assertTrue(heard().contains("\u0018".repeat(8)))
    }

    /** SOH, block 0, 128 bytes, CRC-16: written out here so the test does not depend on the code it tests. */
    private fun ymodemHeader(info: String): ByteArray {
        val body = info.toByteArray(Charsets.ISO_8859_1).copyOf(128)
        var crc = 0
        for (b in body) {
            crc = crc xor ((b.toInt() and 255) shl 8)
            repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xffff }
        }
        return byteArrayOf(1, 0, -1) + body + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    @Test
    fun unfinishedDownloadsLiveInTheAppsOwnStorageAndCanBeCleared() {
        val dir = File(appContext.filesDir, "partial-device-test")
        val store = PartialFiles(dir)
        try {
            val key = PartialKey("a.zip".toByteArray(), 100, "0")
            store.forBoard("h").start(key)!!.let { it.write(ByteArray(40), 40); assertTrue(it.keep()) }
            assertEquals(40L, PartialFiles(dir).forBoard("h").find(key))
            assertTrue(store.clear())
            assertEquals(null, store.forBoard("h").find(key))
        } finally {
            dir.deleteRecursively()
        }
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
