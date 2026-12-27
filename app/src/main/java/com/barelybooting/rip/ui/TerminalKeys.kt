package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.Cells

/** One key on the terminal key bar: the label, what TalkBack says, and the bytes sent. */
data class KeyDef(val label: String, val description: String, val data: String)

/** Result of typing one edit into the input field while Ctrl may be armed. */
data class CtrlStep(val input: String, val send: String?, val armed: Boolean)

/**
 * Terminal key sequences and the sticky Ctrl logic. Plain Kotlin so the JVM tests can check it.
 * Arrow, Home/End and function keys use the xterm sequences. They are not verified against any particular board;
 * see docs/UX-REVIEW-STATUS.md.
 */
object TerminalKeys {
    const val ESC = "\u001b"

    val PRIMARY: List<KeyDef> = listOf(
        KeyDef("Esc", "Escape", ESC),
        KeyDef("Tab", "Tab", "\t"),
        KeyDef("↑", "Up arrow", "$ESC[A"),
        KeyDef("↓", "Down arrow", "$ESC[B"),
        KeyDef("←", "Left arrow", "$ESC[D"),
        KeyDef("→", "Right arrow", "$ESC[C"),
        // 0.9.0: short labels so every key fits its cell (rc7's "Backspace" showed as "Bac" beside the arrows on the
        // owner's phone). TalkBack still reads the full name from the description.
        KeyDef("Bksp", "Backspace", "\b"),
        KeyDef("Enter", "Enter", "\r"),
        KeyDef("Space", "Space", " "),
        KeyDef("^C", "Control C, interrupt", "\u0003"),
    )

    /**
     * rc7: the four arrows, in the order the bar shows them. They sit in a fixed group at the right end of the key
     * bar, outside its sideways scroll: on a 1080 px phone the scrolled bar ended at the left arrow and the right
     * arrow was off screen (owner screenshots 09 and 13, rc5).
     */
    val ARROWS: List<KeyDef> = listOf("←", "↑", "↓", "→").map { l -> PRIMARY.first { it.label == l } }

    /** Everything else from [PRIMARY], in its order, for the scrolling part of the bar. */
    val PRIMARY_NO_ARROWS: List<KeyDef> = PRIMARY.filter { it !in ARROWS }

    /** Shown first on the key strip, with Ctrl and then the [ARROWS]: they are on screen without scrolling. */
    val ROW_ONE: List<KeyDef> = listOf("Esc", "Tab").map { l -> PRIMARY.first { it.label == l } }

    /**
     * After the arrows on the strip, before [FUNCTION]. Enter comes first: it is what a screen asks for while the
     * keyboard is down. Backspace and Space come last, because the on-screen keyboard has them.
     */
    val ROW_TWO: List<KeyDef> by lazy {
        fun key(label: String) = PRIMARY.first { it.label == label }
        listOf(key("Enter"), key("^C")) + NAVIGATION + listOf(key("Bksp"), key("Space"))
    }

    /** Navigation keys, always on the bar (UX phase 1): door games and full-screen editors use them. */
    val NAVIGATION: List<KeyDef> = listOf(
        KeyDef("PgUp", "Page up", "$ESC[5~"),
        KeyDef("PgDn", "Page down", "$ESC[6~"),
        KeyDef("Home", "Home", "$ESC[H"),
        KeyDef("End", "End", "$ESC[F"),
    )

    /** At the end of the key strip. */
    val FUNCTION: List<KeyDef> = listOf(
        KeyDef("F1", "F1", "${ESC}OP"),
        KeyDef("F2", "F2", "${ESC}OQ"),
        KeyDef("F3", "F3", "${ESC}OR"),
        KeyDef("F4", "F4", "${ESC}OS"),
        KeyDef("F5", "F5", "$ESC[15~"),
        KeyDef("F6", "F6", "$ESC[17~"),
        KeyDef("F7", "F7", "$ESC[18~"),
        KeyDef("F8", "F8", "$ESC[19~"),
        KeyDef("F9", "F9", "$ESC[20~"),
        KeyDef("F10", "F10", "$ESC[21~"),
        KeyDef("F11", "F11", "$ESC[23~"),
        KeyDef("F12", "F12", "$ESC[24~"),
        KeyDef("Ins", "Insert", "$ESC[2~"),
        KeyDef("Del", "Delete", "$ESC[3~"),
    )

    /**
     * Text the soft keyboard committed in immediate mode, as the bytes to send. Newline becomes CR (what a BBS
     * expects from Enter). With Ctrl armed, the first character becomes its control code and Ctrl disarms.
     */
    fun immediate(text: String, ctrlArmed: Boolean): CtrlStep {
        if (text.isEmpty()) return CtrlStep("", null, ctrlArmed)
        var armed = ctrlArmed
        val out = StringBuilder()
        for (c in text) {
            if (armed) {
                val code = ctrl(c)
                if (code != null) { out.append(code); armed = false; continue }
            }
            out.append(if (c == '\n') '\r' else c)
        }
        return CtrlStep("", out.toString(), armed)
    }

