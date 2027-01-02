package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConnectFormTest {
    private val g = GraphicsMode.RIP_154

    @Test
    fun validSshForm_producesATrimmedProfile() {
        val r = ConnectForm.validate(" bbs.example.org ", "2222", " tony ", true, g)
        assertEquals(Profile("bbs.example.org", "2222", "tony", true, g), r.profile)
        assertNull(r.firstInvalid)
    }

    @Test
    fun emptyHost_isRefusedWithAMessage_andNoProfile() {
        val r = ConnectForm.validate("", "22", "tony", true, g)
        assertNull(r.profile)
        assertEquals(ConnectForm.HOST_ERROR, r.hostError)
        assertEquals(FormField.HOST, r.firstInvalid)
    }

    @Test
    fun badPortValues_areRefused() {
        for (p in listOf("", "0", "65536", "abc", "-1")) {
            val r = ConnectForm.validate("h", p, "u", true, g)
            assertNull(r.profile, "port '$p' accepted")
            assertEquals(ConnectForm.PORT_ERROR, r.portError)
        }
        assertNotNull(ConnectForm.validate("h", "65535", "u", true, g).profile)
        assertNotNull(ConnectForm.validate("h", "1", "u", true, g).profile)
    }

    @Test
    fun hostWithSpaceOrSlash_orTooLong_isRefused() {
        assertNull(ConnectForm.validate("a b", "22", "u", true, g).profile)
        assertNull(ConnectForm.validate("a/b", "22", "u", true, g).profile)
        assertNull(ConnectForm.validate("a".repeat(254), "22", "u", true, g).profile)
        assertNotNull(ConnectForm.validate("a".repeat(253), "22", "u", true, g).profile)
    }

    @Test
    fun parseAddress_readsWhatPeopleShare() {
        val cases = mapOf(
            "bbs.example.org" to BoardAddress("bbs.example.org", null, null),
            " bbs.example.org:2323 " to BoardAddress("bbs.example.org", "2323", null),
            "telnet://bbs.example.org:2323" to BoardAddress("bbs.example.org", "2323", false),
            "TELNET://bbs.example.org/" to BoardAddress("bbs.example.org", null, false),
            "ssh://192.0.2.7:2222/" to BoardAddress("192.0.2.7", "2222", true),
            "2001:db8::1" to BoardAddress("2001:db8::1", null, null),
            "[2001:db8::1]:2323" to BoardAddress("2001:db8::1", "2323", null),
            "telnet://[2001:db8::1]" to BoardAddress("2001:db8::1", null, false),
            "ssh://2001:db8::1" to BoardAddress("2001:db8::1", null, true),
            "bbs.example.org:" to BoardAddress("bbs.example.org", null, null),
        )
        for ((text, address) in cases) assertEquals(address, ConnectForm.parseAddress(text), text)
    }

    @Test
    fun parseAddress_leavesAnythingElseToTheFieldCheck() {
        for (t in listOf(
            "", ":23", "telnet://", "https://example.org", "bbs.example.org:0", "bbs.example.org:65536", "bbs.example.org:2a",
            "bbs.example.org:999999999999", "telnet://example.org:23/path", "ssh://user@example.org", "a b:23",
            "[2001:db8::1", "[2001:db8::1]23", "[example.org]:23",
        )) {
            assertNull(ConnectForm.parseAddress(t), t)
        }
        assertEquals(ConnectForm.HOST_ERROR, ConnectForm.validate("bbs.example.org:0", "23", "", false, g).hostError)
        assertNotNull(ConnectForm.validate("2001:db8::1", "23", "", false, g).profile)
    }

    @Test
    fun userIsRequiredForSshOnly() {
        assertEquals(FormField.USER, ConnectForm.validate("h", "22", "  ", true, g).firstInvalid)
        assertNotNull(ConnectForm.validate("h", "23", "", false, g).profile)
    }

    @Test
    fun firstInvalid_followsFormOrder() {
        assertEquals(FormField.HOST, ConnectForm.validate("", "0", "", true, g).firstInvalid)
        assertEquals(FormField.PORT, ConnectForm.validate("h", "0", "", true, g).firstInvalid)
    }

    @Test
    fun untouched_isTrueOnlyForTheStartingForm() {
        assertTrue(ConnectForm.isUntouched(false, "", "23", "", GraphicsMode.RIP_154))
        assertFalse(ConnectForm.isUntouched(true, "", "23", "", GraphicsMode.RIP_154), "protocol changed")
        assertFalse(ConnectForm.isUntouched(false, "x", "23", "", GraphicsMode.RIP_154), "host typed")
        assertFalse(ConnectForm.isUntouched(false, "", "23", "u", GraphicsMode.RIP_154), "user typed")
        assertFalse(ConnectForm.isUntouched(false, "", "2323", "", GraphicsMode.RIP_154), "port changed")
        assertFalse(ConnectForm.isUntouched(false, "", "23", "", GraphicsMode.ANSI_ONLY), "graphics changed")
        assertFalse(ConnectForm.isUntouched(false, "", "23", "", GraphicsMode.RIP_154, size = TermSize.S132X25), "size changed")
        assertFalse(ConnectForm.isUntouched(false, "", "23", "", GraphicsMode.RIP_154, charset = Charset.UTF_8), "encoding changed")
    }

    /** 0.9.0: switching protocol moves a default port, never a port the user chose (both directions). */
    @Test
    fun protocolSwitch_followsDefaults_keepsCustomPorts() {
        assertEquals("23", ConnectForm.portAfterProtocolSwitch("22", toSsh = false))
        assertEquals("22", ConnectForm.portAfterProtocolSwitch("23", toSsh = true))
        assertEquals("23", ConnectForm.portAfterProtocolSwitch("", toSsh = false))
        assertEquals("2222", ConnectForm.portAfterProtocolSwitch("2222", toSsh = false))
        assertEquals("2323", ConnectForm.portAfterProtocolSwitch("2323", toSsh = true))
        assertEquals("2222", ConnectForm.portAfterProtocolSwitch(ConnectForm.portAfterProtocolSwitch("2222", false), true))
    }

    @Test
    fun advancedSummary_namesGraphicsAndHandle() {
        assertEquals("RIP 1.54 graphics", ConnectForm.advancedSummary(GraphicsMode.RIP_154, ""))
        assertEquals("ANSI only, handle reminder set", ConnectForm.advancedSummary(GraphicsMode.ANSI_ONLY, "sysop"))
        assertEquals("RIP 2.0 graphics", ConnectForm.advancedSummary(GraphicsMode.RIP_20, " "))
        assertEquals("RIP 2.0 graphics with extras (unofficial)", ConnectForm.advancedSummary(GraphicsMode.RIP_20X, " "))
    }

    @Test
    fun sizeAndEncoding_reachTheProfile_andRipKeepsItsOwnSize() {
        fun p(g: GraphicsMode) = ConnectForm.validate("h", "23", "", false, g, TermSize.S132X50, Charset.UTF_8).profile!!
        assertEquals(TermSize.S132X50 to Charset.UTF_8, p(GraphicsMode.ANSI_ONLY).let { it.size to it.charset })
        assertEquals(TermSize.S80X25 to Charset.UTF_8, p(GraphicsMode.RIP_154).let { it.size to it.charset })
    }

    @Test
    fun advancedSummary_namesSizeAndEncoding_onlyWhenNotTheDefault() {
        assertEquals(
            "ANSI only, 132 x 50, UTF-8, handle reminder set",
            ConnectForm.advancedSummary(GraphicsMode.ANSI_ONLY, "sysop", TermSize.S132X50, Charset.UTF_8),
        )
        assertEquals("ANSI only", ConnectForm.advancedSummary(GraphicsMode.ANSI_ONLY, "", TermSize.S80X25, Charset.CP437))
        assertEquals("RIP 1.54 graphics", ConnectForm.advancedSummary(GraphicsMode.RIP_154, "", TermSize.S132X50), "the size in use")
    }

    @Test
    fun theSummarySaysWhichButtonFailed() {
        assertEquals("Not saved: check the highlighted fields.", ConnectForm.summaryError(saving = true))
        assertEquals("Not connected: check the highlighted fields.", ConnectForm.summaryError(saving = false))
    }
}
