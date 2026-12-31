package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.SkipTime
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.SubtitleStyle
import cx.miruro.app.data.embed.normalizeProviderKey
import cx.miruro.app.data.embed.outerProviderLabel
import cx.miruro.app.data.embed.sourceSupportingText
import cx.miruro.app.data.embed.unavailableSourceRowLabel
import cx.miruro.app.data.subtitles.SubtitleLanguages
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.MiruroTheme
import cx.miruro.app.ui.PlayerColors
import cx.miruro.app.ui.SlateDarkColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.SlateIconTile
import cx.miruro.app.ui.components.SlateIcons

internal enum class PlayerSheet {
    None,
    Episodes,
    Sources,
    Subtitles,
    SubtitleStyle,
    Audio,
    Quality,
    Speed
}

/** Chrome auto-hides only while playing, with no sheet open and no active chrome interaction. */
internal fun shouldAutoHideChrome(
    visible: Boolean,
    playing: Boolean,
    openSheet: PlayerSheet,
    interactionActive: Boolean
): Boolean = visible && playing && openSheet == PlayerSheet.None && !interactionActive

/** Transient chrome state: visibility, which sheet is open, chosen tracks. */
@Stable
internal class PlayerChromeState(
    preferredSubtitleLanguage: String = SubtitleLanguages.preferred()
) {
    var visible by mutableStateOf(true)
    var openSheet by mutableStateOf(PlayerSheet.None)
    var interactionActive by mutableStateOf(false)
    var subtitleLanguage by mutableStateOf<String?>(preferredSubtitleLanguage)

    /**
     * The track the viewer picked, as track-group id and index: ExoPlayer rebuilds the group
     * objects as tracks change, so identity cannot be the marker. Several tracks share a language,
     * which is why the language name is not either.
     */
    var selectedText by mutableStateOf<Pair<String, Int>?>(null)
    var selectedAudio by mutableStateOf<Pair<String, Int>?>(null)
    var qualityChoice by mutableStateOf<QualityChoice>(QualityChoice.Auto)

    /** Video fills the screen by cropping edge overflow; false keeps the fit letterbox. */
    var fillScreen by mutableStateOf(false)
}

private val EPISODE_TITLE_SUFFIX = Regex("""\s*·\s*EP\s*\d+\s*$""", RegexOption.IGNORE_CASE)

/** Show title without a trailing " · EP n" hand-off suffix; middle dots stay intact. */
internal fun playerDisplayTitle(title: String): String {
    val stripped = title.replace(EPISODE_TITLE_SUFFIX, "").trim()
    return stripped.ifBlank { title.trim() }
}

/** "S1 E4 · The Land Where Souls Rest": caption line built from the episode data. */
internal fun playerCaptionLine(caption: String?, episode: Int, episodeTitle: String?): String {
    val base = caption?.takeIf { it.isNotBlank() } ?: "EP $episode"
    val title = episodeTitle?.trim()?.takeIf { it.isNotEmpty() }
    return if (title != null) "$base · $title" else base
}

@Composable
internal fun PlayerTopBar(
    title: String,
    caption: String,
    onBack: () -> Unit,
    onOpenInfo: (() -> Unit)?
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlayerDimens.TopScrimLandscape)
            .background(PlayerTokens.ScrimTop)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = 16.dp, end = 28.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayerFlatIconButton(
                icon = SlateIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBack,
                iconSize = 20.dp,
                tint = PlayerColors.White
            )
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    title.ifBlank { "Now playing" },
                    color = PlayerColors.White,
                    style = PlayerType.TopTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    caption,
                    color = PlayerColors.White70,
                    style = PlayerType.TopCaption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onOpenInfo != null) {
                Box(
                    modifier = Modifier
                        .heightIn(min = PlayerDimens.TouchTarget)
                        .widthIn(min = PlayerDimens.TouchTarget)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onOpenInfo),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Details", color = PlayerColors.White90, style = SlateTypography.Info)
                }
            }
        }
    }
}

