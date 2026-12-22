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
internal fun orderCachedSources(checked: List<Pair<SourceStream, Boolean>>): List<SourceStream> =
    checked.filter { it.second }.map { it.first } +
        checked.filterNot { it.second }.map { it.first }

/**
 * Records a failed playback source by its canonical identity: the cached source moves to the end
 * and its mirror is demoted in the rank store. Returns null when the cache entry no longer has it.
 */
internal fun demoteFailedSource(key: ResolvedPlaybackCache.Key, sourceId: String): SourceStream? {
    val demoted = ResolvedPlaybackCache.demoteSource(key, sourceId) ?: return null
    if (demoted.origin.isNotBlank()) MirrorRankStore.markFailure(demoted.origin)
    return demoted
}
