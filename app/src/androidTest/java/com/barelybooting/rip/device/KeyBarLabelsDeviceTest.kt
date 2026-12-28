package com.barelybooting.rip.device

import android.app.UiAutomation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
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
import com.barelybooting.rip.ui.KEY_BAR_TAG
import com.barelybooting.rip.ui.TerminalKeys
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 0.9.0 (owner test of rc7 on a physical phone: the Backspace label was clipped to "Bac" next to the fixed arrows).
 * Every label in the key bar must be drawn whole: no text layout that overflows its box, at whatever font scale the
 * device is set to (the qualification runs this class at font scale 1.0, 1.3 and 2.0), in portrait and landscape,
 * with the function keys shown. Every key keeps its TalkBack description.
 */
class KeyBarLabelsDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val ui: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Before
    fun reset() {
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.awaitHome()
    }

    @After
    fun unfreeze() {
        ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    private fun openDemo() {
        compose.onHomeNode(hasText("Offline graphics demo")).performClick()
        compose.awaitText("Offline demo", substring = true)
        compose.waitForIdle()
    }

    private val hasLayout = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)

    /** Each text in the key bar with its layout; fails if the bar has no text at all (an empty population). */
    private fun checkLabels(where: String) {
        compose.waitForIdle()
        val nodes = compose.onAllNodes(hasLayout and hasAnyAncestor(hasTestTag(KEY_BAR_TAG)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        val scale = appContext.resources.configuration.fontScale
        assertTrue("$where: no labels found in the key bar", nodes.size >= 10)
        val bad = mutableListOf<String>()
        for (n in nodes) {
            val layouts = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val l = layouts.single()
            // The width the text needs. hasVisualOverflow is no use here: it is set for every text in a row that
            // scrolls sideways, whole or not.
            val drawn = l.multiParagraph.intrinsics.maxIntrinsicWidth
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty()
            if (drawn > n.size.width + 1 || l.lineCount != 1 || l.size.width > n.size.width + 1) {
                bad += "'$text' drawn=$drawn lines=${l.lineCount} text=${l.size} box=${n.size}"
            }
        }
        log("KEYBAR $where fontScale=$scale labels=${nodes.size} clipped=${bad.size} ${bad.joinToString()}")
        assertTrue("$where (font scale $scale): clipped key labels: $bad", bad.isEmpty())
        // Every key is still there for TalkBack, whatever its label.
        val keys = TerminalKeys.ROW_ONE + TerminalKeys.ARROWS + TerminalKeys.ROW_TWO
        for (k in keys) compose.onNodeWithContentDescription(k.description).fetchSemanticsNode()
        compose.onNodeWithContentDescription("Control modifier").fetchSemanticsNode()
    }

    @Test
    fun keyLabels_areWhole_portraitAndLandscape_withFunctionKeys() {
        openDemo()
        compose.awaitText("F10")
        checkLabels("portrait")
        assertTrue("could not rotate", ui.setRotation(UiAutomation.ROTATION_FREEZE_90))
        compose.waitUntil(10_000) { compose.onRoot().fetchSemanticsNode().size.let { it.width > it.height } }
        compose.onNodeWithContentDescription("Function and navigation keys").performScrollTo().performClick()
        compose.awaitText("F10")
        checkLabels("landscape, Fn open")
        assertTrue(compose.onNodeWithTag(KEY_BAR_TAG).fetchSemanticsNode().size.width > 0)
    }
}
