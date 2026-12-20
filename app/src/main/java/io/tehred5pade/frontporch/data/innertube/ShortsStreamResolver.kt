package io.tehred5pade.frontporch.data.innertube

import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.ResolvedShortStream
import io.tehred5pade.frontporch.ResolvedStream
import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import io.tehred5pade.frontporch.resolveShortChannelIdentity
import io.tehred5pade.frontporch.resolveShortStream
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import io.tehred5pade.frontporch.shortsResolveDispatcher
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val INVIDIOUS_INSTANCES_URL = "https://api.invidious.io/instances.json?sort_by=health"
// local=true makes Invidious return URLs proxied through its own host. Direct googlevideo URLs
// from an instance are bound to that server's IP and return HTTP 403 when played on the device.
private const val INVIDIOUS_LOCAL_API = "?local=true"
private const val INVIDIOUS_UA = "FrontPorch/1.0 (Android Shorts player)"
private const val INVIDIOUS_CACHE_MS = 6L * 60L * 60L * 1000L
private const val MAX_IDENTITY_HOSTS = 4

// A known API-enabled instance is seeded so the first Short does not have to wait for the
// instance directory before playback can start.
private val DEFAULT_INVIDIOUS_HOSTS = listOf("https://yt.chocolatemoo53.com")

@Volatile
private var cachedInvidiousHosts: List<String> = emptyList()

@Volatile
private var invidiousHostsFetchedAt: Long = 0L

@Volatile
private var preferredInvidiousHost: String? = null

private val invidiousDiscoveryInFlight = AtomicBoolean(false)
private val invidiousDiscoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

// Direct-resolve circuit breaker. When the direct player cascade keeps failing
// (bot-gate regime), every Short pays up to three sequential player POSTs
// before falling back to Invidious. After a run of consecutive direct failures,
// skip straight to Invidious for a cooldown window; a direct success resets
// the counter, and if the proxy also fails during cooldown one direct attempt
// still runs as a last resort. Invidious hosts are independent servers, so
// racing a handful of them does not add YouTube bot-gate pressure.
private const val DIRECT_FAILURE_THRESHOLD = 2
private const val DIRECT_FAILURE_COOLDOWN_MS = 60_000L
private const val MAX_RACED_INVIDIOUS_HOSTS = 5

private val directOutcomeLock = Any()
private var directConsecutiveFailures = 0

@Volatile
private var directCooldownUntilMs: Long = 0L

private fun recordDirectSuccess() {
    synchronized(directOutcomeLock) {
        directConsecutiveFailures = 0
        directCooldownUntilMs = 0L
    }
}

private val fallbackCheckScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Fire-and-forget refresh of Innertube fallback client versions after a direct
 * bot-gate failure. The checker is throttled (12h) and single-flight internally,
 * so calling this on every direct failure is cheap.
 */
private fun launchFallbackVersionCheck(app: FrontPorchApp) {
    fallbackCheckScope.launch {
        runCatching {
            InnertubeVersions.checkForUpdates(app, app.apiHttpClient, force = false)
        }
    }
}

private fun recordDirectFailure(nowMs: Long) {
    synchronized(directOutcomeLock) {
        directConsecutiveFailures++
        if (directConsecutiveFailures >= DIRECT_FAILURE_THRESHOLD) {
            directCooldownUntilMs = nowMs + DIRECT_FAILURE_COOLDOWN_MS
            directConsecutiveFailures = 0
        }
    }
}

/**
 * Resolves a Short without depending on YouTube's direct player endpoint.
 *
 * The `youtubei/v1/player` API currently answers every client with either LOGIN_REQUIRED
 * ("Sign in to confirm you're not a bot") or UNPLAYABLE, which made the Shorts feed skip every
 * video. Public Invidious instances fetch the same video from their own session and return the
 * resulting Googlevideo URLs, so ExoPlayer can keep the existing Shorts pager and playback code.
 */
