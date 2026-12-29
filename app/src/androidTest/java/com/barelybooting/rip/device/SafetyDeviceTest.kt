package com.barelybooting.rip.device

import android.app.Instrumentation
import android.content.Intent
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
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.data.Safety
import com.barelybooting.rip.data.SafetyStore
import com.barelybooting.rip.ui.ABOUT_TERMS_TAG
import com.barelybooting.rip.ui.REPORT_BLOCK_TAG
import com.barelybooting.rip.ui.REPORT_BUTTON_TAG
import com.barelybooting.rip.ui.REPORT_EMAIL_TAG
import com.barelybooting.rip.ui.REPORT_HOTLINES_TAG
import com.barelybooting.rip.ui.ReportDraft
import com.barelybooting.rip.ui.ReportText
import com.barelybooting.rip.ui.TERMS_ACCEPT_TAG
import com.barelybooting.rip.ui.TermsText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * #22 on the device: the terms come before anything that can connect, "Report this board" from the list and from a
 * session, and the local block list. Launches are caught by an ActivityMonitor, so no email app or browser is needed
 * and nothing leaves the device.
 */
class SafetyDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val servers = mutableListOf<DeviceSshServer>()
    private val tag = System.nanoTime().toString(36)
    private val name = "Safety board $tag"
    private val host = "safety-$tag.invalid"

    private val store get() = SafetyStore(appContext)

    @Before
    fun reset() {
        resetKnownHosts()
    }

    @After
    fun cleanUp() {
        servers.forEach { it.stop() }
        runBlocking {
            store.unblock(host)
            store.unblock("127.0.0.1")
            store.acceptTerms()
        }
    }

    /** Catches startActivity for [action] and keeps the intent; returning a result stops the real launch. */
    private class Catch(private val action: String) : Instrumentation.ActivityMonitor() {
        @Volatile var intent: Intent? = null
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action != action) return null
            this.intent = intent
            return Instrumentation.ActivityResult(0, null)
        }
    }

    private fun <T> catching(action: String, block: (Catch) -> T): T {
        val instr = InstrumentationRegistry.getInstrumentation()
        val m = Catch(action)
        instr.addMonitor(m)
        try {
            return block(m)
        } finally {
            instr.removeMonitor(m)
        }
    }

    private fun saveBoard(h: String, port: Int) {
        compose.openAddBbs()
        compose.typeInto("Name (optional)", name)
        compose.typeInto("BBS host or IP", h)
        compose.typeInto("Port", port.toString())
        compose.typeInto("SSH username", USER)
        com.barelybooting.rip.device.lab.hideIme()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.awaitHome()
        compose.awaitBoard(name)
    }

    private fun openReportFromList() {
        compose.onHomeNode(hasContentDescription("More for $name")).performClick()
        compose.onNodeWithText("Report this board…").performClick()
        compose.awaitText(ReportText.TITLE)
    }

    @Test
    fun terms_comeBeforeTheHomeList_andStayReadableUnderAbout() {
        compose.awaitHome()
        runBlocking { store.clear() }
        compose.waitUntil(10_000) { compose.termsShown() }
        assertFalse("home list shown before the terms", compose.homeVisible())
        assertFalse(compose.textVisible("Offline graphics demo"))
        assertTrue(compose.textVisible(TermsText.paragraphs.first()))
        assertEquals(0, runBlocking { store.state.first().termsAccepted })

        compose.onNodeWithTag(TERMS_ACCEPT_TAG).performScrollTo().performClick()
        compose.awaitHome(acceptTerms = false)
        assertEquals(Safety.TERMS_VERSION, runBlocking { store.state.first().termsAccepted })

        compose.onHomeNode(hasText("About and licenses")).performClick()
        compose.onNodeWithTag(ABOUT_TERMS_TAG).performScrollTo().performClick()
        compose.awaitText(TermsText.paragraphs[1])
    }

    @Test
    fun reportFromTheList_draftsAnEmailWithOnlyHostAndPort_andLinksToHotlines() {
        compose.awaitHome()
        saveBoard(host, 2323)
        openReportFromList()
        val sent = catching(Intent.ACTION_SENDTO) { m ->
            compose.onNodeWithText(ReportText.OWN_BOARD).performScrollTo()
            compose.onNodeWithTag(REPORT_EMAIL_TAG).performScrollTo().performClick()
            compose.waitUntil(5_000) { m.intent != null }
            m.intent
        }
        assertNotNull(sent)
        assertEquals(ReportDraft.MAILTO, sent!!.dataString)
        assertEquals(listOf(ReportDraft.TO), sent.getStringArrayExtra(Intent.EXTRA_EMAIL)?.toList())
        assertEquals(ReportDraft.subject(host, 2323), sent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(ReportDraft.body(host, 2323), sent.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse("an attachment was added", sent.hasExtra(Intent.EXTRA_STREAM))

        val view = catching(Intent.ACTION_VIEW) { m ->
            compose.onNodeWithTag(REPORT_HOTLINES_TAG).performScrollTo().performClick()
            compose.waitUntil(5_000) { m.intent != null }
            m.intent
        }
        assertEquals(ReportText.HOTLINES_URL, view?.dataString)
        compose.onNode(hasText(ReportText.CLOSE) and hasAnyAncestor(isDialog())).performClick()
    }

    @Test
    fun blockFromTheReportScreen_stopsConnecting_untilUnblockedUnderAbout() {
        compose.awaitHome()
        saveBoard(host, 2323)
        openReportFromList()
        compose.onNodeWithTag(REPORT_BLOCK_TAG).performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { Safety.isBlocked(store.state.first().blocked, host) } }

        compose.onHomeNode(hasContentDescription("Connect to $name")).performClick()
        compose.awaitText(ReportText.BLOCKED_TITLE)
        assertFalse("the password question opened for a blocked board", compose.textVisible("Connect to $name"))
        compose.onNode(hasText(ReportText.CLOSE) and hasAnyAncestor(isDialog())).performClick()

        compose.onHomeNode(hasText("About and licenses")).performClick()
        compose.onNodeWithContentDescription("Unblock $host").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { !Safety.isBlocked(store.state.first().blocked, host) } }
    }

    @Test
    fun reportDuringASession_andBlockingEndsIt() {
        compose.awaitHome()
        val port = freePort()
        servers += DeviceSshServer(port, HostKeys.pair("A")).start()
        compose.fillConnectForm("127.0.0.1", port, USER, PASSWORD)
        compose.pressConnect()
        compose.awaitText("Verify SSH server identity")
        compose.onNodeWithText("Trust and continue").performClick()
        compose.awaitText("Connected ·", substring = true)

        compose.openTools()
        compose.onNodeWithTag(REPORT_BUTTON_TAG).performClick()
        compose.awaitText(ReportText.TITLE)
        assertTrue(compose.textVisible("127.0.0.1:$port"))
        compose.onNodeWithTag(REPORT_BLOCK_TAG).performScrollTo().performClick()
        compose.awaitHome(confirmDisconnect = false)
        assertTrue(runBlocking { Safety.isBlocked(store.state.first().blocked, "127.0.0.1") })
    }
}
