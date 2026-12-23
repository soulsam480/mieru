package cx.miruro.app.ui

import androidx.lifecycle.ViewModel
import cx.miruro.app.data.embed.PlaybackHandoff
import cx.miruro.app.data.embed.PlaybackRequest

/**
 * Claims the pending playback handoff once per player back-stack entry. A ViewModel survives
 * configuration changes, so rotating the player does not lose the request and pop itself.
 */
internal class PlaybackEntryViewModel : ViewModel() {
    val request: PlaybackRequest? = PlaybackHandoff.take()
}
