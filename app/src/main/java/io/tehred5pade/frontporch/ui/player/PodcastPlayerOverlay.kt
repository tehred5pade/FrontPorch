package io.tehred5pade.frontporch.ui.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.LoadControl
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.lyrics.LrcLibLyricsClient
import io.tehred5pade.frontporch.data.lyrics.SyncedLyricLine
import io.tehred5pade.frontporch.data.lyrics.SyncedLyrics
import io.tehred5pade.frontporch.data.lyrics.SyncedLyricsParser
import io.tehred5pade.frontporch.data.prefs.MusicQuality
import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import io.tehred5pade.frontporch.player.ResolveResult
import io.tehred5pade.frontporch.player.ResolvedPlaybackSource
import io.tehred5pade.frontporch.player.StreamAutoResolver
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.ui.components.ThemedProgressBar
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import io.tehred5pade.frontporch.util.repairDownloadedMediaFile
import io.tehred5pade.frontporch.util.resolveDownloadedMediaUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.Inet6Address
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

val sharedMusicHttpClient = OkHttpClient.Builder()
    .connectionPool(ConnectionPool(8, 3, TimeUnit.MINUTES))
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .dns(object : Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            return Dns.SYSTEM.lookup(hostname).sortedBy { it is Inet6Address }
        }
    })
    .build()

@get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
val musicLoadControl: DefaultLoadControl
    get() = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            // Effectively "buffer the whole track": the loader keeps going until
            // EOF, which for a normal song (a few minutes) means the entire song
            // is buffered while it plays. The 30-minute cap only kicks in for
            // very long tracks/podcast episodes, which then stay 30 minutes ahead.
            // bufferForPlayback stays at 500ms, so playback still starts fast and
            // doesn't wait for the whole buffer before sounding.
            /* minBufferMs = */ 1_800_000,
            /* maxBufferMs = */ 1_800_000,
            /* bufferForPlaybackMs = */ 500,               // Start playback after 0.5s buffer (faster start)
            /* bufferForPlaybackAfterRebufferMs = */ 1_000
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

/** How much of the next track the preload player buffers while the current one plays. */
const val NEXT_TRACK_PRELOAD_MS = 30_000L

@get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
val preloadLoadControl: DefaultLoadControl
    get() = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ NEXT_TRACK_PRELOAD_MS.toInt(),
            /* maxBufferMs = */ NEXT_TRACK_PRELOAD_MS.toInt(),
            /* bufferForPlaybackMs = */ 500,
            /* bufferForPlaybackAfterRebufferMs = */ 1_000
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

/**
 * Process-wide disk cache for streamed music audio. The main player and the
 * next-track preload player share it, so the ~30s the preload player buffers of
 * the next song are still there (keyed by the resolved googlevideo URL) when
 * that song becomes current — it starts instantly and keeps playing from cache
 * through the preloaded section while the rest streams. Only the phone player
 * path uses it; the car service's resolving factory is left uncached.
 */
@OptIn(androidx.media3.common.util.UnstableApi::class)
private object MusicStreamCache {
    @Volatile
    private var instance: SimpleCache? = null

    fun get(context: android.content.Context): SimpleCache {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: SimpleCache(
                java.io.File(context.applicationContext.cacheDir, "music_stream_cache"),
                LeastRecentlyUsedCacheEvictor(200L * 1024 * 1024),
                StandaloneDatabaseProvider(context.applicationContext)
            ).also { instance = it }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun createCachedHttpDataSourceFactory(
    context: android.content.Context,
    okHttpClient: OkHttpClient,
    userAgent: String
): DataSource.Factory {
    val cache = MusicStreamCache.get(context)
    return CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(createSmartHttpDataSourceFactory(okHttpClient, userAgent))
        .setCacheWriteDataSinkFactory(
            CacheDataSink.Factory().setCache(cache).setFragmentSize(256L * 1024)
        )
        // A corrupt/stale cache entry must never break playback: fall back upstream.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
}

data class YtmAudioResult(
    val url: String,
    val mimeType: String,
    val userAgent: String
)

/**
 * One Innertube player attempt for music audio: POSTs [payload] with [userAgent]
 * (plus optional visitor/cookie session headers) and picks the best audio
 * adaptiveFormat for the language/quality preferences. Returns null when the
 * client answers LOGIN_REQUIRED / bot-gated or carries no plain audio URL --
 * ciphered-only responses have no usable `url` and are skipped by the parser.
 */
private fun queryMusicAudioClient(
    okHttpClient: OkHttpClient,
    videoId: String,
    userAgent: String,
    payload: String,
    preferredAudioLanguage: String,
    musicQuality: MusicQuality,
    visitorData: String? = null,
    cookieHeader: String? = null
): YtmAudioResult? = runCatching {
    val request = Request.Builder()
        .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
        .header("User-Agent", userAgent)
        .header("Content-Type", "application/json")
        .apply {
            if (!visitorData.isNullOrBlank()) header("X-Goog-Visitor-Id", visitorData)
            if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
        }
        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()

    okHttpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) return@use null
        val json = JSONObject(response.body?.string().orEmpty())
        val formats = json.optJSONObject("streamingData")
            ?.optJSONArray("adaptiveFormats") ?: return@use null

        data class Candidate(val url: String, val mime: String, val bitrate: Int, val score: Int)

        val candidates = mutableListOf<Candidate>()
        for (i in 0 until formats.length()) {
            val item = formats.optJSONObject(i) ?: continue
            val mimeType = item.optString("mimeType")
            val url = item.optString("url")
            val bitrate = item.optInt("bitrate", 0)
            if (!mimeType.startsWith("audio/") || url.isBlank()) continue
            val audioTrack = item.optJSONObject("audioTrack")
            val score = AudioLanguageMatcher.score(
                preferred = preferredAudioLanguage,
                trackId = audioTrack?.optString("id"),
                trackName = audioTrack?.optString("displayName"),
                locale = null,
                isOriginalType = audioTrack == null || audioTrack.optBoolean("audioIsDefault", false),
                isDefault = audioTrack == null || audioTrack.optBoolean("audioIsDefault", false)
            )
            candidates += Candidate(
                url = url,
                mime = if (mimeType.contains("webm")) MimeTypes.AUDIO_WEBM else MimeTypes.AUDIO_MP4,
                bitrate = bitrate,
                score = score
            )
        }

        val bestScore = candidates.maxOfOrNull { it.score } ?: return@use null
        val best = selectMusicQualityCandidate(
            candidates = candidates.filter { it.score == bestScore },
            quality = musicQuality,
            bitrate = { it.bitrate }
        ) ?: return@use null
        YtmAudioResult(best.url, best.mime, userAgent)
    }
}.getOrNull()

private fun musicPlayerPayload(
    videoId: String,
    hl: String,
    clientName: String,
    clientVersion: String,
    clientFieldsJson: String,
    visitorData: String? = null
): String {
    val visitorField = if (!visitorData.isNullOrBlank()) """"visitorData":"$visitorData",""" else ""
    val fields = if (clientFieldsJson.isNotBlank()) "$clientFieldsJson," else ""
    return """
        {
          "context": {
            "client": {
              $visitorField
              $fields
              "clientName": "$clientName",
              "clientVersion": "$clientVersion",
              "hl": "$hl",
              "gl": "US"
            }
          },
          "videoId": "$videoId",
          "contentCheckOk": true,
          "racyCheckOk": true
        }
    """.trimIndent()
}

suspend fun fetchAndroidStepAudioUrl(
    okHttpClient: OkHttpClient,
    videoId: String,
    preferredAudioLanguage: String = "auto",
    musicQuality: MusicQuality = MusicQuality.HIGH,
    context: android.content.Context? = null
): YtmAudioResult? = withContext(Dispatchers.IO) {
    val hl = if (preferredAudioLanguage.isNotBlank() &&
        !preferredAudioLanguage.equals("auto", ignoreCase = true)
    ) preferredAudioLanguage.lowercase() else "en"
    val resilient = io.tehred5pade.frontporch.extractor.ResilientStreamResolver(okHttpClient, context)
    val androidVersion = resilient.androidClientVersion
    val androidUa = "com.google.android.youtube/$androidVersion (Linux; U; Android 11) gzip"
    queryMusicAudioClient(
        okHttpClient = okHttpClient,
        videoId = videoId,
        userAgent = androidUa,
        payload = musicPlayerPayload(
            videoId = videoId,
            hl = hl,
            clientName = "ANDROID",
            clientVersion = androidVersion,
            clientFieldsJson = """"androidSdkVersion":30,"osName":"Android","osVersion":"11""""
        ),
        preferredAudioLanguage = preferredAudioLanguage,
        musicQuality = musicQuality
    )
}

