package cx.miruro.app

import cx.miruro.app.data.embed.PlaybackHandoff
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.ui.PlaybackEntryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The player-entry ViewModel retains the claimed handoff across recomposition/config changes. */
class PlaybackEntryTest {

    private fun request() = PlaybackRequest(
        stream = ResolvedEmbed("https://cdn.example/a.m3u8", emptyMap(), "Provider"),
        title = "Show",
        caption = "S1 E1",
        mediaId = "show",
        kind = "TV",
        poster = null,
        season = 1,
        episode = 1
    )

    @Test
    fun the_claimed_request_is_retained_and_only_claimed_once() {
        val offered = request()
        PlaybackHandoff.offer(offered)

        val entry = PlaybackEntryViewModel()

        assertSame(offered, entry.request)
        assertEquals(offered, entry.request)
        assertNull(
            "a second player entry has no request to claim",
            PlaybackEntryViewModel().request
        )
    }
}
