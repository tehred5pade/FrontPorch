package io.tehred5pade.frontporch.data.innertube

import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.ResolvedShortStream
import io.tehred5pade.frontporch.ResolvedStream
import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import io.tehred5pade.frontporch.resolveShortChannelIdentity
import io.tehred5pade.frontporch.resolveShortStream
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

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
    if (!forceInvidious) {
        val direct = resolveShortStream(
            app.apiHttpClient,
            videoId,
            visitorData,
            maxHeight,
            preferredAudioLanguage,
            targetFps
        )
        val stream = direct.getOrNull()
        // A resolved URL can still 403 on the device (IP/session bound). Verify with a cheap
        // 1-byte probe before handing it to ExoPlayer; that avoids a failed playback plus a
        // slow re-resolve after the player reports the error.
        if (stream != null && directStreamIsPlayable(stream, app.apiHttpClient)) {
            return@withContext direct
        }
    }

    val proxied = resolveShortStreamViaInvidious(app.apiHttpClient, videoId, maxHeight, targetFps, preferredAudioLanguage)
    if (proxied.isSuccess) return@withContext proxied

    val directError = if (forceInvidious) "skipped (CDN 403)" else "no direct stream"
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
        .connectTimeout(4, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    var lastError = "no Invidious response"
    for (host in hosts) {
        val response = runCatching {
            hostClient.newCall(
                Request.Builder()
                    .url("$host/api/v1/videos/$videoId$INVIDIOUS_LOCAL_API")
                    .header("User-Agent", INVIDIOUS_UA)
                    .header("Accept", "application/json")
                    .get()
                    .build()
            ).execute()
        }.getOrNull() ?: run {
            lastError = "$host: request failed"
            continue
        }

        val body = response.use { resp ->
            if (resp.isSuccessful) {
                resp.body?.string()
            } else {
                lastError = "$host: HTTP ${resp.code}"
                null
            }
        }
        if (body.isNullOrBlank()) continue

        val root = runCatching { JSONObject(body) }.getOrNull()
        if (root == null) {
            lastError = "$host: non-JSON response"
            continue
        }

        val lengthSeconds = root.optString("lengthSeconds").toIntOrNull() ?: 0
        if (lengthSeconds > 185) {
            lastError = "$host: skipped long video (${lengthSeconds}s)"
            continue
        }
        if (root.optBoolean("aiMade")) {
            lastError = "$host: AI-disclosed video"
            continue
        }

        val resolved = streamFromInvidiousResponse(root, host, maxHeight, targetFps, preferredAudioLanguage)
        if (resolved != null) {
            preferredInvidiousHost = host
            return Result.success(resolved)
        }
        lastError = "$host: no playable format"
    }
    return Result.failure(Exception(lastError))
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
    // but they only carry the original audio, so they are skipped for a specific dub.
    var bestProgressiveUrl: String? = null
    val progressive = root.optJSONArray("formatStreams")
    if (progressive != null) {
        var bestHeight = 0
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
        if (bestProgressiveUrl != null && !preferSpecificAudio) {
            return ResolvedShortStream(ResolvedStream.Single(bestProgressiveUrl), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = true)
        }
    }

    val adaptive = root.optJSONArray("adaptiveFormats")
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio)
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

    val videoUrl = bestVideoUrl ?: smallestVideoUrl
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio)
        }
    val audioUrl = bestAudioUrl
        ?: return bestProgressiveUrl?.let {
            ResolvedShortStream(ResolvedStream.Single(it), captions, channelId, channelTitle, INVIDIOUS_UA, hasPreferredAudio = !preferSpecificAudio)
        }
    return ResolvedShortStream(
        ResolvedStream.Adaptive(videoUrl, audioUrl),
        captions,
        channelId,
        channelTitle,
        INVIDIOUS_UA,
        hasPreferredAudio = bestAudioLanguageScore >= 3 || bestAudioUnlabeled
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
    val hosts = if (cached.isNotEmpty() && now - invidiousHostsFetchedAt < INVIDIOUS_CACHE_MS) {
        cached
    } else {
        val discovered = discoverInvidiousHosts(okHttpClient)
        val merged = (DEFAULT_INVIDIOUS_HOSTS + discovered).distinct()
        cachedInvidiousHosts = merged
        invidiousHostsFetchedAt = now
        merged
    }

    val preferred = preferredInvidiousHost
    return if (preferred != null && hosts.contains(preferred)) {
        listOf(preferred) + hosts.filterNot { it == preferred }
    } else {
        hosts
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
