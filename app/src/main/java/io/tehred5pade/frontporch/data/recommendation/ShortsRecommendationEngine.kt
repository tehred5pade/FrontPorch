package io.tehred5pade.frontporch.data.recommendation

import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.innertube.InnerTubeShortsService
import io.tehred5pade.frontporch.data.innertube.ShortsFeedSource
import io.tehred5pade.frontporch.data.local.RecommendationDao
import io.tehred5pade.frontporch.data.local.SeenShortEntity
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.prefs.ShortRepeatCooldown
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

        private const val FEEDBACK_LIKE = "LIKE"
        private const val FEEDBACK_DISLIKE = "DISLIKE"

        /** Keep discovery bounded when a user follows or likes many channels. */
        private const val MAX_SUBSCRIBED_CHANNELS = 24
        private const val MAX_LIKED_CHANNELS = 24
        private const val MAX_LIKED_HOP_SEEDS = 12
        private const val MAX_ONE_HOP_CHANNELS_PER_LIKE = 8
        private const val MAX_ONE_HOP_CHANNELS = 60

        private const val SEEN_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
        private const val MAX_MIX_ITEMS = 256
    }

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

    /** Cached one-hop channels, invalidated when liked/blocked/direct channel sets change. */
    private val oneHopChannels = LinkedHashMap<String, String>()
    private var oneHopSignature: String? = null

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
                    isAllowed(
                        item, settings, feedback.blockedChannelIds,
                        allowPlaceholderCreator = item.fromReelSequence
                    )
            }
            candidatePool.clear()
            candidatePool.addAll(keep)

            if (candidatePool.size < count) {
                val known = candidatePool.mapTo(HashSet()) { it.id }
                val gathered = gatherCandidates(settings, feedback, seenIds, visitorData)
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

            val orderedSingleHop = orderRoundRobin(singleHopUnseen, lastChannelId, likedIds)
            val orderedDirect = orderRoundRobin(directUnseen, lastChannelId, likedIds)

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

                val orderedSingleHopSeen = orderRoundRobin(singleHopSeen, lastChannelId, likedIds)
                val orderedDirectSeen = orderRoundRobin(directSeen, lastChannelId, likedIds)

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
        feedback: ChannelFeedback,
        seenIds: Set<String>,
        visitorData: String?
    ): List<ShortItem> {
        val subscriptions = runCatching { subscriptionDao.getAllOnce() }

            .getOrDefault(emptyList())
            .filter { it.channelId.isNotBlank() }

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
            .take(MAX_SUBSCRIBED_CHANNELS)
            .filterNot { it.channelId in blocked }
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

        val likedSeeds = subscribedChannels.filter { it.liked } + likedChannels
        refreshOneHopChannels(likedSeeds, directIds, blocked)

        // Include channels stored in local Room database (twoHopDao pool channels)
        for (poolCh in poolChannels) {
            val cId = poolCh.channelUrl.trim()
            val cName = poolCh.channelName.trim().removePrefix("@")
            if (cId.startsWith("UC") && cId !in directIds && cId !in blocked && cName.isNotBlank() && !isPlaceholderCreator(cName)) {
                oneHopChannels.putIfAbsent(cId, cName)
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
        channels.addAll(subscribedChannels.filterNot { it.liked })
        channels.addAll(likedChannels.filterNot { it in likedSeeds })
        channels.addAll(oneHopChannelList)

        val fetched = coroutineScope {
            channels.map { channel ->
                async {
                    val items = fetchChannelItemsUntilUnseen(channel, settings, seenIds)
                    ChannelFetch(channel, items)
                }
            }.awaitAll()
        }

        val oneHopItems = fetched.asSequence()
            .filter { it.channel.id in oneHopChannels.keys }
            .flatMap { it.items }
            .toList()
        logFeed(
            "shorts oneHopChannels=${oneHopChannelList.size} " +
                "oneHopFetched=${oneHopItems.size} allFetched=${fetched.sumOf { it.items.size }}"
        )

        val anchorItems = discoverAnchorSequenceItems(
            settings = settings,
            feedback = feedback,
            visitorData = visitorData,
            subscribedIds = subscriptions.mapTo(HashSet()) { it.channelId }
        )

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

    /**
     * Seed-word anchor discovery, replacing "feed raw search results" with
     * YouTube's own recommendation graph:
     *  1. Search with ONE seed query (Shorts filter, relevance order — never
     *     upload-date, which is where the bot spam lives).
     *  2. Spam-filter the hits and keep the top 3–5 by engagement as anchors.
     *  3. Chain one not-yet-chained anchor through reel_watch_sequence; its
     *     continuation is stored so a later gather pages deeper instead of
     *     re-chaining the same anchor.
     *  4. Interleave 2–3 items from the anchor/sequence creators' own /shorts
     *     tabs (legit creators only: real UC ids, not blocked/placeholder).
     * Falls back to the surviving anchors themselves when no sequence can be
     * chained (e.g. Invidious-sourced results carry no sequenceParams), rather
     * than starving discovery entirely.
     */
    private suspend fun discoverAnchorSequenceItems(
        settings: UserSettings,
        feedback: ChannelFeedback,
        visitorData: String?,
        subscribedIds: Set<String>
    ): List<ShortItem> {
        val query = nextSeedQuery(settings) ?: return emptyList()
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

        val recentCounts = candidatePool
            .filter { it.channelId.isNotBlank() }
            .groupingBy { it.channelId }
            .eachCount()

        fun spam(item: ShortItem): Boolean = isLikelySpam(
            ShortCandidate(
                videoId = item.id,
                title = item.title,
                channelId = item.channelId,
                viewCount = parseShortViewCount(item.overlayViews),
                durationSeconds = item.durationSeconds.takeIf { it > 0 }
            ),
            settings.blockedShortChannelIds,
            recentCounts,
            item.channelId.isNotBlank() && item.channelId in subscribedIds
        )

        // Anchor-specific gate: same rules as isAllowed except the placeholder-
        // creator rejection. WEB search lockups carry no channel identity at
        // all, so every hit arrives as "YouTube Creator" — but anchors are only
        // chain seeds; real identities come from the sequence/channel items,
        // which still go through the full isAllowed gate below.
        fun anchorAllowed(item: ShortItem): Boolean {
            if (item.id.isBlank()) return false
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

        val anchors = searchResults
            .filter { anchorAllowed(it) && !spam(it) }
            .distinctBy { it.id }
            .sortedByDescending { parseShortViewCount(it.overlayViews) ?: 0L }
            .take(5)
        if (anchors.isEmpty()) {
            logFeed("shorts anchors query='$query' no survivors")
            return emptyList()
        }

        fun chainable(item: ShortItem): Boolean =
            item.reelSequenceParams != null || reelContinuations.containsKey(item.id)

        val anchor = anchors.firstOrNull { it.id !in chainedAnchorIds && chainable(it) }
            ?: anchors.firstOrNull { chainable(it) }
        if (anchor == null) {
            logFeed("shorts anchors query='$query' unchainable, using survivors=${anchors.size}")
            return anchors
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
            ) && !spam(it)
        }
        if (sequenceItems.isEmpty()) {
            logFeed("shorts anchors query='$query' anchor=${anchor.id} empty sequence, using survivors")
            return anchors
        }

        // Interleave a few items from the anchor/sequence creators' /shorts tabs.
        val woven = mutableListOf<ShortItem>()
        val channelQueue = ArrayDeque<ShortItem>()
        val creatorIds = LinkedHashSet<String>()
        if (anchor.channelId.startsWith("UC")) creatorIds.add(anchor.channelId)
        sequenceItems.forEach { item ->
            if (item.channelId.startsWith("UC")) creatorIds.add(item.channelId)
        }
        for (creatorId in creatorIds.take(2)) {
            val creatorName = sequenceItems.firstOrNull { it.channelId == creatorId }?.channelTitle
                ?: anchor.channelTitle.takeIf { anchor.channelId == creatorId }
                ?: creatorId
            val page = runCatching {
                shortsService.fetchChannelShortsPage(creatorId, creatorName, null)
            }.getOrNull()
            page?.items
                ?.filter { isAllowed(it, settings, feedback.blockedChannelIds) && !spam(it) }
                ?.take(3)
                ?.let { channelQueue.addAll(it) }
        }
        sequenceItems.forEachIndexed { index, item ->
            woven += item
            if ((index + 1) % 4 == 0 && channelQueue.isNotEmpty()) {
                woven += channelQueue.removeFirst()
            }
        }
        woven.addAll(channelQueue)

        logFeed(
            "shorts anchors query='$query' anchor=${anchor.id} sequence=${sequenceItems.size} " +
                "channelTied=${woven.size - sequenceItems.size}"
        )
        return woven
    }

    /**
     * Next seed query (selected categories' seedQuery + custom category seeds),
     * consumed round-robin across gathers so each gather chains a different
     * seed word instead of re-searching the same one. The queue rebuilds when
     * the selected categories/custom seeds change.
     */
    private fun nextSeedQuery(settings: UserSettings): String? {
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
        val query = seedQueryQueue.removeFirstOrNull() ?: return null
        seedQueryQueue.addLast(query)
        return query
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

        for (liked in likedChannels.take(MAX_LIKED_HOP_SEEDS)) {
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

        // Fallback: if oneHopChannels is still empty but the user has liked video IDs, fetch related creators for those liked videos directly
        if (oneHopChannels.isEmpty() && allLikedVideoIds.isNotEmpty()) {
            for (videoId in allLikedVideoIds.take(MAX_LIKED_HOP_SEEDS)) {
                val rel = runCatching { shortsService.fetchRelatedCreators(videoId) }
                    .getOrDefault(emptyList())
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
        // A per-channel cursor is required: liked channels take two slots per round, and a
        // shared round index would add the same item twice instead of advancing.
        val positions = HashMap<String, Int>()
        while (ordered.size < items.size) {
            var added = false
            for (key in keys) {
                val group = groups.getValue(key)
                val perRound = if (key in likedChannelIds) 2 else 1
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

    /** Drops queued Shorts and pagination cursors when the user clears their Shorts profile. */
    suspend fun resetFeedback() = withContext(Dispatchers.IO) {
        poolMutex.withLock {
            candidatePool.clear()
            channelContinuations.clear()
            exhaustedChannels.clear()
            oneHopChannels.clear()
            oneHopSignature = null
        }
    }
}
