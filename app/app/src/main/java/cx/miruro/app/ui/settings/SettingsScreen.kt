package cx.miruro.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cx.miruro.app.MiruroApp
import cx.miruro.app.data.AutoSkipStore
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.PlaybackPrefsStore
import cx.miruro.app.data.SourceStore
import cx.miruro.app.data.ThemeMode
import cx.miruro.app.data.TrackPreference
import cx.miruro.app.data.UpdateChecker
import cx.miruro.app.data.UpdateInfo
import cx.miruro.app.data.oneshows.OneShowsStore
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateStrokes
import cx.miruro.app.ui.SlateTheme
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.SlateCard
import cx.miruro.app.ui.components.SlateIconButton
import cx.miruro.app.ui.components.SlateIconTile
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlatePillButton
import cx.miruro.app.ui.components.SlateSegmentedControl
import cx.miruro.app.ui.components.SlateSwitch
import cx.miruro.app.ui.components.shareAppText
import cx.miruro.app.ui.components.shareText
import kotlinx.coroutines.launch

private val SourceNameStyle = SlateTypography.SheetRowTitle.copy(fontWeight = FontWeight.Bold)
private val ActivePillStyle = SlateTypography.TabLabelActive.copy(fontWeight = FontWeight.ExtraBold)
private val FieldStyle = SlateTypography.SearchField.copy(fontWeight = FontWeight.SemiBold)
private val StatusStyle = SlateTypography.VerticalEpisodeMeta

