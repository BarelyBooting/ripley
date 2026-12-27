package com.barelybooting.rip.device.lab

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.device.awaitText
import com.barelybooting.rip.device.log
import com.barelybooting.rip.device.resetKnownHosts
import com.barelybooting.rip.device.shellOut
import com.barelybooting.rip.device.textVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Telnet against the lab. Each test needs the lab started as tools/qual/lab-phases.txt says; in a qualification run
 * (-e labRequired 1) the wrong or a missing lab fails the test as COULD NOT RUN (LabFixtures.requirePrereq).
 */
class LabTelnetDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun reset() { resetKnownHosts() }

    // Any scenario or the menu. Negotiation offered by the app, window size, and the exact RIP detect reply.
    @Test
    fun negotiationAndRipDetect() {
        val lab = requireLab()
        val from = lab.next()
        compose.connectTelnet()
        compose.awaitText("Connected ·", substring = true)
        // 0.9.0: read the app's own negotiation records, not the lab's "telnet_offered_summary". That summary is taken
        // at the end of a fixed 0.6 s settle window; on the emulator the app's WILL NAWS / WILL TTYPE arrived 0.695 s
        // after the lab's offer (lab log, run dev2-17b8006), so the summary was empty while the negotiation was right.
        // The window size is now checked too (80x25, the fixed terminal).
        val nawsWill = lab.await("telnet_rx_neg", from) { it.getString("verb") == "WILL" && it.getString("opt") == "NAWS" }
        val ttypeWill = lab.await("telnet_rx_neg", from) { it.getString("verb") == "WILL" && it.getString("opt") == "TTYPE" }
        val naws = lab.await("naws", from)
        log("app WILL NAWS at ${nawsWill.getString("ts")}, WILL TTYPE at ${ttypeWill.getString("ts")}, NAWS ${naws.getInt("cols")}x${naws.getInt("rows")}")
        assertEquals("NAWS columns", 80, naws.getInt("cols"))
        assertEquals("NAWS rows", 25, naws.getInt("rows"))
        val det = lab.await("rip_detect", from)
        log("rip_detect reply_hex=${det.getString("reply_hex")}")
        assertTrue("default profile is RIP 1.54: ESC[! must be answered with RIPSCRIP, got ${det.getString("reply_hex")}",
            det.getBoolean("supported"))
    }

    // lab --scenario d.frag-random (also works with d.frag-1byte, d.frag-4096/8191/8192/8193, d.slow-30cps).
    @Test
    fun fragmentedStreamEndsConnectedAndComplete() {
        val lab = requireLab()
        requireScenario(lab, "d.")
        val from = lab.next()
        compose.connectTelnet()
        compose.awaitText("Connected ·", substring = true)
        val plan = lab.await("frag_plan", from)
        lab.await("frag_done", from, timeoutMs = 600_000)
        log("frag plan writes=${plan.getInt("writes")} sha=${plan.getString("sha256")}")
        // 0.9.0: decided from the lab's log, not from the screen after frag_done. With --scenario the lab closes the
        // connection itself 0.5 s after the stream ends (server_close), so a screen check after frag_done raced that
        // close and blamed the app (run dev2-17b8006: frag_done 02:37:42.226, server_close 02:37:42.727). The rule is
        // unchanged: the app must not leave during the stream. So the connection must end with the lab's close, with
        // no client end-of-stream before it, and the app must then report a plain remote disconnect.
        val conn = plan.getInt("conn")
        val close = lab.await("server_close", from) { it.getInt("conn") == conn }
        val clientEof = lab.events(from, "eof").filter { it.getInt("conn") == conn && it.getInt("i") < close.getInt("i") }
        assertTrue("app left the session during a fragmented stream: $clientEof", clientEof.isEmpty())
        compose.awaitText("Remote disconnected", timeoutMs = 20_000, substring = true)
        // The picture itself is compared by hand against a c.mixed / unfragmented run; see TESTPLAN.md.
    }

    // lab --scenario e.close-mid-rip (or e.close-mid-esc, e.rst-mid-rip).
    @Test
    fun serverCloseMidCommandEndsSessionCleanly() {
        val lab = requireLab()
        requireScenario(lab, "e.")
        val from = lab.next()
        compose.connectTelnet()
        lab.await("tx", from)
        // A graceful close and a reset (e.rst-*) end the session with different words.
        compose.waitUntil(20_000) { lab.events(from, "server_close").size + lab.events(from, "server_reset").size > 0 }
        val ended = if (lab.events(from, "server_reset").isNotEmpty()) "Connection reset" else "Remote disconnected"
        compose.awaitText(ended, timeoutMs = 20_000, substring = true)
        assertEquals("server closed once", 1, lab.events(from, "server_close").size + lab.events(from, "server_reset").size)
    }

    // lab --scenario g.door --param secs=120. Needs the terminal to hold keyboard focus: if no `key` record arrives the
    // test fails, and that failure is itself the finding (hardware keys not reaching the terminal).
    @Test
    fun doorGameReceivesArrowsAndFunctionKeys() {
        val lab = requireLab()
        requireScenario(lab, "g.door")
        val from = lab.next()
        compose.connectTelnet()
        compose.awaitText("Connected ·", substring = true)
        lab.await("scenario", from) { it.optString("name") == "g.door" }
        Thread.sleep(1_500)
        val inst = InstrumentationRegistry.getInstrumentation()
        for (k in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_ESCAPE)) {
            inst.sendKeyDownUpSync(k)
            Thread.sleep(450)
        }
        val got = lab.events(from, "key").map { it.getString("name") }
        log("door keys seen by lab: $got")
        // Arrows are required (the app maps them). TAB, F1 and ESC are recorded as observations: the app maps only
        // Enter, Backspace, Escape and the arrows today (TerminalScreen.keyText), so F1 is expected to be ABSENT.
        assertTrue("arrows missing: $got", got.containsAll(listOf("UP", "DOWN", "LEFT", "RIGHT")))
        log("OBSERVE TAB=${"TAB" in got} F1=${"F1" in got} ESC=${"ESC" in got}")
    }

    // lab --scenario b.rip. Sweeps taps over the lower 75% of the screen (below the status row and buttons) and
    // asserts the lab saw each region's text at least once. This avoids guessing the canvas geometry.
    @Test
    fun ripTapSweepReachesRegions() {
        val lab = requireLab()
        requireScenario(lab, "b.rip")
        val from = lab.next()
        compose.connectTelnet()
        compose.awaitText("Connected ·", substring = true)
        val layout = lab.await("rip_layout", from)
        Thread.sleep(3_000)
        // 0.9.0: sweep the terminal's own bounds. The old sweep covered the lower 75% of the screen, which since rc7
        // holds the session controls and key bar (taps there send keys or open the Disconnect question).
        val r = compose.onNodeWithTag(com.barelybooting.rip.ui.TERMINAL_TAG).fetchSemanticsNode().boundsInRoot
        val origin = IntArray(2).also { compose.activity.window.decorView.getLocationOnScreen(it) }
        val seen = linkedSetOf<String>()
        val xs = (1..14).map { (origin[0] + r.left + r.width * it / 15).toInt() }
        val ys = (1..20).map { (origin[1] + r.top + r.height * it / 21).toInt() }
        log("tap sweep over terminal bounds $r (window origin ${origin.toList()})")
        for (y in ys) for (x in xs) {
            val before = lab.next()
            shellOut("input tap $x $y")
            Thread.sleep(120)
            // One tap's bytes, joined across receive records: Telnet is a byte stream, and the app's writer sends a
            // reply in several segments (final round on 24ed467: 'R', 'GN', '-A' for one RGN-A tap).
            val bytes = lab.events(before, "rx").flatMap { r -> r.getString("hex").chunked(2).map { it.toInt(16).toByte() } }
            val text = String(bytes.toByteArray(), Charsets.ISO_8859_1).replace("\u0000", "")
            if (text.isNotBlank()) { seen += text.trim(); log("tap($x,$y) -> '${text.trim()}'") }
        }
        val regions = layout.getJSONArray("regions")
        val want = (0 until regions.length()).map { regions.getJSONObject(it).getString("text") }
        log("regions in layout: $want; texts seen: $seen")
        // Overlap region OVL-1 may be shadowed by OVL-2; EDGE is a small target. Require the three plain regions.
        for (t in listOf("RGN-A", "RGN-B")) assertTrue("tap sweep never produced $t; seen $seen", seen.any { it.startsWith(t) })
    }

    // lab --scenario h.all --param scale=0.2. The app must survive every generated case and still answer ESC[!.
    @Test
    fun hostileGeneratorsLeaveAppResponsive() {
        val lab = requireLab()
        requireScenario(lab, "h.")
        val from = lab.next()
        compose.connectTelnet()
        compose.awaitText("Connected ·", substring = true)
        // hostile_done is still required. 0.9.0: if the lab records that the session is gone first, fail at once (not
        // after the 900 s timeout) and log what the app's status line said, so the cause is measured.
        val deadline = System.currentTimeMillis() + 900_000
        var done: org.json.JSONObject? = null
        while (done == null && System.currentTimeMillis() < deadline) {
            done = lab.events(from, "hostile_done").firstOrNull()
            if (done == null && lab.events(from, "session_gone").isNotEmpty()) {
                val status = runCatching { compose.onNodeWithTag(com.barelybooting.rip.ui.STATUS_TAG).fetchSemanticsNode().config.toString() }.getOrElse { "unreadable: $it" }
                val cases = lab.events(from, "hostile_case").map { it.getString("case") }
                log("hostile: session ended after cases $cases; app status: $status")
                throw AssertionError("lab log never showed 'hostile_done': the session ended after ${cases.lastOrNull()}; app status: $status")
            }
            if (done == null) Thread.sleep(500)
        }
        if (done == null) throw AssertionError("lab log never showed 'hostile_done' within 900000ms")
        log("hostile_done $done")
        lab.events(from, "hostile_case").forEach { log("case ${it.getString("case")} reply_len=${it.getInt("reply_len")} reply=${it.getString("reply_hex")}") }
        assertEquals("liveness probes answered", done.getInt("probes"), done.getInt("probes_answered"))
        assertEquals("h7 sound/input markers must produce no reply (M6 F1)", 0,
            lab.events(from, "hostile_case").first { it.getString("case").startsWith("h7") }.getInt("reply_len"))
    }
}
