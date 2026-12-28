package com.barelybooting.rip.rip2

import kotlin.math.max

/**
 * Draws and measures graphics text. As in RIPterm 2.30 the world frame stretches letters in height only, by 480 / its height:
 * font sizes are made for 640x350, and the widths stay as they are.
 */
internal class Rip2Text(private val painter: Rip2Painter) {
    /** Pixels of a string in one style: advance along the line; from the top of the cell to a capital's top, the baseline, the lowest pixel. */
    class Metrics(val width: Int, val base: Int, val drop: Int, val cap: Int = 0)

    /** The picture's height and the world frame's. */
    var pictureH = 480
    var worldH = 350

    private fun tall(v: Int): Int = (v.toLong() * pictureH / worldH).toInt()

    private fun narrow(v: Int): Int = (v.toLong() * worldH / pictureH).toInt()

    private fun outlineScale(st: Rip2Style, f: Rip2StrokeFont) =
        // The size counts in lines of the frame. RIPterm's plain face has capitals of about 7/10 of it.
        st.size.toDouble() * pictureH / worldH / f.cap * if (st.font == Rip2Style.OUTLINE_PLAIN) 0.72 else 1.0

    /** Our plain letters are narrower than those of RIPterm; the factor makes a line of text as long as there. */
    private fun widening(st: Rip2Style) = if (st.font == Rip2Style.OUTLINE_PLAIN) 1.18 else 1.0

    private fun font(st: Rip2Style) = Rip2Fonts.stroke[
        when (st.font) {
            Rip2Style.OUTLINE -> 0
            Rip2Style.OUTLINE_PLAIN -> 5
            else -> st.font - 1
        },
    ]

    private fun advance(st: Rip2Style, c: Int): Int = when (st.font) {
        0 -> 8 * st.size
        Rip2Style.OUTLINE, Rip2Style.OUTLINE_PLAIN -> font(st).let { max(1, (it.width(c) * outlineScale(st, it) * widening(st)).toInt()) }
        else -> Rip2Fonts.scaled(font(st).width(c), st.size)
    }

    fun measure(st: Rip2Style, s: String): Metrics {
        var w = 0
        for (ch in s) w += advance(st, ch.code and 255)
        if (st.font == 0) return Metrics(w, tall(7 * st.size), tall(8 * st.size))
        val f = font(st)
        if (st.font >= Rip2Style.OUTLINE) {
            val k = outlineScale(st, f)
            return Metrics(w, ((f.cap + f.descender) * k).toInt(), ((f.cap + 2 * f.descender) * k).toInt(), (f.descender * k).toInt())
        }
        val base = Rip2Fonts.scaled(f.cap, st.size) + Rip2Fonts.scaled(f.descender, st.size)
        return Metrics(w, tall(base), tall(base + Rip2Fonts.scaled(f.descender, st.size)), tall(Rip2Fonts.scaled(f.descender, st.size)))
    }

    /** Twice the way from the top of the cell to the middle of the capitals of a button's label, or with [tail] of capitals and descender. */
    fun middle(st: Rip2Style, m: Metrics, tail: Boolean): Int = when {
        st.font != 0 -> m.cap + (if (tail) m.drop else m.base) + 1
        tail -> m.base
        else -> tall((11 * st.size + 1) / 2) // font 0 stands lower than its middle, the more the bigger it is
    }

    /** Draws [s] at the base point (x, y) by the justification flags. True when a following RIP_TEXT goes on after it. */
    fun draw(st: Rip2Style, s: String, x: Int, y: Int): Boolean {
        val m = measure(st, s)
        val along = if (st.vertical) tall(m.width) else m.width
        var left = x
        var top = y
        val boxW = if (st.vertical) narrow(m.drop) else along
        val boxH = if (st.vertical) along else m.drop
        // The flags name directions of the text, not of the screen: vertical text turns them with it.
        val lineH = if (st.vertical) boxW else boxH
        val base = if (st.vertical) narrow(m.base) else m.base
        val down = when {
            st.align and BOTTOM != 0 -> lineH
            st.align and BASELINE != 0 -> base
            st.align and MIDDLE != 0 -> (base + 1) / 2
            else -> 0
        }
        if (st.vertical) {
            // As RIPterm 2.30 has it: text stands below its point, and above it with "right" (font 0: with "left").
            left -= down
            if (st.align and (if (st.font == 0) LEFT else RIGHT) != 0) top -= boxH else if (st.align and CENTER != 0) top -= boxH / 2
        } else {
            top -= down
            if (st.align and RIGHT != 0) left -= boxW else if (st.align and CENTER != 0) left -= boxW / 2
        }
        if (st.align and SHADOW != 0) run(st, s, left + 1, top + 1, m, along, st.back)
        run(st, s, left, top, m, along, st.color)
        return !st.vertical && st.align and (RIGHT or CENTER) == 0
    }

