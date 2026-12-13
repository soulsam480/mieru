package cx.miruro.app.ui.player

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import cx.miruro.app.data.ResolvedStream

/** A selected track, described well enough to find it again in a rebuilt media source. */
internal data class TrackChoice(
    val groupId: String,
    val language: String?,
    val label: String?,
    val trackIndex: Int
)

/** Tracks to restore after [PlayerController.open] rebuilds the media source. */
internal data class TrackRestore(val audio: TrackChoice?, val text: TrackChoice?)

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

    private var selectedSpeed by mutableFloatStateOf(NORMAL_SPEED)
    private var pendingRestore: TrackRestore? = null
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
                    Player.STATE_READY -> durationMs = player.duration.coerceAtLeast(0L)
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
        restoredAudio = null
        restoredText = null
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
                .setPreferredTextLanguage(PREFERRED_SUBTITLE_LANGUAGE)
                .setSelectUndeterminedTextLanguage(true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        pendingRestore = restore
        player.prepare()
        if (startAtMs > MIN_RESUME_MS) {
            player.seekTo(startAtMs)
        }
        player.playWhenReady = true
    }

    /** Called from a UI ticker; cheap enough to run twice a second. */
    fun refreshPosition() {
        positionMs = player.currentPosition.coerceAtLeast(0L)
        val reported = player.duration
        if (reported > 0) {
            durationMs = reported
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceIn(0L, maxOf(durationMs, 0L)))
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

    fun useVideoGroup(group: Tracks.Group?) {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .apply {
                    if (group == null) {
                        clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    } else {
                        setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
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
     * longer apply. Apply the saved choices once the new source publishes its tracks.
     */
    private fun applyPendingRestore() {
        if (applyingRestore) return
        val pending = pendingRestore ?: return
        applyingRestore = true
        try {
            val audio = pending.audio?.let { findTrack(audioGroups, it) }
            val text = pending.text?.let { findTrack(textGroups, it) }
            if (audio != null) {
                useAudioGroup(audio.first, audio.second)
                restoredAudio = audio.first.mediaTrackGroup.id to audio.second
            }
            if (text != null) {
                useTextGroup(text.first, text.second)
                restoredText = text.first.mediaTrackGroup.id to text.second
            }
            if ((pending.audio == null || audio != null) &&
                (pending.text == null || text != null)
            ) {
                pendingRestore = null
            }
        } finally {
            applyingRestore = false
        }
    }

    /** Group id first, then language and label; the rebuilt source may use different ids. */
    private fun findTrack(
        groups: List<Tracks.Group>,
        choice: TrackChoice
    ): Pair<Tracks.Group, Int>? {
        groups.firstOrNull { it.mediaTrackGroup.id == choice.groupId }?.let { group ->
            if (choice.trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(choice.trackIndex)
                if (choice.language == null || format.language.equals(choice.language, true)) {
                    return group to choice.trackIndex
                }
            }
        }
        for (group in groups) {
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                if (format.language.equals(choice.language, ignoreCase = true) &&
                    (choice.label == null || format.label == choice.label)
                ) {
                    return group to index
                }
            }
        }
        return null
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
        const val PREFERRED_SUBTITLE_LANGUAGE = "en"
        const val MIN_RESUME_MS = 1_500L
    }
}
