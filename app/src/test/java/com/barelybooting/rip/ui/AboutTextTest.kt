package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * About-box text. The first two tests assert the required statements (owner rulings D-013 and
 * D-018). The last two drive the checker both ways, so a checker that cannot fail is caught.
 */
class AboutTextTest {

    @Test
    fun aboutTextContainsNonAffiliationStatement() {
        val text = AboutText.fullText()
        assertTrue(text.contains(AboutText.NON_AFFILIATION), "non-affiliation statement missing")
        assertTrue(text.contains("independent implementation"))
        assertTrue(text.contains("not affiliated with or endorsed by TeleGrafix"))
    }

    @Test
    fun aboutTextContainsNoOwnershipStatement() {
        val text = AboutText.fullText()
        assertTrue(text.contains(AboutText.NO_OWNERSHIP), "no-ownership statement missing")
        assertTrue(text.contains("claims no current ownership"))
    }

    @Test
    fun aboutTextQuotesTeleGrafixNoticeAndHasNoPlaceholder() {
        val text = AboutText.fullText()
        assertTrue(text.contains("RIPscrip, RIPaint, RIPdraw, and RIPterm are trademarks of TeleGrafix Communications, Inc."))
        assertTrue(text.contains("This product uses RIPscrip"))
        assertFalse(text.contains("TODO-RULING"), "the TODO-RULING placeholder must be gone")
    }

    @Test
    fun checkerReportsEveryMissingStatementOnFixtures() {
        // Both directions: the full text passes, and text with a statement removed fails on that statement.
        assertEquals(emptyList<String>(), AboutText.missingStatements(AboutText.fullText()))
        val withoutAffiliation = AboutText.fullText().replace(AboutText.NON_AFFILIATION, "")
        assertEquals(listOf(AboutText.NON_AFFILIATION), AboutText.missingStatements(withoutAffiliation))
        val withoutOwnership = AboutText.fullText().replace(AboutText.NO_OWNERSHIP, "")
        assertEquals(listOf(AboutText.NO_OWNERSHIP), AboutText.missingStatements(withoutOwnership))
        assertEquals(3, AboutText.missingStatements("").size)
    }

    /** #21: the published policy address, exactly, over HTTPS. */
    @Test
    fun privacyPolicyLinkPointsAtThePublishedPolicy() {
        assertEquals("https://barelybooting.com/ripley/privacy/", AboutText.PRIVACY_POLICY_URL)
        assertEquals("Privacy policy", AboutText.PRIVACY_POLICY_LABEL)
        assertTrue(AboutText.PRIVACY_POLICY_NO_BROWSER.endsWith(AboutText.PRIVACY_POLICY_URL))
        listOf(AboutText.PRIVACY_POLICY_LABEL, AboutText.PRIVACY_POLICY_NOTE, AboutText.PRIVACY_POLICY_NO_BROWSER).forEach {
            assertFalse(it.contains('\u2014'), "em dash in: $it")
        }
    }
}
