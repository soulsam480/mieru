package cx.miruro.app

import cx.miruro.app.data.embed.MirrorRace
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.oneshows.EmbedProvider
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The race returns the first healthy mirror and never waits for a loser. */
class MirrorRaceTest {

    private fun provider(label: String) = EmbedProvider(
        id = label,
        label = label,
        url = "https://$label.example/tv/1/1/1"
    )

    private fun stream(label: String) = ResolvedEmbed(
        url = "https://cdn.example/$label.m3u8",
        headers = emptyMap(),
        provider = label
    )

    @Test(timeout = 10_000)
    fun the_first_healthy_mirror_wins_and_the_slow_one_is_cancelled() = runBlocking {
        val race = MirrorRace(timeoutMs = 5_000L, staggerMs = 0L)
        val slowCancelled = AtomicBoolean(false)

        val startedAt = System.currentTimeMillis()
        val result =
            race.first(
                listOf(provider("slow"), provider("fast"), provider("dead"))
            ) { mirror ->
                when (mirror.label) {
                    "slow" -> {
                        try {
                            delay(1_000L)
                            listOf(stream("slow"))
                        } finally {
                            slowCancelled.set(true)
                        }
                    }

                    "fast" -> {
                        delay(100L)
                        listOf(stream("fast"))
                    }

                    else -> {
                        delay(10L)
                        emptyList()
                    }
                }
            }
        val elapsed = System.currentTimeMillis() - startedAt

        assertNotNull("no mirror won", result)
        assertEquals("fast", result!!.provider.label)
        assertEquals("https://cdn.example/fast.m3u8", result.streams.first().url)
        assertTrue("the race waited ${elapsed}ms for a loser", elapsed < 600L)
        assertTrue("the slow mirror was not cancelled", slowCancelled.get())
        assertTrue(
            "the dead mirror was not recorded as failed",
            result.failed.contains(provider("dead").url)
        )
    }

    @Test(timeout = 10_000)
    fun a_winner_before_the_cap_is_not_discarded_when_a_loser_is_slow() = runBlocking {
        // The cap (800 ms) is shorter than the loser's cancellation cleanup. The old whole-scope
        // timeout fired here and returned null even though the fast mirror won at 100 ms.
        val race = MirrorRace(timeoutMs = 800L, staggerMs = 0L)

        val result =
            race.first(listOf(provider("fast"), provider("slow"))) { mirror ->
                when (mirror.label) {
                    "fast" -> {
                        delay(100L)
                        listOf(stream("fast"))
                    }

                    else -> {
                        try {
                            delay(5_000L)
                            emptyList()
                        } finally {
                            withContext(NonCancellable) { delay(1_200L) }
                        }
                    }
                }
            }

        assertNotNull("the cap discarded a winner that had already landed", result)
        assertEquals("fast", result!!.provider.label)
        assertTrue("the reported winner time was after the cap", result.elapsedMs < 800L)
    }

    @Test(timeout = 10_000)
    fun a_winner_completed_at_the_cap_is_read_back() = runBlocking {
        val slowCleanupDone = AtomicBoolean(false)
        // Simulate the cap winning the scheduling race after the winner has already landed: the
        // injected await returns null, so only the completedDeferred fallback can save the result.
        val race =
            MirrorRace(
                timeoutMs = 800L,
                staggerMs = 0L,
                awaitWinner = { winner ->
                    winner.await()
                    null
                }
            )

        val result =
            race.first(listOf(provider("fast"), provider("slow"))) { mirror ->
                when (mirror.label) {
                    "fast" -> {
                        delay(100L)
                        listOf(stream("fast"))
                    }

                    else -> {
                        try {
                            delay(5_000L)
                            emptyList()
                        } finally {
                            withContext(NonCancellable) {
                                delay(1_200L)
                                slowCleanupDone.set(true)
                            }
                        }
                    }
                }
            }

        assertNotNull("the completed winner was not read back", result)
        assertEquals("fast", result!!.provider.label)
        assertTrue("the loser cleanup did not run", slowCleanupDone.get())
    }
}
