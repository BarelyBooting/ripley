package com.barelybooting.rip.protocol

import kotlin.math.max
import kotlin.math.min

/** A decoded picture: ARGB, 0 where nothing was drawn. */
class SixelPicture(val width: Int, val height: Int, val pixels: IntArray) {
    /** The picture's size in text cells of [CELL_W] x [CELL_H], the VGA text cell that 640x400 at 80x25 is made of. */
    val cols: Int get() = (width + CELL_W - 1) / CELL_W
    val rows: Int get() = (height + CELL_H - 1) / CELL_H

    companion object {
        const val CELL_W = 8
        const val CELL_H = 16
    }
}

/**
 * Decodes one Sixel picture: the bytes between "ESC P ... q" and "ESC \".
 *
 * A board is not trusted: a picture is at most [MAX_W] x [MAX_H], what falls outside is dropped, every number is
 * bounded, and a repeat is cut to the picture's width before any work is done for it. Memory grows with what is
 * really drawn, never with the size a picture claims.
 *
 * Pixels are square. The aspect ratio of 1980s printers (the first parameter) is ignored, as current terminals do.
 */
class SixelDecoder(private val transparent: Boolean) {
    companion object {
        const val MAX_W = 1280
        const val MAX_H = 1024
        const val COLORS = 256
        private const val MAX_PARAMS = 8
        private const val MAX_VALUE = 99999

        /** The VT340's own sixteen, which a picture may use without defining them. Each part is a percentage. */
        private val VT340 = intArrayOf(
            0x000000, 0x141450, 0x500d0d, 0x145014, 0x501450, 0x145050, 0x505014, 0x353535,
            0x1a1a1a, 0x21213c, 0x3c1a1a, 0x213c21, 0x3c213c, 0x213c3c, 0x3c3c21, 0x505050,
        )

        private fun percent(v: Int): Int = (min(v, 100) * 255 + 50) / 100

        private fun rgb(r: Int, g: Int, b: Int): Int = (0xff shl 24) or (percent(r) shl 16) or (percent(g) shl 8) or percent(b)

        /** Hue, lightness and saturation as DEC counts them: hue 0 is blue. */
        private fun hls(h: Int, l: Int, s: Int): Int {
            val light = min(l, 100) / 100.0
            val sat = min(s, 100) / 100.0
            val c = (1 - Math.abs(2 * light - 1)) * sat
            val hue = ((h + 240) % 360) / 60.0
            val x = c * (1 - Math.abs(hue % 2 - 1))
            val m = light - c / 2
            val (r, g, b) = when (hue.toInt()) {
                0 -> Triple(c, x, 0.0)
                1 -> Triple(x, c, 0.0)
                2 -> Triple(0.0, c, x)
                3 -> Triple(0.0, x, c)
                4 -> Triple(x, 0.0, c)
                else -> Triple(c, 0.0, x)
            }
            fun v(q: Double) = Math.round((q + m) * 100).toInt().coerceIn(0, 100)
            return rgb(v(r), v(g), v(b))
        }
    }

    private val palette = IntArray(COLORS) { i -> VT340.getOrNull(i)?.let { rgb(it shr 16, it shr 8 and 255, it and 255) } ?: (0xff shl 24) }
    private var color = palette[7]

    /** Rows of the buffer are [stride] wide; both grow as the picture does. */
    private var stride = 0
    private var lines = 0
    private var buf = IntArray(0)
    private var x = 0
    private var y = 0
    private var width = 0
    private var height = 0
    private var claimedW = 0
    private var claimedH = 0

    /** The command whose numbers are being read: '"', '#', '!' or 0. */
    private var cmd = 0
    private val params = IntArray(MAX_PARAMS)
    private var count = 0

    fun accept(b: Int) {
        if (cmd != 0) {
            if (b in 48..57) {
                params[count] = min(MAX_VALUE, params[count] * 10 + b - 48)
                return
            }
            if (b == ';'.code) {
                if (count < MAX_PARAMS - 1) params[++count] = 0
                return
            }
            if (b < 32) return // a line break inside a number is allowed
            val done = cmd
            cmd = 0
            if (done == '!'.code) {
                if (b in 63..126) return draw(b - 63, max(1, params[0]))
            } else {
                command(done)
            }
        }
        when (b) {
            '"'.code, '#'.code, '!'.code -> { cmd = b; params.fill(0); count = 0 }
            '$'.code -> x = 0
            '-'.code -> { x = 0; if (y < MAX_H) y += 6 }
            in 63..126 -> draw(b - 63, 1)
        }
    }

