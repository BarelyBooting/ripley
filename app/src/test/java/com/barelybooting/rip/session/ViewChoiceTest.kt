package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ViewChoiceTest {
    @Test
    fun ripAfterAnsiIsTheAutomaticViewAgain() {
        // Left on "picture only", a full-screen text window stayed hidden behind a drawn picture for the whole call.
        val ansi = ViewChoice().toggled()
        assertEquals(true, ansi.forceText)
        assertEquals(ViewChoice(), ansi.toggled())
    }
}
