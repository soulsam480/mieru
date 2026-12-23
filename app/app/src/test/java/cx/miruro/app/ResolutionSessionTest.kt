package cx.miruro.app

import cx.miruro.app.data.embed.EmbedHostProfiles
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.appendEmbedOptions
import cx.miruro.app.data.embed.initialEmbedOptions
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Progressive resolution: first healthy emits early, later ones append, cancel stops the rest. */
class ResolutionSessionTest {

    private fun tempFile(name: String) = File(Files.createTempDirectory("session").toFile(), name)

    private fun key(id: String = "show") = ResolvedPlaybackCache.Key(id, "TV", 1, 1)

    private fun provider(label: String) =
        MirrorSource(label = label, url = "https://$label.example/tv/1/1/1")

    private fun embed(
        label: String,
        server: String = "",
        url: String = "https://cdn.example/$label.m3u8"
    ) = ResolvedEmbed(
        url = url,
        headers = emptyMap(),
        provider = label,
        server = server
    )

    private fun newSession(
        key: ResolvedPlaybackCache.Key,
        providers: List<MirrorSource>,
        maxConcurrent: Int = 4,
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
        maxConcurrent = maxConcurrent,
        staggerMs = 0L,
        providerTimeoutMs = providerTimeoutMs
    )

    @Test(timeout = 10_000)
    fun the_first_healthy_source_emits_before_slower_providers_finish() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("progressive")
        val releaseSlow = CompletableDeferred<Unit>()
        val session =
            newSession(k, listOf(provider("fast"), provider("slow"))) { source, emit ->
                when (source.label) {
                    "fast" -> {
                        delay(30L)
                        val stream = embed("Main 5 · Nova", server = "Nova")
                        emit(stream)
                        listOf(stream)
                    }

                    else -> {
                        releaseSlow.await()
                        val stream = embed("Main 5 · Atlas", server = "Atlas")
                        emit(stream)
                        listOf(stream)
                    }
                }
            }

        session.start()
        val first =
            withTimeout(2_000L) {
                session.state.first { it.sources.isNotEmpty() }
            }

        assertEquals(listOf("Main 5 · Nova"), first.sources.map { it.stream.provider })
        assertFalse("the slow provider must still be running", first.finished)
        assertTrue(
            "the slow provider should still be pending",
            first.pending.any { it.label == "slow" }
        )

        releaseSlow.complete(Unit)
        val done =
            withTimeout(2_000L) {
                session.state.first { it.finished && it.sources.size == 2 }
            }