suspend fun resolveShortStreamForPlayback(
    app: FrontPorchApp,
    videoId: String,
    visitorData: String?,
    maxHeight: Int,
    preferredAudioLanguage: String,
    targetFps: Int,
    /** After a CDN 403 the direct URLs are known to be unusable; go straight to the proxy. */
    forceInvidious: Boolean = false
): Result<ResolvedShortStream> = withContext(Dispatchers.IO) {
    val startedMs = System.currentTimeMillis()
    fun logResolve(path: String, kind: String = "") {
        android.util.Log.d(
            "FRONTPORCH_SHORTS",
            "shorts resolve $videoId ${System.currentTimeMillis() - startedMs}ms path=$path$kind"
        )
    }
    fun streamKind(result: Result<ResolvedShortStream>): String {
        val resolved = result.getOrNull() ?: return ""
        val kind = when (resolved.stream) {
            is ResolvedStream.Single -> "single"
            is ResolvedStream.Adaptive -> "adaptive"
        }
        val client = when {
            resolved.userAgent.contains("oculus") -> "vr"
            resolved.userAgent.contains("ios.youtube") -> "ios"
            resolved.userAgent.contains("Cobalt") -> "tv"
            else -> "android"
        }
        return "/$kind-$client"
    }
    suspend fun tryDirect(): Result<ResolvedShortStream>? {
        val direct = resolveShortStream(
            app.apiHttpClient,
            videoId,
            visitorData,
            maxHeight,
            preferredAudioLanguage,
            targetFps
        )
        val stream = direct.getOrNull()
        // A resolved URL can still 403 on the device (IP/session bound). Verify
        // single streams with a cheap 1-byte probe before handing them to
        // ExoPlayer; that avoids a failed playback plus a slow re-resolve after
        // the player reports the error. Adaptive pairs skip the probe: the
        // player error recovery already covers dead pairs, and the probe's
        // extra round trips were pure latency on the common success path
        // (probes also passed URLs that then 403'd in playback).
        val playable = stream != null &&
            (stream.stream is ResolvedStream.Adaptive ||
                directStreamIsPlayable(stream, app.apiHttpClient))
        return if (playable) {
            recordDirectSuccess()
            direct
        } else {
            recordDirectFailure(System.currentTimeMillis())
            null
        }
    }

    val directCoolingDown = !forceInvidious && System.currentTimeMillis() < directCooldownUntilMs
    if (!forceInvidious && !directCoolingDown) {
        val directResult = tryDirect()
        if (directResult != null) {
            logResolve("direct", streamKind(directResult))
            return@withContext directResult
        }
        // Direct cascade failed (typically bot-gate on stale clients): refresh
        // fallback versions in the background so later resolves use current ones.
        launchFallbackVersionCheck(app)
    }

    val proxied = resolveShortStreamViaInvidious(app.apiHttpClient, videoId, maxHeight, targetFps, preferredAudioLanguage)
    if (proxied.isSuccess) {
        logResolve(if (directCoolingDown) "invidious(cooldown)" else "invidious", streamKind(proxied))
        return@withContext proxied
    }

    // Direct was skipped for cooldown and the proxy failed too: one direct
    // attempt as a last resort before giving up on this Short.
    if (directCoolingDown) {
        tryDirect()?.let {
            logResolve("directRetry", streamKind(it))
            return@withContext it
        }
        launchFallbackVersionCheck(app)
    }
    logResolve("fail")

    val directError = when {
        forceInvidious -> "skipped (CDN 403)"
        directCoolingDown -> "direct in cooldown"
        else -> "no direct stream"
    }
    val proxyError = proxied.exceptionOrNull()?.message ?: "unknown Invidious error"
    Result.failure(Exception("Direct: $directError; Invidious: $proxyError"))
}

