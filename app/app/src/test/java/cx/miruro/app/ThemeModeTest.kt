package cx.miruro.app

import cx.miruro.app.data.ThemeMode
import cx.miruro.app.data.ThemeModeStore
import cx.miruro.app.data.resolveDark
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {

    private fun tempFile(name: String) = File(Files.createTempDirectory("theme").toFile(), name)

    @Test
    fun system_follows_the_phone_theme() {
        assertFalse(ThemeMode.System.resolveDark(systemDark = false))
        assertTrue(ThemeMode.System.resolveDark(systemDark = true))
    }

    @Test
    fun light_and_dark_override_the_phone_theme() {
        assertFalse(ThemeMode.Light.resolveDark(systemDark = true))
        assertFalse(ThemeMode.Light.resolveDark(systemDark = false))
        assertTrue(ThemeMode.Dark.resolveDark(systemDark = false))
        assertTrue(ThemeMode.Dark.resolveDark(systemDark = true))
    }

    @Test
    fun defaults_to_system() {
        val store = ThemeModeStore(tempFile("theme.json"))
        assertEquals(ThemeMode.System, store.mode.value)
    }

    @Test
    fun mode_persists_and_reloads() {
        val file = tempFile("theme.json")
        val store = ThemeModeStore(file)
        store.setMode(ThemeMode.Dark)
        assertEquals(ThemeMode.Dark, store.mode.value)

        val reopened = ThemeModeStore(file)
        assertEquals(ThemeMode.Dark, reopened.mode.value)

        reopened.setMode(ThemeMode.Light)
        assertEquals(ThemeMode.Light, ThemeModeStore(file).mode.value)
    }

    @Test
    fun unknown_or_broken_file_falls_back_to_system() {
        val file = tempFile("theme.json").apply { writeText("""{"mode":"Sepia"}""") }
        assertEquals(ThemeMode.System, ThemeModeStore(file).mode.value)

        file.writeText("not json")
        assertEquals(ThemeMode.System, ThemeModeStore(file).mode.value)
    }
}
