package cx.miruro.app.ui.player

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.subtitles.SubtitleLanguages

/** A selected track, described well enough to find it again in a rebuilt media source. */
internal data class TrackChoice(
    val groupId: String,
    val language: String?,
    val label: String?,
    val trackIndex: Int
)

/** Tracks to restore after [PlayerController.open] rebuilds the media source. */
internal class TrackRestore(
    val audio: TrackChoice?,
    val text: TrackChoice?,
    /** False once the viewer has picked something else during the rebuffer. */
    val audioStillWanted: () -> Boolean = { true },
    val textStillWanted: () -> Boolean = { true }
)

/** What to do with one requested track on a tracks-changed event. */
internal enum class RestoreDecision {
    WAIT,
    APPLY,
    DROP
}

/**
 * One restore choice per tracks event: apply it once when found, drop it when the viewer changed
 * it, drop it once its track type is available and the choice is not, and wait while that type is
 * still empty. Dropping an applied choice is what keeps a stale restore from fighting a later
 * manual selection.
 */
internal fun restoreDecision(
    requested: Boolean,
    done: Boolean,
    stillWanted: Boolean,
    groupsAvailable: Boolean,
    found: Boolean
): RestoreDecision {
    if (done || !requested || !stillWanted) return RestoreDecision.DROP
    if (found) return RestoreDecision.APPLY
    return if (groupsAvailable) RestoreDecision.DROP else RestoreDecision.WAIT
}

/**
 * Owns the ExoPlayer instance and publishes the small slice of playback state the UI needs.
 * The composable never talks to ExoPlayer directly.
 */