/** Quick check that a resolved URL is actually readable from this device/network. */
private fun directStreamIsPlayable(
    stream: ResolvedShortStream,
    httpClient: OkHttpClient
): Boolean {
    val urls = when (val s = stream.stream) {
        is ResolvedStream.Single -> listOf(s.url)
        is ResolvedStream.Adaptive -> listOf(s.videoUrl, s.audioUrl)
    }
    val probeClient = httpClient.newBuilder()
        .dispatcher(shortsResolveDispatcher)
        .callTimeout(2, TimeUnit.SECONDS)
        .build()
    fun probe(url: String): Boolean = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", stream.userAgent.ifBlank { INVIDIOUS_UA })
            .apply {
                stream.cookieHeader?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                header("Range", "bytes=0-0")
            }
            .build()
        probeClient.newCall(request).execute().use { response ->
            response.code in 200..299
        }
    }.getOrDefault(false)

    // Video and audio probes are independent round trips to (usually) different
    // googlevideo hosts; running them sequentially added up to ~2s to EVERY
    // successful resolve for no benefit. Probe them concurrently instead.
    if (urls.size == 1) return probe(urls[0])
    val executor = java.util.concurrent.Executors.newFixedThreadPool(urls.size)
    return try {
        val futures = urls.map { url ->
            executor.submit(java.util.concurrent.Callable { probe(url) })
        }
        futures.all { future ->
            runCatching { future.get(3, TimeUnit.SECONDS) }.getOrDefault(false)
        }
    } catch (e: Exception) {
        false
    } finally {
        executor.shutdownNow()
    }
}

/**
 * Recovers the creator of a Short through YouTube's direct player endpoint, with Invidious fallback.
 */
suspend fun resolveShortChannelIdentityForPlayback(
    app: FrontPorchApp,
    videoId: String,
    visitorData: String? = null
): Pair<String, String>? = withContext(Dispatchers.IO) {
    if (videoId.isBlank()) return@withContext null

    val identityClient = app.apiHttpClient.newBuilder()
        .callTimeout(4, TimeUnit.SECONDS)
        .build()
    val direct = resolveShortChannelIdentity(identityClient, videoId, visitorData)
    if (direct != null) return@withContext direct

    resolveShortIdentityViaInvidious(identityClient, videoId)
}

private suspend fun resolveShortIdentityViaInvidious(
    okHttpClient: OkHttpClient,
    videoId: String
): Pair<String, String>? {
    val hosts = orderedInvidiousHosts(okHttpClient).take(MAX_IDENTITY_HOSTS)
    if (hosts.isEmpty()) return null

    for (host in hosts) {
        val response = runCatching {
            okHttpClient.newCall(
                Request.Builder()
                    .url("$host/api/v1/videos/$videoId")
                    .header("User-Agent", "FrontPorch/1.0 (Android Shorts player)")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            ).execute()
        }.getOrNull() ?: continue

        val body = response.use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
        if (body.isNullOrBlank()) continue

        val root = runCatching { JSONObject(body) }.getOrNull() ?: continue
        val identity = channelIdentityFromInvidious(root)
        if (identity != null) {
            preferredInvidiousHost = host
            return identity
        }
    }
    return null
}

/** Invidious exposes the real creator as `authorId`/`author`; some instances only give `authorUrl`. */
private fun channelIdentityFromInvidious(root: JSONObject): Pair<String, String>? {
    val authorUrlId = Regex("""(UC[a-zA-Z0-9_-]{10,})""")
        .find(root.optString("authorUrl"))
        ?.groupValues
        ?.getOrNull(1)
        .orEmpty()
    val channelId = root.optString("authorId").ifBlank { authorUrlId }.trim()
    if (!channelId.startsWith("UC")) return null
    val channelName = root.optString("author").trim().removePrefix("@")
    return channelId to channelName
}

