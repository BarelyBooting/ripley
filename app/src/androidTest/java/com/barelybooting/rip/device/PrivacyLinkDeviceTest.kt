package com.barelybooting.rip.device

import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.LinkAnnotation
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.ui.AboutText
import com.barelybooting.rip.ui.PRIVACY_LINK_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * #21: About has a "Privacy policy" text link (a LinkAnnotation, which TalkBack announces as a link) to the published
 * policy, and only a tap sends ACTION_VIEW. A blocking ActivityMonitor catches the intent, so no browser is needed
 * and nothing is fetched. TalkBack and large-font checks by hand are listed in the release notes.
 */
class PrivacyLinkDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun home() {
        compose.awaitHome()
    }

    @Test
    fun about_privacyPolicyIsALink_andOnlyATapOpensIt() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("https")
        }
        val monitor = instr.addMonitor(filter, null, true)
        try {
            compose.onHomeNode(hasText("About and licenses")).performClick()
            val link = compose.onNodeWithTag(PRIVACY_LINK_TAG).performScrollTo()
            val text = link.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.firstOrNull()
            assertEquals(AboutText.PRIVACY_POLICY_LABEL, text?.text)
            val urls = text!!.getLinkAnnotations(0, text.length).map { it.item }.filterIsInstance<LinkAnnotation.Url>()
            assertEquals(listOf(AboutText.PRIVACY_POLICY_URL), urls.map { it.url })
            assertEquals("a browser was asked to open something before the tap", 0, monitor.hits)

            link.performClick()
            compose.waitUntil(5_000) { monitor.hits > 0 }
            assertEquals(1, monitor.hits)
            assertTrue(compose.textVisible(AboutText.PRIVACY_POLICY_LABEL))
        } finally {
            instr.removeMonitor(monitor)
        }
    }
}
