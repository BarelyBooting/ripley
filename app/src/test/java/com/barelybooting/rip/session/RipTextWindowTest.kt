package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.RipMux
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * RC5 (2026-12-13): text and RIP graphics composed as one screen (RIPscrip 1.54).
 *
 * Owner screenshot 07: last-callers and oneliners text from before the RIP main menu still showed under it. The
 * production stream for that transition (a private production capture, not published) sends
 * "!|*|1K|v0000HR9P|w0114261610|..." before the menu. RIP_RESET_WINDOWS clears the screen, text included, so the
 * board was right and the app was wrong: its text grid never saw the reset.
 */
class RipTextWindowTest {

    /** The same wiring as SessionViewModel.init: mux -> (Ansi grid, RIP tracker); the tracker clears the grid. */
    private class Screen {
        val ansi = Ansi { }
        val tw = RipTextWindow { CLEAR_TEXT.forEach { ansi.accept(it.code) } }
        val mux = RipMux("RIPSCRIP015410", { ansi.accept(it) }, { tw.feed(it) }, { })

        fun feed(bytes: ByteArray, split: Int = bytes.size) {
            var i = 0
            while (i < bytes.size) {
                val end = minOf(bytes.size, i + split)
                for (k in i until end) mux.accept(bytes[k].toInt() and 255)
                mux.flush()          // SessionViewModel flushes after every network read
                i = end
            }
        }

        fun text(): String = String(ansi.chars).chunked(80).joinToString("\n") { it.trimEnd() }.trimEnd()
    }

    private fun b(s: String) = s.toByteArray(StandardCharsets.ISO_8859_1)

    // The RIP header the production board sends before its main menu (2026-12-13 capture), cut after the text window.
    private val menuHeader = "!|*|1K|v0000HR9P|w0114261610|=00000001|W00|Y00000100\r\n"

    private val transition =
        "LAST CALLERS\r\nolder caller    Dec 12\r\n\r\nONELINERS\r\nan old line\r\n" +
            "[W] write your line  any other key goes on \r\n\r\n" +
            menuHeader +
            "!|c0E|@5489Click a button or type its letter.\r\n!|#|#|#\r\n" +
            "Press the highlighted letters. ? for the full menu.\r\n\r\n[Main Menu] Command: "

    @Test
    fun resetWindowsClearsTheTextFromBeforeTheMenu() {
        for (split in listOf(1, 3, 7, 64, Int.MAX_VALUE)) {
            val s = Screen()
            s.feed(b(transition), split)
            val t = s.text()
            assertFalse(t.contains("ONELINERS"), "split $split: stale text survived the reset:\n$t")
            assertFalse(t.contains("older caller"), "split $split")
            assertTrue(t.startsWith("Press the highlighted letters."), "split $split:\n$t")
            assertTrue(t.contains("[Main Menu] Command:"), "split $split")
            assertEquals(2, s.ansi.y, "split $split: cursor row")
        }
    }

    @Test
    fun textWindowFromTheBoardIsTheBottomStrip() {
        val s = Screen()
        s.feed(b(menuHeader))
        val w = s.tw.window
        // MegaNum 01,14,26,16 = cells 1,40 to 78,42 in the 8x8 font: pixels 8,320 to 631,343, 78 x 3 cells.
        assertEquals(RipTextWindow.Window(8, 320, 631, 343, cols = 78, rows = 3), w)
    }

    @Test
    fun eraseWindowClearsTextAndPlainResetGivesFullScreen() {
        val s = Screen()
        s.feed(b(menuHeader + "some text\r\nmore\r\n"))
        s.feed(b("!|e\r\n"))
        assertEquals("", s.text())
        assertNotNull(s.tw.window, "erase keeps the window")
        s.feed(b("!|*\r\n"))
        assertNull(s.tw.window, "reset: full screen")
    }

    @Test
    fun levelOneCommandsAndTextArgumentsDoNotClear() {
        val s = Screen()
        s.feed(b("keep me\r\n"))
        // |1K is level 1 (kill mouse fields), not |*; an escaped bar inside text is not a command start.
        s.feed(b("!|1K|@0000a\\|*b|c0F\r\n"))
        assertTrue(s.text().contains("keep me"), s.text())
    }

    @Test
    fun continuedLineKeepsTheCommandWhole() {
        val s = Screen()
        // "|w" split by a backslash line continuation (RIPscrip 1.54 line continuation).
        s.feed(b("!|w0114\\\r\n261610\r\n"))
        assertEquals(RipTextWindow.Window(8, 320, 631, 343, cols = 78, rows = 3), s.tw.window)
    }

    @Test
    fun zeroWindowHidesTextAndFullWindowIsNull() {
        val s = Screen()
        s.feed(b("!|w0000000000\r\n"))
        assertTrue(s.tw.hidden)
        assertNull(s.tw.window)
        s.feed(b("!|w00001Z0Q10\r\n"))   // cells 0,0 to 71,26: smaller than the 80x43 screen
        assertNotNull(s.tw.window)
        s.feed(b("!|w0000271600\r\n"))   // cells 0,0 to 79,42 in font 0: the full screen
        assertFalse(s.tw.hidden)
        assertNull(s.tw.window)
    }

    @Test
    fun sceneCheck() {
        val black = IntArray(16) { 0xFF000000.toInt() }
        assertFalse(SceneCheck.drawn(black))
        black[5] = 0xFF0000AA.toInt()
        assertTrue(SceneCheck.drawn(black))
        assertTrue(SceneCheck.drawn(IntArray(4) { 0xFF0000AA.toInt() }), "one non-black colour counts as drawn")
        assertFalse(SceneCheck.drawn(IntArray(0)))
    }

    /** A board login (synthetic fixture, same transition as RI-J's local-board capture): after it, the grid holds only text sent after the last reset. */
    @Test
    fun boardFixtureLeavesOnlyTextAfterTheLastReset() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/fixtures/synthetic-login-rip.bin")).readBytes()
        val s = Screen()
        s.feed(bytes, 97)
        val t = s.text()
        assertFalse(t.contains("Password"), "login text before the reset survived:\n$t")
        assertTrue(t.contains("Press any key to continue"), t)
        assertNotNull(s.tw.window)
    }

    /**
     * The production capture itself, when present on this PC (it is not committed: it holds other callers' handles).
     * Run with -Dripley.prodCapture=<path to capture.bin>. Not present = skipped, and reported as could-not-run.
     */
    @Test
    fun productionCaptureMainMenuShowsNoStaleText() {
        val path = System.getProperty("ripley.prodCapture")
        assumeTrue(path != null && File(path).isFile, "production capture not supplied")
        val bytes = File(path!!).readBytes()
        val s = Screen()
        s.feed(bytes, 1024)
        val t = s.text()
        assertTrue(t.contains("[Main Menu]"), t)
        // The last lines the board sent before the menu's "!|*" (the oneliners prompt and the new-mail question).
        assertFalse(t.contains("Scan for new messages"), "text from before the menu's reset survived:\n$t")
        assertFalse(t.contains("write your line"), "text from before the menu's reset survived:\n$t")
        assertNotNull(s.tw.window)
    }
}
