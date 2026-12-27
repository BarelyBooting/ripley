package com.barelybooting.rip.session

/**
 * Follows the RIPscrip 1.54 commands that decide where the BBS's plain text goes on a RIP screen, so the app can
 * compose the text and the picture as one screen, as a RIP terminal does.
 *
 * RIPscrip 1.54 (RIPSCRIP.DOC, RIP_RESET_WINDOWS, RIP_ERASE_WINDOW, RIP_TEXT_WINDOW):
 *  - `|*` sets the text window to the full screen, homes the cursor and CLEARS THE SCREEN, text included.
 *  - `|e` clears the text window and homes the cursor.
 *  - `|w x0 y0 x1 y1 wrap size` (two-digit MegaNum cells, then two digits) sets the text window. All zeros: no
 *    text window (text is not shown). The cell size comes from the font size digit, as RIPlib's patched `w`
 *    handler reads it (cell widths 8,7,8,7,16; heights 8,8,14,14,14).
 *
 * The app keeps its own 80x25 text grid for the plain text (it never goes to RIPlib), so before RC5 a reset or
 * erase never reached that grid and old text showed under a new RIP menu (owner screenshot 07, 2026-12-13).
 *
 * The parser is fed the RIP bytes exactly as RipMux hands them over, in any split: a command is only acted on once
 * it has ended (at the next `|`, or the end of the line). A backslash escapes the next byte, and a backslash before
 * a line end continues the line. Level 1 and higher commands (`|1K`, `|1U` ...) are ignored here.
 *
 * Pure Kotlin (no Android), covered by RipTextWindowTest.
 */
class RipTextWindow(private val onClearText: () -> Unit) {

    /** Text window in 640x350 EGA pixels, inclusive. */
    data class Window(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val cols: Int, val rows: Int)

    /** The current text window, or null for the full screen (the default, and after `|*`). */
    var window: Window? = null
        private set

    /** True after `|w` with all-zero corners: the BBS turned the text window off. */
    var hidden: Boolean = false
        private set

    private val cmd = StringBuilder()
    private var inCommand = false
    private var escaped = false
    private var continuedCr = false

    fun feed(bytes: ByteArray) {
        for (raw in bytes) accept(raw.toInt() and 255)
    }

    fun reset() {
        window = null
        hidden = false
        cmd.setLength(0)
        inCommand = false
        escaped = false
        continuedCr = false
    }

    private fun accept(b: Int) {
        if (continuedCr) {
            continuedCr = false
            if (b == LF) return                       // the LF of a continued CR LF
        }
        if (escaped) {
            escaped = false
            if (b == CR || b == LF) {                 // continued line: the command goes on
                continuedCr = b == CR
                return
            }
            if (inCommand && cmd.length < MAX_CMD) cmd.append(b.toChar())
            return
        }
        when (b) {
            BACKSLASH -> escaped = true
            BAR -> {
                finish()
                inCommand = true
            }
            CR, LF -> finish()
            else -> if (inCommand && cmd.length < MAX_CMD) cmd.append(b.toChar())
        }
    }

    private fun finish() {
        if (inCommand && cmd.isNotEmpty()) run(cmd)
        cmd.setLength(0)
        inCommand = false
    }

    private fun run(c: CharSequence) {
        when (c[0]) {
            '*' -> {
                window = null
                hidden = false
                onClearText()
            }
            'e' -> onClearText()
            'w' -> if (c.length >= 11) textWindow(c)
        }
    }

    private fun textWindow(c: CharSequence) {
        val cx0 = mega2(c, 1)
        val cy0 = mega2(c, 3)
        val cx1 = mega2(c, 5)
        val cy1 = mega2(c, 7)
        val size = digit(c[10])
        if (cx0 < 0 || cy0 < 0 || cx1 < 0 || cy1 < 0) return
        val sz = if (size in 0..4) size else 0
        if (cx0 == 0 && cy0 == 0 && cx1 == 0 && cy1 == 0) {
            hidden = true
            window = null
            return
        }
        hidden = false
        val cw = CELL_W[sz]
        val ch = CELL_H[sz]
        if (cx0 == 0 && cy0 == 0 && cx1 >= MAX_X[sz] && cy1 >= MAX_Y[sz]) {
            window = null
            return
        }
        val x0 = (cx0 * cw).coerceIn(0, 639)
        val y0 = (cy0 * ch).coerceIn(0, 349)
        val x1 = ((cx1 + 1) * cw - 1).coerceIn(0, 639)
        val y1 = ((cy1 + 1) * ch - 1).coerceIn(0, 349)
        if (x1 < x0 || y1 < y0) {
            window = null
            return
        }
        window = Window(x0, y0, x1, y1, cols = (x1 - x0 + 1) / cw, rows = maxOf(1, (y1 - y0 + 1) / ch))
    }

    companion object {
        private const val BAR = '|'.code
        private const val BACKSLASH = '\\'.code
        private const val CR = 13
        private const val LF = 10
        private const val MAX_CMD = 64            // only the first 11 characters are read
        private val CELL_W = intArrayOf(8, 7, 8, 7, 16)
        private val CELL_H = intArrayOf(8, 8, 14, 14, 14)
        private val MAX_X = intArrayOf(79, 90, 79, 90, 39)
        private val MAX_Y = intArrayOf(42, 42, 24, 24, 24)

        private fun digit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'A'..'Z' -> ch - 'A' + 10
            in 'a'..'z' -> ch - 'a' + 10
            else -> -1
        }

        private fun mega2(c: CharSequence, i: Int): Int {
            val a = digit(c[i])
            val b = digit(c[i + 1])
            return if (a < 0 || b < 0) -1 else a * 36 + b
        }
    }
}

/** What a text-window clear does to the app's text grid: full scroll region, erase the whole grid, cursor to the top left. */
internal const val CLEAR_TEXT = "\u001b[r\u001b[2J\u001b[H"

/** Whether a RIP frame has anything drawn on it. */
object SceneCheck {
    /**
     * True when some pixel differs from the first one, or the first is not black. RIP_RESET_WINDOWS and the
     * erases fill with the background colour, so a cleared screen is one colour. A picture that is a single
     * non-black colour still counts as drawn; a single black colour does not.
     */
    fun drawn(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false
        val first = pixels[0]
        if (first and 0xFFFFFF != 0) return true
        for (p in pixels) if (p != first) return true
        return false
    }
}
