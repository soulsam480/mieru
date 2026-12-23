package cx.miruro.app

import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.streamMirrorSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The one-retry rule for a direct set whose candidates are all dead. */
class MirrorResolverRetryTest {

    private suspend fun resolveSources(
        direct: Boolean,
        fetchDirect: suspend () -> List<ResolvedEmbed>,
        fetchWeb: suspend () -> List<ResolvedEmbed>,
        health: suspend (List<ResolvedEmbed>) -> List<ResolvedEmbed>,
        onRetry: (Int) -> Unit = {}
    ): List<ResolvedEmbed> = streamMirrorSources(
        direct = direct,
        fetchDirect = fetchDirect,
        fetchWeb = fetchWeb,
        inspect = { candidates, emit ->
            health(candidates).also { healthy -> healthy.forEach { emit(it) } }
        },
        onRetry = onRetry
    )

    private fun stream(name: String, healthy: Boolean) = ResolvedEmbed(
        url = "https://cdn.example/$name.m3u8",
        headers = emptyMap(),
        provider = if (healthy) "healthy-$name" else "dead-$name"
    )

    private fun List<ResolvedEmbed>.onlyHealthy() = filter { it.provider.startsWith("healthy-") }

    @Test(timeout = 10_000)
    fun healthy_sources_are_emitted_through_the_shared_production_flow() = runBlocking {
        val emitted = mutableListOf<String>()

        val result =
            streamMirrorSources(
                direct = true,
                fetchDirect = { listOf(stream("fast", healthy = true)) },
                fetchWeb = { emptyList() },
                inspect = { candidates, emit ->
                    candidates.also { list -> list.forEach { emit(it) } }
                },
                onSource = { emitted += it.provider }
            )

        assertEquals(listOf("healthy-fast"), emitted)
        assertEquals(result.map { it.provider }, emitted)
    }

    @Test(timeout = 10_000)
    fun an_all_dead_first_set_retries_once_and_returns_the_healthy_retry() = runBlocking {
        var directCalls = 0
        var webCalls = 0
        var retries = 0

        val result = resolveSources(
            direct = true,
            fetchDirect = {
                directCalls += 1
                if (directCalls == 1) {
                    listOf(stream("first", healthy = false))
                } else {
                    listOf(stream("retry", healthy = true))
                }
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() },
            onRetry = { retries += 1 }
        )

        assertEquals(listOf("healthy-retry"), result.map { it.provider })
        assertEquals("direct must be called twice", 2, directCalls)
        assertEquals("web must not be called after a healthy retry", 0, webCalls)
        assertEquals("the retry must fire once", 1, retries)
    }

    @Test(timeout = 10_000)
    fun an_all_dead_retry_falls_back_to_web() = runBlocking {
        var directCalls = 0
        var webCalls = 0
        var retries = 0

        val result = resolveSources(
            direct = true,
            fetchDirect = {
                directCalls += 1
                listOf(stream("direct-$directCalls", healthy = false))
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() },
            onRetry = { retries += 1 }
        )

        assertEquals(listOf("healthy-web"), result.map { it.provider })
        assertEquals(2, directCalls)
        assertEquals(1, webCalls)
        assertEquals(1, retries)
    }

    @Test(timeout = 10_000)
    fun an_empty_first_set_goes_straight_to_web() = runBlocking {
        var directCalls = 0
        var webCalls = 0
        var retries = 0

        val result = resolveSources(
            direct = true,
            fetchDirect = {
                directCalls += 1
                emptyList()
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() },
            onRetry = { retries += 1 }
        )

        assertEquals(listOf("healthy-web"), result.map { it.provider })
        assertEquals("an empty set must not retry", 1, directCalls)
        assertEquals(1, webCalls)
        assertEquals(0, retries)
    }

    @Test(timeout = 10_000)
    fun an_already_healthy_first_set_does_not_retry() = runBlocking {
        var directCalls = 0
        var webCalls = 0
        var retries = 0

        val result = resolveSources(
            direct = true,
            fetchDirect = {
                directCalls += 1
                listOf(stream("first", healthy = true))
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() },
            onRetry = { retries += 1 }
        )

        assertEquals(listOf("healthy-first"), result.map { it.provider })
        assertEquals(1, directCalls)
        assertEquals("web must not be called when the first set is healthy", 0, webCalls)
        assertEquals(0, retries)
    }

    @Test(timeout = 10_000)
    fun a_thrown_direct_call_goes_straight_to_web() = runBlocking {
        var directCalls = 0
        var webCalls = 0
        var retries = 0

        val result = resolveSources(
            direct = true,
            fetchDirect = {
                directCalls += 1
                error("direct resolve failed")
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() },
            onRetry = { retries += 1 }
        )

        assertEquals(listOf("healthy-web"), result.map { it.provider })
        assertEquals("a thrown call must not retry", 1, directCalls)
        assertEquals(1, webCalls)
        assertEquals(0, retries)
    }

    @Test(timeout = 10_000)
    fun a_non_direct_mirror_goes_straight_to_web() = runBlocking {
        var directCalls = 0
        var webCalls = 0

        val result = resolveSources(
            direct = false,
            fetchDirect = {
                directCalls += 1
                listOf(stream("direct", healthy = true))
            },
            fetchWeb = {
                webCalls += 1
                listOf(stream("web", healthy = true))
            },
            health = { it.onlyHealthy() }
        )

        assertEquals(listOf("healthy-web"), result.map { it.provider })
        assertEquals(0, directCalls)
        assertEquals(1, webCalls)
    }
}
