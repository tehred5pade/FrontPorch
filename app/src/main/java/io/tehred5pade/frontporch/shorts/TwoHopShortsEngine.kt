package io.tehred5pade.frontporch.shorts

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class UserSubscription(
    val channelUrl: String,
    val channelName: String
)

data class ShortFeedItem(
    val videoId: String,
    val videoUrl: String,
    val title: String,
    val channelName: String,
    val channelUrl: String,
    val thumbnailUrl: String,
    val sourceTier: Int,
    val discoveredVia: String? = null
)

/**
 * Two-hop Shorts discovery store: a weighted pool of creator channels (direct subscriptions,
 * second-hop discoveries from creators the user follows, and liked-neighbor seeds) from which
 * Shorts batches are drawn by weighted random sampling.
 *
 * Dislikes decay the channel weight in the pool (Tier 2 channels with low weight drop out on the
 * first dislike, stronger penalties on repeat), likes boost the channel weight and seed similar
 * creators as Tier 3 neighbors.
 */
class TwoHopShortsEngine(
    private val dao: TwoHopShortsDao,
    private val isEnglishTitle: (String) -> Boolean
) {
    companion object {
        private const val TIER_1_DIRECT_SUB_WEIGHT = 6.0
        private const val TIER_2_SECOND_HOP_WEIGHT = 3.5
        private const val TIER_3_LIKED_NEIGHBOR_WEIGHT = 3.0

        private const val LIKE_WEIGHT_BOOST = 2.5
        private const val COMPLETE_WATCH_BOOST = 1.0
        private const val QUICK_SKIP_DECAY = -0.75
    }

    /**
     * Expands the pool in two hops:
     * 1. Adds the user's direct subscriptions (Tier 1).
     * 2. Inspects a sample of Tier-1 channels' tabs to find the channels
     *    those creators subscribe to / feature, adding them as Tier 2.
     */
    suspend fun refreshSubscriptionPool(userSubscriptions: List<UserSubscription>) = withContext(Dispatchers.IO) {
        if (userSubscriptions.isEmpty()) return@withContext

        // 1. Register direct subscriptions (Tier 1)
        for (sub in userSubscriptions) {
            val existing = dao.getChannel(sub.channelUrl)
            if (existing == null) {
                dao.upsertChannel(
                    PoolChannelEntity(
                        channelUrl = sub.channelUrl,
                        channelName = sub.channelName,
                        sourceTier = 1,
                        poolWeight = TIER_1_DIRECT_SUB_WEIGHT
                    )
                )
            } else if (existing.sourceTier != 1 && existing.dislikeCount == 0) {
                dao.upsertChannel(
                    existing.copy(
                        sourceTier = 1,
                        poolWeight = maxOf(existing.poolWeight, TIER_1_DIRECT_SUB_WEIGHT)
                    )
                )
            }
        }

        // 2. Crawl 3 random direct subscriptions per refresh to discover Tier-2 channels
        val sampleParents = userSubscriptions.shuffled().take(3)
        coroutineScope {
            sampleParents.map { parent ->
                async {
                    val secondHopChannels = fetchChannelsSubscribedByCreator(parent.channelUrl)
                    for (child in secondHopChannels) {
                        // Never overwrite if the user already disliked or configured this channel
                        dao.insertIfAbsent(
                            PoolChannelEntity(
                                channelUrl = child.channelUrl,
                                channelName = child.channelName,
                                sourceTier = 2,
                                discoveredViaChannelUrl = parent.channelUrl,
                                poolWeight = TIER_2_SECOND_HOP_WEIGHT
                            )
                        )
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Builds the next Shorts queue by drawing weighted-random channels from the active pool
     * (Tier 1 direct subs + Tier 2 second-hop subs) and fetching their Shorts tabs.
     */
    suspend fun loadNextShortsBatch(
        userSubscriptions: List<UserSubscription>,
        batchSize: Int = 20
    ): List<ShortFeedItem> = withContext(Dispatchers.IO) {
        refreshSubscriptionPool(userSubscriptions)

        // Allow seen Shorts older than 45 days to re-enter if needed
        dao.pruneSeenOlderThan(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(45))

        val seenIds = dao.getAllSeenIds().toHashSet()
        val excludedUrls = dao.getExcludedChannelUrls().toHashSet()
        val activePool = dao.getActivePoolChannels()

        if (activePool.isEmpty()) {
            Log.w("FRONTPORCH_TWO_HOP", "loadNextShortsBatch: active pool is empty")
            return@withContext emptyList()
        }

        // Draw up to 6 channels weighted by their current poolWeight
        val pickedChannels = sampleWeightedPool(activePool, count = 6)

        val fetched = coroutineScope {
            pickedChannels.map { poolChannel ->
                async { fetchShortsFromChannel(poolChannel) }
            }.awaitAll().flatten()
        }

        val filtered = fetched
            .distinctBy { it.videoId }
            .filter { item ->
                item.videoId.isNotBlank() &&
                    item.videoId !in seenIds &&
                    item.channelUrl !in excludedUrls &&
                    isEnglishTitle(item.title)
            }
            .shuffled()
        Log.d(
            "FRONTPORCH_TWO_HOP",
            "loadNextShortsBatch: fetched=${fetched.size} filtered=${filtered.size} batchSize=$batchSize"
        )

        spaceOutCreators(filtered).take(batchSize)
    }

    // --- User Interaction Hooks ---

    /**
     * Progressively removes a channel from the pool as dislikes accumulate:
     * - 1st dislike: -4.5 (a Tier-2 channel at 3.5 drops to 0 immediately; a Tier-1 channel drops to 1.5)
     * - 2nd dislike: -7.5 (drops remaining Tier-1 channels to 0 and excludes them)
     */
    suspend fun onDislikeShort(item: ShortFeedItem) = withContext(Dispatchers.IO) {
        dao.markSeen(SeenShortEntity(videoId = item.videoId, channelUrl = item.channelUrl))

        val current = dao.getChannel(item.channelUrl)
        val newDislikes = (current?.dislikeCount ?: 0) + 1
        val penalty = when (newDislikes) {
            1 -> -4.5
            2 -> -7.5
            else -> -15.0
        }

        val updatedWeight = ((current?.poolWeight ?: 0.0) + penalty).coerceAtLeast(0.0)
        dao.upsertChannel(
            PoolChannelEntity(
                channelUrl = item.channelUrl,
                channelName = item.channelName,
                sourceTier = current?.sourceTier ?: item.sourceTier,
                discoveredViaChannelUrl = current?.discoveredViaChannelUrl ?: item.discoveredVia,
                poolWeight = updatedWeight,
                dislikeCount = newDislikes
            )
        )
    }

    /**
     * Boosts the liked creator's weight in the pool and also pulls similar creators
     * from that Short's related items as Tier-3 backup seeds (useful when a creator hides subs).
     */
    suspend fun onLikeShort(item: ShortFeedItem) = withContext(Dispatchers.IO) {
        val current = dao.getChannel(item.channelUrl)
        if (current != null) {
            dao.upsertChannel(
                current.copy(
                    poolWeight = (current.poolWeight + LIKE_WEIGHT_BOOST).coerceAtMost(20.0)
                )
            )
        }

        // Optional fallback: add related Shorts creators in case Tier-1 channels hide their subs
        val relatedCreators = fetchRelatedCreatorsFromShort(item.videoUrl)
        for (creator in relatedCreators) {
            dao.insertIfAbsent(
                PoolChannelEntity(
                    channelUrl = creator.channelUrl,
                    channelName = creator.channelName,
                    sourceTier = 3,
                    discoveredViaChannelUrl = item.channelName,
                    poolWeight = TIER_3_LIKED_NEIGHBOR_WEIGHT
                )
            )
        }
    }

    suspend fun onShortWatched(item: ShortFeedItem, watchedRatio: Float) = withContext(Dispatchers.IO) {
        dao.markSeen(SeenShortEntity(videoId = item.videoId, channelUrl = item.channelUrl))
        val current = dao.getChannel(item.channelUrl) ?: return@withContext

        val delta = when {
            watchedRatio >= 0.85f -> COMPLETE_WATCH_BOOST
            watchedRatio < 0.15f -> QUICK_SKIP_DECAY
            else -> 0.0
        }
        if (delta != 0.0) {
            dao.upsertChannel(
                current.copy(poolWeight = (current.poolWeight + delta).coerceIn(0.0, 20.0))
            )
        }
    }

    // --- NewPipeExtractor Helpers ---

    /**
     * Extracts channels that a subscribed creator publicly follows or features
     * on their channel tabs (where YouTube keeps the followed/featured channel shelves).
     */
    private fun fetchChannelsSubscribedByCreator(parentChannelUrl: String): List<UserSubscription> {
        return try {
            val youtube = ServiceList.YouTube
            val normalizedParent = toChannelUrl(parentChannelUrl)
            val channelInfo = ChannelInfo.getInfo(youtube, normalizedParent)

            channelInfo.tabs
                .flatMap { tab ->
                    runCatching {
                        ChannelTabInfo.getInfo(youtube, tab).relatedItems
                    }.getOrDefault(emptyList())
                }
                .filterIsInstance<ChannelInfoItem>()
                .filter { it.url.isNotBlank() && it.url != normalizedParent }
                .map { UserSubscription(channelUrl = it.url, channelName = it.name.orEmpty()) }
                .distinctBy { it.channelUrl }
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.w("FRONTPORCH_TWO_HOP", "Tier-2 channel crawl failed for $parentChannelUrl: ${t.message}")
            emptyList()
        }
    }

    private fun fetchShortsFromChannel(poolChannel: PoolChannelEntity): List<ShortFeedItem> {
        return try {
            val youtube = ServiceList.YouTube
            val channelInfo = ChannelInfo.getInfo(youtube, toChannelUrl(poolChannel.channelUrl))
            val shortsTab = channelInfo.tabs.firstOrNull { tab ->
                tab.contentFilters.contains(ChannelTabs.SHORTS)
            } ?: return emptyList()

            val tabInfo = ChannelTabInfo.getInfo(youtube, shortsTab)
            tabInfo.relatedItems
                .filterIsInstance<StreamInfoItem>()
                // NewPipeExtractor returns unknown duration (-1) for some YouTube reel items
                .filter { it.isShortFormContent || it.duration <= 60L || it.url.contains("/shorts/") }
                .take(8)
                .map { stream ->
                    ShortFeedItem(
                        videoId = extractVideoId(stream.url),
                        videoUrl = stream.url,
                        title = stream.name.orEmpty(),
                        channelName = stream.uploaderName ?: poolChannel.channelName,
                        channelUrl = stream.uploaderUrl ?: poolChannel.channelUrl,
                        thumbnailUrl = stream.thumbnails.maxByOrNull { it.width }?.url.orEmpty(),
                        sourceTier = poolChannel.sourceTier,
                        discoveredVia = poolChannel.discoveredViaChannelUrl
                    )
                }
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.w("FRONTPORCH_TWO_HOP", "fetchShortsFromChannel failed for ${poolChannel.channelUrl}: ${t.message}")
            emptyList()
        }
    }

    private fun fetchRelatedCreatorsFromShort(shortUrl: String): List<UserSubscription> {
        return try {
            val info = StreamInfo.getInfo(ServiceList.YouTube, shortUrl)
            info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.isShortFormContent || it.duration <= 60L || it.url.contains("/shorts/") }
                .mapNotNull { stream ->
                    val url = stream.uploaderUrl.orEmpty()
                    val name = stream.uploaderName.orEmpty()
                    if (url.isNotBlank() && name.isNotBlank()) UserSubscription(url, name) else null
                }
                .distinctBy { it.channelUrl }
                .take(5)
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.w("FRONTPORCH_TWO_HOP", "Related creator fetch failed for $shortUrl: ${t.message}")
            emptyList()
        }
    }

    private fun sampleWeightedPool(
        pool: List<PoolChannelEntity>,
        count: Int
    ): List<PoolChannelEntity> {
        if (pool.size <= count) return pool.shuffled()
        val remaining = pool.toMutableList()
        val chosen = mutableListOf<PoolChannelEntity>()

        repeat(count) {
            if (remaining.isEmpty()) return@repeat
            val totalWeight = remaining.sumOf { it.poolWeight.coerceAtLeast(0.0) }
            if (totalWeight <= 0.0) return@repeat

            var roll = Random.nextDouble(totalWeight)
            var pickedIndex = 0
            for (i in remaining.indices) {
                roll -= remaining[i].poolWeight
                if (roll <= 0.0) {
                    pickedIndex = i
                    break
                }
            }
            chosen += remaining.removeAt(pickedIndex)
        }
        return chosen
    }

    private fun spaceOutCreators(items: List<ShortFeedItem>): List<ShortFeedItem> {
        val remaining = items.toMutableList()
        val spaced = mutableListOf<ShortFeedItem>()
        var previousChannel = ""

        while (remaining.isNotEmpty()) {
            val nextIdx = remaining.indexOfFirst { it.channelUrl != previousChannel }
                .takeIf { it >= 0 } ?: 0
            val next = remaining.removeAt(nextIdx)
            spaced += next
            previousChannel = next.channelUrl
        }
        return spaced
    }

    /** NewPipe's YouTube extractor only accepts full channel URLs, not bare "UC..." ids. */
    private fun toChannelUrl(channelKey: String): String =
        if (channelKey.startsWith("http://") || channelKey.startsWith("https://")) {
            channelKey
        } else {
            "https://www.youtube.com/channel/$channelKey"
        }

    private fun extractVideoId(url: String): String {
        val shortsMatch = Regex("/shorts/([a-zA-Z0-9_-]{11})").find(url)
        if (shortsMatch != null) return shortsMatch.groupValues[1]
        val watchMatch = Regex("[?&]v=([a-zA-Z0-9_-]{11})").find(url)
        if (watchMatch != null) return watchMatch.groupValues[1]
        return url.substringAfterLast("/").substringBefore("?")
    }
}