    /**
     * A hardware or IME key event (Android key code) as terminal bytes, or null when it is not a terminal key.
     * [unicode] is the character the key produces with its meta state, 0 for none; [ctrl] whether Ctrl is held.
     */
    fun forKeyCode(keyCode: Int, unicode: Int, ctrl: Boolean, baseUnicode: Int = unicode): String? {
        if (ctrl && baseUnicode != 0) ctrl(baseUnicode.toChar())?.let { return it }
        val named = when (keyCode) {
            android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
            android.view.KeyEvent.KEYCODE_DEL -> "\b"
            android.view.KeyEvent.KEYCODE_FORWARD_DEL -> "$ESC[3~"
            android.view.KeyEvent.KEYCODE_ESCAPE -> ESC
            android.view.KeyEvent.KEYCODE_TAB -> "\t"
            android.view.KeyEvent.KEYCODE_DPAD_UP -> "$ESC[A"
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "$ESC[B"
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "$ESC[D"
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "$ESC[C"
            android.view.KeyEvent.KEYCODE_MOVE_HOME -> "$ESC[H"
            android.view.KeyEvent.KEYCODE_MOVE_END -> "$ESC[F"
            android.view.KeyEvent.KEYCODE_PAGE_UP -> "$ESC[5~"
            android.view.KeyEvent.KEYCODE_PAGE_DOWN -> "$ESC[6~"
            android.view.KeyEvent.KEYCODE_INSERT -> "$ESC[2~"
            android.view.KeyEvent.KEYCODE_F1 -> "${ESC}OP"
            android.view.KeyEvent.KEYCODE_F2 -> "${ESC}OQ"
            android.view.KeyEvent.KEYCODE_F3 -> "${ESC}OR"
            android.view.KeyEvent.KEYCODE_F4 -> "${ESC}OS"
            android.view.KeyEvent.KEYCODE_F5 -> "$ESC[15~"
            android.view.KeyEvent.KEYCODE_F6 -> "$ESC[17~"
            android.view.KeyEvent.KEYCODE_F7 -> "$ESC[18~"
            android.view.KeyEvent.KEYCODE_F8 -> "$ESC[19~"
            android.view.KeyEvent.KEYCODE_F9 -> "$ESC[20~"
            android.view.KeyEvent.KEYCODE_F10 -> "$ESC[21~"
            android.view.KeyEvent.KEYCODE_F11 -> "$ESC[23~"
            android.view.KeyEvent.KEYCODE_F12 -> "$ESC[24~"
            else -> null
        }
        return named ?: unicode.takeIf { it != 0 }?.let { Character.toString(it) }
    }

    /**
     * Whether a hardware key may go to the BBS without being offered to the input method first (TerminalInputView).
     * Not a dead key ([unicode] carries the combining-accent flag), which the input method combines with the next
     * letter, and not a shortcut held with Meta.
     */
    fun beforeInputMethod(unicode: Int, meta: Boolean): Boolean =
        !meta && unicode and android.view.KeyCharacterMap.COMBINING_ACCENT == 0

    val EXTENDED: List<KeyDef> = listOf(
        KeyDef("F1", "F1", "${ESC}OP"),
        KeyDef("F2", "F2", "${ESC}OQ"),
        KeyDef("F3", "F3", "${ESC}OR"),
        KeyDef("F4", "F4", "${ESC}OS"),
        KeyDef("F5", "F5", "$ESC[15~"),
        KeyDef("F6", "F6", "$ESC[17~"),
        KeyDef("F7", "F7", "$ESC[18~"),
        KeyDef("F8", "F8", "$ESC[19~"),
        KeyDef("F9", "F9", "$ESC[20~"),
        KeyDef("F10", "F10", "$ESC[21~"),
        KeyDef("Home", "Home", "$ESC[H"),
        KeyDef("End", "End", "$ESC[F"),
        KeyDef("PgUp", "Page up", "$ESC[5~"),
        KeyDef("PgDn", "Page down", "$ESC[6~"),
        KeyDef("Ins", "Insert", "$ESC[2~"),
        KeyDef("Del", "Delete", "$ESC[3~"),
    )

    /** The control code for Ctrl plus [c], or null when the character has none. */
    fun ctrl(c: Char): String? = when (c) {
        in 'a'..'z' -> (c - 'a' + 1).toChar().toString()
        in 'A'..'Z' -> (c - 'A' + 1).toChar().toString()
        '@', ' ' -> "\u0000"
        '[' -> "\u001b"
        '\\' -> "\u001c"
        ']' -> "\u001d"
        '^' -> "\u001e"
        '_' -> "\u001f"
        '?' -> "\u007f"
        else -> null
    }

    /**
     * Applies one edit of the input field. With Ctrl armed, the first character appended becomes a control code
     * to send at once, the field keeps its old text, and Ctrl disarms. A character with no control code, and any
     * edit that is not an append, passes through and leaves Ctrl as it was.
     */
    fun applyCtrl(armed: Boolean, old: String, new: String): CtrlStep {
        if (!armed || new.length <= old.length || !new.startsWith(old)) return CtrlStep(new, null, armed)
        val code = ctrl(new[old.length]) ?: return CtrlStep(new, null, true)
        return CtrlStep(old, code, false)
    }

    /** The visible text of the grid, one line per row with trailing blanks trimmed and empty rows dropped. */
    fun screenText(chars: CharArray, columns: Int = 80, ext: Array<String?>? = null): String =
        Cells.lines(chars, ext, columns).map { it.trimEnd() }.filter { it.isNotEmpty() }.joinToString("\n")
}
