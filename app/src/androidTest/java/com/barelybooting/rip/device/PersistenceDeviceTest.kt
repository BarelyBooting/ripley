package com.barelybooting.rip.device

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.barelybooting.rip.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Persistence across a real app restart. The app process must be killed between the two runs:
 *
 *   run 1: -e class com.barelybooting.rip.device.PersistenceSeedDeviceTest
 *   adb shell am force-stop com.barelybooting.rip
 *   run 2: -e class com.barelybooting.rip.device.PersistenceRestartDeviceTest
 *
 * Instrumentation runs in the app's process, so the second run starts with a fresh process and
 * only the app's private files (known_hosts, the saved fixtures) carry over. The server is started
 * again in run 2 with the same persisted key, so the identity is unchanged.
 */

/** Run 1. Resets trust, trusts key A through the dialog, records the port, and ends. */
class PersistenceSeedDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun seed_trustKeyAThroughDialog() {
        resetKnownHosts()
        val port = freePort()
        val srv = DeviceSshServer(port, HostKeys.pair("A")).start()
        try {
            compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
            compose.pressConnect()
            compose.awaitText("Verify SSH server identity")
            compose.onNodeWithText("Trust and continue").performClick()
            compose.awaitText("Connected ·", substring = true)
            assertEquals(1, srv.passwordAttempts.get())
            SeedState.savePort(port)
            assertTrue(knownHostsText().contains("[127.0.0.1]:$port"))
            log("seed: trusted key A on 127.0.0.1:$port; known_hosts has ${knownHostsText().lines().count { it.isNotBlank() }} entries")
        } finally {
            srv.stop()
        }
    }
}

/** Run 2, after the process was killed. Trust must have survived the restart. */
class PersistenceRestartDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val servers = mutableListOf<DeviceSshServer>()

    @After
    fun stopServers() {
        servers.forEach { it.stop() }
        servers.clear()
    }

    /** Matching key after restart: connects with no dialog. This is the control for the next test. */
    @Test
    fun restart_matchingKeyStillConnectsWithoutDialog() {
        val port = SeedState.port()
        assertTrue("precondition: trust entry from run 1 is missing", knownHostsText().contains("[127.0.0.1]:$port"))
        val srv = DeviceSshServer(port, HostKeys.pair("A")).start().also { servers += it }
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.awaitText("Connected ·", substring = true)
        assertFalse("trusted key prompted again after restart", compose.textVisible("Verify SSH server identity"))
        assertEquals(1, srv.passwordAttempts.get())
    }

    /**
     * Changed key after restart: never connected, no password. The changed-key dialog is shown and the
     * test answers it with its default, Refuse, as a user would. It is not the first-use trust prompt.
     */
    @Test
    fun restart_changedKeyStillRefusedWithoutPassword() {
        val port = SeedState.port()
        assertTrue("precondition: trust entry from run 1 is missing", knownHostsText().contains("[127.0.0.1]:$port"))
        val srv = DeviceSshServer(port, HostKeys.pair("B")).start().also { servers += it }
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.waitUntil(25_000) {
            compose.textVisible("Host key changed") || compose.textVisible("Connection ended", substring = true) ||
                compose.textVisible("Connected ·", substring = true)
        }
        compose.awaitText("Host key changed")
        compose.onNodeWithText("Refuse (keep saved key)").performClick()
        compose.waitUntil(25_000) {
            compose.textVisible("Connection ended", substring = true) || compose.textVisible("Connected ·", substring = true)
        }
        assertFalse("changed key must not prompt after restart", compose.textVisible("Verify SSH server identity"))
        assertFalse("changed key connected after restart", compose.textVisible("Connected ·", substring = true))
        assertTrue("changed key not reported", compose.textVisible("host key changed", substring = true))
        assertEquals("password reached changed server after restart", 0, srv.passwordAttempts.get())
    }
}
