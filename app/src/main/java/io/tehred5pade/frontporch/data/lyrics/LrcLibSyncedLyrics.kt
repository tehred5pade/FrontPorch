package io.tehred5pade.frontporch.data.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Lyrics for one track, in the strongest synchronized form LRCLIB returned. */
data class SyncedLyrics(
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String = "",
    val durationSeconds: Int = 0,
    val instrumental: Boolean = false,
    val hasWordSync: Boolean = false,
    val lines: List<SyncedLyricLine> = emptyList(),
    val plainLyrics: String? = null
) {
    val hasSyncedLyrics: Boolean
        get() = lines.any { it.text.isNotBlank() }

    val plainText: String
        get() = plainLyrics?.takeIf { it.isNotBlank() }
            ?: lines.joinToString("\n") { it.text }
}

/** One timed lyric line. Word timings are empty for ordinary line-synced LRC. */
data class SyncedLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<SyncedLyricWord> = emptyList()
)

/** One timed word/syllable. Its text may deliberately include a trailing space. */
data class SyncedLyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Parsers for the two synchronized representations returned by LRCLIB:
 * standard/enhanced LRC in `syncedLyrics`, and the generated YAML in `lyricsfile`
 * (which is where LRCLIB exposes its word-level timings).
 */
object SyncedLyricsParser {
    private val BRACKET_TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
    private val WORD_TIMESTAMP_REGEX = Regex("""(?:<|\[)(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?(?:>|\])""")
    private val OFFSET_REGEX = Regex("""\[offset\s*:\s*([+-]?\d+)\]""", RegexOption.IGNORE_CASE)
    private val NON_SPACE_REGEX = Regex("""\S+""")

    fun parseLrc(raw: String): List<SyncedLyricLine> {
        if (raw.isBlank()) return emptyList()
        val offsetMs = OFFSET_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val rawLines = mutableListOf<RawLine>()

        for (sourceLine in raw.lineSequence()) {
            var rest = sourceLine.trimStart()
            val starts = mutableListOf<Long>()
            while (true) {
                val match = BRACKET_TIMESTAMP_REGEX.find(rest)
                if (match == null || match.range.first != 0) break
                starts += timestampMs(match) + offsetMs
                rest = rest.substring(match.range.last + 1)
            }
            if (starts.isEmpty()) continue

            val enhanced = parseEnhancedText(rest, starts.first(), offsetMs)
            starts.forEach { startMs ->
                rawLines += RawLine(
                    startMs = startMs.coerceAtLeast(0L),
                    text = enhanced.text,
                    words = enhanced.words
                )
            }
        }
        return finish(rawLines)
    }

