package cx.miruro.app.ui.update

import cx.miruro.app.data.UpdateInfo
import java.io.File
import java.util.Locale

/** The prompt shows only for a release that is available and not the dismissed one. */
fun shouldShowUpdatePrompt(available: UpdateInfo?, dismissedVersion: String?): Boolean =
    available != null && available.version != dismissedVersion

/** One-decimal MB label for the download size; null when the release carries no size. */
fun updateSizeLabel(bytes: Long): String? {
    if (bytes <= 0L) return null
    val megabytes = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", megabytes)
}

fun updateIdleSubtitle(apkSize: Long): String =
    updateSizeLabel(apkSize)?.let { "$it · Download and install" } ?: "Download and install"

fun updateErrorMessage(message: String?): String =
    message?.takeIf { it.isNotBlank() } ?: "Download failed"

sealed interface UpdatePromptPhase {
    data object Idle : UpdatePromptPhase

    data object Downloading : UpdatePromptPhase

    data class Confirming(val apk: File) : UpdatePromptPhase

    data class Error(val message: String) : UpdatePromptPhase
}
