package com.barelybooting.rip.protocol

/**
 * A copy of the kept lines, oldest first, for the history view. Each line is [cols] cells, stored as in [Cells], with
 * colours as in [Ansi.argb].
 */
class ScrollbackCopy(val cols: Int, val chars: CharArray, val fg: IntArray, val bg: IntArray, val ext: Array<String?>? = null) {
    val lines: Int get() = chars.size / cols

    /** Line [i] as text, without the blanks at its end. */
    fun text(i: Int): String = Cells.text(chars, ext, i * cols, (i + 1) * cols).trimEnd()
}

/**
 * The lines that have left the [cols] x [rows] grid, newest [capacity] kept (scrollback).
 *
 * It holds only what the BBS sent and the screen showed: its two callers are the grid's own scroll and full clear.
 * Nothing the user types comes here unless the BBS prints it back, so hidden entry stays out (MaskedInputTest,
 * ScrollbackTest). Memory only: never written to storage, and gone with the session's grid.
 *
 * Memory is bounded whatever the BBS sends: the arrays are made once, and a line's cell strings (UTF-8 boards only)
 * are short ([Cells.MAX_MARKS]) and leave with the line. A BBS clears the screen before most menus, so without the
 * clear case the history would lose nearly everything; a board that redraws the same screen in place adds it once.
 */
class Scrollback(val cols: Int = Ansi.W, /** The grid's rows now. */ var rows: Int = Ansi.H, val capacity: Int = 1000) {
    private val chars = CharArray(capacity * cols)
    private val fg = IntArray(capacity * cols)
    private val bg = IntArray(capacity * cols)
    private val ext = arrayOfNulls<Array<String?>>(capacity)
    private var next = 0

    /** Lines held now, at most [capacity]. */
    var size = 0
        private set

    /** Keeps one grid row that scrolled off the top. */
    fun addRow(c: CharArray, f: IntArray, b: IntArray, e: Array<String?>?, row: Int) {
        val from = row * cols
        System.arraycopy(c, from, chars, next * cols, cols)
        System.arraycopy(f, from, fg, next * cols, cols)
        System.arraycopy(b, from, bg, next * cols, cols)
        ext[next] = e?.copyOfRange(from, from + cols)?.takeIf { r -> r.any { it != null } }
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    /** Keeps the screen that is about to be cleared: its rows from the first to the last with text, once. */
    fun addScreen(c: CharArray, f: IntArray, b: IntArray, e: Array<String?>?) {
        val used = (0 until rows).filterNot { blank(c, it) }
        if (used.isEmpty()) return
        val kept = used.first()..used.last()
        if (sameAsNewest(c, e, kept)) return
        for (r in kept) addRow(c, f, b, e, r)
    }

    private fun blank(c: CharArray, row: Int): Boolean = (0 until cols).all { c[row * cols + it] == ' ' }

    /** True when the newest kept lines already are these rows (a redraw of an unchanged screen). */
    private fun sameAsNewest(c: CharArray, e: Array<String?>?, rows: IntRange): Boolean {
        val n = rows.last - rows.first + 1
        if (size < n) return false
        for (k in 0 until n) {
            val line = Math.floorMod(next - n + k, capacity)
            val from = (rows.first + k) * cols
            for (i in 0 until cols) {
                if (chars[line * cols + i] != c[from + i] || ext[line]?.get(i) != e?.get(from + i)) return false
            }
        }
        return true
    }

    /** The kept lines followed by the current screen [c], without the blank rows at the screen's end. */
    fun copyWith(c: CharArray, f: IntArray, b: IntArray, e: Array<String?>?): ScrollbackCopy {
        var shown = rows
        while (shown > 0 && blank(c, shown - 1)) shown--
        val total = (size + shown) * cols
        val oc = CharArray(total)
        val of = IntArray(total)
        val ob = IntArray(total)
        val oe = if (e != null || ext.any { it != null }) arrayOfNulls<String>(total) else null
        for (k in 0 until size) {
            val line = Math.floorMod(next - size + k, capacity)
            System.arraycopy(chars, line * cols, oc, k * cols, cols)
            System.arraycopy(fg, line * cols, of, k * cols, cols)
            System.arraycopy(bg, line * cols, ob, k * cols, cols)
            ext[line]?.let { System.arraycopy(it, 0, oe!!, k * cols, cols) }
        }
        System.arraycopy(c, 0, oc, size * cols, shown * cols)
        System.arraycopy(f, 0, of, size * cols, shown * cols)
        System.arraycopy(b, 0, ob, size * cols, shown * cols)
        if (e != null) System.arraycopy(e, 0, oe!!, size * cols, shown * cols)
        return ScrollbackCopy(cols, oc, of, ob, oe)
    }
}