/** Sources, playback preference, appearance, and self-updates. */
@Composable
fun SettingsScreen(
    api: MiruroApi,
    sources: SourceStore,
    updates: UpdateChecker,
    prefs: PlaybackPrefsStore,
    autoSkip: AutoSkipStore,
    oneShowsSource: OneShowsStore,
    onBack: () -> Unit
) {
    val colors = LocalSlateColors.current
    val context = LocalContext.current
    val app = context.applicationContext as MiruroApp
    val theme = app.theme
    val themeMode by theme.mode.collectAsStateWithLifecycle()

    var allSources by remember { mutableStateOf(sources.sources()) }
    var selectedId by remember { mutableStateOf(sources.selected().id) }
    var newName by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }
    var sourceStatus by remember { mutableStateOf<String?>(null) }
    var serverBusy by remember { mutableStateOf(false) }

    var oneShowsUrl by remember { mutableStateOf(oneShowsSource.site()) }
    var oneShowsStatus by remember { mutableStateOf<String?>(null) }

    var updateStatus by remember { mutableStateOf<String?>(null) }
    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var preference by remember { mutableStateOf(prefs.trackPreference()) }
    var autoSkipSettings by remember { mutableStateOf(autoSkip.settings()) }

    val scope = rememberCoroutineScope()

    fun refreshSources() {
        allSources = sources.sources()
        selectedId = sources.selected().id
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateIconButton(
                icon = SlateIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBack
            )
            Text(
                "Settings",
                style = SlateTypography.BrowseTitle,
                color = colors.text,
                maxLines = 1
            )
        }

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsSection(SlateIcons.Layers, "SOURCES") {
                SlateCard {
                    allSources.forEachIndexed { index, source ->
                        if (index > 0) {
                            HorizontalDivider(thickness = 1.dp, color = colors.line)
                        }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isSelected = source.id == selectedId
                            SourceRadio(
                                selected = isSelected,
                                onClick = {
                                    sources.select(source.id)
                                    refreshSources()
                                    sourceStatus = null
                                }
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    source.name,
                                    style = SourceNameStyle,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    source.baseUrl,
                                    style = SlateTypography.SubtitleAction,
                                    color = colors.text2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isSelected) {
                                Box(
                                    modifier =
                                        Modifier
                                            .height(22.dp)
                                            .clip(RoundedCornerShape(SlateRadii.ActivePill))
                                            .background(colors.accentSoft)
                                            .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Active",
                                        style = ActivePillStyle,
                                        color = colors.accentText,
                                        maxLines = 1
                                    )
                                }
                            } else if (allSources.size > 1) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable(role = Role.Button) {
                                                sources.remove(source.id)
                                                refreshSources()
                                            },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SlateIcons.Trash2,
                                        contentDescription = "Remove source",
                                        tint = colors.text3,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SlateSettingButton(
                        label = "Test",
                        onClick = {
                            scope.launch {
                                serverBusy = true
                                sourceStatus =
                                    if (api.health()) {
                                        "Reachable"
                                    } else {
                                        "No answer from /health"
                                    }
                                serverBusy = false
                            }
                        },
                        enabled = !serverBusy
                    )
                    SlateSettingButton(
                        label = "Reset",
                        onClick = {
                            sources.reset()
                            refreshSources()
                            sourceStatus = null
                        },
                        subtle = true,
                        horizontalPadding = 10.dp
                    )
                    if (serverBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent
                        )
                    }
                }
                sourceStatus?.let { StatusLine(it) }
            }

            SettingsSection(SlateIcons.Plus, "ADD A SOURCE") {
                SlateCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SlateField(
                            value = newName,
                            onValueChange = { newName = it },
                            placeholder = "Name (optional)"
                        )
                        SlateField(
                            value = newUrl,
                            onValueChange = { newUrl = it },
                            placeholder = "Base URL"
                        )
                        Row {
                            SlateSettingButton(
                                label = "Add",
                                onClick = {
                                    val added = sources.add(newName, newUrl)
                                    if (added != null) {
                                        newName = ""
                                        newUrl = ""
                                        sourceStatus = "Added ${added.name}"
                                        refreshSources()
                                    } else {
                                        sourceStatus = "That URL does not look usable"
                                    }
                                },
                                enabled = newUrl.isNotBlank()
                            )
                        }
                    }
                }
            }

            SettingsSection(SlateIcons.Tv, "1WAVES · TV & MOVIES") {
                SlateCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SlateField(
                            value = oneShowsUrl,
                            onValueChange = {
                                oneShowsUrl = it
                                oneShowsStatus = null
                            },
                            placeholder = "https://www.1waves.gd"
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SlateSettingButton(
                                label = "Save",
                                onClick = {
                                    oneShowsStatus =
                                        if (oneShowsSource.setSite(oneShowsUrl)) {
                                            oneShowsUrl = oneShowsSource.site()
                                            "Saved. New loads use this site."
                                        } else {
                                            "That is not a usable URL"
                                        }
                                },
                                primary = true
                            )
                            SlateSettingButton(
                                label = "Reset",
                                onClick = {
                                    oneShowsSource.reset()
                                    oneShowsUrl = oneShowsSource.site()
                                    oneShowsStatus = "Back to the default site"
                                },
                                subtle = true,
                                horizontalPadding = 10.dp
                            )
                        }
                    }
                }
                oneShowsStatus?.let { StatusLine(it) }
            }

            SettingsSection(SlateIcons.Gauge, "PLAYBACK") {
                SlateCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SlateSegmentedControl(
                            options = listOf(TrackPreference.SUB, TrackPreference.DUB),
                            selected = preference,
                            onSelect = { choice ->
                                preference = choice
                                prefs.save(choice)
                            },
                            modifier = Modifier.width(156.dp),
                            label = { if (it == TrackPreference.SUB) "Sub" else "Dub" }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Auto-skip intro & outro",
                                style = SlateTypography.SettingValue,
                                color = colors.text
                            )
                            SlateSwitch(
                                checked = autoSkipSettings.introAndOutro,
                                onCheckedChange = { enabled ->
                                    autoSkipSettings =
                                        autoSkipSettings.copy(introAndOutro = enabled)
                                    autoSkip.saveSettings(autoSkipSettings)
                                }
                            )
                        }
                    }
                }
            }

            SettingsSection(SlateIcons.SunMoon, "APPEARANCE") {
                SlateCard {
                    SlateSegmentedControl(
                        options = listOf(ThemeMode.System, ThemeMode.Light, ThemeMode.Dark),
                        selected = themeMode,
                        onSelect = { theme.setMode(it) },
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        label = {
                            when (it) {
                                ThemeMode.System -> "System"
                                ThemeMode.Light -> "Light"
                                ThemeMode.Dark -> "Dark"
                            }
                        }
                    )
                }
            }

            SettingsSection(SlateIcons.RefreshCw, "UPDATES") {
                SlateCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = SlateIcons.Download,
                                contentDescription = null,
                                tint = colors.text2,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "Installed ${updates.installedVersion}",
                                style = SlateTypography.SettingValue,
                                color = colors.text,
                                maxLines = 1
                            )
                            Spacer(Modifier.weight(1f))
                            SlateSettingButton(
                                label = "Check",
                                onClick = {
                                    scope.launch {
                                        updateBusy = true
                                        updateStatus = "Checking…"
                                        updates
                                            .check()
                                            .onSuccess { info ->
                                                pendingUpdate = info
                                                updateStatus =
                                                    info?.let {
                                                        "Version ${it.version} is available"
                                                    }
                                                        ?: "You are on the latest version"
                                            }
                                            .onFailure {
                                                updateStatus =
                                                    "Check failed: ${it.message}"
                                            }
                                        updateBusy = false
                                    }
                                },
                                enabled = !updateBusy
                            )
                        }
                        pendingUpdate?.let { info ->
                            SlatePillButton(
                                label = "Download & install",
                                onClick = {
                                    scope.launch {
                                        updateBusy = true
                                        updateStatus = "Downloading ${info.version}…"
                                        runCatching {
                                            val apk = updates.download(info)
                                            updates.install(apk)
                                            "Downloaded — confirm the install prompt"
                                        }
                                            .onSuccess { updateStatus = it }
                                            .onFailure {
                                                updateStatus =
                                                    "Download failed: ${it.message}"
                                            }
                                        updateBusy = false
                                    }
                                },
                                enabled = !updateBusy
                            )
                        }
                    }
                }
                updateStatus?.let { StatusLine(it) }
            }

            SettingsSection(SlateIcons.Share2, "SHARE MIERU") {
                SlateCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                "Share the latest release",
                                style = SlateTypography.SettingValue,
                                color = colors.text,
                                maxLines = 1
                            )
                            Text(
                                "Send the download link to a friend",
                                style = SlateTypography.SubtitleAction,
                                color = colors.text2,
                                maxLines = 2
                            )
                        }
                        SlateSettingButton(
                            label = "Share",
                            onClick = { shareText(context, shareAppText()) },
                            primary = true
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    icon: ImageVector,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSlateColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateIconTile(icon = icon, size = 32.dp)
            Text(
                title,
                style = SlateTypography.SettingsEyebrow,
                color = colors.text2,
                maxLines = 1
            )
        }
        content()
    }
}

