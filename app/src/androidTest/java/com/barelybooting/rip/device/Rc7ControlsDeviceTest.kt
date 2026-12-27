package com.barelybooting.rip.device

import android.app.UiAutomation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.STATUS_FULL_TAG
import com.barelybooting.rip.ui.STATUS_TAG
import com.barelybooting.rip.ui.SessionControls
import com.barelybooting.rip.ui.VIEW_ANSI_STATE
import com.barelybooting.rip.ui.VIEW_MODE_TAG
import com.barelybooting.rip.ui.VIEW_RIP_STATE
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * rc7 session controls (coordinator's review of the owner's rc5 screenshots, 2026-12-13):
 *  1. all four arrows on screen without scrolling the key bar (screenshot 09/13: the right arrow was off screen);
 *  2. Disconnect away from Ctrl (its own place under the picture, not in the key bar);
 *  3. the RIP/ANSI view and the Ctrl latch say their state plainly;
 *  5. the status line is never only "...": a failure shows whole, and a tap shows any status whole.
 * Item 2's question and Back are in SecondBackDeviceTest; item 4 (aspect fit) in LayoutDeviceTest.
 * The arrow and Ctrl tests find keys by their TalkBack descriptions, which rc6 has too, so they run on rc6 as well.
 */
class Rc7ControlsDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val ui: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val dp: Float get() = appContext.resources.displayMetrics.density

    @Before
    fun reset() {
        resetKnownHosts()
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.awaitHome()
    }

    @After
    fun unfreeze() {
        ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(800)
        val bmp = ui.takeScreenshot() ?: return
        val dir = java.io.File(appContext.filesDir, "layout-shots").apply { mkdirs() }
        java.io.File(dir, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun openDemo() {
        compose.onNodeWithText("Offline graphics demo").performScrollTo().performClick()
        compose.awaitText("Offline demo", substring = true)
        compose.waitForIdle()
    }

    @Test
    fun allFourArrows_areOnScreenWithoutScrolling() {
        openDemo()
        val rootW = compose.onRoot().fetchSemanticsNode().size.width
        val seen = mutableListOf<String>()
        listOf("Left arrow", "Up arrow", "Down arrow", "Right arrow").forEach { name ->
            val node = compose.onNodeWithContentDescription(name)
            val r = node.fetchSemanticsNode().boundsInRoot
            log("RC7 arrow $name bounds=$r root width=$rootW")
            seen += "$name=$r"
            node.assertIsDisplayed()
            // Whole button on screen, not a sliver at the edge of the scrolled bar.
            assertTrue("$name is cut off: $r (screen width $rootW)", r.width >= 40f * dp && r.left >= 0f && r.right <= rootW + 1f)
        }
        log("RC7 arrows ${seen.joinToString()}")
        // And not one shaved by the edge of a scrolled bar: all four the same width.
        val widths = listOf("Left arrow", "Up arrow", "Down arrow", "Right arrow")
            .map { compose.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.width }
        assertTrue("arrow widths differ (one is cut): $widths", widths.max() - widths.min() <= 1f)
    }

    @Test
    fun ctrlLatch_isPlainWhenOn_andDisconnectIsAwayFromIt() {
        openDemo()
        val ctrl = compose.onNodeWithContentDescription("Control modifier")
        // Whole Ctrl key on screen without scrolling the bar (it was cut in half on a 1080 px screen).
        val c0 = ctrl.fetchSemanticsNode().boundsInRoot
        val left = compose.onNodeWithContentDescription("Left arrow").fetchSemanticsNode().boundsInRoot
        log("RC7 ctrl before tap=$c0 leftArrow=$left")
        assertTrue("Ctrl is not whole on screen: $c0 (arrows start at ${left.left})", c0.width >= 44f * dp - 1f && c0.right <= left.left + 1f)
        ctrl.performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SessionControls.CTRL_ON_LABEL).assertIsDisplayed()
        val state = ctrl.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Ctrl did not arm: $state", state?.startsWith("Armed") == true)
        // Disconnect is on the bar above the keys, at the far side from Ctrl, and asks first.
        val c = ctrl.fetchSemanticsNode().boundsInRoot
        val d = compose.onNodeWithTag(DISCONNECT_TAG).fetchSemanticsNode().boundsInRoot
        log("RC7 ctrl=$c disconnect=$d")
        assertTrue("Disconnect $d is within a button of Ctrl $c", d.bottom <= c.top + 1f && d.left >= c.right + 40f * dp)
        ctrl.performClick()
        compose.waitForIdle()
        assertFalse("Ctrl still says it is on after a second tap", compose.textVisible(SessionControls.CTRL_ON_LABEL))
    }

    @Test
    fun viewChoice_saysWhichViewIsOn() {
        openDemo()
        compose.openTools()
        fun state() = compose.onNodeWithTag(VIEW_MODE_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(VIEW_RIP_STATE, state())
        compose.onNodeWithContentDescription("Show ANSI text only").performClick()
        compose.waitUntil(5_000) { state() == VIEW_ANSI_STATE }
        compose.onNodeWithContentDescription("Show RIP graphics").performClick()
        compose.waitUntil(5_000) { state() == VIEW_RIP_STATE }
    }

    @Test
    fun failedConnection_statusIsWhole_andATapShowsItWhole() {
        compose.openAddBbs()
        compose.onNodeWithText("Telnet (unencrypted)").performClick()
        compose.typeInto("BBS host or IP", "no-such-host.ripley-rc7-test.invalid")
        compose.typeInto("Port", "23")
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Connect").performScrollTo()
        compose.awaitStableBounds("Connect")
        compose.onNodeWithText("Connect").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
        compose.awaitText("Connection ended", substring = true, timeoutMs = 30_000)
        compose.waitForIdle()
        val node = compose.onNodeWithTag(STATUS_TAG).fetchSemanticsNode()
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val l = layouts.single()
        log("RC7 status '$text' lines=${l.lineCount} overflow=${l.hasVisualOverflow} w=${l.didOverflowWidth} " +
            "h=${l.didOverflowHeight} ellipsized=${l.isLineEllipsized(l.lineCount - 1)} size=${l.size} bounds=${node.boundsInRoot}")
        shot("rc7-status-failed")
        assertTrue("status does not say what failed: '$text'", text.contains("could not be found") || text.contains("refused") || text.contains("route"))
        // Cut off = the last line ends in an ellipsis (TextOverflow.Ellipsis is how the line is shortened).
        assertFalse("status text is cut off: '$text'", l.isLineEllipsized(l.lineCount - 1))
        compose.onNodeWithTag(STATUS_TAG).performClick()
        compose.waitForIdle()
        val full = compose.onNodeWithTag(STATUS_FULL_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }.orEmpty()
        assertEquals("the status dialog does not show the whole text", text, full)
    }
}
