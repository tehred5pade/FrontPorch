package io.tehred5pade.frontporch.data.util

import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import java.util.Locale

/**
 * Offline gate keeping Shorts in the language selected in Settings.
 *
 * Detection is layered and metadata-only (no model, no network):
 * 1. Script classification. Most selectable languages own a unique script
 *    (Hangul→Korean, Kana→Japanese, Bengali, Gurmukhi, Tamil, Telugu, Thai,
 *    Cyrillic→Russian, Arabic→Arabic); a title dominated by any other script
 *    (Hebrew, Greek, ...) or by a non-selected script is blocked. Han-only
 *    titles are ambiguous between Chinese and Japanese and pass for either.
 *    Devanagari is split between Hindi and Marathi by function words.
 * 2. For Latin-script titles, function-word scoring across every selectable
 *    Latin language (en/es/pt/fr/de/it/id/pl/tr/vi, plus Dutch as a negative
 *    witness). A title is blocked when another language's markers clearly
 *    outscore the selected language's. Titles with no markers either way
 *    (names, slang, emoji) pass — the audio-track gate at playback is the
 *    final word on spoken language.
 *
 * `auto`/blank keeps the historical expectation of English titles.
 */
object ShortsLanguageFilter {

    /** Legacy helper: true when the English expectation applies (blank/en/auto). */
    fun appliesTo(preferredAudioLanguage: String): Boolean =
        preferredAudioLanguage.isBlank() ||
            preferredAudioLanguage.equals("en", ignoreCase = true) ||
            preferredAudioLanguage.equals("auto", ignoreCase = true)

    /**
     * Kept for existing callers: now delegates to the generalized check, so the
     * result depends on [preferredAudioLanguage] the same way settings do.
     */
    fun isLikelyEnglish(title: String, channelName: String, preferredAudioLanguage: String): Boolean =
        isLikelyInLanguage(title, channelName, preferredAudioLanguage)

    fun isLikelyInLanguage(title: String, channelName: String, preferredAudioLanguage: String): Boolean {
        val pref = effectiveLanguage(preferredAudioLanguage)
        val sample = "$title $channelName"
        // Script classification uses the TITLE alone: channel names are proper
        // nouns (often Latin brand handles) and must not outvote a short
        // non-Latin title. Fall back to title+channel only for letter-less titles.
        val titleLetters = title.filter { it.isLetter() || it.category in MARK_CATEGORIES }
        val letters = if (titleLetters.length >= 3) titleLetters else sample.filter {
            it.isLetter() || it.category in MARK_CATEGORIES
        }
        if (letters.isEmpty()) return true

        // Dominant script class decides for non-Latin titles.
        val counts = HashMap<String, Int>()
        for (ch in letters) {
            val cls = scriptClassOf(ch)
            counts[cls] = (counts[cls] ?: 0) + 1
        }
        val dominant = counts.maxByOrNull { it.value }?.key ?: return true

        return when (dominant) {
            "latin" -> latinPasses(sample, pref)
            "devanagari" -> {
                if (pref != "hi" && pref != "mr") {
                    false
                } else {
                    val tokens = tokenize(sample)
                    val hiScore = tokens.count { it in HINDI_MARKERS }
                    val mrScore = tokens.count { it in MARATHI_MARKERS }
                    val (prefScore, otherScore) = if (pref == "hi") hiScore to mrScore else mrScore to hiScore
                    !(otherScore > prefScore && otherScore >= 2)
                }
            }
            // Han ideographs without kana are ambiguous between Chinese and Japanese.
            "han" -> pref == "zh" || pref == "ja"
            // ko/ja/ru/ar/bn/pa/ta/te/th map 1:1 to their script class; "other"
            // (Hebrew, Greek, Khmer, ...) matches no selectable language.
            else -> pref == dominant
        }
    }

