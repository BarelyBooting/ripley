package com.barelybooting.rip.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.TerminalFont
import com.barelybooting.rip.protocol.Ansi
import java.io.IOException

/** The app-wide choices, for code that draws. The defaults until they are read, and in tests that set none. */
val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

/**
 * The 8x16 PC-style bitmap font behind "Classic PC font": Dominus, 256 CP437 glyphs, the same unmodified file the RIP
 * renderer is built from (third_party/dominus, SIL Open Font License 1.1, licence text in the app). Plain Kotlin, so
 * the JVM tests check that every CP437 character has its glyph (ClassicFontTest).
 */
class PcGlyphs(private val data: ByteArray) {
    init {
        require(data.size == COUNT * H) { "font file is ${data.size} bytes" }
    }

    /** True when pixel [x], [y] of glyph [index] is set. Row 0 is the top, column 0 the left. */
    fun pixel(index: Int, x: Int, y: Int): Boolean = data[index * H + y].toInt() shr (W - 1 - x) and 1 == 1

    companion object {
        const val W = 8
        const val H = 16
        const val COUNT = 256
        const val ASSET = "fonts/d16cp437.fnt"

        /**
         * What the PC showed for bytes 1 to 31 and 127. The CP437 grid never prints those bytes, but a UTF-8 board can
         * send the same pictures as Unicode.
         */
        private const val LOW = "\u263A\u263B\u2665\u2666\u2663\u2660\u2022\u25D8\u25CB\u25D9\u2642\u2640\u266A\u266B\u263C" +
            "\u25BA\u25C4\u2195\u203C\u00B6\u00A7\u25AC\u21A8\u2191\u2193\u2192\u2190\u221F\u2194\u25B2\u25BC"

        private val INDEX: Map<Char, Int> = HashMap<Char, Int>().apply {
            LOW.forEachIndexed { i, c -> put(c, i + 1) }
            put('\u2302', 127)
            for (b in 32..255) if (b != 127) put(Ansi.CP[b], b)
        }

        /** The glyph for [c], or -1 when CP437 has none and the phone's font draws it. */
        fun index(c: Char): Int = INDEX[c] ?: -1
    }
}

/** The glyphs as one tintable picture. Kept three times enlarged, so edges stay sharp at any cell size. */
class ClassicFont(glyphs: PcGlyphs) {
    private val atlas = Bitmap.createBitmap(COLUMNS * CELL_W, PcGlyphs.COUNT / COLUMNS * CELL_H, Bitmap.Config.ALPHA_8)
    private val from = Rect()
    private val to = RectF()

    init {
        val canvas = Canvas(atlas)
        val ink = Paint().apply { isAntiAlias = false }
        for (g in 0 until PcGlyphs.COUNT) for (y in 0 until PcGlyphs.H) for (x in 0 until PcGlyphs.W) {
            if (!glyphs.pixel(g, x, y)) continue
            val px = (g % COLUMNS * CELL_W + x * ENLARGED).toFloat()
            val py = (g / COLUMNS * CELL_H + y * ENLARGED).toFloat()
            canvas.drawRect(px, py, px + ENLARGED, py + ENLARGED, ink)
        }
    }

    /** Draws [c] over the whole cell in the paint's colour. False when this font does not have it. */
    fun draw(canvas: Canvas, c: Char, x: Float, y: Float, w: Float, h: Float, paint: Paint): Boolean {
        val g = PcGlyphs.index(c)
        if (g < 0) return false
        val sx = g % COLUMNS * CELL_W
        val sy = g / COLUMNS * CELL_H
        from.set(sx, sy, sx + CELL_W, sy + CELL_H)
        to.set(x, y, x + w, y + h)
        canvas.drawBitmap(atlas, from, to, paint)
        return true
    }

    companion object {
        private const val COLUMNS = 16
        private const val ENLARGED = 3
        private const val CELL_W = PcGlyphs.W * ENLARGED
        private const val CELL_H = PcGlyphs.H * ENLARGED

        /** Null when the file is missing or damaged; the terminal then uses the phone's font. */
        fun load(context: Context): ClassicFont? = try {
            ClassicFont(PcGlyphs(context.assets.open(PcGlyphs.ASSET).use { it.readBytes() }))
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/**
 * The terminal's paint, with the bitmap font when the user chose it. [lines] is the same font for the box-drawing and
 * shade characters alone: they have to reach the cell's edges to join, and a phone's font does not promise that.
 */
class TerminalPaint(val classic: ClassicFont?, val lines: ClassicFont? = classic) : Paint()

@Composable
fun rememberTerminalPaint(): Paint {
    val context = LocalContext.current.applicationContext
    val font = LocalAppSettings.current.font
    return remember(font) {
        val pc = ClassicFont.load(context)
        TerminalPaint(if (font == TerminalFont.CLASSIC) pc else null, pc).apply {
            typeface = Typeface.MONOSPACE
            isAntiAlias = false
            isFilterBitmap = true
        }
    }
}

/** One character of the grid, in the cell at [x], [y]. The classic font fills the cell; the phone's font sits on its baseline. */
fun drawTerminalChar(canvas: Canvas, chars: CharArray, i: Int, x: Float, y: Float, w: Float, h: Float, paint: Paint) {
    val terminal = paint as? TerminalPaint
    val font = terminal?.classic ?: terminal?.lines?.takeIf { chars[i] in '\u2500'..'\u2593' }
    if (font?.draw(canvas, chars[i], x, y, w, h, paint) == true) return
    canvas.drawText(chars, i, 1, x, y + h * 0.78f, paint)
}
