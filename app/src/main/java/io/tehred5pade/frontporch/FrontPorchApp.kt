package io.tehred5pade.frontporch

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import io.tehred5pade.frontporch.data.download.VideoDownloadManager
import io.tehred5pade.frontporch.data.innertube.CaptionTrack
import io.tehred5pade.frontporch.data.innertube.parseCaptionTracks
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.prefs.MusicQuality
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.ryd.ReturnYouTubeDislikeClient
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.bitmapConfig
import coil3.request.crossfade
import io.tehred5pade.frontporch.util.isTvDevice

sealed interface ResolvedStream {
    data class Single(val url: String) : ResolvedStream
    data class Adaptive(val videoUrl: String, val audioUrl: String) : ResolvedStream
}

/** A resolved stream together with caption tracks and the creator's channel identity. */
data class ResolvedShortStream(
    val stream: ResolvedStream,
    val captions: List<CaptionTrack> = emptyList(),
    val channelId: String = "",
    val channelTitle: String = "",
    /** Must match the client that produced the URLs; Googlevideo CDN rejects a different UA. */
    val userAgent: String = "",
    val cookieHeader: String? = null,
    /** False when no track in the preferred language was available (only original/default audio). */
    val hasPreferredAudio: Boolean = false,
    /**
     * False when the chosen audio carried no language label at all (single
     * unlabeled original). Callers with a specific language selected should
     * then also require the title to read as that language before playing.
     */
    val audioLanguageKnown: Boolean = true
)

class FrontPorchApp : Application(), SingletonImageLoader.Factory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val isTv = context.isTvDevice()
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageHttpClient }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, if (isTv) 0.12 else 0.25)
                    .build()
            }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }
    val globalProxySelector = io.tehred5pade.frontporch.network.DynamicProxySelector()

    val okHttpClient = OkHttpClient.Builder()
        .proxySelector(globalProxySelector)
        .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
        // Parallel ranged chunk downloads issue several requests to the same media host at
        // once. OkHttp's default dispatcher allows only 5 per host, which would queue them.
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 24
        })
        .connectTimeout(15, TimeUnit.SECONDS)
        // Podcast episodes can be long (30+ minutes); keep generous read/write windows so
        // background downloads of new episodes don't die on the previous short timeouts.
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    /**
     * Short-lived API calls (YouTube search, thumbnails, Gemini) use their own client so a
     * stalled request can never occupy the long-lived media/download connections below.
     */
    val apiHttpClient = OkHttpClient.Builder()
        .proxySelector(globalProxySelector)
        .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 4
        })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    /**
     * Thumbnails, avatars, and other artwork. Image requests are cheap but numerous, so they
     * get their own pool and hard deadline. Sharing the media client made a single stalled
     * image download hold a connection for up to five minutes.
     */
    val imageHttpClient = OkHttpClient.Builder()
        .proxySelector(globalProxySelector)
        .connectionPool(ConnectionPool(12, 2, TimeUnit.MINUTES))
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 8
        })
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    var cachedVisitorData: String? = null

    val returnYouTubeDislikeClient: ReturnYouTubeDislikeClient by lazy {
        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull().orEmpty()
        ReturnYouTubeDislikeClient(
            okHttpClient = apiHttpClient,
            preferences = getSharedPreferences("return_youtube_dislike", MODE_PRIVATE),
            clientVersion = versionName
        )
    }

    val downloadManager by lazy {
        VideoDownloadManager(
            context = applicationContext,
            okHttpClient = okHttpClient,
            dao = FrontPorchDatabase.getDatabase(applicationContext).downloadedVideoDao()
        )
    }

    override fun onCreate() {
        super.onCreate()
        InnertubeVersions.init(this)
        runCatching { downloadManager.ensureNewPipeInitialized() }
        // Clearing on every TV launch forces every poster/thumbnail back onto the network.
        // Only drop the memory cache when the app version actually changed.
        runCatching {
            val prefs = getSharedPreferences("frontporch_app", MODE_PRIVATE)
            val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }.getOrDefault("")
            if (prefs.getString("image_cache_version", null) != version) {
                SingletonImageLoader.get(this).memoryCache?.clear()
                prefs.edit().putString("image_cache_version", version).apply()
            }
        }

        // One-time tab migrations (flag-guarded; safe on every launch).
        appScope.launch {
            runCatching {
                io.tehred5pade.frontporch.data.prefs.UserSettingsRepository(applicationContext)
                    .addMusicDownloadsTabIfMissing()
            }
        }

        // Auto-create OPML file on launch if missing
        appScope.launch {
            val feedGenerator = io.tehred5pade.frontporch.subscriptions.SubscriptionFeedGenerator(applicationContext)
            if (!feedGenerator.getOpmlFile().exists()) {
                val db = FrontPorchDatabase.getDatabase(applicationContext)
                val subs = db.subscriptionsDao().getAllOnce()
                if (subs.isNotEmpty()) {
                    feedGenerator.updateOnDeviceOpmlFeed(
                        channels = subs.map { io.tehred5pade.frontporch.subscriptions.ChannelSyncMeta(it.channelId, it.name) },
                        notifyUser = false
                    )
                }
            }
        }
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val stackTrace = throwable.stackTraceToString()
            Log.e("FRONTPORCH_CRASH", stackTrace)
            runCatching {
                File(filesDir, "last_crash.txt").writeText(stackTrace)
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}

