package com.barelybooting.rip.device

import android.app.UiAutomation
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.FIT_BUTTON_TAG
import com.barelybooting.rip.ui.KEYBOARD_BUTTON_TAG
import com.barelybooting.rip.ui.KEY_BAR_TAG
import com.barelybooting.rip.ui.SESSION_PANEL_TAG
import com.barelybooting.rip.ui.MASKED_BUTTON_TAG
import com.barelybooting.rip.ui.RipGeometry
import com.barelybooting.rip.ui.TERMINAL_TAG
import org.junit.After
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

/**
 * RC5 layout regressions (owner screenshots 04-08, rc4 on a physical phone, 2026-12-13).
 *
 * A scripted Telnet board on loopback sends what the production board sends at these moments: plain text (a
 * last-callers list), then a RIP main menu that starts with RIP_RESET_WINDOWS and a 3-line text window at the bottom
 * of the picture (the production header "!|*|1K|v0000HR9P|w0114261610|..."), then on a tap a door menu in plain text
 * after another reset. Each state is checked in portrait, with the soft keyboard up, zoomed, after Fit, and in
 * landscape:
 *  - the terminal lies below the status bar and the session controls, and above the key bar (bounds), and the
 *    screenshot shows no picture colour in the status bar or over the key bar;
 *  - the RIP menu has no text from before its reset;
 *  - the door menu's first line is at the top of the terminal, not below a blank picture;
 *  - a tap on the menu's region reaches the board, in every state (touch mapping after each viewport change).
 * Written against names that exist in rc4 too, so the same test runs on the rc4 build (where it is expected to fail).
 */
class LayoutDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val ui: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()
    @Volatile private var doorSent = false

    /** Every failed check, so one run reports all broken states (on rc4 several fail at once). */
    private val failures = mutableListOf<String>()
    private fun check(msg: String, ok: Boolean) { if (!ok) { failures += msg; log("LAYOUT FAIL $msg") } }
    private fun finish() = assertTrue("layout failures:\n" + failures.joinToString("\n"), failures.isEmpty())

    private fun mega(n: Int): String { val d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"; return "" + d[(n / 36) % 36] + d[n % 36] }
    private fun xy(vararg v: Int) = v.joinToString("") { mega(it) }

    // The menu's red button, in 640x350 RIP coordinates.
    private val btn = intArrayOf(100, 60, 300, 140)

    private val staleText = buildString {
        append("\u001b[1;36mLAST CALLERS\u001b[0m\r\n")
        for (i in 1..20) append("caller$i            Dec 12, 2026 PT\r\n")
        append("[W] write your line  any other key goes on ")
    }

    private val menu = buildString {
        append("\r\n!|*|1K|v0000HR9P|w0114261610|=00000001|W00|Y00000100\r\n")
        append("!|S0101|B0000HR9P|S0104|B" + xy(*btn) + "\r\n")          // blue screen, red button
        append("!|1M01" + xy(*btn) + "1" + "0" + "00000" + "D\r\n")     // tap the button: host text "D"
        append("!|#|#|#\r\n")
        append("Press the highlighted letters.\r\n\r\n[Main Menu] Command: ")
    }

    private val door = buildString {
        append("\r\n!|*\r\n")
        append("\u001b[1;33mDOOR MENU\u001b[0m\r\n")
        for (i in 1..20) append("[$i] Door game $i\r\n")
        append("Select: ")
    }

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            val out = c.getOutputStream()
            out.write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); out.flush()
            Thread.sleep(500)
            out.write(staleText.toByteArray(Charsets.ISO_8859_1)); out.flush()
            Thread.sleep(300)
            out.write(menu.toByteArray(Charsets.ISO_8859_1)); out.flush()
            val b = ByteArray(256)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) break
                synchronized(rx) { rx.write(b, 0, n) }
                // Only the menu tap's host text ("D") opens the door menu; Telnet option replies do not.
                if (System.getProperty("layout.door") == "1" && !doorSent && received().contains('D')) {
                    doorSent = true
                    out.write(door.toByteArray(Charsets.ISO_8859_1)); out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun stop() {
        ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        server.close()
    }

    private fun received(): String {
        val b = synchronized(rx) { rx.toByteArray() }
        val sb = StringBuilder()
        var i = 0
        while (i < b.size) {
            val v = b[i].toInt() and 255
            if (v == 255) { i += 3; continue }
            if (v != 0) sb.append(v.toChar())
            i++
        }
        return sb.toString()
    }

    private fun shot(name: String): Bitmap {
        compose.waitForIdle()
        Thread.sleep(1_200)
        val bmp = requireNotNull(ui.takeScreenshot()) { "no screenshot" }
        val dir = File(appContext.filesDir, "layout-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        log("LAYOUT screenshot $name ${bmp.width}x${bmp.height}")
        return bmp
    }

    private fun near(c: Int, rgb: Int): Boolean {
        fun ch(v: Int, s: Int) = (v shr s) and 255
        return listOf(16, 8, 0).all { kotlin.math.abs(ch(c, it) - ch(rgb, it)) <= 24 }
    }

    private fun count(bmp: Bitmap, r: Rect, rgb: Int, step: Int = 3): Int {
        var n = 0
        val x0 = r.left.toInt().coerceIn(0, bmp.width); val x1 = r.right.toInt().coerceIn(0, bmp.width)
        val y0 = r.top.toInt().coerceIn(0, bmp.height); val y1 = r.bottom.toInt().coerceIn(0, bmp.height)
        var y = y0
        while (y < y1) { var x = x0; while (x < x1) { if (near(bmp.getPixel(x, y), rgb)) n++; x += step }; y += step }
        return n
    }

    private fun statusBarBottom(): Int {
        var top = 0
        compose.activityRule.scenario.onActivity { a ->
            top = ViewCompat.getRootWindowInsets(a.window.decorView)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        }
        return top
    }

    private fun terminal(): Rect = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().boundsInWindow
    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow

    /** Screen position of a 640x350 RIP point, with the picture filling the terminal from its top (one screen). */
    private fun ripPoint(x: Int, y: Int): Offset {
        val t = terminal()
        val d = RipGeometry.box(t.width, t.height, false)
        return Offset(t.left + d.left + (x + 0.5f) * d.width / 640f, t.top + d.top + (y + 0.5f) * d.height / 350f)
    }

    private fun description(): String =
        compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ") ?: ""

    private val blue = 0x0000AA
    private val red = 0xAA0000
    private val yellow = 0xFFFF55

    /** Layout checks for one state. [portrait]: the controls sit above the terminal and the key bar below it. */
    private fun checkMenu(label: String, portrait: Boolean) {
        val bmp = shot(label)
        val t = terminal()
        val sb = statusBarBottom()
        log("LAYOUT $label terminal=$t statusBar=$sb screen=${bmp.width}x${bmp.height}")
        // Landscape is full screen: the bar is hidden, though Android 10 still reports its height.
        if (portrait) check("$label: terminal top ${t.top} under the status bar ($sb)", t.top >= sb - 1)
        if (portrait) {
            // Order, top to bottom: terminal, status line with Disconnect, controls (Password among them), key bar.
            val disc = bounds(DISCONNECT_TAG)
            val masked = bounds(MASKED_BUTTON_TAG)
            check("$label: terminal bottom ${t.bottom} over the controls (Disconnect top ${disc.top})", t.bottom <= disc.top + 1)
            check("$label: Disconnect ${disc.bottom} over the key bar (Password top ${masked.top})", disc.bottom <= masked.top + 1)
            check("$label: terminal bottom ${t.bottom} over the key bar (Password top ${masked.top})", t.bottom <= masked.top + 1)
            // Aspect-fitted: never taller than the picture's own 4:3 shape.
            val slot = com.barelybooting.rip.ui.SessionControls.slotHeight(t.width, com.barelybooting.rip.ui.ScreenMode.PICTURE)
            check("$label: terminal ${t.height} taller than its 4:3 slot $slot (black band below the picture)", t.height <= slot + 2f)
            // Screenshot: no picture blue in the status bar, none from the controls down to the key bar.
            check("$label: picture drawn under the status bar", count(bmp, Rect(0f, 0f, bmp.width.toFloat(), sb.toFloat()), blue) == 0)
            check("$label: picture drawn over the controls or key bar", count(bmp, Rect(0f, disc.top, bmp.width.toFloat(), masked.bottom), blue) == 0)
        }
        check("$label: terminal inside the screen: $t", t.left >= -1 && t.right <= bmp.width + 1 && t.bottom <= bmp.height + 1)
        // The red button is where the tap will land.
        val p = ripPoint(200, 100)
        check("$label: no red button at $p", p.x.toInt() in 0 until bmp.width && p.y.toInt() in 0 until bmp.height && near(bmp.getPixel(p.x.toInt(), p.y.toInt()), red))
        // No text from before the menu's RIP_RESET_WINDOWS.
        check("$label: stale text under the RIP menu", !description().contains("LAST CALLERS"))
    }

    private fun tapButton(label: String) {
        val before = received().count { it == 'D' }
        val t = terminal()
        val p = ripPoint(200, 100)
        compose.onNodeWithTag(TERMINAL_TAG).performTouchInput { click(Offset(p.x - t.left, p.y - t.top)) }
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end && received().count { it == 'D' } == before) Thread.sleep(100)
        check("$label: tap on the RIP button did not reach the board", received().count { it == 'D' } == before + 1)
    }

    /**
     * Raises the soft keyboard: the Keyboard button first; if no IME shows within 5 s (seen on these emulators after a
     * Telnet connect, rc4 and rc5 alike), Compose mode and a tap on the text field, which always raises it.
     */
    private fun raiseKeyboard(label: String): Boolean {
        compose.onNodeWithTag(KEYBOARD_BUTTON_TAG).performClick()
        var end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && !imeShown()) Thread.sleep(100)
        if (!imeShown()) {
            log("LAYOUT $label: Keyboard button raised no IME; using Compose mode's text field")
            compose.openTools()
            compose.onNodeWithTag(com.barelybooting.rip.ui.INPUT_MODE_TAG).performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(com.barelybooting.rip.ui.INPUT_TAG).performClick()
            end = System.currentTimeMillis() + 8000
            while (System.currentTimeMillis() < end && !imeShown()) Thread.sleep(100)
        }
        Thread.sleep(1000)
        return imeShown()
    }

    private fun connect() {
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
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end && !description().contains("Main Menu")) Thread.sleep(100)
        com.barelybooting.rip.device.lab.hideIme()
        Thread.sleep(800)
    }

    @Test
    fun ripMenuAfterText_portraitKeyboardZoomFitLandscape() {
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        connect()
        checkMenu("menu-portrait", portrait = true)
        tapButton("menu-portrait")

        // Keyboard up over the RIP menu.
        if (raiseKeyboard("menu")) {
            checkMenu("menu-portrait-keyboard", portrait = true)
            tapButton("menu-portrait-keyboard")
        } else {
            log("LAYOUT keyboard state could not be reached (no IME shown)")
        }
        com.barelybooting.rip.device.lab.hideIme()
        waitForImeHidden()
        compose.openTools()
        if (compose.onNodeWithTag(com.barelybooting.rip.ui.INPUT_MODE_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription) == com.barelybooting.rip.ui.MODE_COMPOSE_STATE) {
            compose.openTools()
            compose.onNodeWithTag(com.barelybooting.rip.ui.INPUT_MODE_TAG).performClick()
        }
        compose.onNodeWithTag(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG).performClick()   // closes the panel again
        Thread.sleep(800)

        // Zoomed, then Fit.
        val t = terminal()
        compose.onNodeWithTag(TERMINAL_TAG).performTouchInput {
            pinch(Offset(t.width * 0.45f, t.height * 0.5f), Offset(t.width * 0.2f, t.height * 0.5f),
                Offset(t.width * 0.55f, t.height * 0.5f), Offset(t.width * 0.8f, t.height * 0.5f), 400)
        }
        compose.waitForIdle()
        shot("menu-portrait-zoomed")
        compose.onNodeWithTag(FIT_BUTTON_TAG).performClick()
        compose.waitForIdle()
        checkMenu("menu-portrait-fit", portrait = true)
        tapButton("menu-portrait-fit")

        // Landscape.
        ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
        compose.waitUntil(10_000) { compose.onRoot().fetchSemanticsNode().size.let { it.width > it.height } }
        Thread.sleep(1_500)
        checkMenu("menu-landscape", portrait = false)
        tapButton("menu-landscape")
        finish()
    }

    /**
     * rc6, owner: "going between touch navigation while on RIP and back to keyboard when it's ANSI" was awkward.
     * RIP menu: keyboard down and the key bar at the bottom of the screen (no empty band under it, screenshots 08-12).
     * The keyboard raise for the text door is checked by rc6/follow.sh with real touches (see below).
     */
    @Test
    fun keyboardFollowsScreen_andKeysSitAtTheBottom() {
        System.setProperty("layout.door", "1")
        try {
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            connect()
            Thread.sleep(2_000)
            val bmp = shot("follow-menu")
            check("follow: keyboard up over the RIP menu", !imeShown())
            val masked = bounds(MASKED_BUTTON_TAG)
            val t = terminal()
            log("LAYOUT follow menu terminal=$t keys=$masked screen=${bmp.height}")
            // 1.0 (owner, 2026-12-27): the session bar and the key strip sit together at the bottom of the screen, with
            // no gap between them or under them; the space above them is the black of the terminal.
            val keys = bounds(KEY_BAR_TAG)
            val panel = bounds(SESSION_PANEL_TAG)
            val disc = bounds(DISCONNECT_TAG)
            val dp = appContext.resources.displayMetrics.density
            log("LAYOUT follow panel=$panel keys=$keys disconnect=$disc")
            check("follow: controls ${panel.height / dp} dp tall", panel.height <= 100f * dp)
            check("follow: ${keys.top - disc.bottom}px between the session bar and the keys", keys.top - disc.bottom in -1f..8f * dp)
            check("follow: key strip ends at ${keys.bottom}, the controls at ${panel.bottom}", kotlin.math.abs(keys.bottom - panel.bottom) <= 1f)
            check("follow: controls end at ${panel.bottom}, not at the bottom", panel.bottom >= bmp.height - 64f * dp)
            val slot = com.barelybooting.rip.ui.SessionControls.slotHeight(t.width, com.barelybooting.rip.ui.ScreenMode.PICTURE)
            check("follow: terminal ${t.height} not aspect-fitted to $slot", kotlin.math.abs(t.height - slot) <= 2f)
            val between = bmp.getPixel(bmp.width / 2, ((t.bottom + panel.top) / 2).toInt()) and 0xFFFFFF
            check("follow: the space above the controls is not black", panel.top - t.bottom < 4f || between == 0)
            check("follow: no red button where a tap lands", near(bmp.getPixel(ripPoint(200, 100).x.toInt(), ripPoint(200, 100).y.toInt()), red))
            tapButton("follow-menu")
            var end = System.currentTimeMillis() + 8000
            while (System.currentTimeMillis() < end && !description().contains("DOOR MENU")) Thread.sleep(100)
            end = System.currentTimeMillis() + 6000
            while (System.currentTimeMillis() < end && !imeShown()) Thread.sleep(100)
            shot("follow-door-keyboard")
            // Under instrumentation these emulators never show the IME for a programmatic request (the Keyboard
            // button neither, rc4 to rc6), so the raise itself is checked with real adb touches by
            // a private adb touch script, not here. Logged, not counted.
            log("LAYOUT follow: IME after the text door = ${imeShown()} (not asserted under instrumentation)")
            finish()
        } finally {
            System.clearProperty("layout.door")
        }
    }

    @Test
    fun doorMenuAfterRipMenu_startsAtTheTop() {
        System.setProperty("layout.door", "1")
        try {
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            connect()
            shot("door-before-menu")      // also lets the first frame of the menu settle, as checkMenu does
            tapButton("door-trigger")
            val end = System.currentTimeMillis() + 8000
            while (System.currentTimeMillis() < end && !description().contains("DOOR MENU")) Thread.sleep(100)
            assertTrue("door menu never arrived", description().contains("DOOR MENU"))
            val bmp = shot("door-portrait")
            val t = terminal()
            val disc = bounds(DISCONNECT_TAG)
            val masked = bounds(MASKED_BUTTON_TAG)
            check("door: terminal over the controls", t.bottom <= disc.top + 1)
            check("door: terminal over the key bar", t.bottom <= masked.top + 1)
            // The first line, "DOOR MENU" in yellow, is in the top tenth of the terminal: no blank picture above it.
            val band = Rect(t.left, t.top, t.right, t.top + t.height * 0.10f)
            check("door: first line not at the top of the terminal (blank area above it)", count(bmp, band, yellow, 2) > 0)
            check("door: stale menu text", !description().contains("Main Menu"))

            // Keyboard up over the door menu (owner screenshot 08): nothing may overlap, and the text still starts at the top.
            if (raiseKeyboard("door")) {
                val kb = shot("door-portrait-keyboard")
                val kt = terminal()
                val kd = bounds(DISCONNECT_TAG)
                val km = bounds(MASKED_BUTTON_TAG)
                check("door+keyboard: terminal bottom ${kt.bottom} over the controls (${kd.top})", kt.bottom <= kd.top + 1)
                check("door+keyboard: controls ${kd.bottom} over the key bar (${km.top})", kd.bottom <= km.top + 1)
                check("door+keyboard: terminal bottom ${kt.bottom} over the key bar (${km.top})", kt.bottom <= km.top + 1)
                check("door+keyboard: terminal under the status bar", kt.top >= statusBarBottom() - 1)
                check("door+keyboard: first line not at the top", count(kb, Rect(kt.left, kt.top, kt.right, kt.top + kt.height * 0.12f), yellow, 2) > 0)
            } else {
                check("door+keyboard: no IME appeared (could not run this state)", false)
            }
            finish()
        } finally {
            System.clearProperty("layout.door")
        }
    }
}
