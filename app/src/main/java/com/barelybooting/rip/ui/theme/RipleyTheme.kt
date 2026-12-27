package com.barelybooting.rip.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.barelybooting.rip.data.AppTheme

/**
 * RIPley's own colours (0.9.0): charcoal and phosphor teal, with an amber accent, in Material 3 theme roles, for
 * light and dark following the system setting. Dynamic (wallpaper) colour is off for the app chrome: on the owner's
 * phone it gave the controls beige and pink tones (RC7 test, 2026-12-13).
 * Terminal pixels are never themed; they use the fixed DOS palette (protocol.Ansi.COLORS) and the RIP renderer's own.
 * Every text and background pair used is at least 4.5:1 (WCAG AA), checked by ThemeSchemeTest.
 */
@Composable
fun RipleyTheme(theme: AppTheme = AppTheme.STANDARD, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = isDarkTheme(systemDark, theme)
    val scheme = ripleyScheme(systemDark, theme)
    // The status and navigation bar icons follow the app's own background, which a phosphor theme keeps dark.
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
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

/** The colours for the chosen theme. The phosphor themes (#10) are dark whatever the system setting is. */
internal fun ripleyScheme(dark: Boolean, theme: AppTheme = AppTheme.STANDARD): ColorScheme = when (theme) {
    AppTheme.STANDARD -> if (dark) DarkScheme else LightScheme
    AppTheme.GREEN -> GreenScheme
    AppTheme.AMBER -> AmberScheme
}

internal fun isDarkTheme(systemDark: Boolean, theme: AppTheme): Boolean = systemDark || theme != AppTheme.STANDARD

/**
 * One phosphor colour on near-black (#10). Text is a lighter step of the same hue. Errors and the Telnet warning stay
 * red: a single-colour screen must not make a warning look like everything else.
 */
private fun phosphorScheme(
    glow: Color, text: Color, dim: Color, onGlow: Color, filled: Color, line: Color, faint: Color,
    black: Color, low: Color, mid: Color, high: Color, highest: Color,
): ColorScheme = DarkScheme.copy(
    primary = glow, onPrimary = onGlow, primaryContainer = filled, onPrimaryContainer = text, inversePrimary = filled,
    secondary = dim, onSecondary = onGlow, secondaryContainer = filled, onSecondaryContainer = text,
    tertiary = glow, onTertiary = onGlow, tertiaryContainer = filled, onTertiaryContainer = text,
    background = black, onBackground = text, surface = black, onSurface = text,
    surfaceVariant = high, onSurfaceVariant = dim, surfaceTint = glow, inverseSurface = text, inverseOnSurface = low,
    outline = line, outlineVariant = faint, surfaceBright = highest, surfaceDim = black,
    surfaceContainerLowest = black, surfaceContainerLow = low, surfaceContainer = mid,
    surfaceContainerHigh = high, surfaceContainerHighest = highest,
)

private val GreenScheme by lazy {
    phosphorScheme(
        glow = Color(0xFF4DF07A), text = Color(0xFFC4F7CF), dim = Color(0xFF8FD6A0), onGlow = Color(0xFF00290D),
        filled = Color(0xFF0E4A22), line = Color(0xFF5E9E6E), faint = Color(0xFF274A31),
        black = Color(0xFF07110A), low = Color(0xFF0C1910), mid = Color(0xFF0F1E13), high = Color(0xFF142719), highest = Color(0xFF1A3020),
    )
}

private val AmberScheme by lazy {
    phosphorScheme(
        glow = Color(0xFFFFB52E), text = Color(0xFFFFE3B0), dim = Color(0xFFDDB473), onGlow = Color(0xFF332000),
        filled = Color(0xFF573A00), line = Color(0xFFA88445), faint = Color(0xFF4F3D1C),
        black = Color(0xFF130D04), low = Color(0xFF1B1408), mid = Color(0xFF20180A), high = Color(0xFF291F0E), highest = Color(0xFF332713),
    )
}

private val DarkScheme: ColorScheme = darkColorScheme(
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
