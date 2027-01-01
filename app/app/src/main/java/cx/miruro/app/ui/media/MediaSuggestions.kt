package cx.miruro.app.ui.media

import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaPage

internal const val SUGGESTION_SEED_LIMIT = 3

internal fun suggestionKey(seeds: List<ContinueItem>): String =
    seeds.map { "${it.kind}:${it.animeId}" }.sorted().joinToString("|")

/** One merged For you page plus the keys consumed so far, for the next page's dedupe. */
internal data class SuggestionPage(
    val items: List<MediaCard>,
    val seenKeys: Set<String>,
    val hasMore: Boolean
)

/**
 * Interleaves each seed's recommendation page round-robin so every seed contributes, dropping
 * watched, previously seen, and duplicate titles. [seenKeys] should be the set returned by the
 * previous page so titles already shown there stay hidden.
 */
internal fun mergeRecommendationPages(
    pages: List<MediaPage>,
    excludedKeys: Set<String>,
    seenKeys: Set<String> = emptySet(),
    limit: Int = Int.MAX_VALUE
): SuggestionPage {
    val seen = (seenKeys + excludedKeys).toMutableSet()
    val merged = mutableListOf<MediaCard>()
    var index = 0
    while (merged.size < limit) {
        var anyAtThisIndex = false
        for (page in pages) {
            if (index >= page.items.size) continue
            anyAtThisIndex = true
            val card = page.items[index]
            if (seen.add("${card.kind}:${card.id}")) {
                merged += card
                if (merged.size == limit) break
            }
        }
        if (!anyAtThisIndex) break
        index++
    }
    return SuggestionPage(
        items = merged,
        seenKeys = seen,
        hasMore = pages.any { it.hasMore }
    )
}
