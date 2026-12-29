package cx.miruro.app.ui.player

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.Accent as ThemeAccent

/** Dark cinema tokens shared by the flat player chrome, overlays and sheets. */
internal object PlayerTokens {
    val Accent = ThemeAccent
    val SkipAccent = Color(0xFFE68C5D)
    val Danger = Color(0xFFFF6B6B)
    val PanelSurface = Color(0xFF0E0E11).copy(alpha = 0.86f)
    val ScrimChip = Color.Black.copy(alpha = 0.62f)
    val IconPrimary = Color.White
    val IconSecondary = Color.White.copy(alpha = 0.72f)
    val Disabled = Color.White.copy(alpha = 0.38f)
    val SeekTrack = Color(0xFFC4C4C4).copy(alpha = 0.72f)
    val SeekBuffered = Color.White.copy(alpha = 0.56f)
    val BrightnessTrack = Color(0xFF4E4A4A)
    val BrightnessFill = Color(0xFFC4C4C4)
    val SheetSurface = Color(0xFF16161B)
    val SheetSelected = Accent.copy(alpha = 0.16f)
    val PillShape = RoundedCornerShape(50)
    val PanelShape = RoundedCornerShape(12.dp)
    val ChipShape = RoundedCornerShape(8.dp)
    val ScrimTop = Brush.verticalGradient(
        listOf(
            Color.Black.copy(alpha = 0.72f),
            Color.Black.copy(alpha = 0.24f),
            Color.Transparent
        )
    )
    val ScrimBottom = Brush.verticalGradient(
        listOf(
            Color.Transparent,
            Color.Black.copy(alpha = 0.32f),
            Color.Black.copy(alpha = 0.82f)
        )
    )
    val VideoGradient = Brush.horizontalGradient(
        listOf(
            Color.Black.copy(alpha = 0.74f),
            Color.Black.copy(alpha = 0.32f),
            Color.Black.copy(alpha = 0.18f)
        )
    )
}

/** Fixed chrome measurements shared by the bars and the overlays anchored around them. */
internal object PlayerDimens {
    val TopScrimPortrait = 140.dp
    val TopScrimLandscape = 96.dp
    val BottomScrimPortrait = 190.dp
    val BottomScrimLandscape = 120.dp
    val TouchTarget = 44.dp
    val ActionRowHeight = 48.dp
    val SeekTouchHeight = 48.dp
    val ChipLaneBottom = 136.dp
    val LeftRailWidth = 56.dp
    val BrightnessRailHeight = 112.dp
}

private const val COMPACT_TOP_BAR_WIDTH_DP = 400f

/** Narrow portrait screens drop the caption and let the title use two lines. */
internal fun topBarIsCompact(widthDp: Float): Boolean = widthDp < COMPACT_TOP_BAR_WIDTH_DP

/** On API 26-30 blur is unavailable, so darken a sharp artwork backdrop more. */
internal fun backdropOverlayAlpha(blurSupported: Boolean): Float =
    if (blurSupported) 0.72f else 0.88f
