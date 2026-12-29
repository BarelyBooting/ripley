package com.barelybooting.rip.rip2

import java.io.DataInputStream

/** One stroke font. Glyph outlines are pen moves in font units, y up from the baseline. */
internal class Rip2StrokeFont(private val d: ByteArray) {
    private val head = 38
    private val count = u16(head + 1)
    private val first = d[head + 4].toInt() and 255
    private val strokes = head + u16(head + 5)
    private val widths = head + 16 + 2 * count

    /** Capital height and descender in font units, as the text cell counts them. */
    val cap = d[head + 8].toInt()
    val descender = -d[head + 10].toInt()

    private fun u16(i: Int) = (d[i].toInt() and 255) or ((d[i + 1].toInt() and 255) shl 8)

    fun width(c: Int): Int = if (c - first in 0 until count) d[widths + c - first].toInt() and 255 else 0

    /** Calls [pen] with (x, y, draw) for each step of the glyph. */
    inline fun glyph(c: Int, pen: (Int, Int, Boolean) -> Unit) {
        if (c - first !in 0 until count) return
        var i = strokes + u16(head + 16 + 2 * (c - first))
        while (i + 1 < d.size) {
            val a = d[i].toInt()
            val b = d[i + 1].toInt()
            i += 2
            if (a and 0x80 == 0) return
            pen(sign7(a), sign7(b), b and 0x80 != 0)
        }
    }

    private fun sign7(v: Int): Int = (v and 0x7F).let { if (it >= 64) it - 128 else it }
}

/**
 * RIPley's own free fonts, from the file that tools/riplib-standin/gen_standin_data.py writes. RIPterm's fonts are not
 * used or needed: slots 1 to 10 keep their numbers and cell sizes with our letters in them.
 */
internal object Rip2Fonts {
    val stroke: List<Rip2StrokeFont>

    /** 256 characters of 16 rows, and of 8 rows; bit 7 is the leftmost pixel. */
    val rows16: ByteArray
    val rows8: ByteArray

    /** Our 8-row letters with upright strokes two pixels wide, the weight of RIPterm's font 0. No gap is closed; line and block characters stay. */
    val bold8: ByteArray

    init {
        val stream = checkNotNull(Rip2Fonts::class.java.getResourceAsStream("standin-fonts.bin")) { "standin-fonts.bin is missing" }
        DataInputStream(stream.buffered()).use { s ->
            check(s.readInt() == 0x52503246) { "not a font file" }
            val parts = List(12) { ByteArray(s.readInt()).also(s::readFully) }
            stroke = parts.take(10).map(::Rip2StrokeFont)
            rows16 = parts[10]
            rows8 = parts[11]
            val thin = parts[11]
            bold8 = ByteArray(thin.size) { i ->
                val b = thin[i].toInt() and 255
                if (i / 8 in 0xB0..0xDF) thin[i] else (b or ((b shr 1) and (b shl 1).inv())).toByte()
            }
        }
    }

    private val MUL = intArrayOf(1, 3, 2, 3, 1, 4, 5, 2, 5, 3, 4)
    private val DIV = intArrayOf(1, 5, 3, 4, 1, 3, 3, 1, 2, 1, 1)

    /** Font units at RIP size 1 to 10 (reference 3.0: 3/5, 2/3, 3/4, 1, 4/3, 5/3, 2, 5/2, 3, 4). Truncates, as RIPterm does. */
    fun scaled(v: Int, size: Int): Int = v * MUL[size] / DIV[size]
}
