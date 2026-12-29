package com.barelybooting.rip.device

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppSettingsStore
import com.barelybooting.rip.data.AppTheme
import com.barelybooting.rip.data.BbsProfileStore
import com.barelybooting.rip.data.QuickText
import com.barelybooting.rip.data.QuickTextStore
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.TerminalFont
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.LogForm
import com.barelybooting.rip.session.LogState
import com.barelybooting.rip.session.SecretGate
import com.barelybooting.rip.session.SessionLog
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.ui.BACKUP_APPLY_TAG
import com.barelybooting.rip.ui.BACKUP_EXPORT_TAG
import com.barelybooting.rip.ui.BACKUP_PREVIEW_TAG
import com.barelybooting.rip.ui.ClassicFont
import com.barelybooting.rip.ui.QUICK_BUTTON_TAG
import com.barelybooting.rip.ui.QUICK_ITEM_TAG
import com.barelybooting.rip.ui.QUICK_REFUSED_TAG
import com.barelybooting.rip.ui.SAVE_SESSION_TAG
import com.barelybooting.rip.ui.SETTINGS_BUTTON_TAG
import com.barelybooting.rip.ui.SETTINGS_SOUND_TAG
import com.barelybooting.rip.ui.TERMINAL_TAG
import com.barelybooting.rip.ui.TerminalPaint
import com.barelybooting.rip.ui.settingsChoiceTag
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket

/**
 * The 1.0 settings, session file, quick texts and backup on a device. The system file picker belongs to another app,
 * so these tests hand the view models a file address where the picker would.
 */
