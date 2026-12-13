package cx.miruro.app.data.embed

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException

/** The seam a detail screen uses to resolve one mirror; a fake can stand in for it in tests. */
interface MirrorSourceResolver {
    suspend fun sources(context: Context, embedUrl: String, label: String): List<ResolvedEmbed>

    suspend fun isHealthy(stream: ResolvedEmbed): Boolean
}

/**
 * One mirror in, healthy playlists out. Vidrock pages resolve over HTTP; every other mirror keeps
 * the hidden-WebView path. A direct failure falls back to the WebView for that URL, so a redeploy
 * that defeats key extraction does not remove the mirror. The outcome feeds the rank store.
 */
class MirrorResolver(
    private val web: EmbedResolver = EmbedResolver(),
    private val health: StreamHealthCheck = StreamHealthCheck()
) : MirrorSourceResolver {

    override suspend fun sources(
        context: Context,
        embedUrl: String,
        label: String
    ): List<ResolvedEmbed> {
        val mirror = hostOf(embedUrl)
        val direct = VidrockResolver.supports(embedUrl)
        logD("mirror=$mirror choice=${if (direct) "direct" else "web"}")

        var candidates = if (direct) {
            directSources(
                embedUrl,
                label
            )
        } else {
            webSources(context, embedUrl, label)
        }
        var healthy = healthCheck(mirror, candidates)

        // Direct can return nothing or only dead hosts. The embed page is still worth a try.
        if (healthy.isEmpty() && direct) {
            logW("mirror=$mirror direct produced no healthy playlist, falling back to web")
            candidates = webSources(context, embedUrl, label)
            healthy = healthCheck(mirror, candidates)
        }

        if (healthy.isEmpty()) {
            logW("mirror=$mirror resolved nothing")
            MirrorRankStore.markFailure(embedUrl)
            return emptyList()
        }
        MirrorRankStore.markSuccess(embedUrl)
        return healthy
    }

    override suspend fun isHealthy(stream: ResolvedEmbed): Boolean =
        health.isHealthy(stream.url, stream.headers)

    private suspend fun directSources(embedUrl: String, label: String): List<ResolvedEmbed> = try {
        VidrockResolver.resolve(embedUrl)
            .distinctBy { it.url }
            .map { stream ->
                ResolvedEmbed(
                    url = stream.url,
                    headers = emptyMap(),
                    provider = "$label · ${stream.server}"
                )
            }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        logW("mirror=${hostOf(embedUrl)} direct failed", error)
        emptyList()
    }

    private suspend fun webSources(
        context: Context,
        embedUrl: String,
        label: String
    ): List<ResolvedEmbed> = try {
        listOfNotNull(web.resolve(context, embedUrl, label))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        logW("mirror=${hostOf(embedUrl)} web failed", error)
        emptyList()
    }

    private suspend fun healthCheck(
        mirror: String,
        candidates: List<ResolvedEmbed>
    ): List<ResolvedEmbed> {
        if (candidates.isEmpty()) return emptyList()
        val healthy =
            try {
                health.healthy(candidates)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                logW("mirror=$mirror health check failed", error)
                emptyList()
            }
        val dead = candidates.filterNot { candidate -> healthy.any { it.url == candidate.url } }
        logD(
            "mirror=$mirror health=${healthy.size}/${candidates.size}" +
                if (dead.isEmpty()) "" else " dead=${dead.joinToString(",") { hostOf(it.url) }}"
        )
        return healthy
    }

    private fun hostOf(url: String): String =
        url.substringAfter("//").substringBefore('/').ifBlank { url }

    /** Local unit tests have no Android logger; logging must never affect a resolve. */
    private fun logD(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logW(message: String, error: Throwable? = null) {
        runCatching {
            if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
        }
    }

    private companion object {
        const val TAG = "MirrorResolver"
    }
}