private fun Context.activeNetworkCapabilities(): NetworkCapabilities? {
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val network = manager?.activeNetwork ?: return null
    return manager.getNetworkCapabilities(network)
}

private fun Context.isUnmeteredConnection(): Boolean {
    val capabilities = activeNetworkCapabilities()
    return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true ||
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
}

private data class AutoStreamQuality(val maxHeight: Int, val targetFps: Int)

/**
 * Auto is stream-only. It starts from the current link's estimated downstream bandwidth and
 * picks a lower resolution/frame rate when the connection is slow so playback can continue
 * instead of buffering on a high-bitrate variant. Unknown/zero bandwidth keeps the best cap.
 */
private fun Context.autoStreamQuality(allowHighRes: Boolean): AutoStreamQuality {
    val kbps = activeNetworkCapabilities()?.getLinkDownstreamBandwidthKbps() ?: 0
    val (preferredHeight, preferredFps) = when {
        kbps <= 0 -> if (allowHighRes) 4320 to 0 else 1080 to 0
        kbps < 1_000 -> 240 to 30
        kbps < 2_000 -> 360 to 30
        kbps < 4_000 -> 480 to 30
        kbps < 8_000 -> 720 to 30
        kbps < 20_000 -> 1080 to 0
        kbps < 45_000 -> 1440 to 60
        else -> 2160 to 60
    }
    val maxHeight = if (allowHighRes) preferredHeight else minOf(preferredHeight, 1080)
    val targetFps = if (maxHeight < 720 && preferredFps == 0) 30 else preferredFps
    return AutoStreamQuality(maxHeight, targetFps)
}

/** Caps Shorts stream resolution to what the current connection can handle. */
fun Context.currentStreamMaxHeight(settings: UserSettings): Int {
    val configured = if (isUnmeteredConnection()) {
        settings.wifiStreamMaxHeight
    } else {
        settings.mobileStreamMaxHeight
    }
    // Height 0 is the stream-only Auto option.
    if (configured <= 0) return autoStreamQuality(settings.allowHighResContent).maxHeight
    return if (settings.allowHighResContent) configured else minOf(configured, 1080)
}

/** Whether the Settings stream quality for the current connection is Auto. */
fun Context.isStreamQualityAuto(settings: UserSettings): Boolean =
    if (isUnmeteredConnection()) settings.wifiStreamMaxHeight <= 0
    else settings.mobileStreamMaxHeight <= 0

/** Preferred frame rate for Shorts on the current connection (0 means no explicit preference). */
fun Context.currentStreamTargetFps(settings: UserSettings): Int {
    val configuredHeight = if (isUnmeteredConnection()) {
        settings.wifiStreamMaxHeight
    } else {
        settings.mobileStreamMaxHeight
    }
    if (configuredHeight <= 0) return autoStreamQuality(settings.allowHighResContent).targetFps
    return if (isUnmeteredConnection()) settings.wifiStreamTargetFps else settings.mobileStreamTargetFps
}

