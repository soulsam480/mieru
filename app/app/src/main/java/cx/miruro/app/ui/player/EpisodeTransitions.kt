package cx.miruro.app.ui.player

import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.oneshows.MediaKind

internal const val UP_NEXT_TICK_MILLIS = 1_000L

internal data class SavedProgress(val positionMs: Long, val durationMs: Long)

/**
 * Normalises a progress save. A positive position with an unknown duration is still valid; the
 * duration is only used to clamp when the player actually knows it.
 */
internal fun progressSaveFor(positionMs: Long, durationMs: Long): SavedProgress? {
    if (positionMs <= 0L) return null
    val safeDuration = durationMs.coerceAtLeast(0L)
    val position =
        if (safeDuration > 0L) positionMs.coerceAtMost(safeDuration) else positionMs
    return if (position > 0L) SavedProgress(position, safeDuration) else null
}

/** Tracks the episode identity most recently opened on the player controller. */
internal class ProgressTargetTracker {
    var current: ProgressSnapshot? = null
        private set

    /** Returns true only when the opened stream changed episode identity, not on a reopen. */
    fun onOpened(state: PlayerUiState): Boolean {
        val next = state.progressSnapshot()
        val changed = current?.sameEpisode(next) != true
        current = next
        return changed
    }

    private fun ProgressSnapshot.sameEpisode(other: ProgressSnapshot): Boolean =
        kind == other.kind &&
            mediaId == other.mediaId &&
            season == other.season &&
            episode == other.episode
}

/** Promotes a newly opened TV episode before its first periodic save can happen. */
internal fun promoteOpenedEpisode(progress: ProgressStore, snapshot: ProgressSnapshot) {
    if (snapshot.kind != MediaKind.TV.name) return
    progress.markOpened(
        animeId = snapshot.mediaId,
        title = snapshot.title,
        cover = snapshot.cover,
        episode = snapshot.episode,
        season = snapshot.season,
        kind = snapshot.kind
    )
}

/** Episode navigation may only start while a real stream is open, not during a load/failure. */
internal fun PlayerUiState.canTransitionEpisode(): Boolean = !loading && stream != null

internal fun PlayerUiState.hasNextPlaybackEpisode(): Boolean =
    if (isTvEmbed) nextTarget != null else episodes.any { it.number > episode }

internal fun PlayerUiState.hasPreviousPlaybackEpisode(): Boolean =
    if (isTvEmbed) previousTarget != null else episodes.any { it.number < episode }

/** Whether an ended-playback countdown may start now. */
internal fun PlayerUiState.canStartUpNextCountdown(): Boolean =
    upNextSeconds == null && canTransitionEpisode() && hasNextPlaybackEpisode()

/** Starts the five-second up-next countdown once, only with a playable stream and a next episode. */
internal fun PlayerUiState.startingUpNextCountdown(pickerOpen: Boolean = false): PlayerUiState =
    if (pickerOpen || !canStartUpNextCountdown()) {
        this
    } else {
        copy(upNextSeconds = UP_NEXT_COUNTDOWN_SECONDS)
    }

/** Advances an active countdown only if no cancel or transition replaced it since the expected tick. */
internal fun PlayerUiState.advancingUpNext(expected: Int): PlayerUiState =
    if (upNextSeconds == expected && expected > 0) {
        copy(upNextSeconds = (expected - 1).coerceAtLeast(0))
    } else {
        this
    }

/** One-shot claim for Play now / zero tick; a second, post-Cancel or picker-open claim returns false. */
internal data class UpNextClaim(val state: PlayerUiState, val claimed: Boolean)

internal fun PlayerUiState.claimUpNextAction(pickerOpen: Boolean = false): UpNextClaim {
    if (pickerOpen || upNextSeconds == null) return UpNextClaim(this, false)
    return UpNextClaim(copy(upNextSeconds = null), true)
}

/** Clears an active countdown so a waking tick or later claim cannot switch episodes. */
internal fun PlayerUiState.cancellingUpNextCountdown(): PlayerUiState =
    if (upNextSeconds == null) this else copy(upNextSeconds = null)

/**
 * Keeps up-next from starting or being claimed while the episode picker covers the player.
 * An ended-playback signal or active countdown that arrives while open is deferred and released
 * only when the picker closes without an episode selection.
 */
internal class UpNextPickerGate {
    var isOpen: Boolean = false
        private set
    var countdownDeferred: Boolean = false
        private set

    fun onEpisodesOpened(hasActiveCountdown: Boolean) {
        isOpen = true
        if (hasActiveCountdown) countdownDeferred = true
    }

    /** Returns true when the countdown is blocked; remembers a legal end signal to resume later. */
    fun deferIfOpen(state: PlayerUiState): Boolean {
        if (!isOpen) return false
        if (state.canStartUpNextCountdown()) countdownDeferred = true
        return true
    }

    fun onEpisodeSelected() {
        countdownDeferred = false
    }

    /** Returns true when a deferred ended-episode countdown should start after this close. */
    fun onEpisodesClosed(): Boolean {
        if (!isOpen) return false
        isOpen = false
        val resume = countdownDeferred
        countdownDeferred = false
        return resume
    }
}

/** Applies a late preferred-source switch, promoting it beside the selected row. */
internal fun PlayerUiState.withAutoSelection(index: Int, positionMs: Long?): PlayerUiState {
    val promoted = options.getOrNull(index) ?: return this
    val reordered = listOf(promoted) + options.filterIndexed { i, _ -> i != index }
    return copy(
        options = reordered,
        selected = 0,
        startPositionMs = positionMs ?: startPositionMs,
        autoSelect = null,
        sourceNotice = SOURCE_SWITCH_NOTICE,
        error = null
    )
}

/** The normalised media kind name for state from a direct request. */
internal fun mediaKindNameOf(raw: String): String =
    runCatching { MediaKind.valueOf(raw.uppercase()).name }.getOrDefault(raw)
