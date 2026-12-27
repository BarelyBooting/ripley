package com.barelybooting.rip.ui

/** What Paste sends, and its words. Pure, so the JVM tests can drive it (PasteTextTest). */
internal object PasteText {
    /** A longer clipboard is cut here: BBS input lines are short, and a slip should not flood a board. */
    const val MAX = 4000

    const val BUTTON = "Paste"
    const val TITLE = "Paste to the BBS?"
    const val SEND = "Send"
    const val CANCEL = "Cancel"
    const val EMPTY = "The clipboard has no text to paste."
    const val LINES_NOTE = "Each line break is sent as Enter, so the BBS may act on every line."
    const val CUT_NOTE = "Only the first $MAX characters are sent."

    /** [text] is ready to send: line breaks are CR, and no other control or invisible character is left. */
    data class Ready(val text: String, val lines: Int, val cut: Boolean)

    /**
     * Cleans clipboard text for the wire. Escape and the other control characters are dropped, so copied text cannot
     * press keys the user did not see in the preview; so are invisible formatting characters. A tab becomes a space.
     * Null when nothing is left.
     */
    fun prepare(raw: String): Ready? {
        val b = StringBuilder(minOf(raw.length, MAX))
        var cut = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i++]
            val out = when {
                c == '\r' -> { if (i < raw.length && raw[i] == '\n') i++; '\r' }
                c == '\n' || c == '\u2028' || c == '\u2029' || c == '\u0085' -> '\r'
                c == '\t' || c == '\u00a0' -> ' '
                c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() -> null
                else -> c
            } ?: continue
            if (b.length >= MAX) { cut = true; break }
            b.append(out)
        }
        if (b.isBlank() && '\r' !in b) return null
        val s = b.toString()
        return Ready(s, s.trimEnd('\r').count { it == '\r' } + 1, cut)
    }

    /** Shown instead of the text at a password prompt. */
    fun hidden(r: Ready): String = "${r.text.trimEnd('\r').length} characters, hidden because the BBS is asking for a password."

    /** The preview: exactly what is sent, with each Enter shown as a new line. */
    fun preview(r: Ready): String = r.text.replace('\r', '\n')
}
