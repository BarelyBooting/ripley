package com.barelybooting.rip.protocol

/**
 * How the text of a grid is stored. Nearly every cell is one [Char] in a flat array. Only a cell that needs more (an
 * emoji, or a letter with combining marks) has a string in the second array, and that one wins; the array is null
 * when no cell has one. A double-width character sits in its first cell and the second holds [TAIL].
 */
object Cells {
    /** The right half of a double-width character. No board can print it: NUL never reaches the grid. */
    const val TAIL = '\u0000'

    /** Combining marks kept on one cell. A board that sends more only loses the rest, so a cell stays small. */
    const val MAX_MARKS = 4

    /** The text of cells [from] until [to], with each double-width character once. */
    fun text(chars: CharArray, ext: Array<String?>?, from: Int, to: Int): String {
        val b = StringBuilder(to - from)
        for (i in from until to) {
            val e = ext?.get(i)
            if (e != null) b.append(e) else if (chars[i] != TAIL) b.append(chars[i])
        }
        return b.toString()
    }

    /** The grid as one string per line, [cols] cells each. */
    fun lines(chars: CharArray, ext: Array<String?>?, cols: Int): List<String> =
        if (cols <= 0) emptyList() else (0 until chars.size / cols).map { text(chars, ext, it * cols, (it + 1) * cols) }
}
