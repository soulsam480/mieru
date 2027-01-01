package cx.miruro.app

import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.MediaPage
import cx.miruro.app.ui.media.SUGGESTION_SEED_LIMIT
import cx.miruro.app.ui.media.mergeRecommendationPages
import cx.miruro.app.ui.media.suggestionKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSuggestionsTest {

    private fun card(id: String, kind: MediaKind = MediaKind.TV) =
        MediaCard(id = id, kind = kind, title = "Title $id")

    private fun page(items: List<MediaCard>, page: Int = 1, totalPages: Int = 1) =
        MediaPage(items = items, page = page, totalPages = totalPages)

    private fun seed(id: String, kind: String = "TV") =
        ContinueItem(animeId = id, title = "Show $id", kind = kind)

    @Test
    fun seeds_are_capped_at_three() {
        assertEquals(3, SUGGESTION_SEED_LIMIT)
    }

    @Test
    fun merging_pages_interleaves_seeds_round_robin() {
        val merged =
            mergeRecommendationPages(
                pages = listOf(
                    page(listOf(card("a"), card("b"), card("c")), totalPages = 2),
                    page(listOf(card("d"), card("e")), totalPages = 1)
                ),
                excludedKeys = emptySet()
            )

        assertEquals(listOf("a", "d", "b", "e", "c"), merged.items.map { it.id })
        assertTrue(merged.hasMore)
    }

    @Test
    fun merging_dedupes_by_kind_and_id() {
        val merged =
            mergeRecommendationPages(
                pages = listOf(
                    page(listOf(card("a"), card("b"))),
                    page(listOf(card("b"), card("c"), card("a", MediaKind.MOVIE)))
                ),
                excludedKeys = emptySet()
            )

        assertEquals(listOf("a", "b", "c", "a"), merged.items.map { it.id })
        assertEquals(MediaKind.MOVIE, merged.items.last().kind)
    }

    @Test
    fun merging_excludes_keys_already_in_watch_history() {
        val merged =
            mergeRecommendationPages(
                pages = listOf(page(listOf(card("a"), card("b"))), page(listOf(card("c")))),
                excludedKeys = setOf("TV:b", "TV:c")
            )

        assertEquals(listOf("a"), merged.items.map { it.id })
        assertEquals(setOf("TV:a", "TV:b", "TV:c"), merged.seenKeys)
    }

    @Test
    fun merging_skips_titles_seen_on_earlier_pages() {
        val first =
            mergeRecommendationPages(
                pages = listOf(page(listOf(card("a"), card("b")), page = 1, totalPages = 3)),
                excludedKeys = emptySet()
            )
        val second =
            mergeRecommendationPages(
                pages = listOf(page(listOf(card("b"), card("c")), page = 2, totalPages = 3)),
                excludedKeys = emptySet(),
                seenKeys = first.seenKeys
            )

        assertEquals(listOf("a", "b"), first.items.map { it.id })
        assertEquals(listOf("c"), second.items.map { it.id })
        assertEquals(setOf("TV:a", "TV:b", "TV:c"), second.seenKeys)
    }

    @Test
    fun merging_honors_the_limit() {
        val merged =
            mergeRecommendationPages(
                pages = listOf(
                    page(listOf(card("a"), card("b"), card("c"))),
                    page(listOf(card("d"), card("e")))
                ),
                excludedKeys = emptySet(),
                limit = 3
            )

        assertEquals(listOf("a", "d", "b"), merged.items.map { it.id })
    }

    @Test
    fun merging_reports_more_pages_only_when_a_seed_page_does() {
        assertFalse(
            mergeRecommendationPages(listOf(page(listOf(card("a")))), emptySet()).hasMore
        )
        assertTrue(
            mergeRecommendationPages(
                listOf(page(listOf(card("a")), page = 2, totalPages = 3)),
                emptySet()
            )
                .hasMore
        )
        assertFalse(
            mergeRecommendationPages(
                listOf(page(listOf(card("a")), page = 3, totalPages = 3)),
                emptySet()
            )
                .hasMore
        )
        assertFalse(
            mergeRecommendationPages(
                listOf(page(emptyList(), page = 1, totalPages = 5)),
                emptySet()
            )
                .hasMore
        )
    }

    @Test
    fun merging_tolerates_empty_pages_and_a_zero_limit() {
        assertTrue(mergeRecommendationPages(emptyList(), emptySet()).items.isEmpty())
        assertTrue(
            mergeRecommendationPages(
                listOf(page(emptyList()), page(emptyList())),
                emptySet()
            )
                .items
                .isEmpty()
        )
        val zeroLimit =
            mergeRecommendationPages(
                listOf(page(listOf(card("a")), totalPages = 2)),
                excludedKeys = emptySet(),
                limit = 0
            )
        assertTrue(zeroLimit.items.isEmpty())
        assertTrue(zeroLimit.hasMore)
    }

    @Test
    fun suggestion_key_is_order_independent_and_kind_aware() {
        val seeds = listOf(seed("1"), seed("2"))

        assertEquals(suggestionKey(seeds), suggestionKey(seeds.reversed()))
        assertNotEquals(suggestionKey(seeds), suggestionKey(listOf(seed("1"))))
        assertNotEquals(
            suggestionKey(listOf(seed("1", "TV"))),
            suggestionKey(listOf(seed("1", "MOVIE")))
        )
    }
}
