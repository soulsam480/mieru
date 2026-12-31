package cx.miruro.app.ui.player

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.PlayerColors
import cx.miruro.app.ui.SlateDarkColors

/** Dark cinema tokens shared by the flat player chrome, overlays and sheets. */
internal object PlayerTokens {
    val Accent = PlayerColors.Accent
    val SkipAccent = Color(0xFFE68C5D)
    val Danger = Color(0xFFFF6B6B)
    val PanelSurface = SlateDarkColors.surface.copy(alpha = 0.92f)
    val ScrimChip = Color.Black.copy(alpha = 0.62f)
    val IconPrimary = PlayerColors.White
    val IconSecondary = PlayerColors.White70
    val Disabled = PlayerColors.White40
    val SeekTrack = PlayerColors.White18
    val SeekBuffered = PlayerColors.White32
    val SeekMarker = PlayerColors.White40
    val SeekKnob = PlayerColors.White
    val PillShape = RoundedCornerShape(50)
    val PanelShape = RoundedCornerShape(12.dp)
    val ChipShape = RoundedCornerShape(8.dp)
    val ScrimTop = PlayerColors.ScrimTop
    val ScrimBottom = PlayerColors.ScrimBottom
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