    private fun effectiveLanguage(preferredAudioLanguage: String): String {
        val code = AudioLanguageMatcher.languageCode(preferredAudioLanguage)
        return if (code.isBlank() || code == "auto") "en" else code
    }

    private fun latinPasses(sample: String, pref: String): Boolean {
        if (pref !in LATIN_CANDIDATES) return false
        val tokens = tokenize(sample)
        val scores = HashMap<String, Int>()
        for ((lang, markers) in LATIN_MARKERS) {
            scores[lang] = tokens.count { it in markers }
        }
        // Vietnamese precomposed vowels live in Latin Extended Additional and
        // are nearly unique to it; a stack of them is strong evidence.
        val vietnameseDiacritics = sample.count { it.code in 0x1E00..0x1EFF }
        if (vietnameseDiacritics >= 3) {
            scores["vi"] = (scores["vi"] ?: 0) + 2
        }
        val prefScore = scores[pref] ?: 0
        val bestOther = scores.entries.filter { it.key != pref }.maxOfOrNull { it.value } ?: 0
        if (bestOther > prefScore && bestOther >= 2) return false
        // English prose almost never stacks diacritics.
        if (pref == "en" && prefScore == 0) {
            val accentCount = sample.lowercase(Locale.ROOT).count { it in ACCENTED_CHARS }
            if (accentCount >= 3) return false
        }
        return true
    }

    private val MARK_CATEGORIES = setOf(
        CharCategory.NON_SPACING_MARK,
        CharCategory.COMBINING_SPACING_MARK,
        CharCategory.ENCLOSING_MARK
    )

    private fun scriptClassOf(ch: Char): String = when (ch.code) {
        in 0xAC00..0xD7A3, in 0x1100..0x11FF, in 0x3130..0x318F, in 0xA960..0xA97F, in 0xD7B0..0xD7FF -> "ko"
        in 0x3040..0x309F, in 0x30A0..0x30FF, in 0x31F0..0x31FF -> "ja"
        in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0xF900..0xFAFF -> "han"
        in 0x0400..0x04FF, in 0x0500..0x052F -> "ru"
        in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> "ar"
        in 0x0900..0x097F -> "devanagari"
        in 0x0980..0x09FF -> "bn"
        in 0x0A01..0x0A7F -> "pa"
        in 0x0B80..0x0BFF -> "ta"
        in 0x0C00..0x0C7F -> "te"
        in 0x0E00..0x0E7F -> "th"
        in 0x0041..0x024F, in 0x1E00..0x1EFF, in 0x2C60..0x2C7F, in 0xA720..0xA7FF -> "latin"
        else -> "other"
    }