/** YouTube Music audio quality for the current connection (separate Wi-Fi / mobile choices). */
fun Context.currentMusicStreamingQuality(settings: UserSettings): MusicQuality =
    if (isUnmeteredConnection()) settings.wifiMusicQuality else settings.mobileMusicQuality

fun Context.currentMusicDownloadQuality(settings: UserSettings): MusicQuality =
    if (isUnmeteredConnection()) settings.wifiMusicDownloadQuality else settings.mobileMusicDownloadQuality

fun Context.currentMusicQuality(settings: UserSettings): MusicQuality = currentMusicStreamingQuality(settings)

/**
 * Caps downloads to the quality the user chose in Settings for the current connection.
 * Wi-Fi / Ethernet (or any unmetered connection) uses the high cap; cellular uses the mobile cap.
 */
fun Context.currentDownloadMaxHeight(settings: UserSettings): Int {
    val configured = if (isUnmeteredConnection()) {
        settings.wifiDownloadMaxHeight
    } else {
        settings.mobileDownloadMaxHeight
    }
    val safe = if (configured <= 0) 1080 else configured
    return if (settings.allowHighResContent) safe else minOf(safe, 1080)
}

/** Download FPS follows the Settings dropdown; Auto is never part of the download options. */
fun Context.currentDownloadTargetFps(settings: UserSettings): Int {
    val configuredHeight = if (isUnmeteredConnection()) {
        settings.wifiDownloadMaxHeight
    } else {
        settings.mobileDownloadMaxHeight
    }
    if (configuredHeight <= 0) return 0
    return if (isUnmeteredConnection()) settings.wifiDownloadTargetFps else settings.mobileDownloadTargetFps
}

suspend fun fetchVisitorData(okHttpClient: OkHttpClient): String? = withContext(Dispatchers.IO) {
    runCatching {
        val body = """{"context":{"client":{"clientName":"ANDROID_VR","clientVersion":"${InnertubeVersions.vr}"}}}"""
            .toRequestBody("application/json".toMediaType())

        val req = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
            .header("X-YouTube-Client-Name", "28")
            .header("X-YouTube-Client-Version", InnertubeVersions.vr)
            .post(body)
            .build()

        val json = JSONObject(okHttpClient.newCall(req).execute().body?.string() ?: "")
        json.optJSONObject("responseContext")?.optString("visitorData")?.ifEmpty { null }
    }.getOrNull()
}

/**
 * ExoPlayer already applies the user's preferred audio language through
 * `trackSelectionParameters`. Rejecting an otherwise playable Short here just because
 * YouTube labels its audio tracks differently was a frequent cause of shorts failing to
 * load and being auto-skipped, so resolution never fails on language metadata alone.
 */
private fun hasMatchingAudioTrack(root: JSONObject, preferredAudioLanguage: String): Boolean = true

/**
 * Dispatcher for Shorts stream resolution (player POSTs, playability probes,
 * Invidious lookups). Deliberately separate from the shared API client's
 * dispatcher (4 requests/host): at swipe time, feed gathering, audio-pivot and
 * identity lookups could otherwise occupy every youtubei slot ahead of the
 * resolve that gates first frame. Connection pool is still shared.
 */
val shortsResolveDispatcher: okhttp3.Dispatcher = okhttp3.Dispatcher().apply {
    maxRequests = 32
    maxRequestsPerHost = 16
}

@Volatile
private var cachedPlayerVisitorData: String? = null
@Volatile
private var cachedPlayerCookie: String? = null

@Volatile
private var playerSessionFetchedAtMs: Long = 0L

// When the sw.js_data session fetch fails we used to retry it on EVERY Short
// resolve, re-paying up to the 7s call timeout per Short for the whole
// session. Remember the failure briefly instead: fall back to the static
// token without touching the network until the cooldown passes.
@Volatile
private var playerSessionFailedAtMs: Long = 0L
private const val PLAYER_SESSION_FAILURE_COOLDOWN_MS = 60_000L
private const val PLAYER_SESSION_TTL_MS = 15 * 60_000L

// Last-resort token if the sw.js_data fetch below fails. It was previously the
// *initial* cached value, which meant the real session fetch never ran and every
// resolve used a stale token minted in a different session/IP — a routine source
// of LOGIN_REQUIRED / bot-gate failures (and the slow fallback cascade after them).
private const val FALLBACK_PLAYER_VISITOR = "CgtCbGR2Rnl3QkVFRSICLUgA"

