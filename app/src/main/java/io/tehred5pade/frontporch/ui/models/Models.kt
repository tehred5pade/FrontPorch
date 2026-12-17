package io.tehred5pade.frontporch.ui.models

import io.tehred5pade.frontporch.ResolvedStream
import io.tehred5pade.frontporch.data.innertube.CaptionTrack

data class VideoItem(
    val id: String,
    val title: String,
    val channelTitle: String,
    val channelId: String,
    val thumbnailUrl: String,
    val viewCountText: String,
    val publishedText: String,
    val durationText: String,
    val isWatched: Boolean = false,
    val localUri: String? = null
)

data class ShortItem(
    val id: String,
    val title: String,
    val channelTitle: String = "YouTube Creator",
    val videoUrl: String = "",
    val likesCount: String = "",
    val resolvedStream: ResolvedStream? = null,
    val resolvedCaptions: List<CaptionTrack> = emptyList(),
    val channelId: String = "",
    /** Runtime in seconds. 0 means YouTube did not expose a length for this item. */
    val durationSeconds: Int = 0,
    /**
     * True when the source explicitly identified the item as short-form (reel endpoint,
     * channel Shorts tab, or reel watch sequence). Shorts validity accepts this as an
     * alternative to a measured duration.
     */
    val isShortForm: Boolean = false,
    val audioTrackTitle: String? = null,
    /** "1.8M views" style overlay text from the pivot grid, used to rank same-audio Shorts. */
    val overlayViews: String? = null,
    /**
     * Base64 `sequenceParams` blob from the reelWatchEndpoint that surfaced this
     * Short. Passing it to reel_watch_sequence continues the exact queue context
     * (search/channel) the Short came from; null for items from other sources.
     */
    val reelSequenceParams: String? = null,
    /**
     * True when this item came from reel_watch_sequence. Those entries carry no
     * channel identity (the reel overlay has no byline), so they arrive with a
     * placeholder channel; feed gates exempt them from the placeholder-creator
     * rejection only — identity is enriched lazily once playing.
     */
    val fromReelSequence: Boolean = false,
    /** Normalized/source seed query or topic that surfaced this Short. */
    val seedTopic: String? = null,
    /** Anchor videoId whose reel_watch_sequence chain produced this Short. */
    val reelAnchorId: String? = null
)

data class CommentItem(
    val author: String,
    val text: String,
    val likes: String,
    val timestamp: String
)
