package io.tehred5pade.frontporch.discover

import io.tehred5pade.frontporch.ui.models.VideoItem
import io.tehred5pade.frontporch.util.YouTubeLinkParser
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as OkHttpRequest
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NewPipeRequest
import org.schabi.newpipe.extractor.downloader.Response as NewPipeResponse
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

enum class DiscoverCategory(
    val id: String,
    val label: String,
    val topicChannelUrl: String? = null,
    val fallbackQuery: String? = null
) {
    NEWS("NEWS", "News", topicChannelUrl = "https://www.youtube.com/channel/UCYfdidRxbB8Qhf0Nx7ioOYw", fallbackQuery = "news breaking headline world"),
    SPORTS("SPORTS", "Sports", topicChannelUrl = "https://www.youtube.com/channel/UCEgdi0XIXXZ-qJOFPf4JSKw", fallbackQuery = "sports highlights match game"),
    AUTOMOTIVE("AUTOMOTIVE", "Automotive", fallbackQuery = "automotive car build review supercar test drive"),
    TECHNOLOGY("TECHNOLOGY", "Technology", fallbackQuery = "technology hardware engineering review tech gadget"),
    GAMING("GAMING", "Gaming", topicChannelUrl = "https://www.youtube.com/channel/UCOpNcN46UbXVtpKMrmU4Abg", fallbackQuery = "gaming gameplay walkthrough review"),
    HEALTH("HEALTH", "Health", fallbackQuery = "health fitness workout wellness nutrition medical"),
    SCIENCE("SCIENCE", "Science", fallbackQuery = "science physics space astronomy documentary universe"),
    MUSIC("MUSIC", "Music", topicChannelUrl = "https://www.youtube.com/channel/UC-9-kyTW8ZkZNDHQJ6FgpwQ", fallbackQuery = "music song official video live performance"),
    MOVIES_SHOWS("MOVIES_SHOWS", "Movies & Shows", fallbackQuery = "movie trailer film official teaser show"),
    LIVE_STREAM("LIVE_STREAM", "Live Stream", fallbackQuery = "live stream broadcast gaming live news live")
}

class DiscoverRepository(
    private val isEnglishTitle: (String) -> Boolean = { true },
    private val client: OkHttpClient = OkHttpClient()
) {
    init {
        ensureNewPipeInitialized()
    }

    private fun ensureNewPipeInitialized() {
        if (NewPipe.getDownloader() == null) {
            synchronized(NewPipe::class.java) {
                if (NewPipe.getDownloader() == null) {
                    try {
                        NewPipe.init(SimpleNewPipeDownloader(client), Localization.DEFAULT)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    suspend fun fetchCategoryVideos(
        category: DiscoverCategory,
        limit: Int = 25
    ): List<StreamInfoItem> = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()
        val rawItems = if (category.topicChannelUrl != null) {
            val items = fetchFromTopicChannel(category.topicChannelUrl)
            if (items.isNotEmpty()) items else fetchFromVideoSearch(category.fallbackQuery.orEmpty())
        } else {
            fetchFromVideoSearch(category.fallbackQuery.orEmpty())
        }

        rawItems
            .distinctBy { it.url }
            .filter { item ->
                // Exclude Shorts (keep standard long-form videos > 65s or live streams)
                val isLongFormOrLive = !item.isShortFormContent && (item.duration > 65 || item.duration == -1L)
                isLongFormOrLive && isEnglishTitle(item.name.orEmpty())
            }
            .take(limit)
    }

    suspend fun fetchCategoryVideoItems(
        category: DiscoverCategory,
        limit: Int = 25
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        fetchCategoryVideos(category, limit).map { it.toVideoItem() }
    }

    private fun fetchFromTopicChannel(channelUrl: String): List<StreamInfoItem> {
        return try {
            val service = ServiceList.YouTube
            val info = ChannelInfo.getInfo(service, channelUrl)
            info.tabs.flatMap { tab ->
                try {
                    ChannelTabInfo.getInfo(service, tab).relatedItems.filterIsInstance<StreamInfoItem>()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    emptyList()
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    private fun fetchFromVideoSearch(query: String): List<StreamInfoItem> {
        if (query.isBlank()) return emptyList()
        return try {
            val youtube = ServiceList.YouTube
            val handler = youtube.searchQHFactory.fromQuery(
                query,
                listOf("videos"), // Restricts search strictly to video streams
                ""
            )
            val searchInfo = SearchInfo.getInfo(youtube, handler)
            searchInfo.relatedItems.filterIsInstance<StreamInfoItem>()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    private fun StreamInfoItem.toVideoItem(): VideoItem {
        val videoId = YouTubeLinkParser.parse(url)?.videoId ?: url.substringAfter("v=").take(11)
        val formattedDuration = if (duration > 0) {
            val min = duration / 60
            val sec = duration % 60
            if (min >= 60) {
                val hr = min / 60
                val m = min % 60
                String.format(Locale.ROOT, "%d:%02d:%02d", hr, m, sec)
            } else {
                String.format(Locale.ROOT, "%d:%02d", min, sec)
            }
        } else {
            "LIVE"
        }
        val viewStr = if (viewCount >= 0) {
            when {
                viewCount >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM views", viewCount / 1_000_000.0)
                viewCount >= 1_000 -> String.format(Locale.ROOT, "%.1fK views", viewCount / 1_000.0)
                else -> "$viewCount views"
            }
        } else ""

        val thumb = thumbnails.firstOrNull()?.url.orEmpty().ifBlank {
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        }

        return VideoItem(
            id = videoId,
            title = name.orEmpty(),
            channelTitle = uploaderName.orEmpty(),
            channelId = uploaderUrl.orEmpty().substringAfter("/channel/").substringAfter("/@"),
            thumbnailUrl = thumb,
            viewCountText = viewStr,
            publishedText = textualUploadDate.orEmpty(),
            durationText = formattedDuration
        )
    }

    private class SimpleNewPipeDownloader(
        private val client: OkHttpClient
    ) : Downloader() {
        override fun execute(request: NewPipeRequest): NewPipeResponse {
            val method = request.httpMethod().uppercase()
            val data = request.dataToSend()
            val requestBody = if (data != null && data.isNotEmpty() && method != "GET" && method != "HEAD") {
                val contentType = request.headers()["Content-Type"]?.firstOrNull() ?: "application/json"
                data.toRequestBody(contentType.toMediaType())
            } else {
                null
            }

            val builder = OkHttpRequest.Builder()
                .url(request.url())
                .method(method, requestBody)

            request.headers().forEach { (name, values) ->
                if (name.equals("Content-Length", ignoreCase = true)) return@forEach
                if (name.equals("Content-Type", ignoreCase = true) && requestBody != null) return@forEach
                values.forEach { builder.addHeader(name, it) }
            }

            client.newCall(builder.build()).execute().use { resp ->
                return NewPipeResponse(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    resp.body?.string().orEmpty(),
                    resp.request.url.toString()
                )
            }
        }
    }
}
