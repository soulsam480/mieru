package cx.miruro.app.data.embed

import cx.miruro.app.data.EMBED_SERVER
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import kotlinx.serialization.Serializable

/**
 * Stable source identity across episodes: the outer provider, its inner server, and optionally the
 * quality the viewer picked. Signed per-episode URLs, origins and display labels are deliberately
 * left out so the same provider/server can be matched on the next episode.
 */
@Serializable
data class SourceSelector(
    val providerKey: String,
    val serverKey: String = EMBED_SERVER,
    val quality: String = ""
) {
    /** True when this selector names the same outer provider as [providerId]/[providerDisplay]. */
    fun matchesProvider(providerId: String, providerDisplay: String): Boolean {
        val wanted = normalizeProviderKey(providerKey)
        if (wanted.isEmpty()) return false
        val id = normalizeProviderKey(providerId)
        val label = normalizeProviderKey(outerProviderLabel(providerDisplay))
        return wanted == id || wanted == label
    }

    fun matchesProvider(mirror: MirrorSource): Boolean = matchesProvider(mirror.id, mirror.label)

    /** Provider and inner server match. Quality is only a tie-break, never identity. */
    fun matches(stream: ResolvedEmbed): Boolean = matches(identity(stream))

    fun matches(stream: ResolvedStream): Boolean = matches(identity(stream))

    /**
     * Lower is better: 0 for the exact provider/server (and quality when it was set), 1 for the
     * same provider/server with another quality, 2 for the same provider on another server, 3 for
     * any other source.
     */
    fun rank(stream: ResolvedEmbed): Int = rank(identity(stream))

    fun rank(stream: ResolvedStream): Int = rank(identity(stream))

    private fun matches(identity: StreamIdentity): Boolean =
        matchesProvider(identity.providerId, identity.provider) &&
            normalizeServerKey(identity.server) == normalizeServerKey(serverKey)

    private fun rank(identity: StreamIdentity): Int {
        if (!matchesProvider(identity.providerId, identity.provider)) return 3
        if (normalizeServerKey(identity.server) != normalizeServerKey(serverKey)) return 2
        val wantedQuality = normalizeQualityKey(quality)
        if (wantedQuality.isEmpty()) return 0
        val candidateQuality =
            normalizeQualityKey(
                identity.quality.ifBlank { providerTrailingQuality(identity.provider) }
            )
        return if (candidateQuality == wantedQuality) 0 else 1
    }

    companion object {
        fun from(option: StreamOption): SourceSelector = from(option.stream)

        fun from(stream: ResolvedStream): SourceSelector = SourceSelector(
            providerKey = providerKeyOf(stream.providerId, stream.provider),
            serverKey = normalizeServerKey(stream.server),
            quality =
                normalizeQualityKey(
                    stream.quality.ifBlank { providerTrailingQuality(stream.provider) }
                )
        )

        fun from(stream: ResolvedEmbed): SourceSelector = SourceSelector(
            providerKey = providerKeyOf(stream.providerId, stream.provider),
            serverKey = normalizeServerKey(stream.server),
            quality =
                normalizeQualityKey(
                    stream.quality.ifBlank { providerTrailingQuality(stream.provider) }
                )
        )
    }
}

/** Best option matching [selector], preferring the quality tie-break and then list order. */
internal fun bestMatchingOptionIndex(
    options: List<StreamOption>,
    selector: SourceSelector,
    eligible: (StreamOption) -> Boolean = { true }
): Int? = options.withIndex()
    .filter { (_, option) -> eligible(option) && selector.matches(option.stream) }
    .minWithOrNull(
        compareBy({ (_, option) -> selector.rank(option.stream) }, { (index, _) -> index })
    )
    ?.index

/** The outer provider label in a display provider such as "Main 5 · Atlas · 720p". */
internal fun outerProviderLabel(provider: String): String =
    provider.substringBefore(" · ").substringBefore("·").trim()

/** "MAIN_5", "Main 5" and "main-5" normalize to the same stable provider key. */
internal fun normalizeProviderKey(raw: String): String =
    raw.trim().lowercase().filter { it.isLetterOrDigit() }

internal fun normalizeServerKey(raw: String): String =
    raw.trim().lowercase().ifBlank { EMBED_SERVER }

internal fun normalizeQualityKey(raw: String): String = raw.trim().lowercase()

private fun providerKeyOf(providerId: String, providerDisplay: String): String =
    normalizeProviderKey(providerId.ifBlank { outerProviderLabel(providerDisplay) })

private fun providerTrailingQuality(provider: String): String {
    val parts = provider.split(" · ")
    if (parts.size < 2) return ""
    val last = parts.last().trim()
    return parseResolution(last)?.first.orEmpty()
}

private data class StreamIdentity(
    val providerId: String,
    val provider: String,
    val server: String,
    val quality: String
)

private fun identity(stream: ResolvedEmbed): StreamIdentity =
    StreamIdentity(stream.providerId, stream.provider, stream.server, stream.quality)

private fun identity(stream: ResolvedStream): StreamIdentity =
    StreamIdentity(stream.providerId, stream.provider, stream.server, stream.quality)
