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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.SkipTime
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.SubtitleStyle
import cx.miruro.app.data.embed.sourceSupportingText
import cx.miruro.app.data.embed.unavailableSourceRowLabel
import cx.miruro.app.data.subtitles.SubtitleLanguages
import cx.miruro.app.ui.DarkColors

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
}

@Composable
internal fun PlayerTopBar(
    title: String,
    episode: Int,
    provider: String?,
    isFullscreen: Boolean,
    onBack: () -> Unit,
    onPreviousEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    onToggleFullscreen: () -> Unit,
    onOpenInfo: (() -> Unit)?,
    /** Overrides the "EP n" subtitle, for a stream with no episode list behind it. */
    caption: String? = null,
    /** TV reserves both episode slots, disabled when unavailable, so Info never shifts position. */
    showPreviousEpisode: Boolean = onPreviousEpisode != null,
    showNextEpisode: Boolean = onNextEpisode != null,
    landscape: Boolean = false
) {
    val scrimHeight =
        if (landscape) PlayerDimens.TopScrimLandscape else PlayerDimens.TopScrimPortrait
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = scrimHeight)
            .background(PlayerTokens.ScrimTop)
    ) {
        val compactBar = topBarIsCompact(maxWidth.value)
        val startPadding = if (compactBar) 4.dp else 8.dp
        val endPadding = if (compactBar) 4.dp else 8.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = startPadding, end = endPadding, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactBar) 2.dp else 4.dp)
        ) {
            PlayerFlatIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                onClick = onBack
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = if (compactBar) 0.dp else 2.dp)
            ) {
                Text(
                    title.ifBlank { "Now playing" },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (compactBar) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!compactBar) {
                    Text(
                        caption ?: ("EP $episode" + (provider?.let { " · $it" } ?: "")),
                        color = PlayerTokens.IconSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compactBar) 0.dp else 2.dp)
            ) {
                if (onOpenInfo != null) {
                    PlayerFlatIconButton(
                        icon = Icons.Filled.Info,
                        contentDescription = "Info",
                        onClick = onOpenInfo
                    )
                }
                if (showPreviousEpisode) {
                    PlayerFlatIconButton(
                        icon = PlayerIcons.SkipPrevious,
                        contentDescription = "Previous episode",
                        enabled = onPreviousEpisode != null,
                        onClick = onPreviousEpisode ?: {}
                    )
                }
                if (showNextEpisode) {
                    PlayerFlatIconButton(
                        icon = PlayerIcons.SkipNext,
                        contentDescription = "Next episode",
                        enabled = onNextEpisode != null,
                        onClick = onNextEpisode ?: {}
                    )
                }
                PlayerFlatIconButton(
                    icon = if (isFullscreen) PlayerIcons.FullscreenExit else PlayerIcons.Fullscreen,
                    contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                    onClick = onToggleFullscreen
                )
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
    landscape: Boolean,
    onScrubbingChanged: (Boolean) -> Unit,
    onOpenSheet: (PlayerSheet) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(
                min = if (landscape) {
                    PlayerDimens.BottomScrimLandscape
                } else {
                    PlayerDimens.BottomScrimPortrait
                }
            )
            .background(PlayerTokens.ScrimBottom)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(
                    start = if (landscape) 24.dp else 12.dp,
                    end = if (landscape) 24.dp else 12.dp,
                    bottom = 10.dp
                )
        ) {
            PlayerSeekBar(
                controller = controller,
                skipTimes = skipTimes,
                onScrubbingChanged = onScrubbingChanged
            )
            Spacer(Modifier.height(4.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compactActions = actionRowIsCompact(maxWidth.value, showEpisodes)
                val actionScroll = rememberScrollState()
                val rowModifier =
                    if (compactActions) {
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(actionScroll)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                Row(
                    modifier = rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        if (compactActions) {
                            Arrangement.spacedBy(2.dp)
                        } else {
                            Arrangement.SpaceBetween
                        }
                ) {
                    if (showEpisodes) {
                        PlayerFlatAction(
                            icon = PlayerIcons.Episodes,
                            label = "Episodes",
                            contentDescription = "Episodes",
                            onClick = { onOpenSheet(PlayerSheet.Episodes) },
                            compact = compactActions
                        )
                    }
                    val speed = formatSpeed(controller.playbackSpeed)
                    PlayerFlatAction(
                        icon = PlayerIcons.Speed,
                        label = "Speed $speed",
                        contentDescription = "Playback speed $speed",
                        onClick = { onOpenSheet(PlayerSheet.Speed) },
                        compact = compactActions
                    )
                    if (hasSources) {
                        PlayerFlatAction(
                            icon = PlayerIcons.Sources,
                            label = "Sources",
                            contentDescription = "Sources",
                            onClick = { onOpenSheet(PlayerSheet.Sources) },
                            compact = compactActions
                        )
                    }
                    val subtitlesOff = chrome.subtitleLanguage == null
                    PlayerFlatAction(
                        icon =
                            if (subtitlesOff) {
                                PlayerIcons.SubtitlesOff
                            } else {
                                PlayerIcons.Subtitles
                            },
                        label = "Subtitles",
                        contentDescription = if (subtitlesOff) "Subtitles off" else "Subtitles",
                        onClick = { onOpenSheet(PlayerSheet.Subtitles) },
                        compact = compactActions
                    )
                    PlayerFlatAction(
                        icon = PlayerIcons.AudioTrack,
                        label = "Audio",
                        contentDescription = "Audio tracks",
                        onClick = { onOpenSheet(PlayerSheet.Audio) },
                        compact = compactActions
                    )
                    PlayerFlatAction(
                        icon = PlayerIcons.Quality,
                        label = qualityActionLabel,
                        contentDescription = "Quality: $qualityActionLabel",
                        onClick = { onOpenSheet(PlayerSheet.Quality) },
                        compact = compactActions
                    )
                }
            }
        }
    }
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
            color = PlayerTokens.IconPrimary,
            style = MaterialTheme.typography.labelMedium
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
    MaterialTheme(colorScheme = DarkColors) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState = sheetState,
            containerColor = PlayerTokens.SheetSurface,
            contentColor = DarkColors.onSurface,
            scrimColor = Color.Black.copy(alpha = 0.55f),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            when (open) {
                PlayerSheet.Episodes -> EpisodePickerContent(
                    state = pickerState,
                    onSelectSeason = onSelectPickerSeason,
                    onRetry = onRetryPicker,
                    onSelectEpisode = { season, episode ->
                        if (onSelectPickerEpisode(season, episode)) dismiss()
                    }
                )

                PlayerSheet.Sources -> SheetContent("Sources") {
                    val availableUrls = options.mapTo(HashSet()) { it.stream.url }
                    options.forEachIndexed { index, option ->
                        SheetRow(
                            label = option.label,
                            supporting =
                                sourceSupportingText(
                                    option.stream,
                                    option.subtitleCount,
                                    availableUrls
                                ),
                            selected = index == selectedSource,
                            onClick = {
                                onSelectSource(index)
                                dismiss()
                            }
                        )
                    }
                    pendingSources.forEach { label ->
                        SheetRow(
                            label = label,
                            supporting = "Resolving sources…",
                            selected = false,
                            enabled = false,
                            onClick = {}
                        )
                    }
                    unavailableSources.forEach { label ->
                        SheetRow(
                            label = unavailableSourceRowLabel(label),
                            supporting = "No working source",
                            selected = false,
                            enabled = false,
                            onClick = {}
                        )
                    }
                }

                PlayerSheet.Subtitles -> SheetContent("Subtitles") {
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
                    SheetRow(
                        label = "Subtitle style",
                        supporting =
                            "${style.size} · ${style.color} · " +
                                "${style.background} background",
                        selected = false,
                        onClick = { chrome.openSheet = PlayerSheet.SubtitleStyle }
                    )
                    SheetRow(
                        label = "Off",
                        selected = chrome.subtitleLanguage == null,
                        onClick = {
                            chrome.subtitleLanguage = null
                            chrome.selectedText = null
                            controller.useTextGroup(null)
                            dismiss()
                        }
                    )
                    if (controller.textGroups.isEmpty()) {
                        SheetRow(label = "No subtitles in this source", selected = false) {}
                    }
                    controller.textGroups.forEach { group ->
                        (0 until group.length).forEach { index ->
                            val format = group.getTrackFormat(index)
                            val label = subtitleLabel(format)
                            SheetRow(
                                label = label,
                                supporting = format.language,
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
                }

                PlayerSheet.SubtitleStyle -> SheetContent("Subtitle style") {
                    SectionLabel("Size")
                    listOf("S", "M", "L", "XL").forEach { size ->
                        SheetRow(
                            label = size,
                            selected = style.size == size,
                            onClick = { onStyleChange(style.copy(size = size)) }
                        )
                    }
                    SectionLabel("Colour")
                    listOf("White", "Yellow", "Cyan").forEach { color ->
                        SheetRow(
                            label = color,
                            selected = style.color == color,
                            onClick = { onStyleChange(style.copy(color = color)) }
                        )
                    }
                    SectionLabel("Background")
                    listOf("None", "Dim", "Solid").forEach { background ->
                        SheetRow(
                            label = background,
                            selected = style.background == background,
                            onClick = { onStyleChange(style.copy(background = background)) }
                        )
                    }
                    SectionLabel("Outline")
                    listOf(true to "On", false to "Off").forEach { (value, label) ->
                        SheetRow(
                            label = label,
                            selected = style.outline == value,
                            onClick = { onStyleChange(style.copy(outline = value)) }
                        )
                    }
                }

                PlayerSheet.Audio -> SheetContent("Audio") {
                    if (controller.audioGroups.isEmpty()) {
                        SheetRow(label = "No audio tracks in this source", selected = false) {}
                    }
                    controller.audioGroups.forEach { group ->
                        (0 until group.length).forEach { index ->
                            val format = group.getTrackFormat(index)
                            SheetRow(
                                label = audioLabel(format.language, format.label),
                                supporting = format.language,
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
                    }
                }

                PlayerSheet.Quality -> SheetContent("Quality") {
                    val model =
                        qualitySheetModel(
                            groups = controller.videoGroups,
                            currentStream = currentStream,
                            options = options,
                            selection = chrome.qualityChoice
                        )
                    if (model.showAuto) {
                        SheetRow(
                            label = "Auto",
                            supporting = "Adapts to your connection",
                            selected = model.autoSelected,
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
                    model.options.forEach { option ->
                        SheetRow(
                            label = option.displayLabel,
                            supporting = option.supporting,
                            selected = option.selected,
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

                PlayerSheet.Speed -> SheetContent("Speed") {
                    PLAYBACK_SPEEDS.forEach { speed ->
                        SheetRow(
                            label = formatSpeed(speed),
                            supporting = if (speed == NORMAL_SPEED) "Normal" else null,
                            selected = controller.playbackSpeed == speed,
                            onClick = {
                                controller.playbackSpeed = speed
                                dismiss()
                            }
                        )
                    }
                }

                PlayerSheet.None -> Unit
            }
        }
    }
}

@Composable
private fun SheetContent(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        )
        Column(content = content)
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun SheetRow(
    label: String,
    selected: Boolean,
    supporting: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) PlayerTokens.SheetSelected else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    when {
                        selected -> MaterialTheme.colorScheme.primary
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    }
            )
            if (!supporting.isNullOrBlank()) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun subtitleLabel(format: Format): String =
    SubtitleLanguages.cleanLabel(format.language, format.label)

internal fun audioLabel(language: String?, label: String?): String =
    languageName(language) ?: label ?: "Track"

/** Readable name for two- and three-letter codes; null when the code is unknown. */
internal fun languageName(code: String?): String? = SubtitleLanguages.displayName(code)

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 2.dp)
    )
}
