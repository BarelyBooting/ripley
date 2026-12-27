package com.barelybooting.rip.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppTheme
import com.barelybooting.rip.ui.theme.RipleyPalette
import com.barelybooting.rip.ui.theme.isDarkTheme
import com.barelybooting.rip.ui.theme.ripleyScheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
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

    /**
     * 1.0 (#10): the pairs the list above left out. Each surface the app puts text on (screen, list card, menu,
     * dialog, the tinted surface of the hidden-entry dialog, filled text field, switch track) with each text colour it uses there, the filled
     * segment of a two-way choice, and the armed Ctrl key.
     */
    private fun morePairs(s: ColorScheme): Map<String, Pair<Color, Color>> {
        val surfaces = mapOf(
            "background" to s.background, "surface" to s.surface, "card" to s.surfaceContainerLow, "menu" to s.surfaceContainer,
            "dialog" to s.surfaceContainerHigh, "tinted dialog" to s.surfaceColorAtElevation(6.dp), "track" to s.surfaceContainerHighest,
        )
        val texts = mapOf("onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "primary" to s.primary, "error" to s.error)
        return surfaces.flatMap { (on, b) -> texts.map { (t, c) -> "$t/$on" to (c to b) } }.toMap() + mapOf(
            "onSecondary/secondary" to (s.onSecondary to s.secondary),
            "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
            "inversePrimary/inverseSurface" to (s.inversePrimary to s.inverseSurface),
        )
    }

    private val phosphor = listOf(AppTheme.GREEN, AppTheme.AMBER)

    /** #10: green and amber meet AA for every pair, in a light and a dark system alike. */
    @Test
    fun phosphorThemes_meetAA_onEverySurface() {
        for (theme in phosphor) for (dark in listOf(true, false)) {
            val s = ripleyScheme(dark, theme)
            val bad = (textPairs(s) + morePairs(s)).mapValues { contrast(it.value.first, it.value.second) }.filterValues { it < 4.5 }
            assertEquals(emptyMap<String, Double>(), bad, "$theme")
            // Parts of controls that are not text: 3:1.
            for (b in listOf(s.background, s.surfaceContainerHigh, s.surfaceContainerHighest)) {
                assertTrue(contrast(s.outline, b) >= 3.0, "$theme outline ${contrast(s.outline, b)}")
            }
        }
    }

    /** Off by default, and a warning keeps a colour of its own: red, not the theme's green or amber. */
    @Test
    fun phosphorThemes_areAChoice_andKeepErrorsRed() {
        assertEquals(AppTheme.STANDARD, AppSettings().theme)
        for (dark in listOf(true, false)) assertEquals(ripleyScheme(dark).toString(), ripleyScheme(dark, AppTheme.STANDARD).toString())
        for (theme in phosphor) {
            val s = ripleyScheme(false, theme)
            assertEquals(RipleyPalette.MutedErrorRed, s.error)
            assertNotEquals(s.error, s.primary)
            assertNotEquals(ripleyScheme(true).primary, s.primary)
            assertTrue(isDarkTheme(systemDark = false, theme))
        }
        assertFalse(isDarkTheme(systemDark = false, AppTheme.STANDARD))
        assertTrue(isDarkTheme(systemDark = true, AppTheme.STANDARD))
    }

    /**
     * #10: ANSI and RIP content is never recoloured. The code that draws it names no theme colour (source scan), and
     * the scan does see one when it is there.
     */
    @Test
    fun boardContent_isDrawnWithoutThemeColours() {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null && !File(d, "app/src/main/AndroidManifest.xml").exists()) d = d.parentFile
        val src = File(d, "app/src/main/java/com/barelybooting/rip")
        fun themed(code: String) = listOf("MaterialTheme", "colorScheme", "ripleyScheme", "AppTheme").filter { it in code }
        val screen = File(src, "ui/TerminalScreen.kt").readText()
        val start = screen.indexOf("private fun TerminalArea(")
        assertTrue(start > 0, "TerminalArea not found")
        assertEquals(emptyList<String>(), themed(screen.substring(start)))
        val scrollback = File(src, "ui/ScrollbackView.kt").readText()
        val render = scrollback.substring(scrollback.indexOf("object ScrollbackRender"), scrollback.indexOf("fun ScrollbackDialog("))
        assertTrue("Ansi.COLORS" in render)
        assertEquals(emptyList<String>(), themed(render))
        for (f in listOf("protocol/Ansi.kt", "session/SessionViewModel.kt")) assertEquals(emptyList<String>(), themed(File(src, f).readText()), f)
        assertEquals(listOf("MaterialTheme", "colorScheme"), themed("color = MaterialTheme.colorScheme.primary"))
    }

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
