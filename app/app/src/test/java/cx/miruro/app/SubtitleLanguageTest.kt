package cx.miruro.app

import cx.miruro.app.data.subtitles.SubtitleLanguages
import cx.miruro.app.ui.player.languageName
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Language-code normalization, locale preference and readable subtitle labels. */
class SubtitleLanguageTest {

    @Test
    fun normalizes_two_and_three_letter_codes() {
        assertEquals("en", SubtitleLanguages.normalize("eng"))
        assertEquals("es", SubtitleLanguages.normalize("spa"))
        assertEquals("fr", SubtitleLanguages.normalize("fre"))
        assertEquals("fr", SubtitleLanguages.normalize("fra"))
        assertEquals("zh", SubtitleLanguages.normalize("zho"))
        assertEquals("zh", SubtitleLanguages.normalize("chi"))
        assertEquals("zht", SubtitleLanguages.normalize("zht"))
        assertEquals("pob", SubtitleLanguages.normalize("pob"))
        assertEquals("pt", SubtitleLanguages.normalize("PT-br"))
        assertNull(SubtitleLanguages.normalize(""))
        assertNull(SubtitleLanguages.normalize("   "))
    }

    @Test
    fun matches_aliases_and_variants_by_base_language() {
        assertTrue(SubtitleLanguages.matches("spa", "es"))
        assertTrue(SubtitleLanguages.matches("eng", "en"))
        assertTrue(SubtitleLanguages.matches("zht", "zh"))
        assertTrue(SubtitleLanguages.matches("pob", "pt"))
        assertFalse(SubtitleLanguages.matches("spa", "fr"))
        assertFalse(SubtitleLanguages.matches(null, "en"))
    }

    @Test
    fun preferred_language_comes_from_locale_and_falls_back_to_english() {
        assertEquals("es", SubtitleLanguages.preferred(Locale.forLanguageTag("es")))
        assertEquals("es", SubtitleLanguages.preferred(Locale.forLanguageTag("es-ES")))
        assertEquals("es", SubtitleLanguages.preferred(Locale.forLanguageTag("spa")))
        assertEquals("fr", SubtitleLanguages.preferred(Locale.FRENCH))
        assertEquals("en", SubtitleLanguages.preferred(Locale.ENGLISH))
        assertEquals("en", SubtitleLanguages.preferred(Locale.ROOT))
        assertEquals("en", SubtitleLanguages.preferred(Locale.forLanguageTag("und")))
    }

    @Test
    fun default_language_selection_prefers_locale_then_english() {
        assertEquals(
            "spa",
            SubtitleLanguages.chooseLanguage(listOf("eng", "spa", "fre"), "es")
        )
        assertEquals(
            "eng",
            SubtitleLanguages.chooseLanguage(listOf("eng", "fre"), "es")
        )
        assertNull(SubtitleLanguages.chooseLanguage(listOf("fre"), "es"))
        assertEquals(
            "en",
            SubtitleLanguages.chooseLanguage(listOf("en", "es"), null)
        )
        assertEquals(
            "zht",
            SubtitleLanguages.chooseLanguage(listOf("zh", "zht"), "zht")
        )
    }

    @Test
    fun display_names_cover_three_letter_and_variant_codes() {
        assertEquals("English", SubtitleLanguages.displayName("eng"))
        assertEquals("Spanish", SubtitleLanguages.displayName("spa"))
        assertEquals("French", SubtitleLanguages.displayName("fre"))
        assertEquals("Chinese", SubtitleLanguages.displayName("zho"))
        assertEquals("Chinese (Traditional)", SubtitleLanguages.displayName("zht"))
        assertEquals("Portuguese (Brazil)", SubtitleLanguages.displayName("pob"))
        assertEquals("Malay", SubtitleLanguages.displayName("msa"))
        assertEquals("Chinese (Traditional)", languageName("zht"))
    }

    @Test
    fun clean_labels_never_expose_release_filenames() {
        assertEquals(
            "English",
            SubtitleLanguages.cleanLabel(
                "eng",
                "Tom.Clancys.Jack.Ryan.S01E01.Pilot.720p.AMZN.WEBRip.DDP5.1.x264-NTG-HI.srt"
            )
        )
        assertEquals("Chinese (Traditional)", SubtitleLanguages.cleanLabel("zht", "raw"))
        assertEquals("English", SubtitleLanguages.cleanLabel(null, "English"))
        assertEquals("Track", SubtitleLanguages.cleanLabel(null, "Movie.Release.srt"))
        assertEquals("XYZ", SubtitleLanguages.cleanLabel("xyz", "Movie.Release.srt"))
    }
}
