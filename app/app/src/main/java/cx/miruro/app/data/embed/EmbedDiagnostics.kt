package cx.miruro.app.data.embed

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val MAX_FRAME_DIAGNOSTIC_URLS = 32
internal const val MAX_DIAGNOSTIC_LABEL_CHARS = 48

private val STATIC_ASSET_EXTENSIONS =
    listOf(
        ".js",
        ".css",
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".webp",
        ".svg",
        ".ico",
        ".woff",
        ".woff2",
        ".ttf",
        ".map"
    )

/** Scheme, host and path only; query, fragment and tokens are never included. */
internal fun urlShape(url: String): String? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.scheme != "http" && parsed.scheme != "https") return null
    val path = parsed.encodedPath.ifBlank { "/" }
    return "${parsed.scheme}://${parsed.host}$path"
}

/** A subframe request worth logging: extensionless documents/APIs/manifests, no static assets. */
internal fun frameDiagnosticUrl(url: String): String? {
    val shape = urlShape(url) ?: return null
    val path = shape.substringAfter("://").substringAfter('/', "")
    if (path.isEmpty()) return shape
    val lower = path.lowercase()
    if (STATIC_ASSET_EXTENSIONS.any { lower.endsWith(it) }) return null
    return shape
}

/** Returns each unique sanitized URL shape once until the bounded limit is reached. */
internal class FrameDiagnosticLog(private val limit: Int = MAX_FRAME_DIAGNOSTIC_URLS) {
    private val seen = LinkedHashSet<String>()

    fun record(url: String): String? {
        val shape = frameDiagnosticUrl(url) ?: return null
        if (shape in seen) return null
        if (seen.size >= limit) return null
        seen += shape
        return shape
    }
}

private val LABEL_WHITESPACE = Regex("[\\r\\n\\t]+")

internal fun diagnosticLabel(label: String?): String =
    label.orEmpty().replace(LABEL_WHITESPACE, " ").trim().take(MAX_DIAGNOSTIC_LABEL_CHARS)

internal fun optionDiagnosticLine(index: Int, label: String?, targetUrl: String?): String {
    val safeLabel = diagnosticLabel(label).ifBlank { "option-${index + 1}" }
    val target = targetUrl?.let(::urlShape) ?: "unknown"
    return "premium option index=$index label=$safeLabel target=$target"
}
