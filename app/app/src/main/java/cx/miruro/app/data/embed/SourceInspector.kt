package cx.miruro.app.data.embed

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Inspects one resolved stream URL. A plain non-JSON response is health-checked and gets its HLS
 * master variants as metadata. A JSON quality list is expanded into one source per healthy entry,
 * with every entry's URL health-checked on its own and emitted as soon as it passes. A JSON-like
 * response that cannot be parsed yields no source rather than a bogus stream.
 */
internal suspend fun inspectEmbed(
    candidate: ResolvedEmbed,
    onHealthy: suspend (ResolvedEmbed) -> Unit = {},
    probe: suspend (ResolvedEmbed) -> StreamProbe
): List<ResolvedEmbed> = coroutineScope {
    val first = probe(candidate)
    if (!looksLikeJsonQualityList(first)) {
        if (!first.healthy) return@coroutineScope emptyList()
        val source = candidate.withHlsQualities(first.prefix)
        onHealthy(source)
        return@coroutineScope listOf(source)
    }

    val qualities = parseJsonQualities(first.prefix, candidate.url)
    if (qualities.isEmpty()) return@coroutineScope emptyList()

    val labelled = uniqueQualityLabels(qualities)
    val healthy = arrayOfNulls<ResolvedEmbed>(labelled.size)
    val permits = Semaphore(MAX_JSON_QUALITY_CONCURRENCY)
    val jobs =
        labelled.mapIndexed { index, quality ->
            launch {
                permits.withPermit {
                    val entry = candidate.copy(url = quality.url, quality = quality.label)
                    if (probe(entry).healthy) {
                        val source =
                            candidate.copy(
                                url = quality.url,
                                provider = qualityProviderLabel(candidate.provider, quality.label),
                                quality = quality.label,
                                qualities = labelled
                            )
                        healthy[index] = source
                        onHealthy(source)
                    }
                }
            }
        }
    jobs.joinAll()
    healthy.filterNotNull().toList()
}

class SourceInspector(private val health: StreamHealthCheck = StreamHealthCheck()) {
    suspend fun inspect(
        candidate: ResolvedEmbed,
        onHealthy: suspend (ResolvedEmbed) -> Unit = {}
    ): List<ResolvedEmbed> =
        inspectEmbed(candidate, onHealthy) { embed -> health.probe(embed.url, embed.headers) }
}

private fun looksLikeJsonQualityList(probe: StreamProbe): Boolean {
    val contentType = probe.contentType?.lowercase().orEmpty()
    if (contentType.contains("json")) return true
    val trimmed = probe.prefix.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    return trimmed.startsWith("[")
}

private fun ResolvedEmbed.withHlsQualities(playlist: String): ResolvedEmbed {
    if (qualities.isNotEmpty()) return this
    val parsed = parseHlsQualities(playlist, url)
    return if (parsed.isEmpty()) this else copy(qualities = parsed)
}

internal fun qualityProviderLabel(base: String, label: String): String {
    if (label.isBlank() || base.contains(label, ignoreCase = true)) return base
    return "$base · $label"
}

internal fun uniqueQualityLabels(entries: List<StreamQuality>): List<StreamQuality> {
    val counts = HashMap<String, Int>()
    return entries.map { quality ->
        val base = quality.label.ifBlank { "Quality" }
        val count = (counts[base] ?: 0) + 1
        counts[base] = count
        if (count == 1) quality else quality.copy(label = "$base ($count)")
    }
}

private const val MAX_JSON_QUALITY_CONCURRENCY = 6
