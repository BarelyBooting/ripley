package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyboardFollowTest {
    @Test fun noScreenYet_wantsNothing() = assertNull(KeyboardFollow().wanted)

    @Test fun textScreen_wantsKeyboard_picture_wantsItDown() {
        assertEquals(true, KeyboardFollow().screen(text = true).wanted)
        assertEquals(false, KeyboardFollow().screen(text = false).wanted)
    }

    @Test fun ripMenuThenBackToText_raisesAgain() {
        val f = KeyboardFollow().screen(text = false).screen(text = true)
        assertEquals(true, f.wanted)
    }

    @Test fun userHidesOnText_sticksUntilModeChange() {
        var f = KeyboardFollow().screen(text = true).applying(true).imeChanged(true) // app raised it
        assertEquals(true, f.wanted)
        f = f.imeChanged(false) // user pressed Back
        assertEquals(false, f.wanted)
        f = f.screen(text = true) // more text on the same screen kind: still down
        assertEquals(false, f.wanted)
        f = f.screen(text = false).screen(text = true) // picture, then text again: follows again
        assertEquals(true, f.wanted)
    }

    @Test fun userShowsOverPicture_sticksUntilModeChange() {
        var f = KeyboardFollow().screen(text = false).userShows()
        assertEquals(true, f.wanted)
        f = f.imeChanged(true) // the raise it asked for: not a new override
        f = f.screen(text = false)
        assertEquals(true, f.wanted)
        f = f.screen(text = true).screen(text = false)
        assertEquals(false, f.wanted)
    }

    @Test fun appsOwnHide_isNotTakenForTheUser() {
        val f = KeyboardFollow().screen(text = false).applying(false).imeChanged(false)
        assertNull(f.override)
        assertEquals(false, f.wanted)
    }

    @Test fun settleDelay_isADebounceNotZero() = assertTrue(KeyboardFollow.SETTLE_MS in 300L..1500L)
}