private suspend fun resolveShortStreamViaInvidious(
    okHttpClient: OkHttpClient,
    videoId: String,
    maxHeight: Int,
    targetFps: Int,
    preferredAudioLanguage: String
): Result<ResolvedShortStream> {
    val hosts = orderedInvidiousHosts(okHttpClient)
    if (hosts.isEmpty()) return Result.failure(Exception("no Invidious instances available"))

    // One dead instance must not stall the next Short for the full API client timeout.
    val hostClient = okHttpClient.newBuilder()
        .dispatcher(shortsResolveDispatcher)
        .connectTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    suspend fun tryHost(host: String): Result<ResolvedShortStream> {
        val response = runCatching {
            hostClient.newCall(
                Request.Builder()
                    .url("$host/api/v1/videos/$videoId$INVIDIOUS_LOCAL_API")
                    .header("User-Agent", INVIDIOUS_UA)
                    .header("Accept", "application/json")
                    .get()
                    .build()
            ).execute()
        }.getOrNull() ?: return Result.failure(Exception("$host: request failed"))

        val body = response.use { resp ->
            if (resp.isSuccessful) {
                resp.body?.string()
            } else {
                null
            }
        } ?: return Result.failure(Exception("$host: HTTP ${response.code}"))
        if (body.isBlank()) return Result.failure(Exception("$host: empty response"))

        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return Result.failure(Exception("$host: non-JSON response"))

        val lengthSeconds = root.optString("lengthSeconds").toIntOrNull() ?: 0
        if (lengthSeconds > 185) {
            return Result.failure(Exception("$host: skipped long video (${lengthSeconds}s)"))
        }
        if (root.optBoolean("aiMade")) {
            return Result.failure(Exception("$host: AI-disclosed video"))
        }

        val resolved = streamFromInvidiousResponse(root, host, maxHeight, targetFps, preferredAudioLanguage)
            ?: return Result.failure(Exception("$host: no playable format"))
        preferredInvidiousHost = host
        return Result.success(resolved)
    }

    // Race the first few hosts (preferred/seeded first) instead of walking the
    // whole list serially: a dead preferred host used to add its full timeout
    // before the next host was even tried. First success wins, losers cancel.
    val racedHosts = hosts.take(MAX_RACED_INVIDIOUS_HOSTS)
    return coroutineScope {
        val deferreds: List<Deferred<Result<ResolvedShortStream>>> =
            racedHosts.map { host -> async { tryHost(host) } }
        try {
            var lastError = "no Invidious response"
            val pending = deferreds.toMutableList()
            while (pending.isNotEmpty()) {
                val (result, completed) = select<Pair<Result<ResolvedShortStream>, Deferred<Result<ResolvedShortStream>>>> {
                    pending.forEach { deferred ->
                        deferred.onAwait { r -> r to deferred }
                    }
                }
                pending.remove(completed)
                if (result.isSuccess) return@coroutineScope result
                lastError = result.exceptionOrNull()?.message ?: lastError
            }
            Result.failure(Exception(lastError))
        } finally {
            deferreds.forEach { it.cancel() }
        }
    }
}

