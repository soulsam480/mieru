package cx.miruro.app.ui.detail

import cx.miruro.app.data.Anime
import cx.miruro.app.ui.list.animeFormatLabel
import cx.miruro.app.ui.list.animeScoreText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** "TV · 2024 · 28 eps". */
internal fun animeMetaLine(anime: Anime?): String = listOfNotNull(
    animeFormatLabel(anime?.format),
    anime?.seasonYear?.toString(),
    anime?.shownEpisodes?.let { "$it eps" }
)
    .joinToString(" · ")

/** About-tab facts; only fields the anime payload carries. */
internal fun animeFacts(anime: Anime?): List<Pair<String, String>> = buildList {
    anime?.status?.takeIf { it.isNotBlank() }?.let { status ->
        add("Status" to status.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })
    }
    animeFormatLabel(anime?.format)?.let { add("Format" to it) }
    anime?.shownEpisodes?.let { add("Episodes" to it.toString()) }
    anime?.seasonYear?.let { add("Year" to it.toString()) }
}

/** Plain-text synopsis: the API ships HTML tags inside description. */
internal fun plainSynopsis(raw: String?): String =
    raw.orEmpty().replace(Regex("<[^>]+>"), "").trim()

/** "2h 46m" / "46m" / "2h" for a minute count. */
internal fun runtimeHoursMinutes(minutes: Int?): String? =
    minutes?.takeIf { it > 0 }?.let { total ->
        val hours = total / 60
        val mins = total % 60
        when {
            hours > 0 && mins > 0 -> "${hours}h ${mins}m"
            hours > 0 -> "${hours}h"
            else -> "${mins}m"
        }
    }

/** Saved-progress percentage shown beside the episode meta; null until the bar shows. */
internal fun progressPercent(fraction: Float?): Int? =
    fraction?.takeIf { it > 0.01f }?.let { (it * 100f).roundToInt().coerceIn(1, 100) }

private val shortDateFormat = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/** "Jan 5" for the episode rows. */
internal fun shortDate(date: LocalDate): String = shortDateFormat.format(date)
