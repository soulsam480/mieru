package cx.miruro.app.ui.player

/** What a stream key change means for the player chrome. */
internal data class SourceSwitchPlan(val restoreTracks: Boolean, val resetQuality: Boolean)

/**
 * Only an in-episode source switch restores the chosen tracks and clears the old source's quality
 * label. A first open, a new episode, or appending a sibling source in the same open must not.
 */
internal fun sourceSwitchPlan(
    newEpisode: Boolean,
    openedSource: String?,
    newSource: String?
): SourceSwitchPlan {
    val switching = !newEpisode && openedSource != null && openedSource != newSource
    return SourceSwitchPlan(restoreTracks = switching, resetQuality = switching)
}
