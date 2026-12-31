package cx.miruro.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import cx.miruro.app.ui.Manrope
import cx.miruro.app.ui.SlateFallbackGradients
import cx.miruro.app.ui.SlateSheetThumbGradient
import cx.miruro.app.ui.fallbackGradientIndex
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shows the real image when one loads, with the Slate placeholder sitting underneath so the same
 * composition covers missing, loading and failed artwork. [fallbackModel] is shown when [model]
 * is missing or fails to load; when it fails too the placeholder stays.
 */
@Composable
fun Artwork(
    model: Any?,
    contentDescription: String?,
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    gradientIndex: Int? = null,
    sheetThumb: Boolean = false,
    showBlackCircle: Boolean = true,
    fallbackModel: String? = null
) {
    val primaryModel =
        when (model) {
            null -> null
            is String -> model.takeIf { it.isNotBlank() }
            else -> model
        }
    // The same URL as the primary has no reason to be requested again after it failed.
    val fallbackUrl = fallbackModel?.takeIf { it.isNotBlank() && it != primaryModel }
    // A failed load still falls back to the show artwork, then to the placeholder. Keying on the
    // models resets both flags when a recycled row receives different artwork.
    var primaryFailed by remember(primaryModel, fallbackUrl) { mutableStateOf(false) }
    var fallbackFailed by remember(primaryModel, fallbackUrl) { mutableStateOf(false) }
    val shownModel =
        when {
            primaryModel != null && !primaryFailed -> primaryModel
            fallbackUrl != null && !fallbackFailed -> fallbackUrl
            else -> null
        }
    Box(modifier = modifier.clip(shape)) {
        FallbackArtwork(
            title = title,
            modifier = Modifier.matchParentSize(),
            shape = shape,
            gradientIndex = gradientIndex,
            sheetThumb = sheetThumb,
            showBlackCircle = showBlackCircle
        )
        if (shownModel != null) {
            AsyncImage(
                model = shownModel,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
                onError = {
                    if (shownModel == primaryModel) {
                        primaryFailed = true
                    } else {
                        fallbackFailed = true
                    }
                }
            )
        }
    }
}

/**
 * Gradient placeholder: a white circle and optional black circle with a Manrope Bold monogram
 * anchored bottom-right. Sheet thumbs skip the circles and centre a 14sp monogram.
 */
@Composable
fun FallbackArtwork(
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    gradientIndex: Int? = null,
    sheetThumb: Boolean = false,
    showBlackCircle: Boolean = true
) {
    val pair =
        if (sheetThumb) {
            SlateSheetThumbGradient
        } else {
            val count = SlateFallbackGradients.size
            val index = gradientIndex ?: fallbackGradientIndex(title)
            SlateFallbackGradients[Math.floorMod(index, count)]
        }
    val monogram = title.trim().firstOrNull()?.uppercaseChar()?.toString().orEmpty()

    BoxWithConstraints(modifier = modifier.clip(shape)) {
        val width = maxWidth
        val height = maxHeight
        val shortest = min(width.value, height.value)
        val monogramDp =
            (
                if (shortest.isFinite()) {
                    maxOf(28f, (shortest * 0.42f).roundToInt().toFloat())
                } else {
                    32f
                }
                ).dp
        Canvas(Modifier.fillMaxSize()) {
            drawRect(brush = Brush.verticalGradient(listOf(pair.first, pair.second)))
            if (!sheetThumb) {
                val minDim = min(size.width, size.height)
                val whiteDiameter = 0.92f * minDim
                drawCircle(
                    color = Color.White.copy(alpha = 0.12f),
                    radius = whiteDiameter / 2f,
                    center =
                        Offset(
                            0.52f * size.width + whiteDiameter / 2f,
                            -0.22f * size.height + whiteDiameter / 2f
                        )
                )
                if (showBlackCircle) {
                    val blackDiameter = 0.55f * size.height
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.18f),
                        radius = blackDiameter / 2f,
                        center =
                            Offset(
                                -0.20f * size.width + blackDiameter / 2f,
                                0.62f * size.height + blackDiameter / 2f
                            )
                    )
                }
            }
        }
        if (monogram.isNotEmpty()) {
            if (sheetThumb) {
                Text(
                    text = monogram,
                    color = Color.White.copy(alpha = 0.25f),
                    fontFamily = Manrope,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clearAndSetSemantics {}
                )
            } else {
                val positioned = width.value.isFinite() && height.value.isFinite()
                val monogramModifier =
                    if (positioned) {
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(
                                x = width - monogramDp * 0.72f,
                                y = height - monogramDp * 1.02f
                            )
                    } else {
                        Modifier.align(Alignment.BottomEnd)
                    }
                Text(
                    text = monogram,
                    color = Color.White.copy(alpha = 0.16f),
                    fontFamily = Manrope,
                    fontWeight = FontWeight.Bold,
                    fontSize = monogramDp.value.sp,
                    maxLines = 1,
                    modifier = monogramModifier.clearAndSetSemantics {}
                )
            }
        }
    }
}
