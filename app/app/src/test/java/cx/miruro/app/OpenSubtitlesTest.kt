package cx.miruro.app

import cx.miruro.app.data.subtitles.OpenSubtitles
import cx.miruro.app.data.subtitles.containsHearingImpairedMarker
import cx.miruro.app.data.subtitles.containsSplitReleaseMarker
import cx.miruro.app.data.subtitles.subtitleEncodingRank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenSubtitles payload parsing, ranking and release filtering against live-shaped fixtures. */
class OpenSubtitlesTest {

    private fun entry(
        url: String,
        lang: String,
        file: String,
        encoding: String = "UTF-8",
        season: Int? = null,
        episode: Int? = null,
        releaseName: String = "",
        releaseGroup: String = "",
        releaseFormat: String = "",
        releaseOther: String = ""
    ): String {
        val fields = ArrayList<String>()
        fields += """"id":"1""""
        fields += """"m":"i""""
        fields += """"g":"2""""
        fields += """"url":"$url""""
        fields += """"SubEncoding":"$encoding""""
        fields += """"lang":"$lang""""
        fields += """"subtitleFileName":"$file""""
        if (releaseName.isNotEmpty()) fields += """"movieReleaseName":"$releaseName""""
        if (releaseGroup.isNotEmpty()) fields += """"releaseGroup":"$releaseGroup""""
        if (releaseFormat.isNotEmpty()) fields += """"releaseFormat":"$releaseFormat""""
        if (releaseOther.isNotEmpty()) fields += """"releaseOther":"$releaseOther""""
        season?.let { fields += """"season":$it""" }
        episode?.let { fields += """"episode":$it""" }
        fields += """"fpsMilli":23976"""
        return "{${fields.joinToString(",")}}"
    }

    private fun payload(vararg entries: String): String =
        """{"subtitles":[${entries.joinToString(",")}],"cacheMaxAge":86400000}"""

    @Test
    fun movie_and_series_urls_match_the_addon_routes() {
        assertEquals(
            "https://opensubtitles-v3.strem.io/subtitles/movie/tt0468569.json",
            OpenSubtitles.searchUrl("tt0468569", null, null)
        )
        assertEquals(
            "https://opensubtitles-v3.strem.io/subtitles/series/tt5057054:1:1.json",
            OpenSubtitles.searchUrl("tt5057054", 1, 1)
        )
    }

    @Test
    fun ranking_rejects_hearing_impaired_and_split_releases() {
        val payload =
            payload(
                entry(
                    "https://subs.example/hi",
                    "eng",
                    "Tom.Clancys.Jack.Ryan.S01E01.720p.AMZN.WEBRip.DDP5.1.x264-NTG-HI.srt",
                    season = 1,
                    episode = 1,
                    releaseGroup = "NTG"
                ),
                entry(
                    "https://subs.example/cd1",
                    "eng",
                    "The.Dark.Knight.mvs.CD1.srt",
                    encoding = "CP850",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/sdh",
                    "eng",
                    "Show.S01E01.SDH.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/release-other-sdh",
                    "eng",
                    "Show.S01E01.other.srt",
                    season = 1,
                    episode = 1,
                    releaseOther = "SDH"
                ),
                entry(
                    "https://subs.example/clean",
                    "eng",
                    "tom.clancys.jack.ryan.s01e01.720p.bluray.x264-demand.srt",
                    season = 1,
                    episode = 1,
                    releaseGroup = "demand",
                    releaseFormat = "BluRay"
                )
            )

        val result = OpenSubtitles.rankSubtitles(payload, 1, 1, "en")

        assertEquals(1, result.size)
        assertEquals("https://subs.example/clean", result.single().file)
        assertEquals("en", result.single().language)
        assertEquals("English", result.single().label)
        assertEquals("srt", result.single().format)
        assertTrue(result.single().isDefault)
    }

    @Test
    fun marker_checks_use_token_boundaries() {
        assertFalse(containsHearingImpairedMarker("Chicago.2002.1080p.srt"))
        assertFalse(containsHearingImpairedMarker("Hiro.srt"))
        assertFalse(containsHearingImpairedMarker("Show.S01E01.HI.removed.srt"))
        assertTrue(containsHearingImpairedMarker("Show.S01E01.HI.srt"))
        assertTrue(containsHearingImpairedMarker("Show.S01E01.SDH.srt"))
        assertTrue(containsHearingImpairedMarker("Show.Hearing.Impaired.srt"))
        assertTrue(containsHearingImpairedMarker("SiNNERS.Hearing.Impaired"))

        assertFalse(containsSplitReleaseMarker("Discotheque.srt"))
        assertFalse(containsSplitReleaseMarker("CDA.srt"))
        assertTrue(containsSplitReleaseMarker("Movie.CD1.srt"))
        assertTrue(containsSplitReleaseMarker("Movie.Disc2.srt"))
        assertTrue(containsSplitReleaseMarker("Movie.Disc 2.srt"))
    }

