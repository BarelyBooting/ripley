package com.barelybooting.rip.ui

/** Where a request to raise the soft keyboard stands. Observable through the Keyboard button's state description. */
enum class KeyboardPhase { IDLE, RAISING, SHOWN, UNAVAILABLE }

/**
 * Pure state for "raise the soft keyboard", with no Android dependency so the JVM tests can drive it.
 *
 * The UI issues focus then show for each attempt, and reports the system's own answer (IME inset visible or not)
 * back into this state. An attempt that the system does not confirm within its window is retried, and after
 * [MAX_ATTEMPTS] the phase becomes [KeyboardPhase.UNAVAILABLE], which the screen states plainly. The phase is
 * never "shown" on the strength of a call having been made; only the IME inset confirms it.
 */
data class KeyboardRaise(val phase: KeyboardPhase = KeyboardPhase.IDLE, val attempt: Int = 0) {

    /** The user pressed Keyboard. If the IME is already up there is nothing to raise. */
    fun requested(imeVisible: Boolean): KeyboardRaise =
        if (imeVisible) KeyboardRaise(KeyboardPhase.SHOWN, 0) else KeyboardRaise(KeyboardPhase.RAISING, 1)

    /** The IME inset became visible, however it got there (this button, a tap in the field, a hardware toggle). */
    fun imeShown(): KeyboardRaise = KeyboardRaise(KeyboardPhase.SHOWN, 0)

    /** The IME inset went away (Back, swipe, or the system). A raise in progress keeps going. */
    fun imeHidden(): KeyboardRaise = if (phase == KeyboardPhase.SHOWN) KeyboardRaise() else this

    /** The attempt window passed without the system confirming the keyboard. Retry, or give up and say so. */
    fun attemptTimedOut(maxAttempts: Int = MAX_ATTEMPTS): KeyboardRaise = when {
        phase != KeyboardPhase.RAISING -> this
        attempt < maxAttempts -> copy(attempt = attempt + 1)
        else -> KeyboardRaise(KeyboardPhase.UNAVAILABLE, attempt)
    }

    /** Text for the button's state description (read by TalkBack, and by the device tests). */
    fun describe(): String = when (phase) {
        KeyboardPhase.IDLE -> STATE_HIDDEN
        KeyboardPhase.RAISING -> STATE_OPENING
        KeyboardPhase.SHOWN -> STATE_SHOWN
        KeyboardPhase.UNAVAILABLE -> STATE_UNAVAILABLE
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        /** How long one attempt waits for the system to confirm the keyboard. */
        const val ATTEMPT_WINDOW_MS = 1_500L

        const val STATE_HIDDEN = "Keyboard hidden"
        const val STATE_OPENING = "Keyboard opening"
        const val STATE_SHOWN = "Keyboard shown"
        const val STATE_UNAVAILABLE = "Keyboard did not appear"
    }
}
