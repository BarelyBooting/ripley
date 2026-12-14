package com.barelybooting.rip.device

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG
import com.barelybooting.rip.ui.DISCONNECT_STAY_TAG
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.KEYBOARD_BUTTON_TAG
import com.barelybooting.rip.ui.KeyboardRaise
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Back on the terminal, as written in RipleyApp.kt (current answer rc7, 2026-12-13):
 *  - Back with the keyboard up hides the keyboard and keeps the session.
 *  - The next Back, with the keyboard down, offers Disconnect; only the confirm ends the session.
 * Superseded (D-011 item A to rc6): the Back with the keyboard down ended the session at once.
 * A precondition that cannot be set up is an Assume (reported as skipped), never a pass.
 */
class SecondBackDeviceTest {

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

    private fun pressBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    /** Connects to a fresh server, trusts its key on first use, and waits for the terminal. */
    private fun connectAndTrust() {
        val port = freePort()
        servers += DeviceSshServer(port, HostKeys.pair("A")).start()
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
    }

    /** The terminal's Keyboard button focuses its input and raises the soft keyboard. */
    private fun raiseKeyboard(): Boolean {
        // Seen in run 5 of 10 and once in 8 repeats (2026-12-06): no keyboard within 5 s of the tap. The app now retries inside itself
        // and publishes its own verdict on the Keyboard button (shown, or "did not appear" after 3 attempts), so this
        // waits for that verdict instead of a fixed time, and compares it with the system's own state. Two taps at
        // most, never throws, and a failure logs focus and IME state.
        for (attempt in 1..2) {
            compose.onNodeWithTag(KEYBOARD_BUTTON_TAG).performClick()
            try {
                compose.waitUntil(9_000) {
                    val s = compose.keyboardState()
                    s == KeyboardRaise.STATE_SHOWN || s == KeyboardRaise.STATE_UNAVAILABLE
                }
            } catch (e: Throwable) {
                log("raiseKeyboard: no verdict from the app within 9 s: ${compose.keyboardState()}")
            }
            val app = compose.keyboardState()
            val end = System.currentTimeMillis() + 2_000
            while (!imeShown() && System.currentTimeMillis() < end) Thread.sleep(100)
            log("raiseKeyboard: attempt $attempt app=$app system=${imeShown()}")
            if (app == KeyboardRaise.STATE_SHOWN && imeShown()) return true
            log("raiseKeyboard: attempt $attempt failed; focus=" +
                shellOut("dumpsys window").lines().firstOrNull { it.contains("mCurrentFocus") }?.trim() +
                " ime=" + shellOut("dumpsys input_method").lines().filter {
                    it.contains("mInputShown") || it.contains("mCurFocusedWindow") || it.contains("mImeWindowVis")
                }.joinToString(" | ") { it.trim() })
        }
        return false
    }

    @Test
    fun backWithKeyboardUp_hidesKeyboardAndKeepsSession() {
        connectAndTrust()
        assumeTrue("precondition: the keyboard did not come up", raiseKeyboard())
        pressBack()
        compose.waitForIdle()
        assertTrue("Back with the keyboard up did not hide it", waitForImeHidden())
        assertTrue("Back with the keyboard up ended the session", compose.textVisible("Connected ·", substring = true))
        assertFalse("Back with the keyboard up left the terminal", compose.homeVisible())
    }

    /** The app window's own answer (WindowInsets) to "is the soft keyboard showing". */
    private fun imeVisible(): Boolean {
        var v = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            v = androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) ?: false
        }
        return v
    }

    /**
     * Owner requirement (2026-12-13): before each Back that is meant to reach the app, establish that the keyboard is
     * down and assert it. The keyboard follows a text screen (rc6), so it may have come up by itself; it is lowered
     * with the app's own Hide keyboard button, never with a Back, so every Back below is counted.
     */
    private fun keyboardDownThenBack(what: String) {
        if (imeVisible()) {
            log("BACKTEST[$what] keyboard up (insets); lowering it with Hide keyboard")
            compose.onNodeWithTag(KEYBOARD_BUTTON_TAG).performClick()
            compose.waitUntil(5_000) { !imeVisible() }
        }
        compose.waitForIdle()
        val ime = imeVisible()
        log("BACKTEST[$what] before Back: imeInsets=$ime imeSystem=${imeShown()}")
        assertFalse("keyboard is showing before $what (insets)", ime)
        pressBack()
    }

    /** rc7: the "Disconnect?" question is up and the session is still live behind it. */
    private fun assertAsked(what: String) {
        compose.waitUntil(5_000) { compose.disconnectAsked() }
        assertTrue("$what ended the session without asking", compose.textVisible("Connected ·", substring = true))
        assertFalse("$what left the terminal without asking", compose.homeVisible())
    }

    @Test
    fun secondBack_withKeyboardDown_offersDisconnect() {
        connectAndTrust()
        assumeTrue("precondition: the keyboard did not come up", raiseKeyboard())
        pressBack()
        assumeTrue("precondition: the first Back did not hide the keyboard", waitForImeHidden())
        pressBack()
        assertAsked("the second Back")
        compose.onNodeWithTag(DISCONNECT_CONFIRM_TAG).performClick()
        compose.awaitHome(confirmDisconnect = false)
    }

    /**
     * rc7 (supersedes rc6's backWithKeyboardDown_endsSessionInOneStep): Back with the keyboard down asks; "Stay
     * connected" keeps the session; Back on the question is also "stay"; Disconnect ends it.
     */
    @Test
    fun backWithKeyboardDown_asks_stayKeeps_confirmEnds() {
        connectAndTrust()
        keyboardDownThenBack("first Back")
        assertAsked("Back")
        compose.onNodeWithTag(DISCONNECT_STAY_TAG).performClick()
        compose.waitUntil(5_000) { !compose.disconnectAsked() }
        assertTrue("Stay connected ended the session", compose.textVisible("Connected ·", substring = true))
        keyboardDownThenBack("second Back")
        assertAsked("Back again")
        keyboardDownThenBack("Back on the question")   // Back on the question: stay
        compose.waitUntil(5_000) { !compose.disconnectAsked() }
        assertTrue("Back on the question ended the session", compose.textVisible("Connected ·", substring = true))
        keyboardDownThenBack("third Back")
        assertAsked("third Back")
        compose.onNodeWithTag(DISCONNECT_CONFIRM_TAG).performClick()
        compose.awaitHome(confirmDisconnect = false)
        assertFalse("still connected after confirming", compose.textVisible("Connected ·", substring = true))
    }

    /** rc7: the Disconnect button asks the same question; a session that already ended leaves without asking. */
    @Test
    fun disconnectButton_asks_andEndedSessionLeavesAtOnce() {
        connectAndTrust()
        compose.onNodeWithTag(DISCONNECT_TAG).performClick()
        assertAsked("the Disconnect button")
        compose.onNodeWithTag(DISCONNECT_STAY_TAG).performClick()
        compose.waitUntil(5_000) { !compose.disconnectAsked() }
        // The server goes away: network loss is a state, not a question.
        servers.forEach { it.stop() }
        compose.waitUntil(20_000) { !compose.textVisible("Connected ·", substring = true) }
        compose.onNodeWithTag(DISCONNECT_TAG).performClick()
        compose.awaitHome(timeoutMs = 5_000, confirmDisconnect = false)
    }
}
