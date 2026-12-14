package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ViewportTest {
    private val eps = 0.01f

    @Test
    fun cell_fillsTheWidth_inA43Box_atTheEgaShape() {
        val w = 1080f
        val (cw, ch) = Viewport.cell(w, w / Viewport.SCREEN_ASPECT)
        assertEquals(w / 80, cw, eps)
        assertEquals(cw * Viewport.MAX_CELL_ASPECT, ch, eps)
        assertEquals(4f / 3f, Viewport.SCREEN_ASPECT, eps)
    }

    @Test
    fun cell_tallView_stopsAtTheMaxShape_shortView_narrowsTheGrid() {
        val (cw, ch) = Viewport.cell(1000f, 5000f)
        assertEquals(12.5f, cw, eps)
        assertEquals(30f, ch, eps)
        val (cw2, ch2) = Viewport.cell(1000f, 200f)
        assertEquals(8f, ch2, eps)
        assertEquals(5f, cw2, eps)
        assertEquals(0f to 0f, Viewport.cell(0f, 10f))
    }

    @Test
    fun transform_zoomsAboutTheFocalPoint_andClamps() {
        val z = Viewport.transform(Zoom(), 100f, 100f, 2f, 0f, 0f, 400f, 300f)
        assertEquals(2f, z.scale, eps)
        // The content point under the focus stays there: (100 - dx) / 2 == 100.
        assertEquals(-100f, z.dx, eps)
        assertEquals(-100f, z.dy, eps)
        assertTrue(z.zoomed)
        val capped = Viewport.transform(z, 0f, 0f, 100f, 0f, 0f, 400f, 300f)
        assertEquals(Viewport.MAX_SCALE, capped.scale, eps)
        val out = Viewport.transform(z, 0f, 0f, 0.01f, 0f, 0f, 400f, 300f)
        assertEquals(Zoom(1f, 0f, 0f), out)
        assertFalse(out.zoomed)
    }

    @Test
    fun pan_cannotUncoverTheEdges() {
        val z = Viewport.clamp(Zoom(2f, 500f, -10_000f), 400f, 300f)
        assertEquals(0f, z.dx, eps)
        assertEquals(-300f, z.dy, eps)
    }

    @Test
    fun toContent_invertsTheTransform() {
        val z = Zoom(2f, -100f, -50f)
        val (x, y) = Viewport.toContent(z, 300f, 150f)
        assertEquals(200f, x, eps)
        assertEquals(100f, y, eps)
    }

    @Test
    fun follow_pansTheCursorLineIntoView_onlyWhenZoomed() {
        val z = Zoom(2f, 0f, 0f)
        // Cursor band 250..260 unzoomed = 500..520 zoomed, below a 300 px view: pan up by 220.
        val f = Viewport.follow(z, 250f, 260f, 400f, 300f)
        assertEquals(-220f, f.dy, eps)
        assertEquals(z, Viewport.follow(z, 10f, 20f, 400f, 300f))
        assertEquals(Zoom(), Viewport.follow(Zoom(), 250f, 260f, 400f, 300f))
        assertNull(null)
    }
}