        assertEquals(
            listOf("Main 5 · Nova", "Main 5 · Atlas"),
            done.sources.map { it.stream.provider }
        )
        assertTrue(done.pending.isEmpty())
        assertEquals(
            listOf("Main 5 · Nova", "Main 5 · Atlas"),
            ResolvedPlaybackCache.get(k)!!.sources.map { it.stream.provider }
        )
        assertTrue(done.failed.isEmpty())
    }

    @Test(timeout = 10_000)
    fun a_broken_provider_is_isolated_and_does_not_stop_others() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("isolation")
        val session =
            newSession(
                k,
                listOf(provider("broken"), provider("good"))
            ) { source, emit ->
                if (source.label == "broken") error("upstream exploded")
                val stream = embed("Good", server = "Nova")
                emit(stream)
                listOf(stream)
            }

        session.start()
        val done =
            withTimeout(2_000L) {
                session.state.first { it.finished }
            }

        assertEquals(listOf("Good"), done.sources.map { it.stream.provider })
        assertEquals(listOf("broken"), done.failed.map { it.label })
        assertTrue(done.sources.isNotEmpty())
    }

    @Test(timeout = 10_000)
    fun duplicate_sources_are_deduped_by_stable_identity() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("dedupe")
        val duplicate = embed("Main 5 · Nova", server = "Nova")
        val sameLabelOtherUrl =
            embed("Main 5 · Nova", server = "Nova", url = "https://cdn.example/other.m3u8")
        val session =
            newSession(k, listOf(provider("one"))) { _, emit ->
                emit(duplicate)
                emit(duplicate.copy())
                emit(sameLabelOtherUrl)
                listOf(duplicate, duplicate, sameLabelOtherUrl)
            }

        session.start()
        val done =
            withTimeout(2_000L) {
                session.state.first { it.finished }
            }

        assertEquals(2, done.sources.size)
        assertEquals(
            2,
            done.sources.map { it.stream.sourceId }.distinct().size
        )
    }

    @Test(timeout = 10_000)
    fun blank_server_webview_source_emits_once_and_does_not_duplicate_existing_option() =
        runBlocking {
            ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
            val k = key("blank-server-session")
            val web = embed("Main 1", server = "", url = "https://cdn.example/list.m3u8")
            val session =
                newSession(k, listOf(provider("web"))) { _, emit ->
                    emit(web)
                    emit(web.copy())
                    listOf(web, web)
                }

            session.start()
            val done =
                withTimeout(2_000L) {
                    session.state.first { it.finished }
                }

            val expectedId = "Main 1|embed|https://cdn.example/list.m3u8"
            assertEquals(listOf(expectedId), done.sources.map { it.sourceId })
            val request =
                PlaybackRequest(
                    stream = done.sources.single().stream,
                    title = "Show",
                    caption = "S1 E1",
                    mediaId = "web",
                    kind = "TV",
                    poster = null,
                    season = 1,
                    episode = 1,
                    sources = done.sources
                )
            val options = initialEmbedOptions(request)
            assertEquals(1, options.size)
            assertEquals(expectedId, options.single().sourceId)
            assertEquals(options, appendEmbedOptions(options, done.sources, emptyList()))
        }

    @Test(timeout = 10_000)
    fun bounded_concurrency_limits_parallel_providers_and_finishes_every_provider() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val providers = (1..4).map { provider("p$it") }
        val session =
            newSession(
                key = key("bounded"),
                providers = providers,
                maxConcurrent = 2
            ) { source, emit ->
                val nowActive = active.incrementAndGet()
                maxActive.updateAndGet { maxOf(it, nowActive) }
                try {
                    delay(80L)
                    val stream = embed(source.label)
                    emit(stream)
                    listOf(stream)
                } finally {
                    active.decrementAndGet()
                }
            }

        session.start()
        val done =
            withTimeout(2_000L) {
                session.state.first { it.finished && it.sources.size == 4 }
            }

        assertEquals(4, done.sources.size)
        assertEquals(0, active.get())
        assertTrue("concurrency exceeded cap: ${maxActive.get()}", maxActive.get() <= 2)
        assertEquals("two provider slots should be used", 2, maxActive.get())
    }

    @Test(timeout = 10_000)
    fun provider_timeout_boundary_keeps_early_sources_and_fails_hung_providers() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val session =
            newSession(
                key = key("timeout-boundary"),
                providers = listOf(provider("soon"), provider("late")),
                providerTimeoutMs = 250L
            ) { source, emit ->
                if (source.label == "soon") {
                    delay(40L)
                    val stream = embed("Soon")
                    emit(stream)
                    listOf(stream)
                } else {
                    delay(2_000L)
                    val stream = embed("Late")
                    emit(stream)
                    listOf(stream)
                }
            }

        val startedAt = System.currentTimeMillis()
        session.start()
        val done =
            withTimeout(1_000L) {
                session.state.first { it.finished }
            }
        val elapsed = System.currentTimeMillis() - startedAt

        assertEquals(listOf("Soon"), done.sources.map { it.stream.provider })
        assertEquals(listOf("late"), done.failed.map { it.label })
        assertTrue("provider timeout cap waited ${elapsed}ms", elapsed < 900L)
    }

    @Test(timeout = 10_000)
    fun cancelling_the_session_cancels_in_flight_providers() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("cancel")
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val session =
            newSession(k, listOf(provider("slow"))) { _, _ ->
                started.complete(Unit)
                try {
                    CompletableDeferred<Unit>().await()
                    emptyList()
                } finally {
                    cancelled.complete(Unit)
                }
            }

        session.start()
        withTimeout(1_000L) { started.await() }
        session.cancel()
        withTimeout(1_000L) { cancelled.await() }
        assertTrue(session.state.value.sources.isEmpty())
    }

    @Test(timeout = 10_000)
    fun a_hung_provider_times_out_without_holding_the_session_open() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("timeout")
        val session =
            newSession(
                key = k,
                providers = listOf(provider("hung")),
                resolve = { _, _ ->
                    delay(5_000L)
                    emptyList()
                },
                providerTimeoutMs = 100L
            )

        session.start()
        val done =
            withTimeout(1_000L) {
                session.state.first { it.finished }
            }

        assertTrue(done.sources.isEmpty())
        assertEquals(listOf("hung"), done.failed.map { it.label })
    }

    @Test(timeout = 10_000)
    fun finishing_a_mirror_with_no_sources_retires_it_from_untried() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("settle")
        val session =
            newSession(k, listOf(provider("good"), provider("dead"))) { source, emit ->
                if (source.label == "dead") {
                    emptyList()
                } else {
                    val stream = embed("Good")
                    emit(stream)
                    listOf(stream)
                }
            }

        session.start()
        withTimeout(2_000L) {
            session.state.first { it.finished && it.sources.isNotEmpty() }
        }

        val hit = ResolvedPlaybackCache.get(k)!!
        assertTrue(
            "the failed mirror was left in untried: ${hit.untried.map { it.label }}",
            hit.untried.none { it.label == "dead" }
        )
    }

    @Test
    fun default_provider_timeout_covers_the_queued_webview_budget() {
        val permits = EmbedHostProfiles.WEB_VIEW_PERMITS
        val timeouts =
            (
                listOf(
                    EmbedHostProfiles.premiumEmbeds.timeoutMs,
                    EmbedHostProfiles.vidukiMain.timeoutMs,
                    EmbedHostProfiles.multiLanguage.timeoutMs,
                    EmbedHostProfiles.vidlink.timeoutMs,
                    EmbedHostProfiles.vidfast.timeoutMs
                ) + List(3) { EmbedHostProfiles.default.timeoutMs }
                )
                .sortedDescending()
        val worstBound =
            timeouts.sum().toDouble() / permits +
                (permits - 1) * timeouts.first().toDouble() / permits
        assertTrue(
            "session timeout ${PROVIDER_SESSION_TIMEOUT_MS}ms must outlast queue bound ${worstBound}ms",
            worstBound + 15_000.0 < PROVIDER_SESSION_TIMEOUT_MS
        )
    }
}
