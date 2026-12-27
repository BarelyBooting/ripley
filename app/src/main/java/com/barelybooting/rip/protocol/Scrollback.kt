package com.barelybooting.rip.protocol

/** A copy of the kept lines, oldest first, for the history view. Each line is [Ansi.W] cells. */
class ScrollbackCopy(val chars: CharArray, val fg: ByteArray, val bg: ByteArray) {
    val lines: Int get() = chars.size / Ansi.W

    /** Line [i] as text, without the blanks at its end. */
    fun text(i: Int): String = String(chars, i * Ansi.W, Ansi.W).trimEnd()
}

/**
 * The lines that have left the 80x25 grid, newest [capacity] kept (scrollback).
 *
 * It holds only what the BBS sent and the screen showed: its two callers are the grid's own scroll and full clear.
 * Nothing the user types comes here unless the BBS prints it back, so hidden entry stays out (MaskedInputTest,
 * ScrollbackTest). Memory only: never written to storage, and gone with the session's grid.
 *
 * Memory is fixed at creation whatever the BBS sends. A BBS clears the screen before most menus, so without the clear
 * case the history would lose nearly everything; a board that redraws the same screen in place adds it only once.
 */
class Scrollback(val capacity: Int = 1000) {
    private val chars = CharArray(capacity * Ansi.W)
    private val fg = ByteArray(capacity * Ansi.W)
    private val bg = ByteArray(capacity * Ansi.W)
    private var next = 0

    /** Lines held now, at most [capacity]. */
    var size = 0
        private set

    /** Keeps one grid row that scrolled off the top. */
    fun addRow(c: CharArray, f: IntArray, b: IntArray, row: Int) {
        val from = row * Ansi.W
        val to = next * Ansi.W
        for (i in 0 until Ansi.W) {
            chars[to + i] = c[from + i]
            fg[to + i] = f[from + i].toByte()
            bg[to + i] = b[from + i].toByte()
        }
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    /** Keeps the screen that is about to be cleared: its rows from the first to the last with text, once. */
    fun addScreen(c: CharArray, f: IntArray, b: IntArray) {
        val used = (0 until Ansi.H).filter { r -> (0 until Ansi.W).any { c[r * Ansi.W + it] != ' ' } }
        if (used.isEmpty()) return
        val rows = used.first()..used.last()
        if (sameAsNewest(c, rows)) return
        for (r in rows) addRow(c, f, b, r)
    }

    /** True when the newest kept lines already are these rows (a redraw of an unchanged screen). */
    private fun sameAsNewest(c: CharArray, rows: IntRange): Boolean {
        val n = rows.last - rows.first + 1
        if (size < n) return false
        for (k in 0 until n) {
            val at = Math.floorMod(next - n + k, capacity) * Ansi.W
            val from = (rows.first + k) * Ansi.W
            for (i in 0 until Ansi.W) if (chars[at + i] != c[from + i]) return false
        }
        return true
    }

    /** The kept lines followed by the current screen [c], without the blank rows at the screen's end. */
    fun copyWith(c: CharArray, f: IntArray, b: IntArray): ScrollbackCopy {
        var rows = Ansi.H
        while (rows > 0 && (0 until Ansi.W).all { c[(rows - 1) * Ansi.W + it] == ' ' }) rows--
        val total = (size + rows) * Ansi.W
        val oc = CharArray(total)
        val of = ByteArray(total)
        val ob = ByteArray(total)
        for (k in 0 until size) {
            val at = Math.floorMod(next - size + k, capacity) * Ansi.W
            System.arraycopy(chars, at, oc, k * Ansi.W, Ansi.W)
            System.arraycopy(fg, at, of, k * Ansi.W, Ansi.W)
            System.arraycopy(bg, at, ob, k * Ansi.W, Ansi.W)
        }
        val base = size * Ansi.W
        for (i in 0 until rows * Ansi.W) {
            oc[base + i] = c[i]
            of[base + i] = f[i].toByte()
            ob[base + i] = b[i].toByte()
        }
        return ScrollbackCopy(oc, of, ob)
    }
}