@Composable
internal fun PlayerBottomBar(
    controller: PlayerController,
    chrome: PlayerChromeState,
    qualityActionLabel: String,
    hasSources: Boolean,
    showEpisodes: Boolean,
    skipTimes: List<SkipTime>,
    navSlots: EpisodeNavSlots,
    onPreviousEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    onScrubbingChanged: (Boolean) -> Unit,
    onOpenSheet: (PlayerSheet) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlayerDimens.BottomScrimLandscape)
            .background(PlayerTokens.ScrimBottom)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = 28.dp, end = 28.dp, bottom = 42.dp)
        ) {
            PlayerSeekBar(
                controller = controller,
                skipTimes = skipTimes,
                onScrubbingChanged = onScrubbingChanged
            )
            Spacer(Modifier.height(10.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compactActions = actionRowIsCompact(maxWidth.value, showEpisodes)
                val actionScroll = rememberScrollState()
                val rowModifier =
                    if (compactActions) {
                        Modifier.fillMaxWidth().horizontalScroll(actionScroll)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                Row(
                    modifier = rowModifier,
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement =
                        if (compactActions) {
                            Arrangement.spacedBy(18.dp)
                        } else {
                            Arrangement.SpaceBetween
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        if (showEpisodes) {
                            PlayerFlatAction(
                                icon = SlateIcons.Library,
                                label = "Episodes",
                                contentDescription = "Episodes",
                                onClick = { onOpenSheet(PlayerSheet.Episodes) }
                            )
                        }
                        val speed = formatSpeed(controller.playbackSpeed)
                        PlayerFlatAction(
                            icon = SlateIcons.Gauge,
                            label = "Speed $speed",
                            contentDescription = "Playback speed $speed",
                            onClick = { onOpenSheet(PlayerSheet.Speed) }
                        )
                        if (hasSources) {
                            PlayerFlatAction(
                                icon = SlateIcons.Layers,
                                label = "Sources",
                                contentDescription = "Sources",
                                onClick = { onOpenSheet(PlayerSheet.Sources) }
                            )
                        }
                        val subtitlesOff = chrome.subtitleLanguage == null
                        PlayerFlatAction(
                            icon = SlateIcons.Subtitles,
                            label = "Subtitles",
                            contentDescription =
                                if (subtitlesOff) "Subtitles off" else "Subtitles",
                            onClick = { onOpenSheet(PlayerSheet.Subtitles) }
                        )
                        PlayerFlatAction(
                            icon = SlateIcons.Volume2,
                            label = "Audio",
                            contentDescription = "Audio tracks",
                            onClick = { onOpenSheet(PlayerSheet.Audio) }
                        )
                        PlayerFlatAction(
                            icon = SlateIcons.SlidersHorizontal,
                            label = "Quality $qualityActionLabel",
                            contentDescription = "Quality: $qualityActionLabel",
                            onClick = { onOpenSheet(PlayerSheet.Quality) }
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        val showNav = navSlots.showPrevious || navSlots.showNext
                        if (showNav) {
                            DividerTick()
                        }
                        if (navSlots.showPrevious) {
                            PlayerNavAction(
                                icon = SlateIcons.SkipBack,
                                label = "Prev",
                                contentDescription = "Previous episode",
                                enabled = navSlots.previousEnabled && onPreviousEpisode != null,
                                onClick = { onPreviousEpisode?.invoke() }
                            )
                        }
                        if (navSlots.showNext) {
                            PlayerNavAction(
                                icon = SlateIcons.SkipForward,
                                label = "Next",
                                contentDescription = "Next episode",
                                enabled = navSlots.nextEnabled && onNextEpisode != null,
                                onClick = { onNextEpisode?.invoke() }
                            )
                        }
                        PlayerFlatIconButton(
                            icon =
                                if (chrome.fillScreen) {
                                    SlateIcons.Minimize2
                                } else {
                                    SlateIcons.Maximize2
                                },
                            contentDescription =
                                if (chrome.fillScreen) "Fit screen" else "Fill screen",
                            onClick = { chrome.fillScreen = !chrome.fillScreen },
                            iconSize = 16.dp,
                            tint =
                                if (chrome.fillScreen) {
                                    PlayerColors.Accent
                                } else {
                                    PlayerColors.White70
                                },
                            alignTop = true
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DividerTick() {
    Box(Modifier.width(1.dp).height(14.dp).background(PlayerColors.White20))
}

@Composable
internal fun PlayerNoticeChip(notice: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(PlayerTokens.ChipShape)
            .background(PlayerTokens.ScrimChip)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            notice,
            color = PlayerColors.White,
            style = SlateTypography.SubtitleAction
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSheets(
    controller: PlayerController,
    chrome: PlayerChromeState,
    options: List<StreamOption>,
    selectedSource: Int,
    onSelectSource: (Int) -> Unit,
    style: SubtitleStyle,
    onStyleChange: (SubtitleStyle) -> Unit,
    pendingSources: List<String> = emptyList(),
    unavailableSources: List<String> = emptyList(),
    currentStream: ResolvedStream? = null,
    onSelectQuality: (String) -> Unit = {},
    pickerState: EpisodePickerState = EpisodePickerState.Hidden,
    onSelectPickerSeason: (Int) -> Unit = {},
    onRetryPicker: () -> Unit = {},
    onSelectPickerEpisode: (Int, Int) -> Boolean = { _, _ -> false },
    onEpisodesClosed: () -> Unit = {}
) {
    val open = chrome.openSheet
    if (open == PlayerSheet.None) return

    val dismiss = {
        if (chrome.openSheet == PlayerSheet.Episodes) onEpisodesClosed()
        chrome.openSheet = PlayerSheet.None
    }

    // The player is always a dark cinema surface; force the dark scheme so a light system theme
    // cannot flash a pale sheet over the video.
    MiruroTheme(dark = true) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState = sheetState,
            containerColor = SlateDarkColors.surface,
            contentColor = SlateDarkColors.text,
            scrimColor = Color.Black.copy(alpha = 0.55f),
            shape = RoundedCornerShape(topStart = SlateRadii.Sheet, topEnd = SlateRadii.Sheet),
            dragHandle = null
        ) {
            val maxHeight = sheetMaxHeightDp(LocalConfiguration.current.screenHeightDp).dp
            when (open) {
                PlayerSheet.Episodes -> SlateSheetFrame(
                    title = "Episodes",
                    onClose = dismiss,
                    maxHeight = maxHeight,
                    scrollable = false
                ) {
                    EpisodePickerContent(
                        state = pickerState,
                        onSelectSeason = onSelectPickerSeason,
                        onRetry = onRetryPicker,
                        onSelectEpisode = { season, episode ->
                            if (onSelectPickerEpisode(season, episode)) dismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                PlayerSheet.Sources -> SlateSheetFrame("Sources", dismiss, maxHeight) {
                    val ready = options.size + pendingSources.size
                    val total = ready + unavailableSources.size
                    SourcesStatusRow(
                        sourcesStatusText(ready, total, pendingSources.size)
                    )
                    val availableUrls = options.mapTo(HashSet()) { it.stream.url }
                    val hasPending = pendingSources.isNotEmpty()
                    val hasUnavailable = unavailableSources.isNotEmpty()
                    options.forEachIndexed { index, option ->
                        SlateSheetRow(
                            title = sourceSheetTitle(option),
                            subtitle =
                                sourceSupportingText(
                                    option.stream,
                                    option.subtitleCount,
                                    availableUrls
                                ),
                            icon = sourceProviderIcon(option),
                            selected = index == selectedSource,
                            showDivider =
                                hasPending || hasUnavailable || index != options.lastIndex,
                            onClick = {
                                onSelectSource(index)
                                dismiss()
                            }
                        )
                    }
                    pendingSources.forEachIndexed { index, label ->
                        SlateSheetRow(
                            title = label,
                            subtitle = "Resolving…",
                            icon = providerIconFor(normalizeProviderKey(label)),
                            enabled = false,
                            showDivider = hasUnavailable || index != pendingSources.lastIndex,
                            trailing = {
                                Icon(
                                    SlateIcons.RefreshCw,
                                    contentDescription = null,
                                    tint = LocalSlateColors.current.text2,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = {}
                        )
                    }
                    unavailableSources.forEachIndexed { index, label ->
                        SlateSheetRow(
                            title = unavailableSourceRowLabel(label),
                            subtitle = "No working source",
                            icon = providerIconFor(normalizeProviderKey(label)),
                            enabled = false,
                            showDivider = index != unavailableSources.lastIndex,
                            onClick = {}
                        )
                    }
                }

                PlayerSheet.Subtitles -> SlateSheetFrame("Subtitles", dismiss, maxHeight) {
                    val activeLanguage =
                        chrome.subtitleLanguage?.let { language ->
                            val available =
                                controller.textGroups.flatMap { group ->
                                    (0 until group.length).mapNotNull { index ->
                                        group.getTrackFormat(index).language
                                    }
                                }
                            SubtitleLanguages.chooseLanguage(available, language)
                        }
                    SlateSheetRow(
                        title = "Off",
                        icon = SlateIcons.X,
                        selected = chrome.subtitleLanguage == null,
                        onClick = {
                            chrome.subtitleLanguage = null
                            chrome.selectedText = null
                            controller.useTextGroup(null)
                            dismiss()
                        }
                    )
                    if (controller.textGroups.isEmpty()) {
                        SlateSheetRow(
                            title = "No subtitles in this source",
                            icon = SlateIcons.Subtitles,
                            enabled = false,
                            onClick = {}
                        )
                    }
                    controller.textGroups.forEach { group ->
                        (0 until group.length).forEach { index ->
                            val format = group.getTrackFormat(index)
                            val label = subtitleLabel(format)
                            SlateSheetRow(
                                title = label,
                                subtitle = format.language,
                                icon = SlateIcons.Subtitles,
                                selected =
                                    chrome.selectedText?.let { (groupId, picked) ->
                                        group.mediaTrackGroup.id == groupId && picked == index
                                    } ?: (
                                        activeLanguage != null &&
                                            SubtitleLanguages.matches(
                                                format.language,
                                                activeLanguage
                                            )
                                        ),
                                onClick = {
                                    chrome.subtitleLanguage =
                                        SubtitleLanguages.normalize(format.language)
                                            ?: format.language?.takeIf { it.isNotBlank() }
                                            ?: label
                                    chrome.selectedText = group.mediaTrackGroup.id to index
                                    controller.useTextGroup(group, index)
                                    dismiss()
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    SlateSheetRow(
                        title = "Search OpenSubtitles",
                        subtitle = "Not available yet",
                        icon = SlateIcons.RefreshCw,
                        enabled = false,
                        onClick = {}
                    )
                    SlateSheetRow(
                        title = "Subtitle style",
                        icon = SlateIcons.SlidersHorizontal,
                        accentIcon = true,
                        trailing = { ChevronTrailing() },
                        showDivider = false,
                        onClick = { chrome.openSheet = PlayerSheet.SubtitleStyle }
                    )
                }

                PlayerSheet.SubtitleStyle -> SlateSheetFrame("Subtitle style", dismiss, maxHeight) {
                    PillGridSection(
                        label = "Size",
                        options = listOf("S", "M", "L", "XL").map { it to it },
                        selected = style.size,
                        onSelect = { onStyleChange(style.copy(size = it)) }
                    )
                    PillGridSection(
                        label = "Colour",
                        options = listOf("White", "Yellow", "Cyan").map { it to it },
                        selected = style.color,
                        onSelect = { onStyleChange(style.copy(color = it)) }
                    )
                    PillGridSection(
                        label = "Background",
                        options = listOf("None", "Dim", "Solid").map { it to it },
                        selected = style.background,
                        onSelect = { onStyleChange(style.copy(background = it)) }
                    )
                    PillGridSection(
                        label = "Outline",
                        options = listOf(true to "On", false to "Off"),
                        selected = style.outline,
                        onSelect = { onStyleChange(style.copy(outline = it)) }
                    )
                }

                PlayerSheet.Audio -> SlateSheetFrame("Audio", dismiss, maxHeight) {
                    val trackRows =
                        controller.audioGroups.flatMap { group ->
                            (0 until group.length).map { index -> group to index }
                        }
                    if (trackRows.isEmpty()) {
                        SlateSheetRow(
                            title = "No audio tracks in this source",
                            icon = SlateIcons.Volume2,
                            enabled = false,
                            onClick = {}
                        )
                    }
                    trackRows.forEach { (group, index) ->
                        val format = group.getTrackFormat(index)
                        val label = audioLabel(format.language, format.label)
                        val supporting =
                            format.label?.trim()?.takeIf {
                                it.isNotEmpty() && !it.equals(label, ignoreCase = true)
                            } ?: format.language
                        SlateSheetRow(
                            title = label,
                            subtitle = supporting,
                            icon = SlateIcons.Volume2,
                            selected =
                                chrome.selectedAudio?.let { (groupId, picked) ->
                                    group.mediaTrackGroup.id == groupId && picked == index
                                } ?: false,
                            onClick = {
                                chrome.selectedAudio = group.mediaTrackGroup.id to index
                                controller.useAudioGroup(group, index)
                                dismiss()
                            }
                        )
                    }
                    SheetFooterRow(
                        icon = SlateIcons.Info,
                        text = "Default track follows Sub / Dub in Settings"
                    )
                }

                PlayerSheet.Quality -> SlateSheetFrame("Quality", dismiss, maxHeight) {
                    val model =
                        qualitySheetModel(
                            groups = controller.videoGroups,
                            currentStream = currentStream,
                            options = options,
                            selection = chrome.qualityChoice
                        )
                    if (model.showAuto) {
                        SlateSheetRow(
                            title = "Auto",
                            subtitle = "Adaptive · best available",
                            icon = SlateIcons.Sparkles,
                            selected = model.autoSelected,
                            showDivider = model.options.isNotEmpty(),
                            onClick = {
                                chrome.qualityChoice = QualityChoice.Auto
                                controller.useVideoGroup(null)
                                model.masterUrl
                                    ?.takeIf { it != currentStream?.url }
                                    ?.let(onSelectQuality)
                                dismiss()
                            }
                        )
                    }
                    model.options.forEachIndexed { index, option ->
                        SlateSheetRow(
                            title = option.displayLabel,
                            subtitle = qualitySupportingText(option),
                            icon =
                                if (index == 0) SlateIcons.Maximize2 else SlateIcons.Layers,
                            selected = option.selected,
                            showDivider = index != model.options.lastIndex,
                            onClick = {
                                val target = option.track
                                val group =
                                    target?.let { track ->
                                        controller.videoGroups.firstOrNull {
                                            it.mediaTrackGroup.id == track.groupId
                                        }
                                    }
                                when {
                                    target != null &&
                                        group != null &&
                                        target.trackIndex in 0 until group.length -> {
                                        chrome.qualityChoice =
                                            QualityChoice.Track(
                                                groupId = target.groupId,
                                                trackIndex = target.trackIndex,
                                                label = option.label,
                                                height = option.height
                                            )
                                        controller.useVideoGroup(group, target.trackIndex)
                                    }

                                    !option.url.isNullOrBlank() -> {
                                        chrome.qualityChoice =
                                            QualityChoice.Url(option.url, option.label)
                                        controller.useVideoGroup(null)
                                        onSelectQuality(option.url)
                                    }
                                }
                                dismiss()
                            }
                        )
                    }
                }

                PlayerSheet.Speed -> SlateSheetFrame("Speed", dismiss, maxHeight) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PLAYBACK_SPEEDS.chunked(3).forEach { rowSpeeds ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowSpeeds.forEach { speed ->
                                    ChoicePill(
                                        label = formatSpeed(speed),
                                        selected = controller.playbackSpeed == speed,
                                        onClick = {
                                            controller.playbackSpeed = speed
                                            dismiss()
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowSpeeds.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    SheetFooterRow(
                        icon = SlateIcons.Gauge,
                        text = "Normal playback speed",
                        iconSize = 14.dp
                    )
                }

                PlayerSheet.None -> Unit
            }
        }
    }
}

@Composable
private fun SlateSheetFrame(
    title: String,
    onClose: () -> Unit,
    maxHeight: Dp,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
        SheetHeader(title, onClose)
        val bodyModifier = Modifier.fillMaxWidth().weight(1f, fill = false)
        if (scrollable) {
            Column(modifier = bodyModifier.verticalScroll(rememberScrollState())) {
                content()
                Spacer(Modifier.height(24.dp))
            }
        } else {
            Column(modifier = bodyModifier, content = content)
        }
    }
}

@Composable
private fun SheetHeader(title: String, onClose: () -> Unit) {
    val colors = LocalSlateColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = SlateTypography.SheetTitle,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                SlateIcons.X,
                contentDescription = "Close",
                tint = colors.text2,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SlateSheetRow(
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    accentIcon: Boolean = false,
    showDivider: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalSlateColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (icon != null) {
                val iconTint =
                    when {
                        !enabled -> colors.text3
                        selected || accentIcon -> colors.accent
                        else -> colors.text2
                    }
                SlateIconTile(
                    icon = icon,
                    size = 36.dp,
                    selected = selected,
                    iconTint = iconTint
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    title,
                    style = SlateTypography.SheetRowTitle,
                    color = if (enabled) colors.text else colors.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = SlateTypography.SubtitleAction,
                        color = if (enabled) colors.text2 else colors.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Icon(
                    SlateIcons.Check,
                    contentDescription = null,
                    tint = if (enabled) colors.accent else colors.text3,
                    modifier = Modifier.size(18.dp)
                )
            }
            trailing?.invoke()
        }
        if (showDivider) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        }
    }
}

@Composable
private fun ChevronTrailing() {
    Icon(
        SlateIcons.ChevronRight,
        contentDescription = null,
        tint = LocalSlateColors.current.text2,
        modifier = Modifier.size(18.dp)
    )
}

@Composable
private fun SourcesStatusRow(text: String) {
    val colors = LocalSlateColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            SlateIcons.RefreshCw,
            contentDescription = null,
            tint = colors.text2,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text,
            style = PlayerType.SourceStatus,
            color = colors.text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SheetFooterRow(icon: ImageVector, text: String, iconSize: Dp = 13.dp) {
    val colors = LocalSlateColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .padding(start = 18.dp, end = 18.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.text2,
            modifier = Modifier.size(iconSize)
        )
        Text(
            text,
            style = SlateTypography.SubtitleAction,
            color = colors.text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun <T> PillGridSection(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val colors = LocalSlateColors.current
    Text(
        label,
        style = PlayerType.SectionLabel,
        color = colors.text2,
        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 8.dp)
    )
    val columns =
        when {
            options.size == 4 -> 2
            options.size == 2 -> 2
            else -> 3
        }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        options.chunked(columns).forEach { rowOptions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowOptions.forEach { (value, text) ->
                    ChoicePill(
                        label = text,
                        selected = value == selected,
                        onClick = { onSelect(value) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(columns - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(SlateRadii.SpeedChip)
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(if (selected) colors.accent else colors.surface2)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(
                SlateIcons.Check,
                contentDescription = null,
                tint = colors.primaryButtonText,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            label,
            style = PlayerType.SpeedLabel,
            color = if (selected) colors.primaryButtonText else colors.text,
            maxLines = 1
        )
    }
}

internal fun sourcesStatusText(ready: Int, total: Int, pending: Int): String {
    val base = "$ready of $total ready"
    return if (pending > 0) "$base · resolving in background" else base
}

internal fun sourceSheetTitle(option: StreamOption): String {
    val stream = option.stream
    val provider =
        outerProviderLabel(stream.provider).ifBlank {
            stream.providerId.trim().ifBlank { option.label.substringBefore(" · ").trim() }
        }
    val server =
        stream.server.trim().ifBlank {
            val parts = stream.provider.split(" · ")
            if (parts.size > 1) parts[1].trim() else ""
        }
    return when {
        provider.isBlank() -> option.label
        server.isNotBlank() -> "$provider · $server"
        else -> provider
    }
}

internal fun sourceProviderIcon(option: StreamOption): ImageVector = providerIconFor(
    normalizeProviderKey(
        option.stream.providerId.ifBlank { outerProviderLabel(option.stream.provider) }
    )
)

private fun providerIconFor(key: String): ImageVector = when {
    key.contains("vidrock") -> SlateIcons.CirclePlay
    key.contains("vidy") -> SlateIcons.Layers
    key.contains("vidlink") -> SlateIcons.Film
    key.contains("vidzee") -> SlateIcons.Tv
    else -> SlateIcons.Clapperboard
}

internal fun qualitySupportingText(option: QualityOption): String? = listOfNotNull(
    option.supporting?.takeIf { it.isNotBlank() },
    option.track?.let { "track ${it.trackIndex + 1}" }
).joinToString(" · ").takeIf { it.isNotBlank() }

private fun subtitleLabel(format: Format): String =
    SubtitleLanguages.cleanLabel(format.language, format.label)

internal fun audioLabel(language: String?, label: String?): String =
    languageName(language) ?: label ?: "Track"

/** Readable name for two- and three-letter codes; null when the code is unknown. */
internal fun languageName(code: String?): String? = SubtitleLanguages.displayName(code)
