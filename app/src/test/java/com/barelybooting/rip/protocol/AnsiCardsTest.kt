package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Barely Booting's ANSI test cards. Each draws one picture twice: rows 3 to 11 with the feature under test, rows 14 to
 * 22 the plainest way there is. The two must look the same.
 */
class AnsiCardsTest {
    /** A cell as it is seen: blocks and blanks are only their two halves' colours. */
    private fun Ansi.seen(row: Int, col: Int): String {
        val i = row * cols + col
        val f = Ansi.argb(fg[i])
        val b = Ansi.argb(bg[i])
        return when {
            f == b || chars[i] == ' ' -> "$b/$b"
            chars[i] == '█' -> "$f/$f"
            chars[i] == '▀' -> "$f/$b"
            chars[i] == '▄' -> "$b/$f"
            else -> "${chars[i]} $f $b"
        }
    }

    @Test
    fun everyCard_isTheSameTwice() {
        val wrong = ArrayList<String>()
        var n = 0
        while (true) {
            val name = "/ansicards/BBCARD%02d.ANS".format(n + 1)
            val bytes = javaClass.getResourceAsStream(name)?.readBytes() ?: break
            n++
            for (rows in listOf(24, 25, 50)) {
                val a = Ansi(80, rows) { }
                bytes.forEach { a.accept(it.toInt() and 255) }
                val bad = (2..10).flatMap { r -> (0 until 80).filter { a.seen(r, it) != a.seen(r + 11, it) }.map { r to it } }
                val title = String(a.chars, 0, 80).trim()
                if (bad.isNotEmpty()) wrong += "$title, $rows rows: ${bad.size} cells, first ${bad.first()}:\n" +
                    bad.map { it.first }.distinct().take(3).joinToString("\n") {
                        "  drawn ${String(a.chars, it * 80, 80).trimEnd()}\n  plain ${String(a.chars, (it + 11) * 80, 80).trimEnd()}"
                    }
            }
        }
        assertEquals(18, n, "cards found")
        assertEquals("", wrong.joinToString("\n"))
    }
}
