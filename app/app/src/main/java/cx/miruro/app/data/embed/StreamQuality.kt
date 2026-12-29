package cx.miruro.app.data.embed

import cx.miruro.app.data.ResolvedStream
import java.net.URI
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A resolution a source advertises. HLS master variants carry dimensions and bandwidth; entries
 * from a JSON quality list also carry the [url] that serves that quality.
 */
@Serializable
data class StreamQuality(
    val label: String,
    val url: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Int = 0
) {
    val tier: String? get() = qualityTier(height)

    val displayLabel: String get() = qualityDisplay(label, height)
}

/** One `#EXT-X-STREAM-INF` rendition with its URI resolved against the master's URL. */
data class HlsVariant(val url: String, val width: Int, val height: Int, val bandwidth: Int) {
    val label: String
        get() = qualityLabel(height).ifBlank { qualityBitrateLabel(bandwidth).orEmpty() }

    fun toQuality(): StreamQuality =
        StreamQuality(label = label, width = width, height = height, bitrate = bandwidth)
}

internal fun qualityLabel(height: Int): String = when {
    height >= ULTRA_HD_HEIGHT -> "4K"
    height > 0 -> "${height}p"
    else -> ""
}

internal fun qualityTier(height: Int): String? = when {
    height >= ULTRA_HD_HEIGHT -> "Ultra HD"
    height >= 1080 -> "Full HD"
    height >= 720 -> "HD"
    else -> null
}

/** Fallback quality text when a rendition carries a bitrate but no resolution. */
internal fun qualityBitrateLabel(bitrate: Int): String? = when {
    bitrate <= 0 -> null
    bitrate >= 1_000_000 -> String.format(Locale.US, "%.1f Mbps", bitrate / 1_000_000.0)
    bitrate >= 1_000 -> "${bitrate / 1_000} kbps"
    else -> "$bitrate bps"
}

internal fun qualityDisplay(label: String, height: Int = 0): String {
    val tier = qualityTier(height) ?: return label
    return if (label.isBlank()) tier else "$label · $tier"
}

internal fun qualityDisplayLabel(label: String, height: Int): String {
    val tier = qualityTier(height) ?: return label
    return if (label.contains(tier, ignoreCase = true)) label else "$label · $tier"
}

/** True for an "Auto" / "Auto HLS" style label that represents adaptive playback, not a format. */
internal fun isAutoQualityLabel(label: String): Boolean {
    val text = label.trim()
    if (text.isEmpty()) return false
    val lower = text.lowercase()
    return lower == "auto" ||
        lower.startsWith("auto ") ||
        lower.startsWith("auto-") ||
        (parseResolution(text) == null && lower.contains("auto"))
}

/** Resolution labels whose URLs are available as options; blank URLs are HLS master variants. */
internal fun availableResolutionLabels(
    qualities: List<StreamQuality>,
    availableUrls: Set<String>
): List<String> = qualities
    .filter { quality ->
        quality.label.isNotBlank() &&
            !isAutoQualityLabel(quality.label) &&
            (quality.url.isBlank() || quality.url in availableUrls)
    }
    .map { it.label }
    .distinct()

internal fun sourceSupportingText(
    stream: ResolvedStream,
    subtitleCount: Int,
    availableUrls: Set<String> = emptySet()
): String = buildList {
    if (stream.flag.isNotBlank()) add(stream.flag)
    if (stream.language.isNotBlank()) add(stream.language)
    val resolutions = availableResolutionLabels(stream.qualities, availableUrls)
    if (resolutions.isNotEmpty()) {
        add(resolutions.joinToString(" / "))
    } else if (stream.quality.isNotBlank()) {
        add(stream.quality)
    }
    add(
        when (subtitleCount) {
            0 -> "no subtitles"
            1 -> "1 subtitle track"
            else -> "$subtitleCount subtitle tracks"
        }
    )
}.joinToString(" · ")

/** Parses "1920x1080", "1080p", "1080", "4K" and "UHD" into a display label and height. */
internal fun parseResolution(raw: String): Pair<String, Int>? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val lower = text.lowercase()
    if (lower.contains("4k") || lower.contains("uhd") || lower.contains("ultra")) {
        return qualityLabel(ULTRA_HD_HEIGHT) to ULTRA_HD_HEIGHT
    }
    DIMENSIONS.find(text)?.let { match ->
        val height = match.groupValues[2].toIntOrNull() ?: return@let
        if (height > 0) return qualityLabel(height) to height
    }
    DIGITS.find(text)?.let { match ->
        val height = match.groupValues[1].toIntOrNull() ?: return@let
        if (height in 144..4320) return qualityLabel(height) to height
    }
    return null
}

/**
 * Reads `#EXT-X-STREAM-INF` renditions from an HLS master. Attribute order and quoted values with
 * commas are tolerated, and each variant URI is resolved against [baseUrl].
 */
