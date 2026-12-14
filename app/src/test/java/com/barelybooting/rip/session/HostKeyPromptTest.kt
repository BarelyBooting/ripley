package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 0.9.0 host-key dialog: JSch's unknown-host question split into host, key type and fingerprint (display only). */
class HostKeyPromptTest {
    private val jsch = "The authenticity of host '[bbs.example.org]:2222' can't be established.\n" +
        "ED25519 key fingerprint is SHA256:Q2xhdWRlIHRlc3QgZmluZ2VycHJpbnQgb25seSAxMjM0NTY.\n" +
        "Are you sure you want to continue connecting?"

    @Test fun parsesJschQuestion() {
        val p = HostKeyPrompt.parse(jsch)
        assertEquals(HostKeyPrompt("[bbs.example.org]:2222", "ED25519", "SHA256:Q2xhdWRlIHRlc3QgZmluZ2VycHJpbnQgb25seSAxMjM0NTY"), p)
    }

    @Test fun keepsBase64PlusAndSlash_dropsOnlyTheSentenceFullStop() {
        val p = HostKeyPrompt.parse(jsch.replace("SHA256:Q2xh", "SHA256:+/Q2xh"))
        assertEquals("SHA256:+/Q2xhdWRlIHRlc3QgZmluZ2VycHJpbnQgb25seSAxMjM0NTY", p?.fingerprint)
    }

    @Test fun unknownWording_isNotParsed_soTheWholeMessageIsShown() {
        assertNull(HostKeyPrompt.parse("Some other question?"))
        assertNull(HostKeyPrompt.parse("The authenticity of host 'x' can't be established.\nno fingerprint line"))
        assertEquals(null, TrustRequest("free text").prompt)
    }
}