    /**
     * Parses the subset of YAML that LRCLIB generates in a lyricsfile:
     *
     * ```
     * lines:
     * - text: Hello world
     *   start_ms: 1000
     *   end_ms: 2000
     *   words:
     *   - text: 'Hello '
     *     start_ms: 1000
     * ```
     *
     * This deliberately avoids adding a general YAML dependency for one known,
     * generated schema. Plain, single-quoted, and double-quoted scalars are handled.
     */
    fun parseLyricsFile(raw: String): List<SyncedLyricLine> {
        if (raw.isBlank()) return emptyList()

        val builders = mutableListOf<LineBuilder>()
        var inLines = false
        var lineDashIndent: Int? = null
        var lineKeyIndent: Int? = null
        var currentLine: LineBuilder? = null
        var currentWord: WordBuilder? = null
        var inWords = false

        fun finishWord() {
            val word = currentWord ?: return
            val startMs = word.startMs
            if (startMs != null) {
                currentLine?.words?.add(
                    RawWord(text = word.text, startMs = startMs.coerceAtLeast(0L))
                )
            }
            currentWord = null
        }

        fun finishLine() {
            finishWord()
            currentLine?.let { builders += it }
            currentLine = null
            inWords = false
        }

        for (sourceLine in raw.lineSequence()) {
            if (!inLines) {
                if (sourceLine.trim() == "lines:") inLines = true
                continue
            }
            if (sourceLine.isBlank()) continue

            val indent = sourceLine.takeWhile { it == ' ' }.length
            val trimmed = sourceLine.trimStart()
            val dashIndent = lineDashIndent

            if (trimmed == "-" || trimmed.startsWith("- ")) {
                val content = trimmed.removePrefix("-").trimStart()
                if (dashIndent == null) {
                    lineDashIndent = indent
                    finishLine()
                    currentLine = LineBuilder()
                    content.takeIf { it.isNotBlank() }?.let { applyLineKey(currentLine!!, it) }
                } else if (indent == dashIndent) {
                    finishLine()
                    currentLine = LineBuilder()
                    inWords = false
                    content.takeIf { it.isNotBlank() }?.let { applyLineKey(currentLine!!, it) }
                } else if (indent > dashIndent) {
                    finishWord()
                    currentWord = WordBuilder()
                    inWords = true
                    content.takeIf { it.isNotBlank() }?.let { applyWordKey(currentWord!!, it) }
                }
                continue
            }

            if (dashIndent != null && indent < dashIndent) {
                finishLine()
                break
            }

            val line = currentLine ?: continue
            if (trimmed.startsWith("words:")) {
                inWords = true
                continue
            }
            if (!inWords && lineKeyIndent == null) {
                lineKeyIndent = indent
            }
            val word = currentWord
            val isWordKey = inWords && word != null &&
                (lineKeyIndent == null || indent > lineKeyIndent)
            if (isWordKey) {
                applyWordKey(word!!, trimmed)
            } else {
                applyLineKey(line, trimmed)
            }
        }
        finishLine()

        val rawLines = builders.mapNotNull { builder ->
            val startMs = builder.startMs ?: return@mapNotNull null
            RawLine(
                startMs = startMs.coerceAtLeast(0L),
                explicitEndMs = builder.endMs,
                text = builder.text.ifBlank {
                    builder.words.joinToString("") { it.text }.trim()
                },
                words = builder.words
            )
        }
        return finish(rawLines)
    }