internal fun parseHlsVariants(playlist: String, baseUrl: String): List<HlsVariant> {
    val lines = playlist.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val variants = ArrayList<HlsVariant>()
    var index = 0
    while (index < lines.size) {
        val line = lines[index].trim()
        if (!line.startsWith(STREAM_INF, ignoreCase = true)) {
            index += 1
            continue
        }
        val attributes = parseHlsAttributes(line.substringAfter(':', ""))
        var uriIndex = index + 1
        var uri: String? = null
        while (uriIndex < lines.size) {
            val candidate = lines[uriIndex].trim()
            if (candidate.isEmpty()) {
                uriIndex += 1
                continue
            }
            if (candidate.startsWith("#")) {
                // Too many tags between the stream tag and its URI; stop here rather than
                // attributing the next rendition's URI to this one.
                break
            }
            uri = candidate
            break
        }
        if (uri != null) {
            val resolved = resolveUrl(baseUrl, uri)
            if (resolved != null) {
                val resolution = attributes["RESOLUTION"].orEmpty()
                val dimensions = DIMENSIONS.find(resolution)
                val width = dimensions?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val height = dimensions?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val bandwidth = attributes["BANDWIDTH"]?.toIntOrNull() ?: 0
                variants += HlsVariant(resolved, width, height, bandwidth)
            }
        }
        index = if (uriIndex > index) uriIndex + 1 else index + 1
    }
    return variants
}

internal fun parseHlsQualities(playlist: String, baseUrl: String): List<StreamQuality> =
    parseHlsVariants(playlist, baseUrl)
        .map { it.toQuality() }
        .filter { it.label.isNotBlank() }

/** `EXT-X-STREAM-INF` attribute parsing: quoted values may contain commas. */
internal fun parseHlsAttributes(raw: String): Map<String, String> {
    val attributes = LinkedHashMap<String, String>()
    var index = 0
    while (index < raw.length) {
        while (index < raw.length && (raw[index] == ',' || raw[index].isWhitespace())) index += 1
        if (index >= raw.length) break
        val keyStart = index
        while (index < raw.length && raw[index] != '=' && raw[index] != ',') index += 1
        val key = raw.substring(keyStart, index).trim().uppercase()
        if (index >= raw.length || raw[index] != '=') {
            if (key.isNotEmpty()) attributes[key] = ""
            if (index < raw.length) index += 1
            continue
        }
        index += 1
        val value: String
        if (index < raw.length && raw[index] == '"') {
            index += 1
            val valueStart = index
            while (index < raw.length && raw[index] != '"') index += 1
            value = raw.substring(valueStart, index)
            if (index < raw.length) index += 1
        } else {
            val valueStart = index
            while (index < raw.length && raw[index] != ',') index += 1
            value = raw.substring(valueStart, index).trim()
        }
        if (key.isNotEmpty()) attributes[key] = value
    }
    return attributes
}

/** Resolves an absolute, root-relative, protocol-relative or relative URI against [baseUrl]. */
internal fun resolveUrl(baseUrl: String, reference: String): String? {
    val trimmed = reference.trim()
    if (trimmed.isEmpty()) return null
    return runCatching {
        if (baseUrl.isBlank()) {
            trimmed.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        } else {
            URI(baseUrl).resolve(trimmed).toString().takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            }
        }
    }.getOrNull()
}

private val qualityJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * Parses vidrock's player JSON quality list: `[{"resolution":"1080p","url":"https://..."}]`.
 * Invalid entries and malformed or empty bodies yield an empty list.
 */
internal fun parseJsonQualities(body: String, baseUrl: String = ""): List<StreamQuality> {
    val trimmed = body.trim()
    if (!trimmed.startsWith("[")) return emptyList()
    val array =
        runCatching { qualityJson.parseToJsonElement(trimmed) as? JsonArray }.getOrNull()
            ?: return emptyList()
    val entries = ArrayList<StreamQuality>()
    array.forEachIndexed { index, element ->
        val obj = element as? JsonObject ?: return@forEachIndexed
        val rawUrl = (obj["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (rawUrl.isEmpty()) return@forEachIndexed
        val url =
            if (baseUrl.isBlank()) {
                rawUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            } else {
                resolveUrl(baseUrl, rawUrl)
            }
        if (url.isNullOrBlank()) return@forEachIndexed
        val rawResolution =
            (obj["resolution"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?: (obj["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val parsed = parseResolution(rawResolution)
        val label =
            parsed?.first?.takeIf { it.isNotBlank() }
                ?: rawResolution.ifBlank { "Quality ${index + 1}" }
        val width =
            DIMENSIONS.find(rawResolution)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val height = parsed?.second ?: 0
        entries += StreamQuality(label = label, url = url, width = width, height = height)
    }
    return entries.distinctBy { it.url }
}

private const val ULTRA_HD_HEIGHT = 2160
private const val STREAM_INF = "#EXT-X-STREAM-INF"
private val DIMENSIONS = Regex("(\\d{3,4})\\s*[xX×]\\s*(\\d{3,4})")
private val DIGITS = Regex("(\\d{3,4})")
