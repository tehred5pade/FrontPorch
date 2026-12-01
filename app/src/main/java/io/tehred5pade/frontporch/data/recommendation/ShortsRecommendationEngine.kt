package io.tehred5pade.frontporch.data.recommendation

import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.innertube.ShortsFeedSource
import io.tehred5pade.frontporch.data.local.RecommendationDao
import io.tehred5pade.frontporch.data.local.SeenShortEntity
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.prefs.ShortRepeatCooldown
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.util.ShortsLanguageFilter
import io.tehred5pade.frontporch.data.util.SlopAndClickbaitFilter
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Deliberately bounded Shorts feed.
 *
 * The only sources are:
 *  1. Channels the user is subscribed to.
 *  2. Channels the user has liked (a larger pool is requested for these).
 *  3. A single hop out from a liked channel: channels linked from its "Channels"/"Following"
 *     tab. Channels linked from those one-hop channels are never fetched.
 *
 * A channel is blocked only after two dislikes with no Like on that channel. A Like at any point
 * keeps the channel in scope. A liked/disliked Short itself is still excluded from every batch.
 */
class ShortsRecommendationEngine(
    private val recommendationDao: RecommendationDao,
    private val subscriptionDao: SubscriptionDao,
    private val shortsService: ShortsFeedSource,
    private val logFeed: (String) -> Unit = {}
) {
    companion object {
        const val WATCH_COMPLETE_PERCENT = 85.0

        private const val FEEDBACK_LIKE = "LIKE"
        private const val FEEDBACK_DISLIKE = "DISLIKE"

        /** Keep discovery bounded when a user follows or likes many channels. */
        private const val MAX_SUBSCRIBED_CHANNELS = 24
        private const val MAX_LIKED_CHANNELS = 24
        private const val MAX_LIKED_HOP_SEEDS = 12
        private const val MAX_ONE_HOP_CHANNELS_PER_LIKE = 8
        private const val MAX_ONE_HOP_CHANNELS = 60

        private const val SUBSCRIBED_FETCH_LIMIT = 16
        private const val LIKED_FETCH_LIMIT = 40
        private const val ONE_HOP_FETCH_LIMIT = 8

        private const val SEEN_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
        private const val MAX_MIX_ITEMS = 256
    }

    private data class ChannelCandidate(
        val id: String,
        val name: String,
        val subscribed: Boolean,
        val liked: Boolean,
        val oneHop: Boolean
    ) {
        val fetchLimit: Int
            get() = when {
                liked -> LIKED_FETCH_LIMIT
                oneHop -> ONE_HOP_FETCH_LIMIT
                else -> SUBSCRIBED_FETCH_LIMIT
            }
    }

    private data class ChannelFetch(
        val channel: ChannelCandidate,
        val items: List<ShortItem>
    )

    private data class ChannelFeedback(
        val likedChannelIds: Set<String>,
        val likedChannelNames: Map<String, String>,
        val blockedChannelIds: Set<String>
    )

    private val poolMutex = Mutex()
    private val candidatePool = mutableListOf<ShortItem>()

    /** Cached one-hop channels, invalidated when liked/blocked/direct channel sets change. */
    private val oneHopChannels = LinkedHashMap<String, String>()
    private var oneHopSignature: String? = null

    suspend fun fetchNextShorts(
        existingIds: Set<String>,
        lastChannelId: String?,
        count: Int,
        settings: UserSettings,
        visitorData: String?
    ): List<ShortItem> = withContext(Dispatchers.IO) {
        if (count <= 0) return@withContext emptyList()

        poolMutex.withLock {
            val seenIds = recommendationDao.getAllSeenIds().toHashSet()
            val now = System.currentTimeMillis()
            val feedback = readChannelFeedback(settings)

            // Keep seen items in the pool too. They are only handed out as a last resort
            // below, but caching them avoids re-fetching every channel when the unseen
            // backlog runs dry.
            val keep = candidatePool.filter { item ->
                item.id !in existingIds &&
                    isAllowed(item, settings, feedback.blockedChannelIds)
            }
            candidatePool.clear()
            candidatePool.addAll(keep)

            if (candidatePool.size < count) {
                val known = candidatePool.mapTo(HashSet()) { it.id }
                val gathered = gatherCandidates(settings, feedback)
                    .filterNot { it.id in existingIds || it.id in known }
                candidatePool.addAll(gathered)
                logFeed("shorts sources subscribed+liked+likedOneHop fetched=${gathered.size}")
            }

            val available = candidatePool.filter { item ->
                item.id !in existingIds &&
                    isAllowed(item, settings, feedback.blockedChannelIds)
            }
            val likedIds = feedback.likedChannelIds
            val (recentlySeen, unseen) = available.partition { item ->
                isSeenRecently(item, settings, seenIds, now)
            }
            val ordered = orderRoundRobin(unseen, lastChannelId, likedIds)
                .take(count)
                .toMutableList()
            var repeatCount = 0

            // Never leave the user with a feed that cannot scroll. Once every allowed Short
            // has been seen inside the cooldown window, repeat older Shorts that are not
            // already queued. "Never Repeat" is an explicit choice, so it stays strict.
            if (ordered.size < count && settings.repeatCooldown != ShortRepeatCooldown.NEVER) {
                val alreadyOrdered = ordered.mapTo(HashSet()) { it.id }
                val repeats = orderRoundRobin(
                    recentlySeen.filterNot { it.id in alreadyOrdered },
                    lastChannelId,
                    likedIds
                ).take(count - ordered.size)
                repeatCount = repeats.size
                ordered += repeats
            }

            val handedOut = ordered.mapTo(HashSet()) { it.id }
            candidatePool.removeAll { it.id in handedOut }

            logFeed(
                "shorts feed subscribed+liked+likedOneHop handedOut=${ordered.size} " +
                    "unseen=${unseen.size} repeats=$repeatCount " +
                    "pool=${candidatePool.size}"
            )
            ordered
        }
    }

    /**
     * The pager has already applied the hard filters by this point, so no scoring or source mix
     * is needed. Preserve the fetch order and only keep the fetch bounded.
     */
    fun applyFeedMix(items: List<ShortItem>): List<ShortItem> = items.take(MAX_MIX_ITEMS)

    private suspend fun readChannelFeedback(settings: UserSettings): ChannelFeedback {
        val liked = HashSet(settings.likedShortChannelIds)
        val likedNames = HashMap<String, String>()
        val likes = HashMap<String, Int>()
        val dislikes = HashMap<String, Int>()

        for (fb in runCatching { recommendationDao.getAllFeedback() }.getOrDefault(emptyList())) {
            val channelId = fb.channelId.trim()
            if (channelId.isBlank()) continue
            if (fb.feedbackType == FEEDBACK_LIKE) {
                likes[channelId] = (likes[channelId] ?: 0) + 1
                liked.add(channelId)
            } else if (fb.feedbackType == FEEDBACK_DISLIKE) {
                dislikes[channelId] = (dislikes[channelId] ?: 0) + 1
            }
            if (fb.channelName.isNotBlank()) {
                likedNames.putIfAbsent(channelId, fb.channelName.trim().removePrefix("@"))
            }
        }

        for ((channelId, count) in settings.dislikedShortChannelCounts) {
            dislikes[channelId] = (dislikes[channelId] ?: 0) + count
        }

        val blocked = HashSet(settings.blockedShortChannelIds)
        blocked.addAll(
            dislikes.filter { (channelId, count) -> count >= 2 && channelId !in liked }.keys
        )
        // A Like wins over an older block, including one derived by an older build.
        blocked.removeAll(liked)

        return ChannelFeedback(
            likedChannelIds = liked - blocked,
            likedChannelNames = likedNames,
            blockedChannelIds = blocked
        )
    }

    private suspend fun gatherCandidates(
        settings: UserSettings,
        feedback: ChannelFeedback
    ): List<ShortItem> {
        val subscriptions = runCatching { subscriptionDao.getAllOnce() }
            .getOrDefault(emptyList())
            .filter { it.channelId.isNotBlank() }
        if (subscriptions.isEmpty() && feedback.likedChannelIds.isEmpty()) return emptyList()

        val blocked = feedback.blockedChannelIds
        val subscribedChannels = subscriptions
            .take(MAX_SUBSCRIBED_CHANNELS)
            .filterNot { it.channelId in blocked }
            .map { sub ->
                ChannelCandidate(
                    id = sub.channelId,
                    name = sub.name,
                    subscribed = true,
                    liked = sub.channelId in feedback.likedChannelIds,
                    oneHop = false
                )
            }

        val directIds = subscribedChannels.mapTo(HashSet()) { it.id }
        val likedChannels = ArrayList<ChannelCandidate>()
        for (channelId in feedback.likedChannelIds.take(MAX_LIKED_CHANNELS)) {
            if (channelId in directIds || channelId in blocked) continue
            val name = feedback.likedChannelNames[channelId].orEmpty().ifBlank { channelId }
            if (isPlaceholderCreator(name)) continue
            likedChannels.add(
                ChannelCandidate(
                    id = channelId,
                    name = name,
                    subscribed = false,
                    liked = true,
                    oneHop = false
                )
            )
            directIds.add(channelId)
        }

        val likedSeeds = subscribedChannels.filter { it.liked } + likedChannels
        refreshOneHopChannels(likedSeeds, directIds, blocked)

        val oneHopChannelList = oneHopChannels
            .filterNot { (id, _) -> id in directIds || id in blocked }
            .map { (id, name) ->
                ChannelCandidate(
                    id = id,
                    name = name,
                    subscribed = false,
                    liked = false,
                    oneHop = true
                )
            }

        val channels = ArrayList<ChannelCandidate>()
        channels.addAll(likedSeeds)
        channels.addAll(subscribedChannels.filterNot { it.liked })
        channels.addAll(likedChannels.filterNot { it in likedSeeds })
        channels.addAll(oneHopChannelList)
        if (channels.isEmpty()) return emptyList()

        val fetched = coroutineScope {
            channels.map { channel ->
                async {
                    val items = runCatching {
                        shortsService.fetchChannelShorts(
                            channelId = channel.id,
                            channelName = channel.name,
                            limit = channel.fetchLimit
                        ).map { it.item }
                    }.getOrDefault(emptyList())
                    ChannelFetch(channel, items)
                }
            }.awaitAll()
        }

        val known = HashSet<String>()
        return fetched.asSequence()
            .flatMap { result -> result.items }
            .filter { known.add(it.id) }
            .filter { isAllowed(it, settings, blocked) }
            .toList()
    }

    private suspend fun refreshOneHopChannels(
        likedChannels: List<ChannelCandidate>,
        directIds: Set<String>,
        blockedChannels: Set<String>
    ) {
        val signature = listOf(
            likedChannels.map { it.id }.sorted().joinToString("|"),
            directIds.sorted().joinToString("|"),
            blockedChannels.sorted().joinToString("|")
        ).joinToString("#")
        if (signature == oneHopSignature) return

        oneHopSignature = signature
        oneHopChannels.clear()
        // Only liked channels seed a hop. Nothing discovered here is ever used as a seed.
        for (liked in likedChannels.take(MAX_LIKED_HOP_SEEDS)) {
            val followed = runCatching { shortsService.fetchFollowedChannels(liked.id) }
                .getOrDefault(emptyList())
                .take(MAX_ONE_HOP_CHANNELS_PER_LIKE)
            for ((id, name) in followed) {
                val cleanId = id.trim()
                val cleanName = name.trim().removePrefix("@")
                if (!cleanId.startsWith("UC") || cleanId in directIds ||
                    cleanId in blockedChannels || cleanName.isBlank() ||
                    isPlaceholderCreator(cleanName)
                ) {
                    continue
                }
                oneHopChannels.putIfAbsent(cleanId, cleanName)
                if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
            }
            if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
        }
        logFeed("shorts likedOneHop channels=${oneHopChannels.size} from=${likedChannels.size}")
    }

    private fun isAllowed(
        item: ShortItem,
        settings: UserSettings,
        blockedChannelIds: Set<String> = settings.blockedShortChannelIds
    ): Boolean {
        if (item.id.isBlank()) return false
        if (item.id in settings.likedShortIds || item.id in settings.dislikedShortIds) return false
        if (item.channelId.isNotBlank() && item.channelId in blockedChannelIds) return false
        if (isPlaceholderCreator(item.channelTitle)) return false
        if (!isValidShort(item)) return false
        if (SlopAndClickbaitFilter.isSlopOrClickbait(item.title, item.channelTitle)) return false
        if (!ShortsLanguageFilter.isLikelyEnglish(
                item.title,
                item.channelTitle,
                settings.preferredAudioLanguage
            )
        ) {
            return false
        }
        return true
    }

    /**
     * True when the Short is still inside the configured repeat cooldown. Seen entries that
     * only exist in the seen table (e.g. imported history without a timestamp) also count as
     * recent so they stay out of the primary batch.
     */
    private fun isSeenRecently(
        item: ShortItem,
        settings: UserSettings,
        seenIds: Set<String>,
        now: Long
    ): Boolean {
        val wasSeen = item.id in seenIds || item.id in settings.seenShortsTimestamps
        if (!wasSeen) return false
        if (settings.repeatCooldown == ShortRepeatCooldown.ALLOW_ANYTIME) return false
        if (settings.repeatCooldown == ShortRepeatCooldown.NEVER) return true
        val lastSeen = settings.seenShortsTimestamps[item.id] ?: return true
        return now - lastSeen < settings.repeatCooldown.durationMs
    }

    private fun isPlaceholderCreator(channelTitle: String): Boolean {
        val name = channelTitle.trim().removePrefix("@")
        return name.equals("YouTube Creator", ignoreCase = true) ||
            name.equals("YouTube", ignoreCase = true)
    }

    /** Strict Shorts validity: a short-form source flag or a measured duration <= 60s. */
    private fun isValidShort(item: ShortItem): Boolean {
        if (item.durationSeconds > 60) return false
        return item.isShortForm || item.durationSeconds in 1..60
    }

    /**
     * Round-robin across creators so one channel cannot swallow the page. Liked channels get two
     * slots per round, which is the "display more shorts" behavior requested for likes.
     */
    private fun orderRoundRobin(
        items: List<ShortItem>,
        lastChannelId: String?,
        likedChannelIds: Set<String>
    ): List<ShortItem> {
        if (items.size < 2) return items
        val groups = LinkedHashMap<String, MutableList<ShortItem>>()
        for (item in items) {
            val key = item.channelId.ifBlank { item.id }
            groups.getOrPut(key) { ArrayList() }.add(item)
        }

        val keys = (groups.keys.filter { it in likedChannelIds } +
            groups.keys.filterNot { it in likedChannelIds }).toMutableList()
        if (lastChannelId != null && keys.contains(lastChannelId)) {
            keys.remove(lastChannelId)
            keys.add(lastChannelId)
        }

        val ordered = ArrayList<ShortItem>(items.size)
        var index = 0
        while (ordered.size < items.size) {
            var added = false
            for (key in keys) {
                val group = groups.getValue(key)
                val perRound = if (key in likedChannelIds) 2 else 1
                repeat(perRound) {
                    if (index < group.size) {
                        ordered.add(group[index])
                        added = true
                    }
                }
            }
            if (!added) break
            index++
        }
        return ordered
    }

    // ---------------------------------------------------------------------------------------
    // Feedback: exact Shorts are hard exclusions; channel feedback controls source scope.
    // ---------------------------------------------------------------------------------------

    suspend fun setLike(short: ShortItem) = setExplicitFeedback(short, FEEDBACK_LIKE)

    suspend fun clearLike(short: ShortItem) = clearExplicitFeedback(short, FEEDBACK_LIKE)

    suspend fun setDislike(short: ShortItem) = setExplicitFeedback(short, FEEDBACK_DISLIKE)

    suspend fun clearDislike(short: ShortItem) = clearExplicitFeedback(short, FEEDBACK_DISLIKE)

    private suspend fun setExplicitFeedback(short: ShortItem, feedbackType: String) =
        withContext(Dispatchers.IO) {
            if (short.id.isBlank()) return@withContext
            val existing = recommendationDao.getFeedback(short.id)
            if (existing?.feedbackType == feedbackType) return@withContext
            if (existing != null) recommendationDao.deleteFeedback(short.id)

            recommendationDao.insertFeedback(
                ShortFeedbackEntity(
                    videoId = short.id,
                    channelId = short.channelId,
                    channelName = short.channelTitle,
                    title = short.title,
                    tags = "",
                    feedbackType = feedbackType,
                    timestamp = System.currentTimeMillis()
                )
            )
            recordSeenInternal(short)
        }

    private suspend fun clearExplicitFeedback(short: ShortItem, feedbackType: String) =
        withContext(Dispatchers.IO) {
            val existing = recommendationDao.getFeedback(short.id)
            if (existing?.feedbackType == feedbackType) {
                recommendationDao.deleteFeedback(short.id)
            }
        }

    suspend fun removeFeedback(videoId: String) = withContext(Dispatchers.IO) {
        recommendationDao.deleteFeedback(videoId)
    }

    suspend fun removeFeedbacks(videoIds: Set<String>) = withContext(Dispatchers.IO) {
        for (id in videoIds) recommendationDao.deleteFeedback(id)
    }

    /**
     * Backfills a creator learned from the player response. Older feedback may have been saved
     * without a channel ID; without this the one-like/two-dislike rule cannot be evaluated.
     */
    suspend fun noteResolvedChannel(
        videoId: String,
        channelId: String,
        channelTitle: String
    ) = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || channelId.isBlank()) return@withContext
        val feedback = recommendationDao.getFeedback(videoId)
        if (feedback != null && feedback.channelId.isBlank()) {
            val resolvedName = channelTitle.ifBlank { feedback.channelName }
            recommendationDao.updateFeedbackChannel(
                videoId = videoId,
                channelId = channelId,
                channelName = resolvedName.ifBlank { feedback.channelName }
            )
        }
        poolMutex.withLock {
            var changed = false
            candidatePool.replaceAll { item ->
                if (item.id != videoId) return@replaceAll item
                val resolved = item.copy(
                    channelId = item.channelId.ifBlank { channelId },
                    channelTitle = if (item.channelTitle.isBlank() ||
                        isPlaceholderCreator(item.channelTitle)
                    ) {
                        channelTitle.ifBlank { item.channelTitle }
                    } else {
                        item.channelTitle
                    }
                )
                if (resolved != item) changed = true
                resolved
            }
            if (changed) logFeed("shorts identity backfilled=$videoId channel=$channelId")
        }
    }

    /** Views are recorded only to honor the repeat cooldown; they carry no ranking signal. */
    suspend fun recordWatch(
        short: ShortItem,
        completionPercent: Double,
        watchedMs: Long
    ) = withContext(Dispatchers.IO) {
        recordSeenInternal(short, completionPercent)
    }

    private suspend fun recordSeenInternal(short: ShortItem, completionPercent: Double = 0.0) {
        if (short.id.isBlank()) return
        val existing = recommendationDao.getSeen(short.id)
        recommendationDao.insertSeen(
            SeenShortEntity(
                videoId = short.id,
                timestamp = System.currentTimeMillis(),
                completionPercent = maxOf(existing?.completionPercent ?: 0.0, completionPercent),
                implicitApplied = existing?.implicitApplied == true ||
                    completionPercent >= WATCH_COMPLETE_PERCENT
            )
        )
        recommendationDao.pruneSeenOlderThan(System.currentTimeMillis() - SEEN_RETENTION_MS)
    }

    /** Drops queued Shorts after the user clears their Shorts profile. */
    suspend fun resetFeedback() = withContext(Dispatchers.IO) {
        poolMutex.withLock { candidatePool.clear() }
    }
}
