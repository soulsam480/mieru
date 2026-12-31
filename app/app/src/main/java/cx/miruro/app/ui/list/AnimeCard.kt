package cx.miruro.app.ui.list

import cx.miruro.app.data.Anime
import java.util.Locale

/** "TV", "Movie" and friends for Slate meta lines; TV_SHORT folds into TV as before. */
internal fun animeFormatLabel(format: String?): String? = when (format?.uppercase()) {
    null, "" -> null
    "TV", "TV_SHORT" -> "TV"
    "MOVIE" -> "Movie"
    "SPECIAL" -> "Special"
    "OVA" -> "OVA"
    "ONA" -> "ONA"
    "MUSIC" -> "Music"
    else -> format.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}

/** average_score is 0–100; the Slate surfaces show it out of ten with one decimal. */
internal fun animeScoreText(score: Int?): String? =
    score?.takeIf { it > 0 }?.let { String.format(Locale.US, "★ %.1f", it / 10.0) }

internal fun animeEpisodesText(episodes: Int?): String? =
    episodes?.takeIf { it > 0 }?.let { if (it == 1) "1 ep" else "$it eps" }

/** `{year} · ★ {score}` for poster cards. */
internal fun animePosterMeta(anime: Anime): String = listOfNotNull(
    anime.seasonYear?.toString(),
    animeScoreText(anime.averageScore)
).joinToString(" · ")

/** Search row meta; episode counts only appear on the dark theme. */
internal fun animeSearchMeta(anime: Anime, includeCounts: Boolean): String = listOfNotNull(
    animeFormatLabel(anime.format),
    anime.seasonYear?.toString(),
    if (includeCounts && anime.format?.uppercase() != "MOVIE") {
        animeEpisodesText(anime.shownEpisodes)
    } else {
        null
    },
    animeScoreText(anime.averageScore)
).joinToString(" · ")
