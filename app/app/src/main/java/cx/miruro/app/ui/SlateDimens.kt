package cx.miruro.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Corner radii from the Slate spec. Values are dp across a 412dp-wide design frame. */
object SlateRadii {
    val Hairline = 1.dp
    val Dot = 2.dp
    val RadioInner = 4.dp
    val SheetThumb = 8.dp
    val ToggleKnob = 8.dp
    val RadioOuter = 9.dp
    val Segment = 9.dp
    val Badge = 9.dp
    val MiniPoster = 10.dp
    val IconTile = 10.dp
    val ActivePill = 11.dp
    val Input = 12.dp
    val SpeedChip = 12.dp
    val Segmented = 12.dp
    val EpisodeThumb = 12.dp
    val ContinueCard = 14.dp
    val PosterCard = 14.dp
    val FilterChipDark = 15.dp
    val FilterChipLight = 16.dp
    val LibraryContinue = 16.dp
    val GenresPill = 17.dp
    val SeasonChip = 17.dp
    val SettingsCard = 18.dp
    val PlayerFrame = 20.dp
    val SearchField = 21.dp
    val ShowResults = 22.dp
    val SeekRings = 22.dp
    val DetailAction = 23.dp
    val Sheet = 24.dp
}

/** Stroke widths from the Slate spec. */
object SlateStrokes {
    val Default = 1.dp
    val FocusBorder = 1.5.dp
    val RadioSelected = 2.dp
}

/** Vertical c1 to c2 gradients for the placeholder artwork, keyed by stable order. */
val SlateFallbackGradients: List<Pair<Color, Color>> = listOf(
    Color(0xFF33414F) to Color(0xFF131A21),
    Color(0xFF4A3A30) to Color(0xFF1B1410),
    Color(0xFF35463B) to Color(0xFF111A14),
    Color(0xFF443A52) to Color(0xFF191420),
    Color(0xFF4B4737) to Color(0xFF1B1911),
    Color(0xFF3C3C44) to Color(0xFF16161B),
    Color(0xFF2F4548) to Color(0xFF111B1D),
    Color(0xFF4C3B40) to Color(0xFF1C1417)
)

val SlateSheetThumbGradient: Pair<Color, Color> = Color(0xFF3C4553) to Color(0xFF191F28)

/** Picks one fallback gradient for a title so the same card keeps the same placeholder. */
fun fallbackGradientIndex(seed: String): Int {
    if (SlateFallbackGradients.isEmpty()) return 0
    var hash = 0
    for (char in seed.trim().lowercase()) {
        hash = hash * 31 + char.code
    }
    return (hash and Int.MAX_VALUE) % SlateFallbackGradients.size
}
