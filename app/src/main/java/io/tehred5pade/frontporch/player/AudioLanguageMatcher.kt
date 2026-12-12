package io.tehred5pade.frontporch.player

import java.util.Locale

/**
 * Shared audio-track language matching for YouTube streams.
 *
 * YouTube identifies audio tracks with ids such as `es.3`, `en-US.4` or `zh-Hans.3`.
 * Matching those ids (or worse, the human-readable display name) as raw substrings is
 * wrong: `"Chinese (Traditional)".contains("es")` is true, and `"Chinese".contains("hi")`
 * is true, so a Spanish or Hindi preference used to select a Chinese dub. Match the
 * primary language subtag exactly and only compare display names against full language
 * names.
 */
object AudioLanguageMatcher {

    private val iso3ToIso1 = mapOf(
        "eng" to "en",
        "spa" to "es",
        "fra" to "fr",
        "fre" to "fr",
        "deu" to "de",
        "ger" to "de",
        "jpn" to "ja",
        "por" to "pt",
        "ita" to "it",
        "rus" to "ru",
        "kor" to "ko",
        "hin" to "hi",
        "zho" to "zh",
        "chi" to "zh",
        "ara" to "ar",
        "ben" to "bn",
        "ind" to "id",
        "mar" to "mr",
        "pan" to "pa",
        "pol" to "pl",
        "tam" to "ta",
        "tel" to "te",
        "tha" to "th",
        "tur" to "tr",
        "vie" to "vi"
    )

    private val languageNames = mapOf(
        "en" to listOf("english"),
        "es" to listOf("spanish", "español", "espanol"),
        "fr" to listOf("french", "français", "francais"),
        "de" to listOf("german", "deutsch"),
        "ja" to listOf("japanese", "日本語"),
        "pt" to listOf("portuguese", "português", "portugues"),
        "it" to listOf("italian", "italiano"),
        "ru" to listOf("russian", "русский"),
        "ko" to listOf("korean", "한국어"),
        "hi" to listOf("hindi", "हिंदी"),
        "zh" to listOf("chinese", "中文", "mandarin", "cantonese"),
        "ar" to listOf("arabic", "العربية"),
        "bn" to listOf("bangla", "bengali"),
        "id" to listOf("indonesian"),
        "mr" to listOf("marathi"),
        "pa" to listOf("punjabi", "panjabi"),
        "pl" to listOf("polish", "polski"),
        "ta" to listOf("tamil"),
        "te" to listOf("telugu"),
        "th" to listOf("thai"),
        "tr" to listOf("turkish", "türkçe"),
        "vi" to listOf("vietnamese")
    )

    fun isAuto(preferred: String): Boolean =
        preferred.isBlank() || preferred.equals("auto", ignoreCase = true)

    /** Reduces a language tag, an audio-track id or a track name to a primary language code. */
    fun languageCode(raw: String?): String {
        val cleaned = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (cleaned.isEmpty()) return ""
        // Track ids look like `es.3` / `en-US.4` / `zh-Hans.3`; locale tags may use `_`.
        val primary = cleaned
            .substringBefore('.')
            .substringBefore('-')
            .substringBefore('_')
        val mapped = iso3ToIso1[primary] ?: primary
        return if (mapped == "und" || mapped == "main") "" else mapped
    }

    fun languageCode(locale: Locale?): String = languageCode(locale?.toLanguageTag())

    /**
     * True when the track is the requested language. `auto`/blank never matches here;
     * callers explicitly ask for the original track in that case.
     */
    fun matches(
        preferred: String,
        trackId: String?,
        trackName: String?,
        locale: Locale? = null
    ): Boolean {
        if (isAuto(preferred)) return false
        val pref = languageCode(preferred)
        if (pref.isEmpty()) return false

        val trackCode = languageCode(locale).ifEmpty { languageCode(trackId) }
        if (trackCode == pref) return true

        val display = trackName?.lowercase(Locale.ROOT).orEmpty()
        if (display.isEmpty()) return false
        return languageNames[pref].orEmpty().any { containsWord(display, it) }
    }

    fun isOriginalTrack(
        trackName: String?,
        isOriginalType: Boolean,
        isDefault: Boolean
    ): Boolean {
        if (isOriginalType || isDefault) return true
        return containsWord(trackName?.lowercase(Locale.ROOT).orEmpty(), "original")
    }

    /**
     * Higher is better. Exact language match wins; the original track is the fallback and
     * the only choice in `auto` mode. A matching original track outranks a matching dub.
     */
    fun score(
        preferred: String,
        trackId: String?,
        trackName: String?,
        locale: Locale? = null,
        isOriginalType: Boolean = false,
        isDefault: Boolean = false
    ): Int {
        val original = isOriginalTrack(trackName, isOriginalType, isDefault)
        if (isAuto(preferred)) return if (original) 3 else 1
        if (matches(preferred, trackId, trackName, locale)) return if (original) 4 else 3
        return if (original) 2 else 1
    }

    private fun containsWord(haystack: String, word: String): Boolean {
        if (haystack.isEmpty() || word.isEmpty()) return false
        var index = haystack.indexOf(word)
        while (index >= 0) {
            val beforeOk = index == 0 || !haystack[index - 1].isLetter()
            val after = index + word.length
            val afterOk = after >= haystack.length || !haystack[after].isLetter()
            if (beforeOk && afterOk) return true
            index = haystack.indexOf(word, index + 1)
        }
        return false
    }
}