private fun streamFromInvidiousResponse(
    root: JSONObject,
    host: String,
    maxHeight: Int,
    targetFps: Int,
    preferredAudioLanguage: String
): ResolvedShortStream? {
    val captions = parseInvidiousCaptions(root.optJSONArray("captions"), host)
    val channelId = root.optString("authorId")
    val channelTitle = root.optString("author")

    fun frameRateScore(fps: Int): Int {
        val isHighFps = fps >= 55
        return when {
            targetFps >= 55 -> if (isHighFps) 2 else 1
            targetFps in 1..54 -> if (isHighFps) 0 else 1
            else -> if (isHighFps) 1 else 0
        }
    }

    val preferSpecificAudio = !AudioLanguageMatcher.isAuto(preferredAudioLanguage)

    // Progressive formats are already muxed and start faster than a merged adaptive pair,
    // but they only carry the original audio. The fast return happens after the
    // adaptive scan below: safe for a specific dub only when no labeled audio
    // track contradicts the selected language.
    var bestProgressiveUrl: String? = null
    var bestHeight = 0
    var hasLabeledMatchingAudio = false
    var hasLabeledNonMatchingAudio = false
    val progressive = root.optJSONArray("formatStreams")
    if (progressive != null) {
        var bestFpsScore = -1
        for (i in 0 until progressive.length()) {
            val format = progressive.optJSONObject(i) ?: continue
            val url = format.optString("url").ifBlank { continue }
            val height = invidiousHeight(format.optString("qualityLabel"))
            val fpsScore = frameRateScore(format.optInt("fps", 30))
            if (height in 1..maxHeight &&
                (height > bestHeight || (height == bestHeight && fpsScore > bestFpsScore))
            ) {
                bestHeight = height
                bestFpsScore = fpsScore
                bestProgressiveUrl = url
            }
        }
    }

    val adaptive = root.optJSONArray("adaptiveFormats")
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio, audioLanguageKnown = false)
        }
    var bestVideoUrl: String? = null
    var bestVideoScore = -1
    var smallestVideoUrl: String? = null
    var smallestVideoScore = Int.MAX_VALUE

    var bestAudioUrl: String? = null
    var bestAudioScore = -1
    var bestAudioLanguageScore = -1
    var bestAudioUnlabeled = false

    for (i in 0 until adaptive.length()) {
        val format = adaptive.optJSONObject(i) ?: continue
        val url = format.optString("url").ifBlank { continue }
        val type = format.optString("type")

        if (type.startsWith("video/")) {
            val height = invidiousHeight(format.optString("qualityLabel"))
            val codecScore = when {
                type.startsWith("video/mp4") && type.contains("avc1") -> 4
                type.startsWith("video/mp4") -> 2
                else -> 0
            }
            val score = codecScore * 1_000_000 + frameRateScore(format.optInt("fps", 30)) * 1_000 + height
            if (height in 1..maxHeight && score > bestVideoScore) {
                bestVideoScore = score
                bestVideoUrl = url
            }
            val smallestScore = codecScore * 1_000_000 + height
            if (smallestScore < smallestVideoScore) {
                smallestVideoScore = smallestScore
                smallestVideoUrl = url
            }
        } else if (type.startsWith("audio/")) {
            val bitrate = format.optString("bitrate").toIntOrNull()
                ?: format.optInt("bitrate", 0)
            val audioTrack = format.optJSONObject("audioTrack")
            val isDefault = audioTrack == null || audioTrack.optBoolean("audioIsDefault", false)
            val languageScore = AudioLanguageMatcher.score(
                preferred = preferredAudioLanguage,
                trackId = audioTrack?.optString("id"),
                trackName = audioTrack?.optString("displayName"),
                isOriginalType = isDefault,
                isDefault = isDefault
            )
            val labeled = !audioTrack?.optString("id").isNullOrBlank() ||
                !audioTrack?.optString("displayName").isNullOrBlank()
            if (labeled) {
                if (languageScore >= 3) hasLabeledMatchingAudio = true else hasLabeledNonMatchingAudio = true
            }
            val codecBonus = if (type.startsWith("audio/mp4") && type.contains("mp4a")) 100_000 else 0
            val audioScore = languageScore * 1_000_000 + codecBonus + bitrate
            if (audioScore > bestAudioScore) {
                bestAudioScore = audioScore
                bestAudioLanguageScore = languageScore
                bestAudioUrl = url
                // Same unlabeled-original rule as the direct resolver: no
                // audioTrack metadata means unknown language, not a mismatch.
                bestAudioUnlabeled = audioTrack?.optString("id").isNullOrBlank() &&
                    audioTrack?.optString("displayName").isNullOrBlank()
            }
        }
    }

    // Muxed fast path (see the matching check in the direct resolver): one
    // loader instead of a merged pair, when no labeled track contradicts the
    // selected language and the muxed rendition is at least 720p.
    if (bestProgressiveUrl != null && bestHeight >= 720 &&
        (!preferSpecificAudio || !hasLabeledNonMatchingAudio)
    ) {
        return ResolvedShortStream(
            ResolvedStream.Single(bestProgressiveUrl),
            captions,
            channelId,
            channelTitle,
            INVIDIOUS_UA,
            hasPreferredAudio = true,
            audioLanguageKnown = !preferSpecificAudio || hasLabeledMatchingAudio
        )
    }

    val videoUrl = bestVideoUrl ?: smallestVideoUrl
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio, audioLanguageKnown = false)
        }
    val audioUrl = bestAudioUrl
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio, audioLanguageKnown = false)
        }
    return ResolvedShortStream(
        ResolvedStream.Adaptive(videoUrl, audioUrl),
        captions,
        channelId,
        channelTitle,
        INVIDIOUS_UA,
        hasPreferredAudio = bestAudioLanguageScore >= 3 || bestAudioUnlabeled,
        audioLanguageKnown = !bestAudioUnlabeled
    )
}

