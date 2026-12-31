package cx.miruro.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTypography

/** 208dp continue-watching card: 16:9 artwork, separate 3dp progress bar, title and subtitle. */
@Composable
fun ContinueCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    progress: Float,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalSlateColors.current
    val click = onClick
    val artShape = RoundedCornerShape(SlateRadii.ContinueCard)
    Column(
        modifier = modifier
            .width(208.dp)
            .then(
                if (click != null) {
                    Modifier.clickable(role = Role.Button, onClick = click)
                } else {
                    Modifier
                }
            ),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Artwork(
            model = imageUrl,
            contentDescription = title,
            title = title,
            modifier = Modifier.size(width = 208.dp, height = 117.dp),
            shape = artShape
        )
        SlateProgressBar(
            progress = progress,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = title,
            style = SlateTypography.ContinueTitle,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = SlateTypography.SubtitleAction,
            color = colors.text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