    private fun tokenize(sample: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.length >= 2) tokens.add(current.toString())
            current.clear()
        }
        for (ch in sample.lowercase(Locale.ROOT)) {
            if (ch.isLetter() || ch.category in MARK_CATEGORIES) {
                current.append(ch)
            } else {
                flush()
            }
        }
        flush()
        return tokens
    }

    private val ACCENTED_CHARS = "ñ¡¿àâäçèêëîïôöùûüÿãõßáéíóú"

    private val LATIN_CANDIDATES = setOf("en", "es", "pt", "fr", "de", "it", "id", "pl", "tr", "vi", "nl")

    private val ENGLISH_MARKERS = setOf(
        "the", "and", "of", "to", "in", "is", "are", "was", "were", "for", "on", "at", "by",
        "it", "its", "this", "that", "these", "those", "with", "from", "have", "has", "had",
        "will", "would", "can", "could", "should", "when", "where", "why", "how", "what",
        "which", "who", "your", "you", "yours", "my", "me", "we", "us", "they", "them",
        "their", "he", "she", "his", "her", "him", "just", "really", "very", "so", "too",
        "also", "now", "then", "than", "into", "over", "under", "again", "always", "never",
        "every", "all", "any", "not", "only", "own", "same", "like", "get", "got", "make",
        "made", "take", "took", "see", "saw", "know", "think", "feel", "feels", "look",
        "looks", "want", "wants", "need", "needs", "love", "loved", "hate", "funny",
        "watch", "wait", "stop", "going", "gonna", "wanna", "because", "while", "about",
        "out", "up", "do", "did", "does", "im", "ive", "dont", "cant", "wont", "isnt",
        "didnt", "wasnt", "werent", "hasnt", "havent", "couldnt", "shouldnt", "wouldnt"
    )

    private val SPANISH_MARKERS = setOf(
        "el", "los", "las", "una", "unos", "unas", "de", "que", "en", "es", "mi", "tu", "su",
        "para", "con", "por", "del", "lo", "como", "más", "pero", "sus", "le", "ya", "este",
        "esta", "esto", "cuando", "muy", "sin", "sobre", "también", "hasta", "desde", "donde",
        "quien", "tus", "mis", "hola", "gracias", "buenos", "día", "él", "ella", "cosa",
        "mira", "miraba", "nosotros", "ustedes", "porque", "siempre", "nunca", "hoy", "mañana"
    )

    private val PORTUGUESE_MARKERS = setOf(
        "os", "as", "um", "uma", "em", "é", "meu", "minha", "teu", "tua", "do", "da", "dos",
        "das", "se", "mas", "já", "este", "esta", "isso", "quando", "muito", "sem", "também",
        "olá", "obrigado", "obrigada", "não", "ele", "ela", "eles", "elas", "foi", "são",
        "está", "estão", "porque", "sempre", "nunca", "hoje", "amanhã", "você", "voce", "olha"
    )

    private val FRENCH_MARKERS = setOf(
        "le", "les", "une", "des", "et", "est", "je", "tu", "mon", "ton", "son", "pour",
        "avec", "sur", "dans", "qui", "quand", "très", "aussi", "moi", "toi", "oui", "non",
        "mais", "où", "être", "fait", "faire", "chez", "même", "toujours", "jamais", "après",
        "avant", "nous", "vous", "ils", "elles", "cette", "cet", "aux", "au", "ce", "se",
        "ne", "pas", "plus", "tout", "tous", "bonjour", "merci", "comment", "pourquoi",
        "regarde", "maison"
    )

    private val GERMAN_MARKERS = setOf(
        "der", "die", "das", "und", "ist", "ein", "eine", "ich", "du", "mein", "dein",
        "für", "mit", "von", "den", "im", "am", "auch", "nicht", "sich", "als", "nach",
        "wie", "aber", "wenn", "nur", "schon", "sehr", "immer", "nie", "heute", "morgen",
        "wir", "ihr", "sie", "ihn", "ihm", "ihre", "seine", "dieser", "diese", "dass",
        "weil", "denn", "über", "unter", "ohne", "viele", "vielen", "hallo", "danke", "schau"
    )

    private val ITALIAN_MARKERS = setOf(
        "il", "lo", "gli", "un", "di", "che", "è", "sono", "mio", "tuo", "suo", "per",
        "con", "nel", "nella", "chi", "quando", "molto", "senza", "anche", "ma", "già",
        "questo", "questa", "sempre", "mai", "oggi", "noi", "voi", "lui", "lei", "loro",
        "come", "dove", "perché", "perche", "ciao", "grazie", "buongiorno", "buonasera", "guarda"
    )

    private val INDONESIAN_MARKERS = setOf(
        "yang", "dan", "dari", "ini", "itu", "adalah", "tidak", "untuk", "dengan", "pada",
        "juga", "saya", "aku", "kamu", "dia", "kami", "kita", "mereka", "akan", "bisa",
        "sudah", "belum", "ada", "apa", "bagaimana", "mengapa", "kapan", "dimana", "hari",
        "ini", "saat", "ketika", "karena", "tetapi", "jika", "lalu", "kemudian", "sangat", "lihat"
    )

    private val POLISH_MARKERS = setOf(
        "nie", "się", "jest", "że", "jak", "który", "która", "które", "ale", "też", "już",
        "tylko", "bardzo", "kiedy", "dlaczego", "mój", "twój", "jego", "jej", "ich",
        "dzisiaj", "jutro", "zawsze", "nigdy", "przed", "bez", "przez", "dla", "przy", "nad",
        "pod", "będę", "może", "także", "jeszcze", "gdzie", "co", "tak", "bardzo", "tego", "tej",
        "tego", "wszystko", "wszyscy", "każdy", "żaden", "patrz", "zobacz"
    )

    private val TURKISH_MARKERS = setOf(
        "ve", "bir", "bu", "ne", "çok", "için", "gibi", "daha", "hiç", "kadar", "sonra", "önce",
        "bugün", "yarın", "zaman", "asla", "neden", "nasıl", "nerede", "kim", "hangi",
        "benim", "senin", "onun", "biz", "siz", "onlar", "ama", "çünkü", "eğer", "bile",
        "diye", "değil", "şey", "şu", "kere", "her", "şey", "bak", "izle", "gör"
    )

    private val VIETNAMESE_MARKERS = setOf(
        "và", "của", "là", "một", "các", "có", "không", "được", "cho", "với", "này", "khi",
        "như", "tôi", "bạn", "họ", "sẽ", "đã", "đang", "rất", "cũng", "nhưng", "vì", "nên",
        "nếu", "mà", "thì", "sau", "trước", "nay", "luôn", "ngày", "mình", "anh", "chị",
        "chúng", "ta", "những", "người", "đây", "kia", "gì", "sao", "thế", "nào", "ở", "tại",
        "về", "trong", "ngoài", "xem", "nhìn"
    )

    private val DUTCH_MARKERS = setOf(
        "het", "een", "en", "ik", "je", "mijn", "jouw", "voor", "met", "van", "naar",
        "wie", "wanneer", "heel", "ook", "maar", "dit", "deze", "altijd", "nooit",
        "vandaag", "wij", "jullie", "hij", "zij", "hun", "zijn", "haar", "omdat", "hallo",
        "dankjewel", "goedemorgen", "kijk"
    )

    private val HINDI_MARKERS = setOf(
        "है", "हैं", "का", "की", "के", "में", "और", "यह", "वह", "से", "को", "ने", "पर", "भी",
        "था", "थी", "थे", "होगा", "होगी", "मेरा", "तेरा", "उसका", "हम", "तुम", "आप", "क्या", "कि",
        "क्यों", "कैसे", "कब", "कहाँ", "बहुत", "इसलिए", "क्योंकि", "लेकिन", "अगर", "जब", "तब",
        "देखो", "बनाते", "घर"
    )

    private val MARATHI_MARKERS = setOf(
        "आहे", "आहेत", "चा", "ची", "चे", "मध्ये", "आणि", "हा", "तो", "ती", "ते", "पासून",
        "वर", "ही", "मी", "तू", "आम्ही", "तुम्ही", "काय", "कसे", "केव्हा", "कुठे", "उद्या",
        "नेहमी", "कधी", "खूप", "म्हणून", "कारण", "पण", "जर", "जेव्हा", "तेव्हा", "माझा",
        "तुझा", "त्याचा", "बघा", "घरी", "आनंदी"
    )
    private val LATIN_MARKERS: Map<String, Set<String>> = mapOf(
        "en" to ENGLISH_MARKERS,
        "es" to SPANISH_MARKERS,
        "pt" to PORTUGUESE_MARKERS,
        "fr" to FRENCH_MARKERS,
        "de" to GERMAN_MARKERS,
        "it" to ITALIAN_MARKERS,
        "id" to INDONESIAN_MARKERS,
        "pl" to POLISH_MARKERS,
        "tr" to TURKISH_MARKERS,
        "vi" to VIETNAMESE_MARKERS,
        // Dutch is not selectable in Settings; it only serves as negative evidence.
        "nl" to DUTCH_MARKERS
    )

}