private fun invidiousHeight(qualityLabel: String): Int =
    Regex("""(\d+)p""").find(qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

private fun parseInvidiousCaptions(tracks: JSONArray?, host: String): List<CaptionTrack> {
    if (tracks == null) return emptyList()
    val parsed = ArrayList<CaptionTrack>()
    for (i in 0 until tracks.length()) {
        val track = tracks.optJSONObject(i) ?: continue
        val rawUrl = track.optString("url").ifBlank { continue }
        val label = track.optString("label").ifBlank { "Captions" }
        val languageCode = track.optString("language_code").ifBlank { continue }
        val absoluteUrl = when {
            rawUrl.startsWith("http://", ignoreCase = true) ||
                rawUrl.startsWith("https://", ignoreCase = true) -> rawUrl
            rawUrl.startsWith("/") -> "$host$rawUrl"
            else -> "$host/$rawUrl"
        }
        parsed.add(
            CaptionTrack(
                languageCode = languageCode,
                label = label,
                url = absoluteUrl,
                isAutoGenerated = label.contains("auto-generated", ignoreCase = true) ||
                    label.contains("auto generated", ignoreCase = true)
            )
        )
    }
    return parsed
}

/**
 * Last-resort Short discovery through Invidious.
 *
 * Direct `youtubei/v1/search` is frequently bot-gated on the same networks that make direct
 * player resolution fail. When that happens the category/emergency feed fallback would still be
 * empty, so read candidate Shorts from a public Invidious instance instead. Only short-form
 * results are returned; explicit Like/Dislike and channel blocks are filtered later by the feed.
 */
internal suspend fun searchShortsForFeedViaInvidious(
    okHttpClient: OkHttpClient,
    query: String,
    preferredAudioLanguage: String,
    limit: Int = 24
): List<ShortItem> = withContext(Dispatchers.IO) {
    val trimmed = query.trim()
    if (trimmed.isBlank() || limit <= 0) return@withContext emptyList()
    val searchQuery = if (trimmed.contains("#shorts", ignoreCase = true)) {
        trimmed
    } else {
        "$trimmed #shorts"
    }
    val encoded = URLEncoder.encode(searchQuery, "UTF-8")
    val lang = if (preferredAudioLanguage.isNotBlank() &&
        !preferredAudioLanguage.equals("auto", ignoreCase = true)
    ) {
        preferredAudioLanguage.lowercase()
    } else {
        "en"
    }
    val client = okHttpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    for (host in orderedInvidiousHosts(client).take(3)) {
        val body = runCatching {
            client.newCall(
                Request.Builder()
                    .url("$host/api/v1/search?q=$encoded&type=video&sort_by=relevance&hl=$lang")
                    .header("User-Agent", "FrontPorch/1.0 (Android Shorts discovery)")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            ).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull() ?: continue

        val results = runCatching { JSONArray(body) }.getOrNull() ?: continue
        val found = LinkedHashMap<String, ShortItem>()
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            if (!item.optString("type").equals("video", ignoreCase = true)) continue
            if (item.optBoolean("liveNow")) continue
            val id = item.optString("videoId").trim()
            if (!Regex("""^[a-zA-Z0-9_-]{11}$""").matches(id)) continue
            val lengthSeconds = item.optString("lengthSeconds").toIntOrNull() ?: 0
            val title = item.optString("title").trim()
            // Unknown duration is allowed only when the result is explicitly a Short; long-form
            // videos must never enter the emergency pool just because a search ranked them high.
            if (lengthSeconds > 185 || (lengthSeconds <= 0 && !title.contains("short", ignoreCase = true))) {
                continue
            }
            val channelId = item.optString("authorId").trim()
                .ifBlank { channelIdFromAuthorUrl(item.optString("authorUrl")) }
            val channelName = item.optString("author").trim().removePrefix("@")
            found.putIfAbsent(
                id,
                ShortItem(
                    id = id,
                    title = title.ifBlank { searchQuery.removeSuffix(" #shorts") },
                    channelId = channelId,
                    channelTitle = channelName.ifBlank { "YouTube Creator" },
                    durationSeconds = lengthSeconds,
                    isShortForm = true
                )
            )
            if (found.size >= limit) break
        }
        if (found.isNotEmpty()) {
            preferredInvidiousHost = host
            return@withContext found.values.toList()
        }
    }
    emptyList()
}

private fun channelIdFromAuthorUrl(authorUrl: String): String =
    Regex("""(UC[a-zA-Z0-9_-]{10,})""").find(authorUrl)?.groupValues?.getOrNull(1).orEmpty()

internal fun orderedInvidiousHosts(okHttpClient: OkHttpClient): List<String> {
    val now = System.currentTimeMillis()
    val cached = cachedInvidiousHosts
    val fresh = cached.isNotEmpty() && now - invidiousHostsFetchedAt < INVIDIOUS_CACHE_MS
    if (!fresh) {
        // Never block a resolve on directory discovery (previously up to the
        // shared client's 20s call timeout before the seeded host was even
        // tried). Serve the seeded/cached hosts now; refresh in the background.
        refreshInvidiousHostsInBackground(okHttpClient)
    }
    val hosts = if (cached.isNotEmpty()) cached else DEFAULT_INVIDIOUS_HOSTS

    val preferred = preferredInvidiousHost
    return if (preferred != null) {
        listOf(preferred) + hosts.filterNot { it == preferred }
    } else {
        hosts
    }
}

/** Single-flight background refresh of the Invidious instance directory. */
private fun refreshInvidiousHostsInBackground(okHttpClient: OkHttpClient) {
    if (!invidiousDiscoveryInFlight.compareAndSet(false, true)) return
    invidiousDiscoveryScope.launch {
        try {
            val boundedClient = okHttpClient.newBuilder()
                .callTimeout(8, TimeUnit.SECONDS)
                .build()
            val discovered = discoverInvidiousHosts(boundedClient)
            if (discovered.isNotEmpty()) {
                cachedInvidiousHosts = (DEFAULT_INVIDIOUS_HOSTS + discovered).distinct()
                invidiousHostsFetchedAt = System.currentTimeMillis()
            } else if (cachedInvidiousHosts.isEmpty()) {
                cachedInvidiousHosts = DEFAULT_INVIDIOUS_HOSTS
                invidiousHostsFetchedAt = System.currentTimeMillis()
            }
        } finally {
            invidiousDiscoveryInFlight.set(false)
        }
    }
}

private fun discoverInvidiousHosts(okHttpClient: OkHttpClient): List<String> {
    val body = runCatching {
        okHttpClient.newCall(Request.Builder().url(INVIDIOUS_INSTANCES_URL).get().build())
            .execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
    }.getOrNull() ?: return emptyList()

    val instances = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    val discovered = ArrayList<Pair<String, Double>>()
    for (i in 0 until instances.length()) {
        val row = instances.optJSONArray(i) ?: continue
        val uri = row.optString(0).ifBlank { continue }
        val meta = row.optJSONObject(1) ?: continue
        if (!uri.startsWith("https://")) continue
        if (!meta.optBoolean("api", false)) continue
        if (meta.optString("type", "https") != "https") continue
        if (meta.optJSONObject("monitor")?.optBoolean("down", false) == true) continue
        val uptime = meta.optJSONObject("monitor")?.optDouble("uptime", 0.0) ?: 0.0
        discovered.add(uri to uptime)
    }
    return discovered
        .sortedByDescending { it.second }
        .map { it.first }
}
