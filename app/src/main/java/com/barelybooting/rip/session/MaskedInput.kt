package com.barelybooting.rip.session

/**
 * How typing reaches the BBS.
 * IMMEDIATE: every key goes out at once (menus, door games, hotkeys); nothing is kept on the phone.
 * COMPOSE: a line is edited locally and sent with Send (long messages).
 */
enum class InputMode { IMMEDIATE, COMPOSE }

/**
 * Lines sent from the composer, for recall with the history button. Memory only: never written to disk, never
 * logged, cleared when the session ends. Masked entries, and anything sent while the screen looks like a password
 * prompt, are never recorded (MaskedInputTest).
 */
class ComposerHistory(private val max: Int = 30) {
    private val lines = ArrayDeque<String>()

    val entries: List<String> get() = lines.toList()

    /** Records [text] unless it is blank, masked, or sent at a password prompt. Returns true when recorded. */
    fun record(text: String, masked: Boolean, atPasswordPrompt: Boolean): Boolean {
        if (masked || atPasswordPrompt || text.isBlank()) return false
        lines.remove(text)
        lines.addLast(text)
        while (lines.size > max) lines.removeFirst()
        return true
    }

    fun clear() = lines.clear()
}

/**
 * Advisory only: does the screen look like it is asking for a password? It decides one thing, that the composer
 * treats its next line as masked (hidden while typed, kept out of history) and offers the masked entry. It never
 * sends anything by itself, and it is never used to type a stored secret (phase 2 auto-login is bound to the profile
 * and the verified host key instead: docs/ux/PHASE2-AUTH.md).
 */
object PasswordPrompt {
    private val words = listOf("password", "passwd", "passcode", "pass word", "pin:", "pw:", "kennwort", "mot de passe")

    /**
     * [rows] is the screen's text, one string per row; [cursorRow] the cursor row, or -1 when unknown. The cursor line,
     * or with no cursor the last non-blank row, is checked.
     */
    fun detect(rows: List<String>, cursorRow: Int): Boolean {
        val line = if (cursorRow in rows.indices && rows[cursorRow].isNotBlank()) {
            rows[cursorRow]
        } else {
            rows.lastOrNull { it.isNotBlank() } ?: return false
        }
        val l = line.lowercase()
        return words.any { it in l }
    }

    /** The same answer straight from the grid, without building strings: a session file asks after every byte. */
    fun detect(chars: CharArray, columns: Int, cursorRow: Int): Boolean {
        if (columns <= 0) return false
        val count = chars.size / columns
        var row = cursorRow
        if (row !in 0 until count || blank(chars, row * columns, columns)) {
            row = count - 1
            while (row >= 0 && blank(chars, row * columns, columns)) row--
            if (row < 0) return false
        }
        val end = (row + 1) * columns
        for (at in row * columns until end) for (w in words) {
            var n = 0
            while (n < w.length && at + n < end && chars[at + n].lowercaseChar() == w[n]) n++
            if (n == w.length) return true
        }
        return false
    }

    private fun blank(chars: CharArray, from: Int, length: Int): Boolean {
        for (i in from until from + length) if (!chars[i].isWhitespace()) return false
        return true
    }

    /** Rows of a character grid [columns] wide. */
    fun rows(chars: CharArray, columns: Int = 80): List<String> =
        if (columns <= 0) emptyList() else (0 until chars.size / columns).map { String(chars, it * columns, columns) }
}

/** What a masked send puts on the wire: the text, then CR when Enter is wanted. Nothing else sees the text. */
object MaskedSend {
    fun payload(text: String, enter: Boolean): String = if (enter) text + "\r" else text
}
