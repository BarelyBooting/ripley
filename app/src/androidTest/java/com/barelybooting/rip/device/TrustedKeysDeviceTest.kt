package com.barelybooting.rip.device

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.TRUSTED_KEYS_BUTTON_TAG
import com.barelybooting.rip.ui.TRUSTED_KEY_CONFIRM_TAG
import com.barelybooting.rip.ui.TRUSTED_KEY_REMOVE_TAG
import com.barelybooting.rip.ui.TrustedKeysText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** #16 on the device: a key removed on the trusted-keys screen is asked for again on the next connection. */
class TrustedKeysDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private var server: DeviceSshServer? = null

    @Before
    fun resetState() {
        resetKnownHosts()
        compose.awaitHome()
    }

    @After
    fun stopServer() {
        server?.stop()
    }

    private fun connect(port: Int) {
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
    }

    private fun disconnect() {
        compose.onNodeWithTag(DISCONNECT_TAG).performClick()
        compose.awaitHome()
    }

    @Test
    fun removingAKey_makesTheNextConnectionAskForTrustAgain() {
        val key = HostKeys.pair("A")
        val port = freePort()
        val srv = DeviceSshServer(port, key).start().also { server = it }

        connect(port)
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        disconnect()

        compose.onHomeNode(hasText("About and licenses")).performClick()
        compose.onNodeWithTag(TRUSTED_KEYS_BUTTON_TAG).performScrollTo().performClick()
        compose.awaitText(HostKeys.fingerprint(key))
        compose.awaitText("127.0.0.1, port $port")
        compose.onNodeWithTag(TRUSTED_KEY_REMOVE_TAG).performScrollTo().performClick()
        compose.awaitText(TrustedKeysText.CONFIRM_TITLE)
        compose.onNodeWithTag(TRUSTED_KEY_CONFIRM_TAG).performClick()
        compose.awaitText(TrustedKeysText.EMPTY)
        assertEquals("", knownHostsText().trim())
        compose.onNodeWithText(TrustedKeysText.BACK).performScrollTo().performClick()
        compose.onNodeWithText("Back").performScrollTo().performClick()
        compose.awaitHome()

        connect(port)
        compose.awaitText("Verify SSH server identity")
        assertEquals("password sent before trust", 1, srv.passwordAttempts.get())
        compose.onNodeWithText("Reject").performClick()
    }
}
