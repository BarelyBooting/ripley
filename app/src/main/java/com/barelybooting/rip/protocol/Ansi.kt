package com.barelybooting.rip.protocol

import kotlin.math.max
import kotlin.math.min

/**
 * Bounded DOS ANSI text grid, 80x25 unless the board's settings say otherwise. Not a general-purpose xterm emulator.
 * Behaviour started as a port of the alpha's Ansi.java; the tests in ProtocolTest pin it.
 *
 * Bytes are CP437, or UTF-8 when [utf8] is set. Decoding happens here, behind RipMux, so RIP lines, the RIP query,
 * Telnet and file transfers always see the raw bytes.
 */
class Ansi(
    val cols: Int = W,
    rows: Int = H,
    utf8: Boolean = false,
    /** Whether Sixel pictures are shown, and boards that ask are told so. */
    sixel: Boolean = false,
    private val reply: (String) -> Unit,
) {
    companion object {
        /** The default grid, and the one RIP screens always use. */
        const val W = 80
        const val H = 25

        /** The most lines a RIP text window has: 43 in RIPscrip 1.54, 60 in 2.0. */
        private const val MAX_WINDOW = 60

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

        /** What the PC showed for bytes 1 to 31, which BBS art and prompts use: hearts, triangles, arrows. */
        const val LOW = "\u263A\u263B\u2665\u2666\u2663\u2660\u2022\u25D8\u25CB\u25D9\u2642\u2640\u266A\u266B\u263C" +
            "\u25BA\u25C4\u2195\u203C\u00B6\u00A7\u25AC\u21A8\u2191\u2193\u2192\u2190\u221F\u2194\u25B2\u25BC"

        /** A cell colour as ARGB: 0..15 is the DOS palette, anything else is already opaque ARGB. */
        fun argb(c: Int): Int = if (c in 0..15) COLORS[c] else c or (0xff shl 24)

        /** Not a colour (opaque ARGB always has its top bits set). */
        private const val NO_COLOR = Int.MIN_VALUE

        private fun rgb(r: Int, g: Int, b: Int): Int =
            if (r > 255 || g > 255 || b > 255) NO_COLOR else (0xff shl 24) or (r shl 16) or (g shl 8) or b

        /** The xterm 256-colour palette: the 16 DOS colours, a 6x6x6 cube, 24 greys. */
        private fun indexed(n: Int): Int = when (n) {
            in 0..15 -> n
            in 16..231 -> {
                fun level(v: Int) = if (v == 0) 0 else 55 + 40 * v
                rgb(level((n - 16) / 36), level((n - 16) / 6 % 6), level((n - 16) % 6))
            }
            in 232..255 -> (8 + 10 * (n - 232)).let { rgb(it, it, it) }
            else -> NO_COLOR
        }
    }

    init {
        require(cols in 2..1000 && rows in 2..1000) { "grid $cols x $rows" }
    }

    /** The rows the board was told of. [fit] can add some for a while. */
    private val base = rows

    var rows: Int = rows
        private set

    /** One entry per cell. [ext] and [Cells.TAIL] are for UTF-8 boards only: see [Cells]. */
    var chars = CharArray(cols * rows)
        private set
    var fg = IntArray(cols * rows)
        private set
    var bg = IntArray(cols * rows)
        private set
    private var extCells: Array<String?>? = if (utf8) arrayOfNulls(cols * rows) else null
    val ext: Array<String?>? get() = if (extUsed) extCells else null
    /** Sixel pictures, when this session shows them. */
    val pictures: SixelLayer? = if (sixel) SixelLayer(cols * rows) else null
    private var decoder6: SixelDecoder? = null

    /** ?80: a picture goes in the top left corner and moves neither the cursor nor the screen. */
    private var pictureStays = false
    var x = 0
    var y = 0

    /** ?25: the board wants its cursor seen. */
    var cursorVisible = true
        private set
    private var sx = 0
    private var sy = 0
    private var saved: Attributes? = null
    private var fore = 7
    private var back = 0
    private var mode = 0
    private var bright = false
    private var reverse = false
    private var blink = false

    /** SGR 8: what the board asks to hide is stored as blanks, so it is in no copy, scrollback or screen reader either. */
    private var hidden = false

    /** ?33: a blinking cell on black is dark grey too, not only one on a colour. */
    private var ice = false

    /** ?7: writing goes on at the next line past the last column. */
    private var autowrap = true

    /** The last column is full and the next character goes on the next line. Only where [waits] is set. */
    private var wrap = false

    /**
     * Whether the cursor stays at the last column until the next character, as on a VT100 and in xterm. DOS text does
     * not: ANSI.SYS and SyncTERM are on the next line as soon as the last column is written, and boards draw for that.
     * ESC [ = 4 h and l switch it, and = 5 h switches it on for good (SyncTERM's CTerm manual).
     */
    private var waits = utf8
    private var alwaysWaits = utf8

    /** The scroll region (DECSTBM), first and last row. */
    private var top = 0
    private var bottom = rows - 1
    private val seq = StringBuilder()
    private val decoder = if (utf8) Utf8Decoder() else null
    private val decoded: (Int) -> Unit = ::take

    /** Set once a double-width character or a cell string was ever stored, so other boards skip that work. */
    private var wideUsed = false
    private var extUsed = false

    /** Lines that left the grid, for the scrollback view. Lives and dies with this grid (one session). */
    val scrollback = Scrollback(cols, rows)

    private class Attributes(val fore: Int, val back: Int, val bright: Boolean, val reverse: Boolean, val blink: Boolean, val hidden: Boolean)

    init {
        clear(0, cols * rows)
    }

    private fun clear(a: Int, b: Int) {
        chars.fill(' ', a, b)
        fg.fill(front(), a, b)
        bg.fill(rear(), a, b)
        if (extUsed) extCells?.fill(null, a, b)
        pictures?.clear(a, b)
    }

    /**
     * Makes room for a RIP text window of [window] lines, which in small type can have more than the grid; 0 for none.
     * Without it the window's first lines scrolled away before the board stopped for a full page. The grid never gets
     * smaller than it began, and going back keeps the lines up to the cursor.
     */
    fun fit(window: Int) {
        val to = max(base, min(window, MAX_WINDOW))
        if (to == rows) return
        if (y >= to) {
            scrollUp(0, rows - 1, y - to + 1, keep = true)
            y = to - 1
        }
        val old = rows * cols
        val now = to * cols
        rows = to
        scrollback.rows = to
        chars = chars.copyOf(now)
        fg = fg.copyOf(now)
        bg = bg.copyOf(now)
        extCells = extCells?.copyOf(now)
        pictures?.resize(now)
        if (now > old) clear(old, now)
        top = 0
        bottom = to - 1
        sy = min(sy, to - 1)
    }

    /** A copy of the kept lines and the current screen. */
    fun history(): ScrollbackCopy = scrollback.copyWith(chars, fg, bg, ext)

    /** Clears the whole screen; what it showed goes to the scrollback. */
    private fun clearScreen() {
        scrollback.addScreen(chars, fg, bg, ext)
        clear(0, cols * rows)
    }

    private fun lit(c: Int): Int = if (c in 0..7) c or 8 else c

    private fun front(): Int = if (reverse) back else if (bright) lit(fore) else fore

    /**
     * Blink is shown as a bright background and never flashes. On a coloured background that is what art drawn for
     * iCE colours means; on black it is usually a prompt, so there only the board's own iCE switch (?33) counts.
     */
    private fun rear(): Int {
        val c = if (!reverse) back else if (bright) lit(fore) else fore
        return if (blink && (c != 0 || ice)) lit(c) else c
    }

    // ---- moving cells ----

    private fun move(from: Int, to: Int, n: Int) {
        if (n <= 0) return
        System.arraycopy(chars, from, chars, to, n)
        System.arraycopy(fg, from, fg, to, n)
        System.arraycopy(bg, from, bg, to, n)
        extCells?.takeIf { extUsed }?.let { System.arraycopy(it, from, it, to, n) }
        pictures?.move(from, to, n)
    }

    /** Rows [a]..[b] move up by [count]. Lines that leave the top of the screen are kept when [keep] is set. */
    private fun scrollUp(a: Int, b: Int, count: Int, keep: Boolean) {
        val n = min(count, b - a + 1)
        if (keep && a == 0) for (r in 0 until n) scrollback.addRow(chars, fg, bg, ext, r)
        move((a + n) * cols, a * cols, (b - a + 1 - n) * cols)
        clear((b + 1 - n) * cols, (b + 1) * cols)
    }

    private fun scrollDown(a: Int, b: Int, count: Int) {
        val n = min(count, b - a + 1)
        move(a * cols, (a + n) * cols, (b - a + 1 - n) * cols)
        clear(a * cols, (a + n) * cols)
    }

    private fun newline() {
        wrap = false
        if (y == bottom) scrollUp(top, bottom, 1, keep = true) else if (y < rows - 1) y++
    }

    private fun reverseIndex() {
        wrap = false
        if (y == top) scrollDown(top, bottom, 1) else if (y > 0) y--
    }

    // ---- double-width characters ----

    private fun blank(i: Int) {
        chars[i] = ' '
        extCells?.set(i, null)
    }

    /** Before cell [i] is overwritten: half of a double-width character is no use, so its other half goes. */
    private fun cut(i: Int) {
        if (!wideUsed) return
        if (chars[i] == Cells.TAIL && i % cols > 0) blank(i - 1)
        if (i % cols < cols - 1 && chars[i + 1] == Cells.TAIL) blank(i + 1)
    }

    /** After cells of row [r] were moved or cleared: blanks the halves that lost their other half. */
    private fun mend(r: Int) {
        if (!wideUsed) return
        var i = r * cols
        val end = i + cols
        while (i < end) {
            val tail = i + 1 < end && chars[i + 1] == Cells.TAIL
            when {
                chars[i] == Cells.TAIL -> blank(i)
                wideAt(i) -> if (tail) i++ else blank(i)
            }
            i++
        }
    }

    private fun wideAt(i: Int): Boolean =
        CharWidth.of(extCells?.get(i)?.codePointAt(0) ?: chars[i].code) == 2

    /** Adds a mark of no width to the character before the cursor. With none there, or a full cell, it is dropped. */
    private fun combine(cp: Int) {
        val cells = extCells ?: return
        var i = y * cols + if (wrap) x else x - 1
        if (i < y * cols) return
        if (chars[i] == Cells.TAIL) i--
        val old = cells[i] ?: chars[i].toString()
        if (old.codePointCount(0, old.length) > Cells.MAX_MARKS) return
        cells[i] = old + String(Character.toChars(cp))
        extUsed = true
    }

    private fun print(cp: Int, width: Int) {
        if (width < 0) return
        if (width == 0) return if (hidden) Unit else combine(cp)
        if (wrap) { x = 0; newline() }
        if (width == 2 && x == cols - 1) {
            // No room for both halves: the next line, or without autowrap the last two columns.
            if (autowrap) { x = 0; newline() } else x = cols - 2
        }
        val i = y * cols + x
        cut(i)
        if (width == 2) cut(i + 1)
        put(i, if (hidden) ' '.code else cp)
        if (width == 2) {
            if (!hidden) wideUsed = true
            put(i + 1, if (hidden) ' '.code else Cells.TAIL.code)
        }
        x += width
        if (x < cols) return
        if (autowrap && !waits) { x = 0; newline() } else { x = cols - 1; wrap = autowrap }
    }

    private fun put(i: Int, cp: Int) {
        if (cp > 0xffff) {
            chars[i] = '\ufffd'
            extCells?.set(i, String(Character.toChars(cp)))
            extUsed = true
        } else {
            chars[i] = cp.toChar()
            if (extUsed) extCells?.set(i, null)
        }
        fg[i] = front()
        bg[i] = rear()
        pictures?.clear(i, i + 1)
    }

    // ---- input ----

    /** One byte from the board, 0..255. */
    fun accept(b: Int) {
        if (decoder == null) take(b) else decoder.feed(b and 255, decoded)
    }

    /** One CP437 byte, or one decoded character. */
    private fun take(b: Int) {
        if (mode == 3) {
            if (b == 7) mode = 0 else if (b == 27) mode = 4
            return
        }
        if (mode == 4) {
            mode = if (b == 92) 0 else 3
            return
        }
        if (mode == 5) {
            // ESC ( B and the like: the choice of a character set, which this grid does not have. Its last byte ends it.
            if (b == 27) mode = 1 else if (b !in 0x20..0x2f) mode = 0
            return
        }
        if (mode == 1) {
            mode = 0
            when {
                b == '['.code -> { mode = 2; seq.setLength(0) }
                b == 'P'.code && pictures != null -> { mode = 6; seq.setLength(0) }
                b == ']'.code || b == 'P'.code || b == '_'.code || b == '^'.code -> mode = 3
                b in 0x20..0x2f -> mode = 5
                b == 27 -> mode = 1
                else -> esc(b)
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
                seq.append(if (b > 0xffff) '\ufffd' else b.toChar())
            } else {
                mode = 0
            }
            return
        }
        if (mode == 6) {
            // ESC P and its numbers. A "q" straight after them begins a Sixel picture; any other string is skipped.
            when {
                b == 27 -> mode = 4
                b == 'q'.code -> { decoder6 = SixelDecoder(transparent = value(seq.split(";"), 1, 0) == 1); mode = 7 }
                (b in 48..57 || b == ';'.code) && seq.length < 32 -> seq.append(b.toChar())
                else -> mode = 3
            }
            return
        }
        if (mode == 7) {
            when (b) {
                27 -> mode = 8
                24, 26 -> { decoder6 = null; mode = 0 } // CAN and SUB: the board gave up on it
                else -> decoder6?.accept(b)
            }
            return
        }
        if (mode == 8) {
            val picture = decoder6?.finish()
            decoder6 = null
            mode = 0
            if (picture != null) show(picture)
            if (b != 92) { mode = 1; take(b) } // ended by another sequence, not by ESC \
            return
        }
        if (b == 27) { mode = 1; return }
        if (b == 13) { x = 0; wrap = false; return }
        if (b == 10) { newline(); return }
        if (b == 8) { x = max(0, x - 1); wrap = false; return }
        if (b == 9) { x = min(cols - 1, (x / 8 + 1) * 8); wrap = false; return }
        if (b == 12) { x = 0; y = 0; wrap = false; clearScreen(); return }
        if (b < 32 || b == 127) {
            // The bell is not a picture, and 14 and 15 choose a character set on Unix.
            if (decoder == null && b in 1..31 && b != 7 && b != 14 && b != 15) print(LOW[b - 1].code, 1)
            return
        }
        if (decoder == null) print(CP[b and 255].code, 1) else print(b, CharWidth.of(b))
    }

    /**
     * Puts a picture at the cursor. The screen scrolls for one that does not fit, and the cursor ends on the picture's
     * last row in the column where it began, as on a VT340. What is wider than the screen is cut off.
     */
    private fun show(p: SixelPicture) {
        val layer = pictures ?: return
        wrap = false
        val base = layer.add(p)
        val left = if (pictureStays) 0 else x
        val across = min(p.cols, cols - left)
        if (pictureStays) {
            for (r in 0 until min(p.rows, rows)) strip(layer, base + r * p.cols, r * cols, across)
            return
        }
        for (r in 0 until p.rows) {
            if (r > 0) newline()
            strip(layer, base + r * p.cols, y * cols + left, across)
        }
    }

    private fun strip(layer: SixelLayer, tile: Int, at: Int, n: Int) {
        for (i in 0 until n) {
            cut(at + i)
            blank(at + i)
            layer.cells[at + i] = tile + i
        }
    }

    private fun esc(b: Int) {
        when (b.toChar().takeIf { b < 128 }) {
            '7' -> { sx = x; sy = y; saved = Attributes(fore, back, bright, reverse, blink, hidden) }
            '8' -> {
                x = sx; y = sy; wrap = false
                saved?.let { fore = it.fore; back = it.back; bright = it.bright; reverse = it.reverse; blink = it.blink; hidden = it.hidden }
            }
            'D' -> newline()
            'E' -> { x = 0; newline() }
            'M' -> reverseIndex()
            'c' -> {
                plain()
                ice = false; autowrap = true; pictureStays = false; cursorVisible = true; wrap = false; waits = alwaysWaits
                top = 0; bottom = rows - 1
                saved = null; sx = 0; sy = 0
                x = 0; y = 0
                clearScreen()
            }
            else -> {}
        }
    }

    private fun plain() {
        fore = 7; back = 0; bright = false; reverse = false; blink = false; hidden = false
    }

    private fun value(a: List<String>, i: Int, d: Int): Int {
        if (i >= a.size || a[i].isEmpty()) return d
        val v = a[i].toIntOrNull() ?: return d
        return min(10000, max(0, v))
    }

    private fun csi(cmd: Char, s: String) {
        if (s.startsWith("?")) {
            if (cmd == 'h' || cmd == 'l') s.drop(1).split(";").forEach { decMode(it, cmd == 'h') }
            if (cmd == 'S' && pictures != null) graphics(s.drop(1).split(";"))
            return
        }
        if (s == "=4" || s == "=5") {
            if (cmd == 'h') { waits = true; if (s == "=5") alwaysWaits = true }
            if (cmd == 'l' && s == "=4" && !alwaysWaits) { waits = false; if (wrap) { x = 0; newline() }; wrap = false }
            return
        }
        // Other private forms, and forms with an intermediate byte such as "0*r" (CTerm's line speed), are not ours.
        if (s.any { it in '<'..'?' || it in ' '..'/' }) return
        val a = s.split(";")
        val n = max(1, value(a, 0, 1))
        val p = y * cols + x
        val rowEnd = (y + 1) * cols
        val inRegion = y in top..bottom
        // Only what moves the cursor or changes cells ends the wait at the edge. A colour change after a full line does not.
        // DOS art fills a row and then skips right on the next one, so a move right takes the wrap first.
        if (cmd == 'C' && wrap) { x = 0; newline() }
        if (cmd in "ABCDEFGHJKLMPSTXdfru@") wrap = false
        when (cmd) {
            'A' -> up(n)
            'B' -> down(n)
            'C' -> x = min(cols - 1, x + n)
            'D' -> x = max(0, x - n)
            'E' -> { x = 0; down(n) }
            'F' -> { x = 0; up(n) }
            'G' -> x = min(cols - 1, n - 1)
            'd' -> y = min(rows - 1, n - 1)
            'H', 'f' -> {
                y = min(rows - 1, n - 1)
                x = min(cols - 1, max(1, value(a, 1, 1)) - 1)
            }
            's' -> { sx = x; sy = y }
            'u' -> { x = sx; y = sy }
            'J' -> when (value(a, 0, 0)) {
                0 -> if (p == 0) clearScreen() else { clear(p, cols * rows); mend(y) }
                1 -> { clear(0, p + 1); mend(y) }
                2, 3 -> clearScreen()
            }
            'K' -> {
                when (value(a, 0, 0)) {
                    0 -> clear(p, rowEnd)
                    1 -> clear(y * cols, p + 1)
                    2 -> clear(y * cols, rowEnd)
                }
                mend(y)
            }
            '@' -> {
                val k = min(n, cols - x)
                move(p, p + k, cols - x - k)
                clear(p, p + k)
                mend(y)
            }
            'P' -> {
                val k = min(n, cols - x)
                move(p + k, p, cols - x - k)
                clear(rowEnd - k, rowEnd)
                mend(y)
            }
            'X' -> { clear(p, p + min(n, cols - x)); mend(y) }
            'L' -> if (inRegion) scrollDown(y, bottom, n)
            // ESC[M also opens ANSI music on many boards, as ESC[N and ESC[| do. This is the documented default, for
            // boards without music. A music filter belongs in front of accept() and keeps what it takes, so any
            // ESC[M that arrives here is a delete line.
            'M' -> if (inRegion) scrollUp(y, bottom, n, keep = false)
            'S' -> scrollUp(top, bottom, n, keep = true)
            'T' -> if (a.size == 1) scrollDown(top, bottom, n) // more parameters: xterm mouse tracking
            'r' -> region(value(a, 0, 0), value(a, 1, 0))
            'm' -> sgr(a)
            'n' -> {
                if (n == 6) reply("\u001b[${y + 1};${x + 1}R")
                else if (n == 5) reply("\u001b[0n")
            }
            'c' -> reply(if (pictures != null) "\u001b[?62;4;22c" else "\u001b[?1;0c") // 4 is Sixel
            't' -> if (pictures != null) when (n) {
                14 -> reply("\u001b[4;${rows * SixelPicture.CELL_H};${cols * SixelPicture.CELL_W}t")
                16 -> reply("\u001b[6;${SixelPicture.CELL_H};${SixelPicture.CELL_W}t")
                18 -> reply("\u001b[8;$rows;${cols}t")
            }
        }
    }

    /** Up or down [n] rows. A cursor inside the scroll region stops at its edge, as on a VT100. */
    private fun up(n: Int) { y = max(if (y >= top) top else 0, y - n) }

    private fun down(n: Int) { y = min(if (y <= bottom) bottom else rows - 1, y + n) }

    private fun region(first: Int, last: Int) {
        val t = max(1, first) - 1
        val b = (if (last == 0) rows else min(rows, last)) - 1
        if (t >= b) return
        top = t
        bottom = b
        x = 0
        y = 0
    }

    /** xterm's question about picture limits (XTSMGRAPHICS): 1 the colours, 2 the size. Only reading is answered. */
    private fun graphics(a: List<String>) {
        val what = value(a, 0, 0)
        if (value(a, 1, 0) !in intArrayOf(1, 4)) return
        if (what == 1) reply("\u001b[?1;0;${SixelDecoder.COLORS}S")
        if (what == 2) reply("\u001b[?2;0;${cols * SixelPicture.CELL_W};${rows * SixelPicture.CELL_H}S")
    }

    private fun decMode(number: String, on: Boolean) {
        when (number) {
            "7" -> { autowrap = on; wrap = false }
            "25" -> cursorVisible = on
            "33" -> ice = on
            "80" -> pictureStays = on
        }
    }

    private fun sgr(a: List<String>) {
        var i = 0
        while (i < a.size) {
            if (':' in a[i]) { // the ISO form, with its own sub-parameters: only colours are of use here
                val sub = a[i].split(":")
                colour(value(sub, 0, 0), sub, 1, if (sub.size > 5) 3 else 2)
                i++
                continue
            }
            val z = value(a, i, 0)
            when {
                z == 0 -> plain()
                z == 1 -> bright = true
                z == 22 -> bright = false
                z == 5 || z == 6 -> blink = true
                z == 25 -> blink = false
                z == 7 -> reverse = true
                z == 27 -> reverse = false
                z == 8 -> hidden = true
                z == 28 -> hidden = false
                z in 30..37 -> fore = z - 30
                z in 40..47 -> back = z - 40
                z in 90..97 -> fore = z - 90 + 8
                z in 100..107 -> back = z - 100 + 8
                z == 39 -> fore = 7
                z == 49 -> back = 0
                z == 38 || z == 48 -> {
                    val used = colour(z, a, i + 1, i + 2)
                    if (used == 0) return // an unknown form: what follows cannot be told from its values
                    i += used
                }
            }
            i++
        }
    }

    /**
     * SGR 38 and 48: the kind (5 indexed, 2 RGB) at [kind], its values from [first]. Returns how many parameters after
     * 38 or 48 belong to it, 0 for an unknown kind. Missing or out-of-range values change nothing.
     */
    private fun colour(which: Int, a: List<String>, kind: Int, first: Int): Int {
        val t = value(a, kind, -1)
        val n = if (t == 5) 1 else if (t == 2) 3 else return 0
        if (first + n > a.size) return n + 1
        val v = value(a, first, 0)
        val c = if (t == 5) indexed(v) else rgb(v, value(a, first + 1, 0), value(a, first + 2, 0))
        if (c != NO_COLOR) {
            if (which == 38) fore = c else if (which == 48) back = c
        }
        return n + 1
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

/** Encodes typed text the way the board reads it. A lone surrogate half becomes '?'. */
fun encodeText(s: String, utf8: Boolean): ByteArray = if (utf8) s.toByteArray(Charsets.UTF_8) else encodeCp437(s)