suspend fun fetchFastYtmAudioUrl(
    okHttpClient: OkHttpClient,
    videoId: String,
    preferredAudioLanguage: String = "auto",
    musicQuality: MusicQuality = MusicQuality.HIGH,
    context: android.content.Context? = null
): YtmAudioResult? = withContext(Dispatchers.IO) {
    val hl = if (preferredAudioLanguage.isNotBlank() &&
        !preferredAudioLanguage.equals("auto", ignoreCase = true)
    ) preferredAudioLanguage.lowercase() else "en"

    // Client versions come from ResilientStreamResolver so the yt-dlp auto-patch
    // (which scrapes fresh versions after a total failure) applies here too.
    val resilient = io.tehred5pade.frontporch.extractor.ResilientStreamResolver(okHttpClient, context)

    // 1) Plain ANDROID client, no visitorData. The old ANDROID_MUSIC primary
    //    (7.29.52) now answers LOGIN_REQUIRED ("Please sign in") for every video,
    //    while a bare ANDROID player request still returns plain audio URLs.
    val androidVersion = resilient.androidClientVersion
    val androidUa = "com.google.android.youtube/$androidVersion (Linux; U; Android 11) gzip"
    queryMusicAudioClient(
        okHttpClient = okHttpClient,
        videoId = videoId,
        userAgent = androidUa,
        payload = musicPlayerPayload(
            videoId = videoId,
            hl = hl,
            clientName = "ANDROID",
            clientVersion = androidVersion,
            clientFieldsJson = """"androidSdkVersion":30,"osName":"Android","osVersion":"11""""
        ),
        preferredAudioLanguage = preferredAudioLanguage,
        musicQuality = musicQuality
    )?.let { return@withContext it }

    // 2) Browser-session clients: the same sw.js_data visitor+cookie session the
    //    Shorts resolver uses (a bare visitor_id token alone gets bot-gated).
    //    Short, hard deadlines like Shorts so a dead session endpoint cannot
    //    stall track startup.
    val sessionClient = okHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .build()
    val (sessionVisitor, sessionCookie) =
        io.tehred5pade.frontporch.fetchPlayerSession(sessionClient)
    if (!sessionVisitor.isNullOrBlank()) {
        val vrVersion = resilient.vrClientVersion
        val iosVersion = resilient.iosClientVersion
        val sessionAttempts = listOf(
            Pair(
                "com.google.android.youtube/$androidVersion (Linux; U; Android 14; en_US; Pixel 8 Build/UQ1A.240205.004; gzip)",
                musicPlayerPayload(
                    videoId, hl, "ANDROID", androidVersion,
                    """"androidSdkVersion":35""", sessionVisitor
                )
            ),
            Pair(
                "com.google.android.apps.youtube.vr.oculus/$vrVersion (Linux; U; Android 12L; Quest 3 Build/SQ3A.220605.009.A1) gzip",
                musicPlayerPayload(
                    videoId, hl, "ANDROID_VR", vrVersion,
                    """"deviceMake":"Oculus","deviceModel":"Quest 3","osName":"Android","osVersion":"12L"""",
                    sessionVisitor
                )
            ),
            Pair(
                "com.google.ios.youtube/$iosVersion (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                musicPlayerPayload(
                    videoId, hl, "IOS", iosVersion,
                    """"deviceMake":"Apple","deviceModel":"iPhone16,2","osName":"iPhone","osVersion":"18.3.2.22D82"""",
                    sessionVisitor
                )
            )
        )
        for ((ua, payload) in sessionAttempts) {
            queryMusicAudioClient(
                okHttpClient = okHttpClient,
                videoId = videoId,
                userAgent = ua,
                payload = payload,
                preferredAudioLanguage = preferredAudioLanguage,
                musicQuality = musicQuality,
                visitorData = sessionVisitor,
                cookieHeader = sessionCookie
            )?.let { return@withContext it }
        }
    }

    // 3) Legacy ANDROID_MUSIC. Kept last among the direct clients: it is
    //    LOGIN_REQUIRED in current testing, but harmless if some region/IP
    //    still accepts it.
    val ytmUa = "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip"
    queryMusicAudioClient(
        okHttpClient = okHttpClient,
        videoId = videoId,
        userAgent = ytmUa,
        payload = musicPlayerPayload(
            videoId = videoId,
            hl = hl,
            clientName = "ANDROID_MUSIC",
            clientVersion = "7.29.52",
            clientFieldsJson = """"androidSdkVersion":34"""
        ),
        preferredAudioLanguage = preferredAudioLanguage,
        musicQuality = musicQuality
    )?.let { return@withContext it }

    // 4) 5-Tier Resilient Auto-Fallback Resolver with Self-Healing Auto-Patch
    val resilientStreams = resilient.resolveWithAutoPatch(videoId, audioOnly = true)

    val audioUrl = resilientStreams?.audioUrl
    if (!audioUrl.isNullOrBlank()) {
        val mime = if (audioUrl.contains("webm")) MimeTypes.AUDIO_WEBM else MimeTypes.AUDIO_MP4
        return@withContext YtmAudioResult(audioUrl, mime, resilientStreams.userAgent)
    }

    // 5) Same public safety net the video player uses (Invidious/Piped race,
    //    NewPipe already covered by the resilient tiers above). Bounded by
    //    StreamAutoResolver's own 15s deadline.
    val fallback = io.tehred5pade.frontporch.player.StreamAutoResolver(context, okHttpClient)
        .resolve(videoId, startTier = 3, preferredAudioLanguage = preferredAudioLanguage)
    if (fallback is io.tehred5pade.frontporch.player.ResolveResult.Success) {
        return@withContext when (val source = fallback.source) {
            is io.tehred5pade.frontporch.player.ResolvedPlaybackSource.AdaptivePair -> {
                val mime = if (source.audioUrl.contains("webm", ignoreCase = true) ||
                    source.audioUrl.contains("mime=audio%2Fwebm", ignoreCase = true)
                ) MimeTypes.AUDIO_WEBM else MimeTypes.AUDIO_MP4
                YtmAudioResult(source.audioUrl, mime, "Mozilla/5.0")
            }
            is io.tehred5pade.frontporch.player.ResolvedPlaybackSource.SingleStream -> {
                if (source.isHls) {
                    val mime = if (source.url.contains("m3u8", ignoreCase = true)) {
                        MimeTypes.APPLICATION_M3U8
                    } else if (source.url.contains("webm", ignoreCase = true)) {
                        MimeTypes.AUDIO_WEBM
                    } else {
                        MimeTypes.AUDIO_MP4
                    }
                    YtmAudioResult(source.url, mime, "Mozilla/5.0")
                } else {
                    // Muxed progressive video: this resolver is audio-only by
                    // contract; never hand back a full video stream.
                    null
                }
            }
        }
    }

    null
}

private data class RacedAudioSource(val url: String, val mimeType: String, val userAgent: String)

/**
 * Resolves a playable music audio stream with a single sequential extraction
 * chain (the previous race fired two full extractions per track, multiplying
 * player-endpoint hits and making throttling/403s far more likely):
 * 1) one plain ANDROID player request — fast, audio-only, UA known;
 * 2) NewPipe extraction (plain URLs playable with any UA), time-bounded;
 * 3) the full [fetchFastYtmAudioUrl] chain (session clients, resilient tiers).
 * A blank [RacedAudioSource.userAgent] marks a plain NewPipe URL.
 */
private suspend fun resolveMusicAudioSourceRaced(
    scope: CoroutineScope,
    okHttpClient: OkHttpClient,
    videoId: String,
    preferredAudioLanguage: String,
    musicQuality: MusicQuality,
    context: android.content.Context?
): RacedAudioSource? {
    fetchAndroidStepAudioUrl(okHttpClient, videoId, preferredAudioLanguage, musicQuality, context)
        ?.let { return RacedAudioSource(it.url, it.mimeType, it.userAgent) }
    withTimeoutOrNull(15_000L) {
        resolveYtmAudioStream(videoId, preferredAudioLanguage, musicQuality)
    }?.let { stream ->
        val mime = if (stream.format == org.schabi.newpipe.extractor.MediaFormat.M4A) {
            MimeTypes.AUDIO_MP4
        } else {
            MimeTypes.AUDIO_WEBM
        }
        return RacedAudioSource(stream.content, mime, "")
    }
    return fetchFastYtmAudioUrl(okHttpClient, videoId, preferredAudioLanguage, musicQuality, context)
        ?.let { RacedAudioSource(it.url, it.mimeType, it.userAgent) }
}

/**
 * Picks the best candidate for a quality tier after the caller has narrowed the list to its
 * preferred audio language. The tiers are caps: if nothing fits under the cap we fall back to
 * the lowest stream for Data Saver / Normal and the highest for High.
 */
internal fun <T> selectMusicQualityCandidate(
    candidates: List<T>,
    quality: MusicQuality,
    bitrate: (T) -> Int
): T? {
    if (candidates.isEmpty()) return null
    val cap = when (quality) {
        MusicQuality.DATA_SAVER -> 64_000
        MusicQuality.NORMAL -> 160_000
        MusicQuality.HIGH -> Int.MAX_VALUE
    }
    val underCap = candidates.filter { bitrate(it).let { value -> value in 1..cap } }
    if (underCap.isNotEmpty()) return underCap.maxByOrNull(bitrate)
    val known = candidates.filter { bitrate(it) > 0 }
    val pool = known.ifEmpty { candidates }
    return if (quality == MusicQuality.HIGH) pool.maxByOrNull(bitrate) else pool.minByOrNull(bitrate)
}

suspend fun resolveYtmAudioStream(
    videoId: String,
    preferredAudioLanguage: String = "auto",
    musicQuality: MusicQuality = MusicQuality.HIGH
): AudioStream? = withContext(Dispatchers.IO) {
    runCatching {
        val watchUrl = "https://music.youtube.com/watch?v=$videoId"
        val streamInfo = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)

        fun score(stream: AudioStream): Int = AudioLanguageMatcher.score(
            preferred = preferredAudioLanguage,
            trackId = stream.audioTrackId,
            trackName = stream.audioTrackName,
            locale = stream.audioLocale,
            isOriginalType = stream.audioTrackType == AudioTrackType.ORIGINAL
        )

        val candidates = streamInfo.audioStreams.filter { !it.content.isNullOrBlank() }
        val bestScore = candidates.maxOfOrNull { score(it) } ?: return@runCatching null
        selectMusicQualityCandidate(
            candidates = candidates.filter { score(it) == bestScore },
            quality = musicQuality,
            bitrate = { it.averageBitrate }
        )
    }.getOrNull()
}

