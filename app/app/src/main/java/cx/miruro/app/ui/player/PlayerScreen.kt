package cx.miruro.app.ui.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Tracks
import cx.miruro.app.data.AutoSkipStore
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.PlaybackPrefsStore
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.StyleStore
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.demoteFailedSource
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.subtitles.SubtitleLanguages
import cx.miruro.app.data.windowAt
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(
    api: MiruroApi,
    progress: ProgressStore,
    styles: StyleStore,
    prefs: PlaybackPrefsStore,
    autoSkip: AutoSkipStore,
    animeId: String,
    animeTitle: String,
    startEpisode: Int,
    onBack: () -> Unit,
    onOpenInfo: (() -> Unit)? = null,
    /** A stream resolved elsewhere (an embed page), played as-is with no catalogue lookups. */
    direct: PlaybackRequest? = null,
    /** 1waves metadata API for TV episode neighbours during in-place navigation. */
    oneShows: OneShowsApi? = null
) {
    val vm: PlayerViewModel = viewModel {
        PlayerViewModel(
            api,
            progress,
            prefs,
            animeId,
            animeTitle,
            startEpisode,
            direct,
            oneShows
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val view = LocalView.current

    val controller = remember { PlayerController(context) }
    // Surfaces the episode in the system media panel (quick settings / lock screen).
    val mediaSession =
        remember {
            androidx.media3.session.MediaSession.Builder(context, controller.player).build()
        }
    val chrome = remember { PlayerChromeState() }
    val gestures = remember { GestureController(context) }
    val skipper = remember { SkipAutoSkipper() }
    val autoSkipEnabled = remember { autoSkip.settings().introAndOutro }
    var isFullscreen by remember { mutableStateOf(false) }
    var subtitleStyle by remember { mutableStateOf(styles.subtitleStyle()) }

    BackHandler {
        if (isFullscreen) isFullscreen = false else onBack()
    }
    FullscreenEffect(isFullscreen)

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        controller.onProgressCheckpoint = { position, duration ->
            vm.saveProgress(position, duration)
        }
        controller.attach()
        PlaybackDiagnostics.attach(controller.player)
        controller.onPlaybackFailure = {
            // A refused source is demoted, not dropped: the rest of the entry can still play, and a
            // transient blip must not force a full re-resolve.
            val current = vm.state.value
            if (current.embedPlayback) {
                val key = current.cacheKey
                val sourceId = current.stream?.sourceId
                if (key != null && sourceId != null) demoteFailedSource(key, sourceId)
            }
            val position = controller.player.currentPosition.takeIf { it > 0L }
            vm.nextOptionOnFailure(position)
        }
        controller.onPlaybackEnded = { vm.startUpNextCountdown() }
        onDispose {
            vm.saveProgress(
                controller.player.currentPosition,
                controller.player.duration.coerceAtLeast(0L)
            )
            view.keepScreenOn = false
            gestures.releaseBrightness()
            mediaSession.release()
            controller.release()
        }
    }

    var openedPlaybackKey by remember { mutableStateOf(state.playbackKey) }
    var openedSource by remember { mutableStateOf<String?>(null) }
    var openedRevision by remember { mutableIntStateOf(state.reopenRevision) }
    // Subtitles can arrive after the first open; keying the open on the stream identity keeps the
    // late-subtitle re-open from also being treated as a new source.
    var openedSubtitles by remember { mutableStateOf(state.stream?.subtitles.orEmpty()) }
    var restoreSource by remember { mutableStateOf<RestoreSource?>(null) }
    val streamKey = state.stream?.sourceId
    LaunchedEffect(streamKey, state.startPositionMs, state.playbackKey, state.reopenRevision) {
        val stream = state.stream ?: return@LaunchedEffect
        // A fresh stream retires whatever the previous episode was counting down to.
        vm.cancelUpNextCountdown()
        val newEpisode = state.playbackKey != openedPlaybackKey
        val switchPlan = sourceSwitchPlan(newEpisode, openedSource, streamKey)
        val retrySameSource =
            !newEpisode &&
                openedSource != null &&
                openedSource == streamKey &&
                state.reopenRevision != openedRevision
        val restoreTracks = switchPlan.restoreTracks || retrySameSource
        if (!restoreTracks) chrome.selectedText = null
        openedPlaybackKey = state.playbackKey
        openedSource = streamKey
        openedRevision = state.reopenRevision
        openedSubtitles = stream.subtitles
        if (
            shouldResetQualityChoice(
                newEpisode = newEpisode,
                sourceSwitched = switchPlan.resetQuality,
                newStreamUrl = stream.url,
                choice = chrome.qualityChoice
            )
        ) {
            chrome.qualityChoice = QualityChoice.Auto
            controller.useVideoGroup(null)
        }
        val restore =
            if (restoreTracks) {
                val source = RestoreSource(chrome.selectedAudio, chrome.selectedText)
                restoreSource = source
                TrackRestore(
                    audio = trackChoice(source.audio, controller.audioGroups),
                    text = trackChoice(source.text, controller.textGroups),
                    audioStillWanted = { chrome.selectedAudio == source.audio },
                    textStillWanted = { chrome.selectedText == source.text }
                )
            } else {
                restoreSource = null
                null
            }
        controller.open(
            stream,
            state.startPositionMs,
            state.mediaMetadata(state.title, state.caption),
            resetSpeed = newEpisode,
            restore = restore
        )
        vm.notePlaybackOpened(state)
        chrome.visible = true
    }

    // The race publishes the stream first and lets subtitles arrive later. Re-open the same source
    // at the current position so DefaultMediaSourceFactory can attach the new tracks.
    LaunchedEffect(state.subtitleRevision) {
        if (!state.embedPlayback || state.subtitleRevision == 0) return@LaunchedEffect
        val stream = state.stream ?: return@LaunchedEffect
        if (stream.subtitles == openedSubtitles) return@LaunchedEffect
        openedSubtitles = stream.subtitles
        val source = RestoreSource(chrome.selectedAudio, chrome.selectedText)
        restoreSource = source
        val restore =
            TrackRestore(
                audio = trackChoice(source.audio, controller.audioGroups),
                text = trackChoice(source.text, controller.textGroups),
                audioStillWanted = { chrome.selectedAudio == source.audio },
                textStillWanted = { chrome.selectedText == source.text }
            )
        val wasPlaying = controller.player.playWhenReady
        controller.open(
            stream,
            controller.player.currentPosition,
            state.mediaMetadata(state.title, state.caption),
            resetSpeed = false,
            restore = restore
        )
        vm.notePlaybackOpened(state)
        controller.player.playWhenReady = wasPlaying
        chrome.visible = true
    }

    // A late preferred source asks the screen to switch at the current position; the existing
    // stream effect then restores tracks through the normal source-switch path.
    LaunchedEffect(state.autoSelect) {
        val index = state.autoSelect ?: return@LaunchedEffect
        val position = controller.player.currentPosition.takeIf { it > 0L }
        vm.autoSelect(index, position)
    }

    LaunchedEffect(state.sourceNotice) {
        if (state.sourceNotice == null) return@LaunchedEffect
        delay(SOURCE_NOTICE_MILLIS)
        vm.clearSourceNotice()
    }

    // The rebuilt source may use a different track group id; show the selection that really applied.
    // A manual pick during the rebuffer wins: only sync when chrome still holds the captured choice.
    LaunchedEffect(controller.restoredAudio, controller.restoredText) {
        val source = restoreSource ?: return@LaunchedEffect
        if (chrome.selectedAudio == source.audio) {
            controller.restoredAudio?.let { chrome.selectedAudio = it }
        }
        if (chrome.selectedText == source.text) {
            controller.restoredText?.let { chrome.selectedText = it }
        }
    }

    LaunchedEffect(state.loading) {
        if (state.loading) controller.player.pause()
    }

    // No background playback: leaving the app saves and pauses, and the screen brightness goes
    // back to the system.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        vm.saveProgress(
            controller.player.currentPosition,
            controller.player.duration.coerceAtLeast(0L)
        )
        controller.player.pause()
        gestures.releaseBrightness()
    }

    // Progressive sources arrive through the player's view model and append options without
    // reopening playback; nothing extra to start once the screen is composed.

    LaunchedEffect(state.playbackKey) {
        while (true) {
            controller.refreshPosition()
            delay(TICK_MILLIS)
        }
    }

    LaunchedEffect(state.playbackKey) {
        var lastPosition = Long.MIN_VALUE
        var lastDuration = Long.MIN_VALUE
        while (true) {
            delay(PROGRESS_SAVE_MILLIS)
            val position = controller.player.currentPosition
            val duration = controller.player.duration.coerceAtLeast(0L)
            if (position != lastPosition || duration != lastDuration) {
                lastPosition = position
                lastDuration = duration
                vm.saveProgress(position, duration)
            }
        }
    }

    // Auto-skip: jump past a marked window the first time the playhead lands in it.
    LaunchedEffect(state.playbackKey, state.skipTimes, autoSkipEnabled) {
        if (!autoSkipEnabled || state.skipTimes.isEmpty()) return@LaunchedEffect
        snapshotFlow { controller.positionMs }
            .collect { positionMs ->
                val window = state.skipTimes.windowAt(positionMs) ?: return@collect
                // Before the duration is known seekTo() would clamp the target to 0.
                if (controller.durationMs > 0L && skipper.consume(state.episode, window)) {
                    controller.seekTo(window.endMs)
                }
            }
    }

    LaunchedEffect(
        chrome.visible,
        controller.isPlaying,
        chrome.openSheet,
        chrome.interactionActive
    ) {
        // A sheet or an active chrome control (seek scrub, brightness drag) holds the bar open;
        // auto-hide starts over once the interaction ends.
        if (
            shouldAutoHideChrome(
                visible = chrome.visible,
                playing = controller.isPlaying,
                openSheet = chrome.openSheet,
                interactionActive = chrome.interactionActive
            )
        ) {
            delay(CHROME_TIMEOUT_MILLIS)
            if (
                shouldAutoHideChrome(
                    visible = chrome.visible,
                    playing = controller.isPlaying,
                    openSheet = chrome.openSheet,
                    interactionActive = chrome.interactionActive
                )
            ) {
                chrome.visible = false
            }
        }
    }

    LaunchedEffect(gestures.seekFeedback) {
        if (gestures.seekFeedback != null) {
            delay(SEEK_FEEDBACK_MILLIS)
            gestures.clearSeekFeedback()
        }
    }

    LaunchedEffect(gestures.hud) {
        if (gestures.hud != null) {
            delay(HUD_TIMEOUT_MILLIS)
            gestures.clearHud()
        }
    }

    // Up-next countdown ticks live in the ViewModel; zero triggers its guarded one-shot action.
    LaunchedEffect(state.upNextSeconds) {
        if (state.upNextSeconds == 0) {
            vm.playUpNextNow(
                context,
                controller.player.currentPosition,
                controller.player.duration.coerceAtLeast(0L)
            )
        }
    }

    LaunchedEffect(controller.textGroups, chrome.subtitleLanguage) {
        val language = chrome.subtitleLanguage
        if (language == null) {
            controller.useTextGroup(null)
            return@LaunchedEffect
        }
        // An explicit pick wins: it names one track, this loop only names a language.
        if (chrome.selectedText != null) return@LaunchedEffect

        val available =
            controller.textGroups.flatMap { group ->
                (0 until group.length).mapNotNull { index ->
                    group.getTrackFormat(index).language
                }
            }
        val chosen = SubtitleLanguages.chooseLanguage(available, language)
        // Pick the track that matches the language, not track 0 of whatever group contains it:
        // HLS providers can pack every language into one group, which is how Arabic got selected
        // on an English default.
        val match =
            if (chosen == null) {
                null
            } else {
                controller.textGroups.firstNotNullOfOrNull { group ->
                    (0 until group.length)
                        .firstOrNull { index ->
                            SubtitleLanguages.matches(
                                group.getTrackFormat(index).language,
                                chosen
                            )
                        }
                        ?.let { index -> group to index }
                }
            }
        android.util.Log.d(
            "MiruroPlayer",
            "subtitle effect: language=$language chosen=$chosen " +
                "groups=${controller.textGroups.size} match=${match != null}"
        )
        if (match != null) {
            controller.useTextGroup(match.first, match.second)
        }
    }

    val failure =
        playbackErrorUi(
            stateError = state.error,
            controllerError = controller.lastError,
            hasStream = state.stream != null,
            optionCount = state.options.size,
            // Embed episodes can be re-resolved from the player, so retry is always offered.
            isDirect = false
        )
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showChrome = chrome.visible && failure == null
    val showChromeState = rememberUpdatedState(showChrome)
    val hasPrevious = vm.hasPreviousEpisode()
    val hasNext = vm.hasNextEpisode()
    val navSlots =
        episodeNavSlots(
            isTvEmbed = state.isTvEmbed,
            loading = state.loading,
            hasPreviousTarget = hasPrevious,
            hasNextTarget = hasNext
        )
    val slidePx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val loadingCaption =
        playerLoadingLabel(
            loading = state.loading,
            hasStream = state.stream != null,
            buffering = controller.isBuffering
        )
    val reportChromeInteraction: (Boolean) -> Unit = { active ->
        chrome.interactionActive = active
        if (active) chrome.visible = true
    }
    val chipLaneBottom =
        if (isLandscape) PlayerDimens.ChipLaneBottomLandscape else PlayerDimens.ChipLaneBottom
    val qualityActionLabel =
        qualitySheetModel(
            groups = controller.videoGroups,
            currentStream = state.stream,
            options = state.options,
            selection = chrome.qualityChoice
        )
            .actionLabel

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .playerGestures(
                gestures = gestures,
                onTap = { chrome.visible = !chrome.visible },
                onDoubleTap = { zone ->
                    when (zone) {
                        ScreenZone.Left -> {
                            controller.seekBy(-SEEK_STEP_MILLIS)
                            gestures.showSeek(-SEEK_STEP_SECONDS)
                        }

                        ScreenZone.Right -> {
                            controller.seekBy(SEEK_STEP_MILLIS)
                            gestures.showSeek(SEEK_STEP_SECONDS)
                        }

                        ScreenZone.Center -> controller.togglePlayPause()
                    }
                },
                onHoldStart = controller::beginSpeedBoost,
                onHoldEnd = controller::endSpeedBoost,
                chromeVisible = { showChromeState.value }
            )
    ) {
        PlayerSurface(controller, subtitleStyle, chrome.visible, Modifier.fillMaxSize())

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(tween(CHROME_ANIMATION_MILLIS)),
            exit = fadeOut(tween(CHROME_ANIMATION_MILLIS))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .alpha(if (controller.isPlaying) 1f else 0.5f)
                    .background(PlayerTokens.VideoGradient)
            )
        }

        // The center transport shows the spinner while chrome is visible; otherwise the loading
        // caption carries its own spinner here.
        if (failure == null && loadingCaption != null) {
            PlayerLoadingOverlay(
                caption = loadingCaption,
                showSpinner = !showChrome,
                modifier =
                    if (showChrome) {
                        Modifier.align(Alignment.Center).offset(y = 52.dp)
                    } else {
                        Modifier.align(Alignment.Center)
                    }
            )
        }

        AnimatedVisibility(
            visible = showChrome,
            enter =
                fadeIn(tween(CHROME_ANIMATION_MILLIS)) +
                    slideInVertically(tween(CHROME_ANIMATION_MILLIS)) { -slidePx },
            exit =
                fadeOut(tween(CHROME_ANIMATION_MILLIS)) +
                    slideOutVertically(tween(CHROME_ANIMATION_MILLIS)) { -slidePx },
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
        ) {
            PlayerTopBar(
                title = state.title,
                episode = state.episode,
                provider = state.stream?.provider,
                caption = state.caption,
                isFullscreen = isFullscreen,
                onBack = onBack,
                onPreviousEpisode =
                    if (navSlots.previousEnabled && hasPrevious) {
                        {
                            vm.playPrevious(
                                context,
                                controller.player.currentPosition,
                                controller.player.duration.coerceAtLeast(0L)
                            )
                        }
                    } else {
                        null
                    },
                onNextEpisode =
                    if (navSlots.nextEnabled && hasNext) {
                        {
                            vm.playNext(
                                context,
                                controller.player.currentPosition,
                                controller.player.duration.coerceAtLeast(0L)
                            )
                        }
                    } else {
                        null
                    },
                onToggleFullscreen = { isFullscreen = !isFullscreen },
                onOpenInfo = onOpenInfo,
                showPreviousEpisode = navSlots.showPrevious,
                showNextEpisode = navSlots.showNext,
                landscape = isLandscape
            )
        }

        // Drawn after the top bar so its scrim never dims the Back chevron or brightness rail.
        AnimatedVisibility(
            visible = showChrome,
            enter =
                fadeIn(tween(CHROME_ANIMATION_MILLIS)) +
                    slideInHorizontally(tween(CHROME_ANIMATION_MILLIS)) { -slidePx },
            exit =
                fadeOut(tween(CHROME_ANIMATION_MILLIS)) +
                    slideOutHorizontally(tween(CHROME_ANIMATION_MILLIS)) { -slidePx },
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            PlayerLeftRail(
                includeBack = isLandscape,
                brightness = gestures.brightness,
                showFill = gestures.brightnessKnown,
                onBack = onBack,
                onBrightnessChange = gestures::setBrightnessFraction,
                onInteractionChanged = reportChromeInteraction
            )
        }

        AnimatedVisibility(
            visible = showChrome,
            enter =
                fadeIn(tween(CHROME_ANIMATION_MILLIS)) +
                    slideInVertically(tween(CHROME_ANIMATION_MILLIS)) { slidePx },
            exit =
                fadeOut(tween(CHROME_ANIMATION_MILLIS)) +
                    slideOutVertically(tween(CHROME_ANIMATION_MILLIS)) { slidePx },
            modifier = Modifier.align(Alignment.Center)
        ) {
            PlayerCenterCluster(
                controller = controller,
                loading = state.loading,
                onSeekBack = {
                    controller.seekBy(-SEEK_STEP_MILLIS)
                    controller.refreshPosition()
                },
                onSeekForward = {
                    controller.seekBy(SEEK_STEP_MILLIS)
                    controller.refreshPosition()
                }
            )
        }

        AnimatedVisibility(
            visible = showChrome,
            enter =
                fadeIn(tween(CHROME_ANIMATION_MILLIS)) +
                    slideInVertically(tween(CHROME_ANIMATION_MILLIS)) { slidePx },
            exit =
                fadeOut(tween(CHROME_ANIMATION_MILLIS)) +
                    slideOutVertically(tween(CHROME_ANIMATION_MILLIS)) { slidePx },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        ) {
            PlayerBottomBar(
                controller = controller,
                chrome = chrome,
                qualityActionLabel = qualityActionLabel,
                hasSources =
                    state.options.size > 1 ||
                        state.pendingSources.isNotEmpty() ||
                        state.unavailableSources.isNotEmpty(),
                skipTimes = state.skipTimes,
                landscape = isLandscape,
                onScrubbingChanged = reportChromeInteraction,
                onOpenSheet = { chrome.openSheet = it }
            )
        }

        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GestureHudOverlay(visibleGestureHud(gestures.hud, showChrome))
        }

        SeekFeedbackOverlay(
            feedback = gestures.seekFeedback,
            alignment =
                if ((gestures.seekFeedback?.seconds ?: 0) < 0) {
                    Alignment.CenterStart
                } else {
                    Alignment.CenterEnd
                }
        )

        SpeedBoostOverlay(controller.isSpeedBoosted)

        // Shared bottom-end stack: Up Next, sourceNotice and SkipPill never overlap each other.
        // Landscape puts the chip column beside the compact card so the stack stays below the top
        // controls even in short landscape windows; portrait stacks them vertically.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .then(
                    if (isLandscape) {
                        Modifier.padding(start = PlayerDimens.LeftRailWidth)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.BottomEnd
        ) {
            val countdown = state.upNextSeconds
            if (isLandscape && countdown != null) {
                Row(
                    modifier = Modifier.padding(end = 16.dp, bottom = chipLaneBottom),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.sourceNotice?.let { notice -> PlayerNoticeChip(notice) }
                        SkipPill(
                            windows = state.skipTimes,
                            positionMs = { controller.positionMs },
                            onClick = { controller.seekTo(it.endMs) }
                        )
                    }
                    UpNextCard(
                        secondsLeft = countdown,
                        nextEpisode = if (state.isTvEmbed) null else vm.nextEpisode(),
                        nextLabel = if (state.isTvEmbed) state.nextTarget?.label else null,
                        artworkUrl = state.artworkUrl,
                        compact = true,
                        onPlayNow = {
                            vm.playUpNextNow(
                                context,
                                controller.player.currentPosition,
                                controller.player.duration.coerceAtLeast(0L)
                            )
                        },
                        onCancel = { vm.cancelUpNextCountdown() }
                    )
                }
            } else {
                Column(
                    modifier = Modifier.padding(end = 16.dp, bottom = chipLaneBottom),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (countdown != null) {
                        UpNextCard(
                            secondsLeft = countdown,
                            nextEpisode = if (state.isTvEmbed) null else vm.nextEpisode(),
                            nextLabel = if (state.isTvEmbed) state.nextTarget?.label else null,
                            artworkUrl = state.artworkUrl,
                            compact = isLandscape,
                            onPlayNow = {
                                vm.playUpNextNow(
                                    context,
                                    controller.player.currentPosition,
                                    controller.player.duration.coerceAtLeast(0L)
                                )
                            },
                            onCancel = { vm.cancelUpNextCountdown() }
                        )
                    }
                    state.sourceNotice?.let { notice -> PlayerNoticeChip(notice) }
                    SkipPill(
                        windows = state.skipTimes,
                        positionMs = { controller.positionMs },
                        onClick = { controller.seekTo(it.endMs) }
                    )
                }
            }
        }

        if (failure != null) {
            PlaybackFailure(
                error = failure,
                onRetry = {
                    controller.clearError()
                    if (state.embedPlayback) {
                        if (state.stream != null) {
                            vm.retryCurrent(
                                controller.player.currentPosition.takeIf { it > 0L }
                            )
                        } else {
                            vm.retryEmbedResolution(context)
                        }
                    } else {
                        vm.load(state.episode)
                    }
                },
                onChooseSource = {
                    chrome.visible = true
                    chrome.openSheet = PlayerSheet.Sources
                },
                onBack = onBack
            )
        }
    }

    PlayerSheets(
        controller = controller,
        chrome = chrome,
        options = state.options,
        selectedSource = state.selected,
        pendingSources = state.pendingSources,
        unavailableSources = state.unavailableSources,
        currentStream = state.stream,
        onSelectSource = { index ->
            // Keep the position when swapping provider/server mid-episode.
            vm.select(index, controller.player.currentPosition)
        },
        onSelectQuality = { url ->
            val index = qualitySourceIndex(state.options, url, state.stream)
            if (index >= 0) vm.select(index, controller.player.currentPosition)
        },
        style = subtitleStyle,
        onStyleChange = { updated ->
            subtitleStyle = updated
            styles.saveSubtitleStyle(updated)
        }
    )
}

