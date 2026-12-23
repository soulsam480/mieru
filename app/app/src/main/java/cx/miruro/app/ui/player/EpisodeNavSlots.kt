package cx.miruro.app.ui.player

/** Which episode controls are present in the top bar and which can be tapped. */
internal data class EpisodeNavSlots(
    val showPrevious: Boolean,
    val previousEnabled: Boolean,
    val showNext: Boolean,
    val nextEnabled: Boolean
)

/**
 * TV always renders both Prev/Next slots, disabled while loading or unavailable, so removing a
 * control can never shift Info under a rapid second tap. Anime and movies keep their existing
 * hidden-when-unavailable controls.
 */
internal fun episodeNavSlots(
    isTvEmbed: Boolean,
    loading: Boolean,
    hasPreviousTarget: Boolean,
    hasNextTarget: Boolean
): EpisodeNavSlots = if (isTvEmbed) {
    EpisodeNavSlots(
        showPrevious = true,
        previousEnabled = !loading && hasPreviousTarget,
        showNext = true,
        nextEnabled = !loading && hasNextTarget
    )
} else {
    EpisodeNavSlots(
        showPrevious = hasPreviousTarget,
        previousEnabled = hasPreviousTarget,
        showNext = hasNextTarget,
        nextEnabled = hasNextTarget
    )
}
