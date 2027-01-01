package cx.miruro.app.data.oneshows

import java.time.LocalDate

object MediaSort {
    const val LATEST = "latest"
    const val TRENDING = "trending"
    const val POPULAR = "popular"
    const val TOP_RATED = "top_rated"
    const val A_Z = "a_z"
    const val FOR_YOU = "for_you"

    val TABS: List<Pair<String, String>> =
        listOf(
            LATEST to "Latest",
            TRENDING to "Trending",
            POPULAR to "Popular",
            TOP_RATED to "Top rated",
            A_Z to "A–Z"
        )

    fun tabs(forYouAvailable: Boolean): List<Pair<String, String>> =
        if (forYouAvailable) listOf(FOR_YOU to "For you") + TABS else TABS

    private val GENRE_LABELS =
        listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Mystery", "Romance", "Sci-Fi")

    private val MOVIE_GENRE_IDS =
        mapOf(
            "action" to 28,
            "adventure" to 12,
            "comedy" to 35,
            "drama" to 18,
            "fantasy" to 14,
            "mystery" to 9648,
            "romance" to 10749,
            "sci-fi" to 878
        )

    private val TV_GENRE_IDS =
        mapOf(
            "action" to 10759,
            "adventure" to 10759,
            "comedy" to 35,
            "drama" to 18,
            "fantasy" to 10765,
            "mystery" to 9648,
            "romance" to 10749,
            "sci-fi" to 10765
        )

    /** "tv" or "movie"; null for a kind the 1waves catalogue does not serve. */
    fun apiSegment(kind: MediaKind): String? = when (kind) {
        MediaKind.TV -> "tv"
        MediaKind.MOVIE -> "movie"
        MediaKind.ANIME -> null
    }

    /** TMDB ids for the sheet labels, in sheet order, OR-joined and deduped. */
    fun withGenres(kind: MediaKind, genres: Set<String>): String {
        val mapping =
            when (kind) {
                MediaKind.TV -> TV_GENRE_IDS
                MediaKind.MOVIE -> MOVIE_GENRE_IDS
                MediaKind.ANIME -> return ""
            }
        val selected = genres.map { it.trim().lowercase() }.toSet()
        val ids = LinkedHashSet<Int>()
        GENRE_LABELS.forEach { label ->
            val key = label.lowercase()
            if (key in selected) mapping[key]?.let { ids += it }
        }
        return ids.joinToString("|")
    }

    /** Trending is its own feed only until a genre narrows the catalogue. */
    fun usesTrendingFeed(kind: MediaKind, sort: String, genres: Set<String>): Boolean =
        kind != MediaKind.ANIME && sort == TRENDING && genres.isEmpty()

    fun discoverParams(
        kind: MediaKind,
        sort: String,
        genres: Set<String>,
        page: Int,
        today: LocalDate = LocalDate.now()
    ): Map<String, String> {
        val params =
            linkedMapOf(
                "language" to "en-US",
                "include_adult" to "false",
                "page" to page.toString()
            )
        when (sort) {
            LATEST -> {
                val dateField =
                    if (kind == MediaKind.MOVIE) "primary_release_date" else "first_air_date"
                params["sort_by"] = "$dateField.desc"
                params["vote_count.gte"] = "5"
                params["$dateField.gte"] = today.minusDays(LATEST_WINDOW_DAYS).toString()
                params["$dateField.lte"] = today.toString()
            }

            TOP_RATED -> {
                params["sort_by"] = "vote_average.desc"
                params["vote_count.gte"] = "500"
            }

            A_Z -> {
                params["sort_by"] = if (kind == MediaKind.MOVIE) "title.asc" else "name.asc"
                params["vote_count.gte"] = if (kind == MediaKind.MOVIE) "100" else "50"
            }

            else -> {
                params["sort_by"] = "popularity.desc"
                params["vote_count.gte"] = "20"
            }
        }
        val genreIds = withGenres(kind, genres)
        if (genreIds.isNotEmpty()) params["with_genres"] = genreIds
        return params
    }

    private const val LATEST_WINDOW_DAYS = 90L
}

data class MediaPage(val items: List<MediaCard>, val page: Int, val totalPages: Int) {
    val hasMore: Boolean get() = page < totalPages && items.isNotEmpty()
}
