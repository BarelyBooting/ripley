package com.barelybooting.rip.rip2

/** Colours of RIPscrip 2.0. A colour is 0xRRGGBB with 8 bits per part, already rounded to the VGA's 6 bits. */
internal object Rip2Palette {
    const val SIZE = 256

    /** 6 bits as a VGA shows them in 8: 0, 4, 8 ... 255. */
    fun wide(v: Int): Int = (v shl 2) or (v shr 4)

    private fun rgb6(r: Int, g: Int, b: Int): Int = (wide(r) shl 16) or (wide(g) shl 8) or wide(b)

    /**
     * The default Drawing Palette (reference 2.0, "Default RGB Values of Color Lookup Table"): 16 desktop colours,
     * 16 greys, then 7 reds x 8 greens x 4 blues with blue changing fastest.
     */
    fun defaults(): IntArray {
        val p = IntArray(SIZE)
        intArrayOf(0, 1, 2, 3, 4, 5, 20, 7, 56, 57, 58, 59, 60, 61, 62, 63).forEachIndexed { i, v -> p[i] = master(v) }
        intArrayOf(0, 4, 8, 13, 17, 21, 25, 29, 34, 38, 42, 46, 50, 55, 59, 63).forEachIndexed { i, v -> p[16 + i] = rgb6(v, v, v) }
        val red = intArrayOf(0, 10, 21, 31, 42, 52, 63)
        val green = intArrayOf(0, 9, 18, 27, 36, 45, 54, 63)
        val blue = intArrayOf(0, 21, 42, 63)
        for (i in 0 until 224) p[32 + i] = rgb6(red[i shr 5], green[(i shr 2) and 7], blue[i and 3])
        return p
    }

    /** One of the 64 EGA colours (bits RGBrgb: the capital bits are the weak ones). */
    fun master(v: Int): Int {
        fun part(strong: Int, weak: Int) = 21 * (((v shr strong) and 1) * 2 + ((v shr weak) and 1))
        return rgb6(part(2, 5), part(1, 4), part(0, 3))
    }

    /** A direct colour. RIPterm 2.30 reads 8 bits for each part whatever number of bits was announced. */
    fun direct(value: Int): Int = rgb6((value shr 18) and 63, (value shr 10) and 63, (value shr 2) and 63)

    /** Extras: the nearest entries to 256 steps from entry [a] to entry [b], mixed with 8 bits per part. */
    fun steps(palette: IntArray, a: Int, b: Int): IntArray {
        fun part(shift: Int, k: Int): Int {
            val from = (palette[a] shr shift) and 255
            val to = (palette[b] shr shift) and 255
            return ((from * (255 - k) + to * k + 127) / 255) shl shift
        }
        return IntArray(256) { nearest(palette, part(16, it) or part(8, it) or part(0, it)) }
    }

    /** The nearest entry, as RIPterm 2.30 picks it: the first exact one, else the last of the closest. */
    fun nearest(palette: IntArray, rgb: Int): Int {
        var best = 0
        var bestD = Int.MAX_VALUE
        for (i in palette.indices) {
            val c = palette[i]
            val r = ((c shr 18) and 63) - ((rgb shr 18) and 63)
            val g = ((c shr 10) and 63) - ((rgb shr 10) and 63)
            val b = ((c shr 2) and 63) - ((rgb shr 2) and 63)
            val d = r * r + g * g + b * b
            if (d <= bestD) {
                bestD = d
                best = i
                if (d == 0) break
            }
        }
        return best
    }
}
