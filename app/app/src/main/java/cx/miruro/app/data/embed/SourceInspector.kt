package cx.miruro.app.data.embed

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Inspects one resolved stream URL. A plain playlist is health-checked and gets its HLS master
 * variants as metadata. A JSON quality list is expanded into one source per healthy entry, with
 * every entry's URL health-checked on its own.
 */
internal suspend fun inspectEmbed(
    candidate: ResolvedEmbed,
    probe: suspend (ResolvedEmbed) -> StreamProbe
): List<ResolvedEmbed> = coroutineScope {
    val first = probe(candidate)
    val qualities =
        if (looksLikeJsonQualityList(first)) {
            parseJsonQualities(first.prefix, candidate.url)
        } else {
            emptyList()
        }

    if (qualities.isEmpty()) {
        // Not a JSON list, or malformed/empty JSON: fall back to treating the URL as one stream.
        return@coroutineScope if (first.healthy) {
            listOf(candidate.withHlsQualities(first.prefix))
        } else {
            emptyList()
        }
    }

    val checked =
        qualities
            .map { quality ->
                async {
                    val entry = candidate.copy(url = quality.url, quality = quality.label)
                    quality to probe(entry).healthy
                }
            }
            .awaitAll()
            .filter { it.second }
    if (checked.isEmpty()) return@coroutineScope emptyList()

    val labelled = uniqueQualityLabels(checked.map { it.first })
    checked.mapIndexed { index, _ ->
        val quality = labelled[index]
        candidate.copy(
            url = quality.url,
            provider = qualityProviderLabel(candidate.provider, quality.label),
            quality = quality.label,
            qualities = labelled
        )
    }
}

class SourceInspector(private val health: StreamHealthCheck = StreamHealthCheck()) {
    suspend fun inspect(candidate: ResolvedEmbed): List<ResolvedEmbed> =
        inspectEmbed(candidate) { embed -> health.probe(embed.url, embed.headers) }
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

private fun qualityProviderLabel(base: String, label: String): String {
    if (label.isBlank() || base.contains(label, ignoreCase = true)) return base
    return "$base · $label"
}

private fun uniqueQualityLabels(entries: List<StreamQuality>): List<StreamQuality> {
    val counts = HashMap<String, Int>()
    return entries.map { quality ->
        val base = quality.label.ifBlank { "Quality" }
        val count = (counts[base] ?: 0) + 1
        counts[base] = count
        if (count == 1) quality else quality.copy(label = "$base ($count)")
    }
}
