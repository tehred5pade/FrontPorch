package io.tehred5pade.frontporch.data.recommendation

import io.tehred5pade.frontporch.data.ai.GeminiSeedExpansionService
import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.innertube.InnerTubeShortsService
import io.tehred5pade.frontporch.data.innertube.ShortsFeedSource
import io.tehred5pade.frontporch.data.local.BlockedShortChannelEntity
import io.tehred5pade.frontporch.data.local.ChannelWeightEntity
import io.tehred5pade.frontporch.data.local.RecommendationDao
import io.tehred5pade.frontporch.data.local.SeedTopicExpansionEntity
import io.tehred5pade.frontporch.data.local.SeedTopicWeightEntity
import io.tehred5pade.frontporch.data.local.SeenShortEntity
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.prefs.ShortRepeatCooldown
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.search.SearchFilter
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchResult
import io.tehred5pade.frontporch.data.model.ShortsCategory
import io.tehred5pade.frontporch.discover.DiscoverCategory
import io.tehred5pade.frontporch.data.util.ShortCandidate
import io.tehred5pade.frontporch.data.util.ShortsLanguageFilter
import io.tehred5pade.frontporch.data.util.SlopAndClickbaitFilter
import io.tehred5pade.frontporch.data.util.isLikelySpam
import io.tehred5pade.frontporch.data.util.parseShortViewCount
import io.tehred5pade.frontporch.shorts.PoolChannelEntity
import io.tehred5pade.frontporch.shorts.TwoHopShortsDao
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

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
    private val logFeed: (String) -> Unit = {},
    private val random: Random = Random.Default,
    /** Chance per delivered Short to swap in one from a channel the user liked. */
    private val likedChannelJumpChance: Double = 0.50,
    private val twoHopDao: TwoHopShortsDao? = null,
    private val searchRepository: YouTubeSearchRepository? = null
) {
    companion object {
        const val WATCH_COMPLETE_PERCENT = 85.0
        const val INSTANT_SWIPE_AWAY_MS = 2_500L

        private const val FEEDBACK_LIKE = "LIKE"
        private const val FEEDBACK_DISLIKE = "DISLIKE"

        private const val DEFAULT_WEIGHT = 1.0
        private const val FULL_WATCH_CHANNEL_DELTA = 0.5
        private const val REWATCH_CHANNEL_DELTA = 0.75
        private const val MIN_CHANNEL_WEIGHT = 0.25
        private const val MAX_CHANNEL_WEIGHT = 10.0

        private const val FULL_WATCH_TOPIC_DELTA = 0.5
        private const val REWATCH_TOPIC_DELTA = 0.75
        private const val INSTANT_SWIPE_TOPIC_PENALTY = 0.35
        private const val MIN_TOPIC_WEIGHT = 0.1
        private const val MAX_TOPIC_WEIGHT = 10.0

        private const val MAX_PROMOTED_ANCHORS = 10
        private const val MAX_HIGH_WEIGHT_CHANNELS = 8
        private const val HIGH_WEIGHT_CHANNEL_THRESHOLD = 1.5
        private const val DOUBLE_SLOT_WEIGHT_THRESHOLD = 2.0

        /** Keep discovery bounded when a user follows or likes many channels. */
        private const val MAX_SUBSCRIBED_CHANNELS = 24
        private const val MAX_LIKED_CHANNELS = 24
        private const val MAX_LIKED_HOP_SEEDS = 12
        private const val MAX_ONE_HOP_CHANNELS_PER_LIKE = 8
        private const val MAX_ONE_HOP_CHANNELS = 60

        private const val SEEN_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
        private const val MAX_MIX_ITEMS = 256

        // Gather bounds: stop collecting channel results once this many unseen
        // items are in hand (or the deadline passes) instead of awaiting the
        // slowest of dozens of channel fetches. Anchor discovery (a serial
        // search/reel chain) is skipped while channel candidates are plentiful
        // and runs on a later gather when the pool runs low.
        private const val GATHER_EARLY_EXIT_UNSEEN = 48
        private const val GATHER_FETCH_DEADLINE_MS = 10_000L
        private const val ANCHOR_SKIP_UNSEEN = 32

        // First gather of a process with an empty persisted pool may wait this
        // long for the one-hop refresh before proceeding without it.
        private const val INLINE_REFRESH_BUDGET_MS = 3_000L
    }

    sealed interface WatchSignalOutcome {
        data object Neutral : WatchSignalOutcome
        data class FullWatch(
            val videoId: String,
            val channelId: String,
            val seedTopic: String?,
            val looped: Boolean
        ) : WatchSignalOutcome

        data class InstantSwipeAway(
            val videoId: String,
            val seedTopic: String?,
            val discardedAnchorId: String?
        ) : WatchSignalOutcome
    }

    private data class PromotedAnchor(
        val videoId: String,
        val sequenceParams: String?,
        val seedTopic: String?,
        val channelId: String
    )

    private data class ChannelCandidate(
        val id: String,
        val name: String,
        val liked: Boolean
    )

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

    /**
     * Cached one-hop channels, invalidated when liked/blocked/direct channel sets change.
     * ConcurrentHashMap: the background one-hop refresh (see gatherCandidates) mutates it
     * while gathers snapshot/read it; one-hop channels are all the same tier, so the loss
     * of LinkedHashMap insertion order does not matter.
     */
    private val oneHopChannels = ConcurrentHashMap<String, String>()
    @Volatile
    private var oneHopSignature: String? = null

    // Fire-and-forget network work that must not gate the next batch (one-hop refresh).
    // The engine instance lives as long as the ViewModel, so this scope needs no teardown;
    // jobs are short network calls and the supervisor isolates failures.
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var oneHopRefreshDeferred: kotlinx.coroutines.Deferred<Unit>? = null

    /** True until the first feed fetch of a session; that fetch skips repeat fallback. */
    private var freshSession = true

    /** Next Shorts-tab continuation per channel, so load-more reads deeper pages. */
    private val channelContinuations = ConcurrentHashMap<String, String>()
    /** Channels whose Shorts tab returned its final page this session. */
    private val exhaustedChannels = ConcurrentHashMap.newKeySet<String>()

    /**
     * Anchor discovery state: seed queries (selected categories + custom seeds)
     * are consumed round-robin, one per gather, instead of feeding raw search
     * results into the pager. Anchors already chained into a reel sequence this
     * session are skipped in favor of fresh ones, and each anchor's reel
     * continuation is kept so later gathers page deeper into the same sequence.
     */
    private val seedQueryQueue = ArrayDeque<String>()
    private var seedQuerySignature: String? = null
    private val chainedAnchorIds = ConcurrentHashMap.newKeySet<String>()
    private val reelContinuations = ConcurrentHashMap<String, String>()
    private val promotedAnchors = ArrayDeque<PromotedAnchor>()
    private val rejectedAnchorIds = ConcurrentHashMap.newKeySet<String>()
    private var lastRejectedSeedTopic: String? = null
    private val seedExpansionRotation = ConcurrentHashMap<String, Int>()

    private fun normalizeTopicKey(topic: String): String = topic.trim().lowercase()

    suspend fun triggerSeedExpansionIfMissing(
        okHttpClient: OkHttpClient,
        apiKey: String,
        seedTopic: String
    ) = withContext(Dispatchers.IO) {
        val key = normalizeTopicKey(seedTopic)
        if (key.isBlank() || apiKey.isBlank()) return@withContext
        val existing = runCatching { recommendationDao.getSeedExpansion(key) }.getOrNull()
        if (existing != null) return@withContext

        val result = GeminiSeedExpansionService.expandSeedTopic(okHttpClient, apiKey, seedTopic)
        val phrases = result.getOrNull().orEmpty()
        if (phrases.isNotEmpty()) {
            val jsonArray = JSONArray()
            phrases.forEach { jsonArray.put(it) }
            recommendationDao.upsertSeedExpansion(
                SeedTopicExpansionEntity(
                    seedTopic = key,
                    expandedPhrasesJson = jsonArray.toString(),
                    createdAt = System.currentTimeMillis()
                )
            )
            logFeed("shorts AI expanded seed '$seedTopic' into ${phrases.size} niche phrases")
        }
    }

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
            val channelWeightEntities = runCatching { recommendationDao.getAllChannelWeights() }
                .getOrDefault(emptyList())
            val channelWeights = channelWeightEntities.associate { it.channelId to it.weight }

            // Keep seen items in the pool too. They are only handed out as a last resort
            // below, but caching them avoids re-fetching every channel when the unseen
            // backlog runs dry.
            val keep = candidatePool.filter { item ->
                item.id !in existingIds &&
                    isAllowed(
                        item, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = item.fromReelSequence
                    )
            }
            candidatePool.clear()
            candidatePool.addAll(keep)

            if (candidatePool.size < count) {
                val known = candidatePool.mapTo(HashSet()) { it.id }
                val gathered = gatherCandidates(settings, feedback, seenIds, visitorData, channelWeightEntities)
                    .filterNot { it.id in existingIds || it.id in known }
                candidatePool.addAll(gathered)
                logFeed("shorts sources subscribed+liked+likedOneHop fetched=${gathered.size}")
            }

            val available = candidatePool.filter { item ->
                item.id !in existingIds &&
                    isAllowed(
                        item, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = item.fromReelSequence
                    )
            }
            val likedIds = feedback.likedChannelIds
            val (recentlySeen, unseen) = available.partition { item ->
                isSeenRecently(item, settings, seenIds, now)
            }

            // Separate unseen items into single-hop channels vs direct subscription/liked channels
            val (singleHopUnseen, directUnseen) = unseen.partition { item ->
                item.channelId in oneHopChannels.keys
            }

            val orderedSingleHop = orderRoundRobin(singleHopUnseen, lastChannelId, likedIds, channelWeights)
            val orderedDirect = orderRoundRobin(directUnseen, lastChannelId, likedIds, channelWeights)

            val ordered = interleaveProportionally(orderedSingleHop, orderedDirect, count, ratio = 0.04).toMutableList()

            var repeatCount = 0

            // Never leave the user with a feed that cannot scroll. Once every allowed Short
            // has been seen inside the cooldown window, repeat older Shorts that are not
            // already queued. "Never Repeat" is an explicit choice, so it stays strict.
            // The first fetch of a session skips the repeat fallback so app starts do not
            // replay an already-seen list.
            if (ordered.size < count && !freshSession && settings.repeatCooldown != ShortRepeatCooldown.NEVER) {
                val alreadyOrdered = ordered.mapTo(HashSet()) { it.id }
                val remainingRecentlySeen = recentlySeen.filterNot { it.id in alreadyOrdered }

                val (singleHopSeen, directSeen) = remainingRecentlySeen.partition { item ->
                    item.channelId in oneHopChannels.keys
                }

                val orderedSingleHopSeen = orderRoundRobin(singleHopSeen, lastChannelId, likedIds, channelWeights)
                val orderedDirectSeen = orderRoundRobin(directSeen, lastChannelId, likedIds, channelWeights)

                val needed = count - ordered.size
                val repeats = interleaveProportionally(orderedSingleHopSeen, orderedDirectSeen, needed, ratio = 0.04)

                repeatCount = repeats.size
                ordered.addAll(repeats)
            }

            val handedOut = ordered.mapTo(HashSet()) { it.id }
            candidatePool.removeAll { it.id in handedOut }

            logFeed(
                "shorts feed subscribed+liked+likedOneHop handedOut=${ordered.size} " +
                    "unseen=${unseen.size} singleHopUnseen=${singleHopUnseen.size} repeats=$repeatCount " +
                    "pool=${candidatePool.size}"
            )
            if (ordered.isNotEmpty()) {
                freshSession = false
            }
            ordered
        }
    }

    private fun interleaveProportionally(
        singleHop: List<ShortItem>,
        direct: List<ShortItem>,
        count: Int,
        ratio: Double = 0.04
    ): List<ShortItem> {
        if (count <= 0) return emptyList()

        val targetSingleHop = if (singleHop.isNotEmpty()) {
            (count * ratio).toInt().coerceAtLeast(1).coerceAtMost(singleHop.size).coerceAtMost(count)
        } else 0

        val chosenSingleHop = singleHop.take(targetSingleHop)
        val chosenDirect = direct.take(count - chosenSingleHop.size)

        if (chosenSingleHop.isEmpty()) return chosenDirect.take(count)
        if (chosenDirect.isEmpty()) return chosenSingleHop.take(count)

        val result = mutableListOf<ShortItem>()
        val total = chosenSingleHop.size + chosenDirect.size
        val step = (total / chosenSingleHop.size).coerceAtLeast(1)

        var sIdx = 0
        var dIdx = 0

        for (i in 0 until total) {
            val wantSingleHop = (i + 1) % step == 0 && sIdx < chosenSingleHop.size
            if (wantSingleHop || dIdx >= chosenDirect.size) {
                if (sIdx < chosenSingleHop.size) {
                    result.add(chosenSingleHop[sIdx++])
                } else if (dIdx < chosenDirect.size) {
                    result.add(chosenDirect[dIdx++])
                }
            } else if (dIdx < chosenDirect.size) {
                result.add(chosenDirect[dIdx++])
            }
        }
        return result.take(count)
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

        val permanentlyBlocked = runCatching { recommendationDao.getBlockedChannelIds() }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toHashSet()

        val derivedBlocked = HashSet(settings.blockedShortChannelIds)
        derivedBlocked.addAll(
            dislikes.filter { (channelId, count) -> count >= 2 && channelId !in liked }.keys
        )
        // A Like wins over an older derived block, including one derived by an older build.
        derivedBlocked.removeAll(liked)

        // Permanent Room blocks ("Not Interested" / "Block Channel") always win over likes.
        val blocked = derivedBlocked + permanentlyBlocked

        return ChannelFeedback(
            likedChannelIds = liked - blocked,
            likedChannelNames = likedNames,
            blockedChannelIds = blocked
        )
    }

    private suspend fun gatherCandidates(
        settings: UserSettings,
        feedback: ChannelFeedback,
        seenIds: Set<String>,
        visitorData: String?,
        channelWeightEntities: List<ChannelWeightEntity> = emptyList()
    ): List<ShortItem> {
        val subscriptions = runCatching { subscriptionDao.getAllOnce() }

            .getOrDefault(emptyList())
            .filter { it.channelId.isNotBlank() }

        val channelWeights = channelWeightEntities.associate { it.channelId to it.weight }

        val manualSeeds = settings.manualSeedChannels.mapNotNull { entry ->
            val parts = entry.split("|")
            if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                val cId = parts[0].trim()
                val cName = if (parts.size > 1 && parts[1].isNotBlank()) parts[1].trim() else cId
                ChannelCandidate(id = cId, name = cName, liked = true)
            } else null
        }

        val poolChannels = runCatching { twoHopDao?.getActivePoolChannels() }.getOrNull().orEmpty()

        // No early return when there are no channels: anchor discovery below
        // (seed-word search -> reel sequence) still runs for seed-only users.

        val blocked = feedback.blockedChannelIds
        val subscribedChannels = subscriptions
            .filterNot { it.channelId in blocked }
            .sortedByDescending { channelWeights[it.channelId] ?: DEFAULT_WEIGHT }
            .take(MAX_SUBSCRIBED_CHANNELS)
            .map { sub ->
                ChannelCandidate(
                    id = sub.channelId,
                    name = sub.name,
                    liked = sub.channelId in feedback.likedChannelIds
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
                    liked = true
                )
            )
            directIds.add(channelId)
        }

        for (m in manualSeeds) {
            if (m.id !in directIds && m.id !in blocked && !isPlaceholderCreator(m.name)) {
                likedChannels.add(m)
                directIds.add(m.id)
            }
        }

        val highWeightChannels = ArrayList<ChannelCandidate>()
        for (cw in channelWeightEntities
            .asSequence()
            .filter { it.weight >= HIGH_WEIGHT_CHANNEL_THRESHOLD && it.channelId.startsWith("UC") }
            .sortedByDescending { it.weight }
            .take(MAX_HIGH_WEIGHT_CHANNELS)
        ) {
            if (cw.channelId in directIds || cw.channelId in blocked) continue
            val name = cw.channelName.ifBlank { cw.channelId }
            if (isPlaceholderCreator(name)) continue
            highWeightChannels.add(
                ChannelCandidate(
                    id = cw.channelId,
                    name = name,
                    liked = cw.channelId in feedback.likedChannelIds
                )
            )
            directIds.add(cw.channelId)
        }

        val likedSeeds = subscribedChannels.filter { it.liked } + likedChannels

        // Merge persisted pool channels FIRST so this gather can fetch from them
        // without waiting on the one-hop refresh below.
        for (poolCh in poolChannels) {
            val cId = poolCh.channelUrl.trim()
            val cName = poolCh.channelName.trim().removePrefix("@")
            if (cId.startsWith("UC") && cId !in directIds && cId !in blocked && cName.isNotBlank() && !isPlaceholderCreator(cName)) {
                oneHopChannels.putIfAbsent(cId, cName)
            }
        }

        // The one-hop refresh (follow-channel browses + related-creator reels)
        // must never gate a gather for long: measured at ~35s sequential on a
        // cold pool, during which the user stared at a spinner while
        // direct/liked channels alone could have produced a full first batch
        // in under a second. It runs single-flight in the background; the
        // first gather of a process with no persisted pool waits only a short
        // budget for it BEFORE the channel snapshot below (fast/local sources
        // still land in the first batch), after which the job keeps running
        // for the NEXT gather via the pool.
        if (oneHopRefreshDeferred?.isActive != true) {
            oneHopRefreshDeferred = backgroundScope.async {
                runCatching { refreshOneHopChannels(likedSeeds, directIds, blocked) }
            }
        }
        if (freshSession && poolChannels.isEmpty()) {
            runCatching {
                withTimeoutOrNull(INLINE_REFRESH_BUDGET_MS) { oneHopRefreshDeferred?.await() }
            }
        }

        val oneHopChannelList = oneHopChannels
            .filterNot { (id, _) -> id in directIds || id in blocked }
            .map { (id, name) ->
                ChannelCandidate(
                    id = id,
                    name = name,
                    liked = false
                )
            }

        val channels = ArrayList<ChannelCandidate>()
        channels.addAll(likedSeeds)
        channels.addAll(highWeightChannels)
        channels.addAll(subscribedChannels.filterNot { it.liked })
        channels.addAll(likedChannels.filterNot { it in likedSeeds })
        channels.addAll(oneHopChannelList)

        val fetched = fetchChannelsEarlyExit(channels, settings, seenIds)

        val oneHopItems = fetched.asSequence()
            .filter { it.channel.id in oneHopChannels.keys }
            .flatMap { it.items }
            .toList()
        logFeed(
            "shorts oneHopChannels=${oneHopChannelList.size} " +
                "oneHopFetched=${oneHopItems.size} allFetched=${fetched.sumOf { it.items.size }}"
        )

        // Anchor discovery is a serial search/reel chain; skip it while the
        // channel fetches already produced plenty of unseen candidates. It runs
        // on a later gather once the pool runs low, which is when its promoted
        // sequences actually get handed out.
        val fetchedUnseen = fetched.asSequence()
            .flatMap { it.items }
            .count { it.id !in seenIds }
        val anchorItems = if (fetchedUnseen >= ANCHOR_SKIP_UNSEEN && promotedAnchors.isEmpty()) {
            logFeed("shorts anchor discovery skipped: $fetchedUnseen channel candidates already gathered")
            emptyList()
        } else {
            discoverAnchorSequenceItems(
                settings = settings,
                feedback = feedback,
                visitorData = visitorData,
                subscribedIds = subscriptions.mapTo(HashSet()) { it.channelId }
            )
        }

        val known = HashSet<String>()
        return (fetched.asSequence().flatMap { result -> result.items } + anchorItems.asSequence())
            .filter { known.add(it.id) }
            .filter {
                isAllowed(
                    it, settings, blocked,
                    allowPlaceholderCreator = it.fromReelSequence
                )
            }
            .toList()
    }

    private fun isAnchorSpam(
        item: ShortItem,
        blockedChannelIds: Set<String>,
        recentCounts: Map<String, Int>,
        subscribedIds: Set<String>
    ): Boolean = isLikelySpam(
        ShortCandidate(
            videoId = item.id,
            title = item.title,
            channelId = item.channelId,
            viewCount = parseShortViewCount(item.overlayViews),
            durationSeconds = item.durationSeconds.takeIf { it > 0 }
        ),
        blockedChannelIds,
        recentCounts,
        item.channelId.isNotBlank() && item.channelId in subscribedIds
    )

    private suspend fun weaveSequenceWithCreatorShorts(
        sequenceItems: List<ShortItem>,
        anchorChannelId: String,
        anchorChannelTitle: String,
        anchorId: String,
        seedTopic: String?,
        settings: UserSettings,
        blockedChannelIds: Set<String>,
        subscribedIds: Set<String>,
        recentCounts: Map<String, Int>
    ): List<ShortItem> {
        val woven = mutableListOf<ShortItem>()
        val channelQueue = ArrayDeque<ShortItem>()
        val creatorIds = LinkedHashSet<String>()
        if (anchorChannelId.startsWith("UC")) creatorIds.add(anchorChannelId)
        sequenceItems.forEach { item ->
            if (item.channelId.startsWith("UC")) creatorIds.add(item.channelId)
        }
        for (creatorId in creatorIds.take(2)) {
            val creatorName = sequenceItems.firstOrNull { it.channelId == creatorId }?.channelTitle
                ?: anchorChannelTitle.takeIf { anchorChannelId == creatorId }
                ?: creatorId
            val page = runCatching {
                shortsService.fetchChannelShortsPage(creatorId, creatorName, null)
            }.getOrNull()
            page?.items
                ?.filter {
                    isAllowed(it, settings, blockedChannelIds) &&
                        !isAnchorSpam(it, blockedChannelIds, recentCounts, subscribedIds)
                }
                ?.take(3)
                ?.let { channelQueue.addAll(it) }
        }
        sequenceItems.forEachIndexed { index, item ->
            woven += item.copy(
                seedTopic = seedTopic ?: item.seedTopic,
                reelAnchorId = anchorId
            )
            if ((index + 1) % 4 == 0 && channelQueue.isNotEmpty()) {
                val creatorItem = channelQueue.removeFirst()
                woven += creatorItem.copy(
                    seedTopic = seedTopic ?: creatorItem.seedTopic,
                    reelAnchorId = anchorId
                )
            }
        }
        while (channelQueue.isNotEmpty()) {
            val creatorItem = channelQueue.removeFirst()
            woven += creatorItem.copy(
                seedTopic = seedTopic ?: creatorItem.seedTopic,
                reelAnchorId = anchorId
            )
        }
        return woven
    }

    private suspend fun fetchPromotedSequenceItems(
        settings: UserSettings,
        feedback: ChannelFeedback,
        visitorData: String?,
        subscribedIds: Set<String>,
        excludeTopic: String? = null
    ): List<ShortItem> {
        val normalizedExcluded = excludeTopic?.let { normalizeTopicKey(it) }
        val skipped = ArrayList<PromotedAnchor>()
        val recentCounts = candidatePool
            .filter { it.channelId.isNotBlank() }
            .groupingBy { it.channelId }
            .eachCount()

        try {
            while (promotedAnchors.isNotEmpty()) {
                val promoted = promotedAnchors.removeFirst()
                if (promoted.videoId in rejectedAnchorIds) continue
                if (promoted.channelId.isNotBlank() && promoted.channelId in feedback.blockedChannelIds) {
                    continue
                }
                if (normalizedExcluded != null &&
                    promoted.seedTopic != null &&
                    normalizeTopicKey(promoted.seedTopic) == normalizedExcluded
                ) {
                    skipped.add(promoted)
                    continue
                }

                chainedAnchorIds.add(promoted.videoId)
                val storedContinuation = reelContinuations.remove(promoted.videoId)
                val (sequence, nextContinuation) = runCatching {
                    shortsService.fetchReelSequence(
                        seedVideoId = promoted.videoId,
                        continuation = storedContinuation,
                        visitorData = visitorData,
                        preferredAudioLanguage = settings.preferredAudioLanguage,
                        sequenceParams = if (storedContinuation == null) promoted.sequenceParams else null
                    )
                }.getOrDefault(emptyList<ShortItem>() to null)

                if (nextContinuation != null) {
                    reelContinuations[promoted.videoId] = nextContinuation
                }

                val sequenceItems = sequence.filter {
                    isAllowed(
                        it, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = it.fromReelSequence
                    ) && !isAnchorSpam(it, feedback.blockedChannelIds, recentCounts, subscribedIds)
                }
                if (sequenceItems.isEmpty()) continue

                val woven = weaveSequenceWithCreatorShorts(
                    sequenceItems = sequenceItems,
                    anchorChannelId = promoted.channelId,
                    anchorChannelTitle = promoted.channelId,
                    anchorId = promoted.videoId,
                    seedTopic = promoted.seedTopic,
                    settings = settings,
                    blockedChannelIds = feedback.blockedChannelIds,
                    subscribedIds = subscribedIds,
                    recentCounts = recentCounts
                )
                logFeed(
                    "shorts promoted anchor=${promoted.videoId} topic='${promoted.seedTopic}' " +
                        "sequence=${sequenceItems.size} woven=${woven.size}"
                )
                return woven
            }
            return emptyList()
        } finally {
            for (item in skipped.asReversed()) {
                promotedAnchors.addFirst(item)
            }
        }
    }

    /**
     * Seed-word anchor discovery, replacing "feed raw search results" with
     * YouTube's own recommendation graph:
     *  1. If a promoted anchor exists from a full-watch/rewatch signal, chain it first.
     *  2. Otherwise select a weighted seed query (excluding any just-rejected topic).
     *  3. Spam-filter the hits and keep the top 3–5 by engagement as anchors.
     *  4. Chain one not-yet-chained, non-rejected anchor through reel_watch_sequence;
     *     its continuation is stored so a later gather pages deeper instead of
     *     re-chaining the same anchor.
     *  5. Interleave 2–3 items from the anchor/sequence creators' /shorts
     *     tabs (legit creators only: real UC ids, not blocked/placeholder).
     * Falls back to the surviving anchors themselves when no sequence can be
     * chained (e.g. Invidious-sourced results carry no sequenceParams), rather
     * than starving discovery entirely.
     */
    /**
     * Seed-word anchor discovery:
     *  1. If a promoted anchor exists from a full-watch/rewatch signal, chain it first.
     *  2. Otherwise select a weighted seed query (rotating through AI expanded niche phrases when available).
     *  3. Channel-First Seeding: search top channels for the seed query, pulling creator Shorts as anchors
     *     before falling back to raw Shorts search.
     *  4. Chain one anchor through reel_watch_sequence.
     *  5. Interleave creator Shorts with sequence items.
     */
    private suspend fun discoverAnchorSequenceItems(
        settings: UserSettings,
        feedback: ChannelFeedback,
        visitorData: String?,
        subscribedIds: Set<String>,
        excludeTopic: String? = null,
        usePromotedFirst: Boolean = true
    ): List<ShortItem> {
        if (usePromotedFirst && promotedAnchors.isNotEmpty()) {
            val promotedItems = fetchPromotedSequenceItems(
                settings = settings,
                feedback = feedback,
                visitorData = visitorData,
                subscribedIds = subscribedIds,
                excludeTopic = excludeTopic
            )
            if (promotedItems.isNotEmpty()) return promotedItems
        }

        val topicToExclude = excludeTopic ?: lastRejectedSeedTopic
        val query = nextSeedQuery(settings, excludeTopic = topicToExclude) ?: return emptyList()
        if (topicToExclude != null && lastRejectedSeedTopic != null &&
            normalizeTopicKey(topicToExclude) == normalizeTopicKey(lastRejectedSeedTopic!!)
        ) {
            lastRejectedSeedTopic = null
        }

        val recentCounts = candidatePool
            .filter { it.channelId.isNotBlank() }
            .groupingBy { it.channelId }
            .eachCount()

        fun anchorAllowed(item: ShortItem): Boolean {
            if (item.id.isBlank() || item.id in rejectedAnchorIds) return false
            if (item.id in settings.likedShortIds || item.id in settings.dislikedShortIds) return false
            if (item.channelId.isNotBlank() && item.channelId in feedback.blockedChannelIds) return false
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

        // 1. Channel-First Seeding: search top channels for query, pulling creator Shorts as anchors
        val repo = searchRepository
        if (repo != null) {
            val channelPage = runCatching {
                repo.searchFirstPage(query, SearchFilter.CHANNELS)
            }.getOrNull()
            val channels = channelPage?.items?.filterIsInstance<YouTubeSearchResult.Channel>().orEmpty().take(4)
            if (channels.isNotEmpty()) {
                val channelAnchors = mutableListOf<ShortItem>()
                for (ch in channels) {
                    if (ch.id in feedback.blockedChannelIds) continue
                    val page = runCatching {
                        shortsService.fetchChannelShortsPage(ch.id, ch.title, null)
                    }.getOrNull()
                    page?.items
                        ?.filter { anchorAllowed(it) && !isAnchorSpam(it, feedback.blockedChannelIds, recentCounts, subscribedIds) }
                        ?.take(2)
                        ?.let { channelAnchors.addAll(it) }
                }
                val anchor = channelAnchors.firstOrNull {
                    it.id !in chainedAnchorIds && it.id !in rejectedAnchorIds &&
                        (it.reelSequenceParams != null || reelContinuations.containsKey(it.id))
                } ?: channelAnchors.firstOrNull { it.id !in rejectedAnchorIds }

                if (anchor != null) {
                    chainedAnchorIds.add(anchor.id)
                    val storedContinuation = reelContinuations.remove(anchor.id)
                    val (sequence, nextContinuation) = runCatching {
                        shortsService.fetchReelSequence(
                            seedVideoId = anchor.id,
                            continuation = storedContinuation,
                            visitorData = visitorData,
                            preferredAudioLanguage = settings.preferredAudioLanguage,
                            sequenceParams = if (storedContinuation == null) anchor.reelSequenceParams else null
                        )
                    }.getOrDefault(emptyList<ShortItem>() to null)
                    if (nextContinuation != null) {
                        reelContinuations[anchor.id] = nextContinuation
                    }
                    val sequenceItems = sequence.filter {
                        isAllowed(
                            it, settings, feedback.blockedChannelIds,
                            allowPlaceholderCreator = it.fromReelSequence
                        ) && !isAnchorSpam(it, feedback.blockedChannelIds, recentCounts, subscribedIds)
                    }
                    if (sequenceItems.isNotEmpty()) {
                        val woven = weaveSequenceWithCreatorShorts(
                            sequenceItems = sequenceItems,
                            anchorChannelId = anchor.channelId,
                            anchorChannelTitle = anchor.channelTitle,
                            anchorId = anchor.id,
                            seedTopic = query,
                            settings = settings,
                            blockedChannelIds = feedback.blockedChannelIds,
                            subscribedIds = subscribedIds,
                            recentCounts = recentCounts
                        )
                        logFeed(
                            "shorts channel-first seeding query='$query' channel=${anchor.channelId} " +
                                "anchor=${anchor.id} sequence=${sequenceItems.size}"
                        )
                        return woven
                    }
                }
            }
        }

        // 2. Direct Shorts Search Fallback
        val searchResults = runCatching {
            shortsService.searchShortsByQuery(
                query = query,
                visitorData = visitorData,
                paramsOverride = InnerTubeShortsService.SHORTS_SEARCH_PARAMS,
                preferredAudioLanguage = settings.preferredAudioLanguage
            )
        }.getOrNull()?.getOrNull().orEmpty()
        if (searchResults.isEmpty()) {
            logFeed("shorts anchors query='$query' no results")
            return emptyList()
        }

        val anchors = searchResults
            .filter {
                anchorAllowed(it) &&
                    !isAnchorSpam(it, feedback.blockedChannelIds, recentCounts, subscribedIds)
            }
            .distinctBy { it.id }
            .sortedByDescending { parseShortViewCount(it.overlayViews) ?: 0L }
            .take(5)
        if (anchors.isEmpty()) {
            logFeed("shorts anchors query='$query' no survivors")
            return emptyList()
        }

        fun chainable(item: ShortItem): Boolean =
            item.reelSequenceParams != null || reelContinuations.containsKey(item.id)

        val anchor = anchors.firstOrNull {
            it.id !in chainedAnchorIds && it.id !in rejectedAnchorIds && chainable(it)
        } ?: anchors.firstOrNull { it.id !in rejectedAnchorIds && chainable(it) }
        if (anchor == null) {
            logFeed("shorts anchors query='$query' unchainable, using survivors=${anchors.size}")
            return anchors.map { it.copy(seedTopic = query) }
        }
        chainedAnchorIds.add(anchor.id)

        val storedContinuation = reelContinuations.remove(anchor.id)
        val (sequence, nextContinuation) = runCatching {
            shortsService.fetchReelSequence(
                seedVideoId = anchor.id,
                continuation = storedContinuation,
                visitorData = visitorData,
                preferredAudioLanguage = settings.preferredAudioLanguage,
                sequenceParams = if (storedContinuation == null) anchor.reelSequenceParams else null
            )
        }.getOrDefault(emptyList<ShortItem>() to null)
        if (nextContinuation != null) {
            reelContinuations[anchor.id] = nextContinuation
        }

        val sequenceItems = sequence.filter {
            isAllowed(
                it, settings, feedback.blockedChannelIds,
                allowPlaceholderCreator = it.fromReelSequence
            ) && !isAnchorSpam(it, feedback.blockedChannelIds, recentCounts, subscribedIds)
        }
        if (sequenceItems.isEmpty()) {
            logFeed("shorts anchors query='$query' anchor=${anchor.id} empty sequence, using survivors")
            return anchors.map { it.copy(seedTopic = query) }
        }

        val woven = weaveSequenceWithCreatorShorts(
            sequenceItems = sequenceItems,
            anchorChannelId = anchor.channelId,
            anchorChannelTitle = anchor.channelTitle,
            anchorId = anchor.id,
            seedTopic = query,
            settings = settings,
            blockedChannelIds = feedback.blockedChannelIds,
            subscribedIds = subscribedIds,
            recentCounts = recentCounts
        )

        logFeed(
            "shorts anchors query='$query' anchor=${anchor.id} sequence=${sequenceItems.size} " +
                "channelTied=${woven.size - sequenceItems.size}"
        )
        return woven
    }

    /**
     * Next seed query (selected categories' seedQuery + custom category seeds),
     * preserving deterministic round-robin when all weights are equal and switching to
     * weighted selection as implicit Full Watch / Instant Swipe-Away signals diverge.
     * Also rotates through AI expanded niche phrases when available for broad seed words.
     */
    private suspend fun nextSeedQuery(
        settings: UserSettings,
        excludeTopic: String? = null
    ): String? {
        val queries = ArrayList<String>()
        for (id in settings.selectedCategoryIds) {
            ShortsCategory.fromId(id)?.seedQuery?.takeIf { it.isNotBlank() }?.let { queries += it }
        }
        for (entry in settings.customCategories) {
            // Stored as "id::label::seedQuery"; fall back to label, then raw text.
            val parts = entry.split("::")
            val seed = parts.getOrNull(2)?.trim().orEmpty()
                .ifBlank { parts.getOrNull(1)?.trim().orEmpty() }
                .ifBlank { entry.trim() }
            if (seed.isNotBlank()) queries += seed
        }
        if (queries.isEmpty()) {
            // No Shorts categories selected: fall back to the Trending tab's
            // enabled categories, whose fallback queries are the same kind of
            // seed words, so anchor discovery still runs out of the box.
            for (id in settings.enabledTrendingCategories) {
                DiscoverCategory.entries.firstOrNull { it.id == id }
                    ?.fallbackQuery?.takeIf { it.isNotBlank() }
                    ?.let { queries += it }
            }
        }
        if (queries.isEmpty()) return null
        val signature = queries.joinToString("|")
        if (signature != seedQuerySignature) {
            seedQueryQueue.clear()
            seedQueryQueue.addAll(queries)
            seedQuerySignature = signature
        }

        val normalizedExcluded = excludeTopic?.let { normalizeTopicKey(it) }
        val filteredQueries = if (normalizedExcluded != null) {
            queries.filterNot { normalizeTopicKey(it) == normalizedExcluded }.ifEmpty { queries }
        } else {
            queries
        }

        val topicWeights = runCatching { recommendationDao.getAllSeedTopicWeights() }
            .getOrDefault(emptyList())
            .associate { normalizeTopicKey(it.topic) to it.weight }
        val candidateWeights = filteredQueries.map { topicWeights[normalizeTopicKey(it)] ?: DEFAULT_WEIGHT }

        val selectedBaseQuery = if (candidateWeights.distinct().size <= 1) {
            if (normalizedExcluded == null || filteredQueries.size == queries.size) {
                val query = seedQueryQueue.removeFirstOrNull() ?: return null
                seedQueryQueue.addLast(query)
                query
            } else {
                val candidate = seedQueryQueue.firstOrNull { normalizeTopicKey(it) != normalizedExcluded }
                if (candidate != null) {
                    seedQueryQueue.remove(candidate)
                    seedQueryQueue.addLast(candidate)
                    candidate
                } else {
                    filteredQueries.firstOrNull() ?: return null
                }
            }
        } else {
            val effectiveWeights = candidateWeights.map { w -> (w * w).coerceAtLeast(0.01) }
            val total = effectiveWeights.sum()
            var target = random.nextDouble() * total
            var picked: String? = null
            for (i in filteredQueries.indices) {
                target -= effectiveWeights[i]
                if (target <= 0.0) {
                    picked = filteredQueries[i]
                    break
                }
            }
            picked ?: filteredQueries.lastOrNull() ?: return null
        }

        // If AI expanded niche phrases exist for selectedBaseQuery, rotate through them
        val topicKey = normalizeTopicKey(selectedBaseQuery)
        val cachedExpansion = runCatching { recommendationDao.getSeedExpansion(topicKey) }.getOrNull()
        val phrases = if (cachedExpansion != null && cachedExpansion.expandedPhrasesJson.isNotBlank()) {
            runCatching {
                val arr = JSONArray(cachedExpansion.expandedPhrasesJson)
                (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        } else emptyList()

        if (phrases.isNotEmpty()) {
            val idx = seedExpansionRotation[topicKey] ?: 0
            val selectedPhrase = phrases[idx % phrases.size]
            seedExpansionRotation[topicKey] = (idx + 1) % phrases.size
            logFeed("shorts AI seed rotation for '$selectedBaseQuery': phrase='$selectedPhrase'")
            return selectedPhrase
        }

        return selectedBaseQuery
    }

    /**
     * Fetches every channel's Shorts in parallel but returns as soon as enough
     * unseen candidates are in hand (or a deadline passes) instead of awaiting
     * the slowest of dozens of channel fetches. Remaining fetches are cancelled
     * best-effort; ones blocked inside a synchronous HTTP call finish in the
     * background and their results are dropped. Fetches run in [backgroundScope]
     * so a cancelled gather (superseded reload) does not strand them mid-flight
     * more than necessary and results still land in the unlimited channel.
     */
    private suspend fun fetchChannelsEarlyExit(
        channels: List<ChannelCandidate>,
        settings: UserSettings,
        seenIds: Set<String>
    ): List<ChannelFetch> {
        if (channels.isEmpty()) return emptyList()
        val results = Channel<Pair<Int, ChannelFetch>>(Channel.UNLIMITED)
        val jobs = channels.mapIndexed { index, channel ->
            backgroundScope.launch {
                val items = runCatching {
                    fetchChannelItemsUntilUnseen(channel, settings, seenIds)
                }.getOrDefault(emptyList())
                results.trySend(index to ChannelFetch(channel, items))
            }
        }
        val fetched = ArrayList<Pair<Int, ChannelFetch>>()
        var unseen = 0
        val deadline = System.currentTimeMillis() + GATHER_FETCH_DEADLINE_MS
        try {
            while (fetched.size < channels.size) {
                val remainingMs = deadline - System.currentTimeMillis()
                if (remainingMs <= 0L) break
                val result = withTimeoutOrNull(remainingMs) { results.receive() } ?: break
                fetched += result
                unseen += result.second.items.count { it.id !in seenIds }
                if (unseen >= GATHER_EARLY_EXIT_UNSEEN) break
            }
        } finally {
            if (fetched.size < channels.size) {
                jobs.forEach { it.cancel() }
            }
            results.close()
        }
        // Completion order is nondeterministic on a thread pool; restore the
        // channel priority order awaitAll used to guarantee.
        return fetched.sortedBy { it.first }.map { it.second }
    }

    private suspend fun fetchChannelItemsUntilUnseen(
        channel: ChannelCandidate,
        settings: UserSettings,
        seenIds: Set<String>,
        maxPagesPerPass: Int = 4
    ): List<ShortItem> {
        val accumulated = mutableListOf<ShortItem>()
        var pagesFetched = 0
        val now = System.currentTimeMillis()

        while (pagesFetched < maxPagesPerPass && channel.id !in exhaustedChannels) {
            val pageItems = fetchNextChannelPage(channel)
            if (pageItems.isEmpty()) break
            accumulated.addAll(pageItems)
            pagesFetched++

            val hasUnseen = pageItems.any { item ->
                !isSeenRecently(item, settings, seenIds, now)
            }
            if (hasUnseen) break
        }
        return accumulated
    }

    /**
     * Fetches the deepest not-yet-read Shorts page for a channel. The first call reads page
     * one; later calls follow the stored continuation, which is what lets the feed keep
     * scrolling instead of returning the same first page as duplicates.
     */
    private suspend fun fetchNextChannelPage(channel: ChannelCandidate): List<ShortItem> {
        if (channel.id in exhaustedChannels) return emptyList()

        val continuation = channelContinuations[channel.id]
        val page = runCatching {
            shortsService.fetchChannelShortsPage(
                channelId = channel.id,
                channelName = channel.name,
                continuation = continuation
            )
        }.getOrNull()

        // A network failure must not permanently exhaust the channel; retry it next pass.
        if (page == null || !page.success) return emptyList()

        val next = page.nextContinuation?.takeIf { it.isNotBlank() }
        if (next != null) {
            channelContinuations[channel.id] = next
        } else {
            channelContinuations.remove(channel.id)
            // An empty first page can be a transient bot/HTTP-200 error, so do not write
            // that channel off for the whole session. A real final page has items.
            if (page.items.isNotEmpty() || continuation != null) {
                exhaustedChannels.add(channel.id)
            }
        }
        return page.items
    }

    private suspend fun refreshOneHopChannels(
        likedChannels: List<ChannelCandidate>,
        directIds: Set<String>,
        blockedChannels: Set<String>
    ) {
        val feedbackList = runCatching { recommendationDao.getAllFeedback() }.getOrDefault(emptyList())
        val likedVideoIdsByChannel = feedbackList
            .filter { it.feedbackType == FEEDBACK_LIKE }
            .groupBy({ it.channelId }, { it.videoId })
        val allLikedVideoIds = feedbackList
            .filter { it.feedbackType == FEEDBACK_LIKE }
            .map { it.videoId }
            .filter { it.isNotBlank() }

        val signature = listOf(
            likedChannels.map { it.id }.sorted().joinToString("|"),
            directIds.sorted().joinToString("|"),
            blockedChannels.sorted().joinToString("|"),
            allLikedVideoIds.sorted().joinToString("|")
        ).joinToString("#")
        if (signature == oneHopSignature) return

        oneHopSignature = signature
        oneHopChannels.clear()

        // Seeds are independent lookups; fetch them in parallel (bounded)
        // instead of one sequential chain of browses/reel calls. Map inserts
        // below stay sequential so the channel caps remain deterministic.
        val seedGate = Semaphore(4)
        val seedResults = coroutineScope {
            likedChannels.take(MAX_LIKED_HOP_SEEDS).map { liked ->
                async {
                    seedGate.withPermit {
                        var followed = runCatching { shortsService.fetchFollowedChannels(liked.id) }
                            .getOrDefault(emptyList())
                            .take(MAX_ONE_HOP_CHANNELS_PER_LIKE)

                        if (followed.isEmpty()) {
                            val videoIds = likedVideoIdsByChannel[liked.id].orEmpty()
                            val relatedList = mutableListOf<Pair<String, String>>()
                            for (videoId in videoIds.take(3)) {
                                val rel = runCatching { shortsService.fetchRelatedCreators(videoId) }
                                    .getOrDefault(emptyList())
                                relatedList.addAll(rel)
                                if (relatedList.size >= MAX_ONE_HOP_CHANNELS_PER_LIKE) break
                            }
                            followed = relatedList.take(MAX_ONE_HOP_CHANNELS_PER_LIKE)
                        }
                        liked to followed
                    }
                }
            }.awaitAll()
        }

        for ((liked, followed) in seedResults) {
            logFeed("shorts likedHop seed=${liked.id} followed=${followed.size}")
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
                twoHopDao?.insertIfAbsent(
                    PoolChannelEntity(
                        channelUrl = cleanId,
                        channelName = cleanName,
                        sourceTier = 2,
                        discoveredViaChannelUrl = liked.id,
                        poolWeight = 3.5
                    )
                )
                if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
            }
            if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
        }

        // Fallback: if oneHopChannels is still empty but the user has liked video IDs, fetch related creators for those liked videos directly (in parallel).
        if (oneHopChannels.isEmpty() && allLikedVideoIds.isNotEmpty()) {
            val relResults = coroutineScope {
                allLikedVideoIds.take(MAX_LIKED_HOP_SEEDS).map { videoId ->
                    async {
                        videoId to runCatching { shortsService.fetchRelatedCreators(videoId) }
                            .getOrDefault(emptyList())
                    }
                }.awaitAll()
            }
            for ((videoId, rel) in relResults) {
                for ((id, name) in rel) {
                    val cleanId = id.trim()
                    val cleanName = name.trim().removePrefix("@")
                    if (!cleanId.startsWith("UC") || cleanId in directIds ||
                        cleanId in blockedChannels || cleanName.isBlank() ||
                        isPlaceholderCreator(cleanName)
                    ) {
                        continue
                    }
                    oneHopChannels.putIfAbsent(cleanId, cleanName)
                    twoHopDao?.insertIfAbsent(
                        PoolChannelEntity(
                            channelUrl = cleanId,
                            channelName = cleanName,
                            sourceTier = 2,
                            discoveredViaChannelUrl = videoId,
                            poolWeight = 3.5
                        )
                    )
                    if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
                }
                if (oneHopChannels.size >= MAX_ONE_HOP_CHANNELS) break
            }
        }

        logFeed("shorts likedOneHop channels=${oneHopChannels.size} from=${likedChannels.size}")
    }

    suspend fun expandSeedChannel(
        channelId: String,
        channelName: String
    ): Int = withContext(Dispatchers.IO) {
        var count = 0

        // 1. Scrape Creator's Public "Channels" Tab (Featured Channels)
        val followed = runCatching { shortsService.fetchFollowedChannels(channelId) }
            .getOrDefault(emptyList())
        for ((fId, fName) in followed) {
            val cleanId = fId.trim()
            val cleanName = fName.trim().removePrefix("@")
            if (cleanId.startsWith("UC") && cleanName.isNotBlank() && !isPlaceholderCreator(cleanName)) {
                oneHopChannels.putIfAbsent(cleanId, cleanName)
                twoHopDao?.insertIfAbsent(
                    PoolChannelEntity(
                        channelUrl = cleanId,
                        channelName = cleanName,
                        sourceTier = 2,
                        discoveredViaChannelUrl = channelId,
                        poolWeight = 3.5
                    )
                )
                count++
            }
        }

        // 2. Collab & Search Expansion: search "<channelName> collab"
        val collabQuery = "$channelName collab"
        val searchResults = runCatching { shortsService.searchShortsByQuery(collabQuery, null, null, "en") }
            .getOrNull()?.getOrNull().orEmpty()
        for (item in searchResults) {
            val cId = item.channelId.trim()
            val cName = item.channelTitle.trim().removePrefix("@")
            if (cId.startsWith("UC") && cId != channelId && cName.isNotBlank() && !isPlaceholderCreator(cName)) {
                oneHopChannels.putIfAbsent(cId, cName)
                twoHopDao?.insertIfAbsent(
                    PoolChannelEntity(
                        channelUrl = cId,
                        channelName = cName,
                        sourceTier = 2,
                        discoveredViaChannelUrl = channelId,
                        poolWeight = 3.5
                    )
                )
                count++
            }
        }

        // 3. Handle Extraction from channel Shorts
        val channelPage = runCatching { shortsService.fetchChannelShortsPage(channelId, channelName, null) }.getOrNull()
        if (channelPage != null) {
            for (short in channelPage.items.take(8)) {
                val repo = searchRepository
                if (repo != null) {
                    val handles = repo.extractHandlesFromText(short.title)
                    for (handle in handles) {
                        val resolved = repo.resolveHandleOrUrlToChannel(handle)
                        if (resolved != null && resolved.first.startsWith("UC") && resolved.first != channelId) {
                            oneHopChannels.putIfAbsent(resolved.first, resolved.second)
                            twoHopDao?.insertIfAbsent(
                                PoolChannelEntity(
                                    channelUrl = resolved.first,
                                    channelName = resolved.second,
                                    sourceTier = 2,
                                    discoveredViaChannelUrl = channelId,
                                    poolWeight = 3.5
                                )
                            )
                            count++
                        }
                    }
                }
            }
        }
        logFeed("expandSeedChannel for $channelId found $count neighbor channels")
        count
    }

    private fun isAllowed(
        item: ShortItem,
        settings: UserSettings,
        blockedChannelIds: Set<String> = settings.blockedShortChannelIds,
        // Reel-sequence entries carry no channel identity; exempt only the
        // placeholder check for them (identity enriches on play), never the
        // liked/disliked/blocked checks above.
        allowPlaceholderCreator: Boolean = false
    ): Boolean {
        if (item.id.isBlank()) return false
        if (item.id in settings.likedShortIds || item.id in settings.dislikedShortIds) return false
        if (item.channelId.isNotBlank() && item.channelId in blockedChannelIds) return false
        if (!allowPlaceholderCreator && isPlaceholderCreator(item.channelTitle)) return false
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
     * Round-robin across creators so one channel cannot swallow the page. Liked channels and
     * high-affinity channels get two slots per round, while weighted channels sort ahead within
     * their tier.
     */
    private fun orderRoundRobin(
        items: List<ShortItem>,
        lastChannelId: String?,
        likedChannelIds: Set<String>,
        channelWeights: Map<String, Double> = emptyMap()
    ): List<ShortItem> {
        if (items.size < 2) return items
        val groups = LinkedHashMap<String, MutableList<ShortItem>>()
        for (item in items) {
            val key = item.channelId.ifBlank { item.id }
            groups.getOrPut(key) { ArrayList() }.add(item)
        }

        val likedKeys = groups.keys
            .filter { it in likedChannelIds }
            .sortedByDescending { channelWeights[it] ?: DEFAULT_WEIGHT }
        val otherKeys = groups.keys
            .filterNot { it in likedChannelIds }
            .sortedByDescending { channelWeights[it] ?: DEFAULT_WEIGHT }
        val keys = (likedKeys + otherKeys).toMutableList()
        if (lastChannelId != null && keys.contains(lastChannelId)) {
            keys.remove(lastChannelId)
            keys.add(lastChannelId)
        }

        val ordered = ArrayList<ShortItem>(items.size)
        // A per-channel cursor is required: liked/high-weight channels take two slots per round,
        // and a shared round index would add the same item twice instead of advancing.
        val positions = HashMap<String, Int>()
        while (ordered.size < items.size) {
            var added = false
            for (key in keys) {
                val group = groups.getValue(key)
                val weight = channelWeights[key] ?: DEFAULT_WEIGHT
                val perRound = if (key in likedChannelIds || weight >= DOUBLE_SLOT_WEIGHT_THRESHOLD) 2 else 1
                repeat(perRound) {
                    val position = positions[key] ?: 0
                    if (position < group.size) {
                        ordered.add(group[position])
                        positions[key] = position + 1
                        added = true
                    }
                }
            }
            if (!added) break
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
            // Liking a new creator should make its Shorts tab eligible from the top again,
            // even if an earlier discovery pass had already walked it to the end.
            if (feedbackType == FEEDBACK_LIKE) {
                if (short.channelId.isNotBlank()) {
                    exhaustedChannels.remove(short.channelId)
                    channelContinuations.remove(short.channelId)
                }
                val repo = searchRepository
                if (repo != null && short.title.isNotBlank()) {
                    val handles = repo.extractHandlesFromText(short.title)
                    for (handle in handles) {
                        val resolved = runCatching { repo.resolveHandleOrUrlToChannel(handle) }.getOrNull()
                        if (resolved != null && resolved.first.startsWith("UC") && resolved.first != short.channelId) {
                            val (cId, cTitle) = resolved
                            oneHopChannels.putIfAbsent(cId, cTitle)
                            twoHopDao?.insertIfAbsent(
                                PoolChannelEntity(
                                    channelUrl = cId,
                                    channelName = cTitle,
                                    sourceTier = 2,
                                    discoveredViaChannelUrl = short.channelId.ifBlank { short.id },
                                    poolWeight = 3.5
                                )
                            )
                            logFeed("setLike discovered tagged collaborator $cTitle ($cId) from handle $handle")
                        }
                    }
                }
            }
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
            for (i in 0 until promotedAnchors.size) {
                val anchor = promotedAnchors[i]
                if (anchor.videoId == videoId && anchor.channelId.isBlank()) {
                    promotedAnchors[i] = anchor.copy(channelId = channelId)
                }
            }
        }
    }

    private fun extractTopicFromTitle(title: String): String? {
        if (title.isBlank()) return null
        val hashtag = title.split(Regex("\\s+"))
            .firstOrNull { it.startsWith("#") && it.length > 2 }
            ?.removePrefix("#")
            ?.lowercase()
        return hashtag
    }

    /**
     * Evaluates implicit watch signals and updates Room weights + anchor state:
     *  - Full Watch / Rewatch (>= 85% watched or looped): increments channelId & seedTopic weights,
     *    and promotes videoId to be the next anchor passed into reel_watch_sequence.
     *  - Instant Swipe-Away (< 2.5s watched on a rendered frame): decrements seedTopic weight,
     *    discards remaining queued items from that reel_watch_sequence chain, and marks the anchor
     *    rejected so the feed switches to a different anchor immediately.
     */
    suspend fun recordWatch(
        short: ShortItem,
        completionPercent: Double,
        watchedMs: Long,
        looped: Boolean = false,
        renderedFrame: Boolean = true
    ): WatchSignalOutcome = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val effectiveCompletion = if (looped) maxOf(completionPercent, 100.0) else completionPercent
        recordSeenInternal(short, effectiveCompletion)

        if (short.id.isBlank()) return@withContext WatchSignalOutcome.Neutral

        val seedTopic = short.seedTopic?.trim()?.takeIf { it.isNotBlank() }
            ?: extractTopicFromTitle(short.title)

        if (looped || completionPercent >= WATCH_COMPLETE_PERCENT) {
            val channelDelta = if (looped) REWATCH_CHANNEL_DELTA else FULL_WATCH_CHANNEL_DELTA
            val topicDelta = if (looped) REWATCH_TOPIC_DELTA else FULL_WATCH_TOPIC_DELTA

            if (short.channelId.isNotBlank()) {
                val existingChannel = recommendationDao.getChannelWeight(short.channelId)
                val newWeight = ((existingChannel?.weight ?: DEFAULT_WEIGHT) + channelDelta)
                    .coerceIn(MIN_CHANNEL_WEIGHT, MAX_CHANNEL_WEIGHT)
                val cleanTitle = short.channelTitle.trim().removePrefix("@")
                val storedName = cleanTitle.takeIf { it.isNotBlank() && !isPlaceholderCreator(it) }
                    ?: existingChannel?.channelName
                    ?: ""
                recommendationDao.upsertChannelWeight(
                    ChannelWeightEntity(
                        channelId = short.channelId,
                        channelName = storedName,
                        weight = newWeight,
                        fullWatchCount = (existingChannel?.fullWatchCount ?: 0) + 1,
                        lastUpdated = now
                    )
                )
            }

            if (seedTopic != null) {
                val topicKey = normalizeTopicKey(seedTopic)
                val existingTopic = recommendationDao.getSeedTopicWeight(topicKey)
                val newWeight = ((existingTopic?.weight ?: DEFAULT_WEIGHT) + topicDelta)
                    .coerceIn(MIN_TOPIC_WEIGHT, MAX_TOPIC_WEIGHT)
                recommendationDao.upsertSeedTopicWeight(
                    SeedTopicWeightEntity(
                        topic = topicKey,
                        weight = newWeight,
                        fullWatchCount = (existingTopic?.fullWatchCount ?: 0) + 1,
                        quickSwipeCount = existingTopic?.quickSwipeCount ?: 0,
                        lastUpdated = now
                    )
                )
            }

            poolMutex.withLock {
                promotedAnchors.removeAll { it.videoId == short.id }
                promotedAnchors.addFirst(
                    PromotedAnchor(
                        videoId = short.id,
                        sequenceParams = short.reelSequenceParams,
                        seedTopic = seedTopic,
                        channelId = short.channelId
                    )
                )
                while (promotedAnchors.size > MAX_PROMOTED_ANCHORS) {
                    promotedAnchors.removeLast()
                }
                chainedAnchorIds.remove(short.id)
                rejectedAnchorIds.remove(short.id)
                if (seedTopic != null && lastRejectedSeedTopic != null &&
                    normalizeTopicKey(seedTopic) == normalizeTopicKey(lastRejectedSeedTopic!!)
                ) {
                    lastRejectedSeedTopic = null
                }
            }

            logFeed(
                "shorts signal=FULL_WATCH video=${short.id} channel=${short.channelId} " +
                    "topic=$seedTopic looped=$looped pct=${"%.1f".format(effectiveCompletion)}"
            )
            return@withContext WatchSignalOutcome.FullWatch(
                videoId = short.id,
                channelId = short.channelId,
                seedTopic = seedTopic,
                looped = looped
            )
        }

        if (renderedFrame && watchedMs in 0 until INSTANT_SWIPE_AWAY_MS) {
            if (seedTopic != null) {
                val topicKey = normalizeTopicKey(seedTopic)
                val existingTopic = recommendationDao.getSeedTopicWeight(topicKey)
                val newWeight = ((existingTopic?.weight ?: DEFAULT_WEIGHT) - INSTANT_SWIPE_TOPIC_PENALTY)
                    .coerceAtLeast(MIN_TOPIC_WEIGHT)
                recommendationDao.upsertSeedTopicWeight(
                    SeedTopicWeightEntity(
                        topic = topicKey,
                        weight = newWeight,
                        fullWatchCount = existingTopic?.fullWatchCount ?: 0,
                        quickSwipeCount = (existingTopic?.quickSwipeCount ?: 0) + 1,
                        lastUpdated = now
                    )
                )
            }

            val badAnchorId = short.reelAnchorId?.trim()?.takeIf { it.isNotBlank() }
            poolMutex.withLock {
                if (badAnchorId != null) {
                    candidatePool.removeAll { it.reelAnchorId == badAnchorId }
                    reelContinuations.remove(badAnchorId)
                    rejectedAnchorIds.add(badAnchorId)
                    promotedAnchors.removeAll { it.videoId == badAnchorId }
                }
                promotedAnchors.removeAll { it.videoId == short.id }
                reelContinuations.remove(short.id)
                rejectedAnchorIds.add(short.id)
                if (seedTopic != null) {
                    lastRejectedSeedTopic = normalizeTopicKey(seedTopic)
                }
            }

            logFeed(
                "shorts signal=INSTANT_SWIPE_AWAY video=${short.id} anchor=$badAnchorId " +
                    "topic=$seedTopic watchedMs=$watchedMs"
            )
            return@withContext WatchSignalOutcome.InstantSwipeAway(
                videoId = short.id,
                seedTopic = seedTopic,
                discardedAnchorId = badAnchorId
            )
        }

        WatchSignalOutcome.Neutral
    }

    /** Permanently blocks a channel in Room and drops all queued items from that creator. */
    suspend fun blockChannel(channelId: String, channelTitle: String) = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return@withContext
        val cleanTitle = channelTitle.trim().removePrefix("@")
            .takeIf { it.isNotBlank() && !isPlaceholderCreator(it) }
            ?: cleanId

        recommendationDao.insertBlockedChannel(
            BlockedShortChannelEntity(
                channelId = cleanId,
                channelName = cleanTitle,
                blockedAt = System.currentTimeMillis()
            )
        )
        poolMutex.withLock {
            candidatePool.removeAll { it.channelId == cleanId }
            oneHopChannels.remove(cleanId)
            oneHopSignature = null
            promotedAnchors.removeAll { it.channelId == cleanId }
            channelContinuations.remove(cleanId)
        }
        logFeed("shorts signal=BLOCK_CHANNEL channel=$cleanId ($cleanTitle)")
    }

    /** Removes a channel from the permanent Room blocklist so its Shorts can reappear. */
    suspend fun unblockChannel(channelId: String) = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return@withContext
        recommendationDao.deleteBlockedChannel(cleanId)
        poolMutex.withLock {
            exhaustedChannels.remove(cleanId)
            oneHopSignature = null
        }
    }

    /** Fetches reel_watch_sequence items for the most recently promoted Full-Watch anchor. */
    suspend fun fetchPromotedAnchorShorts(
        existingIds: Set<String>,
        settings: UserSettings,
        visitorData: String?,
        count: Int = 8
    ): List<ShortItem> = withContext(Dispatchers.IO) {
        if (count <= 0) return@withContext emptyList()
        poolMutex.withLock {
            if (promotedAnchors.isEmpty()) return@withContext emptyList()
            val feedback = readChannelFeedback(settings)
            val subscribedIds = runCatching { subscriptionDao.getAllOnce() }
                .getOrDefault(emptyList())
                .mapNotNull { it.channelId.takeIf { id -> id.isNotBlank() } }
                .toHashSet()
            val items = fetchPromotedSequenceItems(
                settings = settings,
                feedback = feedback,
                visitorData = visitorData,
                subscribedIds = subscribedIds
            )
            items.asSequence()
                .filter { it.id !in existingIds }
                .filter {
                    isAllowed(
                        it, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = it.fromReelSequence
                    )
                }
                .distinctBy { it.id }
                .take(count)
                .toList()
        }
    }

    /**
     * Immediately pivots away from a rejected anchor/topic after an Instant Swipe-Away
     * so the next swipes follow a fresh reel_watch_sequence chain.
     */
    suspend fun fetchDifferentAnchorShorts(
        existingIds: Set<String>,
        excludeAnchorId: String?,
        excludeTopic: String?,
        settings: UserSettings,
        visitorData: String?,
        count: Int = 10
    ): List<ShortItem> = withContext(Dispatchers.IO) {
        if (count <= 0) return@withContext emptyList()
        poolMutex.withLock {
            val cleanAnchor = excludeAnchorId?.trim()?.takeIf { it.isNotBlank() }
            if (cleanAnchor != null) {
                candidatePool.removeAll { it.reelAnchorId == cleanAnchor }
                reelContinuations.remove(cleanAnchor)
                rejectedAnchorIds.add(cleanAnchor)
                promotedAnchors.removeAll { it.videoId == cleanAnchor }
            }
            val feedback = readChannelFeedback(settings)
            val subscribedIds = runCatching { subscriptionDao.getAllOnce() }
                .getOrDefault(emptyList())
                .mapNotNull { it.channelId.takeIf { id -> id.isNotBlank() } }
                .toHashSet()
            val items = discoverAnchorSequenceItems(
                settings = settings,
                feedback = feedback,
                visitorData = visitorData,
                subscribedIds = subscribedIds,
                excludeTopic = excludeTopic,
                usePromotedFirst = true
            )
            items.asSequence()
                .filter { it.id !in existingIds }
                .filter {
                    isAllowed(
                        it, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = it.fromReelSequence
                    )
                }
                .distinctBy { it.id }
                .take(count)
                .toList()
        }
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

    /** Drops queued Shorts and pagination cursors when the user clears their Shorts profile. */
    suspend fun resetFeedback() = withContext(Dispatchers.IO) {
        poolMutex.withLock {
            candidatePool.clear()
            channelContinuations.clear()
            exhaustedChannels.clear()
            oneHopChannels.clear()
            oneHopSignature = null
            promotedAnchors.clear()
            rejectedAnchorIds.clear()
            reelContinuations.clear()
            chainedAnchorIds.clear()
            seedQueryQueue.clear()
            seedQuerySignature = null
            lastRejectedSeedTopic = null
        }
    }
}
