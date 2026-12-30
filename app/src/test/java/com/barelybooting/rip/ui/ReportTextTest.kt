package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** #22: the report email holds the board's host name and port and nothing else; the texts make no false claims. */
class ReportTextTest {

    @Test
    fun draftGoesToTheProjectAddress() {
        assertEquals("hello@barelybooting.com", ReportDraft.TO)
        assertEquals("mailto:hello@barelybooting.com", ReportDraft.MAILTO)
    }

    @Test
    fun draftNamesTheHostAndPort() {
        assertEquals("RIPley board report: bbs.example.org:2323", ReportDraft.subject("bbs.example.org", 2323))
        val body = ReportDraft.body("bbs.example.org", 2323)
        assertTrue(body.contains("bbs.example.org"), body)
        assertTrue(body.contains("2323"), body)
    }

    /** Only the host and port vary: with them swapped for placeholders, every draft is the same fixed text. */
    @Test
    fun draftHoldsNothingButHostAndPort() {
        fun template(host: String, port: Int) =
            ReportDraft.body(host, port).replace(host, "<HOST>").replace(port.toString(), "<PORT>")
        val a = template("bbs.example.org", 2323)
        assertEquals(a, template("other.example.net", 22))
        assertEquals(a, template("10.0.0.7", 6400))
        assertTrue(a.contains("<HOST>") && a.contains("<PORT>"), a)
        // The fixed text asks for a description and warns against attaching illegal material.
        assertTrue(a.contains("do not attach", ignoreCase = true), a)
        val stripped = a.replace("<HOST>", "").replace("<PORT>", "")
        assertFalse(stripped.any { it.isDigit() }, "a number other than the port is in the draft: $a")
    }

    @Test
    fun hostileHostCannotAddHeadersOrLines() {
        val hostile = "bbs.example.org\r\nBcc: x@example.com&cc=y@example.com?body=z%0A<script>"
        val cleaned = ReportDraft.clean(hostile)
        assertEquals("bbs.example.orgBcc:xexample.comccyexample.combodyz0Ascript", cleaned)
        assertFalse(cleaned.any { it == '\r' || it == '\n' || it == '&' || it == '?' || it == '=' || it == '%' || it == '<' })
        val body = ReportDraft.body(hostile, 23)
        assertFalse(body.lines().any { it.startsWith("Bcc") }, body)
        assertFalse(ReportDraft.subject(hostile, 23).contains('\n'))
        assertEquals("[2001:db8::1]", ReportDraft.clean("[2001:db8::1]"))
        assertEquals(255, ReportDraft.clean("a".repeat(400)).length)
    }

    /** Whoever reports Barely Booting BBS is told first that the maker of RIPley runs it and gets the report. */
    @Test
    fun reportsAboutOurOwnBoardSayWhoReadsThem() {
        assertTrue(ReportText.OWN_BOARD.contains("Barely Booting BBS is run by the person who makes RIPley"), ReportText.OWN_BOARD)
        assertTrue(ReportText.OWN_BOARD.contains("goes to that same person"), ReportText.OWN_BOARD)
    }

    @Test
    fun textsArePlainAndMakeNoModerationClaims() {
        val all = listOf(
            ReportText.TITLE, ReportText.OPERATOR, ReportText.EMAIL_EXPLAIN, ReportText.OWN_BOARD, ReportText.ILLEGAL, ReportText.HOTLINES_BUTTON,
            ReportText.BLOCK_EXPLAIN, ReportText.BLOCK_BUTTON, ReportText.BLOCKED_NOTE, ReportText.NO_BROWSER,
            ReportText.noMailApp("bbs.example.org", 23), ReportText.blockedBody("bbs.example.org"),
            ReportDraft.subject("h", 1), ReportDraft.body("h", 1),
        ) + TermsText.paragraphs + TermsText.short + listOf(TermsText.TITLE, TermsText.ACCEPT, TermsText.FULL)
        all.forEach { assertFalse(it.contains('—'), "em dash in: $it") }
        assertTrue(ReportText.OPERATOR.contains("cannot see, filter or remove"))
        assertTrue(TermsText.paragraphs.first().contains("cannot filter"))
        // The terms say RIPley is meant for adults (owner, 2026-12-14).
        assertTrue(TermsText.ADULTS in TermsText.paragraphs, "adults line missing from the terms")
        assertTrue(TermsText.ADULTS.startsWith("RIPley is meant for adults."))
        assertTrue(TermsText.ADULTS.contains("not suitable for minors"))
        assertTrue(TermsText.short.any { it.startsWith("RIPley is meant for adults.") && it.contains("not suitable for minors") }, "adults line missing from the first screen")
        assertTrue(ReportText.HOTLINES_URL.startsWith("https://www.inhope.org/"))
    }
}
