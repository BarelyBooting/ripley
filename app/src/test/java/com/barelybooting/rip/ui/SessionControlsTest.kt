package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** rc7 session-control rules: disconnect confirmation, the aspect-fitted slot, the arrows, the Ctrl latch label. */
class SessionControlsTest {

    @Test fun panel_isTheRailWhenWide_oneRowInNarrowLandscape_andStackedInPortrait() {
        assertEquals(SessionControls.Panel.RAIL, SessionControls.panel(780f, 360f, landscape = true))
        assertEquals(SessionControls.Panel.RAIL, SessionControls.panel(560f, 320f, landscape = true))
        assertEquals(SessionControls.Panel.ONE_ROW, SessionControls.panel(533f, 320f, landscape = true))
        assertEquals(SessionControls.Panel.STACK, SessionControls.panel(360f, 780f, landscape = false))
        // Portrait with the keyboard up: the window is wider than tall, the device is not.
        assertEquals(SessionControls.Panel.STACK, SessionControls.panel(360f, 340f, landscape = false))
    }

    @Test fun liveSession_asksBeforeDisconnect() =
        assertTrue(SessionControls.confirmsDisconnect("Connected · bbs.example.org:22"))

    @Test fun endedFailedConnectingAndDemo_leaveWithoutAsking() {
        listOf(
            "Remote disconnected",
            "",
            "Connection ended: the host name could not be found. Check the address. (x)",
            "Connecting…",
            "Offline demo · no network",
        ).forEach { assertFalse(SessionControls.confirmsDisconnect(it), it) }
    }

    @Test fun slot_isFourByThreeForOneScreen_andTwiceAsTallForSplit() {
        assertEquals(300f, SessionControls.slotHeight(400f, ScreenMode.PICTURE), 0.5f)
        assertEquals(300f, SessionControls.slotHeight(400f, ScreenMode.TEXT), 0.5f)
        assertEquals(600f, SessionControls.slotHeight(400f, ScreenMode.SPLIT), 0.5f)
    }

    /** A scene reset drops the mode to TEXT for a moment: the held slot does not shrink, so the controls stay put. */
    @Test
    fun slotHold_neverShrinksWithinASession() {
        val hold = SessionControls.SlotHold()
        val split = SessionControls.slotHeight(400f, ScreenMode.SPLIT)
        val text = SessionControls.slotHeight(400f, ScreenMode.TEXT)
        assertEquals(text, hold.hold(text), 0.5f)
        assertEquals(split, hold.hold(split), 0.5f)
        listOf(text, split, text, text, split).forEach { assertEquals(split, hold.hold(it), 0.5f) }
        // a new hold (new session or new width) starts again from the current screen
        assertEquals(text, SessionControls.SlotHold().hold(text), 0.5f)
    }

    /** Key labels: 9 sp floor up to font scale 1.3; above it the drawn floor (sp x scale) stays 11.7 and never drops. */
    @Test
    fun keyLabelFloor_staysReadable_andShrinksOnlyAboveScale1_3() {
        assertEquals(9f, SessionControls.keyLabelMinSp(1.0f), 0.001f)
        assertEquals(9f, SessionControls.keyLabelMinSp(1.3f), 0.001f)
        for (scale in listOf(1.5f, 1.8f, 2.0f)) {
            val drawn = SessionControls.keyLabelMinSp(scale) * scale
            assertEquals(11.7f, drawn, 0.01f, "drawn floor at scale $scale")
            assertTrue(SessionControls.keyLabelMinSp(scale) < 9f, "floor must shrink in sp at scale $scale")
        }
    }

    @Test fun arrows_areAllFour_distinct_inBarOrder() {
        assertEquals(listOf("←", "↑", "↓", "→"), TerminalKeys.ARROWS.map { it.label })
        assertEquals(
            setOf("\u001b[D", "\u001b[A", "\u001b[B", "\u001b[C"),
            TerminalKeys.ARROWS.map { it.data }.toSet(),
        )
        // Nothing lost or doubled between the fixed arrows and the scrolling part.
        assertEquals(TerminalKeys.PRIMARY.toSet(), (TerminalKeys.ARROWS + TerminalKeys.PRIMARY_NO_ARROWS).toSet())
        assertEquals(TerminalKeys.PRIMARY.size, TerminalKeys.ARROWS.size + TerminalKeys.PRIMARY_NO_ARROWS.size)
        // 0.9.0 two-row bar: every primary and navigation key appears exactly once across the rows.
        val rows = TerminalKeys.ROW_ONE + TerminalKeys.ARROWS + TerminalKeys.ROW_TWO
        assertEquals((TerminalKeys.PRIMARY + TerminalKeys.NAVIGATION).toSet(), rows.toSet())
        assertEquals(rows.size, rows.toSet().size)
    }

    @Test fun endButton_saysDisconnectOnlyWhileLive_thenClose() {
        assertEquals("Disconnect", SessionControls.endButtonLabel("Connected · bbs.example.org:22"))
        assertEquals("Cancel", SessionControls.endButtonLabel("Connecting…"))
        assertEquals("Cancel", SessionControls.endButtonLabel("Dialing… Enter skips"))
        listOf("Remote disconnected", "", "Offline demo · no network", "Connection ended: refused. (x)").forEach {
            assertEquals("Close", SessionControls.endButtonLabel(it), it)
        }
    }

    @Test fun stack_keyboardHidden_followsOnWithNoGap() {
        val out = IntArray(3)
        SessionControls.stack(2000, intArrayOf(800, 200, 300), anchored = 1, keyboardShown = false, out = out)
        assertEquals(listOf(0, 800, 1000), out.toList())
    }

    @Test fun stack_keyboardShown_anchorsTheLastChildAtTheBottom() {
        val out = IntArray(3)
        SessionControls.stack(2000, intArrayOf(800, 200, 300), anchored = 1, keyboardShown = true, out = out)
        assertEquals(listOf(0, 800, 1700), out.toList())
        // Too tall to fit: children still follow each other and never overlap.
        SessionControls.stack(1000, intArrayOf(800, 200, 300), anchored = 1, keyboardShown = true, out = out)
        assertEquals(listOf(0, 800, 1000), out.toList())
    }

    @Test fun shortStatus_namesTheBoard_andAlwaysSaysHowItIsConnected() {
        val s = "Connected · bbs.example.org:23 · Telnet (unencrypted)"
        assertEquals("My board · Telnet (unencrypted)", SessionControls.shortStatus(s, "My board"))
        assertEquals("bbs.example.org:23 · Telnet (unencrypted)", SessionControls.shortStatus(s, " "))
        assertEquals("a · b · SSH", SessionControls.shortStatus("Connected · h:22 · SSH", "a · b"))
        listOf("Remote disconnected", "Offline demo · no network", "Connecting…", "").forEach { assertEquals(it, SessionControls.shortStatus(it, "My board")) }
    }

    @Test fun ctrlLabel_saysWhenLatched() {
        assertEquals("Ctrl", SessionControls.ctrlLabel(false))
        assertEquals("CTRL ON", SessionControls.ctrlLabel(true))
    }

    @Test fun hideKeyboard_sticksUntilTheScreenKindChanges() {
        var f = KeyboardFollow().screen(text = true).userHides()
        assertEquals(false, f.wanted)
        f = f.imeChanged(false)              // the hide the app asked for: not a new override
        assertEquals(false, f.wanted)
        f = f.screen(text = true)            // same kind: stays down
        assertEquals(false, f.wanted)
        f = f.screen(text = false).screen(text = true)
        assertEquals(true, f.wanted)         // text again after a picture: follows again
    }
}