    @Test
    fun utf8_or_ascii_beats_legacy_and_unknown_encodings() {
        val payload =
            payload(
                entry(
                    "https://subs.example/cp",
                    "eng",
                    "Show.S01E01.cp.srt",
                    encoding = "CP1250",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/unknown",
                    "eng",
                    "Show.S01E01.unknown.srt",
                    encoding = "0",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/ascii",
                    "eng",
                    "Show.S01E01.ascii.srt",
                    encoding = "ASCII",
                    season = 1,
                    episode = 1
                )
            )

        assertEquals(
            "https://subs.example/ascii",
            OpenSubtitles.rankSubtitles(payload, 1, 1, "en").single().file
        )
        assertEquals(0, subtitleEncodingRank("UTF-8"))
        assertEquals(0, subtitleEncodingRank("ascii"))
        assertEquals(1, subtitleEncodingRank("CP1250"))
        assertEquals(2, subtitleEncodingRank("0"))
        assertEquals(2, subtitleEncodingRank(""))
    }

    @Test
    fun wrong_episode_is_rejected_and_complete_match_preferred_over_missing_metadata() {
        val payload =
            payload(
                entry(
                    "https://subs.example/wrong-season",
                    "eng",
                    "Show.S02E01.srt",
                    season = 2,
                    episode = 1
                ),
                entry(
                    "https://subs.example/wrong-episode",
                    "eng",
                    "Show.S01E02.srt",
                    season = 1,
                    episode = 2
                ),
                entry(
                    "https://subs.example/no-episode-fields",
                    "eng",
                    "Show.S01E01.utf8.srt"
                ),
                entry(
                    "https://subs.example/complete-legacy",
                    "eng",
                    "Show.S01E01.legacy.srt",
                    encoding = "CP1252",
                    season = 1,
                    episode = 1
                )
            )

        val result = OpenSubtitles.rankSubtitles(payload, 1, 1, "en")

        assertEquals(1, result.size)
        assertEquals("https://subs.example/complete-legacy", result.single().file)
        assertTrue(
            OpenSubtitles.rankSubtitles(
                payload(
                    entry(
                        "https://subs.example/wrong-only",
                        "eng",
                        "Show.S02E02.srt",
                        season = 2,
                        episode = 2
                    )
                ),
                1,
                1,
                "en"
            )
                .isEmpty()
        )
    }

    @Test
    fun picks_one_release_per_language_and_dedupes_urls_and_aliases() {
        val sharedUrl = "https://subs.example/shared"
        val payload =
            payload(
                entry(
                    "https://subs.example/en-hi",
                    "eng",
                    "Show.S01E01.HI.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/en-good",
                    "eng",
                    "Show.S01E01.WEB-DL.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/en-old",
                    "eng",
                    "Show.S01E01.old.srt",
                    encoding = "CP1250",
                    season = 1,
                    episode = 1
                ),
                entry(sharedUrl, "fre", "Show.S01E01.fr.srt", season = 1, episode = 1),
                entry(
                    "https://subs.example/fr-good",
                    "fra",
                    "Show.S01E01.fr2.srt",
                    season = 1,
                    episode = 1
                ),
                entry(sharedUrl, "spa", "Show.S01E01.es.srt", season = 1, episode = 1),
                entry(
                    "https://subs.example/es-good",
                    "spa",
                    "Show.S01E01.es2.srt",
                    season = 1,
                    episode = 1
                )
            )

        val result = OpenSubtitles.rankSubtitles(payload, 1, 1, "en")

        assertEquals(listOf("en", "fr", "es"), result.map { it.language })
        assertEquals(
            listOf(
                "https://subs.example/en-good",
                sharedUrl,
                "https://subs.example/es-good"
            ),
            result.map { it.file }
        )
        assertEquals(result.size, result.map { it.file }.distinct().size)
        assertEquals(result.size, result.map { it.language }.distinct().size)
    }

    @Test
    fun preferred_language_is_default_and_english_is_the_fallback() {
        val payload =
            payload(
                entry(
                    "https://subs.example/en",
                    "eng",
                    "Show.S01E01.en.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/es",
                    "spa",
                    "Show.S01E01.es.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/fr",
                    "fra",
                    "Show.S01E01.fr.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/de",
                    "deu",
                    "Show.S01E01.de.srt",
                    season = 1,
                    episode = 1
                )
            )

        val french = OpenSubtitles.rankSubtitles(payload, 1, 1, "fr")
        assertEquals("fr", french.first().language)
        assertTrue(french.first().isDefault)
        assertEquals(1, french.count { it.isDefault })

        val spanish = OpenSubtitles.rankSubtitles(payload, 1, 1, "spa")
        assertEquals("es", spanish.first().language)
        assertTrue(spanish.first().isDefault)
        assertEquals(1, spanish.count { it.isDefault })

        val japanese = OpenSubtitles.rankSubtitles(payload, 1, 1, "ja")
        assertEquals("en", japanese.first().language)
        assertTrue(japanese.first().isDefault)
        assertEquals(1, japanese.count { it.isDefault })

        val noEnglish =
            payload(
                entry(
                    "https://subs.example/es",
                    "spa",
                    "Show.S01E01.es.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/fr",
                    "fra",
                    "Show.S01E01.fr.srt",
                    season = 1,
                    episode = 1
                )
            )
        assertTrue(OpenSubtitles.rankSubtitles(noEnglish, 1, 1, "ja").none { it.isDefault })
    }