private const val GOOGLEVIDEO_RANGE_WINDOW_BYTES = 16_777_216L

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun createSmartHttpDataSourceFactory(
    okHttpClient: OkHttpClient,
    userAgent: String
): DataSource.Factory {
    // googlevideo media requests minted under a player session are rejected
    // (HTTP 403) unless they carry that session's visitor id / cookie — the
    // same headers the video player and the downloader send. Read the cached
    // session lazily per request (interceptor runs on OkHttp threads, after
    // stream resolution has warmed the cache) instead of at factory build time.
    val sessionClient = okHttpClient.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request()
            val host = request.url.host.lowercase(Locale.US)
            if (host.contains("googlevideo.com")) {
                val (visitor, cookie) = io.tehred5pade.frontporch.cachedPlayerSession()
                val builder = request.newBuilder()
                    .header("Connection", "close")
                if (!visitor.isNullOrBlank()) builder.header("X-Goog-Visitor-Id", visitor)
                if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
                val response = chain.proceed(builder.build())
                response
            } else {
                chain.proceed(request)
            }
        }
        .build()
    val youtubeFactory = OkHttpDataSource.Factory(sessionClient)
        .setUserAgent(userAgent)
        .setDefaultRequestProperties(
            mapOf(
                "User-Agent" to userAgent
            )
        )
    val genericFactory = OkHttpDataSource.Factory(sessionClient)
        .setUserAgent(userAgent)

    return DataSource.Factory {
        object : DataSource {
            private var transferListener: TransferListener? = null
            private var chosenFactory: DataSource.Factory? = null
            private var firstSource: DataSource? = null
            private var currentSource: DataSource? = null
            private var baseSpec: DataSpec? = null
            private var stitching = false
            private var totalLength = C.LENGTH_UNSET.toLong()
            private var logicalPosition = 0L
            private var windowRemaining = 0L

            private fun newSource(): DataSource =
                checkNotNull(chosenFactory).createDataSource().also { src ->
                    transferListener?.let { runCatching { src.addTransferListener(it) } }
                }

            private fun parseTotalLength(headers: Map<String, List<String>>, position: Long): Long {
                val range = headers.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                    ?.value?.firstOrNull()
                val fromRange = range?.substringAfterLast('/')?.toLongOrNull()
                if (fromRange != null && fromRange > 0L) return fromRange
                val contentLength = headers.entries.firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                    ?.value?.firstOrNull()?.toLongOrNull()
                // A 200 response to a ranged request carries the whole file.
                return if (contentLength != null && contentLength > 0L) contentLength + position else C.LENGTH_UNSET.toLong()
            }

            override fun addTransferListener(transferListener: TransferListener) {
                this.transferListener = transferListener
                currentSource?.let { runCatching { it.addTransferListener(transferListener) } }
            }

            override fun open(dataSpec: DataSpec): Long {
                val host = dataSpec.uri.host?.lowercase(Locale.US).orEmpty()
                val isGoogleVideo = host.contains("googlevideo.com")
                chosenFactory = if (isGoogleVideo || host.contains("youtube.com") || host.contains("ytimg.com")) {
                    youtubeFactory
                } else {
                    genericFactory
                }
                // googlevideo rejects both no-range and open-ended-range loads
                // (HTTP 403); every progressive load must be a bounded Range.
                // ExoPlayer treats a bounded response's EOF as end-of-stream, so
                // stitch windows transparently behind one continuous DataSource.
                stitching = isGoogleVideo &&
                    dataSpec.length == C.LENGTH_UNSET.toLong() &&
                    dataSpec.httpBody == null
                baseSpec = dataSpec
                logicalPosition = dataSpec.position
                totalLength = C.LENGTH_UNSET.toLong()
                val source = newSource()
                firstSource = source
                currentSource = source
                val windowSpec = if (stitching) {
                    dataSpec.buildUpon().setLength(GOOGLEVIDEO_RANGE_WINDOW_BYTES).build()
                } else {
                    dataSpec
                }
                val opened = source.open(windowSpec)
                if (!stitching) return opened
                totalLength = parseTotalLength(source.responseHeaders, dataSpec.position)
                windowRemaining = if (totalLength != C.LENGTH_UNSET.toLong()) {
                    minOf(GOOGLEVIDEO_RANGE_WINDOW_BYTES, (totalLength - dataSpec.position).coerceAtLeast(0L))
                } else {
                    GOOGLEVIDEO_RANGE_WINDOW_BYTES
                }
                // Report the full remaining length (not just this window) so
                // CacheDataSource/the loader see one continuous stream.
                return if (totalLength != C.LENGTH_UNSET.toLong()) {
                    (totalLength - dataSpec.position).coerceAtLeast(0L)
                } else {
                    opened
                }
            }

            private fun openNextWindow() {
                runCatching { currentSource?.close() }
                val source = newSource()
                currentSource = source
                val remaining = if (totalLength != C.LENGTH_UNSET.toLong()) {
                    (totalLength - logicalPosition).coerceAtLeast(0L)
                } else {
                    GOOGLEVIDEO_RANGE_WINDOW_BYTES
                }
                val windowLen = minOf(GOOGLEVIDEO_RANGE_WINDOW_BYTES, remaining).coerceAtLeast(1L)
                val spec = checkNotNull(baseSpec).buildUpon()
                    .setPosition(logicalPosition)
                    .setLength(windowLen)
                    .build()
                source.open(spec)
                val parsed = parseTotalLength(source.responseHeaders, logicalPosition)
                if (parsed != C.LENGTH_UNSET.toLong()) totalLength = parsed
                windowRemaining = windowLen
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val src = currentSource ?: return -1
                if (!stitching) return src.read(buffer, offset, length)
                while (true) {
                    if (windowRemaining <= 0L) {
                        if (totalLength != C.LENGTH_UNSET.toLong() && logicalPosition >= totalLength) return -1
                        openNextWindow()
                    }
                    val n = checkNotNull(currentSource).read(buffer, offset, length)
                    if (n == -1) {
                        windowRemaining = 0L
                        if (totalLength != C.LENGTH_UNSET.toLong() && logicalPosition >= totalLength) return -1
                        continue
                    }
                    windowRemaining -= n
                    logicalPosition += n
                    return n
                }
            }

            override fun getUri(): Uri? = currentSource?.uri ?: firstSource?.uri

            override fun getResponseHeaders(): Map<String, List<String>> =
                firstSource?.responseHeaders ?: emptyMap()

            override fun close() {
                runCatching { currentSource?.close() }
                currentSource = null
                firstSource = null
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun buildMusicastExoPlayer(
    context: android.content.Context,
    okHttpClient: OkHttpClient = sharedMusicHttpClient,
    extractorUserAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    dataSourceFactoryOverride: DataSource.Factory? = null,
    loadControl: LoadControl = musicLoadControl,
    // Standby (next-track) players pass false so starting them for a crossfade
    // does not steal audio focus from — and pause — the outgoing player. Focus
    // handling is enabled on the standby at adoption time instead.
    handleAudioFocus: Boolean = true,
    // Music players pass true: music tracks must only ever load/decode audio,
    // never a muxed video stream (slow loads, stalls, needless data).
    audioOnly: Boolean = false
): ExoPlayer {
    // The override (car service's resolving factory) is used as-is; the phone
    // players go through the shared disk cache so preloads can be reused.
    val httpDataSourceFactory = dataSourceFactoryOverride
        ?: createCachedHttpDataSourceFactory(context, okHttpClient, extractorUserAgent)

    val defaultDataSourceFactory = DefaultDataSource.Factory(
        context,
        httpDataSourceFactory
    )

    val trackSelector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
        if (audioOnly) {
            setParameters(buildUponParameters().setRendererDisabled(C.TRACK_TYPE_VIDEO, true))
        }
    }

    val builder = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(defaultDataSourceFactory))
        .setLoadControl(loadControl)
        .setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            handleAudioFocus
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
    if (audioOnly) {
        builder.setRenderersFactory(
            object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: android.content.Context,
                    enableFloatOutput: Boolean,
                    enableAudioOutputPlaybackParams: Boolean
                ): androidx.media3.exoplayer.audio.AudioSink {
                    return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                        .setAudioProcessors(arrayOf(AudioNormalizationProcessor()))
                        .build()
                }
            }
        )
    }
    return builder.build()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PodcastPlayerOverlay(
    videoId: String,
    title: String,
    channelName: String,
    artworkUrl: String?,
    description: String?,
    mediaUrl: String?,
    mediaUserAgent: String? = null,
    localVideoPath: String?,
    expandTick: Int,
    bottomBarHeightPx: Int,
    navRailWidth: Dp = 56.dp,
    hazeState: HazeState,
    glassStyle: HazeStyle,
    watchProgressRepository: WatchProgressRepository,
    startAtMs: Long = 0L,
    okHttpClient: OkHttpClient? = null,
    preferredAudioLanguage: String = "auto",
    musicQuality: MusicQuality = MusicQuality.HIGH,
    gaplessPlaybackEnabled: Boolean = true,
    crossfadeEnabled: Boolean = true,
    crossfadeDurationMs: Long = 2_000L,
    isMusicTrack: Boolean = false,
    isMinimized: Boolean = false,
    onMinimizedChange: (Boolean) -> Unit,
    onCollapseProgressChange: (Float) -> Unit = {},
    onExitPlayback: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onClosePlayer: () -> Unit,
    isLiked: Boolean = false,
    onLikeChanged: (Boolean) -> Unit = {},
    onDownloadTrack: (() -> Unit)? = null,
    onPreviousTrack: () -> Unit = {},
    onNextTrack: () -> Unit = {},
    hasPreviousTrack: Boolean = false,
    hasNextTrack: Boolean = false,
    // Upcoming queue entry, used to preload its first ~30s once the current
    // song is fully buffered. mediaUrl is the already-prefetched stream URL when
    // MainActivity has resolved one, so the preload and the eventual playback
    // share the same URL (and therefore the same disk-cache entry).
    nextTrackVideoId: String? = null,
    nextTrackMediaUrl: String? = null,
    nextTrackStartAtMs: Long = 0L,
    onPlaybackEnded: () -> Unit = {},
    onStartRadio: (String) -> Unit = {},
    onOpenListenTogether: (() -> Unit)? = null,
    listenTogetherActive: Boolean = false
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val isLandscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val source = remember(localVideoPath, mediaUrl) {
        when {
            !localVideoPath.isNullOrBlank() && isDownloadedMediaAvailable(localVideoPath) -> localVideoPath
            !mediaUrl.isNullOrBlank() -> mediaUrl
            else -> localVideoPath
        }
    }

    // These are written by the long-lived progress loop below (which is keyed only on the
    // reused player). They must NOT be keyed by videoId: a keyed remember would hand the UI a
    // fresh state object on every track change while the loop kept writing to the old one,
    // leaving the player stuck at 0:00 / 0:00 after the first song.
    val snapshot = remember { PodcastPlaybackSnapshot() }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(true) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var showLyrics by remember(videoId) { mutableStateOf(false) }
    var syncedLyrics by remember(videoId) { mutableStateOf<SyncedLyrics?>(null) }
    var lyricsMessage by remember(videoId) { mutableStateOf<String?>(null) }
    var isFetchingLyrics by remember(videoId) { mutableStateOf(false) }
    val lyricsClient = remember(okHttpClient) {
        (okHttpClient ?: sharedMusicHttpClient).newBuilder()
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    val lrcLibLyricsClient = remember(lyricsClient) { LrcLibLyricsClient(lyricsClient) }
    // Resolving the stream URL is a metadata call and must not inherit the long streaming
    // read timeout; ExoPlayer itself keeps the original media client below.
    val metadataClient = remember(okHttpClient) {
        (okHttpClient ?: sharedMusicHttpClient).newBuilder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    val lyricsDurationSeconds = (durationMs / 1_000L).toInt().takeIf { it in 1..3600 }
    LaunchedEffect(showLyrics, videoId, title, channelName, lyricsDurationSeconds) {
        if (!showLyrics || !isMusicTrack) return@LaunchedEffect
        val offlineNotice = "This is downloaded audio. Connect to the internet to view lyrics."
        if (lyricsMessage == offlineNotice) {
            lyricsMessage = null
        }
        if (syncedLyrics != null || isFetchingLyrics) return@LaunchedEffect

        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(net)
        val hasNetwork = caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)

        if (!hasNetwork) {
            lyricsMessage = offlineNotice
            return@LaunchedEffect
        }

        isFetchingLyrics = true
        try {
            syncedLyrics = withContext(Dispatchers.IO) {
                try {
                    lrcLibLyricsClient.fetch(
                        title = title,
                        artist = channelName,
                        durationSeconds = lyricsDurationSeconds
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        } finally {
            isFetchingLyrics = false
        }
    }

    val onPlaybackEndedRef = rememberUpdatedState(onPlaybackEnded)
    val hasNextTrackState = rememberUpdatedState(hasNextTrack)
    val hasPreviousTrackState = rememberUpdatedState(hasPreviousTrack)
    val trackIdentityRef = rememberUpdatedState(videoId to isMusicTrack)
    val nextTrackIdRef = rememberUpdatedState(nextTrackVideoId)
    val nextTrackUrlRef = rememberUpdatedState(nextTrackMediaUrl)
    val nextTrackStartAtRef = rememberUpdatedState(nextTrackStartAtMs)
    val gaplessEnabledRef = rememberUpdatedState(gaplessPlaybackEnabled)
    val crossfadeEnabledRef = rememberUpdatedState(crossfadeEnabled)
    val crossfadeDurationRef = rememberUpdatedState(crossfadeDurationMs)
    var consecutiveErrors by remember { mutableIntStateOf(0) }

    // Prefetched innertube URLs can go stale before a queued track actually starts. Give a
    // music track one chance to re-resolve its stream from the video id before skipping it.
    // These states are deliberately not keyed by videoId: the reused player's listener must
    // keep writing to the same state objects across track changes.
    var forceFreshResolution by remember { mutableStateOf(false) }
    var retriedThisTrack by remember { mutableStateOf(false) }
    var resolveNonce by remember { mutableIntStateOf(0) }
    // Resume position for a watchdog-triggered reload (consumed by the load effect).
    var retryResumeMs by remember { mutableLongStateOf(0L) }
    // Stall-watchdog tracking for the progress loop (see LaunchedEffect(exoPlayer)).
    var stallTrackId by remember { mutableStateOf<String?>(null) }
    var stallSinceElapsedMs by remember { mutableLongStateOf(0L) }
    var stallPositionMs by remember { mutableLongStateOf(-1L) }
    var stallRetries by remember { mutableIntStateOf(0) }
    var stallSkipSent by remember { mutableStateOf(false) }
    // Bumped to rebuild the player from scratch after a load failure. Reusing an
    // ExoPlayer that was released by another owner (or that threw during load)
    // silently no-ops every later setMediaItem/prepare/play, wedging all music
    // until the process died. A fresh instance is the recovery.
    var playerGeneration by remember { mutableIntStateOf(0) }
    var recreatedThisTrack by remember { mutableStateOf(false) }
    // Next-track preload: a throwaway player that buffers the first ~30s of the
    // upcoming song into the shared disk cache (see maybePreloadNextTrack).
    // preloadForId doubles as the "already attempted for this next track" claim,
    // so the 200ms progress loop can't pile up duplicate preload attempts.
    var preloadPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var preloadForId by remember { mutableStateOf<String?>(null) }
    // Gapless/crossfade transition state. preloadPlayer doubles as the standby
    // player for nextTrackVideoId when gapless/crossfade is enabled for music.
    var standbyResumeMs by remember { mutableLongStateOf(0L) }
    var crossfadeOutId by remember { mutableStateOf<String?>(null) }
    var crossfadeStandbyStartMs by remember { mutableLongStateOf(0L) }
    fun createMainPlayerListener(player: ExoPlayer): Player.Listener =
        object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    android.util.Log.d("FP_PLAYBACK", "player ENDED item=${player.currentMediaItem?.mediaId} trackRef=${trackIdentityRef.value}")
                    player.pause()
                    player.playWhenReady = false
                    onPlaybackEndedRef.value.invoke()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                PlaybackSessionHolder.updatePlayState(playing)
                if (playing) {
                    consecutiveErrors = 0
                    retriedThisTrack = false
                    recreatedThisTrack = false
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.e("PodcastPlayerOverlay", "Player error: ${error.errorCodeName} (${error.errorCode})", error)
                if (error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
                    io.tehred5pade.frontporch.invalidatePlayerSession()
                }
                PlaybackSessionHolder.updatePlayState(false)

                val (currentId, musicTrack) = trackIdentityRef.value
                if (musicTrack && !retriedThisTrack && currentId.isNotBlank()) {
                    retriedThisTrack = true
                    forceFreshResolution = true
                    resolveNonce++
                    return
                }

                consecutiveErrors++
                if (consecutiveErrors <= 5 && hasNextTrackState.value) {
                    onPlaybackEndedRef.value.invoke()
                }
            }
        }

    fun addMainPlayerListener(player: ExoPlayer) {
        if (PlaybackSessionHolder.tryMarkPlayerWithMainListener(player)) {
            player.addListener(createMainPlayerListener(player))
        }
    }

    var activeExoPlayerState by remember(context, playerGeneration) {
        mutableStateOf<ExoPlayer?>(null)
    }

    if (activeExoPlayerState == null) {
        val initialPlayer = buildMusicastExoPlayer(context, okHttpClient ?: sharedMusicHttpClient, audioOnly = true)
        addMainPlayerListener(initialPlayer)
        activeExoPlayerState = initialPlayer
    }

    val exoPlayer: ExoPlayer = activeExoPlayerState!!

    LaunchedEffect(videoId) {
        forceFreshResolution = false
        retriedThisTrack = false
        recreatedThisTrack = false
        consecutiveErrors = 0
        crossfadeOutId = null

        // Background advance (lock screen / screen off) already swapped the
        // holder's player to this track and kept playing on it — possibly a
        // standby player this overlay never owned. Adopt that player instead
        // of letting the load effect below re-resolve and restart the track
        // from the beginning when the UI comes back (the old player may even
        // have been released by the background swap).
        val holderPlayer = PlaybackSessionHolder.activeExoPlayer
        val holderMatches = holderPlayer != null && holderPlayer !== activeExoPlayerState &&
            runCatching {
                holderPlayer.playbackState != Player.STATE_IDLE &&
                    holderPlayer.currentMediaItem?.mediaId == videoId
            }.getOrDefault(false)
        if (holderPlayer != null && holderMatches) {
            activeExoPlayerState = holderPlayer
            // Standby players built outside this overlay have no main listener:
            // without one, STATE_ENDED auto-advance is lost after adoption.
            addMainPlayerListener(holderPlayer)
            return@LaunchedEffect
        }
        // Progress state is shared across tracks; clear the previous song's values.
        positionMs = 0L
        durationMs = 0L
        isScrubbing = false
        scrubFraction = 0f

        // Adopt standby player if available for gapless/crossfade
        val standby = preloadPlayer
        if (standby != null && preloadForId == videoId) {
            preloadPlayer = null
            preloadForId = null
            crossfadeOutId = null
            standby.volume = 1f
            val oldPlayer = activeExoPlayerState
            activeExoPlayerState = standby
            PlaybackSessionHolder.clearStandbyPlayer(standby)
            PlaybackSessionHolder.attachOfflinePlayer(
                context = context,
                exoPlayer = standby,
                videoId = videoId,
                title = title,
                channelName = channelName,
                kind = if (isMusicTrack) PlaybackSessionHolder.PlaybackKind.MUSIC else PlaybackSessionHolder.PlaybackKind.PODCAST,
                isLiked = isLiked,
                hasPrevious = hasPreviousTrack,
                hasNext = hasNextTrack,
            )
            if (!standby.isPlaying) {
                standby.play()
            }
            if (oldPlayer != null && oldPlayer !== standby) {
                runCatching { oldPlayer.stop() }
                runCatching { oldPlayer.release() }
            }
        }
    }

    // Drop a preload once it no longer targets the upcoming track (normal
    // advance makes the preloaded song current; a manual skip changes the
    // target). The buffered bytes stay in the disk cache either way.
    LaunchedEffect(videoId, nextTrackVideoId) {
        val target = preloadForId
        // Keep a standby whose target just became current: the load effect below
        // adopts it for gapless/crossfade playback before anything releases it.
        if (target != null && target != nextTrackVideoId && target != videoId) {
            PlaybackSessionHolder.clearStandbyPlayer(preloadPlayer)
            preloadPlayer?.release()
            preloadPlayer = null
            preloadForId = null
            crossfadeOutId = null
        }
    }

    // Bare play() does nothing on a player in STATE_IDLE (error/stopped) or
    // STATE_ENDED. Route those through the reload effect / a seek-to-start so the
    // play button can always recover the current track instead of staying silent.
    val togglePlayPause: () -> Unit = {
        when {
            exoPlayer.isPlaying -> {
                exoPlayer.pause()
                preloadPlayer?.let { if (it.isPlaying) it.pause() }
            }
            exoPlayer.playbackState == Player.STATE_ENDED &&
                exoPlayer.currentMediaItem?.mediaId == videoId -> {
                exoPlayer.seekTo(0)
                exoPlayer.play()
            }
            exoPlayer.playbackState == Player.STATE_IDLE &&
                (retriedThisTrack || consecutiveErrors > 0) &&
                (exoPlayer.mediaItemCount == 0 || exoPlayer.currentMediaItem?.mediaId == videoId) -> {
                retriedThisTrack = false
                forceFreshResolution = true
                resolveNonce++
            }
            else -> {
                exoPlayer.play()
                preloadPlayer?.let { if (crossfadeOutId != null && !it.isPlaying) it.play() }
            }
        }
    }

    LaunchedEffect(exoPlayer, videoId, source, mediaUrl, resolveNonce) {
      try {
        // The background direct-play path swaps the media item on this same player before
        // Compose recomposes. Skip reloading (and restarting) the item that is already loaded.
        // A forced re-resolution bypasses this guard because the loaded item just failed.
        if (
            !forceFreshResolution &&
            exoPlayer.currentMediaItem?.mediaId == videoId &&
            exoPlayer.mediaItemCount > 0 &&
            exoPlayer.playbackState != Player.STATE_IDLE
        ) {
            android.util.Log.d("FP_PLAYBACK", "loadGuard skip reload videoId=$videoId")
            return@LaunchedEffect
        }

        // The adopt-standby effect can release this player while this effect
        // instance is still in flight (a key change only relaunches us at the
        // next recomposition); touching a released player loses the media
        // item silently ("dead thread" handler) and wedges the track at 0.
        fun isLoadStale(): Boolean =
            activeExoPlayerState !== exoPlayer || trackIdentityRef.value.first != videoId
        if (isLoadStale()) {
            android.util.Log.d("FP_PLAYBACK", "loadEffect stale abort videoId=$videoId")
            return@LaunchedEffect
        }
        val resumeOverride = retryResumeMs
        if (resumeOverride > 0L) retryResumeMs = 0L

        val saved = watchProgressRepository.positionFor(videoId)
        val resumeMs = when {
            resumeOverride > 3_000L -> resumeOverride
            startAtMs > 0L -> startAtMs
            saved != null && saved > 3_000L -> saved
            else -> 0L
        }

        var mediaItemSet = false

        val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(title.ifBlank { "Playing podcast" })
            .setArtist(channelName)
            .setArtworkUri(Uri.parse("https://i.ytimg.com/vi/$videoId/hqdefault.jpg"))
            .build()

        // Priority 1: Downloaded local file (highest priority for podcasts)
        if (!localVideoPath.isNullOrBlank() && isDownloadedMediaAvailable(localVideoPath)) {
            // One-time repair of downloads corrupted by the old ID3-prepending embedder
            // (also covers downloaded music tracks, which arrive through this same path).
            withContext(Dispatchers.IO) { repairDownloadedMediaFile(context, localVideoPath) }
            val uri = resolveDownloadedMediaUri(localVideoPath)
            if (uri != Uri.EMPTY) {
                exoPlayer.setMediaItem(
                    MediaItem.Builder().setMediaId(videoId).setUri(uri).setMediaMetadata(mediaMetadata).build()
                )
                mediaItemSet = true
            }
        }

        // Priority 2: mediaUrl podcast URL path (or fallback URL encoded in videoId or PodcastDao)
        var effectiveMediaUrl = when {
            !mediaUrl.isNullOrBlank() -> io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository.cleanMediaUrl(mediaUrl)
            videoId.contains("::http") -> io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository.cleanMediaUrl(videoId.substringAfter("::"))
            videoId.startsWith("http://", ignoreCase = true) || videoId.startsWith("https://", ignoreCase = true) -> io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository.cleanMediaUrl(videoId)
            else -> null
        }

        if (effectiveMediaUrl.isNullOrBlank() && !isMusicTrack && videoId.isNotBlank()) {
            val dbEpisode = withContext(Dispatchers.IO) {
                runCatching {
                    io.tehred5pade.frontporch.data.local.FrontPorchDatabase.getDatabase(context)
                        .podcastDao()
                        .getEpisodeById(videoId)
                }.getOrNull()
            }
            if (dbEpisode != null) {
                if (!dbEpisode.localVideoPath.isNullOrBlank() && isDownloadedMediaAvailable(dbEpisode.localVideoPath)) {
                    val uri = resolveDownloadedMediaUri(dbEpisode.localVideoPath)
                    if (uri != Uri.EMPTY) {
                        exoPlayer.setMediaItem(
                            MediaItem.Builder().setMediaId(videoId).setUri(uri).setMediaMetadata(mediaMetadata).build()
                        )
                        mediaItemSet = true
                    }
                } else if (dbEpisode.mediaUrl.isNotBlank()) {
                    effectiveMediaUrl = io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository.cleanMediaUrl(dbEpisode.mediaUrl)
                }
            }
        }

        if (isLoadStale()) return@LaunchedEffect

        // Skip the cached URL when re-resolving after a player error.
        if (!mediaItemSet && !forceFreshResolution && !effectiveMediaUrl.isNullOrBlank()) {
            val item = MediaItem.Builder().setMediaId(videoId).setUri(effectiveMediaUrl).setMediaMetadata(mediaMetadata).build()
            if (!mediaUserAgent.isNullOrBlank()) {
                // Cached fast-minted URLs only play reliably with their minting
                // client's UA/session headers (the smart factory adds both);
                // playing them plain through the default factory stalls.
                val factory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    createSmartHttpDataSourceFactory(metadataClient, mediaUserAgent)
                )
                exoPlayer.setMediaSource(factory.createMediaSource(item))
            } else {
                exoPlayer.setMediaItem(item)
            }
            mediaItemSet = true
        }

        // Seamless local playback: check if this song/video exists in downloads table
        if (!mediaItemSet && videoId.isNotBlank()) {
            val downloaded = withContext(Dispatchers.IO) {
                runCatching {
                    io.tehred5pade.frontporch.data.local.FrontPorchDatabase.getDatabase(context)
                        .downloadedVideoDao()
                        .getDownloadedVideo(videoId)
                }.getOrNull()
            }
            if (downloaded != null && isDownloadedMediaAvailable(downloaded.localVideoPath)) {
                withContext(Dispatchers.IO) { repairDownloadedMediaFile(context, downloaded.localVideoPath) }
                val uri = resolveDownloadedMediaUri(downloaded.localVideoPath)
                if (uri != Uri.EMPTY) {
                    exoPlayer.setMediaItem(
                        MediaItem.Builder().setMediaId(videoId).setUri(uri).setMediaMetadata(mediaMetadata).build()
                    )
                    mediaItemSet = true
                }
            }
        }

        if (isLoadStale()) return@LaunchedEffect

        // Priority 3: YouTube fallbacks (no local file/mediaUrl, or a forced fresh resolution)
        if (!mediaItemSet && !videoId.isBlank()) {
            val audioLang = if (isMusicTrack) "auto" else preferredAudioLanguage
            // Race NewPipe extraction against the direct player-request chain
            // (see resolveMusicAudioSourceRaced): sequential resolution made
            // every unprefetched launch wait seconds before first audio.
            val raced = if (forceFreshResolution) {
                // Retry after an error (typically a 403 on a fast-minted URL):
                // go NewPipe-first instead of re-racing, which would likely
                // hand back the same failing fast URL again.
                resolveYtmAudioStream(videoId, audioLang, musicQuality)?.let { stream ->
                    val mime = if (stream.format == org.schabi.newpipe.extractor.MediaFormat.M4A) {
                        MimeTypes.AUDIO_MP4
                    } else {
                        MimeTypes.AUDIO_WEBM
                    }
                    RacedAudioSource(stream.content, mime, "")
                } ?: resolveMusicAudioSourceRaced(
                    scope, metadataClient, videoId, audioLang, musicQuality, context
                )
            } else {
                resolveMusicAudioSourceRaced(
                    scope, metadataClient, videoId, audioLang, musicQuality, context
                )
            }
            if (isLoadStale()) return@LaunchedEffect
            if (raced != null) {
                val mediaItem = MediaItem.Builder()
                    .setMediaId(videoId)
                    .setUri(raced.url)
                    .setMimeType(raced.mimeType)
                    .setMediaMetadata(mediaMetadata)
                    .build()
                if (raced.userAgent.isBlank()) {
                    exoPlayer.setMediaItem(mediaItem)
                } else {
                    val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                        createSmartHttpDataSourceFactory(metadataClient, raced.userAgent)
                    )
                    exoPlayer.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
                }
                mediaItemSet = true
            }
        }

        // Priority 3.5: StreamAutoResolver fallback for YouTube Music tracks when fast endpoints fail
        if (!mediaItemSet && videoId.isNotBlank()) {
            val autoResolved = runCatching {
                StreamAutoResolver(context, metadataClient).resolve(
                    videoId = videoId,
                    preferredAudioLanguage = if (isMusicTrack) "auto" else preferredAudioLanguage,
                    maxHeight = 1080,
                    maxAudioBitrateKbps = musicQuality.maxBitrateKbps.takeIf { it < Int.MAX_VALUE } ?: 0
                )
            }.getOrNull()

            if (autoResolved is ResolveResult.Success) {
                // Music tracks load audio only: a muxed single stream downloads
                // and decodes full video (slow, stall-prone) — never apply it.
                val audioUrl = when (val s = autoResolved.source) {
                    is ResolvedPlaybackSource.SingleStream -> if (isMusicTrack && !s.isHls) null else s.url
                    is ResolvedPlaybackSource.AdaptivePair -> s.audioUrl
                }
                if (!audioUrl.isNullOrBlank()) {
                    val mediaItem = MediaItem.Builder()
                        .setMediaId(videoId)
                        .setUri(audioUrl)
                        .setMediaMetadata(mediaMetadata)
                        .build()
                    exoPlayer.setMediaItem(mediaItem)
                    mediaItemSet = true
                }
            }
        }

        // Priority 4: last-resort source resolution (stale localVideoPath fallback)
        if (!mediaItemSet) {
            val uri = resolveDownloadedMediaUri(source)
            if (uri != Uri.EMPTY) {
                exoPlayer.setMediaItem(
                    MediaItem.Builder().setMediaId(videoId).setUri(uri).setMediaMetadata(mediaMetadata).build()
                )
                mediaItemSet = true
            }
        }

        // If still no media item, fall back to the cached URL once before giving up.
        if (!mediaItemSet && forceFreshResolution && !effectiveMediaUrl.isNullOrBlank()) {
            forceFreshResolution = false
            resolveNonce++
            return@LaunchedEffect
        }

        // If still no media item, stop cleanly and advance if a next track is available.
        // First, though, rebuild the player once: if this instance died (released by
        // another owner, threw during load), every retry on it silently no-ops and
        // all later songs fail too. A fresh player gets one full re-resolution.
        if (!mediaItemSet) {
            if (!recreatedThisTrack) {
                recreatedThisTrack = true
                playerGeneration++
                return@LaunchedEffect
            }
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            forceFreshResolution = false
            consecutiveErrors++
            if (consecutiveErrors <= 2 && hasNextTrackState.value) {
                onPlaybackEndedRef.value.invoke()
            }
            return@LaunchedEffect
        }

        forceFreshResolution = false
        if (resumeMs > 0L) {
            exoPlayer.seekTo(resumeMs)
            positionMs = resumeMs
            snapshot.posMs = resumeMs
        }
        // A reused player can still carry the previous track's crossfade-out
        // gain; every newly loaded track starts at full gain explicitly.
        android.util.Log.d("FP_PLAYBACK", "loadEffect attach videoId=$videoId mediaUrl=${mediaUrl != null} hasNext=$hasNextTrack hasPrev=$hasPreviousTrack")
        exoPlayer.volume = 1f
        exoPlayer.prepare()
        exoPlayer.play()
        PlaybackSessionHolder.attachOfflinePlayer(
            context = context,
            exoPlayer = exoPlayer,
            videoId = videoId,
            title = title,
            channelName = channelName,
            kind = if (isMusicTrack) {
                PlaybackSessionHolder.PlaybackKind.MUSIC
            } else {
                PlaybackSessionHolder.PlaybackKind.PODCAST
            },
            isLiked = isLiked,
            hasPrevious = hasPreviousTrack,
            hasNext = hasNextTrack,
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A throwing load (e.g. a released/dead player instance) must not silently
        // wedge every later track. Rebuild the player once and let the effect
        // rerun the full resolution on the fresh instance.
        android.util.Log.e("PodcastPlayerOverlay", "Failed to load track $videoId", e)
        if (!recreatedThisTrack) {
            recreatedThisTrack = true
            playerGeneration++
        } else {
            consecutiveErrors++
            if (consecutiveErrors <= 2 && hasNextTrackState.value) {
                onPlaybackEndedRef.value.invoke()
            }
        }
      }
    }

    // Buffers the first ~30s of the next track once the current song is fully
    // buffered (bufferedPosition reaches the end). The preload player is
    // prepared but never played; its load control caps buffering at 30s and the
    // bytes land in the shared disk cache, so when the song advances the main
    // player starts from cache. Then the cycle repeats for the following track.
    fun maybePreloadNextTrack() {
        val (currentId, musicTrack) = trackIdentityRef.value
        if (!musicTrack || currentId.isBlank()) return
        val duration = exoPlayer.duration
        if (duration <= 0L) return
        // In the background the composition refs above are stale (they still name
        // the previous track, whose next-track is the one actually playing now).
        // Only preload when the player's real item matches the referenced track.
        if (exoPlayer.currentMediaItem?.mediaId != currentId) return
        // 1s tolerance for EOF rounding of bufferedPosition.
        if (exoPlayer.bufferedPosition < duration - 1_000L) return
        val nextId = nextTrackIdRef.value?.takeIf { it.isNotBlank() && it != currentId } ?: return
        if (preloadForId == nextId) return
        // MainActivity's warm standby already resolves and buffers this exact
        // track; a second preload player downloading the same spans into the
        // shared cache only contends with it (slow/stall-prone loads). The
        // foreground advance then uses the cached mediaUrl via the load
        // effect, and background advance adopts the standby directly.
        if (PlaybackSessionHolder.standbyVideoId == nextId) return
        // Claim this next track before the async resolve so progress ticks
        // don't launch duplicate preloads while resolution is in flight.
        preloadForId = nextId
        val knownUrl = nextTrackUrlRef.value?.takeIf { it.isNotBlank() }
        scope.launch {
            val url = knownUrl ?: withContext(Dispatchers.IO) {
                // NewPipe first: VR-minted fast-path URLs only survive one
                // range window, so preloading one would just burn the URL.
                resolveYtmAudioStream(nextId, "auto", musicQuality)?.content
                    ?: fetchFastYtmAudioUrl(metadataClient, nextId, "auto", musicQuality, context)?.url
            }
            if (url.isNullOrBlank()) return@launch
            // Superseded while resolving (track changed / target changed)?
            if (preloadForId != nextId) return@launch
            if (trackIdentityRef.value.first != currentId) return@launch
            runCatching {
                preloadPlayer?.release()
                val player = buildMusicastExoPlayer(
                    context,
                    okHttpClient ?: sharedMusicHttpClient,
                    loadControl = preloadLoadControl,
                    handleAudioFocus = true,
                    audioOnly = true
                )
                addMainPlayerListener(player)
                player.setMediaItem(
                    MediaItem.Builder().setMediaId(nextId).setUri(Uri.parse(url)).build()
                )
                player.prepare()
                preloadPlayer = player
                PlaybackSessionHolder.setStandbyPlayer(player, nextId)
            }
        }
    }

    // Once the preload player has its ~30s (or a short track's entirety), its
    // job is done. Retain standby player in memory for background auto-advance / track transitions.
    fun checkPreloadComplete() {
        // Retain preloaded standby player in memory so lockscreen / background track transitions start instantly.
    }

    val handleNextTrack: () -> Unit = {
        val standby = preloadPlayer
        val nextId = nextTrackVideoId
        if (isMusicTrack && crossfadeEnabled && crossfadeDurationMs > 0 && standby != null && preloadForId == nextId) {
            scope.launch {
                val duration = 1000L
                val startTime = System.currentTimeMillis()
                while (true) {
                    val elapsed = System.currentTimeMillis() - startTime
                    val progress = (elapsed.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                    val (outGain, inGain) = crossfadeGains(progress)
                    exoPlayer.volume = outGain
                    standby.volume = inGain
                    if (!standby.isPlaying) standby.play()
                    if (progress >= 1f) break
                    delay(50L)
                }
                onNextTrack()
            }
        } else {
            onNextTrack()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(100L)
            if (!isScrubbing) {
                val duration = exoPlayer.duration
                val current = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (duration > 0L) {
                    durationMs = duration
                    snapshot.durMs = duration
                }
                positionMs = current
                snapshot.posMs = current
                isPlaying = exoPlayer.isPlaying
                PlaybackSessionHolder.updateProgress(
                    positionMs = current,
                    durationMs = duration.coerceAtLeast(0L),
                    hasNext = hasNextTrackState.value,
                    hasPrevious = hasPreviousTrackState.value,
                    bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
                )

                // Stall watchdog: playWhenReady but no progress (buffering
                // forever on a dead URL, or a lost media item after a player
                // switch race) otherwise sits at position 0 indefinitely with
                // the session still reporting PLAYING. Reload fresh resuming
                // at the stall position, then skip the track if still stuck.
                val identityNow = trackIdentityRef.value.first
                if (stallTrackId != identityNow) {
                    stallTrackId = identityNow
                    stallSinceElapsedMs = android.os.SystemClock.elapsedRealtime()
                    stallPositionMs = current
                    stallRetries = 0
                    stallSkipSent = false
                }
                val stalled = exoPlayer.playWhenReady && !exoPlayer.isPlaying &&
                    exoPlayer.playbackState != Player.STATE_ENDED &&
                    current == stallPositionMs
                if (!stalled) {
                    stallSinceElapsedMs = android.os.SystemClock.elapsedRealtime()
                    stallPositionMs = current
                } else if (android.os.SystemClock.elapsedRealtime() - stallSinceElapsedMs > 8_000L) {
                    // A track that never started playing (pos 0) gets one fresh
                    // retry before skipping; a mid-track stall is worth two.
                    if (stallRetries < if (current == 0L) 1 else 2) {
                        stallRetries++
                        stallSinceElapsedMs = android.os.SystemClock.elapsedRealtime()
                        stallPositionMs = current
                        retryResumeMs = current
                        forceFreshResolution = true
                        resolveNonce++
                        android.util.Log.d("FP_PLAYBACK", "watchdog stall retry#$stallRetries id=$identityNow pos=$current state=${exoPlayer.playbackState}")
                    } else if (!stallSkipSent) {
                        stallSkipSent = true
                        android.util.Log.d("FP_PLAYBACK", "watchdog stall skip id=$identityNow")
                        onPlaybackEndedRef.value.invoke()
                    }
                }

                maybePreloadNextTrack()
                checkPreloadComplete()

                if (isMusicTrack && (gaplessEnabledRef.value || crossfadeEnabledRef.value)) {
                    val requestedFadeMs = crossfadeDurationRef.value
                    val fadeMs = effectiveCrossfadeMs(
                        enabled = crossfadeEnabledRef.value,
                        requestedFadeMs = requestedFadeMs,
                        durationMs = duration
                    )
                    val nextId = nextTrackIdRef.value
                    val standby = preloadPlayer

                    if (fadeMs > 0L && duration > 0L && current >= (duration - fadeMs) && standby != null && preloadForId == nextId) {
                        val progress = crossfadeProgress(current, duration, fadeMs)
                        val (outGain, inGain) = crossfadeGains(progress)
                        exoPlayer.volume = outGain
                        standby.volume = inGain
                        if (!standby.isPlaying && progress < 1.0f) {
                            standby.play()
                            crossfadeOutId = trackIdentityRef.value.first
                            PlaybackSessionHolder.setStandbyPlayer(standby, nextId)
                        }
                        if (progress >= 1.0f || exoPlayer.playbackState == Player.STATE_ENDED) {
                            onPlaybackEndedRef.value.invoke()
                        }
                    } else if (crossfadeOutId != null && !isScrubbing &&
                        (duration <= 0L || current < duration - fadeMs)
                    ) {
                        // The user seeked back out of the fade window: cancel the
                        // fade-out gain instead of leaving the player ducked.
                        // There is deliberately no unconditional volume reset in
                        // this loop anymore: resetting to 1f every 100ms stomped
                        // the audio-focus duck and gesture volume, which read as
                        // a volume jump when playback resumed on unlock. Track
                        // loads set full gain explicitly (see load effect).
                        crossfadeOutId = null
                        exoPlayer.volume = 1f
                        if (standby?.isPlaying == true) standby.pause()
                    }
                }
            }
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            // Active background playback is owned by PlaybackSessionHolder and
            // BackgroundPlaybackService. Do not stop or release exoPlayer on UI uncomposition.
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            preloadPlayer?.release()
            preloadPlayer = null
        }
    }

    var collapseProgress by remember { mutableFloatStateOf(0f) }
    var dismissOffset by remember { mutableFloatStateOf(0f) }
    var collapseAnimationJob by remember { mutableStateOf<Job?>(null) }
    var dismissAnimationJob by remember { mutableStateOf<Job?>(null) }
    // True while the expanded sheet is being finger-dragged. Keeps the sheet's
    // drag handler attached for the whole gesture even after the collapse
    // passes 0.5 (see the intermediate branch below).
    var sheetBeingDragged by remember { mutableStateOf(false) }

    val settleCollapse: (Float) -> Unit = remember {
        { target ->
            collapseAnimationJob?.cancel()
            collapseAnimationJob = scope.launch {
                val start = collapseProgress
                animate(
                    initialValue = start,
                    targetValue = target,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                ) { value, _ ->
                    collapseProgress = value
                    onCollapseProgressChange(value)
                }
                onMinimizedChange(target >= 0.5f)
            }
        }
    }

    val settleDismiss: (Float) -> Unit = remember {
        { target ->
            dismissAnimationJob?.cancel()
            dismissAnimationJob = scope.launch {
                val start = dismissOffset
                animate(
                    initialValue = start,
                    targetValue = target,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                ) { value, _ ->
                    dismissOffset = value
                }
                if (target > 200f) {
                    onClosePlayer()
                }
            }
        }
    }

    LaunchedEffect(expandTick) {
        if (expandTick > 0) {
            settleCollapse(0f)
            settleDismiss(0f)
            // Re-tapping the song that just failed bumps expandTick but does not
            // change the load effect's keys (same videoId/mediaUrl), so without
            // this the tap would leave the errored player untouched forever.
            // Only recover when the player is idle after an error for this track;
            // a normally playing track is never restarted by an expand.
            val idleAfterError = exoPlayer.playbackState == Player.STATE_IDLE &&
                (retriedThisTrack || consecutiveErrors > 0) &&
                (exoPlayer.mediaItemCount == 0 || exoPlayer.currentMediaItem?.mediaId == videoId)
            if (idleAfterError) {
                retriedThisTrack = false
                forceFreshResolution = true
                resolveNonce++
            }
        }
    }

    LaunchedEffect(isMinimized) {
        if (isMinimized && collapseProgress < 0.99f) {
            settleCollapse(1f)
        } else if (!isMinimized && collapseProgress > 0.01f) {
            settleCollapse(0f)
        }
    }

    BackHandler(enabled = collapseProgress < 0.5f && !isLandscape) {
        settleCollapse(1f)
    }

    val fraction = if (isLandscape) 0f else collapseProgress.coerceIn(0f, 1f)

    if (!isLandscape && fraction >= 0.99f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = with(density) { bottomBarHeightPx.toDp() }),
            contentAlignment = Alignment.BottomCenter
        ) {
            MiniPodcastBar(
                title = title,
                channelName = channelName,
                artworkUrl = artworkUrl,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                hazeState = hazeState,
                glassStyle = glassStyle,
                isMusicTrack = isMusicTrack,
                isLiked = isLiked,
                onLikeChanged = onLikeChanged,
                onPreviousTrack = onPreviousTrack,
                onNextTrack = handleNextTrack,
                onClick = { settleCollapse(0f) },
                onPlayPauseClick = {
                    togglePlayPause()
                },
                onStopPlayback = onClosePlayer
            )
        }
        return
    }

    if (isLandscape) {
        // Landscape: expanded player docked to the right; left side remains the app list.
        LaunchedEffect(Unit) {
            onMinimizedChange(false)
            onCollapseProgressChange(0f)
        }
        Box(
            // The landscape tab rail sits at the right edge (and draws above this
            // player), so stop the panel before it instead of sliding underneath.
            // navRailWidth is 0 in portrait/TV (rail on the left there).
            modifier = Modifier
                .fillMaxSize()
                .padding(end = navRailWidth),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .fillMaxHeight()
                    // No navigationBarsPadding / bottom-bar padding here: the tab
                    // bar is a side rail in landscape (bottomBarHeightPx is the
                    // portrait bar's height) and ExpandedPodcastContent already
                    // applies navigationBarsPadding, so both were double-counted.
                    .padding(8.dp)
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(28.dp),
                        elevation = 16.dp
                    )
            ) {
                ExpandedPodcastContent(
                    title = title,
                    channelName = channelName,
                    artworkUrl = artworkUrl,
                    description = description,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isScrubbing = isScrubbing,
                    scrubFraction = scrubFraction,
                    isLiked = isLiked,
                    isMusicTrack = isMusicTrack,
                    showLyrics = showLyrics,
                    lyrics = syncedLyrics,
                    lyricsMessage = lyricsMessage,
                    isFetchingLyrics = isFetchingLyrics,
                    lyricsPositionMsProvider = {
                        if (isScrubbing) {
                            (scrubFraction * durationMs).toLong()
                        } else {
                            exoPlayer.currentPosition.coerceAtLeast(0L)
                        }
                    },
                    onSeekToLyricsPosition = { targetMs ->
                        val target = targetMs.coerceAtLeast(0L)
                        exoPlayer.seekTo(target)
                        positionMs = target
                    },
                    onToggleLyrics = { showLyrics = !showLyrics },
                    onLikeChanged = onLikeChanged,
                    onDownloadTrack = onDownloadTrack,
                    onPreviousTrack = onPreviousTrack,
                    onNextTrack = handleNextTrack,
                    onStartRadio = onStartRadio,
                    onPlayPauseClick = {
                        togglePlayPause()
                    },
                    onFastForwardClick = {
                        exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(exoPlayer.duration))
                    },
                    onFastRewindClick = {
                        exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                    },
                    onScrubStart = { isScrubbing = true },
                    onScrubChange = { frac ->
                        isScrubbing = true
                        scrubFraction = frac
                        positionMs = (frac * durationMs).toLong()
                    },
                    onScrubEnd = { frac ->
                        val target = (frac * durationMs).toLong()
                        exoPlayer.seekTo(target)
                        isScrubbing = false
                    },
                    onClose = onClosePlayer,
                    onStopPlayback = onClosePlayer,
                    showCloseButton = false,
                    isLandscapeLayout = true,
                    onOpenListenTogether = onOpenListenTogether,
                    listenTogetherActive = listenTogetherActive
                )
            }
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dismissOffset.roundToInt()) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.3f * (1f - fraction)))
                // Only attach the dismiss-on-tap handler while the sheet is
                // actually up. A disabled clickable still intercepts touches
                // over the whole screen, which left the feed underneath
                // unscrollable (no pull-to-refresh) for the entire collapse
                // animation and whenever fraction lingered below 0.99.
                .then(
                    if (fraction < 0.5f) {
                        Modifier.clickable { settleCollapse(1f) }
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            // Unmount the sheet content once it has faded to 15% (or always
            // keep it while the user is actively dragging it): between 85% and
            // 99% collapse the invisible sheet's controls still intercepted
            // touches over the centre of the screen, breaking feed scroll /
            // pull-to-refresh around the mini player.
            if (fraction < 0.85f || sheetBeingDragged) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth(0.9f)
                        .heightIn(max = 700.dp)
                        .fillMaxHeight(0.82f)
                        .graphicsLayer {
                            val scale = 1f - 0.15f * fraction
                            scaleX = scale
                            scaleY = scale
                            alpha = 1f - fraction
                        }
                        // The sheet only owns drags while substantially expanded
                        // (or while a drag is already in progress). Past halfway
                        // it is fading into the mini bar, so touches must fall
                        // through to the feed behind it for scrolling and
                        // pull-to-refresh to keep working during/after the
                        // collapse. sheetBeingDragged keeps this attached for a
                        // gesture that crosses the halfway point mid-drag.
                        .then(
                            if (fraction < 0.5f || sheetBeingDragged) {
                                Modifier.pointerInput(Unit) {
                                    detectVerticalDragGestures(
                                        onDragStart = { sheetBeingDragged = true },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            val newProgress = (collapseProgress + dragAmount / 400f).coerceIn(0f, 1f)
                                            collapseProgress = newProgress
                                            onCollapseProgressChange(newProgress)
                                        },
                                        onDragEnd = {
                                            sheetBeingDragged = false
                                            if (collapseProgress > 0.35f) {
                                                settleCollapse(1f)
                                            } else {
                                                settleCollapse(0f)
                                            }
                                        },
                                        onDragCancel = {
                                            sheetBeingDragged = false
                                            if (collapseProgress > 0.35f) {
                                                settleCollapse(1f)
                                            } else {
                                                settleCollapse(0f)
                                            }
                                        }
                                    )
                                }
                            } else {
                                Modifier
                            }
                        )
                        .frostedGlass(
                            hazeState = hazeState,
                            glassStyle = glassStyle,
                            shape = RoundedCornerShape(28.dp),
                            elevation = 16.dp
                        )
                ) {
                    ExpandedPodcastContent(
                            title = title,
                            channelName = channelName,
                            artworkUrl = artworkUrl,
                            description = description,
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            isScrubbing = isScrubbing,
                            scrubFraction = scrubFraction,
                            isLiked = isLiked,
                            isMusicTrack = isMusicTrack,
                            showLyrics = showLyrics,
                            lyrics = syncedLyrics,
                            lyricsMessage = lyricsMessage,
                            isFetchingLyrics = isFetchingLyrics,
                            lyricsPositionMsProvider = {
                                if (isScrubbing) {
                                    (scrubFraction * durationMs).toLong()
                                } else {
                                    exoPlayer.currentPosition.coerceAtLeast(0L)
                                }
                            },
                            onSeekToLyricsPosition = { targetMs ->
                                val target = targetMs.coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                                positionMs = target
                            },
                            onToggleLyrics = { showLyrics = !showLyrics },
                            onLikeChanged = onLikeChanged,
                            onDownloadTrack = onDownloadTrack,
                            onPreviousTrack = onPreviousTrack,
                            onNextTrack = handleNextTrack,
                            onStartRadio = onStartRadio,
                            onPlayPauseClick = {
                                togglePlayPause()
                            },
                            onFastForwardClick = {
                                exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(exoPlayer.duration))
                            },
                            onFastRewindClick = {
                                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            },
                            onScrubStart = { isScrubbing = true },
                            onScrubChange = { frac ->
                                isScrubbing = true
                                scrubFraction = frac
                                positionMs = (frac * durationMs).toLong()
                            },
                            onScrubEnd = { frac ->
                                val target = (frac * durationMs).toLong()
                                exoPlayer.seekTo(target)
                                isScrubbing = false
                            },
                            onClose = { settleCollapse(1f) },
                            onStopPlayback = onClosePlayer,
                            onOpenListenTogether = onOpenListenTogether,
                            listenTogetherActive = listenTogetherActive
                    )
                }
            }

            if (fraction > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = with(density) { bottomBarHeightPx.toDp() })
                        .graphicsLayer { alpha = fraction }
                ) {
                    MiniPodcastBar(
                        title = title,
                        channelName = channelName,
                        artworkUrl = artworkUrl,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        isMusicTrack = isMusicTrack,
                        isLiked = isLiked,
                        onLikeChanged = onLikeChanged,
                        onPreviousTrack = onPreviousTrack,
                        onNextTrack = handleNextTrack,
                        onClick = { settleCollapse(0f) },
                        onPlayPauseClick = {
                            togglePlayPause()
                        },
                        onStopPlayback = onClosePlayer
                    )
                }
            }
        }
    }
}

