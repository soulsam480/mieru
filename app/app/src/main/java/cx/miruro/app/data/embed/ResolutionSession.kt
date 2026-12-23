package cx.miruro.app.data.embed

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Session-level cap on one provider. It must exceed the worst-case WebView permit queue plus the
 * slowest host profile and its health inspection; see EmbedHostPolicyTest for the bound.
 */
internal const val PROVIDER_SESSION_TIMEOUT_MS = 180_000L

/** One snapshot of a progressive source-resolution session. */
data class ResolutionState(
    val sources: List<SourceStream> = emptyList(),
    /** Mirrors that have not produced a source yet and have not finished. */
    val pending: List<MirrorSource> = emptyList(),
    /** Mirrors that finished with no healthy source. */
    val failed: List<MirrorSource> = emptyList(),
    val finished: Boolean = false
)

/**
 * Resolves every provider in the background and publishes sources as soon as they are healthy.
 * Unlike the old race, the first winner does not cancel the rest: the caller starts playback on
 * the first emission while this session keeps filling the cache and its [state] with later ones.
 *
 * The session owns its coroutine scope so it survives the detail-to-player handoff. The detail
 * screen cancels it if playback was never opened; the player cancels it when the player is left.
 */
class ResolutionSession(
    private val key: ResolvedPlaybackCache.Key,
    private val caption: String,
    private val providers: List<MirrorSource>,
    private val resolveProvider: suspend (
        provider: MirrorSource,
        onSource: suspend (ResolvedEmbed) -> Unit
    ) -> List<ResolvedEmbed>,
    private val createEntry: Boolean = true,
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val staggerMs: Long = DEFAULT_STAGGER_MS,
    private val providerTimeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val handedOff = AtomicBoolean(false)
    private var cacheInitialized = !createEntry

    private val _state =
        MutableStateFlow(ResolutionState(pending = providers.distinctBy { it.url }))
    val state: StateFlow<ResolutionState> = _state.asStateFlow()

    init {
        require(maxConcurrent > 0) { "a session needs at least one provider slot" }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { run() }
    }

    /** The player now owns the session; a departing detail screen must not cancel it. */
    fun markHandedOff() {
        handedOff.set(true)
    }

    /** Cancels the session even if it was handed off; called when the player is left. */
    fun cancel() {
        scope.cancel()
    }

    /** Cancels only a session playback never claimed; called when the detail screen goes away. */
    fun cancelIfNotHandedOff() {
        if (!handedOff.get()) cancel()
    }

    private suspend fun run() = coroutineScope {
        val permits = Semaphore(maxConcurrent)
        val jobs =
            providers.distinctBy { it.url }.mapIndexed { index, provider ->
                launch {
                    if (staggerMs > 0L && index > 0) {
                        delay(minOf(index, maxConcurrent - 1) * staggerMs)
                    }
                    permits.withPermit { resolveOne(provider) }
                }
            }
        jobs.joinAll()
        synchronized(stateLock) {
            _state.value = _state.value.copy(pending = emptyList(), finished = true)
        }
    }

    private suspend fun resolveOne(provider: MirrorSource) {
        val emitted = AtomicBoolean(false)
        val onSource: suspend (ResolvedEmbed) -> Unit = { embed ->
            if (record(provider, embed)) emitted.set(true)
        }

        val produced =
            try {
                withTimeoutOrNull(providerTimeoutMs) {
                    resolveProvider(provider, onSource)
                } ?: emptyList()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }

        produced.forEach { embed -> record(provider, embed) }

        synchronized(stateLock) {
            val current = _state.value
            val pending = current.pending.filterNot { it.url == provider.url }
            val failed =
                if (emitted.get()) current.failed else current.failed + provider
            _state.value = current.copy(pending = pending, failed = failed)
            ResolvedPlaybackCache.settleOrigin(key, provider.url)
        }
    }

    private fun record(provider: MirrorSource, embed: ResolvedEmbed): Boolean =
        synchronized(stateLock) {
            val current = _state.value
            val stamped =
                if (embed.providerId.isBlank() && provider.id.isNotBlank()) {
                    embed.copy(providerId = provider.id)
                } else {
                    embed
                }
            if (current.sources.any { it.stream.sourceId == stamped.sourceId }) return false
            val source =
                SourceStream(label = stamped.provider, stream = stamped, origin = provider.url)
            commitToCache(source, current.failed)
            _state.value =
                current.copy(
                    sources = current.sources + source,
                    pending = current.pending.filterNot { it.url == provider.url }
                )
            true
        }

    private fun commitToCache(source: SourceStream, failed: List<MirrorSource>) {
        if (!cacheInitialized || ResolvedPlaybackCache.get(key) == null) {
            cacheInitialized = true
            ResolvedPlaybackCache.put(
                key,
                ResolvedPlaybackCache.Hit(
                    sources = listOf(source),
                    caption = caption,
                    untried =
                        providers.filterNot { provider ->
                            provider.url == source.origin ||
                                failed.any { it.url == provider.url }
                        }
                )
            )
        } else {
            ResolvedPlaybackCache.addSource(key, source)
        }
    }

    private companion object {
        const val DEFAULT_MAX_CONCURRENT = 4
        const val DEFAULT_STAGGER_MS = 200L
    }
}
