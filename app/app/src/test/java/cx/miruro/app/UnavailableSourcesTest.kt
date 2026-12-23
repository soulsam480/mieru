package cx.miruro.app

import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.ResolutionState
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.pendingSourceLabels
import cx.miruro.app.data.embed.unavailableSourceLabels
import cx.miruro.app.data.embed.unavailableSourceRowLabel
import cx.miruro.app.ui.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Failed providers stay visible as unavailable rows instead of vanishing from the sheet. */
class UnavailableSourcesTest {

    private fun mirror(label: String) =
        MirrorSource(label = label, url = "https://${label.lowercase()}.example/tv/1/1/1")

    private fun source(label: String, origin: MirrorSource) = SourceStream(
        label = label,
        stream =
            ResolvedEmbed(
                url = "https://cdn.example/${label.lowercase()}.m3u8",
                headers = emptyMap(),
                provider = label
            ),
        origin = origin.url
    )

    @Test
    fun failed_providers_become_unavailable_rows_while_pending_stay_resolving() {
        val good = mirror("Main 5")
        val pending = mirror("Main 1")
        val failed = mirror("Main 2")
        val late = mirror("Main 4")
        val state =
            ResolutionState(
                sources = listOf(source("Main 5 · Nova", good)),
                pending = listOf(pending),
                failed = listOf(failed, late),
                finished = false
            )

        assertEquals(listOf("Main 1"), pendingSourceLabels(state))
        assertEquals(listOf("Main 2", "Main 4"), unavailableSourceLabels(state))
        assertEquals("Main 2 · Unavailable", unavailableSourceRowLabel("Main 2"))
    }

    @Test
    fun a_failed_provider_that_emits_later_is_not_unavailable_and_duplicates_collapse() {
        val late = mirror("Main 4")
        val failedTwice = mirror("Main 2")
        val state =
            ResolutionState(
                sources = listOf(source("Main 4 · Server", late)),
                pending = listOf(failedTwice),
                failed = listOf(late, failedTwice, failedTwice),
                finished = false
            )

        assertEquals(listOf("Main 2"), pendingSourceLabels(state))
        assertEquals(
            "a pending provider is not also unavailable",
            emptyList<String>(),
            unavailableSourceLabels(state)
        )
        assertTrue(unavailableSourceLabels(ResolutionState(finished = true)).isEmpty())

        val onlyFailed =
            ResolutionState(
                failed = listOf(failedTwice, failedTwice),
                finished = true
            )
        assertEquals(listOf("Main 2"), unavailableSourceLabels(onlyFailed))
    }

    @Test
    fun player_ui_state_carries_unavailable_sources_field() {
        val state = PlayerUiState(unavailableSources = listOf("Main 2"))
        assertEquals(listOf("Main 2"), state.unavailableSources)
        assertTrue(PlayerUiState().unavailableSources.isEmpty())
    }
}
