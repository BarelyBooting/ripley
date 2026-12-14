package com.barelybooting.rip.device

import android.app.UiAutomation
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.session.ConnectForm
import com.barelybooting.rip.ui.AboutText
import com.barelybooting.rip.ui.KEYBOARD_BUTTON_TAG
import com.barelybooting.rip.ui.KeyboardRaise
import com.barelybooting.rip.ui.TERMINAL_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * UX review device tests (docs/UX-REVIEW-STATUS.md). Written, not yet run. They use the offline demo wherever a
 * session is not the subject, so no SSH server is needed and no host-key rule is touched.
 */
class UxDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun reset() {
        resetKnownHosts()
        // Since UX phase 1 the app opens on the saved-BBS list; the editor opens fresh (SSH) from Add BBS.
        compose.awaitHome()
    }

    private fun back() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    private fun openDemo() {
        compose.onNodeWithText("Offline graphics demo").performScrollTo().performClick()
        compose.awaitText("Offline demo", substring = true)
    }

    @Test
    fun connectWithEmptyHost_staysOnForm_andSaysWhy() {
        compose.openAddBbs()
        compose.typeInto("BBS host or IP", "")
        // The editor is taller than the rc3 form: hide the keyboard so the scroll and the tap land on a settled layout.
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.awaitText(ConnectForm.SUMMARY_ERROR)
        compose.awaitText(ConnectForm.HOST_ERROR)
        assertTrue("left the connect form", compose.textVisible("BBS host or IP"))
        assertFalse("reached the terminal", compose.textVisible("Connecting…"))
    }

    @Test
    fun keyboardButton_reachesAFinalStateWithinItsWindow_andBackHidesItKeepingTheSession() {
        openDemo()
        compose.onNodeWithTag(KEYBOARD_BUTTON_TAG).performClick()
        compose.waitUntil(9_000) {
            val s = compose.keyboardState()
            s == KeyboardRaise.STATE_SHOWN || s == KeyboardRaise.STATE_UNAVAILABLE
        }
        val state = compose.keyboardState()
        log("keyboard final state=$state systemShown=${imeShown()}")
        assumeTrue("the system did not raise the keyboard (state=$state); see log", state == KeyboardRaise.STATE_SHOWN)
        assertTrue("app says shown but the input method is not showing", waitFor(2_000) { imeShown() })
        back()
        assertTrue("Back did not hide the keyboard", waitForImeHidden())
        compose.waitUntil(5_000) { compose.keyboardState() == KeyboardRaise.STATE_HIDDEN }
        assertTrue("first Back with the keyboard up left the terminal", compose.textVisible("Offline demo", substring = true))
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(100)
        return cond()
    }

    @Test
    fun backOnTheTerminalWithKeyboardDown_returnsToTheConnectForm() {
        openDemo()
        assumeTrue("precondition: keyboard is up", waitForImeHidden())
        back()
        compose.awaitHome()
    }

    @Test
    fun keyBar_hasEscapeAndArrows_andFKeysAfterTheToggle_andCtrlArms() {
        openDemo()
        listOf("Escape", "Tab", "Up arrow", "Down arrow", "Left arrow", "Right arrow", "Enter", "Backspace").forEach {
            compose.onNodeWithContentDescription(it).assertExistsCompat()
        }
        assertFalse("F-keys shown before the toggle", compose.textVisible("F10"))
        // 0.9.0: the key bar is two fixed rows (no sideways scroll), so the toggle and Ctrl are tapped in place.
        compose.onNodeWithContentDescription("Function and navigation keys").performClick()
        compose.awaitText("F10")
        compose.awaitText("PgDn")
        val ctrl = compose.onNodeWithContentDescription("Control modifier")
        ctrl.performClick()
        val state = ctrl.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Ctrl did not arm: $state", state?.startsWith("Armed") == true)
    }

    @Test
    fun terminalExposesItsTextToAccessibility() {
        openDemo()
        val desc = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        assertTrue("no terminal description: '$desc'", desc.startsWith("BBS terminal"))
    }

    @Test
    fun about_showsAttributionAndTheShippedNotices_andBackReturns() {
        compose.onNodeWithText("About and licenses").performScrollTo().performClick()
        compose.awaitText(AboutText.NON_AFFILIATION, substring = true)
        assertTrue(compose.textVisible(AboutText.NO_OWNERSHIP, substring = true))
        assertTrue(compose.textVisible(AboutText.TELEGRAFIX_TRADEMARK, substring = true))
        assertFalse(compose.textVisible("TODO-RULING", substring = true))
        // Third-party notices are packaged under assets/licences and listed by file name.
        assertTrue(compose.textVisible("NOTICE.txt"))
        assertTrue(compose.textVisible("RIPLIB-MIT-LICENSE.txt"))
        assertFalse(compose.textVisible("No license files are packaged", substring = true))
        back()
        compose.awaitHome()
    }

    @Test
    fun landscape_movesControlsToARail_andGivesTheTerminalMostOfTheHeight() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        openDemo()
        try {
            assertTrue("could not rotate", ui.setRotation(UiAutomation.ROTATION_FREEZE_90))
            compose.waitUntil(10_000) {
                val r = compose.onRoot().fetchSemanticsNode().size
                r.width > r.height
            }
            compose.waitForIdle()
            val root = compose.onRoot().fetchSemanticsNode().size
            val terminal = compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().boundsInRoot
            log("landscape root=${root.width}x${root.height} terminal=$terminal")
            assertTrue(
                "terminal is only ${terminal.height}px of ${root.height}px: controls are still stacked above it",
                terminal.height >= root.height * 0.6f,
            )
            compose.onNodeWithTag(KEYBOARD_BUTTON_TAG).assertExistsCompat()
            // The demo has no live session, so the end button reads "Close" (0.9.0; rc7 said "Disconnect").
            assertEquals(true, compose.textVisible("Close"))
        } finally {
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }
}

/** assertExists without importing the whole assertions set at each call site. */
private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsCompat() {
    fetchSemanticsNode()
}
