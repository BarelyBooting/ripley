package com.barelybooting.rip.device

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.NativeRip
import com.barelybooting.rip.ui.RipGeometry
import com.barelybooting.rip.ui.TERMINAL_TAG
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

/** RIP scene with three RIP_MOUSE regions and one RIP_BUTTON, in 640x350 RIP space (the engine scales y by 8/7). */
internal object TouchScene {
    private const val D = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private fun mega(n: Int): String = "" + D[(n / 36) % 36] + D[n % 36]
    private fun xy(vararg v: Int) = v.joinToString("") { mega(it) }
    private fun rip(vararg c: String) = "!|" + c.joinToString("|") + "\r\n"

    /** name, x0, y0, x1, y1, host text */
    val regions = listOf(
        listOf("A", 40, 40, 240, 100, "RGN-A"),
        listOf("B", 300, 40, 500, 100, "RGN-B"),
        listOf("EDGE", 592, 300, 631, 339, "RGN-EDGE"),
    )
    val button = listOf("BTN", 40, 240, 240, 300, "BTN-HOST")

    fun bytes(): ByteArray {
        val sb = StringBuilder(rip("*", "c0F", "S0101"))
        regions.forEachIndexed { i, r ->
            val (x0, y0, x1, y1) = r.subList(1, 5).map { it as Int }
            sb.append(rip("c04", "B" + xy(x0, y0, x1, y1)))
            // RIP_MOUSE: num:2 x0 y0 x1 y1 clk:1 clr:1 res:5 text. The first lab scene omitted num, which shifted every field.
            sb.append(rip("1M" + mega(i + 1) + xy(x0, y0, x1, y1) + "1" + "0" + "00000" + r[5]))
        }
        val (x0, y0, x1, y1) = button.subList(1, 5).map { it as Int }
        sb.append(rip("1U" + xy(x0, y0, x1, y1) + "00" + "0" + "0" + "<>BTN<>" + button[5]))
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /** Engine-space (640x400) centre of a 640x350 RIP rectangle. */
    fun centre(r: List<Any>): Pair<Int, Int> {
        val x = ((r[1] as Int) + (r[3] as Int)) / 2
        val y = ((r[2] as Int) + (r[4] as Int)) / 2
        return x to y * 8 / 7
    }
}

/** Engine level: the host command for a RIP_MOUSE region comes out of drain() on every tap, not just the first. */
@RunWith(AndroidJUnit4::class)
class NativeRipTouchTest {
    @Test
    fun tapSendsHostCommand_andRegionStaysLive() {
        NativeRip.reset()
        NativeRip.feed(TouchScene.bytes())
        NativeRip.drain()
        val (x, y) = TouchScene.centre(TouchScene.regions[0])
        repeat(3) { n ->
            NativeRip.tap(x, y)
            val out = NativeRip.drain()
            assertEquals("tap $n", "RGN-A\r", out?.toString(Charsets.ISO_8859_1))
        }
        val (bx, by) = TouchScene.centre(TouchScene.button)
        NativeRip.tap(bx, by)
        assertEquals("BTN-HOST\r", NativeRip.drain()?.toString(Charsets.ISO_8859_1))
        NativeRip.tap(5, 390)  // no region here
        assertEquals(null, NativeRip.drain())
    }
}

/**
 * RIPscrip host commands write Enter as ^M (and other control keys as ^A..^Z). The BBS under test sends "R^M"; a terminal that
 * forwards the two characters literally gets "Invalid command". The Tony-visible symptom: a RIP button tap printed R^M.
 */
@RunWith(AndroidJUnit4::class)
class NativeRipCaretCommandTest {
    private fun hostFor(text: String): String? {
        val sb = StringBuilder("!|*|c0F|S0101\r\n")
        sb.append("!|1M01" + "00" + "00" + "0Z" + "0Z" + "10" + "00000" + text + "\r\n")
        NativeRip.reset()
        NativeRip.feed(sb.toString().toByteArray(Charsets.ISO_8859_1))
        NativeRip.drain()
        NativeRip.tap(10, 10)
        return NativeRip.drain()?.toString(Charsets.ISO_8859_1)
    }

    @Test
    fun caretM_becomesCarriageReturn() {
        // One Enter, not two: a second one would answer the board's next prompt with an empty line.
        assertEquals("R\r", hostFor("R^M"))
        assertEquals("R\r\r", hostFor("R^M^M"))
    }

