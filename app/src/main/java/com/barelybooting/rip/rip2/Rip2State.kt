package com.barelybooting.rip.rip2

/** One graphical style table entry (reference 7.1). */
internal data class Rip2Style(
    val color: Int = 15,
    val back: Int = 0,
    /** Null is a solid fill. */
    val pattern: List<Int>? = null,
    val fill: Int = 15,
    val line: Int = Rip2Pen.SOLID,
    val offDraw: Boolean = false,
    val thick: Int = 1,
    /** 0 is the bitmap font, 1 to 10 the stroke fonts, [OUTLINE] a named outline font, drawn with one of ours. */
    val font: Int = 0,
    val vertical: Boolean = false,
    val size: Int = 1,
    val align: Int = 0,
    val mode: Int = Rip2Painter.COPY,
    /** 0 takes colours from the palette; 1 to 8 is the number of bits of each part of a direct colour. */
    val rgbBits: Int = 0,
    val borders: Boolean = true,
) {
    companion object {
        const val OUTLINE = 11

        /** The same with the plain, narrow letters. */
        const val OUTLINE_PLAIN = 12

        /** The twelve patterns of RIP_FILL_STYLE (reference 2.3). */
        val PATTERNS: List<List<Int>> = listOf(
            "0000000000000000", "FFFFFFFFFFFFFFFF", "FFFF0000FFFF0000", "0102040810204080",
            "E0C183070E1C3870", "F0783C1E0F87C3E1", "A5D269B45A2D964B", "FF888888FF888888",
            "8142241818244281", "CC33CC33CC33CC33", "8000080080000800", "8800220088002200",
        ).map { it.chunked(2).map { b -> b.toInt(16) } }
    }
}

/** A drawing port. A screen port shares the screen's pixels; [x], [y] is its corner there. */
internal class Rip2Port(val surface: Rip2Surface, val x: Int, val y: Int, val w: Int, val h: Int, val offscreen: Boolean) {
    // The viewport, in pixels of the port, corners included.
    var vx0 = 0
    var vy0 = 0
    var vx1 = w - 1
    var vy1 = h - 1
    var active = true
    var protected = false

    /** Tells this port from a later one with the same number, without holding on to its pixels. */
    val key = Any()

    // Where RIP_TEXT goes on, in pixels of the viewport.
    var penX = 0
    var penY = 0

    // RIP_IMAGE_STYLE, in pixels of the viewport.
    var imageArea: IntArray? = null

    fun fullView() {
        vx0 = 0
        vy0 = 0
        vx1 = w - 1
        vy1 = h - 1
        active = true
    }
}

/** What |^ keeps for |~ (extras): the style, and the viewport and text position of the port with [key]. */
internal class Rip2Saved(val style: Rip2Style, val key: Any, val view: IntArray, val active: Boolean, val penX: Int, val penY: Int)

/** A text window in pixels of the 640x480 picture. Null in its table means the full screen. */
data class Rip2TextWindow(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val cols: Int, val rows: Int, val active: Boolean = true)

internal data class Rip2ButtonStyle(
    val w: Int = 0,
    val h: Int = 0,
    val orient: Int = 2,
    val flags: Int = 0,
    val bevel: Int = 0,
    val labelColor: Int = 15,
    val shadow: Int = 0,
    val bright: Int = 15,
    val dark: Int = 8,
    val surface: Int = 7,
    val flags2: Int = 0,
    val underline: Int = 0,
    val corner: Int = 7,
    val port: Int = 0,
)

/** A mouse field or mouse button, in pixels of the screen. */
internal class Rip2Region(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val host: String, val button: Boolean, val reset: Boolean)

/** One environment table entry (reference 7.1). */
internal data class Rip2Environment(
    val style: Int = 0,
    val button: Int = 0,
    val port: Int = 0,
    val textWindow: Int = 0,
    val palette: Int = 0,
    val worldW: Int = 640,
    val worldH: Int = 350,
    val base64: Boolean = false,
    val coordSize: Int = 2,
)
