package io.tehred5pade.frontporch.data.podcast

import android.content.Context
import io.tehred5pade.frontporch.data.db.PodcastDao
import io.tehred5pade.frontporch.data.db.PodcastEpisodeEntity
import io.tehred5pade.frontporch.data.db.PodcastSubscriptionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Apple Podcasts data source. Search and metadata come from Apple's public iTunes Search API;
 * episode lists come from the RSS feed URL that API returns. No Apple developer key is needed.
 */
class ApplePodcastRepository(
    private val okHttpClient: OkHttpClient,
    private val podcastDao: PodcastDao
) {
    private val mediaTypeCache = ConcurrentHashMap<String, PodcastMediaType>()

    /**
     * Fired after a subscription refresh finds episodes that were not previously stored.
     * The host (MainActivity) uses this to auto-download new episodes when the user opted in.
     */
    @Volatile
    var onNewEpisodesDiscovered: ((List<PodcastEpisodeEntity>) -> Unit)? = null

    suspend fun searchPodcasts(
        query: String,
        filter: PodcastMediaFilter = PodcastMediaFilter.ALL,
        limit: Int = 25
    ): Result<List<PodcastSearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val results = searchApple(query, limit)
            if (filter == PodcastMediaFilter.ALL) return@runCatching results

            // Classify a bounded number of results so an audio/video filter stays responsive.
            coroutineScope {
                results.take(15).map { podcast ->
                    async {
                        val type = mediaTypeFor(podcast)
                        podcast.copy(mediaType = type)
                    }
                }.awaitAll()
            }.filter { filter.matches(it.mediaType) }
        }
    }

    suspend fun subscribe(podcast: PodcastSearchResult): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val now = System.currentTimeMillis()
            var refreshedAt = 0L
            var mediaType = podcast.mediaType
            val feed = runCatching { fetchFeed(podcast.id, podcast.title, podcast.feedUrl, podcast.artworkUrl) }
                .getOrNull()
            if (feed != null) {
                storeEpisodes(podcast.id, feed)
                refreshedAt = now
                mediaType = podcastMediaType(feed)
                mediaTypeCache[podcast.id] = mediaType
            }
            podcastDao.upsertSubscription(
                PodcastSubscriptionEntity(
                    podcastId = podcast.id,
                    title = podcast.title,
                    author = podcast.author,
                    artworkUrl = podcast.artworkUrl,
                    feedUrl = podcast.feedUrl,
                    description = podcast.description,
                    mediaType = mediaType.name,
                    subscribedAt = now,
                    lastRefreshedAt = refreshedAt
                )
            )
        }
    }

    suspend fun unsubscribe(podcastId: String) = withContext(Dispatchers.IO) {
        podcastDao.deleteEpisodesForPodcast(podcastId)
        podcastDao.deleteSubscription(podcastId)
        mediaTypeCache.remove(podcastId)
    }

    suspend fun deleteEpisode(episodeId: String) {
        deleteEpisodeDownload(episodeId)
        podcastDao.deleteEpisodeById(episodeId)
    }

    suspend fun deleteEpisodeDownload(episodeId: String) = withContext(Dispatchers.IO) {
        val episode = podcastDao.getEpisodeById(episodeId)
        episode?.localVideoPath?.let { path ->
            val clean = if (path.startsWith("file://")) path.substringAfter("file://") else path
            runCatching { File(clean).delete() }
        }
        podcastDao.updateEpisodeLocalPath(episodeId, null)
    }

    /** Refreshes every subscription from its RSS feed. Returns the number of successful feeds. */
    suspend fun refreshSubscriptions(): Int = withContext(Dispatchers.IO) {
        var refreshed = 0
        val freshEpisodes = mutableListOf<PodcastEpisodeEntity>()
        podcastDao.getSubscriptionsOnce().forEach { subscription ->
            val result = runCatching {
                fetchFeed(
                    podcastId = subscription.podcastId,
                    podcastTitle = subscription.title,
                    feedUrl = subscription.feedUrl,
                    artworkUrl = subscription.artworkUrl
                )
            }.getOrNull()
            if (result != null) {
                val knownEpisodeIds = podcastDao.getEpisodesOnce(subscription.podcastId).map { it.episodeId }.toSet()
                storeEpisodes(subscription.podcastId, result)
                val type = podcastMediaType(result)
                podcastDao.markRefreshed(subscription.podcastId, System.currentTimeMillis(), type.name)
                mediaTypeCache[subscription.podcastId] = type
                freshEpisodes.addAll(
                    podcastDao.getEpisodesOnce(subscription.podcastId)
                        .filter { it.episodeId !in knownEpisodeIds }
                )
                refreshed++
            }
        }
        if (freshEpisodes.isNotEmpty()) {
            onNewEpisodesDiscovered?.invoke(freshEpisodes.distinctBy { it.episodeId })
        }
        refreshed
    }

    suspend fun refreshSubscription(podcastId: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val subscription = podcastDao.getSubscriptionsOnce().first { it.podcastId == podcastId }
            val episodes = fetchFeed(
                podcastId = subscription.podcastId,
                podcastTitle = subscription.title,
                feedUrl = subscription.feedUrl,
                artworkUrl = subscription.artworkUrl
            )
            storeEpisodes(podcastId, episodes)
            val type = podcastMediaType(episodes)
            podcastDao.markRefreshed(podcastId, System.currentTimeMillis(), type.name)
            mediaTypeCache[podcastId] = type
            episodes.size
        }
    }

    private suspend fun storeEpisodes(podcastId: String, episodes: List<PodcastEpisode>) {
        val existingLocalPaths = podcastDao.getEpisodesOnce(podcastId)
            .associate { it.episodeId to it.localVideoPath }
        if (episodes.isEmpty()) return
        podcastDao.upsertEpisodes(episodes.map { episode ->
            PodcastEpisodeEntity(
                episodeId = episode.id,
                podcastId = podcastId,
                podcastTitle = episode.podcastTitle,
                title = episode.title,
                description = episode.description,
                publishedAt = episode.publishedAt,
                durationMs = episode.durationMs,
                mediaUrl = episode.mediaUrl,
                mimeType = episode.mimeType,
                artworkUrl = episode.artworkUrl,
                localVideoPath = existingLocalPaths[episode.id]
            )
        })
    }

    private suspend fun mediaTypeFor(podcast: PodcastSearchResult): PodcastMediaType {
        mediaTypeCache[podcast.id]?.let { return it }
        if (podcast.feedUrl.isBlank()) return podcast.mediaType
        val type = runCatching {
            podcastMediaType(
                fetchFeed(podcast.id, podcast.title, podcast.feedUrl, podcast.artworkUrl)
            )
        }.getOrDefault(PodcastMediaType.UNKNOWN)
        mediaTypeCache[podcast.id] = type
        return type
    }

    private suspend fun searchApple(query: String, limit: Int): List<PodcastSearchResult> {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("itunes.apple.com")
            .addPathSegment("search")
            .addQueryParameter("term", query)
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("country", "us")
            .addQueryParameter("limit", limit.coerceIn(1, 200).toString())
            .build()
        val body = get(url.toString()) ?: return emptyList()
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
            ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            results.optJSONObject(index)?.let(::parseSearchResult)
        }
    }

    private suspend fun fetchFeed(
        podcastId: String,
        podcastTitle: String,
        feedUrl: String,
        artworkUrl: String
    ): List<PodcastEpisode> {
        if (feedUrl.isBlank()) return emptyList()
        val body = get(feedUrl) ?: return emptyList()
        return parseRssFeed(body, podcastId, podcastTitle, artworkUrl)
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "FrontPorch/1.0 (Apple Podcasts client)")
                .header("Accept", "application/json, application/xml, text/xml, */*")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()
    }

    companion object {
        fun podcastFileName(episodeId: String): String {
            val safeId = episodeId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            return "podcast_${safeId}.mp3"
        }

        suspend fun downloadEpisodeMedia(
            okHttpClient: OkHttpClient,
            context: Context,
            episodeId: String,
            mediaUrl: String,
            onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
        ): Boolean = withContext(Dispatchers.IO) {
            runCatching {
                val cleanUrl = mediaUrl.trim().replace(" ", "%20")
                val request = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", "FrontPorch/1.0 (Apple Podcasts client)")
                    .header("Accept", "audio/*, video/*, */*")
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        android.util.Log.e("PodcastDownload", "HTTP ${response.code} downloading $cleanUrl")
                        return@use false
                    }
                    val body = response.body ?: return@use false
                    val totalBytes = body.contentLength().let { if (it > 0L) it else 50_000_000L }
                    val file = File(context.filesDir, podcastFileName(episodeId))
                    file.outputStream().use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(8192)
                            var bytesRead = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                bytesRead += read
                                onProgress(bytesRead, totalBytes)
                            }
                        }
                    }
                    true
                }
            }.getOrElse { e ->
                android.util.Log.e("PodcastDownload", "Failed to download $episodeId from $mediaUrl", e)
                false
            }
        }

        internal fun parseSearchResult(json: JSONObject): PodcastSearchResult? {
            val id = json.optString("collectionId").ifBlank { json.optString("trackId") }.trim()
            if (id.isBlank()) return null
            val artwork = json.optString("artworkUrl100")
                .ifBlank { json.optString("artworkUrl600") }
                .replace("100x100bb", "600x600bb")
            return PodcastSearchResult(
                id = id,
                title = json.optString("collectionName").ifBlank { json.optString("trackName") }.trim(),
                author = json.optString("artistName").trim(),
                artworkUrl = artwork,
                feedUrl = json.optString("feedUrl").trim(),
                description = cleanDescription(json.optString("description")),
                genre = json.optJSONArray("genres")?.optString(0).orEmpty()
            )
        }

        internal fun podcastMediaType(episodes: List<PodcastEpisode>): PodcastMediaType {
            val hasAudio = episodes.any { it.mediaType == PodcastMediaType.AUDIO }
            val hasVideo = episodes.any { it.mediaType == PodcastMediaType.VIDEO }
            return when {
                hasAudio && hasVideo -> PodcastMediaType.MIXED
                hasVideo -> PodcastMediaType.VIDEO
                hasAudio -> PodcastMediaType.AUDIO
                else -> PodcastMediaType.UNKNOWN
            }
        }

        fun cleanMediaUrl(raw: String): String {
            if (raw.isBlank()) return ""
            return raw.trim()
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace(" ", "%20")
        }

        private fun getXmlAttribute(parser: XmlPullParser, name: String): String {
            for (i in 0 until parser.attributeCount) {
                if (parser.getAttributeName(i).equals(name, ignoreCase = true)) {
                    return parser.getAttributeValue(i).orEmpty()
                }
            }
            return parser.getAttributeValue(null, name).orEmpty()
                .ifBlank { parser.getAttributeValue("", name).orEmpty() }
        }

        /** Parses the RSS enclosures Apple Podcasts exposes for a show. */
        internal fun parseRssFeed(
            xml: String,
            podcastId: String,
            podcastTitle: String,
            artworkUrl: String
        ): List<PodcastEpisode> {
            if (xml.isBlank()) return emptyList()
            val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
            parser.setInput(StringReader(xml))

            val episodes = ArrayList<PodcastEpisode>()
            var title = ""
            var description = ""
            var pubDate = ""
            var duration = ""
            var guid = ""
            var mediaUrl = ""
            var mimeType = ""
            var itemArtwork = ""
            var activeTag: String? = null
            val text = StringBuilder()

            fun localName(): String = parser.name.substringAfterLast(':')

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (localName()) {
                            "item" -> {
                                title = ""
                                description = ""
                                pubDate = ""
                                duration = ""
                                guid = ""
                                mediaUrl = ""
                                mimeType = ""
                                itemArtwork = ""
                            }
                            "title", "description", "pubDate", "duration", "guid" -> {
                                activeTag = localName()
                                text.setLength(0)
                            }
                            "enclosure", "content" -> {
                                val url = cleanMediaUrl(getXmlAttribute(parser, "url"))
                                if (url.isNotBlank()) {
                                    mediaUrl = url
                                    mimeType = getXmlAttribute(parser, "type")
                                }
                            }
                            "image", "thumbnail" -> {
                                val href = cleanMediaUrl(getXmlAttribute(parser, "href").ifBlank { getXmlAttribute(parser, "url") })
                                if (href.isNotBlank()) {
                                    itemArtwork = href
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (activeTag != null) text.append(parser.text)
                    }
                    XmlPullParser.END_TAG -> {
                        when (localName()) {
                            "title" -> if (activeTag == "title") title = text.toString().trim()
                            "description" -> if (activeTag == "description") description = cleanDescription(text.toString())
                            "pubDate" -> if (activeTag == "pubDate") pubDate = text.toString().trim()
                            "duration" -> if (activeTag == "duration") duration = text.toString().trim()
                            "guid" -> if (activeTag == "guid") guid = text.toString().trim()
                            "item" -> {
                                var resolvedUrl = cleanMediaUrl(mediaUrl)
                                if (resolvedUrl.isBlank() && (guid.startsWith("http://", ignoreCase = true) || guid.startsWith("https://", ignoreCase = true))) {
                                    resolvedUrl = cleanMediaUrl(guid)
                                }
                                if (resolvedUrl.isNotBlank()) {
                                    val resolvedMime = mimeType.ifBlank { guessMimeType(resolvedUrl) }
                                    episodes.add(
                                        PodcastEpisode(
                                            id = "$podcastId::${guid.ifBlank { resolvedUrl }}",
                                            podcastId = podcastId,
                                            podcastTitle = podcastTitle,
                                            title = title.ifBlank { "Untitled episode" },
                                            description = description,
                                            publishedAt = parsePubDate(pubDate),
                                            durationMs = parseDurationMs(duration),
                                            mediaUrl = resolvedUrl,
                                            mimeType = resolvedMime,
                                            artworkUrl = itemArtwork.ifBlank { artworkUrl }
                                        )
                                    )
                                }
                            }
                        }
                        activeTag = null
                    }
                }
                event = parser.next()
            }
            return episodes
        }

        internal fun parseDurationMs(raw: String): Long {
            val parts = raw.trim().split(":")
            val values = parts.map { it.toDoubleOrNull() ?: return 0L }
            return when (values.size) {
                1 -> (values[0] * 1000).toLong()
                2 -> ((values[0] * 60) + values[1]).toLong() * 1000
                3 -> (((values[0] * 3600) + (values[1] * 60) + values[2]) * 1000).toLong()
                else -> 0L
            }
        }

        private fun guessMimeType(url: String): String = when {
            url.contains(".m4v", ignoreCase = true) || url.contains(".mp4", ignoreCase = true) ||
                url.contains(".mov", ignoreCase = true) || url.contains(".webm", ignoreCase = true) -> "video/mp4"
            url.contains(".m4a", ignoreCase = true) || url.contains(".mp3", ignoreCase = true) ||
                url.contains(".aac", ignoreCase = true) || url.contains(".wav", ignoreCase = true) -> "audio/mpeg"
            else -> ""
        }

        private fun parsePubDate(raw: String): Long {
            if (raw.isBlank()) return 0L
            runCatching {
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse(raw)?.time
            }.getOrNull()?.let { return it }
            return runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
        }

        private fun cleanDescription(raw: String): String =
            raw.replace(Regex("<[^>]*>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(800)
    }
}
