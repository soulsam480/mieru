package cx.miruro.app.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Player glyphs not carried by material-icons-core; paths are the Material 24dp glyphs. */
internal object PlayerIcons {
    val SkipPrevious: ImageVector =
        filled("SkipPrevious", "M6,6h2v12H6zm3.5,6l8.5,6V6z")

    val SkipNext: ImageVector =
        filled("SkipNext", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z")

    val Fullscreen: ImageVector =
        filled(
            "Fullscreen",
            "M7,14H5v5h5v-2H7v-3zM5,10h2V7h3V5H5v5zM17,17h-3v2h5v-5h-2v3z" +
                "M14,5v2h3v3h2V5h-5z"
        )

    val FullscreenExit: ImageVector =
        filled(
            "FullscreenExit",
            "M5,16h3v3h2v-5H5v2zM8,8H5v2h5V5H8v3zM14,19h2v-3h3v-2h-5v5z" +
                "M16,8V5h-2v5h5V8h-3z"
        )

    val Sources: ImageVector =
        filled(
            "Sources",
            "M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27 -7.38,5.74z" +
                "M12,16l7.36,-5.73L21,9l-9,-7 -9,7 1.63,1.27L12,16z"
        )

    val AudioTrack: ImageVector =
        filled(
            "AudioTrack",
            "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4" +
                "s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z"
        )

    val ChevronRight: ImageVector =
        filled("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")

    val Subtitles: ImageVector =
        stroked(
            "Subtitles",
            "M6,5h12c1.66,0 3,1.34 3,3v8c0,1.66 -1.66,3 -3,3H6c-1.66,0 -3,-1.34 -3,-3V8" +
                "c0,-1.66 1.34,-3 3,-3zM7,13.5h5M7,16h10"
        )

    val SubtitlesOff: ImageVector =
        stroked(
            "SubtitlesOff",
            "M6,5h12c1.66,0 3,1.34 3,3v8c0,1.66 -1.66,3 -3,3H6c-1.66,0 -3,-1.34 -3,-3V8" +
                "c0,-1.66 1.34,-3 3,-3zM7,13.5h5M7,16h10M4,4l16,16"
        )

    val Sun: ImageVector =
        stroked(
            "Sun",
            "M12,8.25C14.07,8.25 15.75,9.93 15.75,12C15.75,14.07 14.07,15.75 12,15.75" +
                "C9.93,15.75 8.25,14.07 8.25,12C8.25,9.93 9.93,8.25 12,8.25Z" +
                "M12,3v2M12,19v2M3,12h2M19,12h2M5.64,5.64l1.41,1.41" +
                "M16.95,16.95l1.41,1.41M18.36,5.64l-1.41,1.41M7.05,16.95l-1.41,1.41"
        )

    val Speed: ImageVector =
        stroked(
            "Speed",
            "M4,17C4,12.58 7.58,9 12,9C16.42,9 20,12.58 20,17M12,16L16.4,10.6"
        )

    val Quality: ImageVector =
        stroked(
            "Quality",
            "M4,5h16v11H4zM8,20h8M12,16v4"
        )

    private fun filled(name: String, pathData: String): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    )
        .addPath(addPathNodes(pathData), fill = SolidColor(Color.Black))
        .build()

    private fun stroked(name: String, pathData: String): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    )
        .addPath(
            addPathNodes(pathData),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}
