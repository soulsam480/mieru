package cx.miruro.app.data.oneshows

/** One TV episode location; season is always part of the identity. */
data class EpisodeTarget(val season: Int, val episode: Int) {
    val label: String get() = "S$season E$episode"
}

internal enum class EpisodeDirection { PREVIOUS, NEXT }

/** TV episode navigation only exists for 1waves TV playback; movies and anime keep their paths. */
internal fun tvNavigationEnabled(kind: String, embedPlayback: Boolean): Boolean =
    embedPlayback && kind.equals(MediaKind.TV.name, ignoreCase = true)

/**
 * Previous or next TV episode from loaded season data. Inside a season it uses sorted episode
 * numbers; at a boundary it consults metadata for the adjacent season and only returns a target
 * when that season's episodes are already loaded (so a season is never jumped into blindly).
 */
internal fun tvEpisodeNeighbor(
    seasons: List<SeasonInfo>,
    episodesBySeason: Map<Int, List<MediaEpisode>>,
    season: Int,
    episode: Int,
    direction: EpisodeDirection
): EpisodeTarget? {
    val episodes = episodesBySeason[season] ?: return null
    val numbers = episodes.map { it.number }.distinct().sorted()
    val index = numbers.indexOf(episode)
    if (index < 0) return null
    when (direction) {
        EpisodeDirection.NEXT ->
            if (index < numbers.lastIndex) return EpisodeTarget(season, numbers[index + 1])

        EpisodeDirection.PREVIOUS ->
            if (index > 0) return EpisodeTarget(season, numbers[index - 1])
    }

    val adjacent = adjacentSeasonNumber(seasons, season, direction) ?: return null
    val adjacentNumbers =
        episodesBySeason[adjacent]?.map { it.number }?.distinct()?.sorted().orEmpty()
    if (adjacentNumbers.isEmpty()) return null
    return EpisodeTarget(
        season = adjacent,
        episode = if (direction ==
            EpisodeDirection.NEXT
        ) {
            adjacentNumbers.first()
        } else {
            adjacentNumbers.last()
        }
    )
}

/** Nearest non-empty regular season (> 0) before or after [current]. */
internal fun adjacentSeasonNumber(
    seasons: List<SeasonInfo>,
    current: Int,
    direction: EpisodeDirection
): Int? {
    val regular =
        seasons
            .filter { it.number > 0 && it.episodeCount > 0 }
            .sortedBy { it.number }
    return when (direction) {
        EpisodeDirection.NEXT -> regular.firstOrNull { it.number > current }?.number
        EpisodeDirection.PREVIOUS -> regular.lastOrNull { it.number < current }?.number
    }
}