    private fun command(c: Int) {
        if (c == '"'.code) {
            // Pan ; Pad ; width ; height: the size to fill with the background.
            if (width == 0 && count >= 3) { claimedW = min(params[2], MAX_W); claimedH = min(params[3], MAX_H) }
            return
        }
        val n = params[0] % COLORS
        if (count >= 4) {
            if (params[1] == 2) palette[n] = rgb(params[2], params[3], params[4])
            else if (params[1] == 1) palette[n] = hls(params[2], params[3], params[4])
        }
        color = palette[n]
    }

    private fun draw(bits: Int, repeat: Int) {
        val n = min(repeat, MAX_W - x)
        if (n <= 0 || y >= MAX_H) return
        if (bits != 0) {
            room(x + n, min(y + 6, MAX_H))
            for (k in 0 until 6) {
                if (bits shr k and 1 == 0 || y + k >= MAX_H) continue
                val at = (y + k) * stride + x
                buf.fill(color, at, at + n)
                height = max(height, y + k + 1)
            }
        }
        x += n
        width = max(width, x)
    }

    private fun room(w: Int, h: Int) {
        if (w <= stride && h <= lines) return
        val s = if (w <= stride) stride else min(MAX_W, max(w, stride * 2))
        val l = if (h <= lines) lines else min(MAX_H, max(h, lines * 2))
        val to = IntArray(s * l)
        for (r in 0 until lines) System.arraycopy(buf, r * stride, to, r * s, stride)
        buf = to
        stride = s
        lines = l
    }

    /** The picture, or null when nothing was drawn. */
    fun finish(): SixelPicture? {
        if (cmd != 0 && cmd != '!'.code) command(cmd)
        cmd = 0
        if (height == 0 || width == 0) return null
        // A claimed size counts only up to twice what was drawn, so a few bytes cannot ask for megabytes.
        val w = max(width, min(claimedW, width * 2))
        val h = max(height, min(claimedH, height * 2))
        val back = if (transparent) 0 else palette[0]
        val out = IntArray(w * h)
        for (r in 0 until h) for (c in 0 until w) {
            val p = if (r < lines && c < stride) buf[r * stride + c] else 0
            out[r * w + c] = if (p != 0) p else back
        }
        return SixelPicture(w, h, out)
    }
}

/**
 * The pictures on a text grid. Each cell says which piece of which picture it shows, so a picture scrolls, is cleared
 * and is written over with the text's own cells and needs no rules of its own.
 */
class SixelLayer(size: Int) {
    companion object {
        /** Pictures at once. The oldest goes when one more comes. */
        const val SLOTS = 8

        /** Pixels held for all of them together: two of the largest, or ten 640x400 screens. */
        const val MAX_PIXELS = 2 * SixelDecoder.MAX_W * SixelDecoder.MAX_H
        private const val TILE_BITS = 16
    }

    /** Per cell: 0 for none, else (slot + 1) shl 16 or the piece's number, counted along the rows of the picture. */
    var cells = IntArray(size)
        private set
    private val slots = arrayOfNulls<SixelPicture>(SLOTS)
    private val age = LongArray(SLOTS)
    private var next = 0L

    fun picture(cell: Int): SixelPicture? = if (cell == 0) null else slots[(cell shr TILE_BITS) - 1]

    fun tile(cell: Int): Int = cell and 0xffff

    fun resize(size: Int) { cells = cells.copyOf(size) }

    fun move(from: Int, to: Int, n: Int) { System.arraycopy(cells, from, cells, to, n) }

    fun clear(a: Int, b: Int) { cells.fill(0, a, b) }

    /** Takes a picture in and returns its cell base: add the piece's number. */
    fun add(p: SixelPicture): Int {
        release()
        while (slots.none { it == null } || held() + p.pixels.size > MAX_PIXELS) drop(slots.indices.filter { slots[it] != null }.minBy { age[it] })
        val s = slots.indexOfFirst { it == null }
        slots[s] = p
        age[s] = next++
        return (s + 1) shl TILE_BITS
    }

    private fun held(): Int = slots.sumOf { it?.pixels?.size ?: 0 }

    private fun drop(s: Int) {
        slots[s] = null
        for (i in cells.indices) if ((cells[i] shr TILE_BITS) - 1 == s) cells[i] = 0
    }

    /** Lets go of pictures no cell shows any more. */
    private fun release() {
        val used = BooleanArray(SLOTS)
        for (c in cells) if (c != 0) used[(c shr TILE_BITS) - 1] = true
        for (s in slots.indices) if (!used[s]) slots[s] = null
    }

    /** A copy for the view, or null when no cell shows a picture. The pictures themselves never change. */
    fun snapshot(): SixelLayer? {
        if (cells.all { it == 0 }) return null
        val to = SixelLayer(0)
        to.cells = cells.clone()
        slots.copyInto(to.slots)
        return to
    }
}
