package com.barelybooting.rip.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * RIPley's own colours (0.9.0): charcoal and phosphor teal, with an amber accent, in Material 3 theme roles, for
 * light and dark following the system setting. Dynamic (wallpaper) colour is off for the app chrome: on the owner's
 * phone it gave the controls beige and pink tones (RC7 test, 2026-12-13).
 * Terminal pixels are never themed; they use the fixed DOS palette (protocol.Ansi.COLORS) and the RIP renderer's own.
 * Every text and background pair used is at least 4.5:1 (WCAG AA), checked by ThemeSchemeTest.
 */
@Composable
fun RipleyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = ripleyScheme(dark)
    MaterialTheme(colorScheme = scheme) {
        // Paints the window with the theme background and sets the matching text colour.
        Surface(modifier = Modifier.fillMaxSize(), color = scheme.background, contentColor = scheme.onBackground) {
            content()
        }
    }
}

/** Reference palette from the owner's dispatch of 2026-12-13, section 4. */
internal object RipleyPalette {
    val DeepCharcoal = Color(0xFF11191D)
    val SlateCharcoal = Color(0xFF202B30)
    val PhosphorTeal = Color(0xFF59D8C4)
    val SoftWhite = Color(0xFFE4ECEF)
    val VintageAmber = Color(0xFFE5AF69)
    val MutedErrorRed = Color(0xFFFFB4AB)
}

internal fun ripleyScheme(dark: Boolean): ColorScheme = if (dark) DarkScheme else LightScheme

private val DarkScheme = darkColorScheme(
    primary = RipleyPalette.PhosphorTeal,
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005046),
    onPrimaryContainer = Color(0xFFA6F4E6),
    inversePrimary = Color(0xFF006B5E),
    secondary = Color(0xFFB1CCC6),
    onSecondary = Color(0xFF1C3531),
    secondaryContainer = Color(0xFF334B47),
    onSecondaryContainer = Color(0xFFCDE8E1),
    tertiary = RipleyPalette.VintageAmber,
    onTertiary = Color(0xFF442B00),
    tertiaryContainer = Color(0xFF61410A),
    onTertiaryContainer = Color(0xFFFFDDB4),
    background = RipleyPalette.DeepCharcoal,
    onBackground = RipleyPalette.SoftWhite,
    surface = RipleyPalette.DeepCharcoal,
    onSurface = RipleyPalette.SoftWhite,
    surfaceVariant = RipleyPalette.SlateCharcoal,
    onSurfaceVariant = Color(0xFFB8C7CC),
    surfaceTint = RipleyPalette.PhosphorTeal,
    inverseSurface = RipleyPalette.SoftWhite,
    inverseOnSurface = Color(0xFF2A3438),
    error = RipleyPalette.MutedErrorRed,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8A9A9F),
    outlineVariant = Color(0xFF3F4C51),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2F3A3F),
    surfaceDim = RipleyPalette.DeepCharcoal,
    surfaceContainerLowest = Color(0xFF0C1316),
    surfaceContainerLow = Color(0xFF172125),
    surfaceContainer = Color(0xFF1A2428),
    surfaceContainerHigh = RipleyPalette.SlateCharcoal,
    surfaceContainerHighest = Color(0xFF2A363B),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF006B5E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA6F4E6),
    onPrimaryContainer = Color(0xFF00201B),
    inversePrimary = RipleyPalette.PhosphorTeal,
    secondary = Color(0xFF4A635E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE8E1),
    onSecondaryContainer = Color(0xFF06201C),
    tertiary = Color(0xFF7D5700),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDB4),
    onTertiaryContainer = Color(0xFF281800),
    background = Color(0xFFF4F8F9),
    onBackground = RipleyPalette.DeepCharcoal,
    surface = Color(0xFFF4F8F9),
    onSurface = RipleyPalette.DeepCharcoal,
    surfaceVariant = Color(0xFFDBE4E6),
    onSurfaceVariant = Color(0xFF3F4C51),
    surfaceTint = Color(0xFF006B5E),
    inverseSurface = Color(0xFF2A3438),
    inverseOnSurface = Color(0xFFEBF2F3),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF6F7A7E),
    outlineVariant = Color(0xFFBFC8CB),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF4F8F9),
    surfaceDim = Color(0xFFD5DBDC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF3F4),
    surfaceContainer = Color(0xFFE8EEEF),
    surfaceContainerHigh = Color(0xFFE2E9EA),
    surfaceContainerHighest = Color(0xFFDCE4E5),
)
