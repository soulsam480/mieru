package cx.miruro.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Lucide outline glyphs (ISC licence, 24dp grid) used by the Slate surfaces. Same builder pattern
 * as [cx.miruro.app.ui.player.PlayerIcons]; the icon tint supplies the colour.
 */
object SlateIcons {
    val Clapperboard: ImageVector = icon(
        "Clapperboard",
        "m12.296 3.464 3.02 3.956",
        "M20.2 6 3 11l-.9-2.4c-.3-1.1.3-2.2 1.3-2.5l13.5-4c1.1-.3 2.2.3" +
            " 2.5 1.3z",
        "M3 11h18v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        "m6.18 5.276 3.1 3.899"
    )
    val Tv: ImageVector = icon(
        "Tv",
        "m17 2-5 5-5-5",
        "M4 7h16a2 2 0 0 1 2 2v11a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2" +
            " -2v-11a2 2 0 0 1 2 -2Z"
    )
    val Film: ImageVector = icon(
        "Film",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2" +
            " -2v-14a2 2 0 0 1 2 -2Z",
        "M7 3v18",
        "M3 7.5h4",
        "M3 12h18",
        "M3 16.5h4",
        "M17 3v18",
        "M17 7.5h4",
        "M17 16.5h4"
    )
    val SlidersHorizontal: ImageVector = icon(
        "SlidersHorizontal",
        "M10 5H3",
        "M12 19H3",
        "M14 3v4",
        "M16 17v4",
        "M21 12h-9",
        "M21 19h-5",
        "M21 5h-7",
        "M8 10v4",
        "M8 12H3"
    )
    val Search: ImageVector = icon(
        "Search",
        "m21 21-4.34-4.34",
        "M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0Z"
    )
    val X: ImageVector = icon(
        "X",
        "M18 6 6 18",
        "m6 6 12 12"
    )
    val Bookmark: ImageVector = icon(
        "Bookmark",
        "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0" +
            " 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z"
    )
    val BookmarkCheck: ImageVector = icon(
        "BookmarkCheck",
        "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0" +
            " 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z",
        "m9 10 2 2 4-4"
    )
    val Settings: ImageVector = icon(
        "Settings",
        "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319" +
            " 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34" +
            " 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0" +
            " 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0" +
            " 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35" +
            " 6.051a2.34 2.34 0 0 0 3.319-1.915",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z"
    )
    val Flame: ImageVector = icon(
        "Flame",
        "M12 3q1 4 4 6.5t3 5.5a1 1 0 0 1-14 0 5 5 0 0 1 1-3 1 1 0 0 0 5" +
            " 0c0-2-1.5-3-1.5-5q0-2 2.5-4"
    )
    val TrendingUp: ImageVector = icon(
        "TrendingUp",
        "M16 7h6v6",
        "m22 7-8.5 8.5-5-5L2 17"
    )
    val History: ImageVector = icon(
        "History",
        "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
        "M3 3v5h5",
        "M12 7v5l4 2"
    )
    val ChevronRight: ImageVector = icon("ChevronRight", "m9 18 6-6-6-6")
    val Play: ImageVector = icon(
        "Play",
        "M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003" +
            " 3.458l-12 7A2 2 0 0 1 5 19z"
    )
    val PlayCircle: ImageVector = icon(
        "PlayCircle",
        "M9 9.003a1 1 0 0 1 1.517-.859l4.997 2.997a1 1 0 0 1 0" +
            " 1.718l-4.997 2.997A1 1 0 0 1 9 14.996z",
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z"
    )
    val CirclePlay: ImageVector = icon(
        "CirclePlay",
        "M9 9.003a1 1 0 0 1 1.517-.859l4.997 2.997a1 1 0 0 1 0" +
            " 1.718l-4.997 2.997A1 1 0 0 1 9 14.996z",
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z"
    )
    val ArrowLeft: ImageVector = icon(
        "ArrowLeft",
        "m12 19-7-7 7-7",
        "M19 12H5"
    )
    val Share2: ImageVector = icon(
        "Share2",
        "M15 5a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M3 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M15 19a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M8.59 13.51L15.42 17.49",
        "M15.41 6.51L8.59 10.49"
    )
    val Wifi: ImageVector = icon(
        "Wifi",
        "M12 20h.01",
        "M2 8.82a15 15 0 0 1 20 0",
        "M5 12.859a10 10 0 0 1 14 0",
        "M8.5 16.429a5 5 0 0 1 7 0"
    )
    val Battery: ImageVector = icon(
        "Battery",
        "M22 14v-4",
        "M4 6h12a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-8a2" +
            " 2 0 0 1 2 -2Z"
    )
    val Layers: ImageVector = icon(
        "Layers",
        "M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58" +
            " 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z",
        "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0" +
            " 0 0 22 12",
        "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0" +
            " 0 0 22 17"
    )
    val Plus: ImageVector = icon(
        "Plus",
        "M5 12h14",
        "M12 5v14"
    )
    val Gauge: ImageVector = icon(
        "Gauge",
        "m12 14 4-4",
        "M3.34 19a10 10 0 1 1 17.32 0"
    )
    val RefreshCw: ImageVector = icon(
        "RefreshCw",
        "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8",
        "M21 3v5h-5",
        "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16",
        "M8 16H3v5"
    )
    val Download: ImageVector = icon(
        "Download",
        "M12 15V3",
        "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
        "m7 10 5 5 5-5"
    )
    val Subtitles: ImageVector = icon(
        "Subtitles",
        "M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2" +
            " -2v-10a2 2 0 0 1 2 -2Z",
        "M7 15h4m4 0h2M7 11h2m4 0h4"
    )
    val Volume2: ImageVector = icon(
        "Volume2",
        "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1" +
            " 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1" +
            " .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z",
        "M16 9a5 5 0 0 1 0 6",
        "M19.364 18.364a9 9 0 0 0 0-12.728"
    )
    val Maximize2: ImageVector = icon(
        "Maximize2",
        "M15 3h6v6",
        "m21 3-7 7",
        "m3 21 7-7",
        "M9 21H3v-6"
    )
    val Minimize2: ImageVector = icon(
        "Minimize2",
        "m14 10 7-7",
        "M20 10h-6V4",
        "m3 21 7-7",
        "M4 14h6v6"
    )
    val SkipBack: ImageVector = icon(
        "SkipBack",
        "M17.971 4.285A2 2 0 0 1 21 6v12a2 2 0 0 1-3.029" +
            " 1.715l-9.997-5.998a2 2 0 0 1-.003-3.432z",
        "M3 20V4"
    )
    val SkipForward: ImageVector = icon(
        "SkipForward",
        "M21 4v16",
        "M6.029 4.285A2 2 0 0 0 3 6v12a2 2 0 0 0 3.029" +
            " 1.715l9.997-5.998a2 2 0 0 0 .003-3.432z"
    )
    val Library: ImageVector = icon(
        "Library",
        "m16 6 4 14",
        "M12 6v14",
        "M8 8v12",
        "M4 4v16"
    )
    val Check: ImageVector = icon("Check", "M20 6 9 17l-5-5")
    val Sparkles: ImageVector = icon(
        "Sparkles",
        "M11.017 2.814a1 1 0 0 1 1.966 0l1.051 5.558a2 2 0 0 0 1.594" +
            " 1.594l5.558 1.051a1 1 0 0 1 0 1.966l-5.558 1.051a2 2 0 0" +
            " 0-1.594 1.594l-1.051 5.558a1 1 0 0 1-1.966 0l-1.051-5.558a2 2" +
            " 0 0 0-1.594-1.594l-5.558-1.051a1 1 0 0 1 0-1.966l5.558-1.051a2" +
            " 2 0 0 0 1.594-1.594z",
        "M20 2v4",
        "M22 4h-4",
        "M2 20a2 2 0 1 0 4 0a2 2 0 1 0 -4 0Z"
    )
    val Trash2: ImageVector = icon(
        "Trash2",
        "M10 11v6",
        "M14 11v6",
        "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6",
        "M3 6h18",
        "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"
    )
    val Info: ImageVector = icon(
        "Info",
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z",
        "M12 16v-4",
        "M12 8h.01"
    )
    val Calendar: ImageVector = icon(
        "Calendar",
        "M8 2v3",
        "M16 2v3",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2" +
            " -2v-14a2 2 0 0 1 2 -2Z",
        "M3 9h18"
    )
    val Clock: ImageVector = icon(
        "Clock",
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z",
        "M12 6v6l4 2"
    )
    val SunMoon: ImageVector = icon(
        "SunMoon",
        "M12 2v2",
        "M14.837 16.385a6 6 0 1 1-7.223-7.222c.624-.147.97.66.715" +
            " 1.248a4 4 0 0 0 5.26 5.259c.589-.255 1.396.09 1.248.715",
        "M16 12a4 4 0 0 0-4-4",
        "m19 5-1.256 1.256",
        "M20 12h2"
    )
    val Lock: ImageVector = icon(
        "Lock",
        "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2" +
            " -2v-7a2 2 0 0 1 2 -2Z",
        "M7 11V7a5 5 0 0 1 10 0v4"
    )

    private fun icon(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        )
        paths.forEach { path ->
            builder.addPath(
                addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
        }
        return builder.build()
    }
}
