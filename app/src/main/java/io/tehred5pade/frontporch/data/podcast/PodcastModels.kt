package io.tehred5pade.frontporch.data.podcast

/** Media type advertised by a podcast's RSS enclosures. */
enum class PodcastMediaType {
    AUDIO,
    VIDEO,
    MIXED,
    UNKNOWN;

    companion object {
        fun fromStored(value: String): PodcastMediaType =
            runCatching { valueOf(value) }.getOrDefault(UNKNOWN)

        fun fromMimeType(mimeType: String): PodcastMediaType = when {
            mimeType.startsWith("video/", ignoreCase = true) -> VIDEO
            mimeType.startsWith("audio/", ignoreCase = true) -> AUDIO
            else -> UNKNOWN
        }
    }
}

/** User-facing filter used by both podcast search and the subscribed episode list. */
enum class PodcastMediaFilter(val label: String) {
    ALL("All"),
    AUDIO_ONLY("Audio only"),
    VIDEO_ONLY("Video only");

    fun matches(type: PodcastMediaType): Boolean = when (this) {
        ALL -> true
        AUDIO_ONLY -> type == PodcastMediaType.AUDIO || type == PodcastMediaType.MIXED
        VIDEO_ONLY -> type == PodcastMediaType.VIDEO || type == PodcastMediaType.MIXED
    }
}

data class PodcastSearchResult(
    val id: String,
    val title: String,
    val author: String,
    val artworkUrl: String,
    val feedUrl: String,
    val description: String,
    val genre: String,
    val mediaType: PodcastMediaType = PodcastMediaType.UNKNOWN
)

data class PodcastEpisode(
    val id: String,
    val podcastId: String,
    val podcastTitle: String,
    val title: String,
    val description: String,
    val publishedAt: Long,
    val durationMs: Long,
    val mediaUrl: String,
    val mimeType: String,
    val artworkUrl: String
) {
    val mediaType: PodcastMediaType
        get() = PodcastMediaType.fromMimeType(mimeType)
}