    fun activeLineIndex(lines: List<SyncedLyricLine>, positionMs: Long): Int {
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (lines[middle].startMs <= positionMs) {
                result = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return result
    }

    fun activeWordIndex(words: List<SyncedLyricWord>, positionMs: Long): Int {
        var low = 0
        var high = words.lastIndex
        var result = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (words[middle].startMs <= positionMs) {
                result = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return result
    }

    /**
     * Estimates word timings within one line by character position. This is only a
     * presentation fallback for line-synced LRC; real word timings from a lyricsfile
     * are always preferred when LRCLIB provides them.
     */
    fun estimatedWords(line: SyncedLyricLine): List<SyncedLyricWord> {
        if (line.words.isNotEmpty()) return line.words
        if (line.endMs <= line.startMs || line.text.isBlank()) return emptyList()

        val matches = NON_SPACE_REGEX.findAll(line.text).toList()
        if (matches.isEmpty()) return emptyList()
        val durationMs = line.endMs - line.startMs
        val totalChars = max(1, line.text.length)

        return matches.mapIndexed { index, match ->
            val segmentStart = if (index == 0) {
                match.range.first
            } else {
                matches[index - 1].range.last + 1
            }
            val segmentEnd = match.range.last + 1
            val startMs = line.startMs + durationMs * match.range.first / totalChars
            val endMs = if (index == matches.lastIndex) {
                line.endMs
            } else {
                line.startMs + durationMs * segmentEnd / totalChars
            }
            SyncedLyricWord(
                text = line.text.substring(segmentStart, segmentEnd),
                startMs = startMs,
                endMs = max(endMs, startMs)
            )
        }
    }

    private fun parseEnhancedText(
        rest: String,
        lineStartMs: Long,
        offsetMs: Long
    ): EnhancedText {
        val matches = WORD_TIMESTAMP_REGEX.findAll(rest).toList()
        if (matches.isEmpty()) {
            return EnhancedText(text = rest.trim(), words = emptyList())
        }

        val words = mutableListOf<RawWord>()
        val prefix = rest.substring(0, matches.first().range.first)
        if (prefix.isNotBlank()) {
            words += RawWord(text = prefix, startMs = lineStartMs)
        }
        matches.forEachIndexed { index, match ->
            val segmentEnd = matches.getOrNull(index + 1)?.range?.first ?: rest.length
            val segment = rest.substring(match.range.last + 1, segmentEnd)
            if (segment.isNotEmpty()) {
                words += RawWord(
                    text = segment,
                    startMs = (timestampMs(match) + offsetMs).coerceAtLeast(0L)
                )
            }
        }
        if (words.isEmpty()) {
            return EnhancedText(text = rest.trim(), words = emptyList())
        }
        return EnhancedText(
            text = words.joinToString("") { it.text }.trim(),
            words = words
        )
    }

    private fun finish(rawLines: List<RawLine>): List<SyncedLyricLine> {
        val sorted = rawLines.sortedWith(
            compareBy<RawLine> { it.startMs }.thenBy { it.text }
        )
        return sorted.mapIndexed { index, raw ->
            val endMs = raw.explicitEndMs?.takeIf { it > raw.startMs }
                ?: sorted.drop(index + 1).firstOrNull { it.startMs > raw.startMs }?.startMs
                ?: (raw.startMs + 1_000L)
            val words = raw.words.mapIndexed { wordIndex, word ->
                val wordEnd = raw.words.getOrNull(wordIndex + 1)?.startMs
                    ?.takeIf { it > word.startMs } ?: endMs
                SyncedLyricWord(
                    text = word.text,
                    startMs = word.startMs,
                    endMs = max(wordEnd, word.startMs)
                )
            }
            SyncedLyricLine(
                startMs = raw.startMs,
                endMs = max(endMs, raw.startMs + 1L),
                text = raw.text,
                words = words
            )
        }
    }

    private fun timestampMs(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: 0L
        val fraction = match.groupValues.getOrNull(3).orEmpty()
        val fractionMs = when (fraction.length) {
            1 -> (fraction.toLongOrNull() ?: 0L) * 100L
            2 -> (fraction.toLongOrNull() ?: 0L) * 10L
            else -> fraction.toLongOrNull() ?: 0L
        }
        return minutes * 60_000L + seconds * 1_000L + fractionMs
    }

    private fun applyLineKey(builder: LineBuilder, content: String) {
        val (key, value) = splitYamlKeyValue(content) ?: return
        when (key) {
            "text" -> builder.text = decodeYamlScalar(value)
            "start_ms", "start", "startMs" -> builder.startMs = value.toLongOrNull()
                ?: value.toDoubleOrNull()?.roundToLong()
            "end_ms", "end", "endMs" -> builder.endMs = value.toLongOrNull()
                ?: value.toDoubleOrNull()?.roundToLong()
        }
    }

    private fun applyWordKey(builder: WordBuilder, content: String) {
        val (key, value) = splitYamlKeyValue(content) ?: return
        when (key) {
            "text" -> builder.text = decodeYamlScalar(value)
            "start_ms", "start", "startMs" -> builder.startMs = value.toLongOrNull()
                ?: value.toDoubleOrNull()?.roundToLong()
            "end_ms", "end", "endMs" -> builder.endMs = value.toLongOrNull()
                ?: value.toDoubleOrNull()?.roundToLong()
        }
    }

    private fun splitYamlKeyValue(content: String): Pair<String, String>? {
        val separator = content.indexOf(':')
        if (separator < 0) return null
        return content.substring(0, separator).trim() to
            content.substring(separator + 1).trim()
    }

    private fun decodeYamlScalar(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length >= 2 && trimmed.first() == '\'' && trimmed.last() == '\'') {
            return trimmed.substring(1, trimmed.length - 1).replace("''", "'")
        }
        if (trimmed.length >= 2 && trimmed.first() == '"' && trimmed.last() == '"') {
            return try {
                JSONArray("[$trimmed]").optString(0, trimmed)
            } catch (_: Exception) {
                trimmed.substring(1, trimmed.length - 1)
                    .replace("\\n", "\n")
                    .replace("\\t", "\t")
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
            }
        }
        return trimmed
    }

    private data class RawWord(
        val text: String,
        val startMs: Long
    )

    private data class RawLine(
        val startMs: Long,
        val text: String,
        val words: List<RawWord> = emptyList(),
        val explicitEndMs: Long? = null
    )

    private data class EnhancedText(
        val text: String,
        val words: List<RawWord>
    )

    private class LineBuilder(
        var text: String = "",
        var startMs: Long? = null,
        var endMs: Long? = null,
        val words: MutableList<RawWord> = mutableListOf()
    )

    private class WordBuilder(
        var text: String = "",
        var startMs: Long? = null,
        var endMs: Long? = null
    )
}

/**
 * LRCLIB client used by the Music player.
 *
 * It prefers LRCLIB's exact signature endpoint (including duration when the player
 * knows it), then falls back to structured search and scores candidates by metadata,
 * duration, and whether synchronized lyrics are available. Requests are sequential
 * and lightly throttled, and a 429/503 `Retry-After` response stops further calls.
 */
class LrcLibLyricsClient(
    private val okHttpClient: OkHttpClient,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val requestDelayMs: Long = DEFAULT_REQUEST_DELAY_MS
) {
    private val cache = ConcurrentHashMap<String, SyncedLyrics>()

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    @Volatile
    private var lastRequestStartedMs: Long = 0L

    suspend fun fetch(
        title: String,
        artist: String,
        albumName: String? = null,
        durationSeconds: Int? = null
    ): SyncedLyrics? {
        val cleanTitle = cleanLrcLibLyricsField(title).ifBlank { title.trim() }
        val cleanArtist = cleanLrcLibLyricsField(artist).ifBlank { artist.trim() }
        if (cleanTitle.isBlank()) return null

        val validDuration = durationSeconds?.takeIf { it in 1..MAX_DURATION_SECONDS }
        val cacheKey = cacheKey(cleanTitle, cleanArtist, albumName, validDuration)
        cache[cacheKey]?.let { return it }

        val variants = buildVariants(title, artist, cleanTitle, cleanArtist)
        var best: SyncedLyrics? = null
        var bestScore = Int.MIN_VALUE

        fun consider(candidate: SyncedLyrics, authoritativeExactMatch: Boolean): SyncedLyrics? {
            val score = scoreCandidate(candidate, cleanTitle, cleanArtist, validDuration)
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
            val durationDifference = durationDifferenceSeconds(candidate.durationSeconds, validDuration)
            if (authoritativeExactMatch && (candidate.hasSyncedLyrics || candidate.instrumental)) {
                return candidate
            }
            if (
                candidate.hasSyncedLyrics && score >= EARLY_ACCEPT_SCORE &&
                (durationDifference == null || durationDifference <= 5)
            ) {
                return candidate
            }
            return null
        }

        // 1) Exact-match endpoint. With duration this is authoritative (±2s in LRCLIB);
        // without it, it is still LRCLIB's best metadata match and is scored locally.
        for ((track, trackArtist) in variants) {
            if (trackArtist.isBlank()) continue

            if (validDuration != null) {
                val body = getJsonObject(exactPath(track, trackArtist, albumName, validDuration))
                if (body != null) {
                    consider(lyricsFromRecord(body), authoritativeExactMatch = true)?.let { result ->
                        cache[cacheKey] = result
                        return result
                    }
                }
            }

            val body = getJsonObject(exactPath(track, trackArtist, albumName, null))
            if (body != null) {
                consider(lyricsFromRecord(body), authoritativeExactMatch = false)?.let { result ->
                    cache[cacheKey] = result
                    return result
                }
            }
            if (rateLimitedUntilMs > System.currentTimeMillis()) break
        }

        // 2) Structured search fallback. Rank metadata first, then parse only the
        // few strongest records instead of converting all twenty search results.
        if (rateLimitedUntilMs <= System.currentTimeMillis()) {
            for ((track, trackArtist) in variants) {
                val results = getJsonArray(searchPath(track, trackArtist)) ?: continue
                val ranked = (0 until results.length())
                    .mapNotNull { results.optJSONObject(it) }
                    .sortedByDescending { record ->
                        scoreRecordMetadata(record, cleanTitle, cleanArtist, validDuration)
                    }
                    .take(SEARCH_SHORTLIST_SIZE)

                for (record in ranked) {
                    consider(lyricsFromRecord(record), authoritativeExactMatch = false)?.let { result ->
                        cache[cacheKey] = result
                        return result
                    }
                }
                if (best != null && bestScore >= GOOD_ENOUGH_SCORE) break
                if (rateLimitedUntilMs > System.currentTimeMillis()) break
            }
        }

        val result = best?.takeIf { bestScore >= MINIMUM_ACCEPT_SCORE }
        if (result != null) {
            cache[cacheKey] = result
        }
        return result
    }

    internal fun lyricsFromRecord(record: JSONObject): SyncedLyrics {
        val durationSeconds = record.optDouble("duration", 0.0).roundToInt().coerceAtLeast(0)
        val instrumental = record.optBoolean("instrumental", false)
        val plainLyrics = record.optString("plainLyrics")
            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        if (instrumental) {
            return SyncedLyrics(
                trackName = record.optString("trackName").ifBlank { record.optString("name") },
                artistName = record.optString("artistName"),
                albumName = record.optString("albumName"),
                durationSeconds = durationSeconds,
                instrumental = true,
                hasWordSync = false,
                lines = emptyList(),
                plainLyrics = null
            )
        }

        val lyricsFileLines = SyncedLyricsParser.parseLyricsFile(record.optString("lyricsfile"))
        val syncedLines = SyncedLyricsParser.parseLrc(record.optString("syncedLyrics"))
        var lines = when {
            lyricsFileLines.any { it.words.isNotEmpty() } -> lyricsFileLines
            syncedLines.isNotEmpty() -> syncedLines
            else -> lyricsFileLines
        }
        lines = lines.filter { it.text.isNotBlank() || it.words.isNotEmpty() }
        if (durationSeconds > 0 && lines.isNotEmpty()) {
            val durationMs = durationSeconds * 1_000L
            lines = lines.mapIndexed { index, line ->
                if (index == lines.lastIndex && durationMs > line.startMs) {
                    line.copy(endMs = durationMs)
                } else {
                    line
                }
            }
        }

        return SyncedLyrics(
            trackName = record.optString("trackName").ifBlank { record.optString("name") },
            artistName = record.optString("artistName"),
            albumName = record.optString("albumName"),
            durationSeconds = durationSeconds,
            instrumental = false,
            hasWordSync = record.optBoolean("hasWordSync", false) ||
                lines.any { it.words.isNotEmpty() },
            lines = lines,
            plainLyrics = plainLyrics
        )
    }

    private suspend fun getJsonObject(path: String): JSONObject? {
        val result = executeGet(path) ?: return null
        if (!result.isSuccessful) return null
        return try {
            JSONObject(result.body)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun getJsonArray(path: String): JSONArray? {
        val result = executeGet(path) ?: return null
        if (!result.isSuccessful) return null
        return try {
            JSONArray(result.body)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun executeGet(path: String): HttpResult? {
        val now = System.currentTimeMillis()
        if (now < rateLimitedUntilMs) return null

        val delayMs = synchronized(this) {
            if (lastRequestStartedMs == 0L) {
                0L
            } else {
                (requestDelayMs - (System.currentTimeMillis() - lastRequestStartedMs))
                    .coerceAtLeast(0L)
            }
        }
        if (delayMs > 0L) delay(delayMs)
        synchronized(this) {
            lastRequestStartedMs = System.currentTimeMillis()
        }

        val request = Request.Builder()
            .url("${baseUrl.trim().trimEnd('/')}$path")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()

        val result = withContext(Dispatchers.IO) {
            try {
                okHttpClient.newCall(request).execute().use { response ->
                    HttpResult(
                        code = response.code,
                        body = response.body?.string().orEmpty(),
                        retryAfterSeconds = parseRetryAfter(response.header("Retry-After"))
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        } ?: return null

        if (result.code == 429 || result.code == 503) {
            val retrySeconds = result.retryAfterSeconds ?: DEFAULT_RETRY_AFTER_SECONDS
            rateLimitedUntilMs = System.currentTimeMillis() + retrySeconds.coerceAtLeast(1L) * 1_000L
        }
        return result
    }

    private fun parseRetryAfter(header: String?): Long? = header
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it in 0..MAX_RETRY_AFTER_SECONDS }

    private fun exactPath(
        track: String,
        artist: String,
        albumName: String?,
        durationSeconds: Int?
    ): String = buildString {
        append("/api/get?track_name=")
        append(encodeQueryValue(track))
        append("&artist_name=")
        append(encodeQueryValue(artist))
        albumName?.takeIf { it.isNotBlank() }?.let {
            append("&album_name=")
            append(encodeQueryValue(it))
        }
        durationSeconds?.let {
            append("&duration=")
            append(it)
        }
    }

    private fun searchPath(track: String, artist: String): String =
        if (artist.isNotBlank()) {
            "/api/search?track_name=${encodeQueryValue(track)}&artist_name=${encodeQueryValue(artist)}"
        } else {
            "/api/search?q=${encodeQueryValue(track)}"
        }

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun buildVariants(
        rawTitle: String,
        rawArtist: String,
        cleanTitle: String,
        cleanArtist: String
    ): List<Pair<String, String>> {
        val strippedTitle = stripArtistPrefix(cleanTitle, cleanArtist)
        val candidates = linkedSetOf<Pair<String, String>>()
        candidates += cleanTitle to cleanArtist
        if (strippedTitle != cleanTitle) {
            candidates += strippedTitle to cleanArtist
        }
        candidates += rawTitle.trim() to rawArtist.trim()
        return candidates.filter { it.first.isNotBlank() }
    }

    private fun stripArtistPrefix(title: String, artist: String): String {
        if (artist.isBlank()) return title
        val prefix = "$artist -"
        return if (title.startsWith(prefix, ignoreCase = true)) {
            title.substring(prefix.length).trim()
        } else {
            title
        }
    }

    private fun scoreRecordMetadata(
        record: JSONObject,
        queryTitle: String,
        queryArtist: String,
        durationSeconds: Int?
    ): Int = scoreCandidateValues(
        trackName = record.optString("trackName").ifBlank { record.optString("name") },
        artistName = record.optString("artistName"),
        albumName = record.optString("albumName"),
        candidateDurationSeconds = record.optDouble("duration", 0.0).roundToInt(),
        hasWordSync = record.optBoolean("hasWordSync", false),
        hasSyncedLyrics = record.optString("syncedLyrics").isNotBlank(),
        hasPlainLyrics = record.optString("plainLyrics").isNotBlank(),
        instrumental = record.optBoolean("instrumental", false),
        queryTitle = queryTitle,
        queryArtist = queryArtist,
        durationSeconds = durationSeconds
    )

    private fun scoreCandidate(
        candidate: SyncedLyrics,
        queryTitle: String,
        queryArtist: String,
        durationSeconds: Int?
    ): Int = scoreCandidateValues(
        trackName = candidate.trackName,
        artistName = candidate.artistName,
        albumName = candidate.albumName,
        candidateDurationSeconds = candidate.durationSeconds,
        hasWordSync = candidate.hasWordSync,
        hasSyncedLyrics = candidate.hasSyncedLyrics,
        hasPlainLyrics = !candidate.plainText.isBlank(),
        instrumental = candidate.instrumental,
        queryTitle = queryTitle,
        queryArtist = queryArtist,
        durationSeconds = durationSeconds
    )

    private fun scoreCandidateValues(
        trackName: String,
        artistName: String,
        albumName: String,
        candidateDurationSeconds: Int,
        hasWordSync: Boolean,
        hasSyncedLyrics: Boolean,
        hasPlainLyrics: Boolean,
        instrumental: Boolean,
        queryTitle: String,
        queryArtist: String,
        durationSeconds: Int?
    ): Int {
        var score = textSimilarity(trackName, queryTitle) * 55 / 100
        if (queryArtist.isNotBlank() && artistName.isNotBlank()) {
            score += textSimilarity(artistName, queryArtist) * 35 / 100
        } else if (queryArtist.isBlank()) {
            score += 10
        }

        score += when {
            hasWordSync -> 35
            hasSyncedLyrics -> 28
            hasPlainLyrics -> 12
            instrumental -> -15
            else -> -25
        }

        val durationDifference = durationDifferenceSeconds(candidateDurationSeconds, durationSeconds)
        score += when {
            durationDifference == null -> 0
            durationDifference <= 2 -> 40
            durationDifference <= 5 -> 25
            durationDifference <= 15 -> 5
            durationDifference > 30 -> -40
            else -> -15
        }

        val normalizedCandidate = normalizeText("$trackName $albumName $artistName")
        val normalizedQuery = normalizeText("$queryTitle $queryArtist")
        val suspiciousTerms = listOf(
            "karaoke", "instrumental version", "8d audio", "nightcore",
            "sped up", "slowed", "reverb", "backing track"
        )
        if (suspiciousTerms.any { it in normalizedCandidate && it !in normalizedQuery }) {
            score -= 30
        }
        return score
    }

    private fun durationDifferenceSeconds(candidateDurationSeconds: Int, durationSeconds: Int?): Int? {
        if (durationSeconds == null || candidateDurationSeconds <= 0) return null
        return abs(candidateDurationSeconds - durationSeconds)
    }

    private fun textSimilarity(left: String, right: String): Int {
        val a = normalizeText(left)
        val b = normalizeText(right)
        if (a.isBlank() || b.isBlank()) return 0
        if (a == b) return 100
        if (a.contains(b) || b.contains(a)) return 85

        val aTokens = a.split(' ').filter { it.isNotBlank() }.toSet()
        val bTokens = b.split(' ').filter { it.isNotBlank() }.toSet()
        if (aTokens.isEmpty() || bTokens.isEmpty()) return 0
        val intersection = aTokens.intersect(bTokens).size
        return (2.0 * intersection / (aTokens.size + bTokens.size) * 100.0).roundToInt()
    }

    private fun normalizeText(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    private fun cacheKey(
        title: String,
        artist: String,
        albumName: String?,
        durationSeconds: Int?
    ): String {
        val durationBucket = durationSeconds?.let { (it / 5) * 5 } ?: 0
        return listOf(
            normalizeText(title),
            normalizeText(artist),
            normalizeText(albumName.orEmpty()),
            durationBucket.toString()
        ).joinToString("|")
    }

    private data class HttpResult(
        val code: Int,
        val body: String,
        val retryAfterSeconds: Long?
    ) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://lrclib.net"
        const val DEFAULT_USER_AGENT = "FrontPorch/1.0 (https://github.com/)"

        private const val DEFAULT_REQUEST_DELAY_MS = 250L
        private const val MAX_DURATION_SECONDS = 3600
        private const val SEARCH_SHORTLIST_SIZE = 3
        private const val EARLY_ACCEPT_SCORE = 85
        private const val GOOD_ENOUGH_SCORE = 85
        private const val MINIMUM_ACCEPT_SCORE = 40
        private const val DEFAULT_RETRY_AFTER_SECONDS = 30L
        private const val MAX_RETRY_AFTER_SECONDS = 3600L
    }
}

internal fun cleanLrcLibLyricsField(value: String): String {
    return value
        .replace(Regex("""\s*\((?i)(official\s+(?:music\s+)?video|music\s+video|official|lyrics?|audio|video|hd|hq|remaster(ed)?|visualizer|live|feat\.?[^)]*)\)"""), "")
        .replace(Regex("""\s*\[(?i)(official\s+(?:music\s+)?video|music\s+video|official|lyrics?|audio|video|hd|hq|remaster(ed)?|visualizer|live|feat\.?[^]]*)\]"""), "")
        .replace(Regex("""(?i)\s*(official|lyrics?|audio|music)\s+video\s*$"""), "")
        .replace(Regex("""(?i)\s+-\s*topic\s*$"""), "")
        .replace(Regex("""(?i)\s*\(topic\)\s*$"""), "")
        .replace(Regex("""(?i)\s+feat\.?\s+.*$"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('-', '|', ':')
        .trim()
}
