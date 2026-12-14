package com.barelybooting.rip.device

import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.session.HostKeyChange
import com.barelybooting.rip.session.SessionViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * D-011 item B on device. Drives the real SessionViewModel (the one the activity owns) with a changed key, and calls
 * answerChangedKey(replace = true) directly at the first stage. That must not replace the saved key. Only after the
 * confirm stage is reached may the same call replace it.
 */
class ReplaceGateDeviceTest {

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

    private fun vm(): SessionViewModel = ViewModelProvider(compose.activity)[SessionViewModel::class.java]

    private fun connectTo(port: Int) {
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
    }

    private fun knownHostsLines(port: Int): List<String> =
        knownHostsText().lines().filter { it.startsWith("[127.0.0.1]:$port ") }

    private fun fingerprintOfLine(line: String): String {
        val blob = java.util.Base64.getDecoder().decode(line.trim().split(Regex("\\s+"))[2])
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(blob)
        return "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    @Test
    fun directReplaceAtFirstStage_doesNotReplace_confirmedStageDoes() {
        val port = freePort()
        servers += DeviceSshServer(port, HostKeys.pair("A")).start()
        connectTo(port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        // Back out of the session, as the Back test does. The keyboard is down after pressConnect.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.awaitHome()
        servers.forEach { it.stop() }
        servers.clear()
        val srvB = DeviceSshServer(port, HostKeys.pair("B")).start().also { servers += it }
        val savedLine = knownHostsLines(port).single()

        connectTo(port)
        compose.awaitText("Host key changed")
        val req = vm().changedKey.value
        assertNotNull("no changed-key request reached the ViewModel", req)
        req!!

        // Direct call at the first stage. It must be ignored: no stage change, no replacement, no password.
        compose.runOnUiThread { vm().answerChangedKey(req, true) }
        compose.waitForIdle()
        assertEquals("first stage moved without an offer", HostKeyChange.Stage.REFUSE_OR_REPLACE, req.stage.value)
        assertTrue("direct replace at the first stage cleared the dialog", vm().changedKey.value === req)
        assertEquals("direct replace at the first stage changed known_hosts", listOf(savedLine), knownHostsLines(port))
        assertEquals("password sent after a direct replace at the first stage", 0, srvB.passwordAttempts.get())
        assertFalse("direct replace at the first stage reached Connected", compose.textVisible("Connected ·", substring = true))

        // The real path: offer, then confirm at the second stage.
        compose.runOnUiThread { vm().offerReplaceChangedKey(req) }
        compose.awaitText("Replace and connect")
        compose.runOnUiThread { vm().answerChangedKey(req, true) }
        compose.awaitText("Connected ·", substring = true)
        val lines = knownHostsLines(port)
        assertEquals("replacement did not leave exactly one entry: ${lines.size}", 1, lines.size)
        assertEquals("stored key is not the new key", HostKeys.fingerprint(HostKeys.pair("B")), fingerprintOfLine(lines.single()))
    }
}
