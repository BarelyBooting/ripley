package com.barelybooting.rip.device.lab

import android.app.UiAutomation
import android.net.Uri
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.device.appContext
import com.barelybooting.rip.device.awaitHome
import com.barelybooting.rip.device.awaitStableBounds
import com.barelybooting.rip.device.log
import com.barelybooting.rip.device.openAddBbs
import com.barelybooting.rip.device.typeInto
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.Cells
import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.TermSize
import com.barelybooting.rip.session.TransferState
import com.barelybooting.rip.ui.ADVANCED_TAG
import com.barelybooting.rip.ui.choiceTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * The app against a real board program that has a terminal lab (graphics menu, K): the board draws pages whose right
 * result is known, and this test compares the grid cell by cell. It signs in with a throwaway account on a private
 * copy of the board, given by instrumentation arguments; without them it is could-not-run, never a pass:
 *
 *   adb reverse tcp:2424 tcp:2424
 *   -e boardPort 2424 -e boardUser NAME -e boardPassword THROWAWAY
 *
 * The resume test needs a second program that sends one file by ZMODEM (lsz) and cuts every other call halfway:
 *   -e resumePort 2425 -e resumeSha SHA-256
 */
@RunWith(AndroidJUnit4::class)
class BoardLabDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val args get() = InstrumentationRegistry.getArguments()
    private val dir get() = File(appContext.filesDir, "board-lab").apply { mkdirs() }
    private val vm get() = ViewModelProvider(compose.activity)[SessionViewModel::class.java]

    @Before
    fun prereq() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
    }

    @After
    fun tidy() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        dir.deleteRecursively()
    }

    private fun rows(): List<String> = vm.frame.value?.let { f ->
        List(f.rows) { r -> Cells.text(f.chars, f.ext, r * f.cols, (r + 1) * f.cols).trimEnd() }
    } ?: emptyList()

    private fun screen() = rows().joinToString("\n")

    private fun await(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            compose.waitForIdle()
            if (ok()) return
            Thread.sleep(100)
        }
        throw AssertionError("timed out: $what; screen:\n${screen()}; transfer ${vm.transfer.value}")
    }

    private fun type(s: String) = compose.runOnUiThread { vm.sendRaw(s) }

    private fun connect(graphics: GraphicsMode, size: TermSize, charset: Charset) {
        assumeTrue("no board given: could-not-run", args.getString("boardPort") != null && args.getString("boardUser") != null)
        dial(args.getString("boardPort")!!, graphics, size, charset)
        signIn()
    }

    private fun dial(port: String, graphics: GraphicsMode, size: TermSize, charset: Charset) {
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.typeInto("BBS host or IP", args.getString("boardHost") ?: "127.0.0.1")
        compose.typeInto("Port", port)
        hideIme()
        compose.onNodeWithTag(ADVANCED_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(graphics.label).performScrollTo().performClick()
        if (size != TermSize.S80X25) compose.onNodeWithTag(choiceTag(size)).performScrollTo().performClick()
        compose.onNodeWithTag(choiceTag(charset)).performScrollTo().performClick()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
    }

    private fun signIn() {
        await("the handle question", 40_000) { "Enter your handle" in screen() }
        type(args.getString("boardUser") + "\r")
        await("the password question") { rows().any { it.trimStart().startsWith("Password") } }
        compose.runOnUiThread { vm.sendMasked(args.getString("boardPassword") + "\r") }
        // Whatever the board shows after sign-in, one key at a time, until its main menu asks for a command.
        for (i in 0 until 30) {
            Thread.sleep(1_500)
            val s = screen()
            if (atPrompt("Main")) return
            type(if ("More?" in s) "N" else if ("(y/N)" in s || "(Y/n)" in s) "n\r" else "\r")
        }
        throw AssertionError("no main menu; screen:\n${screen()}")
    }

    private fun lastLine() = rows().lastOrNull { it.isNotBlank() } ?: ""
    private fun atPrompt(area: String) = lastLine().let { it.trimStart().startsWith("[$area") && it.trimEnd().endsWith("Command:") }

    private fun lab() {
        type("V\r"); await("graphics menu") { atPrompt("Graphics") }
        type("K\r"); await("terminal lab") { atPrompt("Terminal lab") }
    }

    private fun page(key: String, sign: String) {
        type("$key\r")
        await("page $key ($sign)") { sign in screen() }
        Thread.sleep(700)
    }

    private fun bg(row: Int, col: Int) = vm.frame.value!!.let { Ansi.argb(it.bg[row * it.cols + col]) and 0xFFFFFF }

    /** The board's editing pages: each says on screen what must be there. */
    private fun editingPages() {
        page("E", "Each second line must match")
        var r = rows()
        val pairs = (3..12 step 2).map { r[it].substring(11).trimEnd() to r[it + 1].substring(11).trimEnd() }
        assertEquals(listOf("ABCDEF", "ABCDEF", "AB  EF", "ABCDEF", "ABCDEF"), pairs.map { it.first })
        for ((should, got) in pairs) assertEquals(should, got)
        assertFalse(screen(), "WRONG" in screen())
        page("", "no gap and no WRONG")
        r = rows()
        for (n in 1..8) assertEquals("  line $n", r[2 + n])
        page("", "between the two ruled lines")
        r = rows()
        assertTrue(r[3].startsWith("---- above") && r[10].startsWith("---- below"))
        for (n in 3..8) assertEquals("  line $n", r[1 + n])
        page("", "must be hidden now")
        assertFalse(vm.frame.value!!.cursorVisible)
        type("\r"); await("cursor back") { "must show again" in screen() }
        assertTrue(vm.frame.value!!.cursorVisible)
        page("", "24 greys")
        assertEquals(0x000000, bg(5, 0)); assertEquals(0xFFFFFF, bg(10, 35))    // the cube's two ends
        assertEquals(0x080808, bg(12, 0)); assertEquals(0xEEEEEE, bg(12, 23))
        page("", "Four smooth bars")
        for ((i, full) in listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF).withIndex()) {
            assertEquals(0, bg(3 + 2 * i, 0)); assertEquals(full, bg(3 + 2 * i, 37))
        }
        type("\r"); await("lab again") { atPrompt("Terminal lab") }
        log("BOARDLAB editing pages ok")
    }

    private fun sizePage(cols: Int, rows: Int) {
        page("W", "announced $cols by $rows")
        val r = rows()
        val edge = "+" + "-".repeat(cols - 2) + "+"
        assertEquals(rows, r.size)
        assertEquals(edge, r.first()); assertEquals(edge, r.last())
        for (i in 1 until rows - 1) assertTrue("row $i: ${r[i]}", r[i].length == cols && r[i].first() == '|' && r[i].last() == '|')
        type(" "); await("lab again") { atPrompt("Terminal lab") }
        log("BOARDLAB size $cols x $rows ok")
    }

    @Test
    fun largeUtf8Screen_editingSizeAndWidths() {
        connect(GraphicsMode.ANSI_ONLY, TermSize.S132X50, Charset.UTF_8)
        lab()
        sizePage(132, 50)
        editingPages()
        page("U", "UTF-8")
        Thread.sleep(500)
        assertFalse(screen(), "this test is not sent" in screen())
        val f = vm.frame.value!!
        val top = rows().indexOfLast { it.startsWith("  ╔") }
        for (i in 0..9) {
            val at = (top + i) * f.cols + 37
            assertTrue("row $i, right edge: ${rows()[top + i]}", f.chars[at] == "╗║║║║║║║║╝"[i])
        }
        assertTrue(screen(), "日本語" in screen() && "😀🚀🎵" in screen() && "한국어" in screen())
        log("BOARDLAB utf-8 ok")
    }

    @Test
    fun classicScreen_soundTextAndFileTransfers() {
        connect(GraphicsMode.ANSI_ONLY, TermSize.S80X25, Charset.CP437)
        lab()
        sizePage(80, 25)
        editingPages()
        type("A\r"); await("sound menu") { atPrompt("Sound") }
        for (n in 2..4) {
            type("$n\r"); await("end of test $n") { "End of test $n." in screen() }
            assertFalse("music shown as text:\n${screen()}", "MFT120" in screen() || "O3L8" in screen())
        }
        type("5\r"); await("end of test 5") { "End of test 5." in screen() }
        assertEquals(screen(), 3, rows().count { it == "BEFORE, AFTER" })
        assertTrue("This line must show whole too." in rows())
        type("Q\r"); await("lab") { atPrompt("Terminal lab") }
        type("P\r"); await("protocols") { atPrompt("Protocols") }

        // XMODEM and XMODEM-1K down. XMODEM has no length, so filler may follow the file.
        for (key in listOf("1", "2")) {
            val file = File(dir, "x$key.bin")
            type("$key\r"); await("the board waits") { "Ctrl-X twice" in screen() }
            compose.runOnUiThread { vm.openTransferMenu(); vm.receiveXmodem(Uri.fromFile(file)) }
            ended("XMODEM $key")
            assertEquals(BYTES_SHA, sha(file.readBytes().copyOf(32_768)))
        }
        // YMODEM down, a batch of three: each file gets its place when the board names it.
        type("3\r"); await("the board waits") { "Ctrl-X twice" in screen() }
        compose.runOnUiThread { vm.openTransferMenu(); vm.receiveYmodem() }
        val got = linkedMapOf<String, File>()
        for (n in 0 until 3) {
            await("file ${n + 1} on offer", 40_000) { (vm.transfer.value as? TransferState.File)?.let { it.name !in got } == true }
            val f = vm.transfer.value as TransferState.File
            got[f.name] = File(dir, "y$n.bin")
            compose.runOnUiThread { vm.saveTransferTo(Uri.fromFile(got[f.name]!!), false) }
        }
        ended("YMODEM batch")
        assertEquals(listOf("LABONE.BIN", "LABTEXT.TXT", "LABBYTES.BIN"), got.keys.toList())
        assertEquals(listOf(1L, 5000L, 32768L), got.values.map { it.length() })
        assertEquals(listOf(ONE_SHA, TEXT_SHA, BYTES_SHA), got.values.map { sha(it.readBytes()) })

        // Up again: the board hashes what arrives and names its own file when every byte is right.
        val bytes = got["LABBYTES.BIN"]!!
        for ((key, protocol) in listOf("4" to ManualProtocol.XMODEM, "5" to ManualProtocol.XMODEM, "6" to ManualProtocol.YMODEM)) {
            type("$key\r"); await("the board waits") { "Ctrl-X twice" in screen() }
            compose.runOnUiThread { vm.openTransferMenu(); vm.uploadWith(protocol, listOf(Uri.fromFile(bytes))) }
            ended("upload $key")
            await("the board's verdict") { "That is the board's LABBYTES.BIN, byte for byte." in screen() }
            await("protocols") { atPrompt("Protocols") }
        }
    }

    @Test
    fun aDownloadCutByADroppedCall_goesOnFromTheKeptPart() {
        val port = args.getString("resumePort")
        val sha = args.getString("resumeSha")
        assumeTrue("no resume board given: could-not-run", port != null && sha != null)
        val first = File(dir, "cut.bin")
        dial(port!!, GraphicsMode.ANSI_ONLY, TermSize.S80X25, Charset.CP437)
        await("the offer") { vm.transfer.value is TransferState.Offer }
        compose.runOnUiThread { vm.acceptDownload() }
        await("the file") { vm.transfer.value is TransferState.File }
        assertEquals(null, (vm.transfer.value as TransferState.File).keptBytes)
        compose.runOnUiThread { vm.saveTransferTo(Uri.fromFile(first), false) }
        await("the call drops", 60_000) { vm.transfer.value is TransferState.Ended }
        val cut = vm.transfer.value as TransferState.Ended
        assertTrue("$cut", cut.fault != null && (cut.keep ?: 0) > 500_000)
        compose.runOnUiThread { vm.keepPartialDownload() }
        await("kept") { (vm.transfer.value as? TransferState.Ended)?.keep == null }
        compose.runOnUiThread { vm.dismissTransfer() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitHome()

        val whole = File(dir, "whole.bin")
        dial(port, GraphicsMode.ANSI_ONLY, TermSize.S80X25, Charset.CP437)
        await("the second offer") { vm.transfer.value is TransferState.Offer }
        compose.runOnUiThread { vm.acceptDownload() }
        await("the file again") { vm.transfer.value is TransferState.File }
        val kept = (vm.transfer.value as TransferState.File).keptBytes
        assertEquals(cut.keep, kept)
        compose.runOnUiThread { vm.saveTransferTo(Uri.fromFile(whole), true) }
        await("the rest arrives", 90_000) { vm.transfer.value is TransferState.Ended }
        assertEquals(null, (vm.transfer.value as TransferState.Ended).fault)
        compose.runOnUiThread { vm.dismissTransfer() }
        assertEquals(sha, sha(whole.readBytes()))
        await("the board goes on") { "DONE" in screen() }
        // The board counts the bytes on the line the second time. ZMODEM's escapes make them about a quarter more than
        // the file's own (1.26 here): the rest of the file stays under 1.35 times itself, the whole file does not.
        val sent = Regex("DONE (\\d+) bytes").find(screen())!!.groupValues[1].toLong()
        assertTrue("sent $sent after keeping $kept of ${whole.length()}", sent < (whole.length() - kept!!) * 1.35)
        log("BOARDLAB resume ok, kept $kept, second call sent $sent of ${whole.length()}")
    }

    /** A cell as it is seen: blocks and blanks are only their two halves' colours. */
    private fun seen(row: Int, col: Int): String {
        val f = vm.frame.value!!
        val i = row * f.cols + col
        val fg = Ansi.argb(f.fg[i])
        val bg = Ansi.argb(f.bg[i])
        return when {
            fg == bg || f.chars[i] == ' ' -> "$bg/$bg"
            f.chars[i] == '\u2588' -> "$fg/$fg"
            f.chars[i] == '\u2580' -> "$fg/$bg"
            f.chars[i] == '\u2584' -> "$bg/$fg"
            else -> "${f.chars[i]} $fg $bg"
        }
    }

    /** The board's ANSI cards draw every picture twice, 11 rows apart: the two must look the same. */
    private fun ansiCards(tag: String) {
        type("G\r")
        val wrong = ArrayList<String>()
        var of = 1
        var n = 1
        while (n <= of) {
            await("card $n", 30_000) { rows()[0].startsWith("$n of ") && rows().any { "Press any key" in it || "any key" in it.lowercase() } }
            Thread.sleep(400)
            of = rows()[0].substringAfter(" of ").substringBefore(":").toInt()
            val bad = (2..10).flatMap { r -> (0 until 80).filter { seen(r, it) != seen(r + 11, it) }.map { r to it } }
            if (bad.isNotEmpty()) wrong += "${rows()[0]}: ${bad.size} cells, first ${bad.first()}\n${screen()}"
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b ->
                File(appContext.getExternalFilesDir(null), "card-$tag-%02d.png".format(n)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
            type(" ")
            n++
        }
        await("lab again") { atPrompt("Terminal lab") }
        assertEquals("", wrong.joinToString("\n"))
        assertTrue("only $of cards", of >= 18)
        log("BOARDLAB $of ansi cards ok, $tag")
    }

    @Test
    fun ansiCards_cp437() {
        connect(GraphicsMode.ANSI_ONLY, TermSize.S80X25, Charset.CP437)
        lab()
        ansiCards("cp437")
    }

    @Test
    fun ansiCards_utf8() {
        connect(GraphicsMode.ANSI_ONLY, TermSize.S80X25, Charset.UTF_8)
        lab()
        ansiCards("utf8")
    }

    private fun ended(what: String) {
        await("$what ends", 90_000) { vm.transfer.value is TransferState.Ended }
        val e = vm.transfer.value as TransferState.Ended
        assertEquals(what, null, e.fault)
        compose.runOnUiThread { vm.dismissTransfer() }
        await("protocols after $what", 40_000) { atPrompt("Protocols") }
        assertTrue(screen(), "The transfer finished." in screen())
        log("BOARDLAB $what ok, ${e.files} files, filler ${e.filler}")
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun shot(name: String) {
        val b = vm.frame.value?.bitmap ?: throw AssertionError("no picture at $name; screen:\n${screen()}")
        File(appContext.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { whole ->
            File(appContext.getExternalFilesDir(null), "$name-phone.png").outputStream().use { whole.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals("$name: the picture is the 2.0 canvas", 640 to 480, b.width to b.height)
        val px = IntArray(640 * 480).also { b.getPixels(it, 0, 640, 0, 0, 640, 480) }
        assertTrue("$name: only ${px.toSet().size} colours", px.toSet().size > 24)
        log("BOARDLAB rip2 $name ${px.toSet().size} colours")
    }

    private fun tapPicture(x: Int, y: Int) = compose.runOnUiThread { vm.tap(x, y) }

    /** The board's RIPscrip 2.0 screens, drawn by the app over a real call, and every box of its test page touched. */
    @Test
    fun rip2_menusAndTestPageOverARealCall() {
        connect(GraphicsMode.RIP_20, TermSize.S80X25, Charset.CP437)
        type("V\r"); await("graphics menu") { atPrompt("Graphics") }
        type("D\r"); await("display options") { atPrompt("Display") }
        for (i in 0 until 6) {
            if (rows().any { "Mode (now: RIP" in it }) break
            type("M\r"); Thread.sleep(1_500)
        }
        log("BOARDLAB rip2 display:\n${screen()}")
        try {
            type("Q\r"); Thread.sleep(3_000); shot("graphics")
            type("K\r"); await("terminal lab") { atPrompt("Terminal lab") } // a text menu
            type("2\r"); await("the test page") { "boxes. Touch one" in screen() }
            Thread.sleep(1_500); shot("lab")
            for ((x, y, word) in listOf(Triple(356, 308, "CORNER"), Triple(447, 308, "SMALL"), Triple(240, 311, "BUTTON"), Triple(400, 366, "ROUND"))) {
                tapPicture(x, y); await("the answer to $word") { "Received $word." in screen() }
            }
            assertTrue(screen(), "4 of 4 boxes" in screen())
            shot("lab-touched")
            tapPicture(240, 366); await("the page ends") { "boxes. Touch one" !in lastLine() }
            Thread.sleep(2_000)
            type("Q\r"); Thread.sleep(2_500); type("M\r"); Thread.sleep(3_000); shot("main")
            log("BOARDLAB rip2 main text:\n${screen()}")
        } finally {
            log("BOARDLAB rip2 last:\n${screen()}")
        }
    }

    private companion object {
        const val ONE_SHA = "452ba1ddef80246c48be7690193c76c1d61185906be9401014fe14f1be64b74f"
        const val TEXT_SHA = "7be30fe2f474180d1771af695837f251a6187f2f13dc0b6537d2f919bdcf03a5"
        const val BYTES_SHA = "d7d446bfbbfe47f7ced54da4af0e731eac382b0379811d5d986f6f5c2b864451"
    }
}