@Composable
private fun PlaybackFailure(
    error: PlaybackErrorUi,
    onRetry: () -> Unit,
    onChooseSource: () -> Unit,
    onBack: () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.82f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 360.dp)
                .clip(PlayerTokens.PanelShape)
                .background(PlayerTokens.PanelSurface)
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = PlayerTokens.Danger,
                modifier = Modifier.size(28.dp)
            )
            Text(
                "Cannot play this episode",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Text(
                error.message,
                color = PlayerTokens.IconSecondary,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (error.canRetry) {
                    PlayerFlatButton(
                        label = "Retry",
                        onClick = onRetry,
                        color = PlayerTokens.Accent
                    )
                }
                if (error.canChooseSource) {
                    PlayerFlatButton(
                        label = "Choose source",
                        onClick = onChooseSource
                    )
                }
                PlayerFlatButton(
                    label = "Back",
                    onClick = onBack,
                    color = PlayerTokens.IconSecondary
                )
            }
        }
    }
}

private const val TICK_MILLIS = 250L
private const val SEEK_FEEDBACK_MILLIS = 700L
private const val PROGRESS_SAVE_MILLIS = 5_000L
private const val CHROME_TIMEOUT_MILLIS = 4_000L
private const val CHROME_ANIMATION_MILLIS = 180
private const val HUD_TIMEOUT_MILLIS = 800L
private const val SOURCE_NOTICE_MILLIS = 2_500L

