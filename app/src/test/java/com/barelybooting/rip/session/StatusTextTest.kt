package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatusTextTest {

    @Test
    fun kinds() {
        assertEquals(StatusKind.CONNECTING, StatusText.kind("Connecting…"))
        assertEquals(StatusKind.CONNECTING, StatusText.kind("Dialing… Enter skips"))
        assertEquals(StatusKind.CONNECTED, StatusText.kind("Connected · h:22 · SSH"))
        assertEquals(StatusKind.ENDED, StatusText.kind("Remote disconnected"))
        assertEquals(StatusKind.FAILED, StatusText.kind("Connection ended: Auth fail"))
        assertEquals(StatusKind.FAILED, StatusText.kind("Send failed"))
        assertEquals(StatusKind.FAILED, StatusText.kind("Renderer unavailable: LinkageError"))
    }

    @Test
    fun friendlyKeepsThePrefixTheTestsAndUsersLookFor() {
        val f = StatusText.friendly("Connection ended: Auth fail")
        assertTrue(f.startsWith("Connection ended: "))
        assertTrue(f.contains("rejected the username or password"))
        assertTrue(f.contains("Auth fail"), "the raw reason must stay available")
    }

    @Test
    fun hostKeyRefusalsSayNoPasswordWasSent() {
        val a = StatusText.friendly("Connection ended: SSH host key changed; saved key kept")
        val b = StatusText.friendly("Connection ended: java.lang.SecurityException: SSH host key changed; saved key kept")
        val c = StatusText.friendly("Connection ended: reject HostKey: 127.0.0.1")
        for (s in listOf(a, b, c)) assertTrue(s.contains("No password was sent"), s)
    }

    @Test
    fun networkFailuresGetAnActionableSentence() {
        assertTrue(StatusText.friendly("Connection ended: failed to connect to /10.0.0.1 (port 22): ECONNREFUSED").contains("refused"))
        assertTrue(StatusText.friendly("Connection ended: timeout: socket is not established").contains("did not answer"))
        assertTrue(StatusText.friendly("Connection ended: nosuch.invalid: Name or service not known").contains("could not be found"))
    }

    @Test
    fun unknownReasonsAndOtherStatusesPassThroughUnchanged() {
        assertEquals("Connection ended: something odd", StatusText.friendly("Connection ended: something odd"))
        assertEquals("Connected · h:22 · SSH", StatusText.friendly("Connected · h:22 · SSH"))
        assertEquals("Send failed", StatusText.friendly("Send failed"))
    }
}
