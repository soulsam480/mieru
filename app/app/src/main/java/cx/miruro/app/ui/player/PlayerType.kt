package cx.miruro.app.ui.player

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import cx.miruro.app.ui.Manrope

/** Manrope text styles specific to the player HUD and its sheets. */
internal object PlayerType {
    val TopTitle = style(15f, FontWeight.ExtraBold)
    val TopCaption = style(10.5f, FontWeight.Normal, lineHeight = 13f)
    val SeekLabel = style(11f, FontWeight.Medium, lineHeight = 14f)
    val RingLabel = style(11f, FontWeight.Bold, lineHeight = 13f)
    val ActionLabel = style(11.5f, FontWeight.Medium, lineHeight = 14f)
    val NavLabel = style(11.5f, FontWeight.SemiBold, lineHeight = 14f)
    val SourceStatus = style(11.5f, FontWeight.SemiBold, lineHeight = 14f)
    val SpeedLabel = style(13.5f, FontWeight.Bold, lineHeight = 17f)
    val EpisodeTitle = style(13.5f, FontWeight.SemiBold, lineHeight = 17f)
    val EpisodeNumber = style(12f, FontWeight.Bold, lineHeight = 15f)
    val SectionLabel = style(11.5f, FontWeight.SemiBold, lineHeight = 15f)
    val SeekFeedback = style(22f, FontWeight.ExtraBold, lineHeight = 26f)
    val SeasonChipActive = style(12.5f, FontWeight.Bold, lineHeight = 16f)
    val SeasonChipInactive = style(12.5f, FontWeight.Medium, lineHeight = 16f)

    private fun style(
        size: Float,
        weight: FontWeight,
        lineHeight: Float = size * 1.25f
    ): TextStyle = TextStyle(
        fontFamily = Manrope,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp
    )
}