    @Test
    fun otherCaretLetters_andPlainText_areHandled() {
        assertEquals("\u0003\u0001\r", hostFor("^C^A"))
        assertEquals("a^\r", hostFor("a^"))
        assertEquals("RGN\r", hostFor("RGN"))
    }
}

/** Compose to wire: real touch events on the terminal area reach an in-process Telnet server as the host command. */
@RunWith(AndroidJUnit4::class)
class TouchDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()
    @Volatile private var sceneSent = false

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            c.getOutputStream().apply {
                write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); flush()
                Thread.sleep(800); write(TouchScene.bytes()); flush(); sceneSent = true
            }
            val b = ByteArray(1024)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) break
                synchronized(rx) { rx.write(b, 0, n) }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { server.close() }

    /** Host text received so far, with Telnet negotiation (IAC x y) and the NUL after CR removed. */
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

    private fun awaitReceived(expected: String) {
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end && received() != expected) Thread.sleep(100)
        assertEquals(expected, received())
    }

    private fun px(r: List<Any>): Offset {
        val node = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode()
        val w = node.size.width.toFloat()
        val h = node.size.height.toFloat()
        val d = RipGeometry.box(w, h, RipGeometry.isSplit(w, h, false))
        val (x, y) = TouchScene.centre(r)
        return Offset(d.left + (x + 0.5f) * d.width / 640f, d.top + (y + 0.5f) * d.height / 400f)
    }

    @Test
    fun tapLongPressAndDragOnRipRegions() {
        // Own connect steps: the shared pressConnect() fixture prints the whole tree on failure, which throws when the
        // cleartext dialog (a second window) is up.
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
        val end = System.currentTimeMillis() + 10000
        while (!sceneSent && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue("scene not sent", sceneSent)
        Thread.sleep(1500)
        compose.waitForIdle()
        val a = px(TouchScene.regions[0])
        val b = px(TouchScene.regions[1])
        val edge = px(TouchScene.regions[2])
        val btn = px(TouchScene.button.map { it as Any })
        val area = compose.onNodeWithTag(TERMINAL_TAG)

        area.performTouchInput { click(a) }
        awaitReceived("RGN-A\r")
        area.performTouchInput { click(a) }            // same region again: must still be live
        awaitReceived("RGN-A\rRGN-A\r")
        area.performTouchInput { longClick(b) }        // held past the long-press timeout
        awaitReceived("RGN-A\rRGN-A\rRGN-B\r")
        area.performTouchInput { click(edge) }
        awaitReceived("RGN-A\rRGN-A\rRGN-B\rRGN-EDGE\r")
        area.performTouchInput { click(btn) }
        awaitReceived("RGN-A\rRGN-A\rRGN-B\rRGN-EDGE\rBTN-HOST\r")
        // A drag that starts on a region is not a click (not implemented: no RIP region needs a drag).
        area.performTouchInput { swipe(a, b, 300) }
        Thread.sleep(1000)
        assertEquals("RGN-A\rRGN-A\rRGN-B\rRGN-EDGE\rBTN-HOST\r", received())
    }
}

/**
 * 0.9.0 (owner priority High, RIP touch mapping): taps on a RIP region while the BBS keeps sending. Each new frame
 * from the BBS must not cancel a tap that is in progress, so every tap reaches the BBS as its host command.
 */
@RunWith(AndroidJUnit4::class)
class TouchWhileStreamingDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()
    @Volatile private var sceneSent = false
    @Volatile private var closed = false
    @Volatile private var ticks = 0
    /** The stream starts only once the test has read the terminal bounds: those reads wait for Compose to be idle. */
    @Volatile private var streaming = false

    @Before
    fun start() {
        resetKnownHosts()
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            val out = c.getOutputStream()
            out.write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); out.flush()
            Thread.sleep(800); out.write(TouchScene.bytes()); out.flush(); sceneSent = true
            Thread {
                // A small change every 20 ms: a short line at (600..610, 345), below the EDGE region, away from every region,
                // in a new colour each time, so every write is a new frame and the scene stays drawn.
                var k = 0
                try {
                    while (!closed && !streaming) Thread.sleep(10)
                    while (!closed && streaming) {
                        val colour = "0123456789ABCDEF"[k % 15 + 1]
                        out.write("!|c0$colour|LGO9LGY9L\r\n".toByteArray(Charsets.ISO_8859_1)); out.flush()
                        ticks = ++k
                        Thread.sleep(20)
                    }
                } catch (e: Exception) { /* the app closed the socket */ }
            }.apply { isDaemon = true }.start()
            val b = ByteArray(1024)
            while (true) {
                val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                if (n < 0) break
                synchronized(rx) { rx.write(b, 0, n) }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { closed = true; server.close() }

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

    @Test
    fun everyTapCounts_whileTheBbsKeepsSending() {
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
        val end = System.currentTimeMillis() + 10000
        while (!sceneSent && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue("scene not sent", sceneSent)
        Thread.sleep(1500)
        val node = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode()
        val w = node.size.width.toFloat()
        val h = node.size.height.toFloat()
        val d = RipGeometry.box(w, h, RipGeometry.isSplit(w, h, false))
        val (x, y) = TouchScene.centre(TouchScene.regions[0])
        val a = Offset(d.left + (x + 0.5f) * d.width / 640f, d.top + (y + 0.5f) * d.height / 400f)
        val onScreen = node.positionOnScreen + a
        // Raw touch events through UiAutomation: Compose's own input helpers wait for the UI to be idle, and a BBS
        // that draws every 20 ms keeps it busy (final round on 24ed467: ComposeNotIdleException on the release build).
        val ui = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        fun tapAt(p: Offset) {
            val t0 = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, p.x, p.y, 0)
            down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            assertTrue("down not injected", ui.injectInputEvent(down, true)); down.recycle()
            Thread.sleep(60)
            val t1 = android.os.SystemClock.uptimeMillis()
            val up = android.view.MotionEvent.obtain(t0, t1, android.view.MotionEvent.ACTION_UP, p.x, p.y, 0)
            up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            assertTrue("up not injected", ui.injectInputEvent(up, true)); up.recycle()
        }
        val taps = 10
        streaming = true
        Thread.sleep(500)
        val ticksBefore = ticks
        repeat(taps) {
            tapAt(onScreen)
            Thread.sleep(300)
        }
        val ticksDuring = ticks - ticksBefore
        streaming = false
        Thread.sleep(2000)
        val got = Regex("RGN-A\r").findAll(received()).count()
        log("TOUCH-STREAM taps $taps received $got frames sent during the taps $ticksDuring")
        assertTrue("the BBS stopped sending during the taps", ticksDuring > taps)
        assertEquals("taps that reached the BBS while it kept sending", taps, got)
    }
}