@Stable
internal class PlayerController(context: Context) {
    val player: ExoPlayer =
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
            repeatMode = Player.REPEAT_MODE_OFF
        }

    var isPlaying by mutableStateOf(false)
        private set

    /** True while the decoder has nothing to show: the spinner, not a play glyph. */
    var isBuffering by mutableStateOf(true)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var bufferedPositionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var videoGroups by mutableStateOf<List<Tracks.Group>>(emptyList())
        private set
    var textGroups by mutableStateOf<List<Tracks.Group>>(emptyList())
        private set
    var audioGroups by mutableStateOf<List<Tracks.Group>>(emptyList())
        private set

    /** The group/index the last late re-open restored, so the sheet can show the real selection. */
    var restoredAudio by mutableStateOf<Pair<String, Int>?>(null)
        private set
    var restoredText by mutableStateOf<Pair<String, Int>?>(null)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    var videoAspectRatio by mutableStateOf(16f / 9f)
        private set

    /** The speed picked in the Speed sheet, i.e. what playback returns to on release. */
    var playbackSpeed: Float
        get() = selectedSpeed
        set(value) {
            selectedSpeed = value
            player.setPlaybackSpeed(if (isSpeedBoosted) BOOST_SPEED else value)
        }
    var isSpeedBoosted by mutableStateOf(false)
        private set

    /** Return true when the failure was handled (e.g. switched to another source). */
    var onPlaybackFailure: (PlaybackException) -> Boolean = { false }

    /** Called when playback reaches the end of the current item. */
    var onPlaybackEnded: () -> Unit = {}

    /** Called after a viewer pause or seek so progress can be checkpointed immediately. */
    var onProgressCheckpoint: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> }

    private var selectedSpeed by mutableFloatStateOf(NORMAL_SPEED)
    private var pendingRestore: TrackRestore? = null
    private var pendingAudioDone = true
    private var pendingTextDone = true
    private var applyingRestore = false

    private val listener =
        object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering =
                    playbackState == Player.STATE_BUFFERING ||
                    playbackState == Player.STATE_IDLE
                when (playbackState) {
                    Player.STATE_READY -> {
                        durationMs = player.duration.coerceAtLeast(0L)
                        clearUnresolvedOnReady()
                    }

                    Player.STATE_ENDED -> onPlaybackEnded()
                }
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspectRatio =
                        videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                applyPendingRestore()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!onPlaybackFailure(error)) {
                    lastError =
                        "${error.errorCodeName}: ${error.message?.take(140) ?: "playback failed"}"
                }
            }
        }

    fun attach() {
        // Only one screen may make noise: a player left behind by a previous route would keep
        // playing under the new one.
        PlaybackOwner.claim(this)
        player.addListener(listener)
    }

    fun detach() {
        player.removeListener(listener)
    }

    fun open(
        stream: ResolvedStream,
        startAtMs: Long,
        metadata: MediaMetadata? = null,
        resetSpeed: Boolean = true,
        /** Used only by the late-subtitle re-open; a normal open clears any pending restore. */
        restore: TrackRestore? = null
    ) {
        lastError = null
        bufferedPositionMs = 0L
        restoredAudio = null
        restoredText = null
        pendingRestore = restore
        pendingAudioDone = restore?.audio == null
        pendingTextDone = restore?.text == null
        // A new episode starts at normal speed; swapping the source of the same episode does not.
        if (resetSpeed) {
            isSpeedBoosted = false
            playbackSpeed = NORMAL_SPEED
        }
        PlaybackDiagnostics.logSubtitles(stream)
        player.setMediaSource(MediaSources.create(stream, metadata))
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setPreferredTextLanguage(SubtitleLanguages.preferred())
                .setSelectUndeterminedTextLanguage(true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        player.prepare()
        if (startAtMs > MIN_RESUME_MS) {
            player.seekTo(startAtMs)
        }
        player.playWhenReady = true
    }

    /** Called from a UI ticker; cheap enough to run twice a second. */
    fun refreshPosition() {
        positionMs = player.currentPosition.coerceAtLeast(0L)
        bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L)
        val reported = player.duration
        if (reported > 0) {
            durationMs = reported
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
            checkpoint(player.currentPosition)
        } else {
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceIn(0L, maxOf(durationMs, 0L))
        player.seekTo(target)
        checkpoint(target)
    }

    private fun checkpoint(positionMs: Long) {
        onProgressCheckpoint(positionMs, player.duration.coerceAtLeast(0L))
    }

    fun seekBy(deltaMs: Long) {
        seekTo(player.currentPosition + deltaMs)
    }

    /** Long press on the video: 2× until the finger lifts. */
    fun beginSpeedBoost() {
        if (isSpeedBoosted) return
        isSpeedBoosted = true
        player.setPlaybackSpeed(BOOST_SPEED)
    }

    fun endSpeedBoost() {
        if (!isSpeedBoosted) return
        isSpeedBoosted = false
        player.setPlaybackSpeed(selectedSpeed)
    }

    fun useVideoGroup(group: Tracks.Group?, trackIndex: Int = 0) {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .apply {
                    if (group == null) {
                        clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    } else {
                        setOverrideForType(
                            TrackSelectionOverride(group.mediaTrackGroup, trackIndex)
                        )
                    }
                }.build()
    }

    fun useTextGroup(group: Tracks.Group?, trackIndex: Int = 0) {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, group == null)
                .apply {
                    if (group != null) {
                        setOverrideForType(
                            TrackSelectionOverride(group.mediaTrackGroup, trackIndex)
                        )
                    }
                }.build()
    }

    fun useAudioGroup(group: Tracks.Group, trackIndex: Int) {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setOverrideForType(
                    TrackSelectionOverride(group.mediaTrackGroup, trackIndex)
                )
                .build()
    }

    /**
     * A late re-open builds a new media source, so overrides set on the old [Tracks.Group] no
     * longer apply. Each saved choice is applied at most once, dropped when the viewer picked
     * something else, and dropped when its track type is available without that choice.
     */
    private fun applyPendingRestore() {
        if (applyingRestore) return
        val pending = pendingRestore ?: return
        applyingRestore = true
        try {
            if (!pendingAudioDone) {
                val choice = pending.audio
                val wanted = choice != null && pending.audioStillWanted()
                val found = if (wanted) findTrack(audioGroups, choice) else null
                when (
                    restoreDecision(
                        requested = choice != null,
                        done = pendingAudioDone,
                        stillWanted = wanted,
                        groupsAvailable = audioGroups.isNotEmpty(),
                        found = found != null
                    )
                ) {
                    RestoreDecision.APPLY -> {
                        useAudioGroup(found!!.first, found.second)
                        restoredAudio = found.first.mediaTrackGroup.id to found.second
                        pendingAudioDone = true
                    }

                    RestoreDecision.DROP -> pendingAudioDone = true

                    RestoreDecision.WAIT -> Unit
                }
            }
            if (!pendingTextDone) {
                val choice = pending.text
                val wanted = choice != null && pending.textStillWanted()
                val found = if (wanted) findTrack(textGroups, choice) else null
                when (
                    restoreDecision(
                        requested = choice != null,
                        done = pendingTextDone,
                        stillWanted = wanted,
                        groupsAvailable = textGroups.isNotEmpty(),
                        found = found != null
                    )
                ) {
                    RestoreDecision.APPLY -> {
                        useTextGroup(found!!.first, found.second)
                        restoredText = found.first.mediaTrackGroup.id to found.second
                        pendingTextDone = true
                    }

                    RestoreDecision.DROP -> pendingTextDone = true

                    RestoreDecision.WAIT -> Unit
                }
            }
            if (pendingAudioDone && pendingTextDone) pendingRestore = null
        } finally {
            applyingRestore = false
        }
    }

    /** A ready source with no track of that type will never satisfy the pending choice. */
    private fun clearUnresolvedOnReady() {
        if (pendingRestore == null) return
        if (player.playbackState != Player.STATE_READY) return
        if (!pendingAudioDone && audioGroups.isEmpty()) pendingAudioDone = true
        if (!pendingTextDone && textGroups.isEmpty()) pendingTextDone = true
        if (pendingAudioDone && pendingTextDone) pendingRestore = null
    }

    /** Group id first, then language and label; the rebuilt source may use different ids. */
    private fun findTrack(
        groups: List<Tracks.Group>,
        choice: TrackChoice
    ): Pair<Tracks.Group, Int>? {
        groups.firstOrNull { it.mediaTrackGroup.id == choice.groupId }?.let { group ->
            if (choice.trackIndex in 0 until group.length &&
                trackMatches(group.getTrackFormat(choice.trackIndex), choice)
            ) {
                return group to choice.trackIndex
            }
        }
        for (group in groups) {
            for (index in 0 until group.length) {
                if (trackMatches(group.getTrackFormat(index), choice)) {
                    return group to index
                }
            }
        }
        return null
    }

    /**
     * A null language has no identity by itself, so it must match by label. A null language and
     * label cannot be identified and is left to the default track.
     */
    private fun trackMatches(format: Format, choice: TrackChoice): Boolean {
        val languageMatches =
            choice.language != null && format.language.equals(choice.language, ignoreCase = true)
        val labelMatches = choice.label != null && format.label == choice.label
        return if (choice.language == null) {
            choice.label != null && labelMatches
        } else {
            languageMatches && (choice.label == null || labelMatches)
        }
    }

    fun clearError() {
        lastError = null
    }

    fun release() {
        PlaybackOwner.release(this)
        detach()
        player.release()
    }

    private companion object {
        const val MIN_RESUME_MS = 1_500L
    }
}
