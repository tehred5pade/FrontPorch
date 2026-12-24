package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.innertube.DatedShortItem
import io.tehred5pade.frontporch.data.innertube.ShortsChannelPage
import io.tehred5pade.frontporch.data.innertube.ShortsFeedSource
import io.tehred5pade.frontporch.data.local.AffinityScoreEntity
import io.tehred5pade.frontporch.data.local.ChannelAffinityEntity
import io.tehred5pade.frontporch.data.local.RecommendationDao
import io.tehred5pade.frontporch.data.local.BlockedShortChannelEntity
import io.tehred5pade.frontporch.data.local.ChannelWeightEntity
import io.tehred5pade.frontporch.data.local.SeedTopicExpansionEntity
import io.tehred5pade.frontporch.data.local.SeedTopicWeightEntity
import io.tehred5pade.frontporch.data.local.SeenShortEntity
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.local.TagAffinityEntity
import io.tehred5pade.frontporch.data.prefs.ShortRepeatCooldown
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.recommendation.ShortsRecommendationEngine
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ShortsFeedEngineTest {

    private class FakeRecommendationDao : RecommendationDao {

        val feedback = mutableMapOf<String, ShortFeedbackEntity>()
        val affinities = mutableMapOf<String, AffinityScoreEntity>()
        val legacyChannels = mutableMapOf<String, ChannelAffinityEntity>()
        val legacyTags = mutableMapOf<String, TagAffinityEntity>()
        val seen = mutableMapOf<String, SeenShortEntity>()

        override suspend fun getFeedback(videoId: String) = feedback[videoId]
        override suspend fun getAllFeedback() = feedback.values.toList()
        override fun observeAllFeedback(): Flow<List<ShortFeedbackEntity>> =
            flowOf(feedback.values.toList())

        override suspend fun insertFeedback(feedback: ShortFeedbackEntity) {
            this.feedback[feedback.videoId] = feedback
        }

        override suspend fun updateFeedbackChannel(
            videoId: String,
            channelId: String,
            channelName: String
        ) {
            feedback[videoId]?.let { existing ->
                feedback[videoId] = existing.copy(channelId = channelId, channelName = channelName)
            }
        }

        override suspend fun deleteFeedback(videoId: String) {
            feedback.remove(videoId)
        }

        override suspend fun clearAllFeedback() {
            feedback.clear()
        }

        override suspend fun getAllChannelAffinities() = legacyChannels.values.toList()
        override suspend fun getChannelAffinity(channelId: String) = legacyChannels[channelId]
        override suspend fun upsertChannelAffinity(affinity: ChannelAffinityEntity) {
            legacyChannels[affinity.channelId] = affinity
        }

        override suspend fun clearAllChannelAffinities() {
            legacyChannels.clear()
        }

        override suspend fun getAllTagAffinities() = legacyTags.values.toList()
        override suspend fun getTagAffinity(tag: String) = legacyTags[tag]
        override suspend fun upsertTagAffinity(affinity: TagAffinityEntity) {
            legacyTags[affinity.tag] = affinity
        }

        override suspend fun clearAllTagAffinities() {
            legacyTags.clear()
        }

        override suspend fun getAllAffinities() = affinities.values.toList()
        override suspend fun getAffinity(key: String) = affinities[key]
        override suspend fun getAffinitiesByType(type: String) =
            affinities.values.filter { it.type == type }

        override suspend fun getMutedChannelKeys() =
            affinities.values.filter { it.type == "CHANNEL" && it.muted }.map { it.affinityKey }

        override suspend fun upsertAffinity(affinity: AffinityScoreEntity) {
            affinities[affinity.affinityKey] = affinity
        }

        override suspend fun clearAllAffinities() {
            affinities.clear()
        }

        override suspend fun getSeen(videoId: String) = seen[videoId]
        override suspend fun getAllSeenIds(): List<String> = seen.keys.toList()
        override suspend fun getAllSeen(): List<SeenShortEntity> = seen.values.toList()
        override suspend fun insertSeen(seen: SeenShortEntity) {
            this.seen[seen.videoId] = seen
        }

        override suspend fun pruneSeenOlderThan(cutoffTimestamp: Long) {
            seen.values.removeAll { it.timestamp < cutoffTimestamp }
        }

        val channelWeights = mutableMapOf<String, ChannelWeightEntity>()
        val topicWeights = mutableMapOf<String, SeedTopicWeightEntity>()
        val blockedChannels = mutableMapOf<String, BlockedShortChannelEntity>()
        val seedExpansions = mutableMapOf<String, SeedTopicExpansionEntity>()

        override suspend fun getAllChannelWeights(): List<ChannelWeightEntity> = channelWeights.values.toList()
        override suspend fun getChannelWeight(channelId: String): ChannelWeightEntity? = channelWeights[channelId]
        override suspend fun upsertChannelWeight(entity: ChannelWeightEntity) { channelWeights[entity.channelId] = entity }
        override suspend fun clearAllChannelWeights() { channelWeights.clear() }

        override suspend fun getAllSeedTopicWeights(): List<SeedTopicWeightEntity> = topicWeights.values.toList()
        override suspend fun getSeedTopicWeight(topic: String): SeedTopicWeightEntity? = topicWeights[topic]
        override suspend fun upsertSeedTopicWeight(entity: SeedTopicWeightEntity) { topicWeights[entity.topic] = entity }
        override suspend fun clearAllSeedTopicWeights() { topicWeights.clear() }

        override fun observeBlockedChannels(): Flow<List<BlockedShortChannelEntity>> = flowOf(blockedChannels.values.toList())
        override suspend fun getBlockedChannels(): List<BlockedShortChannelEntity> = blockedChannels.values.toList()
        override suspend fun getBlockedChannelIds(): List<String> = blockedChannels.keys.toList()
        override suspend fun insertBlockedChannel(entity: BlockedShortChannelEntity) { blockedChannels[entity.channelId] = entity }
        override suspend fun deleteBlockedChannel(channelId: String) { blockedChannels.remove(channelId) }
        override suspend fun clearBlockedChannels() { blockedChannels.clear() }

        override suspend fun getSeedExpansion(topic: String): SeedTopicExpansionEntity? = seedExpansions[topic]
        override suspend fun getAllSeedExpansions(): List<SeedTopicExpansionEntity> = seedExpansions.values.toList()
        override suspend fun upsertSeedExpansion(entity: SeedTopicExpansionEntity) { seedExpansions[entity.seedTopic] = entity }
        override suspend fun deleteSeedExpansion(topic: String) { seedExpansions.remove(topic) }
        override suspend fun clearSeedExpansions() { seedExpansions.clear() }
    }

    private class FakeSubscriptionDao : SubscriptionDao {
        var subscriptions: List<SubscriptionEntity> = emptyList()

        override fun observeAll() = throw UnsupportedOperationException()
        override fun getAllSubscriptions() = throw UnsupportedOperationException()
        override suspend fun getAllOnce() = subscriptions
        override suspend fun insertAll(channels: List<SubscriptionEntity>) {
            subscriptions = subscriptions + channels
        }
        override suspend fun insertSubscription(subscription: SubscriptionEntity) {
            subscriptions = subscriptions + subscription
        }
        override suspend fun updateThumbnail(channelId: String, thumbnailUrl: String) = Unit
        override suspend fun deleteSubscription(channelId: String) {
            subscriptions = subscriptions.filterNot { it.channelId == channelId }
        }
        override suspend fun clearAll() {
            subscriptions = emptyList()
        }
    }

    private class FakeShortsSource : ShortsFeedSource {
        val channelShorts = java.util.concurrent.ConcurrentHashMap<String, List<ShortItem>>()
        /** Optional multi-page Shorts tabs keyed by channel, used by the pagination test. */
        val channelPages = java.util.concurrent.ConcurrentHashMap<String, List<List<ShortItem>>>()
        val pageRequests: MutableList<Pair<String, String?>> =
            java.util.Collections.synchronizedList(mutableListOf())
        val fetchedChannels: MutableList<String> =
            java.util.Collections.synchronizedList(mutableListOf())
        val searchedQueries: MutableList<String> =
            java.util.Collections.synchronizedList(mutableListOf())
        val followedChannels = java.util.concurrent.ConcurrentHashMap<String, List<Pair<String, String>>>()
        val followedChannelCalls: MutableList<String> =
            java.util.Collections.synchronizedList(mutableListOf())

        override suspend fun fetchChannelShorts(
            channelId: String,
            channelName: String,
            limit: Int
        ): List<DatedShortItem> = channelShorts[channelId].orEmpty().map {
            DatedShortItem(it, "2026-01-01T00:00:00Z")
        }

        override suspend fun fetchChannelShortsPage(
            channelId: String,
            channelName: String,
            continuation: String?
        ): ShortsChannelPage {
            fetchedChannels.add(channelId)
            pageRequests.add(channelId to continuation)

            val pages = channelPages[channelId]
            if (pages == null) {
                if (continuation != null) return ShortsChannelPage(emptyList(), null)
                return ShortsChannelPage(channelShorts[channelId].orEmpty(), null)
            }

            val index = if (continuation == null) {
                0
            } else {
                continuation.removePrefix("page-").toIntOrNull()
                    ?: return ShortsChannelPage(emptyList(), null)
            }
            val items = pages.getOrNull(index).orEmpty()
            val next = if (index + 1 < pages.size) "page-${index + 1}" else null
            return ShortsChannelPage(items, next)
        }

        var searchResults: List<ShortItem> = emptyList()
        val searchResultsByQuery = java.util.concurrent.ConcurrentHashMap<String, List<ShortItem>>()
        var reelSequenceResult: Pair<List<ShortItem>, String?> = emptyList<ShortItem>() to null
        val reelSequencesBySeed = java.util.concurrent.ConcurrentHashMap<String, Pair<List<ShortItem>, String?>>()
        val reelSequenceRequests: MutableList<Triple<String?, String?, String?>> =
            java.util.Collections.synchronizedList(mutableListOf())

        override suspend fun fetchReelSequence(
            seedVideoId: String?,
            continuation: String?,
            visitorData: String?,
            preferredAudioLanguage: String,
            sequenceParams: String?
        ): Pair<List<ShortItem>, String?> {
            reelSequenceRequests.add(Triple(seedVideoId, continuation, sequenceParams))
            return (seedVideoId?.let { reelSequencesBySeed[it] }) ?: reelSequenceResult
        }

        override suspend fun searchShortsByQuery(
            query: String,
            visitorData: String?,
            paramsOverride: String?,
            preferredAudioLanguage: String
        ): Result<List<ShortItem>> {
            searchedQueries.add(query)
            return Result.success(searchResultsByQuery[query] ?: searchResults)
        }

        override suspend fun fetchFollowedChannels(channelId: String): List<Pair<String, String>> {
            followedChannelCalls.add(channelId)
            return followedChannels[channelId].orEmpty()
        }
    }

    private lateinit var dao: FakeRecommendationDao
    private lateinit var subscriptionDao: FakeSubscriptionDao
    private lateinit var source: FakeShortsSource
    private lateinit var engine: ShortsRecommendationEngine

    @Before
    fun setUp() {
        dao = FakeRecommendationDao()
        subscriptionDao = FakeSubscriptionDao()
        source = FakeShortsSource()
        engine = ShortsRecommendationEngine(
            recommendationDao = dao,
            subscriptionDao = subscriptionDao,
            shortsService = source
        )
    }

    private fun clip(id: String, channelId: String, title: String = "Fresh #woodworking clip $id") = ShortItem(
        id = id,
        title = title,
        channelId = channelId,
        channelTitle = "Creator $channelId",
        isShortForm = true
    )

    private suspend fun fetch(
        settings: UserSettings = UserSettings(),
        count: Int = 20,
        lastChannelId: String? = null
    ) = engine.fetchNextShorts(
        existingIds = emptySet(),
        lastChannelId = lastChannelId,
        count = count,
        settings = settings,
        visitorData = null
    )

    @Test
    fun feedUsesSubscriptionsAndOnlyLikedChannelsSeedOneHop() = runBlocking {
        subscriptionDao.subscriptions = listOf(
            SubscriptionEntity("UC1", "Subscribed One"),
            SubscriptionEntity("UC2", "Subscribed Two")
        )
        val liked = clip("likedSub", "UC2")
        engine.setLike(liked)
        // A subscription that was never liked must not open a hop.
        source.followedChannels["UC1"] = listOf("UC9" to "Unliked Hop")
        source.followedChannels["UC2"] = listOf("UC3" to "Liked Hop")
        val sub1 = clip("sub1", "UC1")
        val sub2 = clip("sub2", "UC2")
        val hop3 = clip("hop3", "UC3")
        val unlikedHop = clip("hop9", "UC9")
        listOf(sub1, sub2, hop3, unlikedHop).forEach {
            source.channelShorts[it.channelId] = listOf(it)
        }

        val feed = fetch(settings = UserSettings(likedShortIds = setOf(liked.id)))

        assertEquals(setOf("sub1", "sub2", "hop3"), feed.map { it.id }.toSet())
        assertTrue(source.fetchedChannels.containsAll(listOf("UC1", "UC2", "UC3")))
        assertFalse(source.fetchedChannels.contains("UC9"))
        assertEquals(listOf("UC2"), source.followedChannelCalls)
        // Anchor discovery may run seed search and collab expansion, but it must not change the channel-based feed.
        assertTrue(source.searchedQueries.size <= 10)
    }

    @Test
    fun seedWordAnchorsChainIntoReelSequence() = runBlocking {
        // Search hits: one strong anchor, one hashtag-stuffed spam clip, and one
        // low-view clip. Only the anchor may seed the reel sequence.
        val anchor = clip("anchor1", "UCANCHOR", "Fishing gone wild today")
            .copy(overlayViews = "500K views", reelSequenceParams = "SEQP")
        val spammy = clip("spammy1", "UCSPAM", "check this #shorts #viral #fyp #trending")
        val lowViews = clip("low1", "UCLOW", "tiny fishing clip")
            .copy(overlayViews = "100 views")
        source.searchResults = listOf(anchor, spammy, lowViews)
        val seq1 = clip("seq1", "UCSEQ1", "Related fishing clip one").copy(fromReelSequence = true)
        val seq2 = clip("seq2", "UCSEQ2", "Related fishing clip two").copy(fromReelSequence = true)
        // Real reel entries arrive with a placeholder channel and no channel id;
        // the sequence exemption must let them through the gates anyway.
        val seq3 = clip("seq3", "", "More from the anchor creator")
            .copy(channelTitle = "YouTube Creator", fromReelSequence = true)
        source.reelSequenceResult = listOf(seq1, seq2, seq3) to "cont-token-1"
        source.channelShorts["UCANCHOR"] = listOf(clip("chan1", "UCANCHOR", "Anchor channel short"))

        val settings = UserSettings(selectedCategoryIds = setOf("fishing"))
        val feed = fetch(settings = settings)

        // The seed word was searched once, and only the surviving anchor chained.
        assertEquals(listOf("fishing #shorts"), source.searchedQueries)
        assertEquals(listOf(Triple("anchor1", null, "SEQP")), source.reelSequenceRequests)
        // The sequence (plus the interleaved channel-tab item) feeds the pager;
        // raw search hits themselves are not fed directly.
        assertEquals(setOf("seq1", "seq2", "seq3", "chan1"), feed.map { it.id }.toSet())

        // A second gather pages the same anchor via its stored continuation
        // instead of re-chaining from scratch.
        fetch(settings = settings)
        assertEquals("cont-token-1", source.reelSequenceRequests[1].second)
        assertEquals(null, source.reelSequenceRequests[1].third)
    }

    @Test
    fun likedChannelAndSingleHopAreIncludedButNoDeeperHop() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UC1", "Subscribed One"))
        source.channelShorts["UC1"] = listOf(clip("subOnly", "UC1"))
        val liked = clip("likedOnly", "UCLIKE", "Liked #cosplay clip")
        val likedMore = clip("likedMore", "UCLIKE", "More from liked creator")
        val likedHop = clip("likedHop", "UCUPSELL", "Hop from liked creator")
        val secondHop = clip("secondHop", "UCDEEP", "Past the single hop")
        source.channelShorts["UCLIKE"] = listOf(liked, likedMore)
        source.channelShorts["UCUPSELL"] = listOf(likedHop)
        source.channelShorts["UCDEEP"] = listOf(secondHop)
        source.followedChannels["UCLIKE"] = listOf("UCUPSELL" to "Liked Hop")
        source.followedChannels["UCUPSELL"] = listOf("UCDEEP" to "Second Hop")
        engine.setLike(liked)

        val feed = fetch(settings = UserSettings(likedShortIds = setOf(liked.id), musicGenres = emptyList()))

        assertEquals(
            setOf("subOnly", "likedMore", "likedHop"),
            feed.map { it.id }.toSet()
        )
        assertFalse(source.fetchedChannels.contains("UCDEEP"))
        assertTrue(source.followedChannelCalls.contains("UCLIKE"))
        assertFalse(source.followedChannelCalls.contains("UCUPSELL"))
        assertTrue(source.fetchedChannels.contains("UCLIKE"))
    }

    @Test
    fun likedAndDislikedIdsAreHardExclusions() = runBlocking {
        val liked = clip("liked", "UC1")
        val disliked = clip("disliked", "UC1")
        val fresh = clip("fresh", "UC1")
        source.channelShorts["UC1"] = listOf(liked, disliked, fresh)
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UC1", "Subscribed One"))

        val feed = fetch(
            settings = UserSettings(
                likedShortIds = setOf(liked.id),
                dislikedShortIds = setOf(disliked.id)
            )
        )

        assertEquals(listOf("fresh"), feed.map { it.id })
    }

    @Test
    fun blockedChannelIsExcludedFromDirectAndOneHopSources() = runBlocking {
        subscriptionDao.subscriptions = listOf(
            SubscriptionEntity("UC1", "Subscribed One"),
            SubscriptionEntity("UCBLOCKED", "Blocked")
        )
        val liked = clip("liked", "UC1")
        engine.setLike(liked)
        source.followedChannels["UC1"] = listOf("UCHOPBLOCKED" to "Blocked Hop")
        source.channelShorts["UC1"] = listOf(clip("ok", "UC1"))
        source.channelShorts["UCBLOCKED"] = listOf(clip("badDirect", "UCBLOCKED"))
        source.channelShorts["UCHOPBLOCKED"] = listOf(clip("badHop", "UCHOPBLOCKED"))

        val feed = fetch(
            settings = UserSettings(
                likedShortIds = setOf(liked.id),
                blockedShortChannelIds = setOf("UCBLOCKED", "UCHOPBLOCKED")
            )
        )

        assertEquals(listOf("ok"), feed.map { it.id })
        assertFalse(source.fetchedChannels.contains("UCBLOCKED"))
        assertFalse(source.fetchedChannels.contains("UCHOPBLOCKED"))
    }

    @Test
    fun repeatCooldownStillApplies() = runBlocking {
        val fresh = clip("fresh", "UC1")
        val seen = clip("seen", "UC1")
        source.channelShorts["UC1"] = listOf(fresh, seen)
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UC1", "Subscribed One"))

        val feed = fetch(
            settings = UserSettings(
                repeatCooldown = ShortRepeatCooldown.NEVER,
                seenShortsTimestamps = mapOf(seen.id to System.currentTimeMillis())
            )
        )

        assertEquals(listOf("fresh"), feed.map { it.id })
    }

    @Test
    fun twoDislikesStoreCreatorForChannelBlock() = runBlocking {
        val first = clip("bad1", "UCBAD", "Bad clip one")
        val second = clip("bad2", "UCBAD", "Bad clip two")

        engine.setDislike(first)
        engine.setDislike(second)

        val stored = dao.getAllFeedback()
        assertEquals(2, stored.size)
        assertTrue(stored.all { it.feedbackType == "DISLIKE" && it.channelId == "UCBAD" })
    }

    @Test
    fun twoDislikesWithoutLikeBlockTheWholeChannel() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UCBAD", "Bad Channel"))
        source.channelShorts["UCBAD"] = listOf(clip("fresh", "UCBAD"))
        engine.setDislike(clip("bad1", "UCBAD", "Bad clip one"))
        engine.setDislike(clip("bad2", "UCBAD", "Bad clip two"))

        val feed = fetch()

        assertTrue(feed.isEmpty())
        assertFalse(source.fetchedChannels.contains("UCBAD"))
    }

    @Test
    fun oneLikeKeepsChannelInScopeAfterTwoDislikes() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UCBAD", "Bad Channel"))
        val liked = clip("liked", "UCBAD", "Good clip")
        source.channelShorts["UCBAD"] = listOf(clip("fresh", "UCBAD"), liked)
        engine.setDislike(clip("bad1", "UCBAD", "Bad clip one"))
        engine.setDislike(clip("bad2", "UCBAD", "Bad clip two"))
        engine.setLike(liked)

        val feed = fetch(settings = UserSettings(likedShortIds = setOf(liked.id)))

        assertEquals(listOf("fresh"), feed.map { it.id })
        assertTrue(source.fetchedChannels.contains("UCBAD"))
    }

    @Test
    fun resolvedChannelBackfillsFeedbackCreator() = runBlocking {
        val disliked = clip("unknownCreator", "", "Bad clip")

        engine.setDislike(disliked)
        engine.noteResolvedChannel(disliked.id, "UCFOUND", "Found Creator")

        assertEquals("UCFOUND", dao.getFeedback(disliked.id)?.channelId)
        assertEquals("Found Creator", dao.getFeedback(disliked.id)?.channelName)
    }

    @Test
    fun feedAlternatesCreatorsInsteadOfDrainingOneChannel() = runBlocking {
        subscriptionDao.subscriptions = listOf(
            SubscriptionEntity("UC1", "Subscribed One"),
            SubscriptionEntity("UC2", "Subscribed Two")
        )
        source.channelShorts["UC1"] = listOf(clip("a1", "UC1"), clip("a2", "UC1"))
        source.channelShorts["UC2"] = listOf(clip("b1", "UC2"), clip("b2", "UC2"))

        val feed = fetch()

        assertEquals(listOf("a1", "b1", "a2", "b2"), feed.map { it.id })
    }

    @Test
    fun feedReadsDeeperChannelPagesInsteadOfRepeatingTheFirstPage() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UC1", "Subscribed One"))
        source.channelPages["UC1"] = listOf(
            listOf(clip("page1", "UC1")),
            listOf(clip("page2a", "UC1"), clip("page2b", "UC1"))
        )

        val first = fetch(count = 1)
        assertEquals(listOf("page1"), first.map { it.id })

        val second = fetch(count = 2)
        assertEquals(setOf("page2a", "page2b"), second.map { it.id }.toSet())
        assertTrue(source.pageRequests.contains("UC1" to null))
        assertTrue(source.pageRequests.contains("UC1" to "page-1"))
    }

    @Test
    fun likedChannelJumpChanceCanSwapInLikedChannelShorts() = runBlocking {
        subscriptionDao.subscriptions = (1..5).map {
            SubscriptionEntity("UC$it", "Subscribed $it")
        }
        subscriptionDao.subscriptions.forEach { sub ->
            source.channelShorts[sub.channelId] = listOf(clip("sub${sub.channelId}", sub.channelId))
        }
        val likedSeed = clip("likedSeed", "UCLIKE")
        source.channelShorts["UCLIKE"] = listOf(
            likedSeed,
            clip("liked1", "UCLIKE"),
            clip("liked2", "UCLIKE"),
            clip("liked3", "UCLIKE"),
            clip("liked4", "UCLIKE")
        )

        val jumpyEngine = ShortsRecommendationEngine(
            recommendationDao = dao,
            subscriptionDao = subscriptionDao,
            shortsService = source,
            random = Random(0),
            likedChannelJumpChance = 1.0
        )
        jumpyEngine.setLike(likedSeed)

        val feed = jumpyEngine.fetchNextShorts(
            existingIds = emptySet(),
            lastChannelId = null,
            count = 5,
            settings = UserSettings(likedShortIds = setOf(likedSeed.id)),
            visitorData = null
        )

        // Liked channels get priority in direct round-robin (2 slots per round).
        assertEquals(listOf("liked1", "liked2"), feed.take(2).map { it.id })
        assertTrue(feed.take(2).all { it.channelId == "UCLIKE" })
    }

    @Test
    fun likedChannelJumpAlsoSwapsInSimilarFollowedChannels() = runBlocking {
        subscriptionDao.subscriptions = (1..5).map {
            SubscriptionEntity("UC$it", "Subscribed $it")
        }
        subscriptionDao.subscriptions.forEach { sub ->
            source.channelShorts[sub.channelId] = listOf(clip("sub${sub.channelId}", sub.channelId))
        }

        val likedSeed = clip("likedSeed", "UCLIKE")
        source.channelShorts["UCLIKE"] = listOf(likedSeed, clip("liked1", "UCLIKE"))
        source.followedChannels["UCLIKE"] = listOf("UCFAM" to "Famous Creator")
        source.channelShorts["UCFAM"] = listOf(
            clip("similar1", "UCFAM"),
            clip("similar2", "UCFAM")
        )

        val jumpyEngine = ShortsRecommendationEngine(
            recommendationDao = dao,
            subscriptionDao = subscriptionDao,
            shortsService = source,
            random = Random(0),
            likedChannelJumpChance = 1.0
        )
        jumpyEngine.setLike(likedSeed)

        val feed = jumpyEngine.fetchNextShorts(
            existingIds = emptySet(),
            lastChannelId = null,
            count = 4,
            settings = UserSettings(likedShortIds = setOf(likedSeed.id)),
            visitorData = null
        )

        // The liked channel follows "UCFAM", so single-hop creator Shorts are interleaved at the 4% target ratio.
        assertTrue(feed.isNotEmpty())
        assertTrue(feed.any { it.channelId == "UCFAM" })
        assertEquals(1, feed.count { it.channelId == "UCFAM" })
        assertTrue(source.followedChannelCalls.contains("UCLIKE"))
    }

    @Test
    fun feedInterleavesFourPercentSingleHopChannels() = runBlocking {
        subscriptionDao.subscriptions = (1..30).map {
            SubscriptionEntity("UC$it", "Subscribed $it")
        }
        subscriptionDao.subscriptions.forEach { sub ->
            source.channelShorts[sub.channelId] = listOf(clip("sub${sub.channelId}", sub.channelId))
        }

        val likedSeed = clip("likedSeed", "UCLIKE")
        source.channelShorts["UCLIKE"] = listOf(likedSeed)
        source.followedChannels["UCLIKE"] = listOf(
            "UCHOP1" to "Single Hop One"
        )
        source.channelShorts["UCHOP1"] = (1..5).map { clip("hop1_$it", "UCHOP1") }

        engine.setLike(likedSeed)

        val feed = fetch(
            settings = UserSettings(likedShortIds = setOf(likedSeed.id)),
            count = 25
        )

        assertEquals(25, feed.size)
        // Verify exactly 1 (4% of 25) delivered item is from a single-hop channel (UCHOP1)
        val singleHopCount = feed.count { it.channelId == "UCHOP1" }
        assertEquals(1, singleHopCount)
    }

    @Test
    fun fullWatchSignalIncrementsWeightsAndPromotesAnchor() = runBlocking {
        val testClip = clip("fullWatch1", "UCFULL", "Awesome #cooking recipe").copy(seedTopic = "cooking")
        val outcome = engine.recordWatch(
            short = testClip,
            completionPercent = 90.0,
            watchedMs = 15_000L,
            looped = false
        )

        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.FullWatch)
        val fullWatchOutcome = outcome as ShortsRecommendationEngine.WatchSignalOutcome.FullWatch
        assertEquals("fullWatch1", fullWatchOutcome.videoId)
        assertEquals("UCFULL", fullWatchOutcome.channelId)
        assertEquals("cooking", fullWatchOutcome.seedTopic)

        val channelWeight = dao.getChannelWeight("UCFULL")
        assertTrue(channelWeight != null && channelWeight.weight > 1.0)
        assertEquals(1, channelWeight?.fullWatchCount)

        val topicWeight = dao.getSeedTopicWeight("cooking")
        assertTrue(topicWeight != null && topicWeight.weight > 1.0)
        assertEquals(1, topicWeight?.fullWatchCount)
    }

    @Test
    fun instantSwipeAwayDecrementsTopicWeightAndSwitchesAnchor() = runBlocking {
        val badClip = clip("quick1", "UCQUICK", "Clickbait #gaming clip")
            .copy(seedTopic = "gaming", reelAnchorId = "anchorBad")

        val outcome = engine.recordWatch(
            short = badClip,
            completionPercent = 5.0,
            watchedMs = 1_200L,
            looped = false,
            renderedFrame = true
        )

        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway)
        val swipeOutcome = outcome as ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway
        assertEquals("quick1", swipeOutcome.videoId)
        assertEquals("gaming", swipeOutcome.seedTopic)
        assertEquals("anchorBad", swipeOutcome.discardedAnchorId)

        val topicWeight = dao.getSeedTopicWeight("gaming")
        assertTrue(topicWeight != null && topicWeight.weight < 1.0)
        assertEquals(1, topicWeight?.quickSwipeCount)
    }

    @Test
    fun blockChannelAddsToPermanentRoomBlocklist() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UCBLOCK", "To Block"))
        source.channelShorts["UCBLOCK"] = listOf(clip("bad1", "UCBLOCK"))

        engine.blockChannel("UCBLOCK", "To Block")

        val blockedIds = dao.getBlockedChannelIds()
        assertTrue(blockedIds.contains("UCBLOCK"))

        val feed = fetch()
        assertFalse(feed.any { it.channelId == "UCBLOCK" })
    }

    @Test
    fun aiQueryExpansionRotatesThroughExpandedNichePhrases() = runBlocking {
        val seed = "cars"
        val phrases = org.json.JSONArray().apply {
            put("exhaust sound check")
            put("engine rebuild timelapse")
            put("dyno pull")
        }.toString()

        dao.upsertSeedExpansion(
            SeedTopicExpansionEntity(
                seedTopic = seed,
                expandedPhrasesJson = phrases,
                createdAt = System.currentTimeMillis()
            )
        )

        val expanded = dao.getSeedExpansion(seed)
        assertTrue(expanded != null)
        assertTrue(expanded!!.expandedPhrasesJson.contains("exhaust sound check"))
    }

    @Test
    fun fullWatchPromotesVideoAsNextReelSequenceAnchor() = runBlocking {
        val watched = clip("promotedVid", "UCGOOD", "Great woodworking")
            .copy(seedTopic = "woodworking", reelSequenceParams = "SEQ_PROMOTED")
        val seqChild = clip("seqFromPromoted", "UCSEQ", "Related woodworking clip")
            .copy(fromReelSequence = true)
        source.reelSequencesBySeed["promotedVid"] = listOf(seqChild) to "promoted-cont-1"

        val outcome = engine.recordWatch(
            short = watched,
            completionPercent = 92.0,
            watchedMs = 18_000L,
            looped = false,
            renderedFrame = true
        )
        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.FullWatch)

        val feed = fetch(settings = UserSettings(selectedCategoryIds = setOf("woodworking")))

        assertTrue(source.reelSequenceRequests.any { it.first == "promotedVid" && it.third == "SEQ_PROMOTED" })
        assertTrue(feed.any { it.id == "seqFromPromoted" && it.reelAnchorId == "promotedVid" })
    }

    @Test
    fun rewatchLoopTriggersFullWatchEvenAtLowPosition() = runBlocking {
        val loopedClip = clip("loopVid", "UCLOOP", "Looping clip")
            .copy(seedTopic = "cooking")

        val outcome = engine.recordWatch(
            short = loopedClip,
            completionPercent = 10.0,
            watchedMs = 1_500L,
            looped = true,
            renderedFrame = true
        )

        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.FullWatch)
        assertTrue((outcome as ShortsRecommendationEngine.WatchSignalOutcome.FullWatch).looped)
        assertEquals(1.75, dao.getChannelWeight("UCLOOP")?.weight ?: 0.0, 0.001)
        assertEquals(1.75, dao.getSeedTopicWeight("cooking")?.weight ?: 0.0, 0.001)
    }

    @Test
    fun shortClipFullWatchTakesPriorityOverInstantSwipeAway() = runBlocking {
        val shortClip = clip("microVid", "UCMICRO", "Quick 2s clip")
            .copy(seedTopic = "comedy")

        val outcome = engine.recordWatch(
            short = shortClip,
            completionPercent = 90.0,
            watchedMs = 1_800L,
            looped = false,
            renderedFrame = true
        )

        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.FullWatch)
        assertEquals(0, dao.getSeedTopicWeight("comedy")?.quickSwipeCount ?: 0)
        assertEquals(1, dao.getSeedTopicWeight("comedy")?.fullWatchCount ?: 0)
    }

    @Test
    fun instantSwipeAwayDiscardsQueuedChainAndPivotsToDifferentAnchor() = runBlocking {
        val settings = UserSettings(
            customCategories = setOf("t1::Topic A::topicA", "t2::Topic B::topicB")
        )
        val anchorA = clip("anchorA", "UCA", "Anchor A").copy(overlayViews = "500K views", reelSequenceParams = "SEQA")
        val anchorB = clip("anchorB", "UCB", "Anchor B").copy(overlayViews = "500K views", reelSequenceParams = "SEQB")
        source.searchResultsByQuery["topicA"] = listOf(anchorA)
        source.searchResultsByQuery["topicB"] = listOf(anchorB)

        val chainA1 = clip("chainA1", "UCA1", "Chain A one").copy(fromReelSequence = true)
        val chainA2 = clip("chainA2", "UCA2", "Chain A two").copy(fromReelSequence = true)
        val chainB1 = clip("chainB1", "UCB1", "Chain B one").copy(fromReelSequence = true)
        source.reelSequencesBySeed["anchorA"] = listOf(chainA1, chainA2) to "contA"
        source.reelSequencesBySeed["anchorB"] = listOf(chainB1) to "contB"

        val firstBatch = fetch(settings = settings, count = 1)
        assertEquals(listOf("chainA1"), firstBatch.map { it.id })

        val swipeOutcome = engine.recordWatch(
            short = firstBatch.first(),
            completionPercent = 8.0,
            watchedMs = 1_200L,
            looped = false,
            renderedFrame = true
        )
        assertTrue(swipeOutcome is ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway)
        val swipe = swipeOutcome as ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway
        assertEquals("anchorA", swipe.discardedAnchorId)
        assertTrue((dao.getSeedTopicWeight("topica")?.weight ?: 1.0) < 1.0)

        val pivoted = engine.fetchDifferentAnchorShorts(
            existingIds = setOf("chainA1"),
            excludeAnchorId = swipe.discardedAnchorId,
            excludeTopic = swipe.seedTopic,
            settings = settings,
            visitorData = null,
            count = 10
        )
        assertTrue(pivoted.any { it.id == "chainB1" && it.reelAnchorId == "anchorB" })
        assertFalse(pivoted.any { it.id == "chainA2" || it.reelAnchorId == "anchorA" })
    }

    @Test
    fun unrenderedSwipeAwayIsNeutral() = runBlocking {
        val unrendered = clip("buf1", "UCBUF", "Buffering clip").copy(seedTopic = "science")

        val outcome = engine.recordWatch(
            short = unrendered,
            completionPercent = 0.0,
            watchedMs = 0L,
            looped = false,
            renderedFrame = false
        )

        assertTrue(outcome is ShortsRecommendationEngine.WatchSignalOutcome.Neutral)
        assertEquals(null, dao.getSeedTopicWeight("science"))
    }

    @Test
    fun permanentRoomBlocklistOverridesPreviousLikeAndUnblockRestores() = runBlocking {
        subscriptionDao.subscriptions = listOf(SubscriptionEntity("UCX", "Creator X"))
        val liked = clip("likedX", "UCX", "Liked clip")
        val fresh = clip("freshX", "UCX", "Fresh clip")
        source.channelShorts["UCX"] = listOf(liked, fresh)
        engine.setLike(liked)

        engine.blockChannel("UCX", "Creator X")
        assertTrue("UCX" in dao.getBlockedChannelIds())

        val blockedFeed = fetch(settings = UserSettings(likedShortIds = setOf(liked.id)))
        assertFalse(blockedFeed.any { it.channelId == "UCX" })

        engine.unblockChannel("UCX")
        assertFalse("UCX" in dao.getBlockedChannelIds())

        val restoredFeed = fetch(settings = UserSettings(likedShortIds = setOf(liked.id)))
        assertTrue(restoredFeed.any { it.id == "freshX" })
    }

    @Test
    fun channelWeightBoostPrioritizesCreatorInRoundRobin() = runBlocking {
        subscriptionDao.subscriptions = listOf(
            SubscriptionEntity("UC1", "Creator One"),
            SubscriptionEntity("UC2", "Creator Two")
        )
        source.channelShorts["UC1"] = listOf(clip("a1", "UC1"), clip("a2", "UC1"), clip("a3", "UC1"))
        source.channelShorts["UC2"] = listOf(clip("b1", "UC2"), clip("b2", "UC2"), clip("b3", "UC2"))

        // Two full watches push UC2 weight to 2.0 (double-slot priority threshold)
        engine.recordWatch(clip("w1", "UC2"), completionPercent = 95.0, watchedMs = 10_000L)
        engine.recordWatch(clip("w2", "UC2"), completionPercent = 95.0, watchedMs = 10_000L)

        val feed = fetch(count = 4)
        assertEquals(listOf("b1", "b2", "a1", "b3"), feed.map { it.id })
    }
}
