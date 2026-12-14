package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class KeyboardRaiseTest {

    @Test
    fun request_whenImeAlreadyUp_isShownWithoutAnyAttempt() {
        assertEquals(KeyboardRaise(KeyboardPhase.SHOWN, 0), KeyboardRaise().requested(imeVisible = true))
    }

    @Test
    fun request_whenImeDown_startsFirstAttempt() {
        assertEquals(KeyboardRaise(KeyboardPhase.RAISING, 1), KeyboardRaise().requested(imeVisible = false))
    }

    @Test
    fun unconfirmedAttempts_retryThenReportUnavailable_notShown() {
        var s = KeyboardRaise().requested(false)
        s = s.attemptTimedOut()
        assertEquals(KeyboardRaise(KeyboardPhase.RAISING, 2), s)
        s = s.attemptTimedOut()
        assertEquals(KeyboardRaise(KeyboardPhase.RAISING, 3), s)
        s = s.attemptTimedOut()
        assertEquals(KeyboardPhase.UNAVAILABLE, s.phase)
        assertNotEquals(KeyboardRaise.STATE_SHOWN, s.describe())
    }

    @Test
    fun confirmationDuringAnAttempt_winsAndLaterTimeoutIsIgnored() {
        val raising = KeyboardRaise().requested(false)
        val shown = raising.imeShown()
        assertEquals(KeyboardPhase.SHOWN, shown.phase)
        assertEquals(shown, shown.attemptTimedOut())
    }

    @Test
    fun hidingAfterShown_returnsToIdle_butDoesNotCancelARaiseInProgress() {
        assertEquals(KeyboardPhase.IDLE, KeyboardRaise().imeShown().imeHidden().phase)
        val raising = KeyboardRaise().requested(false)
        assertEquals(raising, raising.imeHidden())
    }

    @Test
    fun unavailable_canBeRetriedAndCanBeOvertakenByAUserTap() {
        val dead = KeyboardRaise(KeyboardPhase.UNAVAILABLE, 3)
        assertEquals(KeyboardRaise(KeyboardPhase.RAISING, 1), dead.requested(false))
        assertEquals(KeyboardPhase.SHOWN, dead.imeShown().phase)
    }

    @Test
    fun descriptionsAreDistinctPerPhase() {
        val all = KeyboardPhase.entries.map { KeyboardRaise(it, 1).describe() }
        assertEquals(all.size, all.toSet().size)
    }
}
