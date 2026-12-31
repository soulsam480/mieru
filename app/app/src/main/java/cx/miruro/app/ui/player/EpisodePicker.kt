package cx.miruro.app.ui.player

import cx.miruro.app.data.Episode
import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.displayTitle
import cx.miruro.app.data.hasRealSchedule
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.releasedEpisodeNumbers
import java.time.LocalDate

/** Which picker a playback target exposes; movies have none. */
internal enum class EpisodePickerMode { TV, ANIME }

internal fun PlayerUiState.episodePickerMode(): EpisodePickerMode? = when {
    kind.equals(MediaKind.MOVIE.name, ignoreCase = true) -> null
    isTvEmbed -> EpisodePickerMode.TV
    kind.equals(MediaKind.ANIME.name, ignoreCase = true) -> EpisodePickerMode.ANIME
    else -> null
}

internal fun PlayerUiState.showsEpisodePicker(): Boolean = episodePickerMode() != null

/** One TV episode row, already ordered and labelled for the picker sheet. */
internal data class TvPickerItem(
    val number: Int,
    val title: String,
    val supporting: String,
    val thumbnailUrl: String?,
    val progressFraction: Float?,
    val current: Boolean
)

/** One anime episode row, already ordered and labelled for the picker sheet. */
internal data class AnimePickerItem(
    val number: Int,
    val title: String,
    val supporting: String,
    val thumbnailUrl: String?,
    val progressFraction: Float?,
    val released: Boolean,
    val current: Boolean
)

internal sealed interface EpisodePickerState {
    data object Hidden : EpisodePickerState

    data class Tv(
        val seasons: List<SeasonInfo> = emptyList(),
        val selectedSeason: Int? = null,
        val items: List<TvPickerItem> = emptyList(),
        val seasonsLoading: Boolean = false,
        val episodesLoading: Boolean = false,
        val seasonsError: String? = null,
        val episodesError: String? = null
    ) : EpisodePickerState

    data class Anime(
        val items: List<AnimePickerItem> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null
    ) : EpisodePickerState
}

/** Seasons keep their catalogue order; the season on screen is the default when it is listed. */
internal fun defaultPickerSeason(seasons: List<SeasonInfo>, currentSeason: Int): Int = when {
    seasons.isEmpty() -> currentSeason
    seasons.any { it.number == currentSeason } -> currentSeason
    else -> seasons.first().number
}

/** Keeps an already selected season while valid, otherwise uses the default for the season list. */
internal fun normalizePickerSeason(
    selectedSeason: Int,
    seasons: List<SeasonInfo>,
    currentSeason: Int
): Int = if (seasons.isEmpty() || seasons.any { it.number == selectedSeason }) {
    selectedSeason
} else {
    defaultPickerSeason(seasons, currentSeason)
}

/** TV rows match the detail screen: newest first, no invented lock rules. */
internal fun tvPickerItems(
    episodes: List<MediaEpisode>,
    selectedSeason: Int,
    currentSeason: Int,
    currentEpisode: Int,
    watched: Map<Int, EpisodeProgress>
): List<TvPickerItem> = episodes
    .sortedByDescending { it.number }
    .map { episode ->
        TvPickerItem(
            number = episode.number,
            title = episode.title.trim().ifBlank { "Episode ${episode.number}" },
            supporting =
                listOfNotNull(
                    episode.airDate,
                    episode.runtimeMinutes?.let { "$it min" }
                ).joinToString(" · "),
            thumbnailUrl = episode.stillUrl,
            progressFraction = watched[episode.number]?.fraction?.takeIf { it > 0.01f },
            current = selectedSeason == currentSeason && episode.number == currentEpisode
        )
    }

