package cx.miruro.app.ui.player

import cx.miruro.app.data.StreamOption

/**
 * Tracks failed source identities during one playback attempt so automatic fallback visits each
 * option at most once and stops when every option has failed.
 */
internal class PlayerSourceFallback {
    private val failed = LinkedHashSet<String>()

    /**
     * Records the current option as failed and returns the next option index in cyclic order that
     * has not failed yet, or null when no option remains.
     */
    fun afterFailure(options: List<StreamOption>, selected: Int): Int? {
        if (options.isEmpty()) return null
        options.getOrNull(selected)?.let { failed += it.sourceId }
        val start = selected.coerceIn(0, options.lastIndex)
        for (step in 1..options.size) {
            val index = (start + step) % options.size
            if (options[index].sourceId !in failed) return index
        }
        return null
    }

    fun reset() {
        failed.clear()
    }
}

/** Error UI state and available actions for a playback failure, with or without a live stream. */
internal data class PlaybackErrorUi(
    val message: String,
    val canRetry: Boolean,
    val canChooseSource: Boolean
)

/**
 * Decides when the full-screen playback error is visible. A non-null stream must not hide a fatal
 * source error; only a handled automatic fallback leaves both errors null.
 */
internal fun playbackErrorUi(
    stateError: String?,
    controllerError: String?,
    hasStream: Boolean,
    optionCount: Int,
    isDirect: Boolean
): PlaybackErrorUi? {
    val message = stateError ?: controllerError ?: return null
    return PlaybackErrorUi(
        message = message,
        canRetry = !isDirect || hasStream,
        canChooseSource = hasStream && optionCount > 1
    )
}
