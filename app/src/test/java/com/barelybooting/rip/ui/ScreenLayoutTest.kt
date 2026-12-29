package com.barelybooting.rip.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** RC5: which view a frame gets, and that the touch mapping uses the same box as the drawing. */
class ScreenLayoutTest {

    private fun mode(
        rip: Boolean = true,
        bitmap: Boolean = true,
        scene: Boolean = true,
        window: Boolean = false,
        forceText: Boolean = false,
        manual: Boolean = false,
    ) = ScreenLayout.mode(rip, bitmap, scene, window, forceText, manual)

    @Test
    fun blankPictureIsATextScreen() {
        // rc4 showed an empty black picture above the text after RIP_RESET_WINDOWS (owner screenshots 04-06, 08).
        assertEquals(ScreenMode.TEXT, mode(scene = false))
        assertEquals(ScreenMode.TEXT, mode(rip = false))
        assertEquals(ScreenMode.TEXT, mode(bitmap = false))
        assertEquals(ScreenMode.TEXT, mode(forceText = true))
    }

    @Test
    fun drawnPictureWithTextWindowIsOneScreen() {
        assertEquals(ScreenMode.PICTURE, mode(window = true))
        assertEquals(Viewport.SCREEN_ASPECT, ScreenLayout.slotAspect(ScreenMode.PICTURE))
    }

    @Test
    fun fullScreenTextWindowKeepsTextBelow() {
        assertEquals(ScreenMode.SPLIT, mode())
        assertEquals(Viewport.SCREEN_ASPECT / 2f, ScreenLayout.slotAspect(ScreenMode.SPLIT))
        assertEquals(ScreenMode.PICTURE, mode(manual = true), "the user's RIP choice shows the picture alone")
        assertEquals(ScreenMode.TEXT, mode(manual = true, scene = false), "but never a blank one over the board's text")
    }

    @Test
    fun tapMappingFollowsTheDrawnBox() {
        // PICTURE in a portrait slot: the box fills the width from the top; a tap at the box's centre is the frame's.
        val w = 1080f
        val h = 810f
        val split = ScreenLayout.pictureSplit(ScreenMode.PICTURE, w, h)
        assertFalse(split)
        assertEquals(320 to 200, RipGeometry.viewToFrameIn(540f, 405f, w, h, split))
        // SPLIT in a tall slot: the picture is the top 68 %; the same point is below it, in the text.
        val tall = 1620f
        assertTrue(ScreenLayout.pictureSplit(ScreenMode.SPLIT, w, tall))
        val b = RipGeometry.box(w, tall, true)
        assertNull(RipGeometry.viewToFrameIn(540f, b.bottom + 10f, w, tall, true))
        // After the keyboard shrinks the slot, the same rule recomputes the box: the bottom-right pixel stays reachable.
        val small = 500f
        val bs = RipGeometry.box(w, small, ScreenLayout.pictureSplit(ScreenMode.PICTURE, w, small))
        assertEquals(639 to 399, RipGeometry.viewToFrameIn(bs.right - 0.01f, bs.bottom - 0.01f, w, small, false))
        assertEquals(639 to 479, RipGeometry.viewToFrameIn(bs.right - 0.01f, bs.bottom - 0.01f, w, small, false, 480))
    }
}