    @Test
    fun zht_and_pob_have_readable_labels() {
        val payload =
            payload(
                entry(
                    "https://subs.example/zht",
                    "zht",
                    "Show.S01E01.cht.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/pob",
                    "pob",
                    "Show.S01E01.ptbr.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/zho",
                    "zho",
                    "Show.S01E01.chs.srt",
                    season = 1,
                    episode = 1
                )
            )

        val labels =
            OpenSubtitles.rankSubtitles(payload, 1, 1, "en")
                .associate { it.language to it.label }

        assertEquals("Chinese (Traditional)", labels["zht"])
        assertEquals("Portuguese (Brazil)", labels["pob"])
        assertEquals("Chinese", labels["zh"])
        assertTrue(labels.values.none { it?.contains(".srt") == true })
    }

    @Test
    fun malformed_empty_and_missing_payloads_yield_no_tracks() {
        assertTrue(OpenSubtitles.rankSubtitles("", 1, 1, "en").isEmpty())
        assertTrue(OpenSubtitles.rankSubtitles("{}", 1, 1, "en").isEmpty())
        assertTrue(OpenSubtitles.rankSubtitles("""{"subtitles":[]}""", 1, 1, "en").isEmpty())
        assertTrue(OpenSubtitles.rankSubtitles("not json", 1, 1, "en").isEmpty())

        val payload =
            payload(
                entry("", "eng", "Show.S01E01.empty-url.srt", season = 1, episode = 1),
                entry(
                    "not-a-url",
                    "eng",
                    "Show.S01E01.relative.srt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/txt",
                    "eng",
                    "Show.S01E01.txt",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/tilde",
                    "eng",
                    "Show.S01E01.srt~",
                    season = 1,
                    episode = 1
                ),
                entry(
                    "https://subs.example/blank-lang",
                    "",
                    "Show.S01E01.blank.srt",
                    season = 1,
                    episode = 1
                ),
                """{"url":"https://subs.example/bad-season","lang":"eng","subtitleFileName":"Show.S01E01.srt","season":"one","episode":1}""",
                entry(
                    "https://subs.example/ok",
                    "eng",
                    "Show.S01E01.srt",
                    season = 1,
                    episode = 1
                )
            )

        val result = OpenSubtitles.rankSubtitles(payload, 1, 1, "en")

        assertEquals(1, result.size)
        assertEquals("https://subs.example/ok", result.single().file)
    }

    @Test
    fun movie_entries_with_zero_season_and_episode_are_accepted() {
        val payload =
            payload(
                entry(
                    "https://subs.example/movie",
                    "eng",
                    "The.Dark.Knight.2008.PROPER.720p.BluRay.x264-SiNNERS.srt",
                    encoding = "ASCII",
                    season = 0,
                    episode = 0
                )
            )

        val result = OpenSubtitles.rankSubtitles(payload, null, null, "en")

        assertEquals(1, result.size)
        assertTrue(result.single().isDefault)
    }

    @Test
    fun cap_keeps_every_language_below_the_limit_and_prefers_the_default() {
        val entries = ArrayList<String>()
        for (index in 0 until 30) {
            val code = "x${'a' + index / 26}${'a' + index % 26}"
            entries +=
                entry(
                    "https://subs.example/$code-1",
                    code,
                    "Show.S01E01.$code.1.srt",
                    season = 1,
                    episode = 1
                )
            entries +=
                entry(
                    "https://subs.example/$code-2",
                    code,
                    "Show.S01E01.$code.2.srt",
                    season = 1,
                    episode = 1
                )
        }
        entries +=
            entry(
                "https://subs.example/en",
                "eng",
                "Show.S01E01.en.srt",
                season = 1,
                episode = 1
            )

        val result = OpenSubtitles.rankSubtitles(payload(*entries.toTypedArray()), 1, 1, "en")

        assertEquals(31, result.size)
        assertEquals(31, result.map { it.language }.distinct().size)
        assertEquals("en", result.first().language)
        assertTrue(result.first().isDefault)
    }

    @Test
    fun cap_never_exceeds_the_track_limit_and_keeps_the_default_first() {
        val entries = ArrayList<String>()
        for (index in 0 until 45) {
            val code = "y${'a' + index / 26}${'a' + index % 26}"
            entries +=
                entry(
                    "https://subs.example/$code",
                    code,
                    "Show.S01E01.$code.srt",
                    season = 1,
                    episode = 1
                )
        }
        entries +=
            entry(
                "https://subs.example/en",
                "eng",
                "Show.S01E01.en.srt",
                season = 1,
                episode = 1
            )

        val result = OpenSubtitles.rankSubtitles(payload(*entries.toTypedArray()), 1, 1, "en")

        assertEquals(OpenSubtitles.MAX_TRACKS, result.size)
        assertEquals(result.size, result.map { it.language }.distinct().size)
        assertEquals("en", result.first().language)
        assertTrue(result.first().isDefault)
    }
}
