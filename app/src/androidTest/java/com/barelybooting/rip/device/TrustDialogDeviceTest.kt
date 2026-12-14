package com.barelybooting.rip.device

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Device tests through the real path: ConnectScreen -> SessionViewModel -> Connection (JSch) ->
 * RipleyApp trust dialog. Each test starts its own MINA server on device loopback.
 *
 * Both-ways drive: every "changed key is refused" assertion is preceded in the same test by a
 * connection with the matching key that must succeed (see changedKeyRefusedAfterMatchingControl).
 */
private const val CHANGED_TITLE = "Host key changed"
private const val REFUSE_CHANGED = "Refuse (keep saved key)"
private const val REPLACE_CHANGED = "Replace trusted key…"
private const val REPLACE_CONFIRM = "Replace and connect"

class TrustDialogDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val servers = mutableListOf<DeviceSshServer>()

    @Before
    fun resetState() {
        resetKnownHosts()
    }

    @After
    fun stopServers() {
        servers.forEach { it.stop() }
        servers.clear()
    }

    private fun server(port: Int, key: java.security.KeyPair): DeviceSshServer =
        DeviceSshServer(port, key).start().also { servers += it }

    private fun connectTo(host: String, port: Int) {
        compose.fillConnectForm(host, port, USER, PASSWORD)
        compose.pressConnect()
    }

    private fun backKey() {
        val ime = imeShown()
        log("STATE[before Back] imeShown=$ime terminal=${!compose.homeVisible()}")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        if (ime) {
            // With the soft keyboard up, Back first hides the keyboard, and the screen does not change.
            // If the connect screen has not appeared once the keyboard is down, send a second Back.
            compose.waitUntil(5_000) { compose.homeVisible() || !imeShown() }
            compose.waitForIdle()
            // rc7: if that Back already reached the app, it asks "Disconnect?"; a second Back would only dismiss it.
            if (!compose.homeVisible() && !compose.disconnectAsked()) {
                log("STATE[after first Back] still on terminal, imeShown=${imeShown()}; second Back")
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            }
        }
    }

    private fun dialogShown(): Boolean = compose.textVisible("Verify SSH server identity")

    private fun changedDialogShown(): Boolean = compose.textVisible(CHANGED_TITLE)

    private fun awaitDialogOrOutcome(timeoutMs: Long = 25_000) {
        compose.waitUntil(timeoutMs) {
            dialogShown() || changedDialogShown() || compose.textVisible("Connected ·", substring = true) ||
                compose.textVisible("Connection ended", substring = true)
        }
    }

    /** Known_hosts lines for this port, as written by the app. */
    private fun knownHostsLines(port: Int): List<String> =
        knownHostsText().lines().filter { it.startsWith("[127.0.0.1]:$port ") }

    /**
     * SHA-256 fingerprint of a known_hosts line, computed here from the stored base64 blob with
     * java.security only. It does not use the app's helper, so a wrong stored key shows up as a mismatch.
     */
    private fun fingerprintOfLine(line: String): String {
        val blob = java.util.Base64.getDecoder().decode(line.trim().split(Regex("\\s+"))[2])
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(blob)
        return "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    private fun assertRefusedWithoutPassword(srv: DeviceSshServer, label: String) {
        compose.awaitText("Connection ended", timeoutMs = 25_000, substring = true)
        assertFalse("$label: must not reach Connected", compose.textVisible("Connected ·", substring = true))
        assertEquals("$label: password reached the server", 0, srv.passwordAttempts.get())
        assertEquals("$label: shell must not open", 0, srv.shellOpens.get())
    }

    // 1. Unknown key needs explicit trust. Fingerprint shown. Password sent only after trust.
    @Test
    fun unknownKey_requiresExplicitTrust_thenConnects() {
        val key = HostKeys.pair("A")
        val port = freePort()
        val srv = server(port, key)
        connectTo("127.0.0.1", port)
        compose.awaitText("Verify SSH server identity")
        assertEquals("password sent before trust decision", 0, srv.passwordAttempts.get())
        compose.onNodeWithText(HostKeys.fingerprint(key), substring = true).assertIsDisplayed()
        assertFalse("known_hosts written before trust", knownHostsText().contains("127.0.0.1"))
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        assertEquals("password not sent once trusted", 1, srv.passwordAttempts.get())
        assertTrue("trust not persisted", knownHostsText().contains("127.0.0.1"))
    }

    // 2. Reject button: refused, nothing saved, no password.
    @Test
    fun unknownKey_rejectButton_refusesAndSendsNoPassword() {
        val srv = server(freePort(), HostKeys.pair("A"))
        connectTo("127.0.0.1", srv.port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Reject").performClick()
        assertRefusedWithoutPassword(srv, "reject")
        assertFalse("rejected key was saved", knownHostsText().contains("127.0.0.1"))
    }

    // 3. Dialog dismissed (back): refused, nothing saved, no password.
    @Test
    fun unknownKey_dialogDismissedByBack_refusesAndSendsNoPassword() {
        val srv = server(freePort(), HostKeys.pair("A"))
        connectTo("127.0.0.1", srv.port)
        compose.awaitText("Verify SSH server identity")
        backKey()
        compose.awaitGone("Verify SSH server identity", timeoutMs = 10_000)
        assertRefusedWithoutPassword(srv, "dismissed")
        assertFalse("dismissed key was saved", knownHostsText().contains("127.0.0.1"))
    }

    // 4. No answer: the dialog times out at 60 s and the key is rejected.
    @Test
    fun unknownKey_noAnswerFor60Seconds_refuses() {
        val srv = server(freePort(), HostKeys.pair("A"))
        connectTo("127.0.0.1", srv.port)
        compose.awaitText("Verify SSH server identity")
        val started = System.currentTimeMillis()
        compose.awaitGone("Verify SSH server identity", timeoutMs = 75_000)
        val elapsed = System.currentTimeMillis() - started
        log("trust timeout dialog closed after ${elapsed}ms")
        // The app counts 60 s from the request; this clock starts when the test notices the dialog, so it reads
        // up to ~2 s low (2026-12-06 run: 58,973 ms). Early close (a 30 s bug) and late close both still fail.
        assertTrue("dialog closed before 60 s: ${elapsed}ms", elapsed >= 58_000)
        assertTrue("dialog still open after 62 s: ${elapsed}ms", elapsed <= 62_000)
        assertRefusedWithoutPassword(srv, "timeout")
        assertFalse("timed-out key was saved", knownHostsText().contains("127.0.0.1"))
    }

    // 5 + 6. Guard, both ways: the matching key must CONNECT, then the changed key on the same
    // host and port must be refused with no dialog and no password.
    @Test
    fun changedKeyRefusedAfterMatchingControl() {
        val port = freePort()
        val keyA = HostKeys.pair("A")
        val keyB = HostKeys.pair("B")
        val first = server(port, keyA)
        connectTo("127.0.0.1", port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        // Control: the matching key connects with no dialog.
        backKey()
        compose.awaitHome()
        compose.captureConnectState("control: before second Connect")
        connectTo("127.0.0.1", port)
        compose.awaitText("Connected ·", substring = true)
        assertFalse("matching key prompted again", dialogShown())
        assertEquals("matching key: password not sent", 2, first.passwordAttempts.get())
        backKey()
        compose.awaitHome()
        first.stop()
        servers.remove(first)

        // Changed key on the same host and port.
        val passwordsBefore = first.passwordAttempts.get()
        val changed = server(port, keyB)
        connectTo("127.0.0.1", port)
        awaitDialogOrOutcome()
        assertFalse("changed key must not show the first-use trust prompt", dialogShown())
        compose.awaitText(CHANGED_TITLE)
        // The default answer is refuse. The test presses it, as a user would.
        compose.onNodeWithText(REFUSE_CHANGED).performClick()
        assertRefusedWithoutPassword(changed, "changed key")
        assertEquals("changed key: a password reached the new server", 0, changed.passwordAttempts.get())
        assertEquals("old-server password counter moved", passwordsBefore, first.passwordAttempts.get())
        assertTrue(
            "changed-key status missing the refusal text",
            compose.textVisible("host key changed", substring = true),
        )
    }

    // 7. Explanation, saved fingerprint and new fingerprint for a changed key. The fixture keys'
    // fingerprints come from sshd's KeyUtils in the test, not from the app.
    @Test
    fun changedKey_showsExplanationAndNewFingerprint() {
        val port = freePort()
        val keyA = HostKeys.pair("A")
        val keyB = HostKeys.pair("B")
        server(port, keyA)
        connectTo("127.0.0.1", port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        backKey()
        compose.awaitHome()
        servers.forEach { it.stop() }
        servers.clear()
        val srvB = server(port, keyB)
        connectTo("127.0.0.1", port)
        awaitDialogOrOutcome()
        compose.awaitText(CHANGED_TITLE)
        assertTrue("explanation missing", compose.textVisible("no longer matches", substring = true))
        assertTrue(
            "changed-key dialog must show the new key fingerprint ${HostKeys.fingerprint(keyB)}",
            compose.textVisible(HostKeys.fingerprint(keyB), substring = true),
        )
        assertTrue(
            "changed-key dialog must show the saved key fingerprint ${HostKeys.fingerprint(keyA)}",
            compose.textVisible(HostKeys.fingerprint(keyA), substring = true),
        )
        compose.onNodeWithText(REFUSE_CHANGED).performClick()
        assertRefusedWithoutPassword(srvB, "changed key, explanation shown")
    }

    // 8. Replacing a trusted key is an explicit, two-step user action. Default: refuse, nothing changes.
    // Explicit: "Replace trusted key" opens a second confirmation, and only that confirmation replaces the key.
    @Test
    fun changedKey_replacementIsAnExplicitUserAction() {
        val port = freePort()
        server(port, HostKeys.pair("A"))
        connectTo("127.0.0.1", port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        backKey()
        compose.awaitHome()
        servers.forEach { it.stop() }
        servers.clear()
        val srvB = server(port, HostKeys.pair("B"))
        val savedLine = knownHostsLines(port).single()
        assertEquals("fixture: saved entry must be the A key", fingerprintOfLine(savedLine), HostKeys.fingerprint(HostKeys.pair("A")))

        // Default path: the changed-key dialog offers replacement, and the default answer refuses.
        connectTo("127.0.0.1", port)
        compose.awaitText(CHANGED_TITLE)
        assertTrue("no explicit replace-trusted-key action is offered", changedDialogShown() && compose.textVisible(REPLACE_CHANGED))
        compose.onNodeWithText(REFUSE_CHANGED).performClick()
        assertRefusedWithoutPassword(srvB, "default refuse")
        assertEquals("default refuse changed the saved entry", listOf(savedLine), knownHostsLines(port))
        backKey()
        compose.awaitHome()

        // Explicit path, step 1: choosing replacement opens the second confirmation and changes nothing yet.
        connectTo("127.0.0.1", port)
        compose.awaitText(CHANGED_TITLE)
        compose.onNodeWithText(REPLACE_CHANGED).performClick()
        compose.awaitText(REPLACE_CONFIRM)
        assertEquals("replaced before the second confirmation", listOf(savedLine), knownHostsLines(port))
        assertEquals("password sent before the second confirmation", 0, srvB.passwordAttempts.get())

        // Explicit path, step 2: confirmed. The new key is stored, the old entry is gone, and the connection runs.
        compose.onNodeWithText(REPLACE_CONFIRM).performClick()
        compose.awaitText("Connected ·", substring = true)
        assertEquals("password not sent once replacement is confirmed", 1, srvB.passwordAttempts.get())
        val lines = knownHostsLines(port)
        assertEquals("old entry left behind or duplicated: ${lines.size} lines", 1, lines.size)
        assertEquals("stored key is not the new key", HostKeys.fingerprint(HostKeys.pair("B")), fingerprintOfLine(lines.single()))
        assertFalse("old key still in known_hosts", knownHostsText().contains(savedLine.split(" ")[2]))
    }

    // 9. Same host, different port: separate trust entries. A new port is unknown, not changed.
    @Test
    fun sameHost_differentPort_isSeparateTrustEntry() {
        val p1 = freePort()
        val p2 = freePort()
        val keyA = HostKeys.pair("A")
        val keyB = HostKeys.pair("B")
        server(p1, keyA)
        connectTo("127.0.0.1", p1)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        backKey()
        compose.awaitHome()

        server(p2, keyB)
        connectTo("127.0.0.1", p2)
        compose.awaitText("Verify SSH server identity")
        assertTrue("different port treated as changed", !compose.textVisible("host key changed", substring = true))
        compose.onNodeWithText(HostKeys.fingerprint(keyB), substring = true).assertIsDisplayed()
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        backKey()
        compose.awaitHome()

        val lines = knownHostsText().lines().filter { it.isNotBlank() }
        assertEquals("expected one entry per host:port, got ${lines.size}", 2, lines.size)
        assertTrue(lines.any { it.startsWith("[127.0.0.1]:$p1") })
        assertTrue(lines.any { it.startsWith("[127.0.0.1]:$p2") })
    }

    // 10. Same server reached by another hostname: a separate trust entry, so it prompts.
    @Test
    fun sameServer_otherHostname_isSeparateTrustEntry() {
        val port = freePort()
        val keyA = HostKeys.pair("A")
        server(port, keyA)
        connectTo("127.0.0.1", port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        backKey()
        compose.awaitHome()

        connectTo("localhost", port)
        awaitDialogOrOutcome()
        assertTrue("other hostname did not prompt", dialogShown())
        compose.onNodeWithText("Reject").performClick()
        assertFalse("other hostname entry was saved on reject", knownHostsText().contains("localhost"))
    }

    // 11. Malformed saved entry for the host: it must not be trusted silently.
    @Test
    fun malformedSavedEntry_isNotSilentlyTrusted() {
        val port = freePort()
        val srv = server(port, HostKeys.pair("A"))
        knownHostsFile().writeText("[127.0.0.1]:$port ssh-rsa AAAA%%%not-base64%%%\n")
        connectTo("127.0.0.1", port)
        awaitDialogOrOutcome()
        val connectedSilently = compose.textVisible("Connected ·", substring = true) && !dialogShown()
        assertFalse("malformed saved entry led to a silent connection", connectedSilently)
        log("malformed entry: dialog=${dialogShown()} passwordAttempts=${srv.passwordAttempts.get()}")
    }
}
