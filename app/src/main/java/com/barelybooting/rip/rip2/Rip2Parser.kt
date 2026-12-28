package com.barelybooting.rip.rip2

/** One command: its level digits ("" for level 0), its type character and what followed. Escaped characters carry [ESCAPED]. */
internal class Rip2Command(val level: String, val type: Char, val body: String)

/**
 * Splits a stream into RIPscrip commands (reference 1.1, rules 1 to 15). Takes one byte at a time, so a stream may be
 * cut anywhere. A command is handed over when the next bar or the end of its line arrives.
 */
internal class Rip2Parser(private val extras: Boolean = false) {
    private enum class At { LINE_START, TEXT, BANG, FRAME }

    private var at = At.LINE_START
    private val cmd = StringBuilder()
    private var inCommand = false
    private var tooLong = false
    private var escaped = false
    private var skipLf = false

    /** Commands dropped because they were longer than [MAX_COMMAND]. */
    var dropped = 0
        private set

    fun reset() {
        at = At.LINE_START
        cmd.setLength(0)
        inCommand = false
        tooLong = false
        escaped = false
        skipLf = false
    }

    fun accept(input: Int): Rip2Command? {
        val b = input and 255
        if (skipLf) {
            skipLf = false
            if (b == LF) return null
        }
        val eol = b == CR || b == LF || b == FF
        when (at) {
            At.LINE_START, At.TEXT -> {
                at = when {
                    b == SOH || b == STX || (b == '!'.code && at == At.LINE_START) -> At.BANG
                    eol -> At.LINE_START
                    else -> At.TEXT
                }
                return null
            }
            At.BANG -> {
                at = when {
                    b == '|'.code -> At.FRAME
                    eol -> At.LINE_START
                    else -> At.TEXT
                }
                inCommand = at == At.FRAME
                return null
            }
            At.FRAME -> Unit
        }
        if (escaped) {
            escaped = false
            if (b == CR || b == LF) {           // a continued line; CR LF counts as one line end
                skipLf = b == CR
                return null
            }
            put((b + ESCAPED).toChar())
            return null
        }
        return when {
            b == '\\'.code -> {
                escaped = true
                null
            }
            b == '|'.code -> take().also { inCommand = true }
            eol -> {
                at = At.LINE_START
                skipLf = b == CR
                take()
            }
            else -> {
                put(b.toChar())
                null
            }
        }
    }

    private fun put(c: Char) {
        if (!inCommand) return
        if (cmd.length < MAX_COMMAND) cmd.append(c) else tooLong = true
    }

    private fun take(): Rip2Command? {
        val ok = inCommand && !tooLong && cmd.isNotEmpty()
        if (tooLong) dropped++
        inCommand = false
        tooLong = false
        if (!ok) {
            cmd.setLength(0)
            return null
        }
        // |28 and |29 of the extras come before the level split: "|281E" is not level 281.
        var n = 0
        if (extras && cmd.length > 1 && cmd[0] == '2' && (cmd[1] == '8' || cmd[1] == '9')) n = 1
        else while (n < cmd.length && n < 9 && cmd[n] in '1'..'9') n++
        val r = if (n < cmd.length) Rip2Command(cmd.substring(0, n), cmd[n], cmd.substring(n + 1)) else null
        cmd.setLength(0)
        if (cmd.capacity() > 8192) cmd.trimToSize()
        return r
    }

    companion object {
        /** Longer than any legal command: 1295 poly-bezier blocks of 13 characters are 17 K. */
        const val MAX_COMMAND = 40_000

        /** Added to a character that followed a backslash, so that "\$" is not taken for a text variable. */
        const val ESCAPED = 0x100
        private const val CR = 13
        private const val LF = 10
        private const val FF = 12
        private const val SOH = 1
        private const val STX = 2

        fun digit(c: Char, base64: Boolean): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'A'..'Z' -> c - 'A' + 10
            in 'a'..'z' -> if (base64) c - 'a' + 36 else -1
            '#' -> if (base64) 62 else -1
            '&' -> if (base64) 63 else -1
            else -> -1
        }
    }
}

/**
 * Reads fixed-width numbers off a command. The last one sent may have lost its leading zeros (rule 10). A number that is
 * not there at all, or holds a character that is no digit, makes the command [bad]: it is then dropped (rule 15).
 */
internal class Rip2Args(private val s: String, private val base64: Boolean, private val coordSize: Int) {
    private var pos = 0
    var bad = false
        private set
    val left: Int get() = s.length - pos

    fun num(width: Int, ultra: Boolean = base64): Int {
        if (pos >= s.length) {
            bad = true
            return 0
        }
        var v = 0L
        val end = minOf(pos + width, s.length)
        while (pos < end) {
            val d = Rip2Parser.digit(s[pos++], ultra)
            if (d < 0) {
                bad = true
                return 0
            }
            v = v * (if (ultra) 64 else 36) + d
        }
        return v.coerceAtMost(MAX_NUMBER).toInt()
    }

    fun xy(): Int = num(coordSize)

    /** Zero when the command ended already. */
    fun optional(width: Int): Int = if (pos >= s.length) 0 else num(width)

    /** Reserved digits: whatever they hold is ignored. */
    fun skip(width: Int) {
        pos = minOf(pos + width, s.length)
    }

    fun rest(): String = s.substring(pos).also { pos = s.length }

    private companion object {
        const val MAX_NUMBER = 0x3FFFFFFFL
    }
}