/**
 * The plain ANDROID_VR visitor_id token is routinely bot-gated by the player endpoint. The
 * normal video player uses a browser-equivalent visitorData plus VISITOR_INFO1_LIVE cookie
 * from sw.js_data; Shorts must use the same session or every player request is rejected.
 */
/** Currently cached player session (visitor id + cookie) WITHOUT any network
 *  fetch. Returns nulls until [fetchPlayerSession] has run once. Safe to call
 *  from request interceptors on background threads. */
internal fun cachedPlayerSession(): Pair<String?, String?> =
    cachedPlayerVisitorData to cachedPlayerCookie

internal fun fetchPlayerSession(okHttpClient: OkHttpClient): Pair<String?, String?> {
    val cachedVisitor = cachedPlayerVisitorData
    if (cachedVisitor != null &&
        System.currentTimeMillis() - playerSessionFetchedAtMs < PLAYER_SESSION_TTL_MS
    ) {
        return cachedVisitor to cachedPlayerCookie
    }
    val failedAt = playerSessionFailedAtMs
    if (failedAt > 0L && System.currentTimeMillis() - failedAt < PLAYER_SESSION_FAILURE_COOLDOWN_MS) {
        return (cachedPlayerVisitorData ?: FALLBACK_PLAYER_VISITOR) to cachedPlayerCookie
    }
    val result = runCatching {
        val request = okhttp3.Request.Builder()
            .url("https://www.youtube.com/sw.js_data")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            .header("Accept", "*/*")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty().removePrefix(")]}'")
            val cookie = resp.headers("Set-Cookie")
                .joinToString("; ") { it.substringBefore(";") }
                .ifBlank { null }
            val visitor = Regex("""(Cgt[a-zA-Z0-9_-]{10,})""").find(raw)?.groupValues?.getOrNull(1)
            if (!visitor.isNullOrBlank()) {
                cachedPlayerVisitorData = visitor
                cachedPlayerCookie = cookie
                playerSessionFetchedAtMs = System.currentTimeMillis()
                visitor to cookie
            } else {
                FALLBACK_PLAYER_VISITOR to cookie
            }
        }
    }.getOrDefault(FALLBACK_PLAYER_VISITOR to null)
    if (cachedPlayerVisitorData == null || playerSessionFetchedAtMs == 0L) {
        playerSessionFailedAtMs = System.currentTimeMillis()
    } else {
        playerSessionFailedAtMs = 0L
    }
    return result
}

/**
 * Drops the cached player session so the next fetch refetches it. Called
 * after googlevideo 403s, which usually mean the cached visitor/cookie pair
 * has gone stale; without this every load in the process keeps failing
 * with the same bad headers.
 */
internal fun invalidatePlayerSession() {
    cachedPlayerVisitorData = null
    cachedPlayerCookie = null
    playerSessionFetchedAtMs = 0L
    playerSessionFailedAtMs = 0L
}

/**
 * Checks an HLS master playlist's audio renditions for the preferred language.
 * Returns (hasPreferred, languageKnown): when the manifest cannot be read or
 * has no labeled renditions, hasPreferred is true (do not hide on an infra
 * miss — the same "unlabeled original" rule the adaptive path uses) and
 * languageKnown is false so callers can fall back to the title-language check.
 * Returns false for hasPreferred only when labeled renditions exist and none match.
 */
