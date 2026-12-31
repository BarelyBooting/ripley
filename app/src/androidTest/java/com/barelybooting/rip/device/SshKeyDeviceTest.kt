package com.barelybooting.rip.device

import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.sshkey.Ed25519Key
import com.barelybooting.rip.sshkey.PublicKeyLine
import com.barelybooting.rip.sshkey.SshKeyVault
import com.barelybooting.rip.ui.SSH_KEY_CREATE_TAG
import com.barelybooting.rip.ui.SSH_KEY_DELETE_CONFIRM_TAG
import com.barelybooting.rip.ui.SSH_KEY_DELETE_TAG
import com.barelybooting.rip.ui.SSH_KEY_MANAGE_TAG
import com.barelybooting.rip.ui.SSH_KEY_PUBLIC_TAG
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * #11 on a real Android: the key store with Android Keystore, the key screen, and what autofill is told. The login
 * itself is covered on the JVM (SshKeyLoginTest); MINA on Android cannot read an Ed25519 user key in the shared run.
 */
class SshKeyDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()
    private val vault get() = SshKeyVault(appContext)

    @Before
    @After
    fun noKey() = runBlocking { vault.delete() }

    @Test
    fun keystoreRoundTrip_signs_andDeleteEndsIt() = runBlocking {
        val seed = Ed25519Key.newSeed()
        assertTrue(vault.save(seed))
        val key = vault.loginKey()!!
        val data = "device".toByteArray()
        val ok = Ed25519Signer().run {
            init(false, Ed25519PublicKeyParameters(Ed25519Key.publicBytes(seed)))
            update(data, 0, data.size)
            verifySignature(key.sign(data))
        }
        assertTrue(ok)
        val file = File(appContext.filesDir, "datastore/ssh_key.preferences_pb").readBytes()
        assertFalse(String(seed, Charsets.ISO_8859_1) in String(file, Charsets.ISO_8859_1))
        vault.delete()
        assertNull(vault.loginKey())
        assertTrue(runCatching { key.sign(data) }.isFailure)
    }

    @Test
    fun createThenDelete_throughTheScreen() {
        compose.openAddBbs()
        compose.onNodeWithTag(SSH_KEY_MANAGE_TAG).performScrollTo().performClick()
        awaitTag(SSH_KEY_CREATE_TAG)
        compose.onNodeWithTag(SSH_KEY_CREATE_TAG).performScrollTo().performClick()
        awaitTag(SSH_KEY_PUBLIC_TAG)
        val shown = compose.onNodeWithTag(SSH_KEY_PUBLIC_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertTrue(shown, PublicKeyLine.isPublicKeyLine(shown))
        assertEquals(shown, runBlocking { vault.info.first() }?.line)
        compose.onNodeWithTag(SSH_KEY_DELETE_TAG).performScrollTo().performClick()
        awaitTag(SSH_KEY_DELETE_CONFIRM_TAG)
        assertNotNull("deleting asks first", runBlocking { vault.info.first() })
        compose.onNodeWithTag(SSH_KEY_DELETE_CONFIRM_TAG).performClick()
        awaitTag(SSH_KEY_CREATE_TAG)
        assertNull(runBlocking { vault.info.first() })
    }

    @Test
    fun autofill_isToldAboutTheTwoSshFields_only() {
        compose.openAddBbs()
        compose.openAdvanced()
        assertEquals(ContentType.Username, field("SSH username").getOrNull(SemanticsProperties.ContentType))
        assertEquals(ContentType.Password, field("SSH password (not saved)").getOrNull(SemanticsProperties.ContentType))
        assertNull(field("BBS host or IP").getOrNull(SemanticsProperties.ContentType))
    }

    @Test
    fun hiddenEntry_optsOutOfAutofill() {
        compose.runOnUiThread {
            compose.activity.setContentView(
                androidx.compose.ui.platform.ComposeView(compose.activity).apply {
                    setContent {
                        com.barelybooting.rip.ui.MaskedEntryDialog("t", "l", "e", onSend = { _, _ -> }, onCancel = {})
                    }
                },
            )
        }
        awaitTag(com.barelybooting.rip.ui.MASKED_FIELD_TAG)
        val config = compose.onNodeWithTag(com.barelybooting.rip.ui.MASKED_FIELD_TAG).fetchSemanticsNode().config
        assertEquals(ContentDataType.None, config.getOrNull(SemanticsProperties.ContentDataType))
    }

    private fun field(label: String): SemanticsConfiguration =
        compose.onNode(hasSetTextAction() and hasAnyDescendant(hasText(label)), useUnmergedTree = true).fetchSemanticsNode().config

    private fun awaitTag(tag: String) =
        compose.waitUntil(20_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}
