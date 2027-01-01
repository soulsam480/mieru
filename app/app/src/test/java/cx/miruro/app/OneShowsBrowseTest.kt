package cx.miruro.app

import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.MediaPage
import cx.miruro.app.data.oneshows.MediaSort
import cx.miruro.app.data.oneshows.OneShowsJson
import cx.miruro.app.data.oneshows.SearchDto
import cx.miruro.app.data.oneshows.toMediaPage
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneShowsBrowseTest {

    private val today = LocalDate.of(2027, 1, 1)

    private fun params(
        kind: MediaKind = MediaKind.TV,
        sort: String = MediaSort.LATEST,
        genres: Set<String> = emptySet(),
        page: Int = 1
    ): Map<String, String> = MediaSort.discoverParams(kind, sort, genres, page, today)

    @Test
    fun tabs_match_the_anime_order_and_labels() {
        assertEquals(
            listOf("latest", "trending", "popular", "top_rated", "a_z"),
            MediaSort.TABS.map { it.first }
        )
        assertEquals(
            listOf("Latest", "Trending", "Popular", "Top rated", "A–Z"),
            MediaSort.TABS.map { it.second }
        )
    }

    @Test
    fun for_you_leads_the_tabs_only_when_history_exists() {
        assertEquals(MediaSort.TABS, MediaSort.tabs(forYouAvailable = false))

        val withHistory = MediaSort.tabs(forYouAvailable = true)
        assertEquals("for_you", MediaSort.FOR_YOU)
        assertEquals(MediaSort.FOR_YOU to "For you", withHistory.first())
        assertEquals(MediaSort.TABS, withHistory.drop(1))
        assertEquals(6, withHistory.size)
    }

    @Test
    fun recommendation_pages_map_rows_with_media_type_and_paging_metadata() {
        val json = """
            {
              "page": 2,
              "results": [
                {
                  "id": 131927,
                  "media_type": "tv",
                  "name": "The Sinner",
                  "poster_path": "/sinner.jpg",
                  "first_air_date": "2017-08-02",
                  "vote_average": 7.9
                },
                {
                  "id": 67419,
                  "media_type": "tv",
                  "name": "MINDHUNTER",
                  "poster_path": null,
                  "first_air_date": "2017-10-13",
                  "vote_average": 8.2
                }
              ],
              "total_pages": 5
            }
        """.trimIndent()
        val page = OneShowsJson.decodeFromString(
            SearchDto.serializer(),
            json
        ).toMediaPage(MediaKind.TV)

        assertEquals(2, page.page)
        assertEquals(5, page.totalPages)
        assertTrue(page.hasMore)
        assertEquals(listOf("131927", "67419"), page.items.map { it.id })
        assertEquals(listOf("The Sinner", "MINDHUNTER"), page.items.map { it.title })
        assertEquals(listOf(MediaKind.TV, MediaKind.TV), page.items.map { it.kind })
        assertEquals(
            "https://image.tmdb.org/t/p/w500/sinner.jpg",
            page.items.first().posterUrl
        )
        assertNull(page.items.last().posterUrl)
        assertEquals(2017, page.items.first().year)
        assertEquals(7.9, page.items.first().score!!, 0.0001)
    }

    @Test
    fun discover_pages_without_media_type_map_with_the_requested_kind() {
        val json = """
            {
              "page": 5,
              "results": [
                {
                  "id": 1396,
                  "name": "Breaking Bad",
                  "first_air_date": "2008-01-20",
                  "vote_average": 8.959
                },
                {
                  "id": 559969,
                  "title": "El Camino",
                  "release_date": "2019-10-11",
                  "vote_average": 7.055
                }
              ],
              "total_pages": 5
            }
        """.trimIndent()
        val page = OneShowsJson.decodeFromString(
            SearchDto.serializer(),
            json
        ).toMediaPage(MediaKind.MOVIE)

        assertEquals(5, page.page)
        assertEquals(5, page.totalPages)
        assertFalse(page.hasMore)
        assertEquals(listOf("Breaking Bad", "El Camino"), page.items.map { it.title })
        assertEquals(listOf(MediaKind.MOVIE, MediaKind.MOVIE), page.items.map { it.kind })
    }

    @Test
    fun api_segments_match_the_catalogue_and_reject_anime() {
        assertEquals("tv", MediaSort.apiSegment(MediaKind.TV))
        assertEquals("movie", MediaSort.apiSegment(MediaKind.MOVIE))
        assertNull(MediaSort.apiSegment(MediaKind.ANIME))
    }

    @Test
    fun movie_genres_map_to_tmdb_ids_in_sheet_order() {
        val all =
            setOf(
                "Action",
                "Adventure",
                "Comedy",
                "Drama",
                "Fantasy",
                "Mystery",
                "Romance",
                "Sci-Fi"
            )

        assertEquals("28|12|35|18|14|9648|10749|878", MediaSort.withGenres(MediaKind.MOVIE, all))
        assertEquals(
            "35|18",
            MediaSort.withGenres(MediaKind.MOVIE, setOf("Drama", "Comedy"))
        )
    }

    @Test
    fun tv_genres_collapse_shared_ids_in_sheet_order() {
        val all =
            setOf(
                "Action",
                "Adventure",
                "Comedy",
                "Drama",
                "Fantasy",
                "Mystery",
                "Romance",
                "Sci-Fi"
            )

        assertEquals("10759|35|18|10765|9648|10749", MediaSort.withGenres(MediaKind.TV, all))
        assertEquals("10759", MediaSort.withGenres(MediaKind.TV, setOf("Action", "Adventure")))
        assertEquals("10765", MediaSort.withGenres(MediaKind.TV, setOf("Fantasy", "Sci-Fi")))
    }

    @Test
    fun unknown_or_unmapped_genres_are_ignored() {
        assertEquals(
            "",
            MediaSort.withGenres(MediaKind.TV, setOf("Slice of Life", "Sports"))
        )
        assertEquals("35", MediaSort.withGenres(MediaKind.MOVIE, setOf("Comedy", "Unknown")))
        assertFalse(params(genres = setOf("Slice of Life")).containsKey("with_genres"))
    }

    @Test
    fun latest_tv_uses_a_ninety_day_first_air_date_window() {
        val params = params(kind = MediaKind.TV, sort = MediaSort.LATEST)

        assertEquals("en-US", params["language"])
        assertEquals("false", params["include_adult"])
        assertEquals("1", params["page"])
        assertEquals("first_air_date.desc", params["sort_by"])
        assertEquals("5", params["vote_count.gte"])
        assertEquals("2026-10-03", params["first_air_date.gte"])
        assertEquals("2027-01-01", params["first_air_date.lte"])
        assertFalse(params.containsKey("primary_release_date.gte"))
        assertFalse(params.containsKey("with_genres"))
    }

    @Test
    fun latest_movie_uses_a_ninety_day_release_date_window() {
        val params = params(kind = MediaKind.MOVIE, sort = MediaSort.LATEST)

        assertEquals("primary_release_date.desc", params["sort_by"])
        assertEquals("5", params["vote_count.gte"])
        assertEquals("2026-10-03", params["primary_release_date.gte"])
        assertEquals("2027-01-01", params["primary_release_date.lte"])
        assertFalse(params.containsKey("first_air_date.gte"))
    }

    @Test
    fun popular_sorts_by_popularity_with_a_vote_floor() {
        val params = params(sort = MediaSort.POPULAR)

        assertEquals("popularity.desc", params["sort_by"])
        assertEquals("20", params["vote_count.gte"])
        assertFalse(params.containsKey("first_air_date.gte"))
    }

    @Test
    fun top_rated_sorts_by_score_with_a_high_vote_floor() {
        val params = params(sort = MediaSort.TOP_RATED)

        assertEquals("vote_average.desc", params["sort_by"])
        assertEquals("500", params["vote_count.gte"])
    }

    @Test
    fun a_to_z_uses_name_for_tv_and_title_for_movies() {
        val tv = params(kind = MediaKind.TV, sort = MediaSort.A_Z)
        assertEquals("name.asc", tv["sort_by"])
        assertEquals("50", tv["vote_count.gte"])

        val movie = params(kind = MediaKind.MOVIE, sort = MediaSort.A_Z)
        assertEquals("title.asc", movie["sort_by"])
        assertEquals("100", movie["vote_count.gte"])
    }

    @Test
    fun trending_uses_the_trending_feed_only_without_genres() {
        assertTrue(MediaSort.usesTrendingFeed(MediaKind.TV, MediaSort.TRENDING, emptySet()))
        assertTrue(MediaSort.usesTrendingFeed(MediaKind.MOVIE, MediaSort.TRENDING, emptySet()))
        assertFalse(
            MediaSort.usesTrendingFeed(MediaKind.TV, MediaSort.TRENDING, setOf("Action"))
        )
        assertFalse(MediaSort.usesTrendingFeed(MediaKind.TV, MediaSort.LATEST, emptySet()))
        assertFalse(MediaSort.usesTrendingFeed(MediaKind.ANIME, MediaSort.TRENDING, emptySet()))
    }

    @Test
    fun trending_with_genres_falls_back_to_popular_discover() {
        val params = params(sort = MediaSort.TRENDING, genres = setOf("Action", "Comedy"))

        assertEquals("popularity.desc", params["sort_by"])
        assertEquals("20", params["vote_count.gte"])
        assertEquals("10759|35", params["with_genres"])
    }

    @Test
    fun discover_requests_carry_the_page_and_selected_genre_ids() {
        val params = params(sort = MediaSort.POPULAR, genres = setOf("Drama"), page = 4)

        assertEquals("4", params["page"])
        assertEquals("18", params["with_genres"])
    }

    @Test
    fun media_page_has_more_only_with_more_pages_and_items() {
        val item = MediaCard(id = "1", kind = MediaKind.TV, title = "Show")

        assertTrue(MediaPage(listOf(item), page = 1, totalPages = 2).hasMore)
        assertFalse(MediaPage(listOf(item), page = 2, totalPages = 2).hasMore)
        assertFalse(MediaPage(emptyList(), page = 1, totalPages = 5).hasMore)
    }
}