/** Title / subtitle / artwork for the notification-shade media controls. */
private fun PlayerUiState.mediaMetadata(
    showTitle: String,
    caption: String?
): androidx.media3.common.MediaMetadata {
    val title =
        when {
            showTitle.isBlank() -> caption ?: "Episode $episode"
            caption != null -> "$showTitle · $caption"
            else -> "$showTitle · EP $episode"
        }
    return androidx.media3.common.MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(stream?.provider?.let { "Mieru · $it" } ?: "Mieru")
        .setArtworkUri(artworkUrl?.let { android.net.Uri.parse(it) })
        .build()
}

/** The sheet selections captured before the late re-open. */
private data class RestoreSource(val audio: Pair<String, Int>?, val text: Pair<String, Int>?)

/** Captures the chosen track's language and label before the media source is rebuilt. */
private fun trackChoice(selection: Pair<String, Int>?, groups: List<Tracks.Group>): TrackChoice? {
    val (groupId, trackIndex) = selection ?: return null
    val format =
        groups
            .firstOrNull { it.mediaTrackGroup.id == groupId }
            ?.let { group -> runCatching { group.getTrackFormat(trackIndex) }.getOrNull() }
    return TrackChoice(
        groupId = groupId,
        language = format?.language,
        label = format?.label,
        trackIndex = trackIndex
    )
}
