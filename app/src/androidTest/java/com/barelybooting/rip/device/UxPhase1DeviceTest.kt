package com.barelybooting.rip.device

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.HISTORY_BUTTON_TAG
import com.barelybooting.rip.ui.HISTORY_ITEM_TAG
import com.barelybooting.rip.ui.IMMEDIATE_INPUT_VIEW_TAG
import com.barelybooting.rip.ui.INPUT_MODE_TAG
import com.barelybooting.rip.ui.INPUT_TAG
import com.barelybooting.rip.ui.MASKED_BUTTON_TAG
import com.barelybooting.rip.ui.MASKED_FIELD_TAG
import com.barelybooting.rip.ui.MODE_COMPOSE_STATE
import com.barelybooting.rip.ui.MODE_IMMEDIATE_STATE
import com.barelybooting.rip.ui.TERMINAL_TAG
import com.barelybooting.rip.ui.TerminalInputView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * UX phase 1 (RI-K): saved-BBS list, one-tap connect, immediate keys, masked entry. The SSH server is the in-process
 * MINA fixture (DeviceSshServer, the RI-G pattern), which echoes what it receives.
 */
class UxPhase1DeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val servers = mutableListOf<DeviceSshServer>()

    /** A name no earlier run can have left in the saved list. */
    private val name = "UX board " + System.nanoTime().toString(36)

    @Before
    fun reset() {
        resetKnownHosts()
        compose.awaitHome()
    }

    @After
    fun stop() {
        servers.forEach { it.stop() }
        servers.clear()
    }

    private fun terminalText(): String =
        compose.onNodeWithTag(TERMINAL_TAG).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

    private fun state(tag: String): String? =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    /** Saves a profile through the editor (Save, not Connect) and returns to the list. */
    private fun saveProfile(host: String, port: Int) {
        compose.openAddBbs()
        compose.typeInto("Name (optional)", name)
        compose.typeInto("BBS host or IP", host)
        compose.typeInto("Port", port.toString())
        compose.typeInto("SSH username", USER)
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.awaitHome()
        compose.awaitText(name)
    }

    private fun connectAndTrust(): Int {
        val port = freePort()
        servers += DeviceSshServer(port, HostKeys.pair("A")).start()
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        return port
    }

    @Test
    fun profileList_saveFavouriteAndDeleteWithConfirmation() {
        saveProfile("bbs.invalid", 2222)
        compose.onNodeWithContentDescription("Pin $name to Favorites").performScrollTo().performClick()
        compose.awaitText("Favorites")
        compose.onNodeWithContentDescription("More for $name").performScrollTo().performClick()
        compose.onNodeWithText("Delete…").performClick()
        compose.awaitText("Delete $name?")
        compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitGone(name, 5_000)
    }

    @Test
    fun oneTapConnect_asksForThePasswordInASecureWindow_thenConnects() {
        val port = freePort()
        val server = DeviceSshServer(port, HostKeys.pair("A")).start().also { servers += it }
        saveProfile("127.0.0.1", port)
        compose.onNodeWithContentDescription("Connect to $name").performScrollTo().performClick()
        compose.awaitText("Connect to $name")
        compose.onNodeWithTag(MASKED_FIELD_TAG).performTextInput(PASSWORD)
        // FLAG_SECURE on the dialog window while the masked field is up.
        val windows = shellOut("dumpsys window windows")
        log("secure windows: " + windows.lines().filter { "SECURE" in it }.joinToString(" | ") { it.trim() })
        assertTrue("no FLAG_SECURE window while the masked field is visible", windows.contains("SECURE"))
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)
        assertEquals(1, server.passwordAttempts.get())
    }

    /**
     * 2026-12-13 (RI-H): hardware keys (an attached keyboard, adb input, a test) must reach the terminal without the
     * user first tapping "Keyboard". Before the fix the invisible input view held no focus until then, so the first
     * Enter went to the first focusable control, Disconnect, and the session closed 2 to 4 seconds after login typing.
     */
    @Test
    fun hardwareKeys_reachTheTerminalWithoutTappingKeyboard_andEnterDoesNotDisconnect() {
        connectAndTrust()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        // rc7 evidence (owner requirement 2026-12-13): where the keys go. The focused View in the activity window,
        // whether that window has input focus, and the system's focused window, before and after sending.
        fun focusState(tag: String): String {
            var s = ""
            instr.runOnMainSync {
                val a = compose.activity
                val f = a.currentFocus
                s = "focusView=${f?.javaClass?.simpleName}(tag=${f?.tag}) windowFocus=${a.hasWindowFocus()} " +
                    "inTouchMode=${a.window.decorView.isInTouchMode}"
            }
            val win = shellOut("dumpsys window").lines().firstOrNull { it.contains("mCurrentFocus") }?.trim()
            val line = "HWKEYS[$tag] $s sys=[$win] ime=${imeShown()} text='${terminalText().takeLast(120)}'"
            log(line)
            return line
        }
        val before = focusState("before")
        instr.sendStringSync("zq")
        instr.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        instr.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        // The echo server returns what it got: the keys reached the terminal, not another control.
        try {
            compose.waitUntil(10_000) { "zq" in terminalText() }
        } catch (e: Throwable) {
            throw AssertionError("keys did not reach the terminal\n$before\n${focusState("after-timeout")}", e)
        }
        focusState("after-ok")
        Thread.sleep(1500)
        assertTrue("session closed by a hardware Enter", compose.textVisible("Connected ·", substring = true))
    }

    @Test
    fun immediateMode_isTheDefault_andSendsEachKeyAtOnce() {
        connectAndTrust()
        assertEquals(MODE_IMMEDIATE_STATE, state(INPUT_MODE_TAG))
        val view = compose.activity.window.decorView.findViewWithTag<TerminalInputView>(IMMEDIATE_INPUT_VIEW_TAG)
        compose.runOnUiThread {
            val ic = view.onCreateInputConnection(EditorInfo())
            ic.commitText("hi", 1)
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Q))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Q))
        }
        // The echo server returns what it got, unbuffered: three keys, no Send press, no Enter.
        compose.waitUntil(10_000) { "hiq" in terminalText() }
    }

    @Test
    fun maskedEntry_neverReachesHistoryTheComposerTheProfileFilesOrTheLog() {
        val secret = "masked-" + System.nanoTime().toString(36)
        connectAndTrust()
        compose.onNodeWithTag(INPUT_MODE_TAG).performClick()
        assertEquals(MODE_COMPOSE_STATE, state(INPUT_MODE_TAG))
        compose.onNodeWithTag(INPUT_TAG).performTextInput("hello")
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithTag(MASKED_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MASKED_FIELD_TAG).performTextInput(secret)
        compose.onNode(hasText("Send") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        // Path 1: composer history and the composer itself.
        log("MASKED before History tap: ime=${imeShown()} historyBounds=${compose.onNodeWithTag(HISTORY_BUTTON_TAG).fetchSemanticsNode().boundsInRoot}")
        compose.onNodeWithTag(HISTORY_BUTTON_TAG).performClick()
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag(HISTORY_ITEM_TAG).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("history did not open: ime=${imeShown()} historyBounds=" +
                "${compose.onNodeWithTag(HISTORY_BUTTON_TAG).fetchSemanticsNode().boundsInRoot} " +
                "dialogs=${compose.onAllNodes(isDialog()).fetchSemanticsNodes().size}", e)
        }
        val items = compose.onAllNodesWithTag(HISTORY_ITEM_TAG).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        log("history items: $items")
        assertTrue("ordinary line missing from history: $items", items.any { it == "hello" })
        assertFalse("masked value in history", items.any { secret in it })
        assertFalse("masked value in the composer", compose.onAllNodes(hasText(secret, substring = true) and hasTestTag(INPUT_TAG)).fetchSemanticsNodes().isNotEmpty())
        // Path 4: nothing under the app's private files holds it (profile list, rc3 profile, known_hosts).
        val leaked = appContext.filesDir.walkTopDown().filter { it.isFile }.filter { f -> secret.toByteArray().let { s -> f.readBytes().let { b -> b.indices.any { i -> i + s.size <= b.size && s.indices.all { b[i + it] == s[it] } } } } }.map(File::getPath).toList()
        assertEquals(emptyList<String>(), leaked)
        // Path 3: the app logged nothing containing it.
        assertFalse("masked value in logcat", shellOut("logcat -d").contains(secret))
    }
}
