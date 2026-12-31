package cx.miruro.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** The Slate design palette. Every surface reads these instead of raw hex values. */
@Immutable
data class SlateColors(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentText: Color,
    val primaryButtonBg: Color,
    val primaryButtonText: Color,
    val rating: Color,
    val track: Color,
    val switchTrack: Color,
    val switchThumb: Color,
    val heroScrim: Color,
    val badgeBg: Color
)

val SlateDarkColors = SlateColors(
    bg = Color(0xFF0C1218),
    surface = Color(0xFF131C24),
    surface2 = Color(0xFF1A2630),
    line = Color(0xFF24323E),
    text = Color(0xFFE9EFF3),
    text2 = Color(0xFF9CACB9),
    text3 = Color(0xFF687A88),
    accent = Color(0xFF8FB9B2),
    accentSoft = Color(0xFF1C3634),
    accentText = Color(0xFFB7D8D2),
    primaryButtonBg = Color(0xFFE7EEF1),
    primaryButtonText = Color(0xFF0C1218),
    rating = Color(0xFFD6B47C),
    track = Color(0xFF1A2630),
    switchTrack = Color(0xFF8FB9B2),
    switchThumb = Color(0xFFFFFFFF),
    heroScrim = Color(0xB30C1218),
    badgeBg = Color(0xCC0C1218)
)

val SlateLightColors = SlateColors(
    bg = Color(0xFFEEF3F5),
    surface = Color(0xFFF8FBFC),
    surface2 = Color(0xFFE3EBEF),
    line = Color(0xFFD3DDE3),
    text = Color(0xFF0F1B22),
    text2 = Color(0xFF4E606C),
    text3 = Color(0xFF5F7280),
    accent = Color(0xFF1E6E66),
    accentSoft = Color(0xFFD2E7E3),
    accentText = Color(0xFF15544E),
    primaryButtonBg = Color(0xFF103B3F),
    primaryButtonText = Color(0xFFF2F9F8),
    rating = Color(0xFF8A6420),
    track = Color(0xFFE3EBEF),
    switchTrack = Color(0xFF1E6E66),
    switchThumb = Color(0xFFFFFFFF),
    heroScrim = Color(0xB30C1218),
    badgeBg = Color(0xCC0C1218)
)

val LocalSlateColors = staticCompositionLocalOf { SlateDarkColors }

/** True while the dark Slate palette is active; some geometry differs between themes. */
val LocalSlateDark = staticCompositionLocalOf { true }

/** Shorthand for reading the active Slate tokens from a composable. */
object SlateTheme {
    val colors: SlateColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSlateColors.current

    val isDark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalSlateDark.current
}

/** Player chrome is always dark, independent of the app theme. */
object PlayerColors {
    val Bg = Color(0xFF050507)
    val Accent = Color(0xFF8FB9B2)
    val White = Color(0xFFFFFFFF)
    val White90 = Color(0xE6FFFFFF)
    val White80 = Color(0xCCFFFFFF)
    val White70 = Color(0xB3FFFFFF)
    val White55 = Color(0x8CFFFFFF)
    val White40 = Color(0x66FFFFFF)
    val White32 = Color(0x52FFFFFF)
    val White20 = Color(0x33FFFFFF)
    val White18 = Color(0x2EFFFFFF)
    val ScrimTop: Brush = Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))
    val ScrimBottom: Brush = Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)))
}