@Composable
fun ExpandedPodcastContent(
    title: String,
    channelName: String,
    artworkUrl: String?,
    description: String?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    isScrubbing: Boolean,
    scrubFraction: Float,
    isLiked: Boolean,
    isMusicTrack: Boolean = false,
    showLyrics: Boolean,
    lyrics: SyncedLyrics?,
    lyricsMessage: String? = null,
    isFetchingLyrics: Boolean,
    lyricsPositionMsProvider: () -> Long = { positionMs },
    onSeekToLyricsPosition: (Long) -> Unit = {},
    onToggleLyrics: () -> Unit,
    onLikeChanged: (Boolean) -> Unit,
    onDownloadTrack: (() -> Unit)? = null,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onStartRadio: (String) -> Unit,
    onPlayPauseClick: () -> Unit,
    onFastForwardClick: () -> Unit,
    onFastRewindClick: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onClose: () -> Unit,
    onStopPlayback: () -> Unit,
    showCloseButton: Boolean = true,
    isLandscapeLayout: Boolean = false,
    onOpenListenTogether: (() -> Unit)? = null,
    listenTogetherActive: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(
                top = if (isLandscapeLayout) 8.dp else 24.dp,
                bottom = if (isLandscapeLayout) 8.dp else 24.dp,
                start = if (isLandscapeLayout) 16.dp else 24.dp,
                end = if (isLandscapeLayout) 16.dp else 24.dp
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Square artwork sized from the actual constraints. The old
        // fillMaxWidth + aspectRatio chain forced a full-width square even
        // when the landscape panel's remaining height was far smaller,
        // overflowing the slot and pushing the controls off-screen.
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val artworkSide = minOf(maxWidth, maxHeight, if (isLandscapeLayout) 420.dp else 320.dp)
            Box(
                modifier = Modifier
                    .size(artworkSide)
                    .clip(RoundedCornerShape(16.dp))
                    .shadow(8.dp)
            ) {
            if (showLyrics && isMusicTrack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    SyncedLyricsView(
                        lyrics = lyrics,
                        unavailableMessage = lyricsMessage
                            ?: "Lyrics are not available for this song.",
                        isFetching = isFetchingLyrics,
                        positionMs = positionMs,
                        isPlaying = isPlaying,
                        positionMsProvider = lyricsPositionMsProvider,
                        onSeekToPosition = onSeekToLyricsPosition,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                PodcastArtwork(
                    artworkUrl = artworkUrl,
                    contentDescription = title,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (showCloseButton) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (isMusicTrack) {
                IconButton(
                    onClick = onToggleLyrics,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lyrics,
                        contentDescription = if (showLyrics) "Show album artwork" else "Show lyrics",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (onOpenListenTogether != null) {
                IconButton(
                    onClick = onOpenListenTogether,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = if (isMusicTrack) 48.dp else 4.dp, top = 4.dp)
                        .background(if (listenTogetherActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Group,
                        contentDescription = "Listen Together",
                        tint = if (listenTogetherActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
          if (isLandscapeLayout) {
            // Single line: [download] Artist • Song [radio]. The panel is wide
            // enough for artist and title side by side, which also frees the
            // vertical space the stacked portrait layout spends on two rows.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isMusicTrack && onDownloadTrack != null) {
                    IconButton(onClick = onDownloadTrack, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download song",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                }
                if (channelName.isNotBlank()) {
                    Text(
                        text = channelName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (title.isNotBlank()) {
                        Text(
                            text = "  •  ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isMusicTrack) {
                    Spacer(modifier = Modifier.width(2.dp))
                    IconButton(
                        onClick = { onStartRadio(channelName) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radio,
                            contentDescription = "Start radio similar to $channelName",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
          } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isMusicTrack && onDownloadTrack != null) {
                    IconButton(onClick = onDownloadTrack, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download song",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = channelName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                if (isMusicTrack) {
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(onClick = { onStartRadio(channelName) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Radio,
                            contentDescription = "Start radio similar to $channelName",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
          }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SegmentedDotScrubber(
                value = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                durationSeconds = durationMs / 1000L,
                sponsorSegments = emptyList(),
                onValueChange = { frac ->
                    onScrubChange(frac)
                },
                onValueChangeFinished = {
                    onScrubEnd(scrubFraction)
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatPodcastTime(positionMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatPodcastTime(durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Spacer keeps the transport row centered; the single heart
            // toggle lives on the right (music tracks only).
            Spacer(modifier = Modifier.size(44.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPreviousTrack, modifier = Modifier.size(44.dp)) {
                    Icon(imageVector = Icons.Default.SkipPrevious, contentDescription = "Previous track", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = onFastRewindClick, modifier = Modifier.size(44.dp)) {
                    Icon(imageVector = Icons.Default.FastRewind, contentDescription = "Rewind 10 seconds", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
                }
                Surface(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onPlayPauseClick),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                IconButton(onClick = onFastForwardClick, modifier = Modifier.size(44.dp)) {
                    Icon(imageVector = Icons.Default.FastForward, contentDescription = "Fast forward 10 seconds", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = onNextTrack, modifier = Modifier.size(44.dp)) {
                    Icon(imageVector = Icons.Default.SkipNext, contentDescription = "Next track", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
                }
            }
            if (isMusicTrack) {
                IconButton(onClick = { onLikeChanged(!isLiked) }, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = if (isLiked) "Unlike" else "Like",
                        tint = if (isLiked) Color(0xFFFA243C) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(44.dp))
            }
        }
    }
}

@Composable
fun MiniPodcastBar(
    title: String,
    channelName: String,
    artworkUrl: String?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    hazeState: HazeState,
    glassStyle: HazeStyle,
    isMusicTrack: Boolean,
    isLiked: Boolean,
    onLikeChanged: (Boolean) -> Unit,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onStopPlayback: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val miniBarHeight = 64.dp
    val miniArtworkSize = 52.dp
    val morphedDockShape = androidx.compose.ui.graphics.RectangleShape

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(miniBarHeight)
            // Shared frosted-glass recipe (same as the tab bar): a solid-black
            // shadow here read as a black band above/behind the bar on the
            // music tab's dark canvas.
            .frostedGlass(
                hazeState = hazeState,
                glassStyle = glassStyle,
                shape = morphedDockShape,
                elevation = 0.dp
            )
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 4.dp)
        ) {
            PodcastArtwork(
                artworkUrl = artworkUrl,
                contentDescription = title,
                isMusicTrack = isMusicTrack,
                modifier = Modifier
                    .size(miniArtworkSize)
                    .clip(RoundedCornerShape(10.dp))
                    .background(scheme.primaryContainer)
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    color = scheme.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = channelName,
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // 1. Close (X)
                IconButton(onClick = onStopPlayback, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close player",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // 2. Previous Track
                IconButton(onClick = onPreviousTrack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous track",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // 3. Play / Pause
                IconButton(onClick = onPlayPauseClick, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }

                // 4. Next Track
                IconButton(onClick = onNextTrack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next track",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // 5. Heart (YouTube Music only): red = liked, gray = neutral.
                if (isMusicTrack) {
                    IconButton(
                        onClick = { onLikeChanged(!isLiked) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) Color(0xFFFA243C) else scheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        val progressFraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        if (progressFraction > 0f) {
            ThemedProgressBar(
                progress = progressFraction,
                isPlaying = isPlaying,
                enableGyro = true,
                activeColor = scheme.primary,
                trackColor = scheme.onSurface.copy(alpha = 0.16f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
            )
        }
    }
}

@Composable
fun PodcastArtwork(
    artworkUrl: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isMusicTrack: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val fallbackIcon = if (isMusicTrack) Icons.Default.MusicNote else Icons.Default.Podcasts
    val containerColor = scheme.primaryContainer
    val iconTint = scheme.onPrimaryContainer

    if (artworkUrl.isNullOrBlank()) {
        Box(
            modifier = modifier.background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = contentDescription,
                tint = iconTint,
                modifier = Modifier.fillMaxSize(0.5f)
            )
        }
    } else {
        AsyncImage(
            model = artworkUrl,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            placeholder = ColorPainter(containerColor),
            error = ColorPainter(containerColor),
            modifier = modifier.background(containerColor)
        )
    }
}

private class PodcastPlaybackSnapshot {
    var posMs: Long = 0L
    var durMs: Long = 0L
}

private fun formatPodcastTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

@Composable
private fun SyncedLyricsView(
    lyrics: SyncedLyrics?,
    unavailableMessage: String,
    isFetching: Boolean,
    positionMs: Long,
    isPlaying: Boolean,
    positionMsProvider: () -> Long,
    onSeekToPosition: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme

    if (isFetching) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
        }
        return
    }

    val currentLyrics = lyrics
    if (currentLyrics == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = unavailableMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(20.dp)
            )
        }
        return
    }

    if (currentLyrics.instrumental) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "Instrumental",
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurfaceVariant
            )
        }
        return
    }

    val syncedLines = currentLyrics.lines.filter { line ->
        line.text.isNotBlank() || line.words.isNotEmpty()
    }
    if (syncedLines.isEmpty()) {
        val plainLyrics = currentLyrics.plainText
        if (plainLyrics.isBlank()) {
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                Text(
                    text = unavailableMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            Text(
                text = plainLyrics,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            )
        }
        return
    }

    val updatedPositionProvider = rememberUpdatedState(positionMsProvider)
    var renderedPositionMs by remember(currentLyrics) { mutableLongStateOf(positionMs) }
    LaunchedEffect(isPlaying, updatedPositionProvider) {
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            renderedPositionMs = updatedPositionProvider.value()
                .coerceAtLeast(0L)
            delay(50L)
        }
    }
    LaunchedEffect(positionMs, isPlaying) {
        if (!isPlaying) {
            renderedPositionMs = positionMs.coerceAtLeast(0L)
        }
    }

    val activeIndex = SyncedLyricsParser.activeLineIndex(syncedLines, renderedPositionMs)
    val lyricsKey = "${currentLyrics.trackName}|${currentLyrics.artistName}|${currentLyrics.durationSeconds}"
    var wordByWord by remember(lyricsKey) { mutableStateOf(true) }
    var followLyrics by remember(lyricsKey) { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    LaunchedEffect(listState, lyricsKey) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                followLyrics = false
            }
        }
    }
    LaunchedEffect(activeIndex, followLyrics, lyricsKey) {
        if (!followLyrics || activeIndex < 0) return@LaunchedEffect
        // The LazyColumn already has half-viewport content padding, so the
        // active item starts near the middle at offset 0. A small positive
        // offset nudges it up by roughly half a line, centering the text.
        val scrollOffsetPx = with(density) { 48.dp.roundToPx() }
        listState.animateScrollToItem(activeIndex, scrollOffsetPx)
    }

    BoxWithConstraints(modifier = modifier) {
        val edgePadding = maxHeight / 2
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = edgePadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(
                items = syncedLines,
                key = { index, line -> "${line.startMs}_$index" }
            ) { index, line ->
                val isActive = index == activeIndex
                val isPast = activeIndex >= 0 && index < activeIndex
                val lineColor = when {
                    isActive -> scheme.primary
                    isPast -> scheme.onSurfaceVariant.copy(alpha = 0.62f)
                    else -> scheme.onSurfaceVariant.copy(alpha = 0.78f)
                }
                Text(
                    text = syncedLyricLineText(
                        line = line,
                        currentMs = renderedPositionMs,
                        isActive = isActive,
                        isPast = isPast,
                        wordByWord = wordByWord
                    ),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = if (isActive) 20.sp else 15.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = lineColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSeekToPosition(line.startMs) }
                        .padding(vertical = 2.dp)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
        ) {
            LyricsControlChip(
                label = "Words",
                selected = wordByWord,
                onClick = { wordByWord = !wordByWord }
            )
            if (!followLyrics) {
                LyricsControlChip(
                    label = "Resume sync",
                    selected = true,
                    onClick = { followLyrics = true }
                )
            }
        }
    }
}

@Composable
private fun LyricsControlChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) scheme.primary else scheme.surface.copy(alpha = 0.78f),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun syncedLyricLineText(
    line: SyncedLyricLine,
    currentMs: Long,
    isActive: Boolean,
    isPast: Boolean,
    wordByWord: Boolean
): androidx.compose.ui.text.AnnotatedString {
    if (!wordByWord || line.text.isBlank()) {
        return androidx.compose.ui.text.AnnotatedString(line.text)
    }

    // Real LRCLIB word timings win; estimatedWords falls back to proportional
    // timing for ordinary line-synced LRC records.
    val words = SyncedLyricsParser.estimatedWords(line)
    if (words.isEmpty()) {
        return androidx.compose.ui.text.AnnotatedString(line.text)
    }

    val scheme = MaterialTheme.colorScheme
    val activeWordIndex = when {
        isPast -> words.lastIndex
        !isActive -> -1
        else -> SyncedLyricsParser.activeWordIndex(words, currentMs)
    }
    return buildAnnotatedString {
        words.forEachIndexed { index, word ->
            val spanStyle = when {
                isPast -> SpanStyle(color = scheme.onSurfaceVariant.copy(alpha = 0.62f))
                !isActive -> SpanStyle(color = scheme.onSurfaceVariant.copy(alpha = 0.48f))
                index < activeWordIndex -> SpanStyle(color = scheme.primary)
                index == activeWordIndex -> SpanStyle(
                    color = scheme.primary,
                    background = scheme.primaryContainer
                )
                else -> SpanStyle(color = scheme.onSurfaceVariant.copy(alpha = 0.45f))
            }
            withStyle(spanStyle) {
                append(word.text)
            }
        }
    }
}
