package io.tehred5pade.frontporch.extractor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.MediaFormat as NewPipeMediaFormat

data class ResolvedMediaStreams(
    val videoUrl: String?,
    val audioUrl: String?,
    val hlsManifestUrl: String?,
    val userAgent: String,
    val sourceTier: String,
    /** MIME of [videoUrl]; kept so the downloader never pairs AVC video with Opus audio. */
    val videoMimeType: String? = null,
    /** MIME of [audioUrl]; kept so the downloader never pairs Opus audio with AVC video. */
    val audioMimeType: String? = null,
    /** Progressive stream that already carries both audio and video. */
    val muxedUrl: String? = null
)

class ResilientStreamResolver(
    private val httpClient: OkHttpClient,
    private val context: android.content.Context? = null
) {
    // Remotely overridable via a small JSON file in your GitHub repo or auto-scraped from yt-dlp/YouTube.
    // Defaults track yt-dlp's INNERTUBE_CLIENTS; AutoVersionScraper refreshes them after a
    // total failure (the old hardcoded versions eventually 404 / LOGIN_REQUIRED).
    @Volatile var vrClientVersion = "1.65.10"
    @Volatile var iosClientVersion = "21.26.4"
    @Volatile var androidClientVersion = "21.26.364"
    @Volatile var webClientVersion = "2.20260708.00.00"
    @Volatile var tvClientVersion = "7.20260707.07.00"
    @Volatile var cachedVisitorData: String? = null

    init {
        if (context != null) {
            runCatching {
                val prefs = context?.getSharedPreferences("auto_innertube_versions", android.content.Context.MODE_PRIVATE)
                prefs?.getString("vr", null)?.let { vrClientVersion = it }
                prefs?.getString("ios", null)?.let { iosClientVersion = it }
                prefs?.getString("android", null)?.let { androidClientVersion = it }
                prefs?.getString("web", null)?.let { webClientVersion = it }
                prefs?.getString("tv", null)?.let { tvClientVersion = it }
            }
        }
    }

    suspend fun resolveWithAutoPatch(
        videoId: String,
        audioOnly: Boolean = false,
        maxHeight: Int = 2160,
        targetFps: Int = 0,
        preferredAudioLanguage: String = "en"
    ): ResolvedMediaStreams? = withContext(Dispatchers.IO) {
        // Attempt 1: Use currently active client versions
        resolvePlayableStreams(videoId, audioOnly, maxHeight, targetFps, preferredAudioLanguage)?.let { return@withContext it }

        // Attempt 2: All tiers failed -> scrape fresh versions from yt-dlp/YouTube and retry once
        if (context != null) {
            runCatching {
                AutoVersionScraper(context, httpClient, this@ResilientStreamResolver).autoUpdateVersions(force = true)
            }
            resolvePlayableStreams(videoId, audioOnly, maxHeight, targetFps, preferredAudioLanguage)?.let { return@withContext it }
        }

        null
    }

    suspend fun resolvePlayableStreams(
        videoId: String,
        audioOnly: Boolean = false,
        maxHeight: Int = 2160,
        targetFps: Int = 0,
        preferredAudioLanguage: String = "en"
    ): ResolvedMediaStreams? = withContext(Dispatchers.IO) {
        val tiers: List<Pair<String, suspend () -> ResolvedMediaStreams?>> = listOf(
            "Tier1_ANDROID_VR" to { queryInnerTubeClient(videoId, ClientProfile.ANDROID_VR, audioOnly, maxHeight, targetFps, preferredAudioLanguage) },
            "Tier2_IOS" to { queryInnerTubeClient(videoId, ClientProfile.IOS, audioOnly, maxHeight, targetFps, preferredAudioLanguage) },
            "Tier3_WEB_EMBEDDED" to { queryInnerTubeClient(videoId, ClientProfile.WEB_EMBEDDED, audioOnly, maxHeight, targetFps, preferredAudioLanguage) },
            // Plain ANDROID with NO visitorData: a fresh visitor_id token flips this
            // client to LOGIN_REQUIRED ("Sign in to confirm you're not a bot"), while
            // the bare request returns plain stream URLs. (Browser-session visitors
            // from sw.js_data are a different token and are tried by the music
            // fast path / Shorts resolver, not here.)
            "Tier4_ANDROID_PLAIN" to {
                queryInnerTubeClient(videoId, ClientProfile.ANDROID, audioOnly, maxHeight, targetFps, preferredAudioLanguage)
            },
            // TVHTML5: yt-dlp's top-priority client and often the last one still
            // answering without a PO token when VR/mobile clients get bot-gated.
            "Tier4b_TV" to { queryInnerTubeClient(videoId, ClientProfile.TV, audioOnly, maxHeight, targetFps, preferredAudioLanguage) },
            "Tier5_NEWPIPE_EXTRACTOR" to { queryNewPipeFallback(videoId, audioOnly, maxHeight, targetFps, preferredAudioLanguage) }
        )

        for ((tierName, resolver) in tiers) {
            val result = runCatching { resolver() }.getOrNull()
            if (result != null && (!result.videoUrl.isNullOrBlank() || !result.audioUrl.isNullOrBlank() ||
                    !result.muxedUrl.isNullOrBlank() || !result.hlsManifestUrl.isNullOrBlank())
            ) {
                return@withContext result.copy(sourceTier = tierName)
            }
        }
        null
    }

    private enum class ClientProfile { ANDROID_VR, IOS, WEB_EMBEDDED, ANDROID, TV }

    /** A direct format entry with the fields needed for quality and codec-family selection. */
    private data class FormatCandidate(
        val url: String,
        val mime: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrate: Long,
        val audioTrack: JSONObject? = null
    ) {
        val isVideo: Boolean get() = mime.startsWith("video/")
        val isAudio: Boolean get() = mime.startsWith("audio/")
        val isProgressive: Boolean get() = isVideo && isAudio
        val isAvc: Boolean get() = mime.contains("avc1", ignoreCase = true) || mime.contains("avc", ignoreCase = true)
        val isMp4Audio: Boolean get() = mime.contains("mp4", ignoreCase = true) || mime.contains("mp4a", ignoreCase = true)
    }

    private fun JSONArray.asCandidates(): List<FormatCandidate> = (0 until length()).mapNotNull { i ->
        val fmt = optJSONObject(i) ?: return@mapNotNull null
        val url = fmt.optString("url")
        if (url.isBlank()) return@mapNotNull null // Skip ciphered/SABR-only entries
        FormatCandidate(
            url = url,
            mime = fmt.optString("mimeType"),
            width = fmt.optInt("width", 0),
            height = fmt.optInt("height", 0),
            fps = fmt.optInt("fps", 30),
            bitrate = fmt.optLong("bitrate", 0L),
            audioTrack = fmt.optJSONObject("audioTrack")
        )
    }

    private fun videoComparator(targetFps: Int) =
        compareBy<FormatCandidate> { it.height }
            .thenBy { if (targetFps > 0 && it.fps >= targetFps) 1 else 0 }
            .thenBy { it.fps }
            .thenBy { it.bitrate }

    private fun audioScore(candidate: FormatCandidate, preferredAudioLanguage: String): Int {
        val track = candidate.audioTrack
        val isDefault = track == null || track.optBoolean("audioIsDefault", false)
        return io.tehred5pade.frontporch.player.AudioLanguageMatcher.score(
            preferred = preferredAudioLanguage,
            trackId = track?.optString("id"),
            trackName = track?.optString("displayName"),
            locale = null,
            isOriginalType = isDefault,
            isDefault = isDefault
        )
    }

    private fun audioComparator(preferredAudioLanguage: String) =
        compareBy<FormatCandidate> { audioScore(it, preferredAudioLanguage) }
            .thenBy { it.bitrate }

    /**
     * Picks a muxable pair. MP4 muxing requires AVC video + AAC audio; WebM requires VP9/AV1
     * video + Opus/Vorbis audio. Mixing families (for example AVC video with Opus audio) makes
     * MediaMuxer.addTrack throw, so audio is always chosen to match the selected video.
     */
    private fun selectFromAdaptive(
        formats: List<FormatCandidate>,
        audioOnly: Boolean,
        maxHeight: Int,
        targetFps: Int,
        hlsUrl: String?,
        userAgent: String,
        preferredAudioLanguage: String
    ): ResolvedMediaStreams? {
        val usableHeight = if (maxHeight > 0) maxHeight else 2160

        if (audioOnly) {
            val audio = formats.filter { it.isAudio }
                .maxWithOrNull(
                    compareBy<FormatCandidate> { audioScore(it, preferredAudioLanguage) }
                        .thenBy { it.isMp4Audio }
                        .thenBy { it.bitrate }
                ) ?: return hlsOnly(hlsUrl, userAgent)
            return ResolvedMediaStreams(
                videoUrl = null,
                audioUrl = audio.url,
                hlsManifestUrl = hlsUrl,
                userAgent = userAgent,
                sourceTier = "",
                audioMimeType = audio.mime
            )
        }

        val videos = formats.filter { it.isVideo && !it.isProgressive && it.height in 1..usableHeight }
        if (videos.isEmpty()) return hlsOnly(hlsUrl, userAgent)

        val audios = formats.filter { it.isAudio }
        val avcVideos = videos.filter { it.isAvc }
        val webmVideos = videos.filterNot { it.isAvc }
        val mp4Audios = audios.filter { it.isMp4Audio }
        val webmAudios = audios.filterNot { it.isMp4Audio }

        // Never return AVC video with Opus audio (or VP9 with AAC): neither MediaMuxer
        // container accepts that mix. Fall through to another tier when no compatible pair exists.
        val pair: Pair<FormatCandidate, FormatCandidate>? = when {
            avcVideos.isNotEmpty() && mp4Audios.isNotEmpty() ->
                avcVideos.maxWithOrNull(videoComparator(targetFps))!! to mp4Audios.maxWithOrNull(audioComparator(preferredAudioLanguage))!!
            webmVideos.isNotEmpty() && webmAudios.isNotEmpty() ->
                webmVideos.maxWithOrNull(videoComparator(targetFps))!! to webmAudios.maxWithOrNull(audioComparator(preferredAudioLanguage))!!
            else -> null
        }
        if (pair == null) return hlsOnly(hlsUrl, userAgent)

        val (video, audio) = pair
        return ResolvedMediaStreams(
            videoUrl = video.url,
            audioUrl = audio.url,
            hlsManifestUrl = hlsUrl,
            userAgent = userAgent,
            sourceTier = "",
            videoMimeType = video.mime,
            audioMimeType = audio.mime
        )
    }

    private fun hlsOnly(hlsUrl: String?, userAgent: String): ResolvedMediaStreams? =
        hlsUrl?.takeIf { it.isNotBlank() }?.let {
            ResolvedMediaStreams(null, null, it, userAgent, "")
        }

    private fun queryInnerTubeClient(
        videoId: String,
        profile: ClientProfile,
        audioOnly: Boolean,
        maxHeight: Int,
        targetFps: Int,
        preferredAudioLanguage: String
    ): ResolvedMediaStreams? {
        val (clientName, clientVersion, userAgent, extraClientFields, thirdPartyBlock) = when (profile) {
            ClientProfile.ANDROID_VR -> ClientSpec(
                name = "ANDROID_VR",
                version = vrClientVersion,
                ua = "com.google.android.apps.youtube.vr.oculus/$vrClientVersion (Linux; U; Android 12L; Quest 3) gzip",
                extra = """"deviceMake":"Oculus","deviceModel":"Quest 3","osName":"Android","osVersion":"12L","androidSdkVersion":32""",
                thirdParty = ""
            )
            ClientProfile.IOS -> ClientSpec(
                name = "IOS",
                version = iosClientVersion,
                ua = "com.google.ios.youtube/$iosClientVersion (iPhone16,2; U; CPU iOS 18_2 like Mac OS X)",
                extra = """"deviceMake":"Apple","deviceModel":"iPhone16,2","osName":"iOS","osVersion":"18.2"""",
                thirdParty = ""
            )
            // Was TVHTML5_SIMPLY_EMBEDDED_PLAYER "2.0", which now answers HTTP 403.
            // WEB_EMBEDDED_PLAYER is the embed client yt-dlp currently ships.
            ClientProfile.WEB_EMBEDDED -> ClientSpec(
                name = "WEB_EMBEDDED_PLAYER",
                version = webClientVersion,
                ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                extra = "",
                thirdParty = ""","thirdParty":{"embedUrl":"https://www.youtube.com/"}"""
            )
            ClientProfile.ANDROID -> ClientSpec(
                name = "ANDROID",
                version = androidClientVersion,
                ua = "com.google.android.youtube/$androidClientVersion (Linux; U; Android 11) gzip",
                extra = """"osName":"Android","osVersion":"11","androidSdkVersion":30""",
                thirdParty = ""
            )
            ClientProfile.TV -> ClientSpec(
                name = "TVHTML5",
                version = tvClientVersion,
                ua = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
                extra = "",
                thirdParty = ""
            )
        }

        val hlLang = if (preferredAudioLanguage.isNotBlank() && !preferredAudioLanguage.equals("auto", ignoreCase = true)) preferredAudioLanguage.lowercase() else "en"
        val visitorField = cachedVisitorData?.let { ""","visitorData":"$it"""" }.orEmpty()
        val bodyJson = """
            {
              "context": {
                "client": {
                  "clientName": "$clientName",
                  "clientVersion": "$clientVersion",
                  "hl": "$hlLang",
                  "gl": "US",
                  $extraClientFields
                  $visitorField
                }$thirdPartyBlock
              },
              "videoId": "$videoId",
              "contentCheckOk": true,
              "racyCheckOk": true
            }
        """.trimIndent()

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .apply {
                cachedVisitorData?.let { header("X-Goog-Visitor-Id", it) }
            }
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val root = JSONObject(response.body?.string().orEmpty())

            // Abort this tier immediately if YouTube returns LOGIN_REQUIRED / bot check
            val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (status != "OK") return null

            val streamingData = root.optJSONObject("streamingData") ?: return null
            val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
            val adaptive = streamingData.optJSONArray("adaptiveFormats")?.asCandidates().orEmpty()
            val progressive = streamingData.optJSONArray("formats")?.asCandidates().orEmpty()

            if (!audioOnly) {
                val usableHeight = if (maxHeight > 0) maxHeight else 2160
                val muxed = progressive.filter { it.isProgressive && it.height in 1..usableHeight }
                    .maxWithOrNull(videoComparator(targetFps))
                if (muxed != null) {
                    return ResolvedMediaStreams(
                        videoUrl = null,
                        audioUrl = null,
                        hlsManifestUrl = hlsUrl,
                        userAgent = userAgent,
                        sourceTier = "",
                        muxedUrl = muxed.url
                    )
                }
            }

            return selectFromAdaptive(adaptive, audioOnly, maxHeight, targetFps, hlsUrl, userAgent, preferredAudioLanguage)
        }
    }

    private fun queryNewPipeFallback(
        videoId: String,
        audioOnly: Boolean,
        maxHeight: Int,
        targetFps: Int,
        preferredAudioLanguage: String
    ): ResolvedMediaStreams? {
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val usableHeight = if (maxHeight > 0) maxHeight else 2160

        fun newPipeAudioScore(stream: org.schabi.newpipe.extractor.stream.AudioStream): Int =
            io.tehred5pade.frontporch.player.AudioLanguageMatcher.score(
                preferred = preferredAudioLanguage,
                trackId = stream.audioTrackId,
                trackName = stream.audioTrackName,
                locale = stream.audioLocale,
                isOriginalType = stream.audioTrackType == org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL
            )

        fun audioMime(url: String?): String =
            if (url.orEmpty().contains("mime=audio%2Fwebm") || url.orEmpty().contains("mime=audio/webm")) "audio/webm" else "audio/mp4"

        val aacStreams = info.audioStreams.filter {
            it.format == NewPipeMediaFormat.M4A || it.codec.orEmpty().startsWith("mp4a", ignoreCase = true)
        }.sortedWith(compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> { newPipeAudioScore(it) }.thenByDescending { it.averageBitrate })

        val opusStreams = info.audioStreams.filter {
            it.format == NewPipeMediaFormat.WEBMA || it.codec.orEmpty().contains("opus", ignoreCase = true)
        }.sortedWith(compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> { newPipeAudioScore(it) }.thenByDescending { it.averageBitrate })

        val anyAudio = info.audioStreams.filter { !it.content.isNullOrBlank() }
            .sortedWith(compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> { newPipeAudioScore(it) }.thenByDescending { it.averageBitrate })

        if (audioOnly) {
            val audio = aacStreams.firstOrNull()
                ?: anyAudio.firstOrNull()
                ?: opusStreams.firstOrNull()
                ?: return null
            return ResolvedMediaStreams(
                null, audio.content, null, "Mozilla/5.0", "NewPipe",
                audioMimeType = audioMime(audio.content)
            )
        }

        // Progressive streams play as-is and need no muxing at all.
        val muxed = info.videoStreams.filter {
            it.format == NewPipeMediaFormat.MPEG_4 && it.height in 1..usableHeight && !it.content.isNullOrBlank()
        }.maxWithOrNull(compareBy<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }.thenBy { it.fps })
        if (muxed != null) {
            return ResolvedMediaStreams(null, null, null, "Mozilla/5.0", "NewPipe", muxedUrl = muxed.content)
        }

        val avcVideo = info.videoOnlyStreams.filter {
            it.format == NewPipeMediaFormat.MPEG_4 &&
                (it.codec.isNullOrBlank() || it.codec.startsWith("avc", ignoreCase = true)) &&
                it.height in 1..usableHeight && !it.content.isNullOrBlank()
        }.maxWithOrNull(
            compareBy<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                .thenBy { if (targetFps > 0 && it.fps >= targetFps) 1 else 0 }
                .thenBy { it.fps }
        )
        val webmVideo = if (avcVideo != null) null else info.videoOnlyStreams.filter {
            (it.format == NewPipeMediaFormat.WEBMA || it.codec.orEmpty().contains("vp", ignoreCase = true) ||
                it.codec.orEmpty().contains("av01", ignoreCase = true)) &&
                it.height in 1..usableHeight && !it.content.isNullOrBlank()
        }.maxWithOrNull(
            compareBy<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                .thenBy { if (targetFps > 0 && it.fps >= targetFps) 1 else 0 }
                .thenBy { it.fps }
        )

        // Keep codecs muxable: AVC must pair with AAC, VP9/AV1 with Opus/Vorbis.
        val pair = when {
            avcVideo != null && aacStreams.isNotEmpty() ->
                avcVideo to aacStreams.first()
            webmVideo != null && opusStreams.isNotEmpty() ->
                webmVideo to opusStreams.first()
            else -> null
        } ?: return null
        val (video, audio) = pair

        return ResolvedMediaStreams(
            video.content, audio.content, null, "Mozilla/5.0", "NewPipe",
            videoMimeType = if (avcVideo != null) "video/mp4" else "video/webm",
            audioMimeType = if (avcVideo != null) "audio/mp4" else "audio/webm"
        )
    }

    private data class ClientSpec(
        val name: String,
        val version: String,
        val ua: String,
        val extra: String,
        val thirdParty: String
    )
}
