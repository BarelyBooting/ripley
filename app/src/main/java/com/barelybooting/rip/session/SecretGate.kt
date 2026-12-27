package com.barelybooting.rip.session

/**
 * Decides, byte by byte, whether what the board sends may be written to a session file. Boards often echo what is
 * typed, a password included, and an echo looks like any other text, so the gate goes by when it can arrive.
 *
 * Closed while any of these holds:
 *  1. the hidden entry (the Password button) is open;
 *  2. the text screen looks like a password question ([PasswordPrompt], the rule that also hides the composer);
 *  3. something was sent from the hidden entry, or sent while 2 held, and the user has not moved on yet. Moved on
 *     means: the board has ended a line since then, [SETTLE_MS] have passed, and only then the user sent something
 *     ordinary. The echo of a password comes before the user's next move, wherever on the screen the board puts it.
 *
 * What arrives while it is closed is dropped, not kept for later. That can cost the board's greeting after a login, which
 * is the intended trade. It cannot see a password question in words [PasswordPrompt] does not know when the user
 * types there without the Password button; the app says so (SessionLogText.NOTE).
 *
 * Fed for the whole session, also while nothing is being saved, so saving that starts in the middle of a login starts
 * closed. Safe to call from any thread.
 */
class SecretGate(private val clock: () -> Long) {
    private var maskedOpen = false
    private var prompt = false
    private var secretSent = false
    private var sentAt = 0L
    private var lineEnded = false

    @get:Synchronized
    val open: Boolean get() = !maskedOpen && !prompt && !secretSent

    /** The board is asking for a password, as far as the text screen shows. */
    @get:Synchronized
    val atPrompt: Boolean get() = prompt

    @get:Synchronized
    val masked: Boolean get() = maskedOpen

    /** The hidden entry opened or closed. */
    @Synchronized
    fun maskedEntry(isOpen: Boolean) {
        maskedOpen = isOpen
    }

    /** Call before the bytes go out, so the echo cannot be faster. [masked] for the hidden entry. */
    @Synchronized
    fun userSends(masked: Boolean) {
        if (masked || maskedOpen || prompt) {
            secretSent = true
            sentAt = clock()
            lineEnded = false
        } else if (secretSent && lineEnded && clock() - sentAt >= SETTLE_MS) {
            secretSent = false
        }
    }

    /** The text screen now does or does not look like a password question. */
    @Synchronized
    fun screen(promptNow: Boolean) {
        prompt = promptNow
    }

    /** The board ended a line. */
    @Synchronized
    fun lineEnd() {
        lineEnded = true
    }

    companion object {
        /** Longer than a slow link needs to bring back an echo, shorter than reading a greeting. */
        const val SETTLE_MS = 3_000L
    }
}