@Composable
private fun SourceRadio(selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSlateColors.current
    Box(
        modifier =
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(
                    if (selected) SlateStrokes.RadioSelected else 1.5.dp,
                    if (selected) colors.accent else colors.text3,
                    CircleShape
                )
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier =
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(SlateRadii.RadioInner))
                        .background(colors.accent)
            )
        }
    }
}

@Composable
private fun SlateField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(SlateRadii.Input)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(shape)
                .background(if (SlateTheme.isDark) colors.bg else colors.surface)
                .border(SlateStrokes.Default, colors.line, shape)
                .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = FieldStyle.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = FieldStyle,
                            color = colors.text3,
                            maxLines = 1
                        )
                    }
                    inner()
                }
            }
        )
    }
}

@Composable
private fun SlateSettingButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    subtle: Boolean = false,
    enabled: Boolean = true,
    horizontalPadding: Dp = 16.dp
) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(20.dp)
    val background =
        when {
            primary -> colors.primaryButtonBg
            subtle -> Color.Transparent
            else -> colors.surface2
        }
    val foreground =
        when {
            primary -> colors.primaryButtonText
            subtle -> colors.text2
            else -> colors.text
        }
    val style = if (primary) SlateTypography.SettingPrimary else SlateTypography.SettingValue
    Row(
        modifier =
            modifier
                .height(40.dp)
                .clip(shape)
                .background(if (enabled) background else background.copy(alpha = 0.45f))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = style, color = foreground, maxLines = 1)
    }
}

@Composable
private fun StatusLine(text: String) {
    Text(text, style = StatusStyle, color = LocalSlateColors.current.text2)
}