private fun hlsAudioLanguageInfo(
    manifestUrl: String,
    client: OkHttpClient,
    userAgent: String,
    preferredAudioLanguage: String
): Pair<Boolean, Boolean> {
    val bounded = client.newBuilder()
        .callTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    val body = runCatching {
        bounded.newCall(
            okhttp3.Request.Builder()
                .url(manifestUrl)
                .header("User-Agent", userAgent)
                .get()
                .build()
        ).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull() ?: return true to false
    val audioLanguages = Regex("""LANGUAGE="([^"]+)"""").findAll(body)
        .map { it.groupValues.getOrNull(1).orEmpty() }
        .filter { it.isNotBlank() }
        .toList()
    if (audioLanguages.isEmpty()) return true to false
    val hasPreferred = audioLanguages.any { language ->
        AudioLanguageMatcher.matches(preferredAudioLanguage, language, null)
    }
    return hasPreferred to true
}

suspend fun resolveShortStream(
    okHttpClient: OkHttpClient,
    videoId: String,
    visitorData: String?,
    maxHeight: Int = 1080,
    preferredAudioLanguage: String = "en",
    targetFps: Int = 0
): Result<ResolvedShortStream> = withContext(Dispatchers.IO) {
    val hlCode = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) {
        preferredAudioLanguage.lowercase()
    } else {
        "en"
    }

    // Shorts must start quickly. A dead/bot-gated client should fail in a couple of seconds
    // instead of holding the shared API client's 20s call timeout. Resolution also runs
    // on its own dispatcher (see shortsResolveDispatcher) so feed/browse/pivot traffic
    // sharing the API client's 4-per-host budget cannot queue ahead of player requests.
    val playerClient = okHttpClient.newBuilder()
        .dispatcher(shortsResolveDispatcher)
        .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    // VR first: measured on-device, it is currently the only client returning
    // playable formats for Shorts (ANDROID/iOS/TV fail fast on every resolve),
    // so trying it last wasted ~300ms of doomed POSTs per Short. Its remaining
    // weakness — playability-stage 403s on a minority of URLs — is covered by
    // standby repair + Invidious recovery in ShortsScreen.
    val clients = listOf(
        Triple("ANDROID_VR", InnertubeVersions.vr, "28") to "com.google.android.apps.youtube.vr.oculus/${InnertubeVersions.vr} (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        Triple("IOS", InnertubeVersions.ios, "5") to "com.google.ios.youtube/${InnertubeVersions.ios} (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        Triple("ANDROID", InnertubeVersions.android, "3") to "com.google.android.youtube/${InnertubeVersions.android} (Linux; U; Android 14; en_US; Pixel 8 Build/UQ1A.240205.004; gzip)",
        Triple("TVHTML5", InnertubeVersions.tv, "7") to "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"
    )

    // Same browser-equivalent session the long-form player uses; the old visitor_id token
    // alone is what produced UNPLAYABLE / "not a bot" responses for every Short.
    val (sessionVisitor, sessionCookie) = fetchPlayerSession(playerClient)
    val activeVisitor = sessionVisitor ?: visitorData

    var lastError = "Unknown error"

    for ((clientInfo, userAgent) in clients) {
        val (clientName, clientVersion, clientId) = clientInfo
        lastError = "$clientName: no playable stream"
        val visitorField = if (!activeVisitor.isNullOrBlank()) """"visitorData": "$activeVisitor",""" else ""
        val sdkField = if (clientName == "ANDROID") """"androidSdkVersion": 35,""" else ""
        val deviceField = when (clientName) {
            "IOS" -> """"deviceMake": "Apple","deviceModel": "iPhone16,2","osName": "iPhone","osVersion": "18.3.2.22D82","""
            "ANDROID_VR" -> """"deviceMake": "Oculus","deviceModel": "Quest 3","osName": "Android","osVersion": "12L","""
            else -> ""
        }

        val jsonBody = """
            {
              "videoId": "$videoId",
              "contentCheckOk": true,
              "racyCheckOk": true,
              "context": {
                "client": {
                  $visitorField
                  $deviceField
                  $sdkField
                  "clientName": "$clientName",
                  "clientVersion": "$clientVersion",
                  "hl": "$hlCode",
                  "gl": "US"
                }
              }
            }
        """.trimIndent()

        val request = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", userAgent)
            .header("X-YouTube-Client-Name", clientId)
            .header("X-YouTube-Client-Version", clientVersion)
            .apply {
                if (!activeVisitor.isNullOrBlank()) header("X-Goog-Visitor-Id", activeVisitor)
                if (!sessionCookie.isNullOrBlank()) header("Cookie", sessionCookie)
            }
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .build()

        val response = runCatching { playerClient.newCall(request).execute() }.getOrNull()
        if (response == null) {
            lastError = "$clientName: request failed"
            continue
        }
        val responseText = response.use { resp ->
            if (resp.isSuccessful) {
                resp.body?.string()
            } else {
                lastError = "$clientName: HTTP ${resp.code}"
                null
            }
        }
        if (responseText.isNullOrBlank()) continue

        // Error bodies are often HTML; parsing one outside runCatching aborted the resolver
        // before the remaining clients could answer.
        val root = runCatching { JSONObject(responseText) }.getOrNull()
        if (root == null) {
            lastError = "$clientName: non-JSON response"
            continue
        }
        val captions = parseCaptionTracks(root)

        val videoDetails = root.optJSONObject("videoDetails")
        val lengthSeconds = videoDetails
            ?.optString("lengthSeconds")
            ?.toIntOrNull() ?: 0
        val resolvedChannelId = videoDetails?.optString("channelId").orEmpty()
        val resolvedChannelTitle = videoDetails?.optString("author").orEmpty()

        if (lengthSeconds > 185) {
            lastError = "$clientName: skipped long video (${lengthSeconds}s)"
            continue
        }

        val hasAiDisclosure = responseText.contains("\"containsAiContent\":true") ||
            responseText.contains("Altered or synthetic content", ignoreCase = true)

        if (hasAiDisclosure) {
            lastError = "$clientName: AI-disclosed video"
            continue
        }

        if (!hasMatchingAudioTrack(root, preferredAudioLanguage)) {
            lastError = "$clientName: no matching language ($preferredAudioLanguage)"
            continue
        }

        val streamingData = root.optJSONObject("streamingData")
        // Frame rate is only a tie-breaker at the chosen height; it never drops a higher
        // resolution just because a lower one has the preferred frame rate. An explicit 30fps
        // preference (including Auto on a slow link) wins ties over 60fps when both exist.
        fun frameRateScore(fps: Int): Int {
            val isHighFps = fps >= 55
            return when {
                targetFps >= 55 -> if (isHighFps) 2 else 1
                targetFps in 1..54 -> if (isHighFps) 0 else 1
                else -> if (isHighFps) 1 else 0
            }
        }

        val preferSpecificAudio = !AudioLanguageMatcher.isAuto(preferredAudioLanguage)

        if (streamingData != null) {
            var bestMuxedUrl: String? = null
            var bestMuxedHeight = 0
            var hasLabeledMatchingAudio = false
            var hasLabeledNonMatchingAudio = false
            // 1. Scan muxed progressive formats. The muxed fast return happens
            //    after the adaptive scan below: a muxed stream carries only the
            //    original audio, so it is only safe for a specific-language
            //    preference when no labeled audio track contradicts it.
            val formats = streamingData.optJSONArray("formats")
            if (formats != null) {
                var bestMuxedFpsScore = -1
                for (i in 0 until formats.length()) {
                    val format = formats.optJSONObject(i) ?: continue
                    val url = format.optString("url").ifEmpty { continue }
                    val height = format.optInt("height", 0)
                    val fpsScore = frameRateScore(format.optInt("fps", 30))
                    if (height in 1..maxHeight &&
                        (height > bestMuxedHeight ||
                            (height == bestMuxedHeight && fpsScore > bestMuxedFpsScore))
                    ) {
                        bestMuxedHeight = height
                        bestMuxedFpsScore = fpsScore
                        bestMuxedUrl = url
                    }
                }
            }

            // 2. Adaptive formats (standard for ANDROID_VR & Shorts), capped for this connection.
            val adaptive = streamingData.optJSONArray("adaptiveFormats")
            if (adaptive != null) {
                var bestVideoUrl: String? = null
                var bestVideoHeight = 0
                var bestVideoFpsScore = -1
                var smallestVideoUrl: String? = null
                var smallestVideoRank = Int.MAX_VALUE

                var bestAudioUrl: String? = null
                var bestAudioScore = -1
                var bestAudioBitrate = -1
                var bestAudioUnlabeled = false

                for (i in 0 until adaptive.length()) {
                    val item = adaptive.optJSONObject(i) ?: continue
                    val url = item.optString("url").ifEmpty { continue }
                    val mime = item.optString("mimeType")

                    if (mime.startsWith("video/") && !mime.contains("av01")) {
                        val height = item.optInt("height", 0)
                        val fpsScore = frameRateScore(item.optInt("fps", 30))
                        // AVC first, but accept VP9/WebM when YouTube has no AVC variant.
                        val codecScore = if (mime.contains("avc1")) 1 else 0
                        val rank = codecScore * 1_000_000 + height
                        if (height in 1..maxHeight &&
                            (rank > bestVideoHeight ||
                                (rank == bestVideoHeight && fpsScore > bestVideoFpsScore))
                        ) {
                            bestVideoHeight = rank
                            bestVideoFpsScore = fpsScore
                            bestVideoUrl = url
                        }
                        val smallestRank = codecScore * 1_000_000 + height
                        if (height > 0 && smallestRank < smallestVideoRank) {
                            smallestVideoRank = smallestRank
                            smallestVideoUrl = url
                        }
                    } else if (mime.startsWith("audio/")) {
                        val bitrate = item.optInt("bitrate", 0)
                        val audioTrack = item.optJSONObject("audioTrack")
                        val isDefault = audioTrack == null || audioTrack.optBoolean("audioIsDefault", false)
                        val score = AudioLanguageMatcher.score(
                            preferred = preferredAudioLanguage,
                            trackId = audioTrack?.optString("id"),
                            trackName = audioTrack?.optString("displayName"),
                            isOriginalType = isDefault,
                            isDefault = isDefault
                        )
                        val labeled = !audioTrack?.optString("id").isNullOrBlank() ||
                            !audioTrack?.optString("displayName").isNullOrBlank()
                        if (labeled) {
                            if (score >= 3) hasLabeledMatchingAudio = true else hasLabeledNonMatchingAudio = true
                        }

                        if (score > bestAudioScore ||
                            (score == bestAudioScore && bitrate > bestAudioBitrate)
                        ) {
                            bestAudioScore = score
                            bestAudioBitrate = bitrate
                            bestAudioUrl = url
                            // No audioTrack metadata at all (common for single-track
                            // originals): the language is unknown, not "not English".
                            bestAudioUnlabeled = audioTrack?.optString("id").isNullOrBlank() &&
                                audioTrack?.optString("displayName").isNullOrBlank()
                        }
                    }
                }

                // Fast path: a 720p+ muxed stream needs one loader instead of a
                // merged pair and starts sooner. Safe for a specific-language
                // preference only when no labeled audio track contradicts it
                // (muxed carries the original audio, which is the single track
                // every labeled rendition matched, or there are no labels).
                if (bestMuxedUrl != null && bestMuxedHeight >= 720 &&
                    (!preferSpecificAudio || !hasLabeledNonMatchingAudio)
                ) {
                    return@withContext Result.success(ResolvedShortStream(
                        ResolvedStream.Single(bestMuxedUrl),
                        captions,
                        resolvedChannelId,
                        resolvedChannelTitle,
                        userAgent,
                        sessionCookie,
                        hasPreferredAudio = true,
                        audioLanguageKnown = !preferSpecificAudio || hasLabeledMatchingAudio
                    ))
                }

                // If nothing fits the cap, take the smallest available variant rather than dropping the Short.
                val videoUrl = bestVideoUrl ?: smallestVideoUrl
                if (videoUrl != null && bestAudioUrl != null) {
                    return@withContext Result.success(ResolvedShortStream(
                        ResolvedStream.Adaptive(videoUrl, bestAudioUrl),
                        captions,
                        resolvedChannelId,
                        resolvedChannelTitle,
                        userAgent,
                        sessionCookie,
                        // Unlabeled originals count as acceptable: rejecting them
                        // blocked most single-track Shorts as "no <lang> track"
                        // even when the creator's original audio was the
                        // preferred language. Labeled non-matching tracks (score
                        // 2 with metadata) still report false and are skipped.
                        hasPreferredAudio = bestAudioScore >= 3 || bestAudioUnlabeled,
                        audioLanguageKnown = !bestAudioUnlabeled
                    ))
                }
            }

            // No adaptiveFormats at all: the muxed-safe check from the adaptive
            // scan cannot have run, and with no audio metadata to contradict
            // the selected language a 720p+ muxed stream is still the fast path.
            if (adaptive == null && bestMuxedUrl != null && bestMuxedHeight >= 720 &&
                (!preferSpecificAudio || !hasLabeledNonMatchingAudio)
            ) {
                return@withContext Result.success(ResolvedShortStream(
                    ResolvedStream.Single(bestMuxedUrl),
                    captions,
                    resolvedChannelId,
                    resolvedChannelTitle,
                    userAgent,
                    sessionCookie,
                    hasPreferredAudio = true,
                    audioLanguageKnown = !preferSpecificAudio || hasLabeledMatchingAudio
                ))
            }

            // 3. HLS manifest last (IOS client); adaptive bitrate handles slow links, but the
            //    extra manifest round-trip delays first frame when a direct URL is available.
            val hls = streamingData.optString("hlsManifestUrl")
            if (hls.isNotEmpty()) {
                // An HLS master playlist may carry only a non-preferred audio
                // rendition. Claiming preferred unconditionally let such Shorts
                // through the language gate with the wrong-language audio.
                // ExoPlayer still picks the preferred rendition itself when one
                // exists; this only decides whether the Short passes the gate.
                val (hasPreferred, audioKnown) = if (!preferSpecificAudio) {
                    true to true
                } else {
                    hlsAudioLanguageInfo(hls, playerClient, userAgent, preferredAudioLanguage)
                }
                return@withContext Result.success(ResolvedShortStream(ResolvedStream.Single(hls), captions, resolvedChannelId, resolvedChannelTitle, userAgent, sessionCookie, hasPreferredAudio = hasPreferred, audioLanguageKnown = audioKnown))
            }

            // A specific dub was requested and no adaptive pair was available: a muxed
            // stream still beats dropping playback, even though it carries original audio.
            if (bestMuxedUrl != null) {
                // Muxed formats are original-audio-only. When a specific
                // language is required they don't satisfy it (the caller skips
                // the Short); in auto mode they are the default audio. (The
                // adaptive path above is where unlabeled originals pass: a dub,
                // when one exists, is labeled and wins the scoring there.)
                return@withContext Result.success(ResolvedShortStream(ResolvedStream.Single(bestMuxedUrl), captions, resolvedChannelId, resolvedChannelTitle, userAgent, sessionCookie, hasPreferredAudio = !preferSpecificAudio, audioLanguageKnown = false))
            }
        }

        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status").orEmpty()
        val reason = playability?.optString("reason").orEmpty()
        lastError = if (status.equals("OK", ignoreCase = true) || status.isBlank()) {
            "$clientName: no direct stream URL"
        } else {
            "$clientName: $status: $reason"
        }
    }

    Result.failure(Exception(lastError))
}

/**
 * Lightweight player-metadata lookup used to recover the creator of a Short whose search
 * result omitted it. Unlike [resolveShortStream] this does not need any playable stream, so it
 * also works for old liked Shorts that are no longer available for playback.
 */
suspend fun resolveShortChannelIdentity(
    okHttpClient: OkHttpClient,
    videoId: String,
    visitorData: String? = null
): Pair<String, String>? = withContext(Dispatchers.IO) {
    if (videoId.isBlank()) return@withContext null

    val clientName = "IOS"
    val clientVersion = InnertubeVersions.ios
    val userAgent = "com.google.ios.youtube/$clientVersion (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    val visitorField = if (visitorData.isNullOrBlank()) "" else "\"visitorData\": \"$visitorData\","
    val body = """
        {
          "videoId": "$videoId",
          "context": {
            "client": {
              $visitorField
              "clientName": "$clientName",
              "clientVersion": "$clientVersion",
              "hl": "en",
              "gl": "US"
            }
          }
        }
    """.trimIndent()

    runCatching {
        val request = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", userAgent)
            .header("X-YouTube-Client-Name", "5")
            .header("X-YouTube-Client-Version", clientVersion)
            .apply { if (!visitorData.isNullOrBlank()) header("X-Goog-Visitor-Id", visitorData) }
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val text = okHttpClient.newCall(request).execute().use { it.body?.string().orEmpty() }
        val details = JSONObject(text).optJSONObject("videoDetails") ?: return@runCatching null
        val channelId = details.optString("channelId")
        val author = details.optString("author")
        if (channelId.isBlank()) null else channelId to author
    }.getOrNull()
}
