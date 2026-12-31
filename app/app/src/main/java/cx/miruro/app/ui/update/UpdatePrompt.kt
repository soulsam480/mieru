package cx.miruro.app.ui.update

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.UpdateChecker
import cx.miruro.app.data.UpdateDismissStore
import cx.miruro.app.data.UpdateInfo
import cx.miruro.app.ui.Manrope
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTheme
import cx.miruro.app.ui.components.SlateCard
import cx.miruro.app.ui.components.SlateIconTile
import cx.miruro.app.ui.components.SlateIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private val UpdateTitleStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
private val UpdateSubtitleStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 11.5.sp)
private val UpdateButtonStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)

/**
 * Holds the prompt's download and install state above the nav host so navigating between
 * screens keeps an in-flight download and its phase alive.
 */
class UpdatePromptViewModel(
    private val updates: UpdateChecker,
    private val dismissStore: UpdateDismissStore
) : ViewModel() {

    private val _phase = MutableStateFlow<UpdatePromptPhase>(UpdatePromptPhase.Idle)
    val phase: StateFlow<UpdatePromptPhase> = _phase.asStateFlow()

    private var trackedVersion: String? = null
    private var downloadJob: Job? = null
    private var installing = false
    private var lastInstallAt = 0L

    /** A different release resets the prompt and abandons any download for the old one. */
    fun syncVersion(version: String?) {
        if (version == trackedVersion) return
        trackedVersion = version
        cancelDownload()
        _phase.value = UpdatePromptPhase.Idle
    }

    fun startDownload(info: UpdateInfo) {
        if (_phase.value is UpdatePromptPhase.Downloading) return
        trackedVersion = info.version
        _phase.value = UpdatePromptPhase.Downloading
        downloadJob = viewModelScope.launch {
            try {
                val apk = updates.download(info)
                updates.install(apk)
                _phase.value = UpdatePromptPhase.Confirming(apk)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _phase.value = UpdatePromptPhase.Error(updateErrorMessage(error.message))
            }
        }
    }

    fun installAgain() {
        if (installing) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastInstallAt < INSTALL_DEBOUNCE_MS) return
        val apk = (_phase.value as? UpdatePromptPhase.Confirming)?.apk ?: return
        installing = true
        lastInstallAt = now
        try {
            updates.install(apk)
        } catch (error: Exception) {
            _phase.value = UpdatePromptPhase.Error(updateErrorMessage(error.message))
        } finally {
            installing = false
        }
    }

    fun dismiss(version: String) {
        cancelDownload()
        _phase.value = UpdatePromptPhase.Idle
        dismissStore.dismiss(version)
    }

    private fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    private companion object {
        const val INSTALL_DEBOUNCE_MS = 600L
    }
}

@Composable
fun UpdatePromptCard(
    version: String,
    apkSize: Long,
    phase: UpdatePromptPhase,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SlateTheme.colors
    SlateCard(modifier = modifier.fillMaxWidth(), radius = SlateRadii.SettingsCard) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateIconTile(
                icon = SlateIcons.Download,
                size = 36.dp,
                iconTint = colors.accent
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Update $version available",
                    style = UpdateTitleStyle,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                PromptSubtitle(apkSize = apkSize, phase = phase)
            }
            when (phase) {
                UpdatePromptPhase.Downloading ->
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        color = colors.accent,
                        strokeWidth = 2.dp
                    )

                UpdatePromptPhase.Idle ->
                    PromptActionButton(label = "Update", onClick = onDownload)

                is UpdatePromptPhase.Error ->
                    PromptActionButton(label = "Retry", onClick = onDownload)

                is UpdatePromptPhase.Confirming ->
                    PromptActionButton(label = "Install", onClick = onInstall)
            }
            PromptCloseButton(onDismiss)
        }
    }
}

@Composable
private fun PromptSubtitle(apkSize: Long, phase: UpdatePromptPhase) {
    val colors = SlateTheme.colors
    when (phase) {
        UpdatePromptPhase.Idle ->
            PromptSubtitleText(updateIdleSubtitle(apkSize), colors.text2)

        UpdatePromptPhase.Downloading -> {
            PromptSubtitleText("Downloading…", colors.text2, maxLines = 1)
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = colors.accent,
                trackColor = colors.surface2
            )
        }

        is UpdatePromptPhase.Confirming ->
            PromptSubtitleText("Confirm the install prompt", colors.text2)

        is UpdatePromptPhase.Error ->
            PromptSubtitleText(phase.message, MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun PromptSubtitleText(text: String, color: Color, maxLines: Int = 2) {
    Text(
        text = text,
        style = UpdateSubtitleStyle,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun PromptActionButton(label: String, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.primaryButtonBg)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = UpdateButtonStyle,
                color = colors.primaryButtonText,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PromptCloseButton(onDismiss: () -> Unit) {
    val colors = SlateTheme.colors
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = SlateIcons.X,
            contentDescription = "Dismiss update",
            tint = colors.text2,
            modifier = Modifier.size(18.dp)
        )
    }
}
