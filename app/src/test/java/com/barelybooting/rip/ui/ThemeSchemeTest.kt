package com.barelybooting.rip.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.barelybooting.rip.ui.theme.RipleyPalette
import com.barelybooting.rip.ui.theme.ripleyScheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.pow

/**
 * 0.9.0 theme: RIPley's own charcoal and teal schemes (no wallpaper colour), light and dark, with WCAG AA contrast.
 * Superseded rc7 tests (dynamic colour from API 31, Material baseline fallback) were removed with that behavior.
 */
class ThemeSchemeTest {

    private fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Text-on-background pairs the app draws. Each must reach 4.5:1 (WCAG 2.1 AA, normal text). */
    private fun textPairs(s: ColorScheme): Map<String, Pair<Color, Color>> = mapOf(
        "onBackground/background" to (s.onBackground to s.background),
        "onSurface/surface" to (s.onSurface to s.surface),
        "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
        "onSurfaceVariant/surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
        "onPrimary/primary" to (s.onPrimary to s.primary),
        "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
        "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
        "onTertiary/tertiary" to (s.onTertiary to s.tertiary),
        "onError/error" to (s.onError to s.error),
        "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
        "primary/background" to (s.primary to s.background),
        "primary/surfaceContainerHigh" to (s.primary to s.surfaceContainerHigh),
        "error/background" to (s.error to s.background),
        "error/surfaceContainerHigh" to (s.error to s.surfaceContainerHigh),
        "onSurface/surfaceContainerHighest" to (s.onSurface to s.surfaceContainerHighest),
        "inverseOnSurface/inverseSurface" to (s.inverseOnSurface to s.inverseSurface),
    )

    @Test
    fun everyTextPair_meetsAA_inLightAndDark() {
        for (dark in listOf(true, false)) {
            textPairs(ripleyScheme(dark)).forEach { (name, p) ->
                val r = contrast(p.first, p.second)
                assertTrue(r >= 4.5, "${if (dark) "dark" else "light"} $name is $r:1, below 4.5:1")
            }
            // Outlines (button borders, text field frames) are UI components: 3:1.
            val s = ripleyScheme(dark)
            assertTrue(contrast(s.outline, s.background) >= 3.0, "outline contrast ${contrast(s.outline, s.background)}")
        }
    }

    /** Control for the check above: Material's own baseline light primary on our dark background fails it. */
    @Test
    fun contrastCheck_failsAKnownBadPair() {
        assertFalse(contrast(Color(0xFF6750A4), RipleyPalette.DeepCharcoal) >= 4.5)
    }

    @Test
    fun schemes_areRipleysOwn_notTheMaterialBaseline_andFollowDarkMode() {
        val dark = ripleyScheme(true)
        val light = ripleyScheme(false)
        assertEquals(RipleyPalette.DeepCharcoal, dark.background)
        assertEquals(RipleyPalette.PhosphorTeal, dark.primary)
        assertNotEquals(darkColorScheme().primary, dark.primary)
        assertNotEquals(lightColorScheme().primary, light.primary)
        assertNotEquals(dark.background, light.background)
        assertTrue(luminance(light.background) > luminance(dark.background))
    }
}
