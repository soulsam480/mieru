package cx.miruro.app.data.subtitles

import java.util.Locale

/**
 * Language-code normalization and display names shared by OpenSubtitles ranking and the player's
 * subtitle picker. OpenSubtitles reports ISO 639-2 codes ("eng", "spa", "zht") while device
 * locales and HLS tracks usually use ISO 639-1 ("en", "es", "zh").
 */
object SubtitleLanguages {
    const val ENGLISH = "en"

    private val THREE_TO_TWO =
        mapOf(
            "afr" to "af",
            "alb" to "sq",
            "sqi" to "sq",
            "amh" to "am",
            "ara" to "ar",
            "arm" to "hy",
            "hye" to "hy",
            "asm" to "as",
            "aze" to "az",
            "baq" to "eu",
            "eus" to "eu",
            "bel" to "be",
            "ben" to "bn",
            "bos" to "bs",
            "bul" to "bg",
            "bur" to "my",
            "mya" to "my",
            "cat" to "ca",
            "chi" to "zh",
            "zho" to "zh",
            "hrv" to "hr",
            "cze" to "cs",
            "ces" to "cs",
            "dan" to "da",
            "dut" to "nl",
            "nld" to "nl",
            "eng" to "en",
            "est" to "et",
            "fin" to "fi",
            "fre" to "fr",
            "fra" to "fr",
            "geo" to "ka",
            "kat" to "ka",
            "ger" to "de",
            "deu" to "de",
            "gle" to "ga",
            "glg" to "gl",
            "gre" to "el",
            "ell" to "el",
            "guj" to "gu",
            "hat" to "ht",
            "heb" to "he",
            "hin" to "hi",
            "hun" to "hu",
            "ice" to "is",
            "isl" to "is",
            "ind" to "id",
            "ita" to "it",
            "jpn" to "ja",
            "kan" to "kn",
            "kaz" to "kk",
            "khm" to "km",
            "kir" to "ky",
            "kor" to "ko",
            "kur" to "ku",
            "lao" to "lo",
            "lav" to "lv",
            "lit" to "lt",
            "mac" to "mk",
            "mkd" to "mk",
            "mal" to "ml",
            "mar" to "mr",
            "may" to "ms",
            "msa" to "ms",
            "mol" to "ro",
            "mon" to "mn",
            "nep" to "ne",
            "nor" to "no",
            "nob" to "nb",
            "nno" to "nn",
            "pan" to "pa",
            "pun" to "pa",
            "per" to "fa",
            "fas" to "fa",
            "pol" to "pl",
            "por" to "pt",
            "rum" to "ro",
            "ron" to "ro",
            "rus" to "ru",
            "scc" to "sr",
            "scr" to "hr",
            "sin" to "si",
            "slk" to "sk",
            "slo" to "sk",
            "slv" to "sl",
            "spa" to "es",
            "srp" to "sr",
            "swa" to "sw",
            "swe" to "sv",
            "tam" to "ta",
            "tel" to "te",
            "tgl" to "tl",
            "tha" to "th",
            "tuk" to "tk",
            "tur" to "tr",
            "ukr" to "uk",
            "urd" to "ur",
            "uzb" to "uz",
            "vie" to "vi",
            "wel" to "cy",
            "cym" to "cy",
            "yid" to "yi",
            "zul" to "zu"
        )

    private val DISPLAY_OVERRIDES =
        mapOf(
            "zht" to "Chinese (Traditional)",
            "pob" to "Portuguese (Brazil)",
            "fil" to "Filipino",
            "hbs" to "Serbo-Croatian"
        )

    /**
     * Canonical code used on a [cx.miruro.app.data.Subtitle]. Three-letter aliases collapse to
     * their two-letter code; region and script subtags are dropped. Variant codes such as "zht"
     * and "pob" stay distinct so their named variants remain selectable.
     */
    fun normalize(code: String?): String? {
        val tag = cleanTag(code) ?: return null
        val base = tag.substringBefore('-')
        return THREE_TO_TWO[base] ?: base
    }

    /** Matching key: regional/variant codes share their base language. */
    fun matchKey(code: String?): String? = when (val normalized = normalize(code)) {
        null -> null
        "zht" -> "zh"
        "pob" -> "pt"
        "nb", "nn" -> "no"
        else -> normalized
    }

    fun matches(trackLanguage: String?, preferredLanguage: String?): Boolean {
        val track = matchKey(trackLanguage) ?: return false
        val preferred = matchKey(preferredLanguage) ?: return false
        return track == preferred
    }

    /** The locale's preferred subtitle language, normalized, falling back to English. */
    fun preferred(locale: Locale = Locale.getDefault()): String {
        val language = locale.language.trim().lowercase()
        if (language.isEmpty() || language == "und" || language == "zxx") return ENGLISH
        return normalize(language) ?: ENGLISH
    }

    /**
     * Picks a language from [available]: the preferred language when present, otherwise English.
     * Returns the matching entry as it appears in [available] so callers can compare it directly.
     */
    fun chooseLanguage(
        available: List<String>,
        preferred: String?,
        fallback: String = ENGLISH
    ): String? {
        val preferredNormalized = normalize(preferred)
        if (preferredNormalized != null) {
            available.firstOrNull { normalize(it) == preferredNormalized }?.let { return it }
            available.firstOrNull { matches(it, preferred) }?.let { return it }
        }
        val fallbackNormalized = normalize(fallback)
        if (fallbackNormalized != null) {
            available.firstOrNull { normalize(it) == fallbackNormalized }?.let { return it }
            available.firstOrNull { matches(it, fallback) }?.let { return it }
        }
        return null
    }

    /** Human-readable language name, or null when the code is unknown. */
    fun displayName(code: String?): String? {
        val tag = cleanTag(code) ?: return null
        val base = tag.substringBefore('-')
        DISPLAY_OVERRIDES[base]?.let { return it }
        val normalized = normalize(tag) ?: return null
        if (tag.contains('-')) localeName(tag)?.let { return it }
        DISPLAY_OVERRIDES[normalized]?.let { return it }
        return localeName(normalized) ?: localeName(tag)
    }

    /**
     * Label for a subtitle row. Always prefers the language's display name and refuses raw
     * release filenames as a fallback label.
     */
    fun cleanLabel(language: String?, fallbackLabel: String?): String {
        displayName(language)?.let { return it }
        val label = fallbackLabel?.trim().orEmpty()
        if (label.isNotEmpty() && !looksLikeFileName(label)) return label
        val code = normalize(language)?.uppercase().orEmpty()
        return code.ifEmpty { "Track" }
    }

    private fun cleanTag(code: String?): String? {
        val tag = code?.trim()?.lowercase()?.replace('_', '-') ?: return null
        return tag.takeIf { it.isNotEmpty() }
    }

    private fun localeName(tag: String): String? {
        val name = Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH)
        return name.takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
    }

    private fun looksLikeFileName(text: String): Boolean {
        val lower = text.lowercase()
        if (lower.contains('/')) return true
        return SUBTITLE_EXTENSIONS.any { lower.endsWith(it) }
    }

    private val SUBTITLE_EXTENSIONS =
        listOf(".srt", ".srt~", ".vtt", ".ass", ".ssa", ".txt", ".sub", ".idx")
}
