package com.barelybooting.rip.ui

import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppTheme
import com.barelybooting.rip.data.BoardBackup
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.TerminalFont
import com.barelybooting.rip.session.BackupState
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.LogFault
import com.barelybooting.rip.session.LogState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the 1.0 screens say where it matters: what a file contains, what stopped, what an import would do. */
class SettingsTextTest {
    private val ssh = SavedBbs("a", "Mine", "bbs.example", 22, true, GraphicsMode.RIP_154, "guest")
    private val telnet = SavedBbs("b", "Mine", "bbs.example", 23, false, GraphicsMode.RIP_154)

    @Test
    fun thePreview_saysHowManyAndWhich_andPointsOutTelnet() {
        val file = BoardBackup.read(BoardBackup.export(listOf(telnet, ssh.copy(name = "New")), emptyList(), AppSettings(theme = AppTheme.GREEN)).text.toByteArray())!!
        var n = 0
        val plan = BoardBackup.plan(listOf(ssh), file) { "n${n++}" }!!
        val p = BackupState.Preview(file, plan, BoardBackup.planQuick(emptyList(), file, plan.ids) { "q" }, AppSettings())
        assertEquals("Adds 1 board, updates 1 board, adds 0 quick texts.", BackupText.summary(p))
        assertEquals("Mine: bbs.example:23, Telnet (unencrypted)", BackupText.board(plan.added.single()))
        assertEquals("Mine: bbs.example:22, SSH, user guest, renamed to New", plan.updated.single().let { BackupText.update(it.first, it.second) })
        assertTrue("not encrypted" in BackupText.telnet(plan.telnetBesideSsh.single()))
        assertEquals("Settings: theme Green phosphor.", BackupText.settings(p.settings, p.file.settings))
        assertNull(BackupText.settings(AppSettings(), AppSettings()))
    }

    @Test
    fun theTexts_sayWhatIsNotInTheFile() {
        for (w in listOf("passwords", "SSH private key", "SSH host keys", "not encrypted")) assertTrue(w in BackupText.NOT_INCLUDED, w)
        assertTrue("Do not store passwords here" in QuickTextWords.WARNING)
        assertTrue("never sends one by itself" in QuickTextWords.EXPLAIN)
        assertTrue("cannot recognize every password question" in SessionLogText.NOTE)
    }

    @Test
    fun everyEnd_isExplained_andTheIndicatorShowsTheState() {
        val bodies = (LogFault.entries + null).map { SessionLogText.endedBody(LogState.Ended(2048, it)) }
        assertEquals(bodies.size, bodies.toSet().size)
        assertTrue("The storage may be full" in SessionLogText.endedBody(LogState.Ended(0, LogFault.STORAGE)))
        for (f in listOf(LogFault.LIMIT, LogFault.STORAGE, LogFault.TOO_SLOW)) assertTrue("session is not affected" in SessionLogText.endedBody(LogState.Ended(1, f)))
        assertEquals("Save session", SessionLogText.button(null))
        assertEquals("\u25CF Saving 2 KB", SessionLogText.button(LogState.Saving(2048, false)))
        assertEquals("\u25CF Saving paused", SessionLogText.button(LogState.Saving(2048, true)))
        assertEquals("Save session", SessionLogText.button(LogState.Ended(2048, null)))
        assertEquals("20.0 MB", SessionLogText.size(20L * 1024 * 1024))
        val failures = BackupState.Why.entries.map(BackupText::failed)
        assertEquals(failures.size, failures.toSet().size)
    }

    @Test
    fun noEmDash_inAnyText() {
        val constants = listOf(SettingsText, QuickTextWords, SessionLogText, BackupText).flatMap { o ->
            o.javaClass.declaredFields.filter { it.type == String::class.java }.map { it.isAccessible = true; it.get(o) as String }
        }
        assertTrue(constants.size > 50, "found ${constants.size}")
        assertEquals(emptyList<String>(), constants.filter { '\u2014' in it })
        assertFalse((AppTheme.entries.map { it.label } + TerminalFont.entries.map { it.label }).any { '\u2014' in it })
    }
}
