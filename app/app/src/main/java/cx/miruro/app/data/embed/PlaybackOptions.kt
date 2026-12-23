package cx.miruro.app.data.embed

import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.Subtitle

/** Builds the player's source list from the request: every arrived source, primary first. */
internal fun initialEmbedOptions(request: PlaybackRequest): List<StreamOption> {
    val sources =
        request.sources.ifEmpty {
            listOf(SourceStream(label = request.stream.provider, stream = request.stream))
        }
    val primary = sources.filter { it.stream.sourceId == request.stream.sourceId }
    val rest = sources.filterNot { it.stream.sourceId == request.stream.sourceId }
    return (primary + rest).distinctBy { it.stream.sourceId }.map { source ->
        sourceOption(source.stream, source.label, request.subtitles)
    }
}

/** Appends only sources the player does not already list; identity is sourceId, not label. */
internal fun appendEmbedOptions(
    existing: List<StreamOption>,
    incoming: List<SourceStream>,
    subtitles: List<Subtitle>
): List<StreamOption> {
    if (incoming.isEmpty()) return existing
    val known = existing.mapTo(HashSet()) { it.sourceId }
    val added = ArrayList<StreamOption>()
    for (source in incoming) {
        if (!known.add(source.stream.sourceId)) continue
        added += sourceOption(source.stream, source.label, subtitles)
    }
    return if (added.isEmpty()) existing else existing + added
}

internal fun sourceOption(
    embed: ResolvedEmbed,
    sourceLabel: String = embed.provider,
    subtitles: List<Subtitle> = emptyList()
): StreamOption = StreamOption(
    track = "embed",
    label = sourceLabel.ifBlank { embed.provider },
    stream = embed.asStream(subtitles)
)

/** Healthy cached sources first in rank order, then the rest, so a cache hit exposes all. */
internal fun orderCachedSources(
    checked: List<Pair<SourceStream, Boolean>>,
    preferred: SourceSelector? = null
): List<SourceStream> {
    val healthy = checked.filter { it.second }.map { it.first }
    val unhealthy = checked.filterNot { it.second }.map { it.first }
    val orderedHealthy =
        if (preferred == null) healthy else healthy.sortedBy { preferred.rank(it.stream) }
    return orderedHealthy + unhealthy
}

/** Ordered cached sources plus the healthy winner; a preferred healthy source wins first. */
internal data class CachedHitChoice(val ordered: List<SourceStream>, val winner: SourceStream?)

internal fun chooseCachedHit(
    checked: List<Pair<SourceStream, Boolean>>,
    preferred: SourceSelector?
): CachedHitChoice {
    val ordered = orderCachedSources(checked, preferred)
    val winner = if (checked.any { it.second }) ordered.firstOrNull() else null
    return CachedHitChoice(ordered, winner)
}

/** "S1 E1" or "Movie": what the player puts under the title. */
internal fun episodeCaption(kind: String, season: Int, episode: Int): String =
    if (kind.equals("MOVIE", ignoreCase = true)) "Movie" else "S$season E$episode"

/** Provider labels still resolving, in session order, without duplicates. */
internal fun pendingSourceLabels(state: ResolutionState): List<String> =
    state.pending.map { it.label }.distinct()

/**
 * Provider labels that finished with no source. A provider that later produced a source or is
 * still pending is never shown as unavailable.
 */
internal fun unavailableSourceLabels(state: ResolutionState): List<String> {
    val producedOrigins = state.sources.map { it.origin }.toSet()
    return state.failed
        .filterNot { provider ->
            provider.url in producedOrigins || state.pending.any { it.url == provider.url }
        }
        .map { it.label }
        .distinct()
}

internal fun unavailableSourceRowLabel(label: String): String = "$label · Unavailable"

/**
 * Records a failed playback source by its canonical identity: the cached source moves to the end
 * and its mirror is demoted in the rank store. Returns null when the cache entry no longer has it.
 */
internal fun demoteFailedSource(key: ResolvedPlaybackCache.Key, sourceId: String): SourceStream? {
    val demoted = ResolvedPlaybackCache.demoteSource(key, sourceId) ?: return null
    if (demoted.origin.isNotBlank()) MirrorRankStore.markFailure(demoted.origin)
    return demoted
}
