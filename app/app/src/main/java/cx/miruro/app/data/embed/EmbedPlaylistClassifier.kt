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
 */
internal suspend fun keepTopLevelPlaylists(
    playlists: List<ResolvedEmbed>,
    fetchBody: suspend (ResolvedEmbed) -> String?
): List<ResolvedEmbed> {
    if (playlists.size <= 1) return playlists
    val bodies =
        coroutineScope {
            playlists
                .map { playlist ->
                    async {
                        val body =
                            try {
                                fetchBody(playlist)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                        playlist to body
                    }
                }
                .awaitAll()
        }
    val referenced = HashSet<String>()
    bodies.forEach { (playlist, body) ->
        if (body != null && body.contains(MASTER_TAG, ignoreCase = true)) {
            referenced += referencedPlaylistUrls(body, playlist.url)
        }
    }
    if (referenced.isEmpty()) return playlists
    val kept =
        playlists.filterNot { canonicalPlaylistUrl(it.url) in referenced }
    return kept.ifEmpty { playlists }
}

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
