package com.barelybooting.rip.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.Cells
import com.barelybooting.rip.protocol.SixelLayer
import com.barelybooting.rip.protocol.SixelPicture
import com.barelybooting.rip.session.TerminalFrame
import java.util.WeakHashMap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where cell [n]'s edge falls, in whole pixels. A cell is rarely a whole number of pixels, so its neighbours must agree
 * on the edge they share: rounding the edge, not the size, leaves no gap and no overlap.
 */
fun cellEdge(origin: Float, n: Int, size: Float): Float = (origin + n * size).roundToInt().toFloat()

/**
 * Rows [firstRow] .. [firstRow]+[rowCount]-1 and the first [colCount] columns of the grid, in cells of [cw] x [ch].
 * Rectangles are drawn without soft edges: when the view is zoomed, two soft edges on one pixel let the black behind
 * show as a thin line.
 */
fun paintGrid(
    canvas: Canvas,
    f: TerminalFrame,
    x0: Float,
    top: Float,
    cw: Float,
    ch: Float,
    firstRow: Int,
    rowCount: Int,
    colCount: Int,
    paint: Paint,
) {
    if (cw <= 0f || ch <= 0f) return
    val fill = Paint().apply { isAntiAlias = false }
    paint.textSize = ch * 0.8f
    paint.textScaleX = 1f
    val advance = paint.measureText("M")
    // Taller cells than the font's own shape: narrow the glyphs to the cell instead of letting them overlap.
    val narrow = if (advance > 0f) min(1.4f, cw * 0.98f / advance) else 1f
    // Double-width characters come from other fonts, about as wide as they are high; emoji a little wider.
    val wideAdvance by lazy(LazyThreadSafetyMode.NONE) {
        paint.textScaleX = 1f
        maxOf(paint.measureText("\u6f22"), paint.measureText("\ud83d\ude00"))
    }
    val cols = colCount.coerceAtMost(f.cols)
    for (r in 0 until rowCount) {
        val y = firstRow + r
        if (y !in 0 until f.rows) continue
        val y0 = cellEdge(top, r, ch)
        val y1 = cellEdge(top, r + 1, ch)
        // Backgrounds first, one rectangle per stretch of colour: a larger grid has over 6,000 cells, and a
        // double-width character must not be covered by the background of its second cell.
        var x = 0
        while (x < cols) {
            val from = x
            val colour = f.bg[y * f.cols + x]
            while (x < cols && f.bg[y * f.cols + x] == colour) x++
            fill.color = Ansi.argb(colour)
            canvas.drawRect(cellEdge(x0, from, cw), y0, cellEdge(x0, x, cw), y1, fill)
        }
        f.pictures?.let { paintPictures(canvas, it, y * f.cols, cols, x0, y0, y1, cw, ch) }
        for (c in 0 until cols) {
            val i = y * f.cols + c
            if (f.chars[i] == ' ' && f.ext?.get(i) == null || f.chars[i] == Cells.TAIL) continue
            val left = cellEdge(x0, c, cw)
            val right = cellEdge(x0, c + 1, cw)
            val text = f.ext?.get(i)
            if (text == null) {
                fill.color = Ansi.argb(f.fg[i])
                if (drawBlock(canvas, f.chars[i], left, y0, right, y1, fill)) continue
            }
            val wide = c + 1 < f.cols && f.chars[i + 1] == Cells.TAIL
            paint.textScaleX = if (wide && wideAdvance > 0f) min(1.4f, 2 * cw * 0.98f / wideAdvance) else narrow
            paint.color = Ansi.argb(f.fg[i])
            if (text != null) {
                canvas.drawText(text, left, y0 + ch * 0.78f, paint)
            } else {
                drawTerminalChar(canvas, f.chars, i, left, y0, right - left, y1 - y0, paint)
            }
        }
    }
}

/** Bitmaps made from Sixel pictures. A picture never changes, and its bitmap goes when nothing holds the picture. */
private val sixelBitmaps = WeakHashMap<SixelPicture, Bitmap>()

/** The pieces of pictures in one row, each stretch of neighbours drawn as one. */
private fun paintPictures(canvas: Canvas, l: SixelLayer, rowStart: Int, cols: Int, x0: Float, y0: Float, y1: Float, cw: Float, ch: Float) {
    var c = 0
    while (c < cols) {
        val first = l.cells[rowStart + c]
        val p = l.picture(first)
        if (p == null) { c++; continue }
        val from = c
        val col = l.tile(first) % p.cols
        while (c < cols && col + c - from < p.cols && l.cells[rowStart + c] == first + c - from) c++
        val w = SixelPicture.CELL_W
        val h = SixelPicture.CELL_H
        val top = l.tile(first) / p.cols * h
        val src = Rect(col * w, top, minOf((col + c - from) * w, p.width), minOf(top + h, p.height))
        // The last piece of a picture can be part of a cell.
        val right = if (src.width() == (c - from) * w) cellEdge(x0, c, cw) else cellEdge(x0, from, cw) + src.width() * cw / w
        val bottom = if (src.height() == h) y1 else y0 + src.height() * ch / h
        val bitmap = sixelBitmaps.getOrPut(p) { Bitmap.createBitmap(p.pixels, p.width, p.height, Bitmap.Config.ARGB_8888) }
        canvas.drawBitmap(bitmap, src, RectF(cellEdge(x0, from, cw), y0, right, bottom), null)
    }
}

/**
 * The solid block characters, U+2580 to U+2590, as rectangles that meet the cell's edges exactly. A font's own
 * blocks stop short of the cell or run past it. False for any other character.
 */
private fun drawBlock(canvas: Canvas, char: Char, x0: Float, y0: Float, x1: Float, y1: Float, fill: Paint): Boolean {
    if (char !in '\u2580'..'\u2590') return false
    var l = x0
    var t = y0
    var r = x1
    var b = y1
    when (char) {
        '\u2580' -> b = cellEdge(y0, 1, (y1 - y0) / 2)
        '\u2590' -> l = cellEdge(x0, 1, (x1 - x0) / 2)
        in '\u2581'..'\u2588' -> t = cellEdge(y0, '\u2588' - char, (y1 - y0) / 8)
        else -> r = cellEdge(x0, '\u2590' - char, (x1 - x0) / 8)
    }
    canvas.drawRect(l, t, r, b, fill)
    return true
}
