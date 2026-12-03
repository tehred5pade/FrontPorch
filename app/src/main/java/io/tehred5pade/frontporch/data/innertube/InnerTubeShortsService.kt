package io.tehred5pade.frontporch.data.innertube

import android.util.Log
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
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

private const val ANTI_SLOP_OPERATORS =
    """-ai -sora -kling -midjourney -runway -veo -luma -"ai generated" -"ai art" -"ai video" -prank -fake"""

private const val LOGCAT_TAG = "FRONTPORCH_SHORTS"

private const val WEB_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val WEB_CLIENT_VERSION = "2.20261101.00.00"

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
    private val androidUserAgent =
        "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US) gzip"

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
            val cleanQuery = "$query $ANTI_SLOP_OPERATORS"
            val hlCode = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) {
                preferredAudioLanguage.lowercase()
            } else {
                "en"
            }

            val clientObj = JSONObject().apply {
                if (visitorData != null) put("visitorData", visitorData)
                put("clientName", "ANDROID")
                put("clientVersion", "20.10.38")
                put("androidSdkVersion", 35)
                put("hl", hlCode)
                put("gl", "US")
            }

            val payloadObj = JSONObject().apply {
                put("query", cleanQuery)
                if (paramsOverride != null) put("params", paramsOverride)
                put("context", JSONObject().put("client", clientObj))
            }

            val request = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                .header("User-Agent", androidUserAgent)
                .header("X-YouTube-Client-Name", "3")
                .header("X-YouTube-Client-Version", "20.10.38")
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
        preferredAudioLanguage: String
    ): Pair<List<ShortItem>, String?> = withContext(Dispatchers.IO) {
        runCatching {
            val hlCode = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) {
                preferredAudioLanguage.lowercase()
            } else {
                "en"
            }

            val clientObj = JSONObject().apply {
                if (visitorData != null) put("visitorData", visitorData)
                put("clientName", "ANDROID")
                put("clientVersion", "20.10.38")
                put("androidSdkVersion", 35)
                put("hl", hlCode)
                put("gl", "US")
            }

            val payloadObj = JSONObject().apply {
                if (continuation != null) put("continuation", continuation)
                else if (seedVideoId != null) put("seedVideoId", seedVideoId)
                put("context", JSONObject().put("client", clientObj))
            }

            val request = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/reel/reel_watch_sequence?prettyPrint=false")
                .header("User-Agent", androidUserAgent)
                .header("X-YouTube-Client-Name", "3")
                .header("X-YouTube-Client-Version", "20.10.38")
                .apply { if (visitorData != null) header("X-Goog-Visitor-Id", visitorData) }
                .post(payloadObj.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val rawJson = okHttpClient.newCall(request).execute().use { it.body?.string() }
                ?: return@runCatching (emptyList<ShortItem>() to null)

            val root = JSONObject(rawJson)
            val items = mutableListOf<ShortItem>()
            val seenIds = mutableSetOf<String>()
            extractShortsFromJson(root, items, seenIds)

            val tokenRegex = Regex(""""(?:continuation|token)"\s*:\s*"([a-zA-Z0-9_%=-]{20,})"""")
            val nextContinuation = tokenRegex.find(rawJson)?.groupValues?.getOrNull(1)
                ?: root.optString("continuation").ifEmpty { null }

            items to nextContinuation
        }.getOrDefault(emptyList<ShortItem>() to null)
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
            put("clientVersion", WEB_CLIENT_VERSION)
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
                        if (!SlopAndClickbaitFilter.isSlopOrClickbait(title, channelName)) {
                            out.add(
                                ShortItem(
                                    id = videoId,
                                    title = title,
                                    channelTitle = channelName.ifBlank { "YouTube Creator" },
                                    channelId = channelId,
                                    durationSeconds = parseDurationSeconds(node),
                                    isShortForm = true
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
}
