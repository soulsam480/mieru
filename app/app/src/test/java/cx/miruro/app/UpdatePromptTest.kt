package cx.miruro.app

import cx.miruro.app.data.UpdateDismissStore
import cx.miruro.app.data.UpdateInfo
import cx.miruro.app.ui.update.shouldShowUpdatePrompt
import cx.miruro.app.ui.update.updateErrorMessage
import cx.miruro.app.ui.update.updateIdleSubtitle
import cx.miruro.app.ui.update.updateSizeLabel
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Update prompt visibility, size labels and the dismissed-version store. */
class UpdatePromptTest {

    private fun update(version: String) = UpdateInfo(
        version = version,
        apkUrl = "https://example.com/mieru-$version.apk",
        notes = null,
        apkSize = 3_403_215L
    )

    private fun tempFile(name: String) = File(Files.createTempDirectory("update").toFile(), name)

    @Test
    fun prompt_shows_only_for_an_undismissed_release() {
        assertFalse(shouldShowUpdatePrompt(null, null))
        assertFalse(shouldShowUpdatePrompt(null, "1.9.0"))
        assertTrue(shouldShowUpdatePrompt(update("1.9.0"), null))
        assertTrue(shouldShowUpdatePrompt(update("1.9.0"), "1.8.0"))
        assertFalse(shouldShowUpdatePrompt(update("1.9.0"), "1.9.0"))
    }

    @Test
    fun size_label_is_null_without_a_size_and_megabytes_otherwise() {
        assertNull(updateSizeLabel(0L))
        assertNull(updateSizeLabel(-1L))
        assertEquals("3.2 MB", updateSizeLabel(3_403_215L))
        assertEquals("1.0 MB", updateSizeLabel(1024L * 1024L))
    }

    @Test
    fun idle_subtitle_mentions_the_size_only_when_known() {
        assertEquals("3.2 MB · Download and install", updateIdleSubtitle(3_403_215L))
        assertEquals("Download and install", updateIdleSubtitle(0L))
    }

    @Test
    fun error_message_falls_back_when_the_failure_has_no_text() {
        assertEquals("Download failed", updateErrorMessage(null))
        assertEquals("Download failed", updateErrorMessage("  "))
        assertEquals("Download failed: 503", updateErrorMessage("Download failed: 503"))
    }

    @Test
    fun dismiss_store_defaults_to_null_when_missing() {
        assertNull(UpdateDismissStore(tempFile("update-dismissed.json")).dismissed.value)
    }

    @Test
    fun dismissed_version_persists_and_reloads() {
        val file = tempFile("update-dismissed.json")
        val store = UpdateDismissStore(file)
        store.dismiss("1.9.0")
        assertEquals("1.9.0", store.dismissed.value)

        val reopened = UpdateDismissStore(file)
        assertEquals("1.9.0", reopened.dismissed.value)

        reopened.dismiss("2.0.0")
        assertEquals("2.0.0", UpdateDismissStore(file).dismissed.value)
    }

    @Test
    fun blank_dismissal_is_ignored() {
        val store = UpdateDismissStore(tempFile("update-dismissed.json"))
        store.dismiss(" ")
        assertNull(store.dismissed.value)
    }

    @Test
    fun invalid_or_empty_file_falls_back_to_null() {
        val broken = tempFile("update-dismissed.json").apply { writeText("not json") }
        assertNull(UpdateDismissStore(broken).dismissed.value)

        val blank = tempFile("update-dismissed.json").apply { writeText("""{"version":""}""") }
        assertNull(UpdateDismissStore(blank).dismissed.value)

        val empty = tempFile("update-dismissed.json").apply { writeText("{}") }
        assertNull(UpdateDismissStore(empty).dismissed.value)
    }
}
