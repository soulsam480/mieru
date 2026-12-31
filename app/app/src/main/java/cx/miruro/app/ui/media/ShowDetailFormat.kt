package cx.miruro.app.ui.media

import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.ui.detail.runtimeHoursMinutes

/** Seasons with a real number, else whatever the list holds. */
internal fun tvSeasonCount(detail: MediaDetail): Int {
    val positive = detail.seasons.count { it.number > 0 }
    return if (positive > 0) positive else detail.seasons.size
}

/** "TV · 2022 · 2 seasons". */
internal fun tvMetaLine(detail: MediaDetail): String {
    val seasons = tvSeasonCount(detail)
    val seasonText = when {
        seasons <= 0 -> null
        seasons == 1 -> "1 season"
        else -> "$seasons seasons"
    }
    return listOfNotNull("TV", detail.year?.toString(), seasonText).joinToString(" · ")
}

/** "Movie · 2024 · 2h 46m". */
internal fun movieMetaLine(detail: MediaDetail): String =
    listOfNotNull("Movie", detail.year?.toString(), runtimeHoursMinutes(detail.runtimeMinutes))
        .joinToString(" · ")

/** Genres joined with middle dots; null when the title has none. */
internal fun mediaGenresLine(detail: MediaDetail): String? =
    detail.genres.takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** "Continue EP n" when the resume target has saved progress, else "Watch EP n". */
internal fun tvPlayLabel(target: TvPlayTarget): String =
    if (target.hasProgress) "Continue EP ${target.episode}" else "Watch EP ${target.episode}"

/** About-tab facts for a TV title; only fields the detail payload carries. */
internal fun tvFacts(detail: MediaDetail): List<Pair<String, String>> = buildList {
    add("Format" to "TV")
    val seasons = tvSeasonCount(detail)
    if (seasons > 0) add("Seasons" to seasons.toString())
    val episodes = detail.seasons.filter { it.number > 0 }.sumOf { it.episodeCount }
    if (episodes > 0) add("Episodes" to episodes.toString())
    detail.year?.let { add("Year" to it.toString()) }
}
