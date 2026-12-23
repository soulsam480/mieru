package cx.miruro.app.ui.media

import android.content.Context
import android.util.Log
import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.DirectProviders
import cx.miruro.app.data.embed.MirrorRankStore
import cx.miruro.app.data.embed.MirrorResolver
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.MirrorSourceResolver
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolutionState
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.chooseCachedHit
import cx.miruro.app.data.embed.episodeCaption
import cx.miruro.app.data.oneshows.EmbedProvider
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.subtitles.OpenSubtitles
import cx.miruro.app.data.subtitles.SubtitleRefresh
import cx.miruro.app.data.subtitles.mergeSubtitleRefresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What one playback resolution produced for the detail screen or player. */
internal data class ResolvedPlayback(
    val key: ResolvedPlaybackCache.Key,
    val caption: String,
    val season: Int,
    val episode: Int,
    val startMs: Long,
    val sources: List<SourceStream>,
    val untried: List<MirrorSource>,
    val session: ResolutionSession?,
    val subtitles: List<Subtitle>,
    /** Source identities proven healthy now; cached dead URLs stay out of auto-promotion. */
    val healthySourceIds: Set<String> = emptySet()
) {
    val stream: ResolvedEmbed? get() = sources.firstOrNull()?.stream
}

private data class HealthyHit(val hit: ResolvedPlaybackCache.Hit, val healthySourceIds: Set<String>)

/**
 * Shared 1waves playback resolution for the detail screen and the player: cache hits with health
 * checks, fresh progressive sessions, subtitles and the preferred-source ordering used when
 * navigating between episodes. The first healthy source still starts playback immediately.
 */
