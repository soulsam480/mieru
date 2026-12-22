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
 * Classification is per candidate: URLs referenced by a successfully parsed master are always
 * dropped, labelled server options are preserved even when their body fetch fails, and only an
 * ambiguous unlabelled group with incomplete classification is collapsed.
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

    val referenced = HashSet<String>()
    val masterUrls = HashSet<String>()
    val outcomesByUrl = HashMap<String, CandidateOutcome>()
    outcomes.forEach { (playlist, outcome) ->
        val key = canonicalPlaylistUrl(playlist.url)
        outcomesByUrl[key] = outcome
        val document = outcome.document ?: return@forEach
        val refs = referencedPlaylistUrls(document.body, document.finalUrl)
        if (refs.isNotEmpty()) {
            masterUrls += key
            referenced += refs
        }
    }

    val nonReferenced = playlists.filterNot { canonicalPlaylistUrl(it.url) in referenced }
    if (nonReferenced.isEmpty()) {
        val masterRoot = playlists.firstOrNull { canonicalPlaylistUrl(it.url) in masterUrls }
        return if (masterRoot == null) emptyList() else listOf(masterRoot)
    }

    val labelled = nonReferenced.filter { it.server.isNotBlank() }
    val unlabelled = nonReferenced.filter { it.server.isBlank() }
    val unlabelledAvailable =
        unlabelled.filter { playlist ->
            val outcome = outcomesByUrl[canonicalPlaylistUrl(playlist.url)]
            outcome == null || !outcome.needed || outcome.document != null
        }
    val keptUnlabelled =
        if (unlabelledAvailable.size == unlabelled.size) {
            unlabelled
        } else {
            when {
                unlabelledAvailable.isNotEmpty() -> unlabelledAvailable
                labelled.isNotEmpty() -> emptyList()
                else -> unlabelled.take(1)
            }
        }
    val keptKeys = (labelled + keptUnlabelled).mapTo(HashSet()) { canonicalPlaylistUrl(it.url) }
    return nonReferenced.filter { canonicalPlaylistUrl(it.url) in keptKeys }
}

private data class CandidateOutcome(val needed: Boolean, val document: PlaylistDocument?)

/** True unless the URL's path filename ends in `.mp4`; query and directory names are ignored. */
internal fun isHlsPlaylistCandidate(url: String): Boolean {
    val trimmed = url.trim()
    val path =
        runCatching { URI(trimmed).path }.getOrNull().orEmpty().ifBlank {
            trimmed.substringBefore('?').substringBefore('#')
        }
    val fileName = path.substringAfterLast('/')
    return !fileName.endsWith(".mp4", ignoreCase = true)
}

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
