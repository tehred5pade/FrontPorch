package io.tehred5pade.frontporch.data.util

/**
 * YouTube Shorts audio handling.
 *
 * YouTube labels creator-owned audio differently from named tracks: creator originals show up
 * as "Original Sound - @Handle" (or "Sound by @Handle") while Shorts that use a real track keep
 * the track title (e.g. "Midnight City").
 *
 * The label shown to the user, the "find Shorts with this audio" search query, and the original
 * audio detection all funnel through this object so they can never drift apart again.
 */
object ShortsAudio {

    const val ORIGINAL_SOUND_LABEL = "Original Sound"

    /** True when the label describes creator-owned audio instead of a named track. */
    fun isOriginalAudio(audioTitle: String?): Boolean {
        val clean = audioTitle?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return clean.contains(ORIGINAL_SOUND_LABEL, ignoreCase = true) ||
            clean.startsWith("sound by", ignoreCase = true)
    }

    /**
     * True until the real audio has been resolved for a Short.
     *
     * A missing title is the obvious case, but the feed extractor can also hand back the Short's
     * own title (or a generic creator-original label) as if it were the track. Both must still be
     * resolved against the audio-pivot panel so a song clip is never shown as "Original Sound".
     */
    fun needsResolution(audioTitle: String?, shortTitle: String?): Boolean {
        val clean = audioTitle?.trim().orEmpty()
        if (clean.isEmpty() || isOriginalAudio(clean)) return true
        val short = shortTitle?.trim().orEmpty()
        return short.isNotEmpty() && clean.equals(short, ignoreCase = true)
    }

    /**
     * Creator handle that owns an original-audio label such as
     * "Original Sound - @Creator" or "Sound by @Artist".
     *
     * Original audio belongs to that creator, so the creator's Shorts are the same-audio
     * candidates. Returns null when the label carries no usable handle.
     */
    fun originalAudioCreator(audioTitle: String?): String? {
        val clean = audioTitle?.trim().orEmpty()
        if (clean.isEmpty() || !isOriginalAudio(clean)) return null
        // Drop the "Original Sound" / "Sound by" label words and everything before the handle.
        val afterLabel = clean
            .replace(Regex("^\\s*original\\s+sound", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\s*sound\\s+by", RegexOption.IGNORE_CASE), "")
            .trim()
            .removePrefix("@")
            .trim()
        val handle = afterLabel.split(Regex("[^A-Za-z0-9_]+"))
            .filter { it.isNotBlank() }
            .firstOrNull()
            ?.trim()
            .orEmpty()
        return handle.takeIf { it.isNotEmpty() }
    }

    /**
     * Shorts search query that surfaces Shorts using the same audio as [audioTitle].
     *
     * Named tracks ("Midnight City") are searched by track so Shorts from any creator using
     * that song are returned. Original audio is searched by the owning creator, since their
     * Shorts are the ones carrying that audio.
     */
    fun buildAudioSearchQuery(audioTitle: String?): String {
        val clean = (audioTitle ?: "").trim().trim('"').trim()
        if (clean.isEmpty()) return "shorts"
        val query: String = if (isOriginalAudio(clean)) {
            originalAudioCreator(clean) ?: clean
        } else {
            // Resolved pivots look like "Track • Artist"; only the track belongs in the query.
            clean.substringBefore(" • ").trim()
        }
        return "${query.trim()} #shorts".trim()
    }

    /**
     * Audio label for display. Falls back to the generic creator-original label only when the
     * source never exposed a usable audio title.
     */
    fun displayAudioTitle(audioTitle: String?, channelTitle: String?): String {
        audioTitle?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        val channel = channelTitle?.trim()?.ifBlank { "Creator" }.orEmpty()
        return "${ORIGINAL_SOUND_LABEL} - $channel"
    }
}
