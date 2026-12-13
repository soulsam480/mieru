package cx.miruro.app.data.embed

import cx.miruro.app.data.oneshows.EmbedProvider
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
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
 * Runs several mirror resolves at once and returns the first healthy one. Once a winner lands, the
 * other jobs are cancelled and the race returns. Cooperative losers (the real HTTP and WebView
 * resolvers) cancel promptly; a loser with non-cancellable cleanup can still delay the return. The
 * cap only ends a race with no winner, and a winner completed at the cap boundary is read back
 * instead of discarded.
 *
 * [awaitWinner] is injectable so the cap-boundary branch can be tested without a timing race.
 */
internal class MirrorRace(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val staggerMs: Long = DEFAULT_STAGGER_MS,
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val awaitWinner: suspend (Deferred<Outcome?>) -> Outcome? = { winner ->
        withTimeoutOrNull(timeoutMs) { winner.await() }
    }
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
            awaitWinner(winner) ?: if (winner.isCompleted) winner.getCompleted() else null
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
