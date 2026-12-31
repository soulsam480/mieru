package cx.miruro.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import cx.miruro.app.R

/** Manrope is the only app typeface; these are the four bundled static weights. */
val Manrope = FontFamily(
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold)
)

private fun slateStyle(
    size: Float,
    weight: FontWeight,
    lineHeight: Float? = null,
    letterSpacing: Float? = null
): TextStyle = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight?.sp ?: TextUnit.Unspecified,
    letterSpacing = letterSpacing?.sp ?: TextUnit.Unspecified
)

/** Text style roles from the Slate spec. Colours are supplied per use. */
object SlateTypography {
    val SpotlightEyebrow = slateStyle(9.5f, FontWeight.Bold, letterSpacing = 1.2f)
    val EpisodeBadge = slateStyle(10f, FontWeight.ExtraBold)
    val TabLabelActive = slateStyle(10.5f, FontWeight.Bold)
    val TabLabelInactive = slateStyle(10.5f, FontWeight.SemiBold)
    val PostMeta = slateStyle(11f, FontWeight.SemiBold)
    val SubtitleAction = slateStyle(11.5f, FontWeight.Medium)
    val VerticalEpisodeMeta = slateStyle(11.5f, FontWeight.SemiBold)
    val ChipActive = slateStyle(12.5f, FontWeight.ExtraBold)
    val ChipInactive = slateStyle(12.5f, FontWeight.SemiBold)
    val SeasonChipActive = ChipActive
    val SeasonChipInactive = ChipInactive
    val FilterChipActive = slateStyle(12f, FontWeight.Bold)
    val FilterChipInactive = slateStyle(12f, FontWeight.Medium)
    val FilterChipInactiveLight = slateStyle(12f, FontWeight.SemiBold)
    val Count = slateStyle(12f, FontWeight.Medium)
    val CountStrong = slateStyle(12f, FontWeight.Bold)
    val SearchCount = slateStyle(12f, FontWeight.SemiBold)
    val Info = slateStyle(12f, FontWeight.SemiBold)

    /** Settings eyebrow role; apply with `SlateColors.text2`. */
    val SettingsEyebrow = slateStyle(11f, FontWeight.ExtraBold, letterSpacing = 1.1f)
    val DetailMeta = slateStyle(12.5f, FontWeight.SemiBold)
    val PosterTitle = slateStyle(12.5f, FontWeight.Bold, lineHeight = 16f)
    val PosterTitleLibrary = slateStyle(12.5f, FontWeight.ExtraBold, lineHeight = 16f)
    val SearchField = slateStyle(13f, FontWeight.Medium)
    val SettingValue = slateStyle(13f, FontWeight.Bold)
    val SettingButton = slateStyle(13f, FontWeight.Bold)
    val SettingPrimary = slateStyle(13f, FontWeight.ExtraBold)
    val SegmentedActive = slateStyle(13f, FontWeight.ExtraBold)
    val SegmentedInactive = slateStyle(13f, FontWeight.Bold)
    val MovieSynopsis = slateStyle(13.5f, FontWeight.Medium, lineHeight = 21f)
    val ContinueTitle = slateStyle(13f, FontWeight.Bold)
    val PrimaryButtonLabel = slateStyle(14f, FontWeight.SemiBold)
    val PillButtonLabel = slateStyle(14f, FontWeight.ExtraBold)
    val SheetRowTitle = slateStyle(14f, FontWeight.SemiBold)
    val VerticalEpisodeTitle = slateStyle(14f, FontWeight.ExtraBold)
    val ResultTitle = slateStyle(14f, FontWeight.SemiBold)
    val SectionHead = slateStyle(15f, FontWeight.Bold)
    val SectionHeadLibrary = slateStyle(15f, FontWeight.ExtraBold)
    val SpotlightTitle = slateStyle(15f, FontWeight.ExtraBold)
    val Wordmark = slateStyle(18f, FontWeight.ExtraBold)
    val SheetTitle = slateStyle(20f, FontWeight.ExtraBold)
    val DetailTitle = slateStyle(22f, FontWeight.ExtraBold, lineHeight = 27f)
    val BrowseTitle = slateStyle(26f, FontWeight.ExtraBold)
    val LibraryHeader = slateStyle(28f, FontWeight.ExtraBold)
}

private fun TextStyle.asManrope(): TextStyle = copy(
    fontFamily = Manrope,
    fontWeight = when (fontWeight) {
        null, FontWeight.Normal -> FontWeight.Medium
        else -> fontWeight
    }
)

/** Material3 typography used by legacy-screens and Material components, in Manrope. */
internal val ManropeTypography: Typography = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.asManrope(),
        displayMedium = base.displayMedium.asManrope(),
        displaySmall = base.displaySmall.asManrope(),
        headlineLarge = base.headlineLarge.asManrope(),
        headlineMedium = base.headlineMedium.asManrope(),
        headlineSmall = base.headlineSmall.asManrope(),
        titleLarge = base.titleLarge.asManrope(),
        titleMedium = base.titleMedium.asManrope(),
        titleSmall = base.titleSmall.asManrope(),
        bodyLarge = base.bodyLarge.asManrope(),
        bodyMedium = base.bodyMedium.asManrope(),
        bodySmall = base.bodySmall.asManrope(),
        labelLarge = base.labelLarge.asManrope(),
        labelMedium = base.labelMedium.asManrope(),
        labelSmall = base.labelSmall.asManrope()
    )
}
