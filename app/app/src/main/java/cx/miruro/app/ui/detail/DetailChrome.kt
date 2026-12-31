package cx.miruro.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.SlateCircleButton
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlatePillButton

/** 200dp full-width header artwork with the floating back, bookmark and share circles. */
@Composable
internal fun DetailHero(
    imageUrl: String?,
    title: String,
    saved: Boolean,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    onShare: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clipToBounds()
    ) {
        Artwork(
            model = imageUrl,
            contentDescription = null,
            title = title,
            modifier = Modifier.matchParentSize(),
            showBlackCircle = false
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 10.dp)
                .height(44.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeroCircleButton(
                icon = SlateIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBack,
                iconSize = 20.dp
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeroCircleButton(
                    icon = if (saved) SlateIcons.BookmarkCheck else SlateIcons.Bookmark,
                    contentDescription = if (saved) "Remove from watchlist" else "Add to watchlist",
                    onClick = onToggleSaved,
                    iconSize = 18.dp
                )
                HeroCircleButton(
                    icon = SlateIcons.Share2,
                    contentDescription = "Share",
                    onClick = onShare,
                    iconSize = 18.dp
                )
            }
        }
    }
}

/** 40dp visual circle inside a 44dp touch target. */
@Composable
private fun HeroCircleButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    iconSize: Dp
) {
    val colors = LocalSlateColors.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(colors.heroScrim),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/** Title, rating + meta line, and the optional genre line. */
@Composable
internal fun DetailTitleBlock(title: String, rating: String?, meta: String, genres: String?) {
    val colors = LocalSlateColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = SlateTypography.DetailTitle,
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!rating.isNullOrEmpty() || meta.isNotEmpty()) {
            Text(
                text = buildAnnotatedString {
                    if (!rating.isNullOrEmpty()) {
                        withStyle(SpanStyle(color = colors.rating)) { append(rating) }
                        if (meta.isNotEmpty()) append(" · ")
                    }
                    append(meta)
                },
                style = SlateTypography.DetailMeta,
                color = colors.text2
            )
        }
        if (!genres.isNullOrEmpty()) {
            Text(
                text = genres,
                style = SlateTypography.Info,
                color = colors.text3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Primary pill plus the 46dp bookmark and share circles. */
@Composable
internal fun DetailActionRow(
    primaryLabel: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean,
    saved: Boolean,
    onToggleSaved: () -> Unit,
    onShare: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SlatePillButton(
            label = primaryLabel,
            onClick = onPrimary,
            modifier = Modifier.weight(1f),
            icon = SlateIcons.Play,
            enabled = primaryEnabled
        )
        SlateCircleButton(
            icon = if (saved) SlateIcons.BookmarkCheck else SlateIcons.Bookmark,
            contentDescription = if (saved) "Remove from watchlist" else "Add to watchlist",
            onClick = onToggleSaved,
            selected = saved
        )
        SlateCircleButton(
            icon = SlateIcons.Share2,
            contentDescription = "Share",
            onClick = onShare
        )
    }
}

/** Episodes / About switch with the 2dp accent underline and the hairline below it. */
@Composable
internal fun DetailTabs(about: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = LocalSlateColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.height(25.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetailTab(label = "Episodes", active = !about, onClick = { onSelect(false) })
            DetailTab(label = "About", active = about, onClick = { onSelect(true) })
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line)
        )
    }
}

@Composable
private fun DetailTab(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = LocalSlateColors.current
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(IntrinsicSize.Max)
            .clickable(role = Role.Tab, onClick = onClick),
        verticalArrangement = Arrangement.Bottom
    ) {
        Text(
            text = label,
            style =
                if (active) {
                    SlateTypography.SegmentedActive
                } else {
                    SlateTypography.SegmentedActive.copy(fontWeight = FontWeight.SemiBold)
                },
            color = if (active) colors.text else colors.text2,
            maxLines = 1
        )
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(SlateRadii.Hairline))
                .background(if (active) colors.accent else Color.Transparent)
        )
    }
}

/** About tab body: synopsis paragraph followed by the facts list. */
@Composable
internal fun DetailAbout(synopsis: String, facts: List<Pair<String, String>>) {
    val colors = LocalSlateColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (synopsis.isNotBlank()) {
            Text(text = synopsis, style = SlateTypography.MovieSynopsis, color = colors.text2)
        }
        DetailFacts(facts)
    }
}

/** Caption/value rows split by 1dp hairlines. */
@Composable
private fun DetailFacts(facts: List<Pair<String, String>>) {
    if (facts.isEmpty()) return
    val colors = LocalSlateColors.current
    Column(Modifier.fillMaxWidth()) {
        facts.forEachIndexed { index, (caption, value) ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.line)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = caption,
                    style = SlateTypography.DetailMeta,
                    color = colors.text2,
                    maxLines = 1
                )
                Text(
                    text = value,
                    style = SlateTypography.SettingValue,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun DetailLoading() {
    val colors = LocalSlateColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = colors.accent)
    }
}

@Composable
internal fun DetailErrorState(message: String, detail: String? = null, onRetry: () -> Unit) {
    val colors = LocalSlateColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = message, style = SlateTypography.SectionHead, color = colors.text)
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = SlateTypography.DetailMeta,
                    color = colors.text2,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(Modifier.padding(top = 4.dp).width(180.dp)) {
                SlatePillButton(label = "Retry", onClick = onRetry)
            }
        }
    }
}

/** Accent text action for inline retries. */
@Composable
internal fun DetailTextAction(label: String, onClick: () -> Unit) {
    val colors = LocalSlateColors.current
    Text(
        text = label,
        style = SlateTypography.SettingButton,
        color = colors.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(SlateRadii.ActivePill))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}
