package io.tehred5pade.frontporch.data.innertube

import io.tehred5pade.frontporch.ui.models.ShortItem

/**
 * One page of a channel's Shorts tab plus the token needed to read the next page.
 * [success] is false for network/HTTP failures so callers can retry later instead of
 * treating the channel as permanently exhausted.
 */
data class ShortsChannelPage(
    val items: List<ShortItem>,
    val nextContinuation: String?,
    val success: Boolean = true
)

/**
 * The subset of InnerTube calls the recommendation engine needs. Keeping this as an interface
 * lets the feed logic be tested with a deterministic source instead of live network calls.
 */
interface ShortsFeedSource {
    /**
     * Reads a channel's Shorts tab. [limit] lets the feed request a larger pool for channels the
     * user has liked while keeping ordinary subscriptions and one-hop channels bounded.
     */
    suspend fun fetchChannelShorts(
        channelId: String,
        channelName: String,
        limit: Int = DEFAULT_CHANNEL_SHORT_LIMIT
    ): List<DatedShortItem>

    /**
     * Reads one page of a channel's Shorts tab. Pass `null` for the first page, then the
     * token from the previous page. Pagination is what keeps the feed scrolling instead of
     * repeatedly returning the same first page.
     *
     * The default implementation keeps lightweight test sources working with a single page.
     */
    suspend fun fetchChannelShortsPage(
        channelId: String,
        channelName: String,
        continuation: String?
    ): ShortsChannelPage {
        if (continuation != null) return ShortsChannelPage(emptyList(), null)
        val items = fetchChannelShorts(channelId, channelName).map { it.item }
        return ShortsChannelPage(items, nextContinuation = null)
    }

    companion object {
        const val DEFAULT_CHANNEL_SHORT_LIMIT = 16
    }

    suspend fun fetchReelSequence(
        seedVideoId: String?,
        continuation: String?,
        visitorData: String?,
        preferredAudioLanguage: String,
        /**
         * Base64 sequenceParams blob captured from the reelWatchEndpoint that
         * surfaced the seed (search/channel context). When null, the seed
         * videoId alone is used to construct a minimal sequence context.
         */
        sequenceParams: String? = null
    ): Pair<List<ShortItem>, String?>

    suspend fun searchShortsByQuery(
        query: String,
        visitorData: String?,
        paramsOverride: String?,
        preferredAudioLanguage: String
    ): Result<List<ShortItem>>

    /** Channels actually linked from a channel's "Channels"/"Following" tab: (id, name). */
    suspend fun fetchFollowedChannels(channelId: String): List<Pair<String, String>> = emptyList()


    /** Related creators discovered from a liked Short: (id, name). */
    suspend fun fetchRelatedCreators(videoId: String): List<Pair<String, String>> = emptyList()
}
