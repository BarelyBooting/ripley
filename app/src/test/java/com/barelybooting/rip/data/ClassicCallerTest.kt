package com.barelybooting.rip.data

import com.barelybooting.rip.session.GraphicsMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 1.0.8: the choices made for people who remember these boards. */
class ClassicCallerTest {
    private val telnet = SavedBbs("1", "Mine", "bbs.example", 23, ssh = false, graphics = GraphicsMode.RIP_154)

    @Test fun theClassicFontIsTheDefaultAndTheExtrasAreOff() =
        assertEquals(AppSettings(true, AppTheme.STANDARD, TerminalFont.CLASSIC, ModemSpeed.FULL, false), AppSettings())

    @Test fun telnetIsAskedAboutBeforeTheFirstCallOnly() {
        assertTrue(telnet.asksAboutTelnet)
        assertFalse(telnet.copy(lastConnectedMs = 5).asksAboutTelnet)
        assertFalse(telnet.copy(ssh = true, sshUser = "me").asksAboutTelnet)
    }

    @Test fun anotherHostPortOrProtocolIsAnotherLine() {
        assertTrue(telnet.sameLine(telnet.copy(host = "BBS.example", name = "x")))
        assertFalse(telnet.sameLine(telnet.copy(host = "other.example")))
        assertFalse(telnet.sameLine(telnet.copy(port = 2323)))
        assertFalse(telnet.sameLine(telnet.copy(ssh = true)))
    }

    @Test fun aBackupKeepsTheModemChoicesAndOldFilesStillRead() {
        val s = AppSettings(speed = ModemSpeed.B14400, dialSound = true)
        val text = BoardBackup.export(emptyList(), emptyList(), s).text
        assertEquals(s, BoardBackup.read(text.toByteArray())!!.settings)
        val plain = BoardBackup.export(emptyList(), emptyList(), AppSettings()).text
        assertFalse("speed" in plain || "dial" in plain)
        assertEquals(AppSettings(), BoardBackup.read(plain.toByteArray())!!.settings)
        assertNull(BoardBackup.read(text.replace("B14400", "B99").toByteArray()))
    }
}
