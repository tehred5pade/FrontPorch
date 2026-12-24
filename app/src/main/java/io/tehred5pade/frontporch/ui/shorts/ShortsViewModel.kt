package io.tehred5pade.frontporch.ui.shorts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.innertube.InnerTubeShortsService
import io.tehred5pade.frontporch.data.innertube.resolveShortChannelIdentityForPlayback
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.recommendation.ShortsRecommendationEngine
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.util.ShortCandidate
import io.tehred5pade.frontporch.data.util.SlopAndClickbaitFilter
import io.tehred5pade.frontporch.data.util.isLikelySpam
import io.tehred5pade.frontporch.fetchVisitorData
import io.tehred5pade.frontporch.shorts.PoolChannelEntity
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ShortsViewModel(
    application: Application,
    private val okHttpClient: OkHttpClient,
    private val shortsService: InnerTubeShortsService,
    private val settingsRepository: UserSettingsRepository,
    private val subscriptionDao: SubscriptionDao
) : AndroidViewModel(application) {

    private val app: FrontPorchApp
        get() = getApplication()

    private val database = FrontPorchDatabase.getDatabase(application)
    private val recommendationDao = database.recommendationDao()
    private val twoHopDao = database.twoHopShortsDao()
    private val searchRepository = YouTubeSearchRepository(okHttpClient)

    private val recommendationEngine = ShortsRecommendationEngine(
        recommendationDao = recommendationDao,
        subscriptionDao = subscriptionDao,
        shortsService = shortsService,
        logFeed = { message -> android.util.Log.d("FRONTPORCH_SHORTS", message) },
        twoHopDao = twoHopDao,
        searchRepository = searchRepository
    )

    private val userSettings: StateFlow<UserSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UserSettings()
    )

    val blockedShortChannelIds: StateFlow<Set<String>> = combine(
        userSettings.map { it.blockedShortChannelIds },
        recommendationDao.observeBlockedChannels().map { list ->
            list.mapTo(HashSet()) { it.channelId }
        }
    ) { settingsBlocked, roomBlocked ->
        settingsBlocked + roomBlocked
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptySet()
    )

    private fun effectiveBlockedChannels(settings: UserSettings = userSettings.value): Set<String> =
        settings.blockedShortChannelIds + blockedShortChannelIds.value

    // Live subscription set for the spam filter's subscribed-channel exemption
    // (low-view Shorts from subscribed creators are kept).
    private val subscribedChannelIds: StateFlow<Set<String>> = subscriptionDao.observeAll()
        .map { subs -> subs.mapNotNull { it.channelId.takeIf { id -> id.isNotBlank() } }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _shorts = MutableStateFlow<List<ShortItem>>(emptyList())
    val shorts: StateFlow<List<ShortItem>> = _shorts.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    var visitorData: String? = null
        private set

    private var continuationToken: String? = null
    private var reloadJob: Job? = null
    private var lockInJob: Job? = null
    private var pivotJob: Job? = null

    // A tab re-tap tick must be handled only once. ShortsScreen is disposed while the feed
    // is empty, and its LaunchedEffect would otherwise re-fire with the same sticky tick
    // and reload forever, leaving no player alive long enough to play anything.
    private var consumedReloadTick = -1

    fun consumeReloadTick(tick: Int): Boolean {
        if (tick == 0 || tick == consumedReloadTick) return false
        consumedReloadTick = tick
        return true
    }

    /**
     * Direct Search/Channel selections still honor explicit user feedback, but a transient
     * "broken this session" marker must not stop a user from retrying a Short deliberately.
     */
    fun canOpenRequestedShort(videoId: String, channelId: String): Boolean {
        if (videoId.isBlank()) return false
        val settings = userSettings.value
        if (videoId in settings.likedShortIds || videoId in settings.dislikedShortIds) return false
        return channelId.isBlank() || channelId !in effectiveBlockedChannels(settings)
    }

    /** Kept at page 0 until the pager reports that it is showing this Short. */
    private var requestedShortPin: ShortItem? = null

    private fun withRequestedShortPin(items: List<ShortItem>): List<ShortItem> {
        val pinned = requestedShortPin ?: return items
        return (listOf(pinned) + items.filterNot { it.id == pinned.id }).distinctBy { it.id }
    }

    /** Prepend a user-selected Short so it plays immediately instead of waiting for discovery. */
    fun openRequestedShort(short: ShortItem, searchQuery: String = "") {
        requestedShortPin = short
        _shorts.update { current -> withRequestedShortPin(current) }
        if (searchQuery.isNotBlank()) {
            viewModelScope.launch {
                val results = shortsService.searchShortsByQuery(
                    query = searchQuery,
                    visitorData = visitorData,
                    paramsOverride = null,
                    preferredAudioLanguage = userSettings.value.preferredAudioLanguage
                ).getOrDefault(emptyList())
                if (results.isNotEmpty()) {
                    // Never filter the explicitly opened Short: it may be in the transient
                    // broken/seen/slop lists from an earlier discovery pass, but the user asked
                    // to play this exact video. Apply source filters only to the added results.
                    val allowedResults = results.filter { isAllowedShort(it) }
                    _shorts.update { current -> withRequestedShortPin(allowedResults + current) }
                }
            }
        }
    }

    /** Called once the requested Short is actually playing, so background batches may move on. */
    fun clearRequestedShortPin(videoId: String) {
        if (requestedShortPin?.id == videoId) requestedShortPin = null
    }

    /**
     * Search-related reels and Invidious metadata often omit the creator ID. The player response
     * knows it, so write it back into the feed item before the user can like/dislike it. That is
     * what lets a liked Short grow the liked-channel scope the feed is supposed to focus on.
     */
    fun updateShortIdentity(videoId: String, channelId: String, channelTitle: String) {
        val cleanId = channelId.trim()
        val cleanTitle = channelTitle.trim().removePrefix("@")
        if (videoId.isBlank() || (cleanId.isBlank() && cleanTitle.isBlank())) return

        viewModelScope.launch {
            val current = _shorts.value.firstOrNull { it.id == videoId }
                ?: requestedShortPin?.takeIf { it.id == videoId }
                ?: return@launch
            applyIdentityToFeed(enrichWithIdentity(current, cleanId, cleanTitle))
            if (cleanId.isNotBlank()) {
                recommendationEngine.noteResolvedChannel(videoId, cleanId, cleanTitle)
                // DataStore feedback stores the channel with each like/dislike. Backfilling it
                // here is what makes a second dislike from the same creator block the channel.
                settingsRepository.updateShortFeedbackChannel(videoId, cleanId)
            }
        }
    }

    private fun isBadChannelLabel(value: String): Boolean {
        val clean = value.trim().removePrefix("@")
        if (clean.isBlank()) return true
        if (clean.equals("YouTube Creator", ignoreCase = true)) return true
        if (clean.equals("Creator", ignoreCase = true)) return true
        // Channel IDs / opaque handles sometimes leak into the title field.
        if (clean.startsWith("UC") && clean.length >= 20) return true
        val looksLikeOpaqueId = clean.length >= 18 && clean.none { it == ' ' } && clean.any { it.isDigit() }
        return looksLikeOpaqueId
    }

    private fun enrichWithIdentity(short: ShortItem, channelId: String, channelTitle: String): ShortItem {
        val cleanId = channelId.trim()
        val cleanTitle = channelTitle.trim().removePrefix("@")
        if (cleanId.isBlank() && cleanTitle.isBlank()) return short
        val currentTitle = short.channelTitle
        val shouldReplaceTitle = isBadChannelLabel(currentTitle) || isBlockedCreator(short)
        return short.copy(
            channelId = short.channelId.ifBlank { cleanId },
            channelTitle = if (shouldReplaceTitle) cleanTitle.ifBlank { currentTitle } else currentTitle
        )
    }

    private fun applyIdentityToFeed(short: ShortItem) {
        _shorts.update { list -> list.map { if (it.id == short.id) short else it } }
        if (requestedShortPin?.id == short.id) requestedShortPin = short
    }

    /**
     * Writes the audio label resolved from the Shorts audio-pivot panel back into the feed, so the
     * sound row shows the real track instead of the "Original Sound - <creator>" fallback.
     */
    fun updateAudioTitle(videoId: String, audioTitle: String) {
        val cleanTitle = audioTitle.trim()
        if (videoId.isBlank() || cleanTitle.isBlank()) return
        _shorts.update { list ->
            list.map { if (it.id == videoId) it.copy(audioTrackTitle = cleanTitle) else it }
        }
        if (requestedShortPin?.id == videoId) {
            requestedShortPin = requestedShortPin?.copy(audioTrackTitle = cleanTitle)
        }
    }

    /**
     * Resolve a creator before recording feedback. A Like stored with a blank channel cannot
     * enter the liked-channel bucket, and a Dislike stored that way cannot help mute a channel.
     */
    private suspend fun resolveIdentityForFeedback(short: ShortItem): ShortItem {
        val needsIdentity = short.channelId.isBlank() || isBlockedCreator(short)
        if (!needsIdentity) return short

        val resolved = resolveShortChannelIdentityForPlayback(
            app = app,
            videoId = short.id,
            visitorData = visitorData ?: app.cachedVisitorData
        ) ?: return short
        val enriched = enrichWithIdentity(short, resolved.first, resolved.second)
        if (enriched != short) applyIdentityToFeed(enriched)
        return enriched
    }

    // Shorts that failed to resolve or render this session. Filtering them out of every
    // batch means an auto-skipped black screen never comes back on a later refresh.
    private val blockedShortIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * "YouTube Creator" is the placeholder name used when YouTube doesn't expose a real
     * channel. Those results are recommendation/clickbait noise, so never show them.
     */
    private fun isBlockedCreator(item: ShortItem): Boolean {
        val name = item.channelTitle.trim().removePrefix("@")
        return name.equals("YouTube Creator", ignoreCase = true) ||
            name.equals("YouTube", ignoreCase = true)
    }

    /**
     * Disliked Shorts, blocked creators, and channels with 2+ dislikes and no Like are hidden
     * everywhere.
     */
    private fun isHiddenByFeedback(
        item: ShortItem,
        allowPlaceholderCreator: Boolean = false
    ): Boolean {
        // Reel-sequence items arrive with a placeholder channel (no byline in
        // the response); exempt only that check for them — identity enriches
        // lazily once playing. Liked/disliked/blocked checks still apply.
        if (!allowPlaceholderCreator && isBlockedCreator(item)) return true
        val settings = userSettings.value
        if (item.id in settings.likedShortIds || item.id in settings.dislikedShortIds) return true
        return item.channelId.isNotBlank() && item.channelId in effectiveBlockedChannels(settings)
    }

    /** Central allowlist filter: no blocked/hidden/disliked/slop/clickbait/spam items. */
    private fun isAllowedShort(item: ShortItem, settings: UserSettings = userSettings.value): Boolean {
        if (item.id in blockedShortIds) return false
        if (isHiddenByFeedback(item, allowPlaceholderCreator = item.fromReelSequence)) return false
        if (SlopAndClickbaitFilter.isSlopOrClickbait(item.title, item.channelTitle)) return false
        // Stateless spam rules (blocked channel / duration bounds / view gate /
        // hashtag-stuffing / ALL-CAPS bait). The per-channel flood cap needs
        // running counts, so it lives in admitCandidates below; passing empty
        // counts here keeps that one rule inert in this central gate.
        return !isLikelySpam(
            item.toShortCandidate(),
            effectiveBlockedChannels(settings),
            emptyMap(),
            item.isSubscribedChannel()
        )
    }

    private fun ShortItem.isSubscribedChannel(): Boolean =
        channelId.isNotBlank() && channelId in subscribedChannelIds.value

    private fun ShortItem.toShortCandidate(): ShortCandidate = ShortCandidate(
        videoId = id,
        title = title,
        channelId = channelId,
        viewCount = parseShortViewCount(overlayViews),
        // 0 means the source exposed no length; the spam filter treats null as unknown.
        durationSeconds = durationSeconds.takeIf { it > 0 }
    )

    /** Parses pivot-grid overlay text ("1.8M views", "850K views", "12,345 views"). */
    private fun parseShortViewCount(text: String?): Long? =
        io.tehred5pade.frontporch.data.util.parseShortViewCount(text)

    /**
     * Admits new Shorts into the feed in order, applying the central allowlist
     * plus the spam filter's per-channel flood cap with running counts seeded
     * from the current queue — so a batch can't put 3+ Shorts from one channel
     * into the swipe queue even though each passes on its own.
     */
    private fun admitCandidates(
        candidates: List<ShortItem>,
        settings: UserSettings
    ): List<ShortItem> {
        val runningCounts = _shorts.value
            .filter { it.channelId.isNotBlank() }
            .groupingBy { it.channelId }
            .eachCount()
            .toMutableMap()
        val seenIds = HashSet<String>()
        val admitted = ArrayList<ShortItem>(candidates.size)
        for (item in candidates) {
            if (!seenIds.add(item.id)) continue
            if (!isAllowedShort(item, settings)) continue
            if (isLikelySpam(
                    item.toShortCandidate(),
                    effectiveBlockedChannels(settings),
                    runningCounts,
                    item.isSubscribedChannel()
                )
            ) {
                android.util.Log.d(
                    "FRONTPORCH_SHORTS",
                    "spam-filtered ${item.id} channel=${item.channelId} title=${item.title.take(40)}"
                )
                continue
            }
            admitted += item
            if (item.channelId.isNotBlank()) {
                runningCounts[item.channelId] = (runningCounts[item.channelId] ?: 0) + 1
            }
        }
        return admitted
    }

    // Last emitted feed (metadata only), persisted so a cold process can compose
    // page 0 and start resolving its stream while the real gather still runs.
    private val seedCacheFile: File = File(application.filesDir, "shorts_seed_cache.json")
    private val seedCacheMaxAgeMs: Long = 7L * 24 * 60 * 60 * 1000

    init {
        // Drop any placeholder-creator Shorts already present from an earlier session.
        _shorts.update { list -> list.filterNot { isBlockedCreator(it) } }

        // Seed from last session's feed so opening Shorts never waits on the full
        // gather just to show a spinner. reloadFeed replaces this wholesale with
        // its first real batch; the empty-guard keeps a late seed read from
        // overwriting a batch that already landed.
        viewModelScope.launch(Dispatchers.IO) {
            val seeded = readShortsSeed().filterNot { isBlockedCreator(it) }
            if (seeded.isNotEmpty()) {
                _shorts.update { current ->
                    if (current.isEmpty()) withRequestedShortPin(seeded) else current
                }
            }
        }

        // Older Search Shorts were liked/disliked without a creator ID, so they never entered
        // the liked-channel scope and never counted toward a channel's two-dislike block.
        // Recover that identity in the background; a slow public instance must never delay the
        // first feed batch.
        viewModelScope.launch(Dispatchers.IO) {
            // Wait for the first batch to publish so these identity lookups don't
            // compete with the feed gather and first stream resolves at cold start.
            _shorts.first { it.isNotEmpty() }
            val staleFeedback = recommendationDao.getAllFeedback()
                .filter { it.channelId.isBlank() && it.feedbackType in setOf("LIKE", "DISLIKE") }
                .take(50)
            // Invidious lookups are network calls; a few in parallel keeps the backfill quick
            // without hammering public instances with every liked Short at once.
            val gate = Semaphore(4)
            coroutineScope {
                staleFeedback.map { feedback ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            resolveShortChannelIdentityForPlayback(
                                app = app,
                                videoId = feedback.videoId,
                                visitorData = app.cachedVisitorData
                            )?.let { resolved ->
                                val channelId = resolved.first.trim()
                                if (channelId.isNotBlank()) {
                                    val channelName = resolved.second.trim().removePrefix("@")
                                        .ifBlank { feedback.channelName.ifBlank { "Creator" } }
                                    recommendationEngine.noteResolvedChannel(
                                        videoId = feedback.videoId,
                                        channelId = channelId,
                                        channelTitle = channelName
                                    )
                                    settingsRepository.updateShortFeedbackChannel(feedback.videoId, channelId)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        viewModelScope.launch {
            combine(
                userSettings.map { listOf(it.selectedCategoryIds, it.customCategories, it.repeatCooldown) }.distinctUntilChanged(),
                // Only reload when the feed switches between "no subscriptions" and "has
                // subscriptions". A single subscribe/unsubscribe from the Shorts overlay
                // should not wipe the pager and jump back to the first video.
                subscriptionDao.observeAll().map { it.isEmpty() }.distinctUntilChanged()
            ) { _, _ -> Unit }
                .collect {
                    reloadFeed()
                }
        }

        // "No <language> audio" blocks are language-specific: a Short hidden for
        // lacking Spanish may have an English track. When the Settings default
        // language changes, unblock everything so future batches judge Shorts
        // against the new language instead of the old one's block list.
        viewModelScope.launch {
            userSettings.map { it.preferredAudioLanguage }.distinctUntilChanged()
                .drop(1)
                .collect {
                    blockedShortIds.clear()
                }
        }

        // When a Gemini API key is configured, expand broad seed topics into 10 low-spam niche phrases in the background.
        viewModelScope.launch(Dispatchers.IO) {
            userSettings.collect { settings ->
                val apiKey = settings.geminiApiKey.orEmpty().trim()
                if (apiKey.isNotBlank()) {
                    val seeds = mutableListOf<String>()
                    for (id in settings.selectedCategoryIds) {
                        io.tehred5pade.frontporch.data.model.ShortsCategory.fromId(id)?.seedQuery?.takeIf { it.isNotBlank() }?.let { seeds += it }
                    }
                    for (entry in settings.customCategories) {
                        val parts = entry.split("::")
                        val seed = parts.getOrNull(2)?.trim().orEmpty()
                            .ifBlank { parts.getOrNull(1)?.trim().orEmpty() }
                            .ifBlank { entry.trim() }
                        if (seed.isNotBlank()) seeds += seed
                    }
                    seeds.distinct().take(10).forEach { topic ->
                        recommendationEngine.triggerSeedExpansionIfMissing(okHttpClient, apiKey, topic)
                    }
                }
            }
        }
    }

    fun recordShortViewed(videoId: String) {
        viewModelScope.launch {
            settingsRepository.recordShortViewed(videoId)
        }
    }

    fun recordShortWatch(
        short: ShortItem,
        completionPercent: Double,
        watchedMs: Long,
        looped: Boolean = false,
        renderedFrame: Boolean = true,
        currentPagerIndex: Int = -1,
        prevPagerIndex: Int = -1
    ) {
        viewModelScope.launch {
            settingsRepository.recordShortViewed(short.id)
            val latest = _shorts.value.firstOrNull { it.id == short.id } ?: short
            when (val outcome = recommendationEngine.recordWatch(
                short = latest,
                completionPercent = completionPercent,
                watchedMs = watchedMs,
                looped = looped,
                renderedFrame = renderedFrame
            )) {
                is ShortsRecommendationEngine.WatchSignalOutcome.FullWatch -> {
                    lockInJob?.cancel()
                    lockInJob = launch {
                        handleFullWatchSignal(outcome, currentPagerIndex)
                    }
                }
                is ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway -> {
                    val badAnchorId = outcome.discardedAnchorId
                    if (!badAnchorId.isNullOrBlank()) {
                        // Purge remaining queued items from this reel_watch_sequence chain
                        // while preserving history and avoiding snapping the pager backward.
                        _shorts.update { list ->
                            if (list.isEmpty()) return@update list
                            val idx = list.indexOfFirst { it.id == outcome.videoId }
                            val boundary = maxOf(prevPagerIndex, idx, 0).coerceAtMost(list.lastIndex)
                            val upcomingStart = boundary + 1
                            if (upcomingStart > list.lastIndex) return@update list
                            val upcoming = list.subList(upcomingStart, list.size)
                            val hasOtherUpcoming = upcoming.any { it.reelAnchorId != badAnchorId }
                            val updated = if (hasOtherUpcoming) {
                                list.subList(0, upcomingStart) +
                                    upcoming.filterNot { it.reelAnchorId == badAnchorId }
                            } else {
                                val keepThrough = maxOf(boundary, currentPagerIndex)
                                    .coerceAtMost(list.lastIndex)
                                val tailStart = keepThrough + 1
                                val tail = if (tailStart <= list.lastIndex) {
                                    list.subList(tailStart, list.size)
                                        .filterNot { it.reelAnchorId == badAnchorId }
                                } else {
                                    emptyList()
                                }
                                list.subList(0, tailStart) + tail
                            }
                            withRequestedShortPin(updated)
                        }
                    }
                    pivotJob?.cancel()
                    pivotJob = launch {
                        handleInstantSwipeAwaySignal(outcome, currentPagerIndex)
                    }
                }
                ShortsRecommendationEngine.WatchSignalOutcome.Neutral -> Unit
            }
        }
    }

    private suspend fun handleFullWatchSignal(
        outcome: ShortsRecommendationEngine.WatchSignalOutcome.FullWatch,
        currentPagerIndex: Int
    ) {
        val settings = userSettings.value
        val currentList = _shorts.value
        val existingIds = currentList.mapTo(HashSet()) { it.id }
        val promotedItems = recommendationEngine.fetchPromotedAnchorShorts(
            existingIds = existingIds,
            settings = settings,
            visitorData = visitorData,
            count = 8
        )
        if (promotedItems.isNotEmpty()) {
            val admitted = admitCandidates(promotedItems, settings).take(6)
            if (admitted.isNotEmpty()) {
                _shorts.update { list ->
                    val mutable = list.toMutableList()
                    val idx = mutable.indexOfFirst { it.id == outcome.videoId }
                    val insertPos = when {
                        currentPagerIndex >= 0 -> (currentPagerIndex + 2).coerceIn(0, mutable.size)
                        idx >= 0 -> (idx + 2).coerceAtMost(mutable.size)
                        else -> mutable.size
                    }
                    val existingSet = mutable.mapTo(HashSet()) { it.id }
                    val fresh = admitted.filterNot { it.id in existingSet }
                    if (fresh.isEmpty()) return@update list
                    mutable.addAll(insertPos, fresh)
                    withRequestedShortPin(mutable.distinctBy { item -> item.id })
                }
                android.util.Log.d(
                    "FRONTPORCH_SHORTS",
                    "FullWatch signal: promoted anchor ${outcome.videoId} inserted ${admitted.size} sequence items"
                )
            }
        }
    }

    private suspend fun handleInstantSwipeAwaySignal(
        outcome: ShortsRecommendationEngine.WatchSignalOutcome.InstantSwipeAway,
        currentPagerIndex: Int
    ) {
        val badAnchorId = outcome.discardedAnchorId ?: outcome.videoId
        // Immediately switch to a different anchor so one bad recommendation doesn't drag down swipes
        val settings = userSettings.value
        val currentList = _shorts.value
        val existingIds = currentList.mapTo(HashSet()) { it.id }
        val differentAnchorItems = recommendationEngine.fetchDifferentAnchorShorts(
            existingIds = existingIds,
            excludeAnchorId = badAnchorId,
            excludeTopic = outcome.seedTopic,
            settings = settings,
            visitorData = visitorData,
            count = 10
        )
        if (differentAnchorItems.isNotEmpty()) {
            val admitted = admitCandidates(differentAnchorItems, settings)
            if (admitted.isNotEmpty()) {
                _shorts.update { current ->
                    val existing = current.mapTo(HashSet()) { it.id }
                    val toInsert = admitted.filterNot { it.id in existing }
                    if (toInsert.isEmpty()) return@update current
                    val insertAt = if (currentPagerIndex >= 0) {
                        (currentPagerIndex + 1).coerceIn(0, current.size)
                    } else {
                        current.size
                    }
                    withRequestedShortPin(
                        (current.subList(0, insertAt) + toInsert + current.subList(insertAt, current.size))
                            .distinctBy { it.id }
                    )
                }
                android.util.Log.d(
                    "FRONTPORCH_SHORTS",
                    "InstantSwipeAway signal: discarded anchor $badAnchorId, switched to fresh anchor (${admitted.size} items)"
                )
            }
        }
    }

    fun likeShort(short: ShortItem) {
        viewModelScope.launch {
            val isLiked = short.id !in userSettings.value.likedShortIds
            if (!isLiked) {
                settingsRepository.clearShortFeedback(short.id)
                recommendationEngine.clearLike(short)
                return@launch
            }

            // Persist the Like immediately. A Search Short may not have a creator yet; resolving
            // it must not hold up the tap or the feed. The backfill below adds the channel after.
            settingsRepository.setShortFeedback(short.id, short.channelId, liked = true)
            recommendationEngine.setLike(short)
            // Keep the liked Short in the pager: liking is not a skip, and the user must be able
            // to keep watching or swipe back. Future feed batches exclude liked IDs, so it can
            // never be handed out again as a new Short.

            launch(Dispatchers.IO) {
                val enriched = resolveIdentityForFeedback(short)
                val targetChannelId = enriched.channelId.ifBlank { short.channelId }
                val targetTitle = enriched.channelTitle.ifBlank { short.channelTitle }
                if (enriched != short && enriched.channelId.isNotBlank()) {
                    // Store the creator with the Like so the feedback list and channel block stay
                    // accurate.
                    settingsRepository.updateShortFeedbackChannel(short.id, enriched.channelId)
                    recommendationEngine.noteResolvedChannel(
                        videoId = short.id,
                        channelId = enriched.channelId,
                        channelTitle = enriched.channelTitle
                    )
                }
                if (targetChannelId.isNotBlank()) {
                    twoHopDao.upsertChannel(
                        PoolChannelEntity(
                            channelUrl = targetChannelId,
                            channelName = targetTitle,
                            sourceTier = 1,
                            poolWeight = 6.0
                        )
                    )
                    recommendationEngine.expandSeedChannel(targetChannelId, targetTitle)
                }
            }
        }
    }

    fun addManualSeedChannel(input: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = searchRepository.resolveHandleOrUrlToChannel(input)
            if (resolved != null) {
                val (channelId, channelTitle) = resolved
                settingsRepository.addManualSeedChannel(channelId, channelTitle, input)
                twoHopDao.upsertChannel(
                    PoolChannelEntity(
                        channelUrl = channelId,
                        channelName = channelTitle,
                        sourceTier = 1,
                        poolWeight = 6.0
                    )
                )
                val count = recommendationEngine.expandSeedChannel(channelId, channelTitle)
                reloadFeed()
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onResult("Added seed channel: $channelTitle ($count 1-hop channels discovered)")
                }
            } else {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onResult("Could not resolve channel for input: $input")
                }
            }
        }
    }

    fun removeManualSeedChannel(channelId: String) {
        viewModelScope.launch {
            settingsRepository.removeManualSeedChannel(channelId)
            reloadFeed()
        }
    }

    fun dislikeShort(short: ShortItem) {
        // A dislike is a skip. Drop it from the pager synchronously so the tap advances instead
        // of leaving the disliked video playing while DataStore catches up.
        if (short.id !in userSettings.value.dislikedShortIds) {
            if (requestedShortPin?.id == short.id) requestedShortPin = null
            _shorts.update { list -> list.filterNot { it.id == short.id } }
        }

        viewModelScope.launch {
            val isDisliked = short.id !in userSettings.value.dislikedShortIds
            if (!isDisliked) {
                settingsRepository.clearShortFeedback(short.id)
                recommendationEngine.clearDislike(short)
                return@launch
            }

            settingsRepository.setShortFeedback(short.id, short.channelId, liked = false)
            recommendationEngine.setDislike(short)
            removeDislikedShortFromFeed(short)

            // Finish creator recovery in the background so the tap and the feed stay responsive.
            launch(Dispatchers.IO) {
                val enriched = resolveIdentityForFeedback(short)
                if (enriched != short && enriched.channelId.isNotBlank()) {
                    settingsRepository.updateShortFeedbackChannel(short.id, enriched.channelId)
                    recommendationEngine.noteResolvedChannel(
                        videoId = short.id,
                        channelId = enriched.channelId,
                        channelTitle = enriched.channelTitle
                    )
                    removeDislikedShortFromFeed(enriched)
                }
            }
        }
    }

    /**
     * One-tap "Not Interested" / "Block Channel": drops the Short and any queued items from
     * that creator immediately, resolves creator identity if missing, and writes a permanent
     * Room blocklist entry.
     */
    fun notInterestedOrBlockChannel(short: ShortItem) {
        val initialChannelId = short.channelId.trim()
        if (requestedShortPin?.id == short.id ||
            (initialChannelId.isNotBlank() && requestedShortPin?.channelId == initialChannelId)
        ) {
            requestedShortPin = null
        }
        _shorts.update { list ->
            list.filterNot { item ->
                item.id == short.id ||
                    (initialChannelId.isNotBlank() && item.channelId == initialChannelId)
            }
        }

        viewModelScope.launch {
            val resolved = resolveIdentityForFeedback(short)
            val targetChannelId = resolved.channelId.trim().ifBlank { initialChannelId }
            val targetTitle = resolved.channelTitle.trim().removePrefix("@")
                .ifBlank { short.channelTitle.trim().removePrefix("@") }
                .ifBlank { targetChannelId }

            if (targetChannelId.isNotBlank()) {
                recommendationEngine.blockChannel(targetChannelId, targetTitle)
                settingsRepository.blockShortChannel(targetChannelId)
                if (requestedShortPin?.channelId == targetChannelId) {
                    requestedShortPin = null
                }
                val settings = settingsRepository.settingsFlow.first()
                _shorts.update { list ->
                    list.filterNot { it.channelId == targetChannelId || it.id == short.id }
                        .filter { isAllowedShort(it, settings) }
                }
                android.util.Log.d(
                    "FRONTPORCH_SHORTS",
                    "notInterestedOrBlockChannel: $targetChannelId ($targetTitle) added to permanent Room blocklist and purged from feed"
                )
            } else {
                settingsRepository.setShortFeedback(short.id, "", liked = false)
                recommendationEngine.setDislike(short)
            }
        }
    }

    /**
     * User-initiated Shorts-tab block / Not Interested. Persisted through Room permanent
     * blocklist and settings store so it survives restarts, dropping all queued items
     * from that creator immediately.
     */
    fun blockChannel(channelId: String, channelTitle: String) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return
        if (requestedShortPin?.channelId == cleanId) requestedShortPin = null
        _shorts.update { list ->
            list.filterNot { it.channelId == cleanId }
        }
        viewModelScope.launch {
            recommendationEngine.blockChannel(cleanId, channelTitle)
            settingsRepository.blockShortChannel(cleanId)

            val settings = settingsRepository.settingsFlow.first()
            _shorts.update { list ->
                list.filterNot { it.channelId == cleanId }
                    .filter { isAllowedShort(it, settings) }
            }

            android.util.Log.d(
                "FRONTPORCH_SHORTS",
                "blockChannel: $cleanId ($channelTitle) added to permanent Room blocklist and purged from feed"
            )
        }
    }

    fun unblockChannel(channelId: String) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return
        viewModelScope.launch {
            recommendationEngine.unblockChannel(cleanId)
            settingsRepository.unblockShortChannel(cleanId)
        }
    }

    private suspend fun removeDislikedShortFromFeed(short: ShortItem) {
        // The second dislike from a channel blocks the whole channel; until then only the
        // disliked Short is removed. Read fresh settings so the derived block is up to date.
        val settings = settingsRepository.settingsFlow.first()
        val channelNowBlocked = short.channelId.isNotBlank() &&
            short.channelId in effectiveBlockedChannels(settings)
        if (requestedShortPin?.id == short.id ||
            (channelNowBlocked && short.channelId.isNotBlank() &&
                requestedShortPin?.channelId == short.channelId)
        ) {
            requestedShortPin = null
        }
        _shorts.update { list ->
            list.filterNot { item ->
                item.id == short.id ||
                    (channelNowBlocked && short.channelId.isNotBlank() && item.channelId == short.channelId)
            }
        }
    }

    fun deleteShortFeedback(videoId: String): Job = viewModelScope.launch {
        settingsRepository.clearShortFeedback(videoId)
        recommendationEngine.removeFeedback(videoId)
        val settings = settingsRepository.settingsFlow.first()
        _shorts.update { list -> list.filter { isAllowedShort(it, settings) } }
    }

    fun deleteShortFeedbacks(videoIds: Set<String>): Job = viewModelScope.launch {
        recommendationEngine.removeFeedbacks(videoIds)
        for (id in videoIds) {
            settingsRepository.clearShortFeedback(id)
        }
        val settings = settingsRepository.settingsFlow.first()
        _shorts.update { list -> list.filter { isAllowedShort(it, settings) } }
    }

    /** Clears Shorts feedback and any legacy affinity/profile rows left by the old algorithm. */
    fun clearShortsFeedback(): Job = viewModelScope.launch {
        requestedShortPin = null
        lockInJob?.cancel()
        pivotJob?.cancel()
        settingsRepository.clearAllShortFeedback()
        settingsRepository.clearShortBlockedChannels()
        recommendationDao.clearAllFeedback()
        recommendationDao.clearAllAffinities()
        recommendationDao.clearAllChannelAffinities()
        recommendationDao.clearAllTagAffinities()
        recommendationDao.clearAllChannelWeights()
        recommendationDao.clearAllSeedTopicWeights()
        recommendationDao.clearBlockedChannels()
        recommendationEngine.resetFeedback()

        val settings = settingsRepository.settingsFlow.first()
        _shorts.update { list -> list.filter { isAllowedShort(it, settings) } }
        reloadFeed()
    }

    fun reloadFeed() {
        // A new reload supersedes any in-flight one so a stale batch cannot overwrite it.
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            continuationToken = null

            // Never clear the current feed here. Clearing it disposes ShortsScreen's pager and
            // both ExoPlayers, which is what made every restart feel like a cold start.
            // Start the visitor-token fetch alongside a small metadata-only first batch; the
            // screen resolves the actual stream for the visible Short (and the next one) only.
            val visitorDeferred = async(Dispatchers.IO) {
                if (visitorData == null) fetchVisitorData(okHttpClient) else visitorData
            }
            val quickBatch = fetchQuickShortsBatch()

            // Publish the quick batch WITHOUT waiting for the visitor token: the
            // batch above already ran with visitorData = null on a cold start, so
            // awaiting here only added the visitor round-trip to first-frame time.
            // The token still lands before the enrichment batch and warms the
            // stream resolver's cached session.
            if (quickBatch.isNotEmpty() || requestedShortPin != null) {
                _shorts.value = withRequestedShortPin(quickBatch)
                _isLoading.value = false
            }

            val token = visitorDeferred.await()
            if (token != null) {
                visitorData = token
                app.cachedVisitorData = token
            }

            // Enrich with subscriptions/similar/category Shorts in the background. Appending
            // keeps the already-playing first Short at page 0 instead of re-preparing a player.
            val fullBatch = fetchCombinedShortsBatch()
            val merged = (quickBatch + fullBatch).distinctBy { it.id }
            if (merged.isNotEmpty() || requestedShortPin != null) {
                _shorts.value = withRequestedShortPin(merged)
                persistShortsSeed(_shorts.value)
            } else {
                _errorMessage.value = "Couldn't load Shorts. Check your connection and retry."
            }
            _isLoading.value = false
        }
    }

    /**
     * Refresh used when the Shorts tab icon is tapped. Fetches a fresh first batch and moves
     * it to the top of the feed, keeping the already-loaded tail so scrolling can continue
     * past the new items instead of stopping after the small first batch.
     */
    fun refreshFromTop() {
        if (_isLoading.value) return
        // A tab-tap refresh supersedes any in-flight feed load so a stale batch cannot
        // overwrite the fresh list afterwards.
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            continuationToken = null
            try {
                val currentIds = _shorts.value.mapTo(HashSet()) { it.id }
                val fresh = fetchQuickShortsBatch(existingIds = currentIds)
                if (fresh.isNotEmpty()) {
                    _shorts.update { current ->
                        val ids = current.mapTo(HashSet()) { it.id }
                        val newAtTop = fresh.filterNot { it.id in ids }
                        withRequestedShortPin(newAtTop + current)
                    }
                    persistShortsSeed(_shorts.value)
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Persists the current feed metadata (no stream URLs) for instant cold-start seeding. */
    private suspend fun persistShortsSeed(items: List<ShortItem>) {
        withContext(Dispatchers.IO) {
            runCatching {
                val arr = JSONArray()
                items.take(60).forEach { item ->
                    arr.put(
                        JSONObject()
                            .put("id", item.id)
                            .put("title", item.title)
                            .put("channelTitle", item.channelTitle)
                            .put("channelId", item.channelId)
                            .put("videoUrl", item.videoUrl)
                            .put("likesCount", item.likesCount)
                            .put("durationSeconds", item.durationSeconds)
                            .put("isShortForm", item.isShortForm)
                            .put("audioTrackTitle", item.audioTrackTitle ?: "")
                            .put("seedTopic", item.seedTopic ?: "")
                    )
                }
                val root = JSONObject()
                    .put("savedAt", System.currentTimeMillis())
                    .put("items", arr)
                seedCacheFile.writeText(root.toString())
            }
        }
    }

    /** Reads the persisted seed feed, dropping anything already seen or stale. */
    private suspend fun readShortsSeed(): List<ShortItem> = withContext(Dispatchers.IO) {
        runCatching {
            if (!seedCacheFile.exists()) return@runCatching emptyList()
            val root = JSONObject(seedCacheFile.readText())
            val savedAt = root.optLong("savedAt", 0L)
            if (savedAt <= 0L || System.currentTimeMillis() - savedAt > seedCacheMaxAgeMs) {
                return@runCatching emptyList()
            }
            val arr = root.optJSONArray("items") ?: return@runCatching emptyList()
            val seenIds = userSettings.value.seenShortsTimestamps.keys
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank() || id in seenIds) continue
                    add(
                        ShortItem(
                            id = id,
                            title = o.optString("title"),
                            channelTitle = o.optString("channelTitle").ifBlank { "YouTube Creator" },
                            videoUrl = o.optString("videoUrl"),
                            likesCount = o.optString("likesCount"),
                            channelId = o.optString("channelId"),
                            durationSeconds = o.optInt("durationSeconds"),
                            isShortForm = o.optBoolean("isShortForm", true),
                            audioTrackTitle = o.optString("audioTrackTitle").ifBlank { null },
                            seedTopic = o.optString("seedTopic").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Smallest possible first batch. No stream resolution happens here, so the pager can be
     * populated and the visible Short can start resolving immediately.
     */
    private suspend fun fetchQuickShortsBatch(
        existingIds: Set<String> = emptySet()
    ): List<ShortItem> {
        val settings = userSettings.value
        val candidates = recommendationEngine.fetchNextShorts(
            existingIds = existingIds,
            lastChannelId = null,
            count = 8,
            settings = settings,
            visitorData = visitorData
        )

        return recommendationEngine.applyFeedMix(
            admitCandidates(candidates, settings)
        )
    }

    private suspend fun fetchTwoHopShortsBatch(batchSize: Int): List<ShortItem> {
        val settings = userSettings.value
        val existing = _shorts.value.mapTo(HashSet()) { it.id }
        val lastChannel = _shorts.value.lastOrNull()?.channelId
        val candidates = recommendationEngine.fetchNextShorts(
            existingIds = existing,
            lastChannelId = lastChannel,
            count = batchSize,
            settings = settings,
            visitorData = visitorData
        )

        return recommendationEngine.applyFeedMix(
            admitCandidates(candidates, settings)
        )
    }

    fun loadMoreShorts() {
        if (_isLoading.value) return
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val settings = userSettings.value
                val currentList = _shorts.value
                val existingIds = currentList.mapTo(HashSet()) { it.id }

                // Only use allowed sources: subscriptions, similar-to-subscribed,
                // selected categories, and thumbs-up-similar. Avoid generic reel drift.
                val mixedNew = admitCandidates(
                    fetchCombinedShortsBatch().filter { it.id !in existingIds },
                    settings
                ).take(12)
                if (mixedNew.isNotEmpty() || requestedShortPin != null) {
                    _shorts.value = withRequestedShortPin(currentList + mixedNew)
                    persistShortsSeed(_shorts.value)
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun hideBrokenShort(videoId: String, reason: String = "unknown") {

        val throttled = reason.contains("LOGIN_REQUIRED", ignoreCase = true) ||
                reason.contains("UNPLAYABLE", ignoreCase = true) ||
                reason.contains("bot", ignoreCase = true)
        // A bot-check response is transient. Remove it from the current pager, but leave it
        // eligible for a later retry instead of permanently blocking a valid Short.
        if (!throttled) blockedShortIds.add(videoId)
        if (requestedShortPin?.id == videoId) requestedShortPin = null
        android.util.Log.w("FRONTPORCH_SHORTS", "blocked $videoId ($reason)")
        _shorts.update { list -> list.filterNot { it.id == videoId } }
    }

    /**
     * Only the subscription feed and its single-hop channels are used. When those are empty the
     * screen shows the retry state instead of drifting into unrelated random Shorts.
     */
    private suspend fun fetchCombinedShortsBatch(): List<ShortItem> =
        fetchTwoHopShortsBatch(batchSize = 20)
}
