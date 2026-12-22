package cx.miruro.app.data.subtitles

import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Runs subtitle lookups in the background with at most one fetch in flight per cache key.
 * Concurrent callers share the same fetch. Failed or empty lookups yield no tracks, so existing
 * cached tracks stay usable.
 */
internal class SubtitleRefresh(
    private val scope: CoroutineScope,
    private val fetch: suspend (season: Int, episode: Int) -> List<Subtitle>
) {
    private val lock = Any()
    private val inFlight = HashMap<ResolvedPlaybackCache.Key, Deferred<List<Subtitle>>>()

    fun load(key: ResolvedPlaybackCache.Key, season: Int, episode: Int): Deferred<List<Subtitle>> {
        synchronized(lock) {
            inFlight[key]?.takeIf { it.isActive }?.let { return it }
            val deferred =
                scope.async {
                    try {
                        fetch(season, episode)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            inFlight[key] = deferred
            deferred.invokeOnCompletion {
                synchronized(lock) {
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
            }
            return deferred
        }
    }

    fun refresh(
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        onLoaded: suspend (List<Subtitle>) -> Unit
    ): Job {
        val deferred = load(key, season, episode)
        return scope.launch {
            val tracks = deferred.await()
            if (tracks.isNotEmpty()) onLoaded(tracks)
        }
    }
}

/** Keeps existing cached tracks when a refresh returned nothing; otherwise uses the new tracks. */
internal fun mergeSubtitleRefresh(cached: List<Subtitle>, fetched: List<Subtitle>): List<Subtitle> =
    if (fetched.isEmpty()) cached else fetched
