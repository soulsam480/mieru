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
            Color.Black.copy(alpha = 0.72f),
            Color.Black.copy(alpha = 0.26f),
            Color.Black.copy(alpha = 0.12f)
        )
    )
}

/** Fixed chrome measurements shared by the bars and the overlays anchored around them. */
internal object PlayerDimens {
    val TopScrimLandscape = 96.dp
    val BottomScrimLandscape = 120.dp
    val TouchTarget = 44.dp
    val ActionRowHeight = 48.dp
    val SeekTouchHeight = 48.dp
    val SeekSkipRing = 44.dp
    val SeekSkipTouchTarget = 48.dp
    val ChipLaneBottomLandscape = 130.dp
}

private const val COMPACT_TOP_BAR_WIDTH_DP = 400f
private const val COMPACT_SIX_ACTION_ROW_WIDTH_DP = 480f
private const val MAX_SHEET_HEIGHT_DP = 520f
private const val SHEET_HEIGHT_FRACTION = 0.75f

/** Narrow landscape windows compact the top bar. The action row uses [actionRowIsCompact]. */
internal fun topBarIsCompact(widthDp: Float): Boolean = widthDp < COMPACT_TOP_BAR_WIDTH_DP

/** The action row also compacts and scrolls when six actions no longer fit comfortably. */
internal fun actionRowIsCompact(widthDp: Float, showEpisodes: Boolean): Boolean =
    topBarIsCompact(widthDp) || (showEpisodes && widthDp < COMPACT_SIX_ACTION_ROW_WIDTH_DP)

/**
 * Caps sheet and picker content to a scrollable portion of a short landscape window while keeping
 * a finite bound for LazyColumn measurement.
 */
internal fun sheetMaxHeightDp(screenHeightDp: Int): Float =
    minOf(MAX_SHEET_HEIGHT_DP, screenHeightDp * SHEET_HEIGHT_FRACTION).coerceAtLeast(0f)
