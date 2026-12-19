package io.tehred5pade.frontporch.data.innertube

import android.util.Log
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import io.tehred5pade.frontporch.data.model.ShortsCategory
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.util.SlopAndClickbaitFilter
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject


private const val LOGCAT_TAG = "FRONTPORCH_SHORTS"

private const val WEB_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/** InnerTube tab selector for a channel's Shorts grid; the VLUUSH playlist browse ID is gone. */
private const val CHANNEL_SHORTS_TAB_PARAMS = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"

/**
 * Continuation pages can return more items than the first page. Read the whole page so the
 * next continuation token never skips items that this response already contained.
 */
private const val CHANNEL_SHORTS_PAGE_LIMIT = 200

data class DatedShortItem(
    val item: ShortItem,
    val publishedIso: String
)

sealed interface ShortsFeedFilter {
    data object All : ShortsFeedFilter
    data object Subscriptions : ShortsFeedFilter
    data class Category(val category: ShortsCategory) : ShortsFeedFilter
}

class InnerTubeShortsService(
    private val okHttpClient: OkHttpClient
) : ShortsFeedSource {
    companion object {
        /**
         * YouTube search selector that restricts results to Shorts. Without it, audio-name
         * searches also surface long-form videos and loosely-related clips that merely mention
         * the audio in their title/hashtags, which is what made the "Shorts using this audio"
         * grid show unrelated content.
         */
        const val SHORTS_SEARCH_PARAMS = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"
    }

    private val searchRepository by lazy { YouTubeSearchRepository(okHttpClient) }

    override suspend fun fetchFollowedChannels(channelId: String): List<Pair<String, String>> =
        searchRepository.fetchChannelsFollowedBy(channelId).map { it.id to it.title }

    override suspend fun fetchRelatedCreators(videoId: String): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            if (videoId.isBlank()) return@withContext emptyList()
            val (items, _) = runCatching {
                fetchReelSequence(
                    seedVideoId = videoId,
                    continuation = null,
                    visitorData = null,
                    preferredAudioLanguage = "en"
                )
            }.getOrDefault(emptyList<ShortItem>() to null)

            items.mapNotNull { item ->
                val id = item.channelId.trim()
                val title = item.channelTitle.trim().removePrefix("@")
                if (id.startsWith("UC") && title.isNotBlank()) {
                    id to title
                } else null
            }.distinctBy { it.first }
        }

    override suspend fun searchShortsByQuery(
        query: String,
        visitorData: String?,
        paramsOverride: String?,
        preferredAudioLanguage: String
    ): Result<List<ShortItem>> = withContext(Dispatchers.IO) {
        val direct = runCatching {
            val cleanQuery = if (query.contains("#shorts", ignoreCase = true)) query.trim() else "${query.trim()} #shorts"
            val hlCode = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) {
                preferredAudioLanguage.lowercase()
            } else {
                "en"
            }

            // WEB client + the Shorts search params are what actually return
            // reel lockups/endpoints; the ANDROID client ignored the params and
            // returned plain long-form results, leaving only the Invidious
            // fallback to supply anchors. No paramsOverride means "Shorts only".
            val clientObj = JSONObject().apply {
                if (visitorData != null) put("visitorData", visitorData)
                put("clientName", "WEB")
                put("clientVersion", InnertubeVersions.web)
                put("hl", hlCode)
                put("gl", "US")
            }

            val payloadObj = JSONObject().apply {
                put("query", cleanQuery)
                put("params", paramsOverride ?: SHORTS_SEARCH_PARAMS)
                put("context", JSONObject().put("client", clientObj))
            }

            val request = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                .header("User-Agent", WEB_USER_AGENT)
                .apply { if (visitorData != null) header("X-Goog-Visitor-Id", visitorData) }
                .post(payloadObj.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val (rawJson, isSuccess, code) = okHttpClient.newCall(request).execute().use { resp ->
                Triple(resp.body?.string().orEmpty(), resp.isSuccessful, resp.code)
            }

            if (!isSuccess) {
                error("Search HTTP $code: ${rawJson.take(120)}")
            }

            val results = mutableListOf<ShortItem>()
            val seenIds = mutableSetOf<String>()

            // 1. Recursive JSON scan for both reelWatchEndpoint AND watchEndpoint
            extractShortsFromJson(JSONObject(rawJson), results, seenIds)

            // 2. Regex fallback matching reelWatchEndpoint videoIds
            if (results.isEmpty()) {
                val endpointRegex = Regex(""""reelWatchEndpoint"\s*:\s*\{\s*"videoId"\s*:\s*"([a-zA-Z0-9_-]{11})"""")
                endpointRegex.findAll(rawJson).forEach { match ->
                    val id = match.groupValues[1]
                    if (seenIds.add(id)) {
                        val title = query.removeSuffix(" #shorts")
                        if (!SlopAndClickbaitFilter.isSlopOrClickbait(title)) {
                            results.add(
                                ShortItem(
                                    id = id,
                                    title = title,
                                    isShortForm = true
                                )
                            )
                        }
                    }
                }
            }

            if (results.isEmpty()) {
                val keys = JSONObject(rawJson).keys().asSequence().toList()
                error("HTTP 200 (keys: $keys) but 0 IDs. Tail: ${rawJson.takeLast(180)}")
            }

            results
        }
        val directResults = direct.getOrNull()
        if (!directResults.isNullOrEmpty()) return@withContext Result.success(directResults)

        // Direct search is bot-gated on many networks. A public Invidious instance can still
        // supply candidate Shorts, and the feed's normal filters still reject feedback/blocked
        // items before anything reaches the pager.
        val proxied = searchShortsForFeedViaInvidious(okHttpClient, query, preferredAudioLanguage)
        if (proxied.isNotEmpty()) Result.success(proxied) else direct
    }

    override suspend fun fetchReelSequence(
        seedVideoId: String?,
        continuation: String?,
        visitorData: String?,
        preferredAudioLanguage: String,
        sequenceParams: String?
    ): Pair<List<ShortItem>, String?> = withContext(Dispatchers.IO) {
        runCatching {
            val hlCode = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) {
                preferredAudioLanguage.lowercase()
            } else {
                "en"
            }

            val clientObj = JSONObject().apply {
                if (visitorData != null) put("visitorData", visitorData)
                put("clientName", "WEB")
                put("clientVersion", InnertubeVersions.web)
                put("hl", hlCode)
                put("gl", "US")
            }

            val payloadObj = JSONObject().apply {
                put("context", JSONObject().put("client", clientObj))
                if (continuation != null) {
                    put("continuation", continuation)
                } else {
                    // The endpoint wants sequenceParams as a scalar base64 blob
                    // (an object shape 400s). Prefer the blob captured from the
                    // seed's reelWatchEndpoint (it carries the full queue
                    // context); fall back to a minimal blob encoding just the
                    // seed videoId (protobuf field 1), which the endpoint also
                    // accepts. The previous top-level "seedVideoId" field was
                    // silently ignored, returning one unrelated trending item.
                    val sequence = sequenceParams?.takeIf { it.isNotBlank() }
                        ?: seedVideoId?.takeIf { it.isNotBlank() }?.let { minimalSequenceParams(it) }
                        ?: return@runCatching (emptyList<ShortItem>() to null)
                    put("sequenceParams", sequence)
                }
            }

            val request = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/reel/reel_watch_sequence?prettyPrint=false")
                .header("User-Agent", WEB_USER_AGENT)
                .apply { if (visitorData != null) header("X-Goog-Visitor-Id", visitorData) }
                .post(payloadObj.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val rawJson = okHttpClient.newCall(request).execute().use { it.body?.string() }
                ?: return@runCatching (emptyList<ShortItem>() to null)

            val root = JSONObject(rawJson)
            val extracted = mutableListOf<ShortItem>()
            val seenIds = mutableSetOf<String>()
            extractShortsFromJson(root, extracted, seenIds)
            // Reel sequence entries carry no channel identity; mark them so feed
            // gates can exempt the placeholder-creator rejection for these
            // algorithmically-vetted items (identity enriches on play).
            val items = extracted.map { it.copy(fromReelSequence = true) }

            val nextContinuation = findReelContinuation(root)
                ?: Regex(""""(?:continuation|token)"\s*:\s*"([a-zA-Z0-9_%=-]{20,})"""")
                    .find(rawJson)?.groupValues?.getOrNull(1)
                ?: root.optString("continuation").ifEmpty { null }

            items to nextContinuation
        }.getOrDefault(emptyList<ShortItem>() to null)
    }

    /** Minimal reel sequenceParams blob encoding a single seed videoId (protobuf field 1). */
    private fun minimalSequenceParams(videoId: String): String {
        val idBytes = videoId.toByteArray(Charsets.UTF_8)
        val raw = byteArrayOf(0x0A, idBytes.size.toByte()) + idBytes
        return android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)
    }

    /** Reads continuationEndpoint.continuationCommand.token anywhere in the response. */
    private fun findReelContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findReelContinuation(node.get(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findReelContinuation(node.get(i))?.let { return it }
                }
            }
        }
        return null
    }

    /**
     * Reads the channel's actual Shorts tab. The old `VLUUSH...` playlist ID now returns
     * "The playlist does not exist", so this browses the channel with YouTube's Shorts-tab
     * selector and parses the `shortsLockupViewModel` grid items. One continuation page is
     * followed when the caller asks for more than the first page contains.
     */
    override suspend fun fetchChannelShorts(
        channelId: String,
        channelName: String,
        limit: Int
    ): List<DatedShortItem> = withContext(Dispatchers.IO) {
        runCatching {
            if (!channelId.startsWith("UC") || limit <= 0) {
                return@runCatching emptyList<DatedShortItem>()
            }

            val shorts = mutableListOf<ShortItem>()
            val seen = mutableSetOf<String>()

            fun collect(rawJson: String) {
                if (rawJson.isBlank() || shorts.size >= limit) return
                collectChannelShorts(
                    JSONObject(rawJson), channelId, channelName, shorts, seen, limit
                )
            }

            val (firstJson, firstCode) = browseChannelShorts(channelId, continuation = null)
            if (firstCode != 200) {
                Log.w(
                    LOGCAT_TAG,
                    "channel shorts HTTP $firstCode for $channelId: ${firstJson.take(120)}"
                )
            }
            collect(firstJson)

            if (shorts.size < limit && firstJson.isNotBlank()) {
                val continuation = findBrowseContinuation(JSONObject(firstJson))
                if (continuation != null) {
                    val (nextJson, nextCode) = browseChannelShorts(channelId, continuation)
                    if (nextCode != 200) {
                        Log.w(LOGCAT_TAG, "channel shorts continuation HTTP $nextCode for $channelId")
                    }
                    collect(nextJson)
                }
            }

            Log.d(
                LOGCAT_TAG,
                "channel shorts $channelId HTTP=$firstCode parsed=${shorts.size} limit=$limit"
            )

            val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            dateFormat.timeZone = java.util.TimeZone.getTimeZone("UTC")
            val now = System.currentTimeMillis()
            shorts.mapIndexed { index, item ->
                DatedShortItem(
                    item = item,
                    // The Shorts grid is newest-first; synthesize descending timestamps so the
                    // caller's publishedIso sort preserves YouTube's ordering.
                    publishedIso = dateFormat.format(java.util.Date(now - index * 60_000L))
                )
            }
        }.getOrElse { error ->
            Log.w(LOGCAT_TAG, "channel shorts failed for $channelId: ${error.message}")
            emptyList()
        }
    }

    /**
     * One page of the channel's Shorts tab. The recommendation engine keeps the returned
     * continuation per channel, so each load-more pass reads a deeper page instead of
     * re-reading the same first page forever.
     */
    override suspend fun fetchChannelShortsPage(
        channelId: String,
        channelName: String,
        continuation: String?
    ): ShortsChannelPage = withContext(Dispatchers.IO) {
        if (!channelId.startsWith("UC")) {
            return@withContext ShortsChannelPage(emptyList(), null, success = false)
        }

        val (rawJson, code) = runCatching {
            browseChannelShorts(channelId, continuation)
        }.getOrElse { error ->
            Log.w(LOGCAT_TAG, "channel shorts page failed for $channelId: ${error.message}")
            return@withContext ShortsChannelPage(emptyList(), null, success = false)
        }

        if (code != 200) {
            Log.w(LOGCAT_TAG, "channel shorts page HTTP $code for $channelId")
            return@withContext ShortsChannelPage(emptyList(), null, success = false)
        }

        runCatching {
            val root = JSONObject(rawJson)
            val items = mutableListOf<ShortItem>()
            val seen = mutableSetOf<String>()
            collectChannelShorts(
                root,
                channelId,
                channelName,
                items,
                seen,
                CHANNEL_SHORTS_PAGE_LIMIT
            )
            val next = findBrowseContinuation(root)
            Log.d(
                LOGCAT_TAG,
                "channel shorts page $channelId parsed=${items.size} continuation=${next != null}"
            )
            ShortsChannelPage(items, next, success = true)
        }.getOrElse { error ->
            Log.w(LOGCAT_TAG, "channel shorts page parse failed for $channelId: ${error.message}")
            ShortsChannelPage(emptyList(), null, success = false)
        }
    }

    private fun browseChannelShorts(channelId: String, continuation: String?): Pair<String, Int> {
        val clientObj = JSONObject().apply {
            put("clientName", "WEB")
            put("clientVersion", InnertubeVersions.web)
            put("hl", "en")
            put("gl", "US")
        }
        val payloadObj = JSONObject().apply {
            if (continuation == null) {
                put("browseId", channelId)
                put("params", CHANNEL_SHORTS_TAB_PARAMS)
            } else {
                put("continuation", continuation)
            }
            put("context", JSONObject().put("client", clientObj))
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .post(payloadObj.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return okHttpClient.newCall(request).execute().use { resp ->
            resp.body?.string().orEmpty() to resp.code
        }
    }

    private fun findBrowseContinuation(node: Any?): String? =
        // The page header/description also carries engagement-panel continuation tokens.
        // Prefer the Shorts grid so those never get sent back as a page cursor.
        findContinuationUnderRenderer(node, "richGridRenderer")
            ?: findContinuationUnderRenderer(node, "gridRenderer")
            ?: findContinuationToken(node)

    private fun findContinuationUnderRenderer(node: Any?, rendererKey: String): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(rendererKey)?.let { renderer ->
                    findContinuationToken(renderer)?.let { return it }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findContinuationUnderRenderer(node.get(keys.next()), rendererKey)?.let {
                        return it
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findContinuationUnderRenderer(node.get(i), rendererKey)?.let { return it }
                }
            }
        }
        return null
    }

    private fun findContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                // Current WEB responses put the token inside continuationCommand; older
                // responses exposed it directly on continuationEndpoint, and legacy
                // renderers used nextContinuationData.continuation.
                val renderer = node.optJSONObject("continuationItemRenderer")
                val endpoint = renderer?.optJSONObject("continuationEndpoint")
                val token = endpoint?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeUnless { it.isNullOrBlank() }
                    ?: endpoint?.optString("token")?.takeUnless { it.isNullOrBlank() }
                    ?: renderer?.optJSONObject("nextContinuationData")
                        ?.optString("continuation")
                        ?.takeUnless { it.isNullOrBlank() }
                    ?: node.optJSONObject("continuationCommand")
                        ?.optString("token")
                        ?.takeUnless { it.isNullOrBlank() }
                    ?: node.optJSONObject("nextContinuationData")
                        ?.optString("continuation")
                        ?.takeUnless { it.isNullOrBlank() }
                if (!token.isNullOrBlank()) return token

                val keys = node.keys()
                while (keys.hasNext()) {
                    findContinuationToken(node.get(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findContinuationToken(node.get(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun collectChannelShorts(
        node: Any?,
        channelId: String,
        channelName: String,
        out: MutableList<ShortItem>,
        seen: MutableSet<String>,
        limit: Int
    ) {
        if (out.size >= limit) return
        when (node) {
            is JSONObject -> {
                val lockup = node.optJSONObject("shortsLockupViewModel")
                if (lockup != null) {
                    val videoId = lockup.optJSONObject("onTap")
                        ?.optJSONObject("innertubeCommand")
                        ?.optJSONObject("reelWatchEndpoint")
                        ?.optString("videoId")
                        .orEmpty()
                    val title = lockup.optJSONObject("overlayMetadata")
                        ?.optJSONObject("primaryText")
                        ?.optString("content")
                        .takeUnless { it.isNullOrBlank() }
                        ?: lockup.optString("accessibilityText")
                            .substringBefore(", ")
                            .takeUnless { it.isBlank() }
                        ?: "Short"
                    if (videoId.length == 11 && seen.add(videoId)) {
                        addChannelShort(videoId, title, 0, channelId, channelName, out)
                    }
                }

                val renderer = node.optJSONObject("playlistVideoRenderer")
                    ?: node.optJSONObject("videoRenderer")
                    ?: node.optJSONObject("gridVideoRenderer")
                if (renderer != null) {
                    val videoId = renderer.optString("videoId").orEmpty()
                    if (videoId.length == 11 && seen.add(videoId)) {
                        val title = renderer.optJSONObject("title")
                            ?.optJSONArray("runs")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .takeUnless { it.isNullOrBlank() }
                            ?: renderer.optJSONObject("title")?.optString("simpleText")
                            ?: "Short"
                        addChannelShort(
                            videoId,
                            title,
                            parseDurationSeconds(renderer),
                            channelId,
                            channelName,
                            out
                        )
                    }
                }

                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectChannelShorts(node.get(keys.next()), channelId, channelName, out, seen, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectChannelShorts(node.get(i), channelId, channelName, out, seen, limit)
                }
            }
        }
    }

    private fun addChannelShort(
        videoId: String,
        title: String,
        durationSeconds: Int,
        channelId: String,
        channelName: String,
        out: MutableList<ShortItem>
    ) {
        if (SlopAndClickbaitFilter.isSlopOrClickbait(title, channelName)) return
        out.add(
            ShortItem(
                id = videoId,
                title = title,
                channelTitle = channelName,
                channelId = channelId,
                durationSeconds = durationSeconds,
                // Everything on a channel's Shorts tab is short-form even without a length badge.
                isShortForm = true
            )
        )
    }

    suspend fun fetchSimilarChannelShorts(
        subscribedChannel: SubscriptionEntity,
        seedShortVideoId: String?,
        visitorData: String?
    ): List<ShortItem> = withContext(Dispatchers.IO) {
        val combined = mutableListOf<ShortItem>()
        val seenIds = mutableSetOf<String>()

        if (seedShortVideoId != null) {
            val (relatedReelItems, _) = fetchReelSequence(
                seedVideoId = seedShortVideoId,
                continuation = null,
                visitorData = visitorData,
                preferredAudioLanguage = "en"
            )
            relatedReelItems.forEach { item ->
                if (seenIds.add(item.id)) {
                    combined.add(item)
                }
            }
        }

        val lookalikeQuery = "${subscribedChannel.name} #shorts"
        val searchItems = searchShortsByQuery(
            query = lookalikeQuery,
            visitorData = visitorData,
            paramsOverride = null,
            preferredAudioLanguage = "en"
        ).getOrDefault(emptyList())

        searchItems.forEach { item ->
            if (seenIds.add(item.id)) {
                combined.add(item)
            }
        }

        combined
    }

    private fun extractShortsFromJson(
        node: Any?,
        out: MutableList<ShortItem>,
        seenIds: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val endpoint = node.optJSONObject("reelWatchEndpoint")
                    ?: node.optJSONObject("navigationEndpoint")?.optJSONObject("reelWatchEndpoint")
                    ?: node.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")

                if (endpoint != null) {
                    val videoId = endpoint.optString("videoId").takeIf { it.length == 11 }.orEmpty()
                    if (videoId.length == 11 && seenIds.add(videoId)) {
                        val title = node.optJSONObject("headline")?.optString("simpleText")
                            ?: node.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                            ?: node.optJSONObject("title")?.optString("simpleText")
                            ?: node.optString("accessibilityText").substringBefore(",")
                            .ifEmpty { "YouTube Short" }
                        val channelName = node.optJSONObject("channelTitle")?.optString("simpleText")
                            ?: node.optJSONObject("owner")?.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                            ?: node.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                            ?: ""
                        val channelId = node.optJSONObject("owner")
                            ?.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("browseEndpoint")
                            ?.optString("browseId")
                            .takeUnless { it.isNullOrBlank() }
                            ?: node.optJSONObject("shortBylineText")
                                ?.optJSONArray("runs")
                                ?.optJSONObject(0)
                                ?.optJSONObject("navigationEndpoint")
                                ?.optJSONObject("browseEndpoint")
                                ?.optString("browseId").orEmpty()

                        val audioTitle = firstAudioTitle(node)
                        val sequenceParams = endpoint.optString("sequenceParams")
                            .takeIf { it.isNotBlank() }
                        val overlayViews = node.optJSONObject("viewCountText")
                            ?.optString("simpleText")?.takeIf { it.isNotBlank() }

                        if (!SlopAndClickbaitFilter.isSlopOrClickbait(title, channelName)) {
                            out.add(
                                ShortItem(
                                    id = videoId,
                                    title = title,
                                    channelTitle = channelName.ifBlank { "YouTube Creator" },
                                    channelId = channelId,
                                    durationSeconds = parseDurationSeconds(node),
                                    isShortForm = true,
                                    audioTrackTitle = audioTitle?.takeIf { it.isNotBlank() },
                                    overlayViews = overlayViews,
                                    reelSequenceParams = sequenceParams
                                )
                            )
                        }
                    }
                }

                val shortsLockup = node.optJSONObject("shortsLockupViewModel")
                if (shortsLockup != null) {
                    val lockupEndpoint = shortsLockup.optJSONObject("onTap")
                        ?.optJSONObject("innertubeCommand")
                        ?.optJSONObject("reelWatchEndpoint")
                    val videoId = lockupEndpoint?.optString("videoId")?.takeIf { it.length == 11 }
                        ?: shortsLockup.optString("entityId").removePrefix("shorts-lockup-").takeIf { it.length == 11 }
                    if (!videoId.isNullOrBlank() && seenIds.add(videoId)) {
                        val overlayMetadata = shortsLockup.optJSONObject("overlayMetadata")
                        val title = overlayMetadata?.optJSONObject("primaryText")?.optString("content")
                            ?.takeIf { it.isNotBlank() }
                            ?: overlayMetadata?.optJSONObject("title")?.optString("content")
                            ?.takeIf { it.isNotBlank() }
                            ?: shortsLockup.optString("accessibilityText").substringBefore(",")
                                .takeIf { it.isNotBlank() }
                            ?: "YouTube Short"
                        val audioTitle = firstAudioTitle(shortsLockup)
                        // "80K views · 23h ago" second row: keep the views part for
                        // engagement ranking / the spam view gate.
                        val overlayViews = overlayMetadata?.optJSONObject("secondRow")
                            ?.optJSONArray("metadataParts")?.optJSONObject(0)
                            ?.optJSONObject("text")?.optString("content")
                            ?.substringBefore("·")?.trim()?.takeIf { it.isNotBlank() }
                        val lockupChannelId = shortsLockup.optJSONObject("menuOnTap")
                            ?.optJSONObject("innertubeCommand")
                            ?.optJSONObject("browseEndpoint")
                            ?.optString("browseId").orEmpty()
                        if (!SlopAndClickbaitFilter.isSlopOrClickbait(title)) {
                            out.add(
                                ShortItem(
                                    id = videoId,
                                    title = title,
                                    channelTitle = "YouTube Creator",
                                    channelId = lockupChannelId,
                                    durationSeconds = 0,
                                    isShortForm = true,
                                    audioTrackTitle = audioTitle?.takeIf { it.isNotBlank() },
                                    overlayViews = overlayViews,
                                    reelSequenceParams = lockupEndpoint
                                        ?.optString("sequenceParams")?.takeIf { it.isNotBlank() }
                                )
                            )
                        }
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    extractShortsFromJson(node.get(keys.next()), out, seenIds)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractShortsFromJson(node.get(i), out, seenIds)
                }
            }
        }
    }

    /**
     * Reads a YouTube length badge ("0:42", "1:02:03") from a renderer. Returns 0 when the
     * response has no length metadata, which callers treat as "unknown" rather than invalid.
     */
    private fun parseDurationSeconds(node: JSONObject): Int {
        val lengthText = node.optJSONObject("lengthText")
            ?: node.optJSONObject("thumbnailOverlayTimeStatusRenderer")?.optJSONObject("text")
        if (lengthText == null) return 0

        val raw = lengthText.optString("simpleText").ifBlank {
            lengthText.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
        }
        if (raw.isBlank()) return 0

        val parts = raw.trim().split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    /** Audio/sound renderer keys worth reading a title from, including the current-reel container. */
    private val audioRendererKeys: List<String> = listOf(
        "reelWatchEndpoint",
        "soundAttributionTitle",
        "audioTrack",
        "musicTrack",
        "soundMetadata",
        "pivotButtonRenderer",
        "pivotButtonViewModel",
        "audioButton",
        "audioAttribution"
    )

    /**
     * Walks the known audio/sound renderer shapes and returns the first non-blank title found.
     * Audio labels live under different keys depending on the renderer shape ("soundAttributionTitle",
     * "audioTrack", "musicTrack", ...), and any of them can be absent, so candidates are checked with
     * explicit null/blank handling instead of a bare elvis chain (whose empty strings would stop the
     * walk early and fall through to the generic "Original Sound" label).
     */
    private fun firstAudioTitle(node: Any?): String? {
        if (node is JSONObject) {
            for (key in audioRendererKeys) {
                val candidate = node.opt(key) ?: continue
                if (candidate is JSONObject) {
                    firstAudioTitleFrom(candidate)?.let { return it }
                }
            }
            val keys = node.keys()
            while (keys.hasNext()) {
                firstAudioTitle(node.get(keys.next()))?.let { return it }
            }
        } else if (node is JSONArray) {
            for (index in 0 until node.length()) {
                firstAudioTitle(node.optJSONObject(index))?.let { return it }
            }
        }
        return null
    }

    /** Reads the visible audio label out of a sound/audio renderer, one or two levels deep. */
    private fun firstAudioTitleFrom(node: JSONObject): String? {
        for (key in listOf("content", "title", "displayName", "simpleText")) {
            node.optString(key).takeIf { it.isNotBlank() }?.let { return it.trim() }
        }
        for (key in listOf("soundAttributionTitle", "audioAttribution", "attribution")) {
            node.optJSONObject(key)?.let { firstAudioTitleFrom(it)?.let { return it } }
        }
        return null
    }
}
