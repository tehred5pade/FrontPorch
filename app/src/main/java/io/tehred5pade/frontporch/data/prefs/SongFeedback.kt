package io.tehred5pade.frontporch.data.prefs

import java.util.Locale

/**
 * Normalizes song titles/artists so a like or dislike still matches when YouTube returns the
 * same track with different decoration ("Official Video", "[Lyrics]", "feat. X", punctuation,
 * casing). Feedback is persisted as normalized keys, but entries written by older builds are
 * plain titles and are normalized on read as well.
 */
object SongFeedback {
    private val bracketDecor = Regex("""[\(\[\{][^\)\]\}]*[\)\]\}]""")
    private val trailingDecor = Regex(
        """(?i)(?<=\S)\s*[-–—|:]?\s*(official\s+(music\s+)?(video|audio|visualizer)|lyrics?\s+video|lyric\s+video|official\s+lyric\s+video|official\s+audio|audio|visualizer|hd|hq|4k)\s*$"""
    )
    private val featureTail = Regex("""(?i)\s+(feat\.?|ft\.?|featuring)\s+.*$""")
    private val channelTail = Regex("""(?i)(?<=\S)\s*[-–—]\s*(topic|vevo|official artist channel)\s*$""")
    private val nonAlphanumeric = Regex("""[^a-z0-9]+""")
    private val dashSplit = Regex("""\s+[-–—]\s+""")
    // Broader title/artist separators used by real video titles
    // ("Artist - Title", "Title | Artist", "Artist: Title", "Title by Artist").
    // Only ever used to strip a side that actually matches the artist, so
    // titles containing these words ("Stand By Me") are unaffected.
    private val titlePartSplit = Regex("""\s+(?:[-–—|:]+|by)\s+|\s*:\s*""", RegexOption.IGNORE_CASE)

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        var value = raw.lowercase(Locale.US)
        value = value.replace(bracketDecor, " ")
        value = value.replace(featureTail, " ")
        value = value.replace(channelTail, " ")
        value = value.replace(trailingDecor, " ")
        return value.replace(nonAlphanumeric, " ").trim()
    }

    /**
     * Words that describe a version of a song, not a different song. Used both as trailing
     * words and as the start of a trailing version segment ("- Live at Wembley",
     * "- Remastered 2009", "Live in Concert"): everything from the first such word onward
     * is cut, because real-world variant titles keep adding words after it.
     */
    private val versionTailTokens = setOf(
        "live", "acoustic", "unplugged", "remix", "remixed", "remaster", "remastered",
        "karaoke", "instrumental", "cover", "version", "slowed", "sped", "nightcore",
        "reverb", "loop", "8d", "session", "concert"
    )

    /**
     * Strong version markers that start a trailing version segment wherever they appear
     * after the first word. Deliberately narrower than [versionTailTokens]: "cover",
     * "session" and "concert" are legitimate title words mid-title ("Under Cover of
     * Darkness"), so those only strip when trailing, never truncate the title.
     */
    private val versionCutTokens = setOf(
        "live", "acoustic", "unplugged", "remix", "remixed", "remaster", "remastered",
        "karaoke", "instrumental", "slowed", "sped", "nightcore"
    )

    private val trailingYearToken = Regex("""(19|20)\d\d""")

    /**
     * Canonical identity of the underlying song, ignoring who performs it.
     *
     * Unlike [normalize] applied to "title artist", two entries for the same
     * song by different singers ("Hallelujah" by Leonard Cohen and by
     * Pentatonix), or different versions of it (live/acoustic/remix), map to
     * the same key. Radio uses this so a queue contains different songs, not
     * several versions of one song. Two different songs that merely share a
     * title also collide — for radio variety that trade-off is intended.
     *
     * [artist] (a channel name for YouTube results) disambiguates the common
     * "Artist - Title" / "Title - Artist" video-title formats.
     */
    fun songTitleKey(title: String, artist: String? = null): String {
        if (title.isBlank()) return ""
        var core = title.trim()

        val artistTokens = normalize(artist.orEmpty())
            .split(" ")
            .filter { it.isNotBlank() }
            .toSet()
        if (artistTokens.isNotEmpty()) {
            val parts = core.split(titlePartSplit)
            if (parts.size >= 2) {
                fun matchesArtist(side: String): Boolean {
                    val sideTokens = normalize(side)
                        .split(" ")
                        .filter { it.isNotBlank() }
                    if (sideTokens.isEmpty()) return false
                    // Glued channel names ("TheWeekndVEVO") vs a spaced title
                    // side ("The Weeknd"): compare the joined token strings.
                    val sideJoined = sideTokens.joinToString("")
                    val artistJoined = artistTokens.joinToString("")
                    if (sideJoined.length >= 6 && artistJoined.length >= 6 &&
                        (artistJoined.startsWith(sideJoined) || sideJoined.startsWith(artistJoined))
                    ) {
                        return true
                    }
                    // Every token of the side must match an artist token
                    // (prefix/containment covers channels like "AdeleVEVO").
                    return sideTokens.all { token ->
                        artistTokens.any { artistToken ->
                            artistToken == token ||
                                (token.length >= 4 && artistToken.contains(token)) ||
                                (artistToken.length >= 4 && token.contains(artistToken))
                        }
                    }
                }
                core = when {
                    matchesArtist(parts.first()) -> parts.drop(1).joinToString(" - ")
                    matchesArtist(parts.last()) -> parts.first()
                    else -> core
                }
            }
        }

        val tokens = normalize(core)
            .split(" ")
            .filter { it.isNotBlank() }
            .toMutableList()
        // Strip a glued or bare artist prefix/suffix with no separator at all
        // ("Harry Styles Golden", "Golden HarryStylesVEVO"): compare joined
        // token runs against the joined artist channel name (VEVO/Topic
        // suffixes removed) and drop a matching run at either edge.
        if (artistTokens.isNotEmpty()) {
            val joinedArtist = artistTokens.joinToString("")
            val artistVariants = listOf(
                joinedArtist,
                joinedArtist.removeSuffix("vevo"),
                joinedArtist.removeSuffix("topic"),
                joinedArtist.removeSuffix("officialartistchannel"),
                joinedArtist + "vevo",
                joinedArtist + "topic"
            ).filter { it.isNotBlank() }.toSet()
            fun edgeRunLength(fromStart: Boolean): Int {
                val maxRun = minOf(3, tokens.size - 1)
                for (run in maxRun downTo 1) {
                    val joined = if (fromStart) tokens.take(run).joinToString("") else tokens.takeLast(run).joinToString("")
                    if (joined in artistVariants) return run
                }
                return 0
            }
            repeat(edgeRunLength(fromStart = true)) {
                if (tokens.size > 1) tokens.removeAt(0)
            }
            repeat(edgeRunLength(fromStart = false)) {
                if (tokens.size > 1) tokens.removeAt(tokens.lastIndex)
            }
        }
        // Cut at the first version word ("Song - Live at Wembley", "Song Live in Concert",
        // "Song - Remastered 2009" all become "song"). Trailing-only stripping missed every
        // variant with words after the version word, letting radio replay the same song in
        // live/acoustic/remastered form. A leading version word is part of the title itself
        // ("Live Forever", "Concert ...") and is kept.
        val versionIndex = tokens.indexOfFirst { it in versionCutTokens }
        if (versionIndex > 0) {
            while (tokens.size > versionIndex) tokens.removeAt(tokens.lastIndex)
        }
        while (tokens.size > 1 && tokens.last() in versionTailTokens) {
            tokens.removeAt(tokens.lastIndex)
        }
        // "Song 2011" / "Song - 2011 Remaster" leftovers: a trailing release year is not
        // part of the song's identity either.
        while (tokens.size > 1 && trailingYearToken.matches(tokens.last())) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(" ")
    }

    /**
     * Every canonical title key [title] may produce, for cross-format dedupe.
     *
     * [songTitleKey] alone misses real-world pairs: a stored played title is a bare
     * YouTube title ("Artist - Title (Official Video)") with no separate artist field,
     * so its no-artist key is "artist title" while the same song resolved through
     * search keys to just "title" — and radio re-queued different versions of songs
     * already heard. Candidates therefore include the with-artist key, the no-artist
     * key, and each dash-separated side (either side may be the song title).
     * Two entries are the same song when their candidate sets intersect. Composite
     * storage entries ("title artist|yt:VIDEOID") have the id suffix stripped first.
     */
    fun titleKeyCandidates(title: String, artist: String? = null): Set<String> {
        if (title.isBlank()) return emptySet()
        val cleanTitle = title.substringBefore('|').trim().ifBlank { title }
        val result = mutableSetOf<String>()
        fun add(key: String) {
            if (key.isNotBlank()) result += key
        }
        add(songTitleKey(cleanTitle, artist))
        add(songTitleKey(cleanTitle))
        val artistNorm = normalize(artist.orEmpty())
        cleanTitle.split(titlePartSplit).forEach { side ->
            val trimmed = side.trim()
            if (trimmed.isBlank()) return@forEach
            // Never let the artist's own name become a blocking key: sharing
            // only an artist side ("Title - Some Artist" vs another song by
            // Some Artist) must not block a different title.
            val sideNorm = normalize(trimmed)
            if (artistNorm.isNotBlank() && (sideNorm == artistNorm || artistNorm.contains(sideNorm))) {
                return@forEach
            }
            add(songTitleKey(trimmed, artist))
            add(songTitleKey(trimmed))
        }
        return result
    }

    /**
     * True when [title] names a version (live/acoustic/remix/…) rather than the plain song,
     * e.g. "Song (Live)", "Artist - Song (Official Live Video)". Used to prefer the studio
     * recording when picking a search result. A leading version word ("Live Forever") is
     * part of the title and does not count.
     */
    fun isVersionVariant(title: String): Boolean {
        val rawTokens = title.lowercase(Locale.US)
            .split(nonAlphanumeric)
            .filter { it.isNotBlank() }
        return rawTokens.drop(1).any { it in versionCutTokens }
    }

    private fun candidateKeys(title: String, artist: String?): List<String> {
        val result = mutableListOf<String>()
        val cleanTitle = normalize(title)
        if (cleanTitle.isNotBlank()) result += cleanTitle
        val cleanArtist = normalize(artist.orEmpty())
        if (cleanArtist.isNotBlank()) {
            result += "$cleanTitle $cleanArtist".trim()
            result += "$cleanArtist $cleanTitle".trim()
        } else {
            // Handle "Artist - Title" when the artist field is missing.
            val dashParts = title.split(dashSplit, limit = 2)
                .map { normalize(it) }
                .filter { it.isNotBlank() }
            if (dashParts.size == 2) {
                result += dashParts[0]
                result += dashParts[1]
                result += "${dashParts[1]} ${dashParts[0]}"
            }
        }
        return result.distinct()
    }

    /** Normalized keys used for matching (includes a video-id key when available). */
    fun keys(title: String, artist: String? = null, videoId: String? = null): Set<String> {
        val result = candidateKeys(title, artist).toMutableSet()
        if (!videoId.isNullOrBlank()) {
            result += "yt:${videoId.trim().lowercase(Locale.US)}"
        }
        return result
    }

    /**
     * Keys persisted for a like/dislike. A song with a known video id is stored as a single
     * composite entry ("title artist|yt:VIDEOID") so removing the feedback via a title-only row
     * (which does not know the resolved video id) also drops the video id, instead of leaving an
     * orphaned video-id key that would keep blocking the song during playback.
     */
    fun storageKeys(title: String, artist: String? = null, videoId: String? = null): Set<String> {
        val cleanTitle = normalize(title)
        val cleanArtist = normalize(artist.orEmpty())
        val base = when {
            cleanTitle.isBlank() -> ""
            cleanArtist.isBlank() -> cleanTitle
            else -> "$cleanTitle $cleanArtist"
        }
        if (base.isBlank()) return emptySet()
        return if (!videoId.isNullOrBlank()) {
            setOf("$base|yt:${videoId.trim().lowercase(Locale.US)}")
        } else {
            setOf(base)
        }
    }

    fun entryMatches(entry: String, title: String, artist: String? = null, videoId: String? = null): Boolean {
        val trimmed = entry.trim()
        if (trimmed.isBlank()) return false

        // Split composite entries into the title part and an optional stored video id.
        var titlePart = trimmed
        var storedVideoId: String? = null
        val separator = trimmed.lastIndexOf('|')
        if (separator >= 0) {
            val suffix = trimmed.substring(separator + 1)
            if (suffix.startsWith("yt:", ignoreCase = true)) {
                titlePart = trimmed.substring(0, separator)
                storedVideoId = suffix.substringAfter(':').trim()
            }
        }

        if (titlePart.startsWith("yt:", ignoreCase = true)) {
            // Legacy stand-alone video-id entry.
            val storedId = titlePart.substringAfter(':').trim()
            return storedId.isNotBlank() && !videoId.isNullOrBlank() &&
                storedId.equals(videoId.trim(), ignoreCase = true)
        }

        val normalized = normalize(titlePart)
        if (normalized.isNotBlank() && normalized in candidateKeys(title, artist)) return true

        return !storedVideoId.isNullOrBlank() && !videoId.isNullOrBlank() &&
            storedVideoId.equals(videoId.trim(), ignoreCase = true)
    }

    /** Readable labels for prompts: strips the video-id suffix and drops id-only entries. */
    fun promptText(entries: Set<String>): Set<String> = entries.mapNotNull { entry ->
        val part = entry.substringBefore('|').trim()
        if (part.isBlank() || part.startsWith("yt:", ignoreCase = true)) null else part
    }.toSet()

    fun matchesAny(entries: Set<String>, title: String, artist: String? = null, videoId: String? = null): Boolean =
        entries.isNotEmpty() && entries.any { entryMatches(it, title, artist, videoId) }

    fun isDisliked(disliked: Set<String>, title: String, artist: String? = null, videoId: String? = null): Boolean =
        matchesAny(disliked, title, artist, videoId)

    fun isLiked(liked: Set<String>, title: String, artist: String? = null, videoId: String? = null): Boolean =
        matchesAny(liked, title, artist, videoId)

    /** Human-readable label for prompts and UI. */
    fun displayLabel(title: String, artist: String? = null): String =
        listOf(title.trim(), artist.orEmpty().trim()).filter { it.isNotBlank() }.joinToString(" ")
}
