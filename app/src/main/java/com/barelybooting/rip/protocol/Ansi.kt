package com.barelybooting.rip.protocol

import kotlin.math.max
import kotlin.math.min

/**
 * Bounded 80x25 DOS ANSI grid. Not a general-purpose xterm emulator.
 * Behaviour is a port of the alpha's Ansi.java; the tests in ProtocolTest pin it.
 */
class Ansi(private val reply: (String) -> Unit) {
    companion object {
        const val W = 80
        const val H = 25

        /** Sixteen DOS colours as ARGB. */
        val COLORS: IntArray = intArrayOf(
            0xff000000.toInt(), 0xffaa0000.toInt(), 0xff00aa00.toInt(), 0xffaa5500.toInt(),
            0xff0000aa.toInt(), 0xffaa00aa.toInt(), 0xff00aaaa.toInt(), 0xffaaaaaa.toInt(),
            0xff555555.toInt(), 0xffff5555.toInt(), 0xff55ff55.toInt(), 0xffffff55.toInt(),
            0xff5555ff.toInt(), 0xffff55ff.toInt(), 0xff55ffff.toInt(), 0xffffffff.toInt(),
        )

        /** CP437 byte value to Unicode code point, generated from the alpha's table. */
        val CP: CharArray = CharArray(256).also { table ->
            val points = intArrayOf(
                0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
                16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
                32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47,
                48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63,
                64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 78, 79,
                80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95,
                96, 97, 98, 99, 100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111,
                112, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122, 123, 124, 125, 126, 127,
                199, 252, 233, 226, 228, 224, 229, 231, 234, 235, 232, 239, 238, 236, 196, 197,
                201, 230, 198, 244, 246, 242, 251, 249, 255, 214, 220, 162, 163, 165, 8359, 402,
                225, 237, 243, 250, 241, 209, 170, 186, 191, 8976, 172, 189, 188, 161, 171, 187,
                9617, 9618, 9619, 9474, 9508, 9569, 9570, 9558, 9557, 9571, 9553, 9559, 9565, 9564, 9563, 9488,
                9492, 9524, 9516, 9500, 9472, 9532, 9566, 9567, 9562, 9556, 9577, 9574, 9568, 9552, 9580, 9575,
                9576, 9572, 9573, 9561, 9560, 9554, 9555, 9579, 9578, 9496, 9484, 9608, 9604, 9612, 9616, 9600,
                945, 223, 915, 960, 931, 963, 181, 964, 934, 920, 937, 948, 8734, 966, 949, 8745,
                8801, 177, 8805, 8804, 8992, 8993, 247, 8776, 176, 8729, 183, 8730, 8319, 178, 9632, 160,
            )
            for (i in points.indices) table[i] = points[i].toChar()
        }
    }

    val chars = CharArray(W * H)
    val fg = IntArray(W * H)
    val bg = IntArray(W * H)
    var x = 0
    var y = 0
    private var sx = 0
    private var sy = 0
    private var fore = 7
    private var back = 0
    private var mode = 0
    private var bright = false
    private var reverse = false
    private var wrap = false
    private val seq = StringBuilder()

    /** Lines that left the grid, for the scrollback view. Lives and dies with this grid (one session). */
    val scrollback = Scrollback()

    init {
        clear(0, W * H)
    }

    private fun clear(a: Int, b: Int) {
        chars.fill(' ', a, b)
        fg.fill(front(), a, b)
        bg.fill(rear(), a, b)
    }

    /** A copy of the kept lines and the current screen. */
    fun history(): ScrollbackCopy = scrollback.copyWith(chars, fg, bg)

    /** Clears the whole screen; what it showed goes to the scrollback. */
    private fun clearScreen() {
        scrollback.addScreen(chars, fg, bg)
        clear(0, W * H)
    }

    private fun front(): Int = if (reverse) back else fore or (if (bright) 8 else 0)

    private fun rear(): Int = if (reverse) fore or (if (bright) 8 else 0) else back

    private fun newline() {
        wrap = false
        y++
        if (y >= H) {
            y = H - 1
            scrollback.addRow(chars, fg, bg, 0)
            System.arraycopy(chars, W, chars, 0, W * (H - 1))
            System.arraycopy(fg, W, fg, 0, W * (H - 1))
            System.arraycopy(bg, W, bg, 0, W * (H - 1))
            clear(W * (H - 1), W * H)
        }
    }

