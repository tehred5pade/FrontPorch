package io.tehred5pade.frontporch.data.search

import android.os.SystemClock
import java.net.URLDecoder
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.random.Random
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

enum class SearchSort(val label: String, val spParam: String?) {
    RELEVANCE("Relevance", null),           // YouTube's default relevance ranking
    POPULARITY("Popularity", "CAMSAhAB"),   // Ranked by popularity / view count
    UPLOAD_DATE("Upload Date", "CAISAhAB")  // Most recent uploads when supported
}

enum class SearchFilter(val label: String, val spParam: String?) {
    ALL("All", null),                     // Pure YouTube relevance across videos, Shorts, and channels
    VIDEOS("Videos", "EgIQAQ%3D%3D"),     // Videos only, ranked by relevance
    SHORTS("Shorts", "EgIQAw%3D%3D"),     // Shorts / vertical reels only
    CHANNELS("Channels", "EgIQAg%3D%3D")  // Channels only, ranked by relevance
}

sealed class YouTubeSearchResult {
    abstract val id: String

    data class Video(
        override val id: String,
        val title: String,
        val channelName: String,
        val channelId: String,
        val durationText: String,
        val metaText: String,
        val thumbnailUrl: String = ""
    ) : YouTubeSearchResult()

    data class Short(
        override val id: String,
        val title: String,
        val viewsText: String,
        val thumbnailUrl: String,
        val channelTitle: String = "",
        val channelId: String = ""
    ) : YouTubeSearchResult()

    data class Channel(
        override val id: String,
        val title: String,
        val handle: String,
        val subscriberCountText: String,
        val avatarUrl: String
    ) : YouTubeSearchResult()
}

data class SearchPage(
    val items: List<YouTubeSearchResult>,
    val continuationToken: String?,
    val errorMessage: String? = null
)

/**
 * YouTube throttles bursts of Innertube searches. Keep a small global pace and reuse recent
 * results so the Search tab, music tab and radio cannot hammer the endpoint at the same time.
 */
private object SearchGovernor {
    private const val TTL_MS = 3 * 60 * 1000L
    private const val MIN_INTERVAL_MS = 450L
    private val permit = Semaphore(2)
    private val cache = Collections.synchronizedMap(LinkedHashMap<String, Cached>(128))
    private var lastRequestAt = 0L

    private data class Cached(val page: SearchPage, val at: Long)

    fun cached(key: String): SearchPage? {
        val entry = cache[key] ?: return null
        if (SystemClock.elapsedRealtime() - entry.at > TTL_MS) {
            cache.remove(key)
            return null
        }
        return entry.page
    }

    fun remember(key: String, page: SearchPage) {
        if (page.errorMessage != null || page.items.isEmpty()) return
        synchronized(cache) {
            if (cache.size >= 128) cache.remove(cache.keys.firstOrNull())
            cache[key] = Cached(page, SystemClock.elapsedRealtime())
        }
    }

    suspend fun <T> paced(block: suspend () -> T): T = permit.withPermit {
        val wait = MIN_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastRequestAt)
        if (wait > 0) delay(wait)
        lastRequestAt = SystemClock.elapsedRealtime()
        block()
    }
}

class YouTubeSearchRepository(private val okHttpClient: OkHttpClient) {

    private val webUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Channel pages rarely change; avoid re-browsing the same creator on every feed batch. */
    private val followedChannelCache = HashMap<String, List<YouTubeSearchResult.Channel>>()

