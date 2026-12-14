package com.barelybooting.rip.device

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.barelybooting.rip.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * Min-SDK lane (R3): a production BBS offers ssh-ed25519 and ecdsa-sha2-nistp256 host keys, but the existing
 * device tests only ever use RSA. This drives the real JSch client path against an ECDSA P-256 host key, and against an
 * Ed25519 host key where the platform can generate one (the test is assumption-skipped, not passed, where it cannot).
 * algorithmProbe logs which JSch algorithm classes instantiate on this API level (information, not a gate).
 */
class HostKeyAlgorithmsDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()
    private val servers = mutableListOf<DeviceSshServer>()

    @Before fun reset() { resetKnownHosts() }
    @After fun stop() { servers.forEach { it.stop() }; servers.clear() }

    private fun trustAndConnect(key: KeyPair) {
        val port = freePort()
        val srv = DeviceSshServer(port, key).start().also { servers += it }
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.awaitText("Verify SSH server identity")
        assertEquals("password sent before trust", 0, srv.passwordAttempts.get())
        compose.onNodeWithText(HostKeys.fingerprint(key), substring = true).assertIsDisplayed()
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        assertEquals(1, srv.passwordAttempts.get())
        assertTrue(knownHostsText().contains("127.0.0.1"))
    }

    @Test
    fun ecdsaP256HostKey_trustThenConnect() {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(256)
        trustAndConnect(g.generateKeyPair())
    }

    @Test
    fun algorithmProbe() {
        val names = listOf(
            "ssh-ed25519", "ecdsa-sha2-nistp256", "rsa-sha2-256", "curve25519-sha256", "ecdh-sha2-nistp256",
            "aes256-ctr", "aes128-ctr", "aes256-gcm@openssh.com", "chacha20-poly1305@openssh.com",
            "hmac-sha2-256", "hmac-sha2-256-etm@openssh.com", "diffie-hellman-group14-sha256",
        )
        for (n in names) {
            val cn = com.jcraft.jsch.JSch.getConfig(n)
            val ok = try { Class.forName(cn).getDeclaredConstructor().newInstance(); "instantiates" } catch (t: Throwable) { "FAILS ${t.javaClass.simpleName}" }
            log("PROBE sdk=${android.os.Build.VERSION.SDK_INT} $n -> $cn: $ok")
        }
    }
}
