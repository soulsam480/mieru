package cx.miruro.app.ui.player

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.Accent as ThemeAccent

/** Dark cinema tokens shared by the video player chrome, overlays and sheets. */
internal object PlayerTokens {
    val Accent = ThemeAccent
    val SkipAccent = Color(0xFFE68C5D)
    val Danger = Color(0xFFFF6B6B)
    val Ink = Color(0xFF14141A)
    val GlassSurface = Color(0xFF14141A).copy(alpha = 0.62f)
    val GlassSurfaceStrong = Color(0xFF14141A).copy(alpha = 0.92f)
    val GlassBorder = Color.White.copy(alpha = 0.14f)
    val IconPrimary = Color.White
    val IconSecondary = Color.White.copy(alpha = 0.72f)
    val Disabled = Color.White.copy(alpha = 0.38f)
    val GlobalDim = Color.Black.copy(alpha = 0.18f)
    val SheetSurface = Color(0xFF16161B)
    val SheetSelected = Accent.copy(alpha = 0.16f)
    val PillShape = RoundedCornerShape(50)
    val CardShape = RoundedCornerShape(20.dp)
    val ScrimTop = Brush.verticalGradient(
        listOf(
            Color.Black.copy(alpha = 0.78f),
            Color.Black.copy(alpha = 0.28f),
            Color.Transparent
        )
    )
    val ScrimBottom = Brush.verticalGradient(
        listOf(
            Color.Transparent,
            Color.Black.copy(alpha = 0.35f),
            Color.Black.copy(alpha = 0.86f)
        )
    )
}

/** Fixed chrome measurements shared by the bars and the overlays anchored around them. */
internal object PlayerDimens {
    val TopBarHeight = 56.dp
    val TopScrimPortrait = 140.dp
    val TopScrimLandscape = 96.dp
    val BottomScrimPortrait = 190.dp
    val BottomScrimLandscape = 120.dp
    val TouchTarget = 44.dp
    val SeekTouchHeight = 48.dp
    val ChipLaneBottom = 136.dp
}

private const val COMPACT_TOP_BAR_WIDTH_DP = 400f

/** Narrow portrait screens drop the caption and let the title use two lines. */
internal fun topBarIsCompact(widthDp: Float): Boolean = widthDp < COMPACT_TOP_BAR_WIDTH_DP

/** Blur is unavailable on API 26-30, so darken the sharp artwork more to keep it a backdrop. */
internal fun backdropOverlayAlpha(blurSupported: Boolean): Float =
    if (blurSupported) 0.72f else 0.88f
