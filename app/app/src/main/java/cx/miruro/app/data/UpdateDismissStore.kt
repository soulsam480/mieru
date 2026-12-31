package cx.miruro.app.data

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class UpdateDismissData(val version: String = "")

/**
 * Remembers the release the user closed in the update prompt. Only that version stays hidden;
 * a newer release shows the prompt again.
 */
class UpdateDismissStore(private val file: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val _dismissed = MutableStateFlow(load())
    val dismissed: StateFlow<String?> = _dismissed.asStateFlow()

    fun dismiss(version: String) {
        if (version.isBlank()) return
        synchronized(lock) {
            _dismissed.value = version
            persist(version)
        }
    }

    private fun load(): String? {
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<UpdateDismissData>(file.readText()).version
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun persist(version: String) {
        val payload =
            json.encodeToString(UpdateDismissData.serializer(), UpdateDismissData(version))
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
        }
    }
}