    fun accept(b: Int) {
        if (mode == 3) {
            if (b == 7) mode = 0 else if (b == 27) mode = 4
            return
        }
        if (mode == 4) {
            mode = if (b == 92) 0 else 3
            return
        }
        if (mode == 1) {
            mode = 0
            when {
                b == '['.code -> { mode = 2; seq.setLength(0) }
                b == ']'.code || b == 'P'.code || b == '_'.code || b == '^'.code -> mode = 3
                b == '7'.code -> { sx = x; sy = y }
                b == '8'.code -> { x = sx; y = sy; wrap = false }
                b == 'c'.code -> {
                    fore = 7; back = 0; bright = false; reverse = false; wrap = false
                    x = 0; y = 0
                    clearScreen()
                }
            }
            return
        }
        if (mode == 2) {
            if (b in 64..126) {
                csi(b.toChar(), seq.toString())
                mode = 0
            } else if (b == 27) {
                mode = 1
            } else if (seq.length < 96) {
                seq.append(b.toChar())
            } else {
                mode = 0
            }
            return
        }
        if (b == 27) { mode = 1; return }
        if (b == 13) { x = 0; wrap = false; return }
        if (b == 10) { newline(); return }
        if (b == 8) { x = max(0, x - 1); wrap = false; return }
        if (b == 9) { x = min(W - 1, (x / 8 + 1) * 8); wrap = false; return }
        if (b == 12) { x = 0; y = 0; wrap = false; clearScreen(); return }
        if (b < 32 || b == 127) return
        if (wrap) { x = 0; newline() }
        val i = y * W + x
        chars[i] = CP[b and 255]
        fg[i] = front()
        bg[i] = rear()
        if (x == W - 1) wrap = true else x++
    }

    private fun value(a: List<String>, i: Int, d: Int): Int {
        if (i >= a.size || a[i].isEmpty()) return d
        val v = a[i].toIntOrNull() ?: return d
        return min(10000, max(0, v))
    }

    private fun csi(cmd: Char, s: String) {
        if (s.startsWith("?") || s.startsWith(">") || s.contains(" ")) return
        val a = s.split(";")
        val n = max(1, value(a, 0, 1))
        val p = y * W + x
        wrap = false
        when (cmd) {
            'A' -> y = max(0, y - n)
            'B' -> y = min(H - 1, y + n)
            'C' -> x = min(W - 1, x + n)
            'D' -> x = max(0, x - n)
            'G' -> x = min(W - 1, n - 1)
            'd' -> y = min(H - 1, n - 1)
            'H', 'f' -> {
                y = min(H - 1, n - 1)
                x = min(W - 1, max(1, value(a, 1, 1)) - 1)
            }
            's' -> { sx = x; sy = y }
            'u' -> { x = sx; y = sy }
            'J' -> when (value(a, 0, 0)) {
                0 -> if (p == 0) clearScreen() else clear(p, W * H)
                1 -> clear(0, p + 1)
                2, 3 -> clearScreen()
            }
            'K' -> when (value(a, 0, 0)) {
                0 -> clear(p, (y + 1) * W)
                1 -> clear(y * W, p + 1)
                2 -> clear(y * W, (y + 1) * W)
            }
            'm' -> sgr(a)
            'n' -> {
                if (n == 6) reply("\u001b[${y + 1};${x + 1}R")
                else if (n == 5) reply("\u001b[0n")
            }
            'c' -> reply("\u001b[?1;0c")
        }
    }

    private fun sgr(a: List<String>) {
        var i = 0
        while (i < a.size) {
            val z = value(a, i, 0)
            when {
                z == 0 -> { fore = 7; back = 0; bright = false; reverse = false }
                z == 1 -> bright = true
                z == 22 -> bright = false
                z == 7 -> reverse = true
                z == 27 -> reverse = false
                z in 30..37 -> fore = z - 30
                z in 40..47 -> back = z - 40
                z in 90..97 -> fore = z - 90 + 8
                z in 100..107 -> back = z - 100 + 8
                z == 39 -> fore = 7
                z == 49 -> back = 0
                z == 38 || z == 48 -> {
                    val t = value(a, i + 1, -1)
                    i += if (t == 5) 2 else if (t == 2) 4 else 0
                }
            }
            i++
        }
    }
}

/**
 * Encodes typed text as CP437 for the wire. ASCII passes through; characters with no CP437
 * byte become '?'. Port of the alpha's MainActivity.encode().
 */
fun encodeCp437(s: String): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    for (c in s) {
        var z = -1
        if (c.code < 128) {
            z = c.code
        } else {
            for (j in 128 until 256) {
                if (Ansi.CP[j] == c) {
                    z = j
                    break
                }
            }
        }
        out.write(if (z < 0) '?'.code else z)
    }
    return out.toByteArray()
}
