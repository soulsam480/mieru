package cx.miruro.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import cx.miruro.app.data.ThemeMode
import cx.miruro.app.data.resolveDark

internal val DarkColors = darkColorScheme(
    primary = SlateDarkColors.accent,
    onPrimary = SlateDarkColors.primaryButtonText,
    primaryContainer = SlateDarkColors.accentSoft,
    onPrimaryContainer = SlateDarkColors.accentText,
    secondary = SlateDarkColors.accent,
    onSecondary = SlateDarkColors.primaryButtonText,
    secondaryContainer = SlateDarkColors.surface2,
    onSecondaryContainer = SlateDarkColors.text,
    background = SlateDarkColors.bg,
    onBackground = SlateDarkColors.text,
    surface = SlateDarkColors.surface,
    onSurface = SlateDarkColors.text,
    surfaceVariant = SlateDarkColors.surface2,
    onSurfaceVariant = SlateDarkColors.text2,
    surfaceContainerLowest = SlateDarkColors.bg,
    surfaceContainerLow = SlateDarkColors.surface,
    surfaceContainer = SlateDarkColors.surface,
    surfaceContainerHigh = SlateDarkColors.surface,
    surfaceContainerHighest = SlateDarkColors.surface2,
    outline = SlateDarkColors.line,
    outlineVariant = SlateDarkColors.line,
    error = Color(0xFFFF6B6B),
    onError = SlateDarkColors.primaryButtonText
)

internal val LightColors = lightColorScheme(
    primary = SlateLightColors.accent,
    onPrimary = SlateLightColors.primaryButtonText,
    primaryContainer = SlateLightColors.accentSoft,
    onPrimaryContainer = SlateLightColors.accentText,
    secondary = SlateLightColors.accent,
    onSecondary = SlateLightColors.primaryButtonText,
    secondaryContainer = SlateLightColors.surface2,
    onSecondaryContainer = SlateLightColors.text,
    background = SlateLightColors.bg,
    onBackground = SlateLightColors.text,
    surface = SlateLightColors.surface,
    onSurface = SlateLightColors.text,
    surfaceVariant = SlateLightColors.surface2,
    onSurfaceVariant = SlateLightColors.text2,
    surfaceContainerLowest = SlateLightColors.bg,
    surfaceContainerLow = SlateLightColors.surface,
    surfaceContainer = SlateLightColors.surface,
    surfaceContainerHigh = SlateLightColors.surface,
    surfaceContainerHighest = SlateLightColors.surface2,
    outline = SlateLightColors.line,
    outlineVariant = SlateLightColors.line,
    error = Color(0xFFBA1A1A),
    onError = SlateLightColors.primaryButtonText
)

/** Root theme driven by the saved [ThemeMode]. Live changes switch the palette app-wide. */
@Composable
fun MieruTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    SlateRootTheme(dark = mode.resolveDark(isSystemInDarkTheme()), content = content)
}

/** Legacy boolean entry point, kept source-compatible while screens migrate to Slate tokens. */
@Composable
fun MiruroTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    SlateRootTheme(dark = dark, content = content)
}

@Composable
private fun SlateRootTheme(dark: Boolean, content: @Composable () -> Unit) {
    val slate = if (dark) SlateDarkColors else SlateLightColors
    CompositionLocalProvider(
        LocalSlateColors provides slate,
        LocalSlateDark provides dark
    ) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = ManropeTypography,
            content = content
        )
    }
}
