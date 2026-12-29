package com.barelybooting.rip.ui

import kotlin.math.min

/**
 * Where the RIP picture sits in the terminal view and how a touch maps back to a picture pixel.
 *
 * Pure functions on floats and ints so a JVM test can drive them without Android or Compose
 * (see RipGeometryTest and docs/RENDER-FIDELITY-STATUS.md, "Touch to RIP transform").
 *
 * A RIPscrip 1.54 picture is always the 640x400 RIPlib frame (a 2.0 picture is 640x480 and passes its height). It is drawn stretched into a 640x480 (4:3) box, so a
 * picture pixel is 1.0 wide and 1.2 tall on screen, and the box is anchored at the top of the view and
 * centred horizontally. RIPlib scales a 350-line RIPscrip y by 8/7 into the 400-line frame and stores its
 * mouse regions in frame pixels, so a tap in frame pixels is what rip_mouse_event_state wants; nothing
 * here converts back to 350-line file coordinates.
 */
internal object RipGeometry {
    const val FRAME_W = 640
    const val FRAME_H = 400

    /** Box the picture is drawn into, in view pixels. [width] and [height] follow from the edges. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        /** Same rule as androidx.compose.ui.geometry.Rect.contains: left and top inclusive, right and bottom exclusive. */
        fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
    }

    /** The view is tall enough that the ANSI text is shown below the picture (portrait, not forced to graphics only). */
    fun isSplit(viewW: Float, viewH: Float, manualGraphics: Boolean): Boolean =
        viewH > viewW * 0.85f && !manualGraphics

    fun box(viewW: Float, viewH: Float, split: Boolean): Box {
        val available = if (split) viewH * 0.68f else viewH
        val scale = min(viewW / FRAME_W, available / 480f)
        val ww = FRAME_W * scale
        val hh = 480 * scale
        return Box((viewW - ww) / 2, 0f, (viewW + ww) / 2, hh)
    }

    /**
     * A touch at ([x], [y]) in view pixels as a frame pixel (0..639, 0..399), or null when it falls outside the
     * picture box or the view has no area. Truncation toward zero, as the Kotlin code always did. The result is
     * clamped to the last pixel: with float rounding (x - left) * 640 / width can reach 640.0 for a touch just
     * inside the right edge, and NativeRip.tap drops a coordinate outside the frame without a sound.
     */
    fun viewToFrame(x: Float, y: Float, viewW: Float, viewH: Float, manualGraphics: Boolean): Pair<Int, Int>? =
        viewToFrameIn(x, y, viewW, viewH, isSplit(viewW, viewH, manualGraphics))

    /** As [viewToFrame], for a box already decided by [ScreenLayout.pictureSplit]: the same rule draws and maps. */
    fun viewToFrameIn(
        x: Float, y: Float, viewW: Float, viewH: Float, split: Boolean,
        /** Lines of the picture that is shown. */
        frameH: Int = FRAME_H,
    ): Pair<Int, Int>? {
        if (viewW <= 0f || viewH <= 0f) return null
        val b = box(viewW, viewH, split)
        if (b.width <= 0f || b.height <= 0f || !b.contains(x, y)) return null
        val fx = ((x - b.left) * FRAME_W / b.width).toInt().coerceIn(0, FRAME_W - 1)
        val fy = ((y - b.top) * frameH / b.height).toInt().coerceIn(0, frameH - 1)
        return fx to fy
    }
}

/** What the terminal view shows. */
internal enum class ScreenMode {
    /** The text grid fills the view: no RIP yet, the picture is blank, or the user chose text. */
    TEXT,

    /** The RIP picture fills the view; text, if any, is drawn inside the RIP text window on the picture. */
    PICTURE,

    /** The RIP picture with the whole text grid below it (full-screen RIP text window, portrait). */
    SPLIT,
}

/**
 * One RIP screen as RIPscrip 1.54 composes it: the text window sits on the graphics screen. Pure; ScreenLayoutTest.
 */
internal object ScreenLayout {
    fun mode(
        rip: Boolean,
        hasBitmap: Boolean,
        ripScene: Boolean,
        hasTextWindow: Boolean,
        forceText: Boolean,
        manualGraphics: Boolean,
    ): ScreenMode = when {
        forceText || !rip || !hasBitmap -> ScreenMode.TEXT
        // A blank picture (before the first drawing, after RIP_RESET_WINDOWS) is a text screen, also when the user
        // chose the RIP view: that choice lasts the whole call, and the board's next plain text would be invisible.
        !ripScene -> ScreenMode.TEXT
        hasTextWindow || manualGraphics -> ScreenMode.PICTURE
        else -> ScreenMode.SPLIT
    }

    /** Width over height of the slot the view wants: 4:3 for one screen, twice as tall for picture plus text. */
    fun slotAspect(mode: ScreenMode, cols: Int = 80, rows: Int = 25): Float = when (mode) {
        ScreenMode.TEXT -> Viewport.gridAspect(cols, rows)
        ScreenMode.PICTURE -> Viewport.SCREEN_ASPECT
        ScreenMode.SPLIT -> Viewport.SCREEN_ASPECT / 2f
    }

    /** Whether the picture box leaves room for text below it in a view of this size. */
    fun pictureSplit(mode: ScreenMode, viewW: Float, viewH: Float): Boolean =
        mode == ScreenMode.SPLIT && RipGeometry.isSplit(viewW, viewH, false)
}