    private val videoIdRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val embeddedVideoIdRegex = Regex("\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"")
    private val thumbnailVideoIdRegex = Regex("/vi/([A-Za-z0-9_-]{11})")

    private fun validVideoId(raw: String?): String? =
        raw?.trim()?.takeIf { videoIdRegex.matches(it) }

    /**
     * Search lockups sometimes carry a playlist/series ID in `contentId` (the `PL...` value
     * from the logcat). Passing that to the player makes every Short fail. Prefer any real
     * 11-character video ID in the lockup, including nested reel/watch endpoints and artwork.
     */
    private fun findVideoId(node: JSONObject): String? {
        val direct = listOf(
            node.optString("videoId"),
            node.optJSONObject("contentId")?.optString("videoId"),
            node.optString("contentId"),
            node.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId"),
            node.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId"),
            node.optJSONObject("navigationEndpoint")
                ?.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId"),
            node.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
        ).mapNotNull { validVideoId(it) }.firstOrNull()
        if (direct != null) return direct

        val json = node.toString()
        return embeddedVideoIdRegex.find(json)?.groupValues?.getOrNull(1)
            ?: thumbnailVideoIdRegex.find(json)?.groupValues?.getOrNull(1)
    }

    suspend fun searchFirstPage(
        query: String,
        filter: SearchFilter = SearchFilter.ALL,
        sort: SearchSort = SearchSort.RELEVANCE
    ): SearchPage = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext SearchPage(emptyList(), null)

        val effectiveQuery = if (filter == SearchFilter.SHORTS && !trimmed.contains("shorts", ignoreCase = true)) {
            "$trimmed #shorts"
        } else {
            trimmed
        }

        // Match YouTube behavior: keep the selected content filter, but when a sort is chosen
        // also apply the sort param (non-ALL filters need a combined filter+sort param).
        val effectiveParams = when {
            sort == SearchSort.RELEVANCE -> filter.spParam
            filter == SearchFilter.ALL -> sort.spParam
            filter == SearchFilter.VIDEOS && sort == SearchSort.UPLOAD_DATE -> "CAISAhAB"
            filter == SearchFilter.VIDEOS && sort == SearchSort.POPULARITY -> "CAMSAhAB"
            filter == SearchFilter.SHORTS && sort == SearchSort.UPLOAD_DATE -> "CAISBAgDEAE%3D"
            filter == SearchFilter.SHORTS && sort == SearchSort.POPULARITY -> "CAMSBggDEAE%3D"
            filter == SearchFilter.CHANNELS && sort == SearchSort.UPLOAD_DATE -> "CAISBAgCEAE%3D"
            filter == SearchFilter.CHANNELS && sort == SearchSort.POPULARITY -> "CAMSBggCEAE%3D"
            else -> filter.spParam ?: sort.spParam
        }

        val key = "search|$effectiveQuery|$effectiveParams|$filter"
        SearchGovernor.cached(key)?.let { return@withContext it }

        val payload = JSONObject().apply {
            put("query", effectiveQuery)
            effectiveParams?.let { put("params", it) }
            put("context", buildClientContext())
        }

        val page = SearchGovernor.paced { executeSearchRequest(payload, filter) }
        SearchGovernor.remember(key, page)
        page
    }

    suspend fun searchNextPage(
        continuationToken: String,
        filter: SearchFilter = SearchFilter.ALL
    ): SearchPage = withContext(Dispatchers.IO) {
        if (continuationToken.isBlank()) return@withContext SearchPage(emptyList(), null)

        val key = "continuation|$continuationToken|$filter"
        SearchGovernor.cached(key)?.let { return@withContext it }

        val payload = JSONObject().apply {
            put("continuation", continuationToken)
            put("context", buildClientContext())
        }

        val page = SearchGovernor.paced { executeSearchRequest(payload, filter) }
        SearchGovernor.remember(key, page)
        page
    }

    /**
     * Kept for callers that only need the first batch. New code should use [searchFirstPage]
     * so it can paginate.
     */
    suspend fun search(
        query: String,
        filter: SearchFilter = SearchFilter.ALL
    ): List<YouTubeSearchResult> = searchFirstPage(query, filter, SearchSort.RELEVANCE).items