@RunWith(AndroidJUnit4::class)
class App10DeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()
    @Volatile private var out: OutputStream? = null
    private val dir get() = File(appContext.filesDir, "app10-test").apply { mkdirs() }
    private var boardsBefore = emptyList<SavedBbs>()

    @Before
    fun clean() = runBlocking {
        boardsBefore = BbsProfileStore(appContext).profiles.first()
        reset()
    }

    @After
    fun restore() = runBlocking {
        reset()
        BbsProfileStore(appContext).update { boardsBefore }
        server.close()
        dir.deleteRecursively()
        Unit
    }

    private suspend fun reset() {
        AppSettingsStore(appContext).update { AppSettings() }
        QuickTextStore(appContext).update { emptyList() }
    }

    private fun sessionVm() = ViewModelProvider(compose.activity)[SessionViewModel::class.java]
    private fun await(what: String, ok: () -> Boolean) = try {
        compose.waitUntil(20_000) { ok() }
    } catch (e: Throwable) {
        throw AssertionError("timed out: $what", e)
    }
    private fun awaitTag(tag: String) = await(tag) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun settings_areStoredAndSurviveLeavingTheScreen() {
        compose.awaitHome()
        compose.onHomeNode(hasTestTag(SETTINGS_BUTTON_TAG)).performClick()
        for (tag in listOf(SETTINGS_SOUND_TAG, settingsChoiceTag(AppTheme.GREEN), settingsChoiceTag(TerminalFont.CLASSIC))) {
            compose.onNodeWithTag(tag).performScrollTo().performClick()
        }
        val want = AppSettings(sound = false, theme = AppTheme.GREEN, font = TerminalFont.CLASSIC)
        await("stored") { runBlocking { AppSettingsStore(appContext).settings.first() } == want }
        compose.onNodeWithTag(BACKUP_EXPORT_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun classicFont_drawsEveryCp437Character_andLeavesOthers() {
        val font = ClassicFont.load(appContext)
        assertNotNull(font)
        val paint = TerminalPaint(font).apply { color = Color.WHITE; isAntiAlias = false; isFilterBitmap = true }
        for (b in 33..254) {
            if (b == 127) continue
            val bmp = Bitmap.createBitmap(14, 24, Bitmap.Config.ARGB_8888)
            assertTrue(font!!.draw(Canvas(bmp), Ansi.CP[b], 0f, 0f, 14f, 24f, paint))
            val px = IntArray(14 * 24).also { bmp.getPixels(it, 0, 14, 0, 0, 14, 24) }
            assertTrue("byte $b is blank", px.any { it != 0 })
            if (b == 0xDB) assertTrue("the full block has gaps", px.all { it == Color.WHITE })
        }
        assertFalse(font!!.draw(Canvas(Bitmap.createBitmap(14, 24, Bitmap.Config.ARGB_8888)), '\u4E2D', 0f, 0f, 14f, 24f, paint))
    }

    private fun connect() {
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            out = c.getOutputStream()
            board("\u001b[2J\u001b[HWelcome\r\nHandle: ")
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
        onScreen("Handle:")
    }

    private fun board(s: String) = out!!.run { write(s.toByteArray(Charsets.ISO_8859_1)); flush() }
    private fun onScreen(s: String) = await("'$s' on screen") {
        compose.onAllNodesWithTag(TERMINAL_TAG).fetchSemanticsNodes().any { it.config.toString().contains(s) }
    }
    private fun got() = synchronized(rx) { String(rx.toByteArray(), Charsets.ISO_8859_1) }

    @Test
    fun aSessionFile_hasTheBoardsText_andNoEchoedPassword() {
        val secret = "hunter2-NOT-REAL"
        connect()
        val vm = sessionVm()
        val file = File(dir, "session.txt")
        compose.runOnUiThread { vm.startSaving(Uri.fromFile(file), LogForm.TEXT) }
        await("saving") { vm.saving.value is LogState.Saving }
        compose.openTools()
        compose.onNodeWithTag(SAVE_SESSION_TAG).assertIsDisplayed()
        board("\r\nBefore\r\nPassword: ")
        onScreen("Password:")
        await("paused") { (vm.saving.value as? LogState.Saving)?.paused == true }
        compose.runOnUiThread { vm.sendMasked("$secret\r") }
        await("password sent") { secret in got() }
        board("$secret\r\nMenu: ")
        onScreen("Menu:")
        Thread.sleep(SecretGate.SETTLE_MS + 200)
        compose.runOnUiThread { vm.sendRaw("m") }
        board("After\r\n")
        onScreen("After")
        compose.runOnUiThread { vm.stopSaving() }
        await("ended") { vm.saving.value is LogState.Ended }
        val text = file.readText()
        assertFalse(text, secret in text)
        assertTrue(text, "Before" in text && "After" in text && SessionLog.NOT_SAVED in text)
        assertEquals(null, (vm.saving.value as LogState.Ended).fault)
    }

    @Test
    fun aQuickText_isSentWithATap_butNotAtAPasswordQuestion() {
        runBlocking { QuickTextStore(appContext).update { listOf(QuickText("q", "", "guest42", true, null)) } }
        connect()
        val vm = sessionVm()
        compose.openTools()
        compose.onNodeWithTag(QUICK_BUTTON_TAG).performClick()
        awaitTag(QUICK_ITEM_TAG)
        compose.onNodeWithTag(QUICK_ITEM_TAG).performClick()
        await("sent") { "guest42\r" in got() }
        board("\r\nPassword: ")
        onScreen("Password:")
        compose.openTools()
        compose.onNodeWithTag(QUICK_BUTTON_TAG).performClick()
        awaitTag(QUICK_REFUSED_TAG)
        assertTrue(compose.onAllNodesWithTag(QUICK_ITEM_TAG).fetchSemanticsNodes().isEmpty())
        var sent = true
        compose.runOnUiThread { sent = vm.sendQuick(QuickText("q", "", "guest42", true, null)) }
        assertFalse(sent)
        assertEquals(1, Regex("guest42").findAll(got()).count())
    }

    @Test
    fun backup_writesAFile_andRestoreShowsItBeforeApplying() {
        val ssh = SavedBbs("keep", "Mine", "bbs.example", 22, true, GraphicsMode.RIP_154, "guest", appIdentity = true)
        val boards = BbsProfileStore(appContext)
        runBlocking { boards.update { listOf(ssh) } }
        compose.awaitHome()
        compose.onHomeNode(hasTestTag(SETTINGS_BUTTON_TAG)).performClick()
        compose.waitForIdle()
        val vm = ViewModelProvider(compose.activity)[com.barelybooting.rip.session.BackupViewModel::class.java]
        val file = File(dir, "backup.txt")
        compose.runOnUiThread { vm.exportTo(Uri.fromFile(file)) }
        await("exported") { vm.state.value is com.barelybooting.rip.session.BackupState.Exported }
        // The same board as Telnet: shown, added beside the SSH one, and only after Restore.
        file.writeText(file.readText().replace("\t22\tssh\tRIP_154\tguest", "\t23\ttelnet\tRIP_154\t"))
        compose.runOnUiThread { vm.readFrom(Uri.fromFile(file)) }
        awaitTag(BACKUP_PREVIEW_TAG)
        assertTrue(compose.textVisible("Adds 1 board", substring = true))
        assertTrue(compose.textVisible("already saved with SSH", substring = true))
        assertEquals(listOf(ssh), runBlocking { boards.profiles.first() })
        compose.onNodeWithTag(BACKUP_APPLY_TAG).performClick()
        await("applied") { runBlocking { boards.profiles.first() }.size == 2 }
        val now = runBlocking { boards.profiles.first() }
        assertEquals(ssh, now[0])
        assertFalse(now[1].ssh)
        // The outcome is the last line of the settings. It must not appear below the edge of the screen.
        val done = hasText("Added 1 board", substring = true)
        await("outcome in full view") {
            compose.onAllNodes(done).fetchSemanticsNodes().singleOrNull()?.let { it.boundsInWindow.height >= it.size.height - 1 } == true
        }
    }

    /** A Telnet board never had a host key, so its delete question does not say that one is kept. */
    @Test
    fun deleteQuestion_namesAHostKeyOnlyForSsh() {
        val boards = listOf(
            SavedBbs("s", "Safe", "bbs.example", 22, true, GraphicsMode.RIP_154, "guest"),
            SavedBbs("t", "Plain", "bbs.example", 23, false, GraphicsMode.RIP_154),
        )
        runBlocking { BbsProfileStore(appContext).update { boards } }
        compose.awaitHome()
        for (b in boards) {
            compose.onHomeNode(hasContentDescription("More for ${b.name}")).performClick()
            compose.onNodeWithText("Delete…").performClick()
            compose.awaitText("Delete ${b.name}?")
            assertEquals(b.ssh, compose.textVisible("SSH host key", substring = true))
            compose.onNode(hasText("Cancel")).performClick()
        }
    }

    /** A keyboard the user lowered stays down when they leave the app and return: the window never asks for it. */
    @Test
    fun returningToTheApp_doesNotRaiseTheKeyboard() {
        val state = compose.activity.window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED, state)
    }

    /** A line dropped at a password prompt: the bar says that it dropped, not how to type the password. */
    @Test
    fun dropAtAPasswordPrompt_isSaid() {
        connect()
        out!!.apply { write("\r\nPassword: ".toByteArray()); flush() }
        compose.awaitText("Password prompt", substring = true)
        out!!.close()
        compose.awaitText("Remote disconnected", substring = true)
        assertFalse(compose.textVisible("Password prompt", substring = true))
    }

    /** The real terminal view, drawn by the phone's graphics chip: art of solid blocks has no lines between its rows. */
    @Test
    fun blockArt_hasNoLinesBetweenItsRows() {
        connect()
        board("\u001b[0;34;40m\u001b[2J\u001b[H" + (1..20).joinToString("") { "\u001b[$it;1H" + "\u00DB".repeat(80) } + "\u001b[23;1Hready")
        onScreen("ready")
        compose.waitForIdle()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val b = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().boundsInWindow
        val x = b.center.x.toInt()
        val column = (b.top.toInt() until b.bottom.toInt()).map { shot.getPixel(x, it) }
        val blue = column[6]
        val end = column.indexOfLast { it == blue }
        assertTrue("art is ${end + 1} pixels high", end > 200)
        assertEquals("other colours inside the art", emptyList<Int>(), (3..end).filter { column[it] != blue })
    }
}
