package io.tehred5pade.frontporch.player

import android.content.Context
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import io.tehred5pade.frontporch.extractor.ResilientStreamResolver
import io.tehred5pade.frontporch.util.getTvHardwareCapabilities
import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.data.innertube.orderedInvidiousHosts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.TimeUnit

sealed class ResolvedPlaybackSource {
    data class AdaptivePair(
        val videoUrl: String,
        val audioUrl: String,
        val mimeType: String
    ) : ResolvedPlaybackSource()

    data class SingleStream(
        val url: String,
        val isHls: Boolean = false
    ) : ResolvedPlaybackSource()
}

sealed class ResolveResult {
    data class Success(
        val source: ResolvedPlaybackSource,
        val tierUsed: Int
    ) : ResolveResult()

    data class Unrecoverable(val reason: String) : ResolveResult()
}

class StreamAutoResolver(
    private val context: Context? = null,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    private val pipedFallbackInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.private.coffee"
    )

    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val streamInfoCache = object : LinkedHashMap<String, Pair<Long, StreamInfo>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, StreamInfo>>?): Boolean {
            return size > 20
        }
    }

    suspend fun resolve(
        videoId: String,
        startTier: Int = 1,
        preferSingleStreamForShorts: Boolean = false,
        preferredAudioLanguage: String = "en",
        maxHeight: Int = 2160,
        maxAudioBitrateKbps: Int = 0
    ): ResolveResult = withContext(Dispatchers.IO) {
        // Startup must not sit behind every fallback endpoint in sequence. Each stage has a
        // short deadline and the public fallback APIs race in parallel, so a dead instance
        // can no longer add tens of seconds of black screen.
        val result = withTimeoutOrNull(15_000L) {
            val watchUrl = "https://www.youtube.com/watch?v=$videoId"

            // Tiers 1-2 share a single bounded extractor call. Re-fetching for every tier
            // multiplied one stalled extraction into minutes of waiting.
            if (startTier <= 2) {
                val infoResult = getStreamInfoBounded(videoId, watchUrl)
                val info = infoResult.getOrNull()
                if (info != null) {
                    if (!preferSingleStreamForShorts && startTier <= 1) {
                        val adaptive = pickAdaptivePair(info, preferredAudioLanguage, maxHeight, maxAudioBitrateKbps)
                        if (adaptive != null) return@withTimeoutOrNull ResolveResult.Success(adaptive, tierUsed = 1)
                    }
                    val single = pickSingleFallbackStream(info)
                    if (single != null) return@withTimeoutOrNull ResolveResult.Success(single, tierUsed = 2)
                } else if (infoResult.exceptionOrNull() is ContentNotAvailableException) {
                    return@withTimeoutOrNull ResolveResult.Unrecoverable(
                        infoResult.exceptionOrNull()?.message ?: "Content unavailable"
                    )
                }
            }

            // Innertube direct tier (ANDROID_VR/IOS/WEB/ANDROID with the shared,
            // auto-refreshed client versions). NewPipe's embedded clients go
            // stale between library updates and get bot-gated; this tier uses
            // the same self-healing versions as downloads/Shorts. Runs before
            // the public-host race and still reports tier 2 so a playback retry
            // advances to the raced hosts.
            if (startTier <= 2) {
                val innertube = resolveViaInnertube(videoId, preferredAudioLanguage, maxHeight)
                if (innertube != null) return@withTimeoutOrNull ResolveResult.Success(innertube, tierUsed = 2)
            }

            // Tiers 3-4: skip the second forced NewPipe extraction and race the fallback
            // APIs. This path is also used directly when playback fails (startTier = 3).
            val fallback = fetchFastFallbacks(videoId, preferredAudioLanguage, maxHeight)
            if (fallback != null) return@withTimeoutOrNull ResolveResult.Success(fallback, tierUsed = 3)

            // Everything failed (typically bot detection): refresh fallback
            // client versions in the background so the next attempt uses
            // current ones. Throttled inside the checker.
            context?.let { ctx ->
                refreshScope.launch {
                    runCatching { InnertubeVersions.checkForUpdates(ctx, httpClient, force = false) }
                }
            }

            ResolveResult.Unrecoverable("All resolution tiers exhausted for $videoId")
        }
        result ?: ResolveResult.Unrecoverable("Stream resolution timed out for $videoId")
    }

    /**
     * Maps the download-oriented resilient resolver onto playback sources.
     * Uses this resolver's bounded HTTP client so a stalled tier cannot hold
     * playback for the shared media client's long timeouts; the caller's
     * overall deadline still applies.
     */
    private suspend fun resolveViaInnertube(
        videoId: String,
        preferredAudioLanguage: String,
        maxHeight: Int
    ): ResolvedPlaybackSource? {
        val ctx = context ?: return null
        // Bound each Innertube call hard: the resilient tiers run sequentially
        // and their blocking calls ignore coroutine cancellation, so without a
        // call timeout this tier alone overran the overall resolve budget by
        // tens of seconds in the wild.
        val boundedClient = httpClient.newBuilder()
            .dispatcher(io.tehred5pade.frontporch.shortsResolveDispatcher)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
        val streams = withTimeoutOrNull(8_000L) {
            ResilientStreamResolver(boundedClient, ctx).resolveWithAutoPatch(
                videoId = videoId,
                audioOnly = false,
                maxHeight = maxHeight,
                targetFps = 0,
                preferredAudioLanguage = preferredAudioLanguage
            )
        } ?: return null
        return when {
            !streams.muxedUrl.isNullOrBlank() ->
                ResolvedPlaybackSource.SingleStream(streams.muxedUrl!!, isHls = false)
            !streams.videoUrl.isNullOrBlank() && !streams.audioUrl.isNullOrBlank() ->
                ResolvedPlaybackSource.AdaptivePair(
                    videoUrl = streams.videoUrl!!,
                    audioUrl = streams.audioUrl!!,
                    mimeType = streams.videoMimeType ?: "video/mp4"
                )
            !streams.hlsManifestUrl.isNullOrBlank() ->
                ResolvedPlaybackSource.SingleStream(streams.hlsManifestUrl!!, isHls = true)
            else -> null
        }
    }

    private suspend fun getStreamInfoBounded(
        videoId: String,
        watchUrl: String,
        forceRefresh: Boolean = false
    ): Result<StreamInfo> = withTimeoutOrNull(6_000L) {
        withContext(Dispatchers.IO) { getStreamInfo(videoId, watchUrl, forceRefresh) }
    } ?: Result.failure(java.io.IOException("Stream info extraction timed out"))

    /**
     * Race Invidious and Piped instances with short per-call deadlines. The app-wide media
     * client has a five-minute read timeout (needed for long downloads) and the API client
     * allows 20s per call; either would let one dead host stall playback on its own.
     */
    private suspend fun fetchFastFallbacks(
        videoId: String,
        preferredAudioLanguage: String,
        maxHeight: Int
    ): ResolvedPlaybackSource? = withContext(Dispatchers.IO) {
        val fastClient = httpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()

        val results = Channel<ResolvedPlaybackSource?>(Channel.UNLIMITED)
        val tasks = ArrayList<Job>()
        orderedInvidiousHosts(fastClient).take(4).forEach { host ->
            tasks += launch {
                results.send(fetchFromInvidiousHost(fastClient, host, videoId, preferredAudioLanguage, maxHeight))
            }
        }
        pipedFallbackInstances.shuffled().take(3).forEach { baseUrl ->
            tasks += launch { results.send(fetchFromPipedHost(fastClient, baseUrl, videoId, maxHeight)) }
        }

        try {
            // Read in completion order: the first instance that answers wins, a dead one
            // never holds up the ones behind it.
            repeat(tasks.size) {
                val source = results.receive()
                if (source != null) return@withContext source
            }
            null
        } finally {
            tasks.forEach { it.cancel() }
            results.close()
        }
    }

    private fun getStreamInfo(
        videoId: String,
        watchUrl: String,
        forceRefresh: Boolean
    ): Result<StreamInfo> {
        if (forceRefresh) {
            synchronized(streamInfoCache) { streamInfoCache.remove(videoId) }
        } else {
            synchronized(streamInfoCache) {
                val cached = streamInfoCache[videoId]
                if (cached != null && System.currentTimeMillis() - cached.first < TimeUnit.MINUTES.toMillis(15)) {
                    return Result.success(cached.second)
                }
            }
        }

        return runCatching {
            val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
            synchronized(streamInfoCache) {
                streamInfoCache[videoId] = System.currentTimeMillis() to info
            }
            info
        }
    }

    private fun selectBestAudioStream(
        streams: List<org.schabi.newpipe.extractor.stream.AudioStream>,
        preferredAudioLanguage: String,
        maxAudioBitrateKbps: Int = 0
    ): org.schabi.newpipe.extractor.stream.AudioStream? {
        if (streams.isEmpty()) return null

        fun audioScore(stream: org.schabi.newpipe.extractor.stream.AudioStream): Int =
            AudioLanguageMatcher.score(
                preferred = preferredAudioLanguage,
                trackId = stream.audioTrackId,
                trackName = stream.audioTrackName,
                locale = stream.audioLocale,
                isOriginalType = stream.audioTrackType ==
                    org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL
            )

        val mp4Streams = streams.filter { it.format?.mimeType?.contains("mp4") == true }
        val candidates = if (mp4Streams.isNotEmpty()) mp4Streams else streams

        val bestScore = candidates.maxOfOrNull { audioScore(it) } ?: return null
        val languageMatches = candidates.filter { audioScore(it) == bestScore }
        val maxBitrate = maxAudioBitrateKbps * 1_000
        if (maxBitrate > 0) {
            val underCap = languageMatches.filter { it.averageBitrate in 1..maxBitrate }
            if (underCap.isNotEmpty()) return underCap.maxByOrNull { it.averageBitrate }
            val known = languageMatches.filter { it.averageBitrate > 0 }
            return (known.ifEmpty { languageMatches }).minByOrNull { it.averageBitrate }
        }
        return languageMatches.maxByOrNull { it.averageBitrate }
    }

    private fun pickAdaptivePair(
        info: StreamInfo,
        preferredAudioLanguage: String = "en",
        maxHeight: Int = 2160,
        maxAudioBitrateKbps: Int = 0
    ): ResolvedPlaybackSource.AdaptivePair? {
        val isTv = context != null && context.isTvDevice()
        val (tvMaxHeight, hasHardwareAv1) = if (isTv) {
            getTvHardwareCapabilities(context!!)
        } else {
            2160 to true
        }

        val maxCap = minOf(maxHeight, if (isTv) tvMaxHeight else 2160)

        val videoStreams = info.videoOnlyStreams
        val codecSafeStreams = if (isTv && !hasHardwareAv1) {
            videoStreams.filterNot { stream ->
                val mime = stream.format?.mimeType.orEmpty().lowercase()
                val codec = stream.codec.orEmpty().lowercase()
                mime.contains("av01") || codec.contains("av01")
            }.ifEmpty { videoStreams }
        } else {
            videoStreams
        }
        val selectedVideoStream = codecSafeStreams
            .filter { it.height in 144..maxCap }
            .sortedWith(
                compareByDescending<VideoStream> { it.height }
                    .thenByDescending { stream ->
                        val mime = stream.format?.mimeType.orEmpty().lowercase()
                        val codec = stream.codec.orEmpty().lowercase()
                        val isAv1 = mime.contains("av01") || codec.contains("av01")
                        val isVp9 = mime.contains("vp9") || codec.contains("vp9") || codec.contains("vp09")
                        val isAvc = mime.contains("avc") || codec.contains("avc") || mime.contains("mp4")
                        when {
                            isTv && !hasHardwareAv1 && isAv1 -> 0
                            isTv && isAvc && stream.height <= 1080 -> 4
                            isVp9 -> 3   // Required for YouTube 1440p/2160p streams
                            isAv1 -> 2
                            isAvc -> 1
                            else -> 0
                        }
                    }
            )
            // If every variant is above the cap, take the smallest one rather than
            // silently playing the largest available stream.
            .firstOrNull() ?: codecSafeStreams.minByOrNull { it.height }

        val audio = selectBestAudioStream(info.audioStreams, preferredAudioLanguage, maxAudioBitrateKbps)

        val vUrl = selectedVideoStream?.content.orEmpty()
        val aUrl = audio?.content.orEmpty()
        return if (vUrl.isNotBlank() && aUrl.isNotBlank()) {
            ResolvedPlaybackSource.AdaptivePair(
                videoUrl = vUrl,
                audioUrl = aUrl,
                mimeType = selectedVideoStream?.format?.mimeType ?: "video/mp4"
            )
        } else {
            null
        }
    }

    private fun pickSingleFallbackStream(info: StreamInfo): ResolvedPlaybackSource.SingleStream? {
        val progressive = info.videoStreams
            .filter { it.content.isNotBlank() }
            .maxByOrNull { it.height }
        if (progressive != null) {
            return ResolvedPlaybackSource.SingleStream(url = progressive.content, isHls = false)
        }

        val hls = info.hlsUrl.orEmpty()
        if (hls.isNotBlank()) {
            return ResolvedPlaybackSource.SingleStream(url = hls, isHls = true)
        }

        return null
    }

    /** Best variant at or below the Settings cap; falls back to the smallest available. */
    private fun chooseHeight(options: List<Pair<Int, String>>, maxHeight: Int): String? {
        val underCap = options.filter { it.first in 1..maxHeight }
        return (underCap.maxByOrNull { it.first }
            ?: options.filter { it.first > 0 }.minByOrNull { it.first })?.second
    }

    private fun fetchFromInvidiousHost(
        client: okhttp3.OkHttpClient,
        host: String,
        videoId: String,
        preferredAudioLanguage: String,
        maxHeight: Int
    ): ResolvedPlaybackSource? {
        try {
            val request = Request.Builder()
                // local=true makes Invidious proxy the media through its own host; direct
                // googlevideo URLs are bound to the instance IP and 403 on the device/car.
                .url("$host/api/v1/videos/$videoId?local=true")
                .header("User-Agent", "FrontPorch/1.0 (Android video player)")
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use
                val body = response.body?.string() ?: return@use
                val json = JSONObject(body)

                val hls = json.optString("hlsUrl", "")
                if (hls.isNotBlank() && hls != "null") {
                    return ResolvedPlaybackSource.SingleStream(url = hls, isHls = true)
                }

                val formatStreams = json.optJSONArray("formatStreams")
                if (formatStreams != null && formatStreams.length() > 0) {
                    val options = ArrayList<Pair<Int, String>>()
                    for (i in 0 until formatStreams.length()) {
                        val fmt = formatStreams.optJSONObject(i) ?: continue
                        val url = fmt.optString("url").ifBlank { continue }
                        val label = fmt.optString("qualityLabel")
                        val height = Regex("""(\d+)p""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        options += height to url
                    }
                    val chosen = chooseHeight(options, maxHeight)
                    if (chosen != null) {
                        return ResolvedPlaybackSource.SingleStream(url = chosen, isHls = false)
                    }
                }

                val adaptive = json.optJSONArray("adaptiveFormats")
                if (adaptive != null && adaptive.length() > 0) {
                    val videoOptions = ArrayList<Pair<Int, String>>()
                    var bestAudioUrl: String? = null
                    var bestAudioScore = -1

                    for (i in 0 until adaptive.length()) {
                        val fmt = adaptive.optJSONObject(i) ?: continue
                        val url = fmt.optString("url").ifBlank { continue }
                        val type = fmt.optString("type")
                        if (type.startsWith("video/")) {
                            val label = fmt.optString("qualityLabel")
                            val height = Regex("""(\d+)p""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                            videoOptions += height to url
                        } else if (type.startsWith("audio/")) {
                            val bitrate = fmt.optInt("bitrate", 0)
                            val audioTrack = fmt.optJSONObject("audioTrack")
                            val isDefault = audioTrack == null || audioTrack.optBoolean("audioIsDefault", false)
                            val score = AudioLanguageMatcher.score(
                                preferred = preferredAudioLanguage,
                                trackId = audioTrack?.optString("id"),
                                trackName = audioTrack?.optString("displayName"),
                                isOriginalType = isDefault,
                                isDefault = isDefault
                            )
                            if (score > bestAudioScore ||
                                (score == bestAudioScore && bitrate > 0)
                            ) {
                                bestAudioScore = score
                                bestAudioUrl = url
                            }
                        }
                    }
                    val videoUrl = chooseHeight(videoOptions, maxHeight)
                    if (videoUrl != null && bestAudioUrl != null) {
                        return ResolvedPlaybackSource.AdaptivePair(
                            videoUrl = videoUrl,
                            audioUrl = bestAudioUrl,
                            mimeType = "video/mp4"
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return null
    }

    private fun fetchFromPipedHost(
        client: okhttp3.OkHttpClient,
        baseUrl: String,
        videoId: String,
        maxHeight: Int
    ): ResolvedPlaybackSource? {
        try {
            val request = Request.Builder()
                .url("$baseUrl/streams/$videoId")
                .header("User-Agent", "FrontPorch-Android")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use
                val body = response.body?.string() ?: return@use
                val json = JSONObject(body)

                val hls = json.optString("hls", "")
                if (hls.isNotBlank() && hls != "null") {
                    return ResolvedPlaybackSource.SingleStream(url = hls, isHls = true)
                }

                val videoStreams = json.optJSONArray("videoStreams") ?: return@use
                val options = ArrayList<Pair<Int, String>>()
                for (i in 0 until videoStreams.length()) {
                    val stream = videoStreams.getJSONObject(i)
                    if (!stream.optBoolean("videoOnly", true)) {
                        val url = stream.optString("url", "")
                        if (url.isNotBlank()) {
                            val label = stream.optString("quality").ifBlank { stream.optString("qualityLabel") }
                            val height = Regex("""(\d+)p""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
                                ?: stream.optInt("height", 0)
                            options += height to url
                        }
                    }
                }
                val chosen = chooseHeight(options, maxHeight)
                if (chosen != null) {
                    return ResolvedPlaybackSource.SingleStream(url = chosen, isHls = false)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return null
    }
}
