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

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        var value = raw.lowercase(Locale.US)
        value = value.replace(bracketDecor, " ")
        value = value.replace(featureTail, " ")
        value = value.replace(channelTail, " ")
        value = value.replace(trailingDecor, " ")
        return value.replace(nonAlphanumeric, " ").trim()
    }

    /** Trailing words that describe a version of a song, not a different song. */
    private val versionTailTokens = setOf(
        "live", "acoustic", "unplugged", "remix", "remixed", "remaster", "remastered",
        "karaoke", "instrumental", "cover", "version", "slowed", "sped", "nightcore",
        "reverb", "loop", "8d"
    )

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
            val parts = core.split(dashSplit)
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
        while (tokens.size > 1 && tokens.last() in versionTailTokens) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(" ")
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