    /** From one line of a text region to the next. */
    fun lineStep(st: Rip2Style): Int = when (st.font) {
        0 -> tall(11 * st.size)
        Rip2Style.OUTLINE, Rip2Style.OUTLINE_PLAIN -> measure(st, "").drop
        else -> font(st).let { tall(Rip2Fonts.scaled(it.cap, st.size) + Rip2Fonts.scaled(it.descender, st.size) + 1) }
    }

    /** (left, top) is the corner of the text's box. */
    fun run(st: Rip2Style, s: String, left: Int, top: Int, m: Metrics, along: Int, color: Int) {
        painter.beginText()
        val pen = Rip2Pen(color)
        var at = 0
        for (ch in s) {
            painter.work -= 16
            if (painter.work < 0) return
            val c = ch.code and 255
            if (at in -Rip2Painter.FAR..Rip2Painter.FAR) {
                if (st.font == 0) bitmap(st, c, left, top + 1, at, along, color) else stroke(st, c, left, top, at, m, along, pen)
            }
            at += advance(st, c)
        }
    }

    private fun stroke(st: Rip2Style, c: Int, left: Int, top: Int, at: Int, m: Metrics, along: Int, pen: Rip2Pen) {
        val f = font(st)
        val k = if (st.font >= Rip2Style.OUTLINE) outlineScale(st, f) else 0.0
        fun unit(v: Int) = if (st.font >= Rip2Style.OUTLINE) (v * k).toInt() else Rip2Fonts.scaled(v, st.size)
        var px = 0
        var py = 0
        f.glyph(c) { gx, gy, draw ->
            val a = at + if (st.font >= Rip2Style.OUTLINE) (gx * k * widening(st)).toInt() else unit(gx)
            val up = unit(gy)
            val nx: Int
            val ny: Int
            if (st.vertical) {
                nx = left + narrow(m.base) - up
                ny = top + along - 1 - tall(a)
            } else {
                nx = left + a
                ny = top + m.base - (if (st.font >= Rip2Style.OUTLINE) up else Math.floorDiv(up * pictureH, worldH))
            }
            if (draw) painter.textStroke(px, py, nx, ny, pen)
            px = nx
            py = ny
        }
    }

    private fun bitmap(st: Rip2Style, c: Int, left: Int, top: Int, at: Int, along: Int, color: Int) {
        val n = st.size
        for (row in 0 until 8) {
            val bits = Rip2Fonts.bold8[c * 8 + row].toInt() and 255
            if (bits == 0) continue
            for (col in 0 until 8) {
                if (bits and (0x80 ushr col) == 0) continue
                if (st.vertical) {
                    val y1 = top + along - 1 - tall(at + col * n)
                    val y0 = top + along - tall(at + (col + 1) * n)
                    for (y in y0..max(y0, y1)) painter.cell(y, left + row * n, left + (row + 1) * n - 1, color)
                } else {
                    for (y in top + tall(row * n) until top + tall((row + 1) * n)) {
                        painter.cell(y, left + at + col * n, left + at + (col + 1) * n - 1, color)
                    }
                }
            }
        }
    }

    companion object {
        // Flag values of RIPterm 2.30, measured. The 2.00 draft has other numbers. |y (outline fonts) reads its
        // flags in its own way, see Rip2Engine.
        const val LEFT = 1
        const val RIGHT = 2
        const val CENTER = 4
        const val TOP = 8
        const val BOTTOM = 16
        const val BASELINE = 32
        const val MIDDLE = 64
        const val SHADOW = 128

        /** At most one flag for each direction; else the command that sets them is ignored. */
        fun alignOk(f: Int) = Integer.bitCount(f and (LEFT or RIGHT or CENTER)) <= 1 && Integer.bitCount(f and (TOP or BOTTOM or BASELINE or MIDDLE)) <= 1
    }
}
