package com.barelybooting.rip.ui

/**
 * rc6 (owner, 2026-12-13: "going between touch navigation while on RIP and back to keyboard when it's ANSI" was
 * awkward): the soft keyboard follows the screen. A RIP picture is driven by touch, so the keyboard goes down; a text
 * screen waits for typing, so it comes up. The user always wins: showing or hiding the keyboard by hand (the Keyboard
 * button, Back, the IME's own hide key) sticks until the screen next changes between picture and text.
 *
 * Pure state, no Android: KeyboardFollowTest drives it. The screen applies [wanted] after a short settle delay
 * (debounce), so a board that flips text/picture within one burst does not make the keyboard flicker.
 */
data class KeyboardFollow(
    /** True while a text screen shows, false on a RIP picture, null before the first frame. */
    val textScreen: Boolean? = null,
    /** The user's own choice since the last change of screen kind (true = shown). */
    val override: Boolean? = null,
    /** What the app itself last asked the IME to do and is waiting to see; a change it did not ask for is the user's. */
    val expecting: Boolean? = null,
) {
    /** The screen kind is now [text]. A real change clears the user's override. */
    fun screen(text: Boolean): KeyboardFollow =
        if (text == textScreen) this else copy(textScreen = text, override = null)

    /** Whether the keyboard should be up now, or null before any screen. */
    val wanted: Boolean? get() = override ?: textScreen

    /** The app is about to show (true) or hide (false) the keyboard to match [wanted]. */
    fun applying(show: Boolean): KeyboardFollow = copy(expecting = show)

    /** The IME became [visible]. If the app asked for this, it is done; otherwise the user did it, and it sticks. */
    fun imeChanged(visible: Boolean): KeyboardFollow =
        if (expecting == visible) copy(expecting = null) else copy(override = visible, expecting = null)

    /** The user pressed Keyboard: up, and it stays up until the screen kind changes. */
    fun userShows(): KeyboardFollow = copy(override = true, expecting = true)

    /** rc7: the user pressed Hide keyboard: down, and it stays down until the screen kind changes. */
    fun userHides(): KeyboardFollow = copy(override = false, expecting = false)

    companion object {
        /** How long a screen kind must hold before the keyboard follows it. */
        const val SETTLE_MS = 600L
    }
}