internal class PlaybackResolver(
    private val scope: CoroutineScope,
    private val api: OneShowsApi,
    val mediaId: String,
    private val kind: MediaKind,
    private val mirrors: MirrorSourceResolver = MirrorResolver(),
    private val firstSourceTimeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS,
    private val staggerMs: Long = STAGGER_MS,
    private val maxConcurrent: Int = MAX_CONCURRENT,
    private val providerTimeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS
) {
    private var imdbIdCache: String? = null
    private var activeSession: ResolutionSession? = null
    private val subtitleRefresh =
        SubtitleRefresh(scope) { season, episode -> subtitlesFor(season, episode) }

    fun cancelActive() {
        activeSession?.cancel()
        activeSession = null
    }

    fun cancelIfNotHandedOff() {
        activeSession?.cancelIfNotHandedOff()
    }

    fun resolve(
        context: Context,
        season: Int,
        episode: Int,
        startMs: Long = 0L,
        preferred: SourceSelector? = null,
        onPublish: (ResolvedPlayback) -> Unit,
        onSubtitles: (ResolvedPlaybackCache.Key, Int, Int, List<Subtitle>) -> Unit =
            { _, _, _, _ ->
            },
        onFailure: (String) -> Unit
    ): Job {
        val startedAt = System.currentTimeMillis()
        val key = ResolvedPlaybackCache.Key(mediaId, kind.name, season, episode)
        val cached = ResolvedPlaybackCache.get(key)

        activeSession?.cancel()
        activeSession = null

        return scope.launch {
            try {
                if (cached != null && cached.sources.isNotEmpty()) {
                    val hit = healthyCached(key, cached, preferred)
                    if (hit != null) {
                        val latest = ResolvedPlaybackCache.get(key)?.subtitles
                        val freshHit =
                            if (latest != null && latest != hit.hit.subtitles) {
                                hit.hit.copy(subtitles = latest)
                            } else {
                                hit.hit
                            }
                        publishCached(
                            context = context,
                            key = key,
                            hit = freshHit,
                            healthySourceIds = hit.healthySourceIds,
                            season = season,
                            episode = episode,
                            startMs = startMs,
                            startedAt = startedAt,
                            preferred = preferred,
                            onPublish = onPublish,
                            onSubtitles = onSubtitles
                        )
                        return@launch
                    }
                }
                resolveFresh(
                    context = context,
                    key = key,
                    season = season,
                    episode = episode,
                    startMs = startMs,
                    startedAt = startedAt,
                    preferred = preferred,
                    onPublish = onPublish,
                    onSubtitles = onSubtitles,
                    onFailure = onFailure
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                onFailure(error.message ?: "No mirror returned a playlist")
            }
        }
    }

    /** Cached URLs expire too: offer every cached source, healthy ones first in rank order. */
    private suspend fun healthyCached(
        key: ResolvedPlaybackCache.Key,
        hit: ResolvedPlaybackCache.Hit,
        preferred: SourceSelector?
    ): HealthyHit? {
        val ranked = hit.sources.sortedBy { MirrorRankStore.sortKey(it.origin) }
        val checked: List<Pair<SourceStream, Boolean>> =
            coroutineScope {
                val scope = this
                ranked
                    .map { source -> scope.async { source to mirrors.isHealthy(source.stream) } }
                    .awaitAll()
            }

        checked.filterNot { it.second }.forEach { (source, _) ->
            MirrorRankStore.markFailure(source.origin)
            ResolvedPlaybackCache.demoteSource(key, source.stream.sourceId)
        }

        val choice = chooseCachedHit(checked, preferred)
        val winner = choice.winner
        if (winner == null) {
            ResolvedPlaybackCache.remove(key)
            return null
        }
        MirrorRankStore.markSuccess(winner.origin)
        val healthyIds =
            checked.filter { it.second }.mapTo(LinkedHashSet()) { it.first.stream.sourceId }
        return HealthyHit(hit.copy(sources = choice.ordered), healthyIds)
    }

    private suspend fun publishCached(
        context: Context,
        key: ResolvedPlaybackCache.Key,
        hit: ResolvedPlaybackCache.Hit,
        healthySourceIds: Set<String>,
        season: Int,
        episode: Int,
        startMs: Long,
        startedAt: Long,
        preferred: SourceSelector?,
        onPublish: (ResolvedPlayback) -> Unit,
        onSubtitles: (ResolvedPlaybackCache.Key, Int, Int, List<Subtitle>) -> Unit
    ) {
        logD(
            "cache hit sources=${hit.sources.size} untried=${hit.untried.size} " +
                "+${System.currentTimeMillis() - startedAt}ms"
        )
        val session =
            startSession(
                context,
                key,
                hit.caption,
                orderMirrors(hit.untried, preferred),
                createEntry = false
            )
        onPublish(
            ResolvedPlayback(
                key = key,
                caption = hit.caption,
                season = season,
                episode = episode,
                startMs = startMs,
                sources = hit.sources,
                untried = hit.untried,
                session = session,
                subtitles = hit.subtitles,
                healthySourceIds = healthySourceIds
            )
        )
        // Cached tracks stay usable immediately; a background lookup fills or refreshes them.
        refreshSubtitles(key, season, episode, onSubtitles)
    }

    private suspend fun resolveFresh(
        context: Context,
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        startMs: Long,
        startedAt: Long,
        preferred: SourceSelector?,
        onPublish: (ResolvedPlayback) -> Unit,
        onSubtitles: (ResolvedPlaybackCache.Key, Int, Int, List<Subtitle>) -> Unit,
        onFailure: (String) -> Unit
    ) {
        // Subtitles do not depend on the mirrors, so they load while the session runs.
        val subtitles = subtitleRefresh.load(key, season, episode)
        try {
            val providers =
                try {
                    api.embedProviders(mediaId, kind, season, episode)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            if (providers.isNullOrEmpty()) {
                failResolve("No mirrors found", onFailure)
                return
            }

            val ordered =
                orderEmbedProviders(
                    providers = providers,
                    preferred = preferred,
                    directSupported = { DirectProviders.supports(it) },
                    hostRank = { MirrorRankStore.sortKey(it) }
                )
            val caption = episodeCaption(kind.name, season, episode)
            val session =
                startSession(
                    context = context,
                    key = key,
                    caption = caption,
                    providers =
                        ordered.map { MirrorSource(label = it.label, url = it.url, id = it.id) },
                    createEntry = true
                )
            if (session == null) {
                failResolve("No mirror returned a playlist", onFailure)
                return
            }
            val snapshot =
                when (val wait = awaitFirstSource(session, firstSourceTimeoutMs)) {
                    is FirstSourceWait.Found -> wait.snapshot

                    FirstSourceWait.TimedOut -> {
                        logW(
                            "no mirror returned a playlist within ${firstSourceTimeoutMs}ms " +
                                "(${System.currentTimeMillis() - startedAt}ms from tap)"
                        )
                        failResolve("No mirror returned a playlist", onFailure)
                        return
                    }

                    FirstSourceWait.FinishedEmpty -> {
                        logW(
                            "all mirrors settled with no playlist after " +
                                "${System.currentTimeMillis() - startedAt}ms"
                        )
                        failResolve("No mirror returned a playlist", onFailure)
                        return
                    }
                }
            logD(
                "winner=${snapshot.sources.first().label} " +
                    "+${System.currentTimeMillis() - startedAt}ms from tap"
            )

            val cachedHit = ResolvedPlaybackCache.get(key)
            val hit =
                cachedHit
                    ?: ResolvedPlaybackCache.Hit(
                        sources = snapshot.sources,
                        caption = caption,
                        untried =
                            ordered
                                .filterNot { provider ->
                                    snapshot.sources.any { it.origin == provider.url }
                                }
                                .map {
                                    MirrorSource(label = it.label, url = it.url, id = it.id)
                                }
                    )
            onPublish(
                ResolvedPlayback(
                    key = key,
                    caption = hit.caption,
                    season = season,
                    episode = episode,
                    startMs = startMs,
                    sources = hit.sources,
                    untried = hit.untried,
                    session = session,
                    subtitles = hit.subtitles,
                    healthySourceIds = hit.sources.mapTo(LinkedHashSet()) { it.stream.sourceId }
                )
            )

            val tracks =
                try {
                    subtitles.await()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    emptyList()
                }
            applySubtitles(key, season, episode, tracks, onSubtitles)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            failResolve(error.message ?: "No mirror returned a playlist", onFailure)
        } finally {
            if (subtitles.isActive) subtitles.cancel()
        }
    }

    private fun startSession(
        context: Context,
        key: ResolvedPlaybackCache.Key,
        caption: String,
        providers: List<MirrorSource>,
        createEntry: Boolean
    ): ResolutionSession? {
        val distinct = providers.distinctBy { it.url }
        if (distinct.isEmpty()) return null
        val session =
            ResolutionSession(
                key = key,
                caption = caption,
                providers = distinct,
                resolveProvider = { provider, emit ->
                    mirrors.streamSources(context, provider.url, provider.label, emit)
                },
                createEntry = createEntry,
                maxConcurrent = maxConcurrent,
                staggerMs = staggerMs,
                providerTimeoutMs = providerTimeoutMs
            )
        activeSession = session
        session.start()
        return session
    }

    /** IMDb id first, then every track OpenSubtitles has for this episode. */
    private suspend fun subtitlesFor(season: Int, episode: Int): List<Subtitle> {
        val imdb =
            imdbIdCache ?: api.imdbId(mediaId, kind)?.also { imdbIdCache = it }
                ?: return emptyList()
        val forEpisode = if (kind == MediaKind.MOVIE) null else episode
        val tracks =
            OpenSubtitles.search(
                imdbId = imdb,
                season = if (kind == MediaKind.MOVIE) null else season,
                episode = forEpisode
            )
        return tracks
    }

    /** Starts a shared background subtitle lookup; a second call for the same key reuses it. */
    private fun refreshSubtitles(
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        onSubtitles: (ResolvedPlaybackCache.Key, Int, Int, List<Subtitle>) -> Unit
    ) {
        subtitleRefresh.refresh(key, season, episode) { tracks ->
            applySubtitles(key, season, episode, tracks, onSubtitles)
        }
    }

    /** Caches refreshed tracks and reports them so the caller can mirror them if still current. */
    private fun applySubtitles(
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        fetched: List<Subtitle>,
        onSubtitles: (ResolvedPlaybackCache.Key, Int, Int, List<Subtitle>) -> Unit
    ) {
        val existing = ResolvedPlaybackCache.get(key)?.subtitles.orEmpty()
        val merged = mergeSubtitleRefresh(existing, fetched)
        if (merged.isEmpty() || merged == existing) return
        ResolvedPlaybackCache.addSubtitles(key, merged)
        onSubtitles(key, season, episode, merged)
    }

    private fun failResolve(message: String, onFailure: (String) -> Unit) {
        onFailure(message)
    }

    /** Local unit tests have no Android logger; logging must never affect a resolve. */
    private fun logD(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logW(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private companion object {
        const val TAG = "ShowDetail"
        const val STAGGER_MS = 200L
        const val MAX_CONCURRENT = 4
    }
}

/**
 * Preferred providers run first, then direct pages, then host rank. Direct-first and ranking are
 * unchanged; the preferred provider only gets the first slot so it is requested without blocking
 * playback on it.
 */
internal fun orderEmbedProviders(
    providers: List<EmbedProvider>,
    preferred: SourceSelector?,
    directSupported: (String) -> Boolean,
    hostRank: (String) -> Long
): List<EmbedProvider> = providers.distinctBy { it.url }.sortedWith(
    compareBy<EmbedProvider>(
        { provider ->
            if (preferred != null && preferred.matchesProvider(provider.id, provider.label)) {
                0
            } else {
                1
            }
        },
        { provider -> if (directSupported(provider.url)) 0 else 1 },
        { provider -> hostRank(provider.url) }
    )
)

/** Preferred mirror first while preserving the existing order everywhere else. */
internal fun orderMirrors(
    mirrors: List<MirrorSource>,
    preferred: SourceSelector?
): List<MirrorSource> {
    if (preferred == null) return mirrors
    return mirrors.sortedBy { if (preferred.matchesProvider(it)) 0 else 1 }
}

/** Outcome of waiting for a session's first source or its completion. */
internal sealed interface FirstSourceWait {
    data class Found(val snapshot: ResolutionState) : FirstSourceWait

    data object FinishedEmpty : FirstSourceWait

    data object TimedOut : FirstSourceWait
}

/**
 * Waits for the first healthy source or for every provider to settle. The default cap is the
 * full session provider budget, not a fixed 30s race, so slow WebView profiles (up to 90s each,
 * 151.67s worst-case queue under 180s) are not cancelled before they can finish. A timed-out wait
 * cancels the live session so its jobs and WebViews do not leak; a session that settles with no
 * sources fails promptly without waiting for the cap.
 */
internal suspend fun awaitFirstSource(
    session: ResolutionSession,
    timeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS
): FirstSourceWait {
    val snapshot =
        withTimeoutOrNull(timeoutMs) {
            session.state.first { it.sources.isNotEmpty() || it.finished }
        }
    return when {
        snapshot == null -> {
            session.cancel()
            FirstSourceWait.TimedOut
        }

        snapshot.sources.isEmpty() -> FirstSourceWait.FinishedEmpty

        else -> FirstSourceWait.Found(snapshot)
    }
}
