package cx.miruro.app.data.embed

/** One HTTP resolver that turns an embed page URL into playlists without a WebView. */
internal interface DirectSourceProvider {
    val name: String

    fun supports(embedUrl: String): Boolean

    suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed>
}

/**
 * Ordered registry of direct providers. Unknown hosts are not claimed here, so [MirrorResolver]
 * keeps its WebView fallback for them.
 */
internal object DirectProviders {
    internal val providers: List<DirectSourceProvider> =
        listOf(
            object : DirectSourceProvider {
                override val name: String = "vidrock"

                override fun supports(embedUrl: String): Boolean =
                    VidrockResolver.supports(embedUrl)

                override suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
                    VidrockResolver.resolve(embedUrl).map { directEmbed(it, label) }
            },
            object : DirectSourceProvider {
                override val name: String = "vidy"

                override fun supports(embedUrl: String): Boolean = VidyResolver.supports(embedUrl)

                override suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
                    VidyResolver.resolve(embedUrl, label)
            },
            object : DirectSourceProvider {
                override val name: String = "vidzee"

                override fun supports(embedUrl: String): Boolean = VidzeeResolver.supports(embedUrl)

                override suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
                    VidzeeResolver.resolve(embedUrl, label)
            }
        )

    fun providerFor(embedUrl: String): DirectSourceProvider? =
        providers.firstOrNull { it.supports(embedUrl) }

    fun supports(embedUrl: String): Boolean = providerFor(embedUrl) != null

    suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
        providerFor(embedUrl)?.resolve(embedUrl, label) ?: emptyList()
}
