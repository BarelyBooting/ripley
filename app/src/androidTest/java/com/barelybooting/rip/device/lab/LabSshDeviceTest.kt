package com.barelybooting.rip.device.lab

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.device.awaitText
import com.barelybooting.rip.device.fillConnectForm
import com.barelybooting.rip.device.knownHostsText
import com.barelybooting.rip.device.log
import com.barelybooting.rip.device.pressConnect
import com.barelybooting.rip.device.awaitHome
import com.barelybooting.rip.device.resetKnownHosts
import com.barelybooting.rip.device.textVisible
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * SSH against the lab. Phases and lab arguments: tools/qual/lab-phases.txt. The fingerprints come from the lab's own
 * log (`ssh_hostkey_offered`). The changed-key pair spans two lab starts: changedKey_1_seed against key "a", then
 * changedKey_2_refused against `--rotate-key` with `-e labKeepKnownHosts 1` and the app data kept.
 */
class LabSshDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun reset() {
        // known_hosts is cleared for every test except the second half of the changed-key pair, which needs the
        // entry the first half saved: pass `-e labKeepKnownHosts 1` for that run.
        if (InstrumentationRegistry.getArguments().getString("labKeepKnownHosts") != "1") resetKnownHosts()
    }

    private fun connect(port: Int) {
        compose.fillConnectForm(LabArgs.host, port, LabArgs.user, LabArgs.password)
        compose.pressConnect()
    }

    private fun offered(lab: LabControl, from: Int, port: Int): JSONObject =
        lab.await("ssh_hostkey_offered", from) { it.getInt("port") == port }

    private fun connEnd(lab: LabControl, conn: Int, from: Int): JSONObject =
        lab.await("conn_end", from) { it.getInt("conn") == conn }

    private fun authAttempts(lab: LabControl, conn: Int, from: Int) =
        lab.events(from, "auth_attempt").filter { it.getInt("conn") == conn }

    @Test
    fun firstUse_noAuthBeforeTrust_thenAuthOk() {
        val lab = requireLab()
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Verify SSH server identity")
        val off = offered(lab, from, LabArgs.sshPort)
        val conn = off.getInt("conn")
        assertTrue("dialog must show the fingerprint the lab offered: ${off.getString("fp")}", compose.textVisible(off.getString("fp"), substring = true))
        assertEquals("password reached the lab before the user trusted the key", 0, authAttempts(lab, conn, from).size)
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        // 0.9.0 fix (failing since rc6): JSch first sends the RFC 4252 "none" probe, which the lab logs as an
        // auth_attempt with method "none" and ok=false; the test took that as the password attempt. Every attempt
        // on this connection is now checked: nothing before trust (above), only "none" then "password", and the
        // password attempt succeeds.
        val att = lab.await("auth_attempt", from) { it.getInt("conn") == conn && it.getString("method") == "password" }
        assertTrue("password auth should succeed with the lab credential", att.getBoolean("ok"))
        val methods = authAttempts(lab, conn, from).map { it.getString("method") }
        assertTrue("unexpected auth methods on this connection: $methods", methods.all { it == "none" || it == "password" })
    }

    @Test
    fun rejected_noAuthAttemptReachesLab() {
        val lab = requireLab()
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Verify SSH server identity")
        val conn = offered(lab, from, LabArgs.sshPort).getInt("conn")
        compose.onNodeWithText("Reject").performClick()
        compose.awaitText("Connection ended", timeoutMs = 25_000, substring = true)
        val end = connEnd(lab, conn, from)
        assertEquals("auth attempts on a refused connection", 0, end.getInt("auth_attempts"))
        assertEquals(0, authAttempts(lab, conn, from).size)
        assertFalse("rejected key saved", knownHostsText().contains(LabArgs.host))
    }

    @Test
    fun sameHostOtherPort_asksAgain_withSameKey() {
        val lab = requireLab()
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        val fp1 = offered(lab, from, LabArgs.sshPort).getString("fp")
        // Back to the form, as TrustDialogDeviceTest.backKey does when the soft keyboard is hidden.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.awaitHome()
        val from2 = lab.next()
        connect(LabArgs.sshPort2)
        compose.awaitText("Verify SSH server identity")
        val off2 = offered(lab, from2, LabArgs.sshPort2)
        log("port ${LabArgs.sshPort}: $fp1; port ${LabArgs.sshPort2}: ${off2.getString("fp")}")
        assertEquals("same host key on both ports", fp1, off2.getString("fp"))
        assertEquals("a second port needs its own trust decision", 0, authAttempts(lab, off2.getInt("conn"), from2).size)
        compose.onNodeWithText("Reject").performClick()
    }

    // Part 1 of 2 (lab started normally): trust key A on port 2222. Run with `-e labKeepKnownHosts 1` so the entry is not wiped on the next run.
    @Test
    fun changedKey_1_seed() {
        val lab = requireLab()
        requirePrereq(lab.startInfo()?.optString("presented_key") == "a", "lab must present key 'a'")
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        log("seeded trust for ${offered(lab, from, LabArgs.sshPort).getString("fp")}")
    }

    // Part 2 of 2: restart the lab with --rotate-key on the same ports, then run this test alone with
    // `-e labKeepKnownHosts 1` and without clearing app data (the instrumentation run does not clear it by itself).
    @Test
    fun changedKey_2_refused() {
        val lab = requireLab()
        requirePrereq(lab.startInfo()?.optString("presented_key") == "rotated", "lab must present the rotated key")
        requirePrereq(knownHostsText().contains(LabArgs.host), "known_hosts must hold the key seeded by changedKey_1_seed")
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Host key changed")
        val off = offered(lab, from, LabArgs.sshPort)
        assertTrue("changed-key dialog must show the rotated fingerprint", compose.textVisible(off.getString("fp"), substring = true))
        assertNotEquals("rotated key must differ from the seeded one", lab.startInfo()!!.getString("fp_a"), off.getString("fp"))
        compose.onNodeWithText("Refuse (keep saved key)").performClick()
        compose.awaitText("Connection ended", timeoutMs = 25_000, substring = true)
        assertEquals("no password may reach a server presenting a changed key", 0, authAttempts(lab, off.getInt("conn"), from).size)
    }

    // 0.9.0: replaces resizeReachesTheLab, which expected a window-change with a new size after a rotation. RIPley
    // keeps the terminal at 80x25 on purpose (RIP and ANSI art are drawn for it; dispatch 9.1: do not change terminal
    // geometry to fill space), so that test could never pass against the intended design. This checks the design
    // instead: the PTY is 80x25, a rotation does not resize it, and the session survives the rotation.
    @Test
    fun rotationKeeps80x25_andTheSession() {
        val lab = requireLab()
        val from = lab.next()
        connect(LabArgs.sshPort)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        val pty = lab.await("pty_request", from)
        log("pty ${pty.getInt("cols")}x${pty.getInt("rows")} term=${pty.getString("term")}")
        assertEquals(80, pty.getInt("cols"))
        assertEquals(25, pty.getInt("rows"))
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
            Thread.sleep(3_000)
            compose.waitForIdle()
            assertTrue("session lost on rotation", compose.textVisible("Connected ·", substring = true))
            ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
            Thread.sleep(2_000)
            compose.waitForIdle()
            assertTrue("session lost on rotating back", compose.textVisible("Connected ·", substring = true))
        } finally {
            ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
        val changes = lab.events(from, "window_change").map { it.getInt("cols") to it.getInt("rows") }
        log("window_change records: $changes")
        assertTrue("terminal size changed on rotation: $changes", changes.all { it == (80 to 25) })
    }
}
