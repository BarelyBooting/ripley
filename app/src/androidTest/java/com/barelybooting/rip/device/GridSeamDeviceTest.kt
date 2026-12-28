package com.barelybooting.rip.device

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.session.TerminalFrame
import com.barelybooting.rip.ui.ClassicFont
import com.barelybooting.rip.ui.TerminalPaint
import com.barelybooting.rip.ui.paintGrid
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ANSI art has no lines between its cells. A phone's cell is rarely a whole number of pixels, and thin dark lines used
 * to show where rows and columns met (owner's phone, 1080 pixels wide, 2026-12-28).
 */
@RunWith(AndroidJUnit4::class)
class GridSeamDeviceTest {
    private val cols = 80
    private val rows = 25
    private val classic by lazy { ClassicFont.load(InstrumentationRegistry.getInstrumentation().targetContext) }

    /** Pixels inside the grid that are not the one colour every cell has. */
    private fun strays(char: Char, fg: Int, bg: Int, cw: Float, ch: Float, font: ClassicFont?, scale: Float = 1f): Int {
        val n = cols * rows
        val frame = TerminalFrame(CharArray(n) { char }, IntArray(n) { fg }, IntArray(n) { bg }, null, false)
        val w = (cols * cw * scale).toInt()
        val h = (rows * ch * scale).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.BLACK); scale(scale, scale) }
        val paint = TerminalPaint(font, classic).apply { typeface = Typeface.MONOSPACE; isAntiAlias = false; isFilterBitmap = true }
        paintGrid(canvas, frame, 0f, 0f, cw, ch, 0, rows, cols, paint)
        val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        // The outermost pixels may be half covered by the grid's own edge.
        val want = px[(h / 2) * w + w / 2]
        return (1 until h - 1).sumOf { y -> (1 until w - 1).count { x -> px[y * w + x] != want } }
    }

    private val cells = listOf(13.5f to 32.3f, 13.5f to 27f, 12.86f to 30.77f, 9.31f to 17.45f)

    @Test
    fun backgroundsMeetWithoutLines() {
        for ((cw, ch) in cells) for (z in listOf(1f, 1.37f, 2.61f)) assertEquals("$cw x $ch at $z", 0, strays(' ', 7, 1, cw, ch, null, z))
    }

    @Test
    fun fullBlocksMeetWithoutLinesInBothFonts() {
        for (font in listOf(null, classic)) for ((cw, ch) in cells) for (z in listOf(1f, 1.37f, 2.61f)) {
            assertEquals("$cw x $ch at $z classic=${font != null}", 0, strays('\u2588', 1, 0, cw, ch, font, z))
        }
    }

    /** One colour made of two half blocks, as ANSI art does it: the lower half of one row meets the upper half of the next. */
    @Test
    fun halfBlocksFillTheirHalf() {
        for ((cw, ch) in cells) for (z in listOf(1f, 1.37f, 2.61f)) for (half in "\u2580\u2584\u258C\u2590") {
            assertEquals("$half $cw x $ch at $z", 0, strays(half, 1, 1, cw, ch, null, z))
        }
    }
}
