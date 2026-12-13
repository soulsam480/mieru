package cx.miruro.app

import cx.miruro.app.data.embed.MirrorRankStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Last-good mirrors lead the next resolve; a just-failed host goes last. */
class MirrorRankStoreTest {

    private fun tempFile(name: String) = File(Files.createTempDirectory("mirrors").toFile(), name)

    @Test
    fun recent_success_then_unknown_then_recent_failure() {
        MirrorRankStore.attach(tempFile("mirror-rank.json"))
        MirrorRankStore.markFailure("https://dead.example/tv/1/1/1", now = 2_000L)
        MirrorRankStore.markSuccess("https://good.example/tv/1/1/1", now = 1_000L)

        val order =
            listOf(
                "https://dead.example/tv/1/1/1",
                "https://new.example/tv/1/1/1",
                "https://good.example/tv/1/1/1"
            )
                .sortedBy { MirrorRankStore.sortKey(it) }

        assertEquals(
            listOf(
                "https://good.example/tv/1/1/1",
                "https://new.example/tv/1/1/1",
                "https://dead.example/tv/1/1/1"
            ),
            order
        )
    }

    @Test
    fun the_most_recent_success_wins() {
        MirrorRankStore.attach(tempFile("mirror-rank.json"))
        MirrorRankStore.markSuccess("https://older.example/tv/1/1/1", now = 1_000L)
        MirrorRankStore.markSuccess("https://newer.example/tv/1/1/1", now = 2_000L)

        assertTrue(
            MirrorRankStore.sortKey("https://newer.example/tv/1/1/1") <
                MirrorRankStore.sortKey("https://older.example/tv/1/1/1")
        )
    }

    @Test
    fun a_success_after_a_failure_promotes_the_host_again() {
        MirrorRankStore.attach(tempFile("mirror-rank.json"))
        MirrorRankStore.markFailure("https://flaky.example/tv/1/1/1", now = 1_000L)
        MirrorRankStore.markSuccess("https://flaky.example/tv/1/1/1", now = 2_000L)

        assertTrue(MirrorRankStore.sortKey("https://flaky.example/tv/1/1/1") < 0L)
    }

    @Test
    fun ranks_survive_a_new_store_instance() {
        val file = tempFile("mirror-rank.json")
        MirrorRankStore.attach(file)
        MirrorRankStore.markSuccess("https://good.example/tv/1/1/1", now = 5_000L)

        MirrorRankStore.attach(file)

        assertTrue(MirrorRankStore.sortKey("https://good.example/tv/1/1/1") < 0L)
    }

    @Test
    fun keeps_at_most_a_hundred_hosts() {
        val file = tempFile("mirror-rank.json")
        MirrorRankStore.attach(file)
        repeat(105) { index ->
            MirrorRankStore.markSuccess(
                "https://host-$index.example/tv/1/1/1",
                now = 1_000L + index
            )
        }

        MirrorRankStore.attach(file)

        assertTrue(MirrorRankStore.sortKey("https://host-104.example/tv/1/1/1") < 0L)
        assertEquals(0L, MirrorRankStore.sortKey("https://host-0.example/tv/1/1/1"))
    }

    @Test
    fun blank_and_hostless_inputs_are_ignored() {
        MirrorRankStore.attach(tempFile("mirror-rank.json"))

        MirrorRankStore.markFailure("")

        assertEquals(0L, MirrorRankStore.sortKey(""))
        assertEquals(0L, MirrorRankStore.sortKey("not a url"))
    }
}
