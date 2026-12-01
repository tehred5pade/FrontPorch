package io.tehred5pade.frontporch.data.innertube

import io.tehred5pade.frontporch.ui.models.ShortItem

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

    companion object {
        const val DEFAULT_CHANNEL_SHORT_LIMIT = 16
    }

    suspend fun fetchReelSequence(
        seedVideoId: String?,
        continuation: String?,
        visitorData: String?,
        preferredAudioLanguage: String
    ): Pair<List<ShortItem>, String?>

    suspend fun searchShortsByQuery(
        query: String,
        visitorData: String?,
        paramsOverride: String?,
        preferredAudioLanguage: String
    ): Result<List<ShortItem>>

    /** Channels actually linked from a channel's "Channels"/"Following" tab: (id, name). */
    suspend fun fetchFollowedChannels(channelId: String): List<Pair<String, String>> = emptyList()
}
