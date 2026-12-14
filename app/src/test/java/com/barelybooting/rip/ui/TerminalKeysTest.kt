package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TerminalKeysTest {

    @Test
    fun ctrlLettersMapToControlCodes() {
        assertEquals("\u0003", TerminalKeys.ctrl('c'))
        assertEquals("\u0003", TerminalKeys.ctrl('C'))
        assertEquals("\u0018", TerminalKeys.ctrl('x'))
        assertEquals("\u001a", TerminalKeys.ctrl('z'))
        assertEquals("\u001b", TerminalKeys.ctrl('['))
        assertNull(TerminalKeys.ctrl('1'))
    }

    @Test
    fun armedCtrl_turnsTheAppendedCharacterIntoAControlCodeAndDisarms() {
        val step = TerminalKeys.applyCtrl(armed = true, old = "ab", new = "abx")
        assertEquals(CtrlStep(input = "ab", send = "\u0018", armed = false), step)
    }

    @Test
    fun disarmedCtrl_passesTypingThrough() {
        assertEquals(CtrlStep("abx", null, false), TerminalKeys.applyCtrl(false, "ab", "abx"))
    }

    @Test
    fun armedCtrl_keepsWaitingOnCharactersWithNoControlCode_andOnDeletes() {
        assertEquals(CtrlStep("a1", null, true), TerminalKeys.applyCtrl(true, "a", "a1"))
        assertEquals(CtrlStep("a", null, true), TerminalKeys.applyCtrl(true, "ab", "a"))
        // A replacement that is not a pure append is not reinterpreted.
        assertEquals(CtrlStep("xyz", null, true), TerminalKeys.applyCtrl(true, "ab", "xyz"))
    }

    @Test
    fun keyBars_haveUniqueLabels_descriptions_andNonEmptyData() {
        val all = TerminalKeys.PRIMARY + TerminalKeys.EXTENDED
        assertEquals(all.size, all.map { it.label }.toSet().size)
        assertTrue(all.all { it.description.isNotBlank() && it.data.isNotEmpty() })
        for (n in 1..10) assertTrue(TerminalKeys.EXTENDED.any { it.label == "F$n" }, "F$n missing")
        listOf("Esc", "Tab", "↑", "↓", "←", "→", "Enter", "Bksp").forEach { l ->
            assertTrue(TerminalKeys.PRIMARY.any { it.label == l }, "$l missing")
        }
    }

    @Test
    fun arrowSequencesAreTheAnsiOnes() {
        fun data(label: String) = TerminalKeys.PRIMARY.first { it.label == label }.data
        assertEquals("\u001b[A", data("↑"))
        assertEquals("\u001b[B", data("↓"))
        assertEquals("\u001b[C", data("→"))
        assertEquals("\u001b[D", data("←"))
    }

    @Test
    fun screenText_trimsRowsAndDropsEmptyOnes_andFailsOnWrongContent() {
        val grid = CharArray(80 * 25) { ' ' }
        "Hello".forEachIndexed { i, c -> grid[i] = c }
        "World".forEachIndexed { i, c -> grid[80 * 3 + 2 + i] = c }
        assertEquals("Hello\n  World", TerminalKeys.screenText(grid))
        assertEquals("", TerminalKeys.screenText(CharArray(80 * 25) { ' ' }))
        assertFalse(TerminalKeys.screenText(grid).contains("Goodbye"))
    }
}