/** Anime rows apply the release/padded-row rules and match the detail screen order. */
internal fun animePickerItems(
    episodes: List<Episode>,
    currentEpisode: Int,
    watched: Map<Int, EpisodeProgress>,
    today: LocalDate = LocalDate.now(),
    fallbackArtworkUrl: String? = null
): List<AnimePickerItem> {
    val released = releasedEpisodeNumbers(episodes, today)
    return episodes
        .filter { it.hasRealSchedule() }
        .sortedByDescending { it.number }
        .map { episode ->
            val isReleased = episode.number in released
            AnimePickerItem(
                number = episode.number,
                title = episode.displayTitle() ?: "Episode ${episode.number}",
                supporting =
                    if (!isReleased) {
                        "airs ${episode.releaseDate() ?: "soon"}"
                    } else {
                        listOfNotNull(
                            episode.airedOn,
                            episode.durationSeconds?.let { "${it / 60} min" }
                        ).joinToString(" · ")
                    },
                thumbnailUrl =
                    episode.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackArtworkUrl?.takeIf { it.isNotBlank() },
                progressFraction = watched[episode.number]?.fraction?.takeIf { it > 0.01f },
                released = isReleased,
                current = episode.number == currentEpisode
            )
        }
}

internal fun animeEpisodeSelectable(
    episodes: List<Episode>,
    episode: Int,
    today: LocalDate = LocalDate.now()
): Boolean {
    val visible = episodes.filter { it.hasRealSchedule() }
    if (visible.none { it.number == episode }) return false
    return episode in releasedEpisodeNumbers(episodes, today)
}

internal fun tvEpisodeExists(
    episodesBySeason: Map<Int, List<MediaEpisode>>,
    season: Int,
    episode: Int
): Boolean = episodesBySeason[season]?.any { it.number == episode } == true

/** Finished episodes replay from the start; unfinished ones resume their saved position. */
internal fun episodeStartPositionMs(progress: EpisodeProgress?): Long =
    if (progress == null || progress.isFinished) 0L else progress.positionMs.coerceAtLeast(0L)

internal enum class EpisodeSelectionOutcome { IGNORED, CURRENT, SWITCH }

internal fun episodeSelectionOutcome(
    state: PlayerUiState,
    season: Int,
    episode: Int,
    exists: Boolean
): EpisodeSelectionOutcome = when {
    !state.canTransitionEpisode() -> EpisodeSelectionOutcome.IGNORED
    state.episodePickerMode() == null -> EpisodeSelectionOutcome.IGNORED
    !exists -> EpisodeSelectionOutcome.IGNORED
    state.season == season && state.episode == episode -> EpisodeSelectionOutcome.CURRENT
    else -> EpisodeSelectionOutcome.SWITCH
}

internal fun tvPickerState(
    seasons: List<SeasonInfo>,
    selectedSeason: Int,
    episodes: List<MediaEpisode>? = null,
    watched: Map<Int, EpisodeProgress> = emptyMap(),
    currentSeason: Int,
    currentEpisode: Int,
    seasonsLoading: Boolean = false,
    episodesLoading: Boolean = false,
    seasonsError: String? = null,
    episodesError: String? = null
): EpisodePickerState.Tv = EpisodePickerState.Tv(
    seasons = seasons,
    selectedSeason = selectedSeason,
    items =
        tvPickerItems(
            episodes = episodes.orEmpty(),
            selectedSeason = selectedSeason,
            currentSeason = currentSeason,
            currentEpisode = currentEpisode,
            watched = watched
        ),
    seasonsLoading = seasonsLoading,
    episodesLoading = episodesLoading,
    seasonsError = seasonsError,
    episodesError = episodesError
)

internal fun EpisodePickerState.Tv.selectingSeason(
    season: Int,
    cachedEpisodes: List<MediaEpisode>?,
    watched: Map<Int, EpisodeProgress>,
    currentSeason: Int,
    currentEpisode: Int
): EpisodePickerState.Tv = if (cachedEpisodes != null) {
    copy(
        selectedSeason = season,
        items =
            tvPickerItems(
                episodes = cachedEpisodes,
                selectedSeason = season,
                currentSeason = currentSeason,
                currentEpisode = currentEpisode,
                watched = watched
            ),
        episodesLoading = false,
        episodesError = null
    )
} else {
    copy(
        selectedSeason = season,
        items = emptyList(),
        episodesLoading = true,
        episodesError = null
    )
}