    /**
     * Resolves a channel's avatar from its browse page. Imported subscriptions only carry
     * an ID and name, so this fills in the thumbnail used by the channel list.
     */
    suspend fun fetchChannelAvatar(channelId: String): String? = withContext(Dispatchers.IO) {
        if (channelId.isBlank()) return@withContext null

        val payload = JSONObject().apply {
            put("browseId", channelId)
            put("context", buildClientContext())
        }
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", webUa)
            .header("Accept-Language", "en-US,en;q=0.9")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val root = JSONObject(resp.body?.string().orEmpty())
                val header = root.optJSONObject("header") ?: return@runCatching null

                // Current channel pages put the avatar in pageHeaderViewModel.image.
                val sources = header.optJSONObject("pageHeaderRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("pageHeaderViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")

                // Older channel pages used channelHeaderRenderer.thumbnail.thumbnails.
                val thumbnails = header.optJSONObject("channelHeaderRenderer")
                    ?.optJSONObject("thumbnail")
                    ?.optJSONArray("thumbnails")

                val rawUrl = when {
                    sources != null -> (sources.length() - 1 downTo 0)
                        .map { sources.optJSONObject(it)?.optString("url").orEmpty() }
                        .firstOrNull { it.isNotBlank() }

                    thumbnails != null -> (thumbnails.length() - 1 downTo 0)
                        .map { thumbnails.optJSONObject(it)?.optString("url").orEmpty() }
                        .firstOrNull { it.isNotBlank() }

                    else -> null
                } ?: return@runCatching null

                if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
            }
        }.getOrNull()
    }

    /**
     * Resolves a handle (e.g. "@Emlouisecutie"), channel URL, or UC... ID to a canonical
     * (channelId, channelTitle) pair.
     */
    suspend fun resolveHandleOrUrlToChannel(input: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val trimmed = input.trim()
            if (trimmed.isBlank()) return@withContext null

            val cleanHandle = when {
                trimmed.startsWith("https://") || trimmed.startsWith("http://") -> {
                    val path = trimmed.substringAfter("youtube.com/").substringAfter("youtu.be/")
                    when {
                        path.contains("@") -> "@" + path.substringAfter("@").substringBefore("/").substringBefore("?")
                        path.startsWith("channel/") -> path.substringAfter("channel/").substringBefore("/").substringBefore("?")
                        path.startsWith("c/") -> "@" + path.substringAfter("c/").substringBefore("/").substringBefore("?")
                        else -> trimmed
                    }
                }
                else -> trimmed
            }

            if (cleanHandle.startsWith("UC") && cleanHandle.length == 24) {
                val json = browseChannel(cleanHandle, null)
                val title = json?.let { extractChannelTitle(it) }.orEmpty().ifBlank { cleanHandle }
                return@withContext cleanHandle to title
            }

            val handleQuery = if (cleanHandle.startsWith("@")) cleanHandle else "@$cleanHandle"
            val json = browseChannel(handleQuery, null)
            if (json != null) {
                val resolvedId = json.optJSONObject("header")
                    ?.optJSONObject("c4TabbedHeaderRenderer")
                    ?.optString("channelId").orEmpty()
                    .ifBlank {
                        json.optJSONObject("metadata")
                            ?.optJSONObject("channelMetadataRenderer")
                            ?.optString("externalId").orEmpty()
                    }
                val resolvedTitle = extractChannelTitle(json)
                if (resolvedId.startsWith("UC")) {
                    return@withContext resolvedId to resolvedTitle.ifBlank { handleQuery }
                }
            }

            // Fallback to search
            val searchResults = runCatching { searchFirstPage(handleQuery, filter = SearchFilter.CHANNELS).items }
                .getOrDefault(emptyList())
                .filterIsInstance<YouTubeSearchResult.Channel>()
            val matched = searchResults.firstOrNull() ?: return@withContext null
            matched.id to matched.title
        }

    private fun extractChannelTitle(node: JSONObject): String {
        val header = node.optJSONObject("header")
        val c4Header = header?.optJSONObject("c4TabbedHeaderRenderer")
        val c4Title = c4Header?.optString("title").orEmpty()
        if (c4Title.isNotBlank()) return c4Title

        val meta = node.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")
        val metaTitle = meta?.optString("title").orEmpty()
        if (metaTitle.isNotBlank()) return metaTitle

        return readText(header?.optJSONObject("pageHeaderRenderer")?.optJSONObject("pageTitle"))
    }

    private val handleRegex = Regex("@[A-Za-z0-9._-]{3,30}")
    private val urlHandleRegex = Regex("""youtube\.com/(@[A-Za-z0-9._-]{3,30}|channel/UC[A-Za-z0-9_-]{22}|c/[A-Za-z0-9._-]{3,30})""")
    private val ignoredHandles = setOf(
        "@shorts", "@youtube", "@gmail", "@admin", "@help", "@info", "@support", "@video", "@music"
    )

    fun extractHandlesFromText(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val found = mutableListOf<String>()

        handleRegex.findAll(text).forEach { match ->
            val h = match.value.lowercase()
            if (h !in ignoredHandles && h.length >= 4) {
                found.add(h)
            }
        }

        urlHandleRegex.findAll(text).forEach { match ->
            val matchVal = match.groupValues[1]
            if (matchVal.startsWith("@")) {
                val h = matchVal.lowercase()
                if (h !in ignoredHandles && h.length >= 4) found.add(h)
            } else {
                found.add(matchVal)
            }
        }

        return found.distinct()
    }

    /**
     * Reads the "Channels"/"Following" tab of a channel page. Unlike a name-based channel
     * search this returns the creators the channel actually links to, which is what the Shorts
     * one-hop source is supposed to be.
     */
    suspend fun fetchChannelsFollowedBy(channelId: String): List<YouTubeSearchResult.Channel> =
        withContext(Dispatchers.IO) {
            val resolvedId = if (channelId.startsWith("UC")) {
                channelId
            } else {
                resolveHandleOrUrlToChannel(channelId)?.first ?: return@withContext emptyList()
            }
            val cached = synchronized(followedChannelCache) { followedChannelCache[resolvedId] }
            if (cached != null) return@withContext cached

            val initial = browseChannel(resolvedId, null) ?: return@withContext emptyList()
            val params = findChannelsTabParams(initial)
            val root = browseChannel(
                resolvedId,
                params ?: "EgZjaGFubmVscw==" // protobuf field for the channel "channels" tab
            ) ?: initial

            val found = LinkedHashMap<String, String>()
            collectBrowseChannels(root, found)
            if (found.isEmpty() && root !== initial) collectBrowseChannels(initial, found)
            found.remove(resolvedId) // a channel's own ID is not something it follows

            val result = found.map { (id, title) ->
                YouTubeSearchResult.Channel(
                    id = id,
                    title = title,
                    handle = "",
                    subscriberCountText = "",
                    avatarUrl = ""
                )
            }
            synchronized(followedChannelCache) { followedChannelCache[resolvedId] = result }
            result
        }

    private fun browseChannel(channelId: String, params: String?): JSONObject? {
        val payload = JSONObject().apply {
            put("browseId", channelId)
            if (!params.isNullOrBlank()) put("params", params)
            put("context", buildClientContext())
        }
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", webUa)
            .header("Accept-Language", "en-US,en;q=0.9")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun findChannelsTabParams(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("tabRenderer")
                val title = renderer?.optJSONObject("title")?.let { readText(it) }
                    ?: node.optJSONObject("title")?.let { readText(it) }.orEmpty()
                val url = (renderer?.optJSONObject("endpoint") ?: node.optJSONObject("endpoint"))
                    ?.optJSONObject("commandMetadata")
                    ?.optJSONObject("webCommandMetadata")
                    ?.optString("url").orEmpty()
                if (title.equals("Channels", ignoreCase = true) ||
                    title.equals("Following", ignoreCase = true) ||
                    url.contains("/channels", ignoreCase = true) ||
                    url.contains("/following", ignoreCase = true)
                ) {
                    val params = (renderer?.optJSONObject("endpoint") ?: node.optJSONObject("endpoint"))
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("params").orEmpty()
                    if (params.isNotBlank()) return params
                    val queryParam = url.substringAfter('?', "")
                        .split('&')
                        .firstOrNull { it.startsWith("params=", ignoreCase = true) }
                        ?.substringAfter('=')
                    if (!queryParam.isNullOrBlank()) {
                        return runCatching { URLDecoder.decode(queryParam, "UTF-8") }
                            .getOrDefault(queryParam)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findChannelsTabParams(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findChannelsTabParams(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun collectBrowseChannels(node: Any?, out: MutableMap<String, String>) {
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("channelRenderer")
                    ?: node.optJSONObject("compactChannelRenderer")
                    ?: node.optJSONObject("gridChannelRenderer")
                if (renderer != null) {
                    val id = renderer.optString("channelId")
                    val title = readText(renderer.optJSONObject("title")).trim()
                    if (id.startsWith("UC") && title.isNotBlank()) out.putIfAbsent(id, title)
                }
                node.optJSONObject("lockupViewModel")?.let { lvm ->
                    val id = lvm.optString("contentId").takeIf { it.startsWith("UC") }.orEmpty()
                    val metadata = lvm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                    val title = metadata?.optJSONObject("title")?.optString("content")
                        .takeUnless { it.isNullOrBlank() }
                        ?: readText(metadata?.optJSONObject("title"))
                    if (id.isNotBlank() && title.isNotBlank()) {
                        out.putIfAbsent(id, title.trim())
                    }
                }
                // Current channel pages put "Featured channels" in listItemViewModel rows,
                // with the channel ID on the tap command rather than in a channelRenderer.
                node.optJSONObject("listItemViewModel")?.let { item ->
                    val titleObj = item.optJSONObject("title")
                    val title = titleObj?.optString("content").orEmpty()
                        .ifBlank { readText(titleObj) }
                        .trim()
                    val command = item.optJSONObject("rendererContext")
                        ?.optJSONObject("commandContext")
                        ?.optJSONObject("onTap")
                        ?.optJSONObject("innertubeCommand")
                        ?: item.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
                        ?: item.optJSONObject("navigationEndpoint")
                    val id = command?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                    if (id.startsWith("UC") && title.isNotBlank()) out.putIfAbsent(id, title)
                }
                val keys = node.keys()
                while (keys.hasNext()) collectBrowseChannels(node.opt(keys.next()), out)
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectBrowseChannels(node.opt(i), out)
            }
        }
    }

    private fun buildClientContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject().apply {
            put("clientName", "WEB")
            put("clientVersion", io.tehred5pade.frontporch.extractor.InnertubeVersions.web)
            put("hl", "en")
            put("gl", "US")
            put("originalUrl", "https://www.youtube.com")
            put("platform", "DESKTOP")
            put("clientFormFactor", "UNKNOWN_FORM_FACTOR")
        }
    )

    private suspend fun executeSearchRequest(
        payload: JSONObject,
        filter: SearchFilter
    ): SearchPage {
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false&hl=en&gl=US")
            .header("User-Agent", webUa)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        var attempt = 0
        while (true) {
            val response = runCatching { okHttpClient.newCall(req).execute() }.getOrNull()
                ?: return SearchPage(emptyList(), null, "Unable to reach YouTube. Check your connection and try again.")
            val code = response.code
            if (code == 429 || code == 403) {
                val retryAfter = response.header("Retry-After")?.toLongOrNull()
                response.close()
                if (attempt < 2) {
                    val waitMs = retryAfter?.times(1000L)?.coerceAtMost(5_000L)
                        ?: (600L * (attempt + 1))
                    attempt++
                    delay(waitMs + Random.nextLong(0, 200))
                    continue
                }
                return SearchPage(
                    emptyList(),
                    null,
                    "YouTube is temporarily rate-limiting requests. Please try again in a moment."
                )
            }
            if (!response.isSuccessful) {
                val message = "YouTube returned an error ($code)."
                response.close()
                return SearchPage(emptyList(), null, message)
            }
            return try {
                parseSearchResponse(response, filter)
            } catch (e: Exception) {
                SearchPage(emptyList(), null, "Could not read YouTube's response. Please try again.")
            } finally {
                response.close()
            }
        }
    }

    private fun parseSearchResponse(resp: Response, filter: SearchFilter): SearchPage {
        val root = JSONObject(resp.body?.string().orEmpty())

        val rawResults = mutableListOf<YouTubeSearchResult>()
        val seenIds = mutableSetOf<String>()

        // Initial result sections.
        root.optJSONObject("contents")
            ?.optJSONObject("twoColumnSearchResultsRenderer")
            ?.optJSONObject("primaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.let { parseSectionArray(it, rawResults, seenIds) }

        // Continuation batches arrive in onResponseReceivedCommands.
        root.optJSONArray("onResponseReceivedCommands")?.let { commands ->
            for (i in 0 until commands.length()) {
                commands.optJSONObject(i)
                    ?.optJSONObject("appendContinuationItemsAction")
                    ?.optJSONArray("continuationItems")
                    ?.let { parseSectionArray(it, rawResults, seenIds) }
            }
        }

        val nextToken = findContinuationToken(root)

        val filtered = when (filter) {
            SearchFilter.SHORTS -> rawResults.mapNotNull { result ->
                when (result) {
                    is YouTubeSearchResult.Short -> result
                    is YouTubeSearchResult.Video -> YouTubeSearchResult.Short(
                        id = result.id,
                        title = result.title,
                        viewsText = result.metaText,
                        thumbnailUrl = result.thumbnailUrl.ifBlank {
                            "https://i.ytimg.com/vi/${result.id}/hqdefault.jpg"
                        },
                        channelTitle = result.channelName,
                        channelId = result.channelId
                    )
                    is YouTubeSearchResult.Channel -> null
                }
            }
            SearchFilter.VIDEOS -> rawResults.filterIsInstance<YouTubeSearchResult.Video>()
            SearchFilter.CHANNELS -> rawResults.filterIsInstance<YouTubeSearchResult.Channel>()
            SearchFilter.ALL -> rawResults
        }

        return SearchPage(items = filtered, continuationToken = nextToken)
    }

    private fun parseSectionArray(
        sections: JSONArray,
        out: MutableList<YouTubeSearchResult>,
        seenIds: MutableSet<String>
    ) {
        for (i in 0 until sections.length()) {
            val section = sections.opt(i)
            // Some YouTube responses nest actual results inside shelf renderers
            // (including reel shelves). Walking the shelf node preserves those results.
            parseShelfOrNode(section, out, seenIds)
        }
    }

    private fun parseShelfOrNode(
        node: Any?,
        out: MutableList<YouTubeSearchResult>,
        seenIds: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val shelf = node.optJSONObject("shelfRenderer")
                if (shelf != null) {
                    parseNodeRecursive(shelf.optJSONObject("content"), out, seenIds)
                    return
                }
                val richShelf = node.optJSONObject("richShelfRenderer")
                if (richShelf != null) {
                    parseNodeRecursive(richShelf.optJSONArray("contents"), out, seenIds)
                    return
                }
                val reelShelf = node.optJSONObject("reelShelfRenderer")
                if (reelShelf != null) {
                    parseNodeRecursive(reelShelf.optJSONArray("items"), out, seenIds)
                    // also parse rest of shelf in case structure differs
                    parseNodeRecursive(reelShelf, out, seenIds)
                    return
                }
                parseNodeRecursive(node, out, seenIds)
            }
            is JSONArray -> {
                for (j in 0 until node.length()) parseShelfOrNode(node.opt(j), out, seenIds)
            }
        }
    }

    private fun parseNodeRecursive(
        node: Any?,
        out: MutableList<YouTubeSearchResult>,
        seenIds: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                var parsedHere = false

                // 1. videoRenderer
                node.optJSONObject("videoRenderer")?.let { vr ->
                    parseVideo(vr)?.let { parsed ->
                        val key = when (parsed) {
                            is YouTubeSearchResult.Video -> "v_${parsed.id}"
                            is YouTubeSearchResult.Short -> "s_${parsed.id}"
                            is YouTubeSearchResult.Channel -> "c_${parsed.id}"
                        }
                        if (seenIds.add(key)) out.add(parsed)
                        parsedHere = true
                    }
                }

                // 2. channelRenderer
                node.optJSONObject("channelRenderer")?.let { cr ->
                    parseChannel(cr)?.let { parsed ->
                        if (seenIds.add("c_${parsed.id}")) out.add(parsed)
                        parsedHere = true
                    }
                }

                // 3. reelItemRenderer
                node.optJSONObject("reelItemRenderer")?.let { rir ->
                    parseShortEntry(JSONObject().put("reelItemRenderer", rir))?.let { parsed ->
                        if (seenIds.add("s_${parsed.id}")) out.add(parsed)
                        parsedHere = true
                    }
                }

                // 4. shortsLockupViewModel
                node.optJSONObject("shortsLockupViewModel")?.let { slv ->
                    parseShortEntry(JSONObject().put("shortsLockupViewModel", slv))?.let { parsed ->
                        if (seenIds.add("s_${parsed.id}")) out.add(parsed)
                        parsedHere = true
                    }
                }

                // 5. lockupViewModel
                node.optJSONObject("lockupViewModel")?.let { lvm ->
                    parseLockupViewModel(lvm)?.let { parsed ->
                        val key = when (parsed) {
                            is YouTubeSearchResult.Video -> "v_${parsed.id}"
                            is YouTubeSearchResult.Short -> "s_${parsed.id}"
                            is YouTubeSearchResult.Channel -> "c_${parsed.id}"
                        }
                        if (seenIds.add(key)) out.add(parsed)
                        parsedHere = true
                    }
                }

                // Avoid recursing into already-parsed renderer payloads (can create duplicates / extra work).
                if (parsedHere) return

                val keys = node.keys()
                while (keys.hasNext()) {
                    parseNodeRecursive(node.opt(keys.next()), out, seenIds)
                }
            }
            is JSONArray -> {
                for (j in 0 until node.length()) {
                    parseNodeRecursive(node.opt(j), out, seenIds)
                }
            }
        }
    }

    private fun parseLockupViewModel(lvm: JSONObject): YouTubeSearchResult? {
        val lvmStr = lvm.toString()
        val contentId = findVideoId(lvm) ?: return null

        val metadata = lvm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metadata?.optJSONObject("title")?.optString("content")
            ?: readText(metadata?.optJSONObject("title"))
        val subtitle = metadata?.optJSONObject("subtitle")?.optString("content")
            ?: readText(metadata?.optJSONObject("subtitle"))

        val isShort = lvmStr.contains("reelWatchEndpoint") ||
            lvmStr.contains("SHORTS", ignoreCase = true) ||
            contentId.startsWith("shorts") ||
            title.contains("#shorts", ignoreCase = true)

        val realThumbnail = extractThumbnailUrl(lvm, contentId)
        return if (isShort) {
            YouTubeSearchResult.Short(
                id = contentId,
                title = title,
                viewsText = subtitle,
                thumbnailUrl = realThumbnail.ifBlank {
                    "https://i.ytimg.com/vi/$contentId/hqdefault.jpg"
                }
            )
        } else {
            YouTubeSearchResult.Video(
                id = contentId,
                title = title,
                channelName = subtitle,
                channelId = "",
                durationText = "",
                metaText = "",
                thumbnailUrl = realThumbnail
            )
        }
    }

    /**
     * Finds the opaque "load more" token for the result list.
     *
     * Continuation responses also contain chip-filter continuation commands in
     * `header.searchHeaderRenderer`. Those are *not* next-page tokens. The old
     * tree walk returned whichever token appeared first, so after the first page
     * it followed a chip token and pagination effectively stopped. Only tokens
     * owned by a continuationItemRenderer / continuationItemViewModel are valid.
     */
    private fun findContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val loadMoreContainer = node.optJSONObject("continuationItemRenderer")
                    ?: node.optJSONObject("continuationItemViewModel")
                if (loadMoreContainer != null) {
                    findAnyContinuationToken(loadMoreContainer)?.let { return it }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    findContinuationToken(node.opt(keys.next()))?.let { return it }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findContinuationToken(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    /** Returns the first continuation token anywhere inside an already-identified load-more node. */
    private fun findAnyContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }

                val keys = node.keys()
                while (keys.hasNext()) {
                    findAnyContinuationToken(node.opt(keys.next()))?.let { return it }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findAnyContinuationToken(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun parseVideo(vr: JSONObject): YouTubeSearchResult? {
        val videoId = findVideoId(vr) ?: return null

        val title = readText(vr.optJSONObject("title"))
        val ownerRuns = vr.optJSONObject("ownerText")?.optJSONArray("runs")
        val channelName = ownerRuns?.optJSONObject(0)?.optString("text").orEmpty()
        val channelId = ownerRuns?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId").orEmpty()
        val duration = readText(vr.optJSONObject("lengthText"))
        val views = readText(vr.optJSONObject("shortViewCountText")).ifBlank {
            readText(vr.optJSONObject("viewCountText"))
        }
        val published = readText(vr.optJSONObject("publishedTimeText"))
        val meta = listOf(views, published).filter { it.isNotBlank() }.joinToString(" • ")

        val isShort = duration.equals("SHORTS", ignoreCase = true) ||
            vr.optJSONObject("navigationEndpoint")?.optJSONObject("reelWatchEndpoint") != null

        val realThumbnail = extractThumbnailUrl(vr, videoId)
        return if (isShort) {
            YouTubeSearchResult.Short(
                id = videoId,
                title = title,
                viewsText = views,
                thumbnailUrl = realThumbnail.ifBlank {
                    "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                },
                channelTitle = channelName,
                channelId = channelId
            )
        } else if (title.isNotBlank()) {
            YouTubeSearchResult.Video(
                id = videoId,
                title = title,
                channelName = channelName,
                channelId = channelId,
                durationText = duration,
                metaText = meta,
                thumbnailUrl = realThumbnail
            )
        } else {
            null
        }
    }

    private fun parseChannel(cr: JSONObject): YouTubeSearchResult.Channel? {
        val channelId = cr.optString("channelId")
        if (channelId.isBlank()) return null

        val title = readText(cr.optJSONObject("title"))
        if (title.isBlank()) return null

        val subCount = readText(cr.optJSONObject("subscriberCountText"))
        val handle = readText(cr.optJSONObject("ownerText"))
        val thumbs = cr.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val rawAvatar = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
        val avatarUrl = if (rawAvatar.startsWith("//")) "https:$rawAvatar" else rawAvatar

        return YouTubeSearchResult.Channel(
            id = channelId,
            title = title,
            handle = handle,
            subscriberCountText = subCount,
            avatarUrl = avatarUrl
        )
    }

    private fun parseShortEntry(entry: JSONObject?): YouTubeSearchResult.Short? {
        if (entry == null) return null

        entry.optJSONObject("shortsLockupViewModel")?.let { lockup ->
            val videoId = findVideoId(lockup) ?: return null
            val overlay = lockup.optJSONObject("overlayMetadata")
            val realThumbnail = extractThumbnailUrl(lockup, videoId)
            return YouTubeSearchResult.Short(
                id = videoId,
                title = overlay?.optJSONObject("primaryText")?.optString("content").orEmpty(),
                viewsText = overlay?.optJSONObject("secondaryText")?.optString("content").orEmpty(),
                thumbnailUrl = realThumbnail.ifBlank {
                    "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                }
            )
        }

        val rir = entry.optJSONObject("reelItemRenderer") ?: return null
        val videoId = findVideoId(rir) ?: return null
        val ownerRuns = rir.optJSONObject("ownerText")?.optJSONArray("runs")
        val channelTitle = ownerRuns?.optJSONObject(0)?.optString("text").orEmpty()
        val channelId = ownerRuns?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId").orEmpty()
        val realThumbnail = extractThumbnailUrl(rir, videoId)
        return YouTubeSearchResult.Short(
            id = videoId,
            title = readText(rir.optJSONObject("headline")),
            viewsText = readText(rir.optJSONObject("viewCountText")),
            thumbnailUrl = realThumbnail.ifBlank {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            },
            channelTitle = channelTitle,
            channelId = channelId
        )
    }

    /**
     * Search responses expose real Short artwork in several different shapes. Prefer those
     * URLs over a synthesized hqdefault, which is often a generic/letterboxed placeholder.
     */
    private fun extractThumbnailUrl(node: JSONObject?, preferredVideoId: String = ""): String {
        node ?: return ""

        val fromThumbnail = bestThumbnailUrl(
            node.optJSONObject("thumbnail")?.optJSONArray("thumbnails"),
            preferredVideoId
        ).ifBlank { bestThumbnailUrl(node.optJSONArray("thumbnails"), preferredVideoId) }
        if (fromThumbnail.isNotBlank()) return fromThumbnail

        val fromViewModel = bestThumbnailUrl(
            node.optJSONObject("thumbnailViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources"),
            preferredVideoId
        ).ifBlank {
            bestThumbnailUrl(
                node.optJSONObject("thumbnailViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("thumbnails"),
                preferredVideoId
            )
        }
        if (fromViewModel.isNotBlank()) return fromViewModel

        val image = node.optJSONObject("image")
        val fromImage = bestThumbnailUrl(image?.optJSONArray("sources"), preferredVideoId)
            .ifBlank { bestThumbnailUrl(image?.optJSONArray("thumbnails"), preferredVideoId) }
        if (fromImage.isNotBlank()) return fromImage

        return findThumbnailUrlRecursive(node, preferredVideoId, depth = 0)
    }

    private fun bestThumbnailUrl(thumbnails: JSONArray?, preferredVideoId: String): String {
        if (thumbnails == null) return ""
        var bestUrl = ""
        var bestScore = -1
        for (i in 0 until thumbnails.length()) {
            val entry = thumbnails.optJSONObject(i) ?: continue
            val rawUrl = entry.optString("url")
            val url = when {
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("https://") || rawUrl.startsWith("http://") -> rawUrl
                else -> continue
            }
            val matchesVideo = preferredVideoId.isNotBlank() &&
                url.contains("/vi/$preferredVideoId/")
            val score = (if (matchesVideo) 1_000_000 else 0) +
                entry.optInt("width", 0) * entry.optInt("height", 0)
            if (score > bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun findThumbnailUrlRecursive(
        node: Any?,
        preferredVideoId: String,
        depth: Int
    ): String {
        if (depth > 5) return ""
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key) ?: continue
                    if (key.equals("thumbnails", ignoreCase = true) ||
                        key.equals("sources", ignoreCase = true)
                    ) {
                        (value as? JSONArray)?.let { array ->
                            val url = bestThumbnailUrl(array, preferredVideoId)
                            if (url.isNotBlank()) return url
                        }
                    }
                    val found = findThumbnailUrlRecursive(value, preferredVideoId, depth + 1)
                    if (found.isNotBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findThumbnailUrlRecursive(node.opt(i), preferredVideoId, depth + 1)
                    if (found.isNotBlank()) return found
                }
            }
        }
        return ""
    }

    private fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }
    }
}
