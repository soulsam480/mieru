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
 * dropped, and labelled server options are preserved even when their body fetch fails. A complete
 * unlabelled group keeps all non-referenced roots. An incomplete unlabelled group emits at most
 * one available candidate (the first one), so a failed master cannot leak several fetched
 * variants; if no candidate is available and no labelled sibling exists, the first captured
 * candidate is kept, and if labelled siblings exist they are preserved instead.
 */
internal suspend fun keepTopLevelPlaylists(
    playlists: List<ResolvedEmbed>,
    fetchBody: suspend (ResolvedEmbed) -> PlaylistDocument?
): List<ResolvedEmbed> {
    if (playlists.size <= 1) return playlists
    val classified =
        coroutineScope {
            playlists
                .mapIndexed { index, playlist ->
                    async {
                        val outcome =
                            if (!isHlsPlaylistCandidate(playlist.url)) {
                                CandidateOutcome(needed = false, document = null)
                            } else {
                                val document =
                                    try {
                                        fetchBody(playlist)
                                    } catch (cancel: CancellationException) {
                                        throw cancel
                                    } catch (_: Exception) {
                                        null
                                    }
                                CandidateOutcome(
                                    needed = true,
                                    document =
                                        document?.takeIf { isUsablePlaylistDocument(it.body) }
                                )
                            }
                        ClassifiedPlaylist(playlist, outcome, index)
                    }
                }
                .awaitAll()
        }

    val referenced = HashSet<String>()
    val masterUrls = HashSet<String>()
    classified.forEach { item ->
        val document = item.outcome.document ?: return@forEach
        val refs = referencedPlaylistUrls(document.body, document.finalUrl)
        if (refs.isNotEmpty()) {
            masterUrls += canonicalPlaylistUrl(item.playlist.url)
            referenced += refs
        }
    }

    val nonReferenced = classified.filterNot { canonicalPlaylistUrl(it.playlist.url) in referenced }
    if (nonReferenced.isEmpty()) {
        val masterRoot = classified.firstOrNull {
            canonicalPlaylistUrl(it.playlist.url) in
                masterUrls
        }
        return if (masterRoot == null) emptyList() else listOf(masterRoot.playlist)
    }

    val labelled = nonReferenced.filter { it.playlist.server.isNotBlank() }
    val unlabelled =
        dedupeUnlabelledByCanonical(nonReferenced.filter { it.playlist.server.isBlank() })
    val unlabelledAvailable = unlabelled.filter(::isAvailable)
    val keptUnlabelled =
        when {
            unlabelled.all(::isAvailable) -> unlabelled
            unlabelledAvailable.isNotEmpty() -> listOf(unlabelledAvailable.first())
            labelled.isNotEmpty() -> emptyList()
            else -> unlabelled.take(1)
        }
    val keptIndices = (labelled + keptUnlabelled).mapTo(HashSet()) { it.index }
    return nonReferenced.filter { it.index in keptIndices }.map { it.playlist }
}

private data class ClassifiedPlaylist(
    val playlist: ResolvedEmbed,
    val outcome: CandidateOutcome,
    val index: Int
)

private data class CandidateOutcome(val needed: Boolean, val document: PlaylistDocument?)

private fun isAvailable(item: ClassifiedPlaylist): Boolean =
    !item.outcome.needed || item.outcome.document != null

private fun dedupeUnlabelledByCanonical(items: List<ClassifiedPlaylist>): List<ClassifiedPlaylist> {
    val chosen = LinkedHashMap<String, ClassifiedPlaylist>()
    items.forEach { item ->
        val key = canonicalPlaylistUrl(item.playlist.url)
        val existing = chosen[key]
        if (existing == null || (!isAvailable(existing) && isAvailable(item))) {
            chosen[key] = item
        }
    }
    return items.filter { chosen[canonicalPlaylistUrl(it.playlist.url)] === it }
}

/** Playlist-ish request URLs the WebView may emit, HLS, DASH or progressive file. */
internal fun isPlaylistUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains(".m3u8") ||
        lower.contains(".mp4") ||
        isDashLike(url) ||
        (lower.contains("master") && lower.contains("hls"))
}

/** True unless the decoded URL path filename ends in `.mp4`; query and directory names are ignored. */
internal fun isHlsPlaylistCandidate(url: String): Boolean {
    val trimmed = url.trim()
    val decodedPath =
        runCatching { URI(trimmed).path }.getOrNull().orEmpty().ifBlank {
            trimmed.substringBefore('?').substringBefore('#')
        }
    val fileName = decodedPath.substringAfterLast('/')
    return !fileName.endsWith(".mp4", ignoreCase = true)
}

private fun isUsablePlaylistDocument(body: String): Boolean =
    isHlsManifestBody(body) || isDashManifestBody(body)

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
