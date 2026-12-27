package com.barelybooting.rip.ui

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Immediate-mode key translation (UX phase 1). */
class TerminalKeysImmediateTest {
    private val esc = TerminalKeys.ESC

    @Test
    fun committedText_goesOutAsIs_withNewlineAsCr() {
        assertEquals(CtrlStep("", "q", false), TerminalKeys.immediate("q", false))
        assertEquals("ab\r", TerminalKeys.immediate("ab\n", false).send)
        assertEquals(CtrlStep("", null, true), TerminalKeys.immediate("", true))
    }

    @Test
    fun armedCtrl_turnsTheFirstCharacterIntoAControlCode_thenDisarms() {
        val s = TerminalKeys.immediate("cx", true)
        assertEquals("\u0003x", s.send)
        assertFalse(s.armed)
        // A character with no control code passes through and Ctrl stays armed for the next one.
        val t = TerminalKeys.immediate("1", true)
        assertEquals("1", t.send)
        assertTrue(t.armed)
    }

    /** Issue 1: plain keys skip the input method; dead keys and Meta shortcuts do not. */
    @Test
    fun plainKeysSkipTheInputMethod_deadKeysAndMetaShortcutsDoNot() {
        assertTrue(TerminalKeys.beforeInputMethod('z'.code, meta = false))
        assertTrue(TerminalKeys.beforeInputMethod(0, meta = false))
        assertFalse(TerminalKeys.beforeInputMethod('z'.code, meta = true))
        assertFalse(TerminalKeys.beforeInputMethod('´'.code or android.view.KeyCharacterMap.COMBINING_ACCENT, meta = false))
    }

    @Test
    fun keyCodes_mapToTheSameSequencesAsTheKeyBar() {
        assertEquals("\r", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_ENTER, 0, false))
        assertEquals("\b", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_DEL, 0, false))
        assertEquals(esc, TerminalKeys.forKeyCode(KeyEvent.KEYCODE_ESCAPE, 0, false))
        assertEquals("$esc[A", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_DPAD_UP, 0, false))
        assertEquals("$esc[6~", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_PAGE_DOWN, 0, false))
        assertEquals("$esc[24~", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_F12, 0, false))
        assertEquals("a", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_A, 'a'.code, false))
        assertEquals("\u0001", TerminalKeys.forKeyCode(KeyEvent.KEYCODE_A, 'a'.code, true))
        assertNull(TerminalKeys.forKeyCode(KeyEvent.KEYCODE_VOLUME_UP, 0, false))
        val bar = (TerminalKeys.PRIMARY + TerminalKeys.NAVIGATION + TerminalKeys.FUNCTION).associate { it.label to it.data }
        assertEquals(bar["PgDn"], TerminalKeys.forKeyCode(KeyEvent.KEYCODE_PAGE_DOWN, 0, false))
        assertEquals(bar["F5"], TerminalKeys.forKeyCode(KeyEvent.KEYCODE_F5, 0, false))
        assertEquals(bar["Home"], TerminalKeys.forKeyCode(KeyEvent.KEYCODE_MOVE_HOME, 0, false))
    }

    @Test
    fun keyBarRows_haveNavigationAlways_andTwelveFunctionKeys() {
        assertEquals(listOf("PgUp", "PgDn", "Home", "End"), TerminalKeys.NAVIGATION.map { it.label })
        for (n in 1..12) assertTrue(TerminalKeys.FUNCTION.any { it.label == "F$n" }, "F$n missing")
    }
}
