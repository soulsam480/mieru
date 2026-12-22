package cx.miruro.app.data.embed

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Filters captured WebView playlist requests down to top-level sources. A master playlist's
 * variants (and related media requests) are part of one source, not separate server rows; two
 * independent top-level playlists on a page without a server select are both kept.
 *
 * Any HLS candidate whose body cannot be fetched or is not a playlist makes classification
 * unavailable. In that case the conservative result is one captured candidate, never the whole
 * list, so variants cannot leak back as separate sources.
 */
internal suspend fun keepTopLevelPlaylists(
    playlists: List<ResolvedEmbed>,
    fetchBody: suspend (ResolvedEmbed) -> PlaylistDocument?
): List<ResolvedEmbed> {
    if (playlists.size <= 1) return playlists
    val outcomes =
        coroutineScope {
            playlists
                .map { playlist ->
                    async {
                        if (!isHlsPlaylistCandidate(playlist.url)) {
                            playlist to CandidateOutcome(needed = false, document = null)
                        } else {
                            val document =
                                try {
                                    fetchBody(playlist)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    null
                                }
                            playlist to
                                CandidateOutcome(
                                    needed = true,
                                    document =
                                        document?.takeIf { isUsableHlsDocument(it.body) }
                                )
                        }
                    }
                }
                .awaitAll()
        }

    if (outcomes.any { it.second.needed && it.second.document == null }) {
        return listOf(playlists.first())
    }

    val referenced = HashSet<String>()
    outcomes.forEach { (_, outcome) ->
        outcome.document?.let { document ->
            if (document.body.contains(MASTER_TAG, ignoreCase = true)) {
                referenced += referencedPlaylistUrls(document.body, document.finalUrl)
            }
        }
    }
    if (referenced.isEmpty()) return playlists
    val kept = playlists.filterNot { canonicalPlaylistUrl(it.url) in referenced }
    return kept.ifEmpty { listOf(playlists.first()) }
}

private data class CandidateOutcome(val needed: Boolean, val document: PlaylistDocument?)

internal fun isHlsPlaylistCandidate(url: String): Boolean = !url.contains(".mp4", ignoreCase = true)

private fun isUsableHlsDocument(body: String): Boolean =
    body.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U", ignoreCase = true)

/** Playlist URLs a master playlist points at: variants and alternate media renditions. */
internal fun referencedPlaylistUrls(master: String, baseUrl: String): Set<String> = buildSet {
    parseHlsVariants(master, baseUrl).forEach { add(canonicalPlaylistUrl(it.url)) }
    master.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.startsWith(MASTER_TAG, ignoreCase = true) ||
            trimmed.startsWith("#EXT-X-MEDIA:", ignoreCase = true) ||
            trimmed.startsWith("#EXT-X-I-FRAME-STREAM-INF:", ignoreCase = true)
        ) {
            URI_ATTRIBUTE.findAll(trimmed).forEach { match ->
                resolveUrl(baseUrl, match.groupValues[1])?.let {
                    add(canonicalPlaylistUrl(it))
                }
            }
        }
    }
}

internal fun canonicalPlaylistUrl(url: String): String =
    runCatching { URI(url.trim()).normalize().toString() }.getOrElse { url.trim() }

private const val MASTER_TAG = "#EXT-X-STREAM-INF"
private val URI_ATTRIBUTE = Regex("URI=\"([^\"]+)\"")
