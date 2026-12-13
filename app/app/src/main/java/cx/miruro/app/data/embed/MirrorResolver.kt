package cx.miruro.app.data.embed

import android.content.Context
import kotlinx.coroutines.CancellationException

/**
 * One mirror in, healthy playlists out. Vidrock pages resolve over HTTP; every other mirror keeps
 * the hidden-WebView path. Either way a playlist is health-checked before it is offered, and the
 * outcome feeds the rank store so the next resolve starts with what worked.
 */
class MirrorResolver(
    private val web: EmbedResolver = EmbedResolver(),
    private val health: StreamHealthCheck = StreamHealthCheck()
) {

    suspend fun sources(context: Context, embedUrl: String, label: String): List<ResolvedEmbed> {
        val candidates =
            try {
                if (VidrockResolver.supports(embedUrl)) {
                    VidrockResolver.resolve(embedUrl)
                        .distinctBy { it.url }
                        .map { stream ->
                            ResolvedEmbed(
                                url = stream.url,
                                headers = emptyMap(),
                                provider = "$label · ${stream.server}"
                            )
                        }
                } else {
                    listOfNotNull(web.resolve(context, embedUrl, label))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }

        if (candidates.isEmpty()) {
            MirrorRankStore.markFailure(embedUrl)
            return emptyList()
        }

        val healthy = health.healthy(candidates)
        if (healthy.isEmpty()) {
            MirrorRankStore.markFailure(embedUrl)
        } else {
            MirrorRankStore.markSuccess(embedUrl)
        }
        return healthy
    }

    suspend fun isHealthy(stream: ResolvedEmbed): Boolean =
        health.isHealthy(stream.url, stream.headers)
}
