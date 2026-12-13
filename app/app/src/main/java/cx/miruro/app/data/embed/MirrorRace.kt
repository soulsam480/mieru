package cx.miruro.app.data.embed

import cx.miruro.app.data.oneshows.EmbedProvider
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs several mirror resolves at once and returns the first healthy one. The winner cancels every
 * other job, so a slow loser cannot keep the caller waiting; the cap only ends a race with no
 * winner yet. A winner that lands just before the cap is still returned.
 */
internal class MirrorRace(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val staggerMs: Long = DEFAULT_STAGGER_MS,
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT
) {
    internal data class Outcome(
        val provider: EmbedProvider,
        val streams: List<ResolvedEmbed>,
        /** Mirrors that answered with no healthy playlist, so the player need not retry them. */
        val failed: Set<String>,
        /** Time from the start of the race to the winning result. */
        val elapsedMs: Long
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun first(
        providers: List<EmbedProvider>,
        resolve: suspend (EmbedProvider) -> List<ResolvedEmbed>
    ): Outcome? = coroutineScope {
        val startedAt = System.currentTimeMillis()
        val winner = CompletableDeferred<Outcome?>()
        val failed = Collections.synchronizedSet(mutableSetOf<String>())
        val permits = Semaphore(maxConcurrent)

        val jobs =
            providers.mapIndexed { index, provider ->
                launch {
                    if (staggerMs > 0L) {
                        delay(minOf(index, maxConcurrent - 1) * staggerMs)
                    }
                    permits.withPermit {
                        val streams =
                            try {
                                resolve(provider)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                emptyList()
                            }
                        if (streams.isEmpty()) {
                            failed += provider.url
                        } else {
                            winner.complete(
                                Outcome(
                                    provider = provider,
                                    streams = streams,
                                    failed = synchronized(failed) { failed.toSet() },
                                    elapsedMs = System.currentTimeMillis() - startedAt
                                )
                            )
                        }
                    }
                }
            }

        launch {
            jobs.joinAll()
            winner.complete(null)
        }

        val outcome =
            withTimeoutOrNull(timeoutMs) { winner.await() }
                ?: if (winner.isCompleted) winner.getCompleted() else null
        coroutineContext.cancelChildren()
        outcome
    }

    init {
        require(maxConcurrent > 0) { "the race needs at least one permit" }
    }

    private companion object {
        const val DEFAULT_MAX_CONCURRENT = 4
        const val DEFAULT_STAGGER_MS = 200L
        const val DEFAULT_TIMEOUT_MS = 30_000L
    }
}
