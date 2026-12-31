package cx.miruro.app.data

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Appearance preference. [System] follows the phone's dark theme. */
enum class ThemeMode { System, Light, Dark }

/** Whether [mode] should render the dark palette when the phone's theme is [systemDark]. */
fun ThemeMode.resolveDark(systemDark: Boolean): Boolean = when (this) {
    ThemeMode.System -> systemDark
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

@Serializable
private data class ThemeModeData(val mode: String = ThemeMode.System.name)

/**
 * Stores the appearance preference as a tiny JSON file, matching the other preference stores.
 * The mode is a StateFlow so changing it recomposes the root theme without a restart.
 */
class ThemeModeStore(private val file: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val _mode = MutableStateFlow(load())
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    fun setMode(mode: ThemeMode) {
        synchronized(lock) {
            _mode.value = mode
            persist(mode)
        }
    }

    private fun load(): ThemeMode {
        if (!file.exists()) return ThemeMode.System
        val stored =
            runCatching {
                json.decodeFromString<ThemeModeData>(file.readText()).mode
            }.getOrNull()
        return ThemeMode.entries.firstOrNull { it.name == stored } ?: ThemeMode.System
    }

    private fun persist(mode: ThemeMode) {
        val payload = json.encodeToString(ThemeModeData.serializer(), ThemeModeData(mode.name))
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
