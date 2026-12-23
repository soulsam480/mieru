package cx.miruro.app.ui.player

import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.bestMatchingOptionIndex

internal const val SOURCE_SWITCH_NOTICE = "Switched to your previous source"

/**
 * Tracks one episode's preferred source while its progressive session keeps filling options.
 * The preference is used at most once and a manual pick cancels it for the rest of the episode.
 */
internal class SourcePreferenceState(private val initial: SourceSelector?) {
    private var pending: SourceSelector? = initial

    val hasPending: Boolean get() = pending != null

    fun onManualSelection() {
        pending = null
    }

    /**
     * Returns the option index to switch to, or null when no switch should happen now. When
     * [allowedSourceIds] is supplied only proven-healthy sources may be auto-selected.
     */
    fun decide(
        options: List<StreamOption>,
        selected: Int,
        allowedSourceIds: Set<String>? = null
    ): Int? {
        val target = pending ?: return null
        val current = options.getOrNull(selected)
        if (current != null && target.matches(current.stream)) {
            pending = null
            return null
        }
        val best =
            bestMatchingOptionIndex(options, target) { option ->
                allowedSourceIds == null || option.sourceId in allowedSourceIds
            } ?: return null
        if (best == selected) return null
        pending = null
        return best
    }
}
