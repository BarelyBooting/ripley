package com.barelybooting.rip.device

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.data.ProfileStore
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.ui.CLEAR_DATA_BUTTON_TAG
import com.barelybooting.rip.ui.CLEAR_DATA_HOST_KEYS_TAG
import com.barelybooting.rip.ui.ClearDataText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * #19 on the device: deleting a board removes its last-connection record, and "Clear connection data" in About removes
 * the record and, only when its box is ticked, the trusted host keys. The record is seeded through the app's own
 * ProfileStore (the instrumentation runs in the app process). No network is used.
 */
class ConnectionDataDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** A name and host no earlier run can have left in the saved list. */
    private val tag = System.nanoTime().toString(36)
    private val name = "Data board $tag"
    private val host = "data-$tag.invalid"

    /** Stands in for a trusted key line; the test only checks whether the file is kept or removed. */
    private val keyLine = "[$host]:2222 ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIAABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4f\n"

    @Before
    fun reset() {
        resetKnownHosts()
        compose.awaitHome()
    }

    private fun record(): Profile? = runBlocking { ProfileStore(appContext).profile.first() }

    private fun seedRecord() = runBlocking {
        ProfileStore(appContext).save(Profile(host, "2222", USER, true, GraphicsMode.RIP_154))
        assertNotNull("seeded record", record())
    }

    private fun awaitRecordGone() {
        compose.waitUntil(5_000) { record() == null }
        assertNull(record())
    }

    private fun openAbout() {
        compose.onHomeNode(hasText("About and licenses")).performClick()
        compose.onNodeWithTag(CLEAR_DATA_BUTTON_TAG).performScrollTo()
    }

    private fun clear(hostKeys: Boolean) {
        compose.onNodeWithTag(CLEAR_DATA_BUTTON_TAG).performScrollTo().performClick()
        compose.awaitText(ClearDataText.TITLE)
        if (hostKeys) compose.onNodeWithTag(CLEAR_DATA_HOST_KEYS_TAG).performClick()
        compose.onNode(hasText(ClearDataText.CONFIRM) and hasAnyAncestor(isDialog())).performClick()
        compose.awaitText(if (hostKeys) ClearDataText.DONE_WITH_KEYS else ClearDataText.DONE)
    }

    @Test
    fun deletingABoard_removesItsLastConnectionRecord() {
        compose.openAddBbs()
        compose.typeInto("Name (optional)", name)
        compose.typeInto("BBS host or IP", host)
        compose.typeInto("Port", "2222")
        compose.typeInto("SSH username", USER)
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.awaitHome()
        compose.awaitText(name)
        seedRecord()
        compose.onHomeNode(hasContentDescription("More for $name")).performClick()
        compose.onNodeWithText("Delete…").performClick()
        compose.awaitText("Delete $name?")
        compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitGone(name, 5_000)
        awaitRecordGone()
    }

    @Test
    fun clearConnectionData_keepsHostKeysUnlessTheBoxIsTicked() {
        seedRecord()
        knownHostsFile().writeText(keyLine)
        openAbout()
        clear(hostKeys = false)
        awaitRecordGone()
        assertEquals("host keys removed without being asked", keyLine, knownHostsText())

        seedRecord()
        clear(hostKeys = true)
        awaitRecordGone()
        compose.waitUntil(5_000) { !knownHostsFile().exists() }
        assertFalse("known_hosts still exists", knownHostsFile().exists())
    }

    @Test
    fun clearConnectionData_cancelChangesNothing() {
        seedRecord()
        knownHostsFile().writeText(keyLine)
        openAbout()
        compose.onNodeWithTag(CLEAR_DATA_BUTTON_TAG).performScrollTo().performClick()
        compose.awaitText(ClearDataText.TITLE)
        compose.onNodeWithTag(CLEAR_DATA_HOST_KEYS_TAG).performClick()
        compose.onNode(hasText(ClearDataText.CANCEL) and hasAnyAncestor(isDialog())).performClick()
        compose.awaitGone(ClearDataText.TITLE, 5_000)
        assertNotNull("Cancel cleared the record", record())
        assertEquals("Cancel removed host keys", keyLine, knownHostsText())
        runBlocking { ProfileStore(appContext).clear() }
    }
}
