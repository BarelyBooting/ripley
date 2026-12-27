package com.barelybooting.rip.ui

import kotlin.math.max
import kotlin.math.min

/**
 * Pinch-to-zoom and pan of the terminal picture, and the text cell size. Pure functions so the JVM tests can drive
 * them (ViewportTest). The picture is drawn scaled by [Zoom.scale] about the view's top-left corner and then moved
 * by ([Zoom.dx], [Zoom.dy]); the offsets are always clamped so the picture covers the view (no blank margin
 * appears while zoomed).
 */
data class Zoom(val scale: Float = 1f, val dx: Float = 0f, val dy: Float = 0f) {
    val zoomed: Boolean get() = scale > 1.01f
}

internal object Viewport {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 4f

    /**
     * Text cell height may grow up to this multiple of the cell width. 2.4 is the shape of an EGA 8x14 cell on a
     * 4:3 monitor (14 lines of a 350-line screen, 8 of 640 columns), so 80x25 then fills a 4:3 box, like the
     * original screen and like the RIP picture. The old fixed 1.6 left the text half the height of the picture.
     */
    const val MAX_CELL_ASPECT = 2.4f
    const val MIN_CELL_ASPECT = 1.6f

    /** Terminal width:height that fits 80x25 at [MAX_CELL_ASPECT], and the RIP picture (both 4:3). */
    const val SCREEN_ASPECT = 80f / (25f * MAX_CELL_ASPECT)

    /** Cell height over width that a larger grid is given room for. The font's own shape is close to this. */
    private const val GRID_CELL_ASPECT = 2f

    /**
     * Width over height of the slot for a text grid: 4:3 as on a monitor, and taller for 80x50, whose cells would
     * otherwise be too flat to use the full width. A 132x25 grid keeps the 4:3 slot, so there is room to zoom in.
     */
    fun gridAspect(cols: Int, rows: Int): Float = min(SCREEN_ASPECT, cols / (rows * GRID_CELL_ASPECT))

    /** Width and height of one text cell for a cols x rows grid in w x h. */
    fun cell(w: Float, h: Float, cols: Int = 80, rows: Int = 25): Pair<Float, Float> {
        if (w <= 0f || h <= 0f) return 0f to 0f
        var cw = w / cols
        var ch = min(h / rows, cw * MAX_CELL_ASPECT)
        if (ch < cw * MIN_CELL_ASPECT) {
            // Too short for the width: keep the minimum shape and narrow the grid instead.
            ch = h / rows
            cw = ch / MIN_CELL_ASPECT
        }
        return cw to ch
    }

    fun clamp(z: Zoom, viewW: Float, viewH: Float): Zoom {
        val s = z.scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val minX = viewW - viewW * s
        val minY = viewH - viewH * s
        return Zoom(s, z.dx.coerceIn(min(minX, 0f), 0f), z.dy.coerceIn(min(minY, 0f), 0f))
    }

    /** One pinch/pan step: zoom by [factor] about the focal point (fx, fy), then pan by (px, py). */
    fun transform(z: Zoom, fx: Float, fy: Float, factor: Float, px: Float, py: Float, viewW: Float, viewH: Float): Zoom {
        val s = (z.scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        val k = s / z.scale
        // Keep the content point under the focal point where it was: fx = dx' + (fx - dx) * k.
        val dx = fx - (fx - z.dx) * k + px
        val dy = fy - (fy - z.dy) * k + py
        return clamp(Zoom(s, dx, dy), viewW, viewH)
    }

    /** A touch in view pixels as the unzoomed picture position it lands on. */
    fun toContent(z: Zoom, x: Float, y: Float): Pair<Float, Float> = (x - z.dx) / z.scale to (y - z.dy) / z.scale

    /**
     * Pans vertically, if needed, so the unzoomed band [top, bottom) (the cursor line) is inside the view. Used when
     * zoomed: the keyboard or new output must not leave the line being typed on out of sight. The same sideways for
     * [left, right), the cursor's cell: a zoomed 132-column line is several views wide. An empty band pans nothing.
     */
    fun follow(z: Zoom, top: Float, bottom: Float, viewW: Float, viewH: Float, left: Float = 0f, right: Float = 0f): Zoom {
        if (!z.zoomed) return z
        val t = top * z.scale + z.dy
        val b = bottom * z.scale + z.dy
        val dy = when {
            b > viewH -> z.dy - (b - viewH)
            t < 0f -> z.dy - t
            else -> z.dy
        }
        val l = left * z.scale + z.dx
        val r = right * z.scale + z.dx
        val dx = when {
            right <= left -> z.dx
            r > viewW -> z.dx - (r - viewW)
            l < 0f -> z.dx - l
            else -> z.dx
        }
        return if (dx == z.dx && dy == z.dy) z else clamp(z.copy(dx = dx, dy = dy), viewW, viewH)
    }

    /** Clamp after the view changed size (rotation, keyboard). */
    fun resized(z: Zoom, viewW: Float, viewH: Float): Zoom = clamp(z, max(viewW, 0f), max(viewH, 0f))
}
