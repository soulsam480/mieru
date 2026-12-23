package cx.miruro.app

import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.ui.media.FirstSourceWait
import cx.miruro.app.ui.media.awaitFirstSource
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** First-source waiting uses the full session budget and settles/cancels without leaks. */
class FirstSourceWaitTest {

    private fun tempFile(name: String) =
        File(Files.createTempDirectory("first-source").toFile(), name)

    private fun provider(label: String) =
        MirrorSource(label = label, url = "https://${label.lowercase()}.example/tv/1/1/1")

    private fun embed(label: String) = ResolvedEmbed(
        url = "https://cdn.example/${label.lowercase()}.m3u8",
        headers = emptyMap(),
        provider = label
    )

    private fun session(
        key: ResolvedPlaybackCache.Key,
        providers: List<MirrorSource>,
        providerTimeoutMs: Long = 5_000L,
        resolve: suspend (
            MirrorSource,
            suspend (ResolvedEmbed) -> Unit
        ) -> List<ResolvedEmbed>
    ) = ResolutionSession(
        key = key,
        caption = "S1 E1",
        providers = providers,
        resolveProvider = resolve,
        maxConcurrent = 4,
        staggerMs = 0L,
        providerTimeoutMs = providerTimeoutMs
    )

    @Test(timeout = 10_000)
    fun source_after_the_old_scaled_30s_cap_is_still_found() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        assertTrue(
            "first-source cap must outlast the old 30s race",
            PROVIDER_SESSION_TIMEOUT_MS > 30_000L
        )
        assertTrue(
            "first-source cap must cover the 151.67s queue bound",
            PROVIDER_SESSION_TIMEOUT_MS > 151_670L
        )

        // Scaled time: 1ms represents 1s. 60ms is past the old 30s cap and inside 180s.
        val oldCapScaledMs = 30L
        val newCapScaledMs = 180L
        val sourceDelayMs = 60L
        assertTrue(sourceDelayMs > oldCapScaledMs)
        val session =
            session(
                key = ResolvedPlaybackCache.Key("first-source", "TV", 1, 1),
                providers = listOf(provider("Main 2"))
            ) { _, emit ->
                delay(sourceDelayMs)
                val stream = embed("Main 2 · Slow")
                emit(stream)
                listOf(stream)
            }

        session.start()
        val result = awaitFirstSource(session, timeoutMs = newCapScaledMs)

        assertTrue(
            "late WebView source must still be found: $result",
            result is FirstSourceWait.Found
        )
        val found = result as FirstSourceWait.Found
        assertEquals("Main 2 · Slow", found.snapshot.sources.single().stream.provider)
        assertFalse(session.state.value.sources.isEmpty())

        val oldCapSession =
            session(
                key = ResolvedPlaybackCache.Key("old-cap", "TV", 1, 1),
                providers = listOf(provider("Main 2"))
            ) { _, emit ->
                delay(sourceDelayMs)
                val stream = embed("Main 2 · Slow")
                emit(stream)
                listOf(stream)
            }
        oldCapSession.start()
        assertEquals(
            FirstSourceWait.TimedOut,
            awaitFirstSource(oldCapSession, timeoutMs = oldCapScaledMs)
        )
    }

    @Test(timeout = 10_000)
    fun all_providers_failing_early_settles_promptly_without_waiting_the_cap() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val session =
            session(
                key = ResolvedPlaybackCache.Key("all-fail", "TV", 1, 1),
                providers = listOf(provider("Dead1"), provider("Dead2"))
            ) { _, _ ->
                delay(15L)
                emptyList()
            }

        val startedAt = System.nanoTime()
        session.start()
        val result = awaitFirstSource(session, timeoutMs = 5_000L)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        assertEquals(FirstSourceWait.FinishedEmpty, result)
        assertTrue("all-failed session waited ${elapsedMs}ms", elapsedMs < 1_000L)
        val state = session.state.value
        assertTrue(state.finished)
        assertTrue(state.sources.isEmpty())
        assertEquals(setOf("Dead1", "Dead2"), state.failed.map { it.label }.toSet())
    }

    @Test(timeout = 10_000)
    fun timed_out_wait_cancels_the_session_and_releases_its_provider() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val cancelled = CompletableDeferred<Unit>()
        val session =
            session(
                key = ResolvedPlaybackCache.Key("timeout", "TV", 1, 1),
                providers = listOf(provider("Hung")),
                providerTimeoutMs = 5_000L
            ) { _, _ ->
                try {
                    delay(5_000L)
                    emptyList()
                } finally {
                    cancelled.complete(Unit)
                }
            }

        session.start()
        val result = awaitFirstSource(session, timeoutMs = 40L)

        assertEquals(FirstSourceWait.TimedOut, result)
        withTimeout(1_000L) { cancelled.await() }
        assertTrue(session.state.value.sources.isEmpty())
    }

    @Test(timeout = 10_000)
    fun found_returns_the_first_source_while_later_sources_still_append() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val session =
            session(
                key = ResolvedPlaybackCache.Key("progressive", "TV", 1, 1),
                providers = listOf(provider("Fast"), provider("Slow"))
            ) { source, emit ->
                if (source.label == "Fast") {
                    delay(10L)
                    val stream = embed("Fast")
                    emit(stream)
                    listOf(stream)
                } else {
                    delay(80L)
                    val stream = embed("Slow")
                    emit(stream)
                    listOf(stream)
                }
            }

        session.start()
        val result = awaitFirstSource(session, timeoutMs = 2_000L)

        assertTrue(result is FirstSourceWait.Found)
        val found = result as FirstSourceWait.Found
        assertEquals(listOf("Fast"), found.snapshot.sources.map { it.stream.provider })
        val done =
            withTimeout(2_000L) {
                session.state.first { it.finished && it.sources.size == 2 }
            }
        assertEquals(listOf("Fast", "Slow"), done.sources.map { it.stream.provider })
    }
}
