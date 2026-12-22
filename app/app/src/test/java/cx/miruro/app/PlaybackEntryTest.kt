package cx.miruro.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import cx.miruro.app.data.embed.PlaybackHandoff
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.ui.PlaybackEntryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The player-entry ViewModel retains the claimed handoff across configuration changes. */
class PlaybackEntryTest {

    private val factory =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == PlaybackEntryViewModel::class.java)
                return PlaybackEntryViewModel() as T
            }
        }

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

    @Test
    fun a_retained_view_model_store_keeps_the_request_across_configuration_change() {
        val offered = request()
        PlaybackHandoff.offer(offered)
        val store = ViewModelStore()

        val original = ViewModelProvider(store, factory)[PlaybackEntryViewModel::class.java]
        val afterConfigChange = ViewModelProvider(
            store,
            factory
        )[PlaybackEntryViewModel::class.java]

        assertSame("the store must retain the same entry ViewModel", original, afterConfigChange)
        assertSame(offered, afterConfigChange.request)

        store.clear()
        val replacementStore = ViewModelStore()
        assertNull(
            "a fresh back-stack entry must not reclaim the old handoff",
            ViewModelProvider(
                replacementStore,
                factory
            )[PlaybackEntryViewModel::class.java].request
        )
    }
}
