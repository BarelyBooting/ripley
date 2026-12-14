package com.barelybooting.rip.transport

import com.barelybooting.rip.session.StatusText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.UnknownHostException

/** rc7: a Telnet connect to an unknown host must read as "the host name could not be found", not as a bare host. */
class EndReasonTest {
    @Test fun bareUnknownHost_isNamed_andExplained() {
        val r = endReason(UnknownHostException("no-such-host.example.invalid"))
        assertEquals("UnknownHostException: no-such-host.example.invalid", r)
        val shown = StatusText.friendly("Connection ended: " + sanitizeStatus(r))
        assertTrue(shown.contains("the host name could not be found"), shown)
    }

    @Test fun alreadyNamed_orOtherErrors_passThrough() {
        assertEquals("java.net.UnknownHostException: h", endReason(UnknownHostException("java.net.UnknownHostException: h")))
        assertEquals("Connection refused", endReason(java.net.ConnectException("Connection refused")))
        assertEquals("IOException", endReason(java.io.IOException()))
    }
}
