package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Touch to picture transform (RipGeometry). Every expected number below is worked by hand from the rule in
 * RipGeometry's header (640x400 frame drawn in a 4:3 box, top anchored, centred horizontally), not read back
 * from the function. Test plan and the derivation: docs/RENDER-FIDELITY-STATUS.md, "Touch to RIP transform".
 * Written 2026-12-06 on the render-fidelity branch; not yet run (Gradle is run by the owner).
 */
class RipGeometryTest {

    private fun map(x: Float, y: Float, w: Float, h: Float, manual: Boolean = false) =
        RipGeometry.viewToFrame(x, y, w, h, manual)

    // ---- portrait phone, 1080 x 1600 area: split layout, scale 1.6875, box 0,0..1080,810 ----
    @Test
    fun portraitCornersCentreAndLastPixel() {
        assertEquals(0 to 0, map(0f, 0f, 1080f, 1600f))
        assertEquals(320 to 200, map(540f, 405f, 1080f, 1600f))
        assertEquals(639 to 399, map(1079.9f, 809.9f, 1080f, 1600f))
    }

    @Test
    fun portraitBelowThePictureIsNotATap() {
        // y = 810 is the exclusive bottom edge: the ANSI strip below the picture must not reach the RIP engine.
        assertNull(map(540f, 810f, 1080f, 1600f))
        assertNull(map(540f, 900f, 1080f, 1600f))
        assertNull(map(-0.5f, 100f, 1080f, 1600f))
        assertNull(map(1080f, 100f, 1080f, 1600f))
    }

    @Test
    fun portraitPixelIsOnePointFiveSixTwoFiveWideAndTwoPointZeroTwoFiveTall() {
        // 1080/640 = 1.6875 view px per frame px in x; 810/400 = 2.025 in y.
        assertEquals(0 to 0, map(1.6f, 2.0f, 1080f, 1600f))
        assertEquals(1 to 0, map(1.7f, 2.0f, 1080f, 1600f))
        assertEquals(0 to 1, map(1.6f, 2.1f, 1080f, 1600f))
    }

    // ---- landscape phone, 2400 x 900 area: no split, scale 1.875, box 600,0..1800,900 ----
    @Test
    fun landscapeIsPillarboxedAndTheLeftMarginIsNotAPicturePixel() {
        assertEquals(0 to 0, map(600f, 0f, 2400f, 900f))
        assertEquals(320 to 200, map(1200f, 450f, 2400f, 900f))
        assertEquals(639 to 399, map(1799.9f, 899.9f, 2400f, 900f))
        assertNull(map(599f, 10f, 2400f, 900f))
        assertNull(map(1800f, 10f, 2400f, 900f))
    }

    @Test
    fun manualGraphicsDisablesTheSplitInPortrait() {
        // Same view, same box in this size (width-limited), but split is off, so isSplit is the thing that changes.
        assertTrue(RipGeometry.isSplit(1080f, 1600f, false))
        assertFalse(RipGeometry.isSplit(1080f, 1600f, true))
        // A narrow tall view where the available height decides: 600 x 2000. Split: available 1360, scale
        // min(0.9375, 2.8333) = 0.9375. Manual: available 2000, scale 0.9375 (width limited both ways).
        assertEquals(RipGeometry.box(600f, 2000f, true), RipGeometry.box(600f, 2000f, false))
        // A short wide view in manual mode is height limited: 1000 x 1000 manual, scale min(1.5625, 2.0833) = 1.5625.
        val manualBox = RipGeometry.box(1000f, 1000f, false)
        assertEquals(1000f, manualBox.width, 0.01f)
        // The same view split: scale min(1.5625, 680/480 = 1.41667) = 1.41667, box 906.67 wide, left 46.67.
        val splitBox = RipGeometry.box(1000f, 1000f, true)
        assertEquals(906.67f, splitBox.width, 0.01f)
        assertEquals(46.67f, splitBox.left, 0.01f)
    }

    @Test
    fun splitThresholdIsStrict() {
        assertFalse(RipGeometry.isSplit(1000f, 850f, false))   // 850 == 0.85 * 1000, not greater
        assertTrue(RipGeometry.isSplit(1000f, 851f, false))
    }

    // ---- invariants over many view sizes (phones, tablets, foldables, rotated) ----
    private val views = listOf(
        360f to 640f, 411f to 731f, 1080f to 1600f, 1080f to 2340f, 2400f to 900f, 2340f to 1080f,
        800f to 1280f, 1280f to 800f, 2560f to 1600f, 1000f to 1000f, 600f to 2000f, 123f to 77f,
    )

    @Test
    fun everyFramePixelCentreMapsBackToItself() {
        for ((w, h) in views) for (manual in listOf(false, true)) {
            val b = RipGeometry.box(w, h, RipGeometry.isSplit(w, h, manual))
            for (fx in 0 until 640 step 7) for (fy in 0 until 400 step 5) {
                val x = b.left + (fx + 0.5f) * b.width / 640f
                val y = b.top + (fy + 0.5f) * b.height / 400f
                assertEquals(fx to fy, map(x, y, w, h, manual), "view ${w}x$h manual=$manual pixel $fx,$fy")
            }
        }
    }

    @Test
    fun lastFloatInsideTheBoxNeverReaches640Or400() {
        for ((w, h) in views) for (manual in listOf(false, true)) {
            val b = RipGeometry.box(w, h, RipGeometry.isSplit(w, h, manual))
            val r = map(Math.nextDown(b.right), Math.nextDown(b.bottom), w, h, manual)
            assertNotNull(r, "view ${w}x$h")
            assertTrue(r!!.first in 0..639 && r.second in 0..399, "view ${w}x$h gave $r")
        }
    }

    @Test
    fun outsideTheBoxIsAlwaysNull() {
        for ((w, h) in views) {
            val b = RipGeometry.box(w, h, RipGeometry.isSplit(w, h, false))
            assertNull(map(b.left - 0.01f, b.top + 1f, w, h), "left of box, view ${w}x$h")
            assertNull(map(b.right, b.top + 1f, w, h), "right edge is exclusive, view ${w}x$h")
            assertNull(map(b.left + 1f, b.bottom, w, h), "bottom edge is exclusive, view ${w}x$h")
            assertNull(map(b.left + 1f, -1f, w, h), "above the view, view ${w}x$h")
        }
    }

    @Test
    fun degenerateViewsGiveNoTap() {
        assertNull(map(1f, 1f, 0f, 100f))
        assertNull(map(1f, 1f, 100f, 0f))
        assertNull(map(1f, 1f, -5f, -5f))
    }

    // ---- planted failure: the test must be able to fail (the plausible bug is forgetting the letterbox offset) ----
    @Test
    fun aMappingThatIgnoresThePillarboxOffsetIsDetected() {
        val w = 2400f
        val h = 900f
        val b = RipGeometry.box(w, h, false)
        fun wrong(x: Float, y: Float) = (x * 640 / b.width).toInt() to (y * 400 / b.height).toInt()
        // Right answer for a touch in the middle of the picture, wrong answer from the planted mapping.
        assertEquals(320 to 200, map(1200f, 450f, w, h))
        assertNotEquals(320 to 200, wrong(1200f, 450f))
    }
}
