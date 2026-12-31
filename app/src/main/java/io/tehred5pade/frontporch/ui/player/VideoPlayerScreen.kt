package io.tehred5pade.frontporch.ui.player

import android.content.res.Configuration
import android.net.Uri
import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import android.app.Activity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.tehred5pade.frontporch.R
import io.tehred5pade.frontporch.ResolvedStream
import io.tehred5pade.frontporch.data.innertube.CaptionTrack
import io.tehred5pade.frontporch.data.innertube.FullVideoDetails
import io.tehred5pade.frontporch.data.innertube.InnerTubeVideoService
import io.tehred5pade.frontporch.data.innertube.PlayableCandidate
import io.tehred5pade.frontporch.data.innertube.VideoComment
import io.tehred5pade.frontporch.data.innertube.formatDurationSeconds
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockRepository
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSegment
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSkipBehavior
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.ui.components.ThemedProgressBar
import io.tehred5pade.frontporch.player.ResolveResult
import io.tehred5pade.frontporch.player.ResolvedPlaybackSource
import io.tehred5pade.frontporch.player.SmartTubeExoPlayerFactory
import io.tehred5pade.frontporch.player.StreamAutoResolver
import io.tehred5pade.frontporch.shortsResolveDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import io.tehred5pade.frontporch.util.getTvHardwareCapabilities
import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import io.tehred5pade.frontporch.util.repairDownloadedMediaFile
import io.tehred5pade.frontporch.util.resolveDownloadedMediaUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.Locale

private class PlaybackSnapshot(
    var posMs: Long = 0L,
    var durMs: Long = 0L,
    var canSave: Boolean = false
) {
    var pos: Long
        get() = posMs / 1000L
        set(value) { posMs = value * 1000L }
    var dur: Long
        get() = durMs / 1000L
        set(value) { durMs = value * 1000L }
}

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    videoId: String,
    okHttpClient: OkHttpClient,
    visitorData: String?,
    watchProgressRepository: WatchProgressRepository,
    preferredAudioLanguage: String = "en",
    // Stream quality chosen in Settings for the current (Wi-Fi vs mobile) connection.
    // 0 means Auto; it is also the value used for "Auto" in the in-player quality menu.
    maxVideoHeight: Int = 2160,
    targetVideoFps: Int = 0,
    // Settings on Auto still computes a bandwidth-aware cap, but the menu should say Auto.
    autoQuality: Boolean = false,
    startAtMs: Long = 0L,
    localVideoPath: String? = null,
    fallbackTitle: String? = null,
    fallbackChannel: String? = null,
    embeddedMode: Boolean = false,
    showExpandedControls: Boolean = true,
    // Separate from showExpandedControls so the controls can fade out during the
    // collapse drag instead of being unmounted abruptly at a threshold.
    controlsVisible: Boolean = true,
    hasPreviousVideo: Boolean = false,
    hasNextVideo: Boolean = false,
    onPreviousVideo: () -> Unit = {},
    onNextVideo: () -> Unit = {},
    onBack: () -> Unit = {},
    onPlaybackEnded: () -> Unit = {},
    playerGesturesEnabled: Boolean = true,
    showPipButton: Boolean = true,
    onEnterPip: () -> Unit = {},
    isControlsVisible: Boolean = false,
    onPullDown: ((Float) -> Unit)? = null,
    onPullDownEnd: ((Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // IO scope that survives Composable disposal on navigate back or app backgrounding
    val persistScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    val resolverScope = rememberCoroutineScope()

    val videoService = remember { InnerTubeVideoService(okHttpClient) }
    val sponsorBlockRepo = remember { SponsorBlockRepository(okHttpClient) }
    val sponsorBlockEnabled by SponsorBlockPreferences.isEnabled.collectAsState()
    val categoryBehaviors by SponsorBlockPreferences.categoryBehaviors.collectAsState()
    var rawSegments by remember(videoId) { mutableStateOf<List<SponsorSegment>>(emptyList()) }
    val skippedUuids = remember(videoId) { mutableStateListOf<String>() }
    var skipBannerText by remember(videoId) { mutableStateOf<String?>(null) }

    // Categories set to "Nothing" are ignored entirely - hidden from markers and never acted on
    val activeSegments = remember(rawSegments, categoryBehaviors, sponsorBlockEnabled) {
        if (!sponsorBlockEnabled) emptyList()
        else rawSegments.filter { seg ->
            (categoryBehaviors[seg.category] ?: seg.category.defaultBehavior) != SponsorSkipBehavior.NOTHING
        }
    }

    val isTv = remember(context) { context.isTvDevice() }
    val tvCapabilities = remember(context, isTv) {
        if (isTv) getTvHardwareCapabilities(context) else (2160 to true)
    }
    val effectiveMaxVideoHeight = remember(maxVideoHeight, isTv, tvCapabilities) {
        val base = if (maxVideoHeight > 0) maxVideoHeight else 2160
        if (isTv) minOf(base, tvCapabilities.first) else maxVideoHeight
    }
    val allowAv1 = !isTv || tvCapabilities.second

    var details by remember { mutableStateOf<FullVideoDetails?>(null) }
    var comments by remember { mutableStateOf<List<VideoComment>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isBuffering by remember(videoId) { mutableStateOf(false) }
    var stallRecoveryAttempts by remember(videoId) { mutableIntStateOf(0) }
    var candidateIndex by remember(videoId) { mutableIntStateOf(0) }
    var useFallbackPlayer by remember(videoId) { mutableStateOf(false) }
    var fallbackTitle by remember(videoId) { mutableStateOf<String?>(null) }
    var fallbackChannel by remember(videoId) { mutableStateOf<String?>(null) }

    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val previousBackground = window?.decorView?.background
        window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))

        onDispose {
            if (previousBackground != null) {
                window.setBackgroundDrawable(previousBackground)
            }
        }
    }

    // Mutable snapshot holder immune to Compose lambda/DisposableEffect closure capture
    val snapshot = remember(videoId) { PlaybackSnapshot() }

    var watchedPositionMs by remember(videoId) { mutableLongStateOf(0L) }
    var videoDurationMs by remember(videoId) { mutableLongStateOf(0L) }
    var currentSeconds by remember(videoId) { mutableLongStateOf(0L) }

    // Resume gates: block Room progress writes until initial resume timestamp is loaded and applied
    var savedPositionLoaded by remember(videoId) { mutableStateOf(false) }
    var pendingResumeMs by remember(videoId) { mutableLongStateOf(0L) }

    var captionsEnabled by remember(videoId) { mutableStateOf(false) }
    val nowPlaying by PlaybackSessionHolder.nowPlaying.collectAsState()
    var localIsPlaying by remember(videoId) { mutableStateOf(true) }
    val isPlaying = nowPlaying?.isPlaying ?: localIsPlaying

    KeepScreenOnEffect(keepScreenOn = isPlaying)
    var isScrubbing by remember(videoId) { mutableStateOf(false) }
    // Swipe-to-seek in PlayerGestureOverlay. Kept separate from isScrubbing so the
    // controls bar does not snap to the slider's stale scrubFraction.
    var isGestureScrubbing by remember(videoId) { mutableStateOf(false) }
    var scrubFraction by remember(videoId) { mutableFloatStateOf(0f) }
    var webViewRef by remember(videoId) { mutableStateOf<BackgroundWebView?>(null) }
    var webViewLease by remember(videoId) { mutableLongStateOf(0L) }
    var showControls by remember(videoId) { mutableStateOf(true) }
    var controlsResetToken by remember(videoId) { mutableIntStateOf(0) }
    var currentQuality by remember(videoId, maxVideoHeight, targetVideoFps, autoQuality) {
        mutableStateOf(
            if (autoQuality) "Auto" else qualityLabelForHeight(maxVideoHeight, targetVideoFps)
        )
    }
    var currentCaption by remember(videoId) { mutableStateOf("Off") }
    // Captions fetched independently of stream resolution. The WebView fallback is used
    // when the player endpoint rejects a video, but its caption tracks are often still
    // available from the same endpoint.
    var fallbackCaptions by remember(videoId) { mutableStateOf<List<CaptionTrack>>(emptyList()) }
    var fallbackVttText by remember(videoId) { mutableStateOf<String?>(null) }
    val activeCaptions = details?.captions.orEmpty().ifEmpty { fallbackCaptions }
    val availableCaptions = listOf("Off", "On", "Auto")
    // The in-player menu offers the same tiers as Settings, capped to what the user allowed
    // (and forced to Auto when Settings is on Auto).
    val availableQualities = remember(maxVideoHeight) {
        listOf("Auto") + listOf(1080, 720, 480, 360)
            .filter { maxVideoHeight <= 0 || it <= maxVideoHeight }
            .map { "${it}p" }
    }
    val latestCaption = rememberUpdatedState(currentCaption)
    val latestCaptionsEnabled = rememberUpdatedState(captionsEnabled)
    val latestActiveCaptions = rememberUpdatedState(activeCaptions)
    val latestFallbackVttText = rememberUpdatedState(fallbackVttText)

    var lastRoomSaveTimeMs by remember { mutableLongStateOf(0L) }

    // Button overlays time out after 3 seconds and hand control back to the gesture
    // layer (when the user has gestures enabled in Settings).
    LaunchedEffect(showControls, isScrubbing, controlsResetToken) {
        if (showControls && !isScrubbing) {
            delay(3000L)
            showControls = false
        }
    }

    fun saveSnapshotNow(isPlaybackEnding: Boolean = false) {
        val pos = snapshot.posMs
        val dur = snapshot.durMs
        if (!snapshot.canSave || dur <= 0L || pos <= 0L) return
        persistScope.launch {
            watchProgressRepository.save(
                videoId = videoId,
                title = details?.title ?: fallbackTitle.orEmpty(),
                channelTitle = details?.channelName ?: fallbackChannel.orEmpty(),
                durationMs = dur,
                positionMs = pos,
                isPlaybackEnding = isPlaybackEnding
            )
        }
    }

    fun recoverWithNextCandidateOrFallback(
        playerRef: ExoPlayer,
        resumePosMs: Long,
        sourceError: PlaybackException? = null,
        startTier: Int = 2
    ) {
        val list = details?.candidates.orEmpty()
        val nextIdx = candidateIndex + 1
        if (nextIdx < list.size) {
            candidateIndex = nextIdx
            list.getOrNull(nextIdx)?.let { candidate ->
                val activeToken = details?.resolvedVisitorData ?: visitorData
                val headers = buildMap {
                    if (!activeToken.isNullOrBlank()) put("X-Goog-Visitor-Id", activeToken)
                }
                val httpFactory = SmartTubeExoPlayerFactory.createStreamDataSourceFactory(
                    userAgent = candidate.userAgent,
                    headers = headers
                )
                val sourceFactory = DefaultMediaSourceFactory(httpFactory)
                runCatching {
                    playerRef.setMediaSource(
                        buildStreamMediaSource(
                            sourceFactory = sourceFactory,
                            stream = candidate.stream,
                            captions = details?.captions.orEmpty()
                        )
                    )
                    if (resumePosMs > 0L) {
                        playerRef.seekTo(resumePosMs)
                    }
                    playerRef.prepare()
                    playerRef.play()
                    errorMessage = null
                }
            }
        } else {
            // Try higher-tier StreamAutoResolver (Innertube → raced
            // Piped/Invidious hosts) before surfacing error
            resolverScope.launch {
                val resolution = runCatching {
                    StreamAutoResolver(
                        context,
                        okHttpClient.newBuilder().dispatcher(shortsResolveDispatcher).build()
                    ).resolve(
                        videoId,
                        startTier = startTier.coerceIn(1, 4),
                        preferredAudioLanguage = preferredAudioLanguage,
                        maxHeight = effectiveMaxVideoHeight
                    )
                }.getOrNull()
                val candidate = when (resolution) {
                    is ResolveResult.Success -> when (val source = resolution.source) {
                        is ResolvedPlaybackSource.SingleStream -> PlayableCandidate(
                            stream = ResolvedStream.Single(source.url),
                            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                            clientLabel = "Fallback stream (tier ${resolution.tierUsed})"
                        )
                        is ResolvedPlaybackSource.AdaptivePair -> PlayableCandidate(
                            stream = ResolvedStream.Adaptive(source.videoUrl, source.audioUrl),
                            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                            clientLabel = "Fallback stream (tier ${resolution.tierUsed})"
                        )
                    }
                    else -> null
                }
                if (candidate != null) {
                    val httpFactory = SmartTubeExoPlayerFactory.createStreamDataSourceFactory(
                        userAgent = candidate.userAgent
                    )
                    val sourceFactory = DefaultMediaSourceFactory(httpFactory)
                    runCatching {
                        playerRef.setMediaSource(
                            buildStreamMediaSource(
                                sourceFactory = sourceFactory,
                                stream = candidate.stream,
                                captions = details?.captions.orEmpty()
                            )
                        )
                        if (resumePosMs > 0L) {
                            playerRef.seekTo(resumePosMs)
                        }
                        playerRef.prepare()
                        playerRef.play()
                        errorMessage = null
                    }
                } else if (sourceError != null) {
                    val httpCode = (sourceError.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                    errorMessage = if (httpCode != null) {
                        "Playback HTTP $httpCode (${sourceError.errorCodeName})"
                    } else {
                        "Playback error: ${sourceError.errorCodeName}"
                    }
                }
            }
        }
    }

    // Kept fresh so the long-lived ExoPlayer listener never calls a stale callback.
    val onPlaybackEndedUpdated = rememberUpdatedState(onPlaybackEnded)

    val exoPlayer = remember(videoId) {
        SmartTubeExoPlayerFactory.create(
            context = context,
            isTvDongle = isTv,
            maxHeight = effectiveMaxVideoHeight,
            preferredAudioLanguage = preferredAudioLanguage
        ).apply {
            // Keep the CPU and network awake in the background; otherwise the decoder
            // stalls once the device dozes and audio silently stops.
            setWakeMode(C.WAKE_MODE_NETWORK)
            playWhenReady = true
            repeatMode = Player.REPEAT_MODE_OFF
            trackSelectionParameters = trackSelectionParameters
                .buildUpon()
                .apply {
                    if (preferredAudioLanguage.isNotBlank() && preferredAudioLanguage != "auto") {
                        setPreferredAudioLanguage(preferredAudioLanguage)
                    } else {
                        setPreferredAudioLanguage(null)
                    }
                }
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        isBuffering = playbackState == Player.STATE_BUFFERING
                        if (playbackState == Player.STATE_ENDED) {
                            // Never replay the same stream while the end handler runs.
                            playWhenReady = false
                            pause()
                            onPlaybackEndedUpdated.value()
                        }
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        // Subtitle sources can become available after the user picks a track.
                        val label = latestCaption.value
                        if (label != "Off") {
                            val captions = details?.captions.orEmpty()
                            applyCaptionTrackSelection(
                                this@apply,
                                resolveCaptionTrack(captions, label),
                                isGenericCaptionSelection(label)
                            )
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val playerRef = this@apply
                        val resumePosMs = playerRef.currentPosition
                            .coerceAtLeast(snapshot.posMs)
                            .coerceAtLeast(0L)
                        recoverWithNextCandidateOrFallback(
                            playerRef = playerRef,
                            resumePosMs = resumePosMs,
                            sourceError = error,
                            startTier = 2
                        )
                    }
                })
            }
    }

    // Apply text and audio language selection parameters
    LaunchedEffect(videoId, exoPlayer, preferredAudioLanguage) {
        currentCaption = "Off"
        captionsEnabled = false
        fallbackCaptions = emptyList()
        fallbackVttText = null
        val targetAudioLang = if (preferredAudioLanguage.isBlank() || preferredAudioLanguage.equals("auto", ignoreCase = true)) null else preferredAudioLanguage
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setPreferredTextLanguage(null)
            .setPreferredAudioLanguage(targetAudioLang)
            .build()
    }

    // Settings can change while a video is open. Update the cap in place instead of
    // recreating the player (which would drop the current media source and surface).
    LaunchedEffect(exoPlayer, effectiveMaxVideoHeight) {
        val height = if (effectiveMaxVideoHeight > 0) effectiveMaxVideoHeight else 2160
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(((height * 16f / 9f).toInt()).coerceAtLeast(2), height)
            .build()
    }

    fun playCandidate(candidate: PlayableCandidate) {
        val activeToken = details?.resolvedVisitorData ?: visitorData
        val headers = buildMap {
            if (!activeToken.isNullOrBlank()) put("X-Goog-Visitor-Id", activeToken)
        }
        val httpFactory = SmartTubeExoPlayerFactory.createStreamDataSourceFactory(
            userAgent = candidate.userAgent,
            headers = headers
        )
        val sourceFactory = DefaultMediaSourceFactory(httpFactory)

        exoPlayer.setMediaSource(
            buildStreamMediaSource(
                sourceFactory = sourceFactory,
                stream = candidate.stream,
                captions = details?.captions.orEmpty()
            )
        )
        if (pendingResumeMs > 0L) {
            exoPlayer.seekTo(pendingResumeMs)
            snapshot.canSave = true
        }
        exoPlayer.prepare()
        exoPlayer.play()
        PlaybackSessionHolder.attachOfflinePlayer(
            context = context,
            exoPlayer = exoPlayer,
            videoId = videoId,
            title = details?.title ?: fallbackTitle.orEmpty(),
            channelName = details?.channelName ?: fallbackChannel.orEmpty()
        )
    }

    // Stall & rebuffer recovery watchdog: on Google TV (or throttled streams), ExoPlayer can
    // start playing and then get stuck in STATE_BUFFERING or frozen at a timestamp without
    // throwing PlaybackException. Detect stalls and recover cleanly at the current position.
    LaunchedEffect(exoPlayer, videoId, useFallbackPlayer) {
        if (useFallbackPlayer) return@LaunchedEffect
        var lastObservedPosMs = -1L
        var stalledSeconds = 0
        var healthySeconds = 0
        while (true) {
            delay(1_000L)
            if (isLoading || errorMessage != null || isScrubbing || isGestureScrubbing) {
                stalledSeconds = 0
                continue
            }
            val state = exoPlayer.playbackState
            val wantsPlay = exoPlayer.playWhenReady
            val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val durMs = exoPlayer.duration.coerceAtLeast(0L)
            val nearEnd = durMs > 0L && posMs >= durMs - 1_500L

            if (!wantsPlay || state == Player.STATE_ENDED || exoPlayer.mediaItemCount == 0) {
                stalledSeconds = 0
                lastObservedPosMs = posMs
                continue
            }

            val isStuckBuffering = state == Player.STATE_BUFFERING
            val isStuckReady = state == Player.STATE_READY && !nearEnd && lastObservedPosMs >= 0L && posMs == lastObservedPosMs
            val isUnexpectedIdle = state == Player.STATE_IDLE

            if (isStuckBuffering || isStuckReady || isUnexpectedIdle) {
                healthySeconds = 0
                stalledSeconds++
                val thresholdSeconds = if (isUnexpectedIdle) 2 else 8
                if (stalledSeconds >= thresholdSeconds && stallRecoveryAttempts < 3) {
                    val resumePosMs = posMs.coerceAtLeast(snapshot.posMs)
                    val attempt = stallRecoveryAttempts
                    stallRecoveryAttempts = attempt + 1
                    stalledSeconds = 0
                    Log.w(
                        "FRONTPORCH_PERF",
                        "Playback stall detected on $videoId (state=$state pos=${resumePosMs}ms attempt=${attempt + 1}); recovering"
                    )
                    if (attempt == 0 && !isUnexpectedIdle) {
                        // First attempt: re-kick the active media source from the current position.
                        runCatching {
                            if (resumePosMs > 0L) exoPlayer.seekTo(resumePosMs)
                            exoPlayer.prepare()
                            exoPlayer.play()
                        }
                    } else {
                        // Subsequent attempts: switch to the next candidate or higher-tier fallback.
                        recoverWithNextCandidateOrFallback(
                            playerRef = exoPlayer,
                            resumePosMs = resumePosMs,
                            sourceError = null,
                            startTier = (attempt + 1).coerceIn(2, 4)
                        )
                    }
                }
            } else {
                stalledSeconds = 0
                if (posMs > lastObservedPosMs) {
                    healthySeconds++
                    if (healthySeconds >= 5 && stallRecoveryAttempts > 0) {
                        stallRecoveryAttempts = 0
                    }
                }
            }
            lastObservedPosMs = posMs
        }
    }

    // 1. Load SponsorBlock segments for the active video
    LaunchedEffect(videoId, sponsorBlockEnabled) {
        skippedUuids.clear()
        rawSegments = if (sponsorBlockEnabled) {
            sponsorBlockRepo.getSegments(videoId)
        } else {
            emptyList()
        }

        val saved = watchProgressRepository.positionFor(videoId)
        // An explicit link timestamp wins over saved resume, no matter how early it is.
        val explicitStartMs = startAtMs.coerceAtLeast(0L)
        val startAt = if (explicitStartMs > 0L) {
            explicitStartMs
        } else if (saved != null && saved > 3000L) {
            saved
        } else {
            0L
        }

        snapshot.posMs = startAt
        snapshot.canSave = (startAt == 0L)

        pendingResumeMs = startAt
        watchedPositionMs = startAt
        savedPositionLoaded = true
    }

    // Persist position immediately on app backgrounding, screen locks, or player close
    DisposableEffect(lifecycleOwner, videoId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                saveSnapshotNow(isPlaybackEnding = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveSnapshotNow(isPlaybackEnding = true)
        }
    }

    // Keep progress in sync for ExoPlayer and apply initial resume seek
    LaunchedEffect(exoPlayer, videoId, savedPositionLoaded, hasPreviousVideo, hasNextVideo) {
        if (!savedPositionLoaded) return@LaunchedEffect
        while (true) {
            if (!useFallbackPlayer) {
                val duration = exoPlayer.duration
                if (duration > 0L) {
                    videoDurationMs = duration
                    snapshot.durMs = duration
                    if (!isScrubbing && !isGestureScrubbing) {
                        watchedPositionMs = exoPlayer.currentPosition.coerceIn(0L, duration)
                        snapshot.posMs = watchedPositionMs
                    }
                } else {
                    videoDurationMs = 0L
                    if (!isScrubbing && !isGestureScrubbing) {
                        watchedPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        snapshot.posMs = watchedPositionMs
                    }
                }
                localIsPlaying = exoPlayer.isPlaying
                PlaybackSessionHolder.updatePlayState(exoPlayer.isPlaying)
                PlaybackSessionHolder.updateProgress(
                    positionMs = watchedPositionMs,
                    durationMs = videoDurationMs,
                    hasPrevious = hasPreviousVideo,
                    hasNext = hasNextVideo,
                    bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
                )

                if (!snapshot.canSave && exoPlayer.playbackState == Player.STATE_READY) {
                    val shouldSeek = pendingResumeMs > 0L &&
                        (startAtMs > 0L || pendingResumeMs > 3000L)
                    if (shouldSeek) {
                        exoPlayer.seekTo(pendingResumeMs)
                    }
                    snapshot.canSave = true
                }

                if (snapshot.canSave && videoDurationMs > 0L && watchedPositionMs > 0L) {
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastRoomSaveTimeMs >= 10_000L) {
                        lastRoomSaveTimeMs = nowMs
                        saveSnapshotNow()
                    }
                }
            }
            delay(if (!useFallbackPlayer && !exoPlayer.isPlaying) 1000L else 250L)
        }
    }

    // Seek helper shared by auto-skip and manual-skip actions
    fun jumpToSeconds(targetSec: Float) {
        currentSeconds = targetSec.toLong()
        snapshot.pos = targetSec.toLong()
        val jumpToMs = (targetSec * 1000f).toLong()
        watchedPositionMs = jumpToMs
        if (!useFallbackPlayer) {
            exoPlayer.seekTo(jumpToMs)
        }
        webViewRef?.evaluateJavascript(
            """
            (function() {
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.seekTo === 'function') mp.seekTo($targetSec, true);
                var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                if (v && isFinite(v.duration)) v.currentTime = $targetSec;
            })();
            """.trimIndent(),
            null
        )
    }

    // A second link to the same video can arrive while it is already open. Apply the new
    // timestamp without remounting the player (initial startup is handled by pendingResumeMs).
    var lastAppliedStartMs by remember(videoId) { mutableLongStateOf(startAtMs.coerceAtLeast(0L)) }
    LaunchedEffect(videoId, startAtMs) {
        val target = startAtMs.coerceAtLeast(0L)
        if (target != lastAppliedStartMs) {
            // Keep the pending resume value in sync so a WebView created later uses the
            // new link's timestamp rather than the one from the previous open.
            pendingResumeMs = target
            if (target > 0L) {
                jumpToSeconds(target / 1000f)
                snapshot.canSave = true
            } else {
                watchedPositionMs = 0L
                currentSeconds = 0L
                snapshot.posMs = 0L
            }
        }
        lastAppliedStartMs = target
    }

    fun seekRelativeSeconds(deltaSec: Long) {
        val baseSec = watchedPositionMs / 1000L
        val target = (baseSec + deltaSec).coerceIn(0L, (videoDurationMs / 1000L).coerceAtLeast(0L))
        currentSeconds = target
        snapshot.pos = target
        watchedPositionMs = target * 1000L
        snapshot.canSave = true
        saveSnapshotNow()
        if (!useFallbackPlayer) {
            exoPlayer.seekTo(target * 1000L)
        }
        webViewRef?.evaluateJavascript(
            """
            (function() {
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.seekTo === 'function') mp.seekTo($target, true);
                var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                if (v && isFinite(v.duration)) v.currentTime = $target;
            })();
            """.trimIndent(),
            null
        )
    }

    fun evaluateSponsorSegments(currentSec: Float) {
        if (currentSec < 0f || !sponsorBlockEnabled || activeSegments.isEmpty()) return

        // 1. AUTO_SKIP: jump immediately and show a brief toast
        val autoHit = activeSegments.firstOrNull { seg ->
            val mode = categoryBehaviors[seg.category] ?: seg.category.defaultBehavior
            mode == SponsorSkipBehavior.AUTO_SKIP &&
                seg.actionType == "skip" &&
                seg.uuid !in skippedUuids &&
                currentSec >= (seg.startSec - 0.25f) &&
                currentSec < (seg.endSec - 0.10f)
        }
        if (autoHit != null) {
            skippedUuids.add(autoHit.uuid)
            val totalDurSec = if (!useFallbackPlayer && exoPlayer.duration > 0L) exoPlayer.duration / 1000f else (videoDurationMs / 1000f)
            val isEndOfVideo = totalDurSec > 0f && autoHit.endSec >= (totalDurSec - 0.75f)
            val targetSec = if (isEndOfVideo) totalDurSec else autoHit.endSec
            jumpToSeconds(targetSec)
            skipBannerText = "Skipped ${autoHit.category.title}"
            return
        }
    }

    // 2. Fast 200ms watcher to auto-skip YouTube ads and SponsorBlock segments
    LaunchedEffect(videoId, webViewRef, exoPlayer, activeSegments, categoryBehaviors, sponsorBlockEnabled, useFallbackPlayer) {
        while (true) {
            delay(200L)
            if (isScrubbing) continue

            if (useFallbackPlayer) {
                val wv = webViewRef ?: continue
                wv.evaluateJavascript(
                    """
                    (function() {
                        var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                        var videos = Array.prototype.slice.call(document.querySelectorAll('video'));
                        var v = document.querySelector('video.html5-main-video') || videos[0];
                        if (!v) return 'NO_VIDEO';

                        if (typeof window.__fpSkipAd === 'function') {
                            try { if (window.__fpSkipAd()) return 'AD_SKIPPED'; } catch (e) {}
                        }

                        // A previous ad may have left a video element sped up. Restore every
                        // element before deciding whether a new ad is actually showing.
                        for (var i = 0; i < videos.length; i++) {
                            if (videos[i].playbackRate > 2.0) {
                                try { videos[i].playbackRate = 1.0; } catch (e) {}
                            }
                        }

                        var adShowing = !!(mp && (
                            mp.classList.contains('ad-showing') ||
                            mp.classList.contains('ad-interrupting') ||
                            (typeof mp.getAdState === 'function' && mp.getAdState() > 0)
                        ));
                        var adOverlays = document.querySelectorAll('.ytp-ad-player-overlay, .ytp-ad-image-overlay, .ytp-ad-text-overlay, .ytp-ad-action-interstitial');
                        for (var a = 0; a < adOverlays.length; a++) {
                            var acs = window.getComputedStyle(adOverlays[a]);
                            if (acs.display !== 'none' && acs.visibility !== 'hidden' && adOverlays[a].getClientRects().length > 0) {
                                adShowing = true;
                                break;
                            }
                        }
                        var skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-slot button, .ytp-ad-skip-button-container button');
                        var skipActionable = false;
                        if (skipBtn && !skipBtn.disabled && skipBtn.getAttribute('aria-disabled') !== 'true') {
                            var s = window.getComputedStyle(skipBtn);
                            skipActionable = s.display !== 'none' && s.visibility !== 'hidden' && skipBtn.getClientRects().length > 0;
                        }

                        // Only YouTube's own player state may trigger the speed-seek.
                        // Ad containers and skip buttons stay in the DOM when no ad is
                        // running, so treating their mere presence as an ad seeked the
                        // real video to its end and left it stuck at 16x speed.
                        if (adShowing) {
                            if (skipActionable) {
                                try { skipBtn.click(); } catch (e) {}
                            }

                            // Ads use a separate short video element when one exists. Never
                            // seek the main content element - that is what jumped videos
                            // straight to the end.
                            var adV = null;
                            for (var j = 0; j < videos.length; j++) {
                                var candidate = videos[j];
                                if (candidate === v) continue;
                                if (isFinite(candidate.duration) && candidate.duration > 0 && candidate.duration <= 180) {
                                    if (!adV || (!candidate.paused && adV.paused)) adV = candidate;
                                }
                            }
                            if (adV) {
                                try {
                                    adV.muted = true;
                                    adV.playbackRate = 16.0;
                                    adV.currentTime = adV.duration;
                                } catch (e) {}
                            }
                            return 'AD_SKIPPED';
                        }

                        if (skipActionable) {
                            try { skipBtn.click(); } catch (e) {}
                            return 'AD_SKIPPED';
                        }

                        if (v.paused || !isFinite(v.currentTime)) return 'PAUSED';
                        var dur = isFinite(v.duration) ? v.duration : 0;
                        return v.currentTime + '|' + dur;
                    })();
                    """.trimIndent()
                ) { raw ->
                    val cleaned = raw?.trim('"') ?: return@evaluateJavascript
                    val parts = cleaned.split("|")
                    if (parts.size != 2) return@evaluateJavascript

                    val currentSec = parts[0].toFloatOrNull() ?: return@evaluateJavascript
                    val totalDurSec = parts[1].toFloatOrNull() ?: 0f

                    if (sponsorBlockEnabled && activeSegments.isNotEmpty()) {
                        val autoHit = activeSegments.firstOrNull { seg ->
                            val mode = categoryBehaviors[seg.category] ?: seg.category.defaultBehavior
                            mode == SponsorSkipBehavior.AUTO_SKIP &&
                                seg.actionType == "skip" &&
                                seg.uuid !in skippedUuids &&
                                currentSec >= (seg.startSec - 0.25f) &&
                                currentSec < (seg.endSec - 0.10f)
                        }

                        if (autoHit != null) {
                            skippedUuids.add(autoHit.uuid)
                            val isEndOfVideo = totalDurSec > 0f && autoHit.endSec >= (totalDurSec - 0.75f)
                            val targetSec = if (isEndOfVideo) totalDurSec else autoHit.endSec
                            jumpToSeconds(targetSec)
                            skipBannerText = "Skipped ${autoHit.category.title}"
                        }
                    }
                }
            } else {
                evaluateSponsorSegments(exoPlayer.currentPosition / 1000f)
            }
        }
    }

    // Auto-hide the brief "Skipped ..." pill after 2.2 seconds
    LaunchedEffect(skipBannerText) {
        if (skipBannerText != null) {
            delay(2200L)
            skipBannerText = null
        }
    }

    // Poll fallback WebView player for progress, duration & resume seek
    LaunchedEffect(
        useFallbackPlayer,
        webViewRef,
        savedPositionLoaded,
        hasPreviousVideo,
        hasNextVideo
    ) {
        if (!useFallbackPlayer || !savedPositionLoaded) return@LaunchedEffect
        while (true) {
            delay(500)
            val wv = webViewRef ?: continue
            val shouldSeek = !snapshot.canSave && pendingResumeMs > 0L &&
                (startAtMs > 0L || pendingResumeMs > 3000L)
            val pendingSeekSec = if (shouldSeek) pendingResumeMs / 1000L else -1L

            wv.evaluateJavascript(
                """
                (function() {
                    // Keep YouTube's player unmuted - mobile web can re-mute on
                    // quality/ad transitions without any visible control.
                    var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    if (mp) {
                        try { if (typeof mp.unMute === 'function') mp.unMute(); } catch (e) {}
                        try { if (typeof mp.setVolume === 'function') mp.setVolume(100); } catch (e) {}
                    }
                    var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                    if (!v) return '0';
                    if (typeof window.__fpSkipAd === 'function') {
                        try { window.__fpSkipAd(); } catch (e) {}
                    }
                    if (v.muted) v.muted = false;
                    if (v.volume < 1) v.volume = 1.0;

                    // While an ad is running the video element reports ad duration and
                    // position. Publishing those would overwrite the real video's duration
                    // and corrupt resume/SponsorBlock math, so skip this sample entirely.
                    var adActive = !!(mp && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting')));
                    if (adActive) return '1|0|0|0|1';

                    var target = $pendingSeekSec;
                    var seekVerified = (target <= 0);

                    if (target > 0) {
                        if (Math.abs(v.currentTime - target) > 3.0) {
                            if (mp && typeof mp.seekTo === 'function') {
                                mp.seekTo(target, true);
                            }
                            if (v.readyState >= 1) {
                                v.currentTime = target;
                            }
                        } else if (!v.seeking && v.readyState >= 3) {
                            seekVerified = true;
                        }
                    }

                    var playing = (!v.paused && !v.ended && v.readyState >= 2) ? 1 : 0;
                    var pos = isFinite(v.currentTime) ? Math.floor(v.currentTime) : 0;
                    var dur = (isFinite(v.duration) && v.duration > 0) ? Math.floor(v.duration) : 0;
                    return playing + '|' + pos + '|' + dur + '|' + (seekVerified ? 1 : 0) + '|0';
                })();
                """.trimIndent()
            ) { raw ->
                val parts = raw?.trim('"')?.split("|") ?: return@evaluateJavascript
                if (parts.size >= 5) {
                    if (parts[4] == "1") return@evaluateJavascript
                    val nowPlaying = parts[0] == "1"
                    val posSec = parts[1].toLongOrNull() ?: 0L
                    val durSec = parts[2].toLongOrNull() ?: 0L
                    val posMs = posSec * 1000L
                    val durMs = durSec * 1000L
                    val seekVerified = parts.getOrNull(3) == "1"

                    if (localIsPlaying != nowPlaying) {
                        localIsPlaying = nowPlaying
                        PlaybackSessionHolder.updatePlayState(nowPlaying)
                    }

                    PlaybackSessionHolder.updateProgress(
                        positionMs = posMs,
                        durationMs = durMs,
                        hasPrevious = hasPreviousVideo,
                        hasNext = hasNextVideo
                    )

                    if (durMs > 0L) {
                        videoDurationMs = durMs
                        snapshot.durMs = durMs
                    }

                    if (seekVerified) {
                        snapshot.canSave = true
                        if (!isScrubbing && !isGestureScrubbing) {
                            watchedPositionMs = posMs
                            snapshot.posMs = posMs
                        }
                        saveSnapshotNow()
                    }
                }
            }
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    // A scrub from the notification/lock screen is applied by PlaybackSessionHolder;
    // mirror it into the in-app player state so the controls and resume position agree.
    DisposableEffect(videoId, exoPlayer) {
        val seekCallback: (Long) -> Unit = { ms ->
            currentSeconds = ms / 1000L
            watchedPositionMs = ms
            snapshot.posMs = ms
            snapshot.canSave = true
        }
        PlaybackSessionHolder.onSeekToMs = seekCallback
        // The online ExoPlayer is not attached to PlaybackSessionHolder, so the car screen
        // cannot pause it through setPlaying(). Expose a direct pause hook instead.
        val pauseCallback: () -> Unit = { exoPlayer.pause() }
        PlaybackSessionHolder.onPauseForExternalPlayback = pauseCallback
        onDispose {
            if (PlaybackSessionHolder.onSeekToMs === seekCallback) {
                PlaybackSessionHolder.onSeekToMs = null
            }
            if (PlaybackSessionHolder.onPauseForExternalPlayback === pauseCallback) {
                PlaybackSessionHolder.onPauseForExternalPlayback = null
            }
        }
    }

    LaunchedEffect(videoId, localVideoPath) {
        // A restored database can point at a media file that no longer exists (Auto Backup
        // skips the large videos). Treat that like a normal online video rather than handing
        // ExoPlayer a dead path and leaving a black surface.
        if (!localVideoPath.isNullOrBlank() && isDownloadedMediaAvailable(localVideoPath)) {
            isLoading = false
            val t = fallbackTitle.orEmpty()
            val c = fallbackChannel.orEmpty()
            // One-time repair of downloads corrupted by the old ID3-prepending embedder.
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                repairDownloadedMediaFile(context, localVideoPath)
            }
            val fileUri = resolveDownloadedMediaUri(localVideoPath)
            exoPlayer.setMediaItem(MediaItem.fromUri(fileUri))
            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            exoPlayer.prepare()
            exoPlayer.play()
            PlaybackSessionHolder.attachOfflinePlayer(
                context = context,
                exoPlayer = exoPlayer,
                videoId = videoId,
                title = t,
                channelName = c
            )
            return@LaunchedEffect
        }

        isLoading = true
        errorMessage = null
        useFallbackPlayer = false

        val startTime = System.currentTimeMillis()
        Log.d("FRONTPORCH_PERF", "Video load started for videoId=$videoId at $startTime")
        // Run the StreamAutoResolver fallback in parallel from the start.
        // loadFullVideo's sequential client chain can burn ~40s on timeouts
        // (ending in a bot-gate rejection) before failing, and previously the
        // fallback only ran when it *succeeded* with zero candidates — a total
        // loadFullVideo failure dead-ended on an error with no fallback at all.
        suspend fun runStreamAutoFallback(): PlayableCandidate? {
            val resolveStart = System.currentTimeMillis()
            val resolution = runCatching {
                StreamAutoResolver(
                    context,
                    okHttpClient.newBuilder().dispatcher(shortsResolveDispatcher).build()
                ).resolve(
                    videoId,
                    preferredAudioLanguage = preferredAudioLanguage,
                    maxHeight = effectiveMaxVideoHeight
                )
            }.getOrNull()
            Log.d(
                "FRONTPORCH_PERF",
                "Stream resolution completed in ${System.currentTimeMillis() - resolveStart}ms" +
                    " (${(resolution as? ResolveResult.Success)?.tierUsed?.let { "tier $it" } ?: "failed"})"
            )
            return when (resolution) {
                is ResolveResult.Success -> when (val source = resolution.source) {
                    is ResolvedPlaybackSource.SingleStream -> PlayableCandidate(
                        stream = ResolvedStream.Single(source.url),
                        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                        clientLabel = "Direct stream (tier ${resolution.tierUsed})"
                    )
                    is ResolvedPlaybackSource.AdaptivePair -> PlayableCandidate(
                        stream = ResolvedStream.Adaptive(source.videoUrl, source.audioUrl),
                        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                        clientLabel = "Direct stream (tier ${resolution.tierUsed})"
                    )
                }
                else -> null
            }
        }

        val fallbackDeferred = resolverScope.async { runStreamAutoFallback() }

        // Cap the metadata/client chain: its clients run sequentially and a
        // throttled session can burn ~40s in timeouts before the already-running
        // fallback (started above) is even consulted. On timeout we fall into
        // the same failure path and play the fallback candidate instead.
        val loadedResult = runCatching {
            withTimeoutOrNull(10_000L) {
                videoService.loadFullVideo(
                    videoId = videoId,
                    fallbackVisitorData = visitorData,
                    preferredAudioLanguage = preferredAudioLanguage,
                    maxVideoHeight = effectiveMaxVideoHeight,
                    targetVideoFps = targetVideoFps,
                    allowAv1 = allowAv1,
                    preferHardwareSafeCodecs = isTv
                )
            }
        }.getOrNull() ?: Result.failure(java.io.IOException("loadFullVideo timed out"))

        loadedResult
            .onSuccess { loaded ->
                val loadTime = System.currentTimeMillis() - startTime
                Log.d("FRONTPORCH_PERF", "loadFullVideo completed in ${loadTime}ms with ${loaded.candidates.size} candidates")
                details = loaded
                candidateIndex = 0

                val immediateCandidate = loaded.candidates.firstOrNull()
                if (immediateCandidate != null) {
                    fallbackDeferred.cancel()
                    isLoading = false
                    val playStart = System.currentTimeMillis()
                    playCandidate(immediateCandidate)
                    Log.d("FRONTPORCH_PERF", "playCandidate prepared in ${System.currentTimeMillis() - playStart}ms")
                    errorMessage = null
                } else {
                    Log.d("FRONTPORCH_PERF", "0 candidates found, using StreamAutoResolver fallback...")
                    val candidate = fallbackDeferred.await()
                    if (candidate != null) {
                        candidateIndex = 0
                        playCandidate(candidate)
                        errorMessage = null
                    } else {
                        // Every Innertube/NewPipe/host path failed (typically
                        // bot detection): play in the browser WebView instead,
                        // whose real JS session passes checks bare clients fail.
                        Log.d("FRONTPORCH_PERF", "All resolvers failed; engaging WebView browser fallback")
                        useFallbackPlayer = true
                        errorMessage = null
                    }
                    isLoading = false
                }
            }
            .onFailure { err ->
                Log.e("FRONTPORCH_PERF", "loadFullVideo failed: ${err.message}", err)
                // loadFullVideo's clients were bot-gated/timed out; the parallel
                // fallback (NewPipe → Innertube → raced hosts) is the way out,
                // and if that also fails the browser WebView player is last.
                val candidate = fallbackDeferred.await()
                if (candidate != null) {
                    candidateIndex = 0
                    playCandidate(candidate)
                    errorMessage = null
                } else {
                    Log.d("FRONTPORCH_PERF", "All resolvers failed; engaging WebView browser fallback")
                    useFallbackPlayer = true
                    errorMessage = null
                }
                isLoading = false
            }

        comments = videoService.fetchVideoComments(videoId, visitorData)
    }

    // Stream resolution can fail while caption tracks are still available. Fetch them
    // separately so the fallback WebView player also has real caption options.
    LaunchedEffect(videoId, useFallbackPlayer, details) {
        if (!useFallbackPlayer || !details?.captions.isNullOrEmpty()) return@LaunchedEffect
        fallbackCaptions = videoService.fetchCaptionTracksOnly(videoId)
    }

    // Download the selected WebVTT body in Kotlin. The WebView loads m.youtube.com, so a
    // direct fetch of www.youtube.com/api/timedtext would be blocked by CORS.
    LaunchedEffect(videoId, useFallbackPlayer, currentCaption, activeCaptions) {
        if (!useFallbackPlayer) return@LaunchedEffect
        fallbackVttText = resolveCaptionTrack(activeCaptions, currentCaption)
            ?.let { videoService.fetchCaptionVtt(it) }
    }

    // YouTube's web player can re-enable captions by itself after ads or quality changes.
    // Re-assert the user's choice whenever caption settings or track data changes.
    LaunchedEffect(useFallbackPlayer, webViewRef, captionsEnabled, currentCaption, fallbackVttText) {
        if (!useFallbackPlayer || webViewRef == null) return@LaunchedEffect
        val track = resolveCaptionTrack(latestActiveCaptions.value, latestCaption.value)
        applyClosedCaptionsJs(
            webView = webViewRef,
            enabled = latestCaptionsEnabled.value,
            vttText = latestFallbackVttText.value,
            label = track?.label.orEmpty()
        )
    }

    // Seamless orientation changes without recreating Activity or WebView
    DisposableEffect(isLandscape) {
        val window = (context as? android.app.Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (isLandscape) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    // Shared by the surface layer (hidden progress bar) and the foreground controls.
    val durationSeconds = videoDurationMs / 1000L
    val sliderValue = if (isScrubbing) {
        scrubFraction
    } else if (durationSeconds > 0L) {
        (watchedPositionMs.toFloat() / videoDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val playerContent: @Composable () -> Unit = {
        PlayerGestureOverlay(
            gesturesEnabled = playerGesturesEnabled,
            pullDownEnabled = playerGesturesEnabled,
            isPlaying = localIsPlaying,
            isControlsVisible = showControls,
            videoId = videoId,
            durationMs = videoDurationMs,
            currentPositionMs = watchedPositionMs,
            onTogglePlayPause = { PlaybackSessionHolder.togglePlayPause() },
            onSeekRelative = { deltaMs -> seekRelativeSeconds(deltaMs / 1000L) },
            onSeekToMs = { targetMs -> jumpToSeconds((targetMs / 1000L).toFloat()) },
            onSingleTap = {
                if (showExpandedControls) {
                    showControls = !showControls
                    if (showControls) controlsResetToken++
                }
            },
            onShowControls = {
                if (showExpandedControls) {
                    showControls = true
                    controlsResetToken++
                }
            },
            onPullDown = onPullDown,
            onPullDownEnd = onPullDownEnd,
            onScrubStart = { isGestureScrubbing = true },
            onScrubEnd = { isGestureScrubbing = false },
            modifier = (if (isLandscape) {
                Modifier.fillMaxSize()
            } else {
                Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            }).background(Color.Black),
            content = {
            key(videoId) {
                if (useFallbackPlayer) {
                    DisposableEffect(videoId) {
                        onDispose {
                            val wv = webViewRef
                            val lease = webViewLease
                            webViewRef = null
                            // Only release the instance this player actually obtained.
                            // The session holder may already have released it.
                            if (wv != null) WebViewPool.recycle(wv, lease)
                        }
                    }

                    AndroidView(
                        factory = { ctx ->
                            // Seed the Web player with the quality from Settings instead of
                            // a hard-coded 720p that silently overrode the user's choice.
                            val preferredWebQuality = if (maxVideoHeight > 0) maxVideoHeight else 720
                            WebViewPool.obtain(ctx).apply {
                                // Stock WebView UA minus the "; wv" marker: a real
                                // browser JS session (fresh cookies/visitor + PO
                                // token from the page's own player JS) passes bot
                                // checks that bare Innertube clients fail. (A
                                // Firefox Mobile UA string was A/B tested here and
                                // left the player black — UA/engine mismatch.)
                                settings.userAgentString = settings.userAgentString
                                    .replace("; wv", "")
                                    .replace("Version/4.0 ", "")

                                webChromeClient = object : android.webkit.WebChromeClient() {
                                    override fun getDefaultVideoPoster(): android.graphics.Bitmap {
                                        return android.graphics.Bitmap.createBitmap(
                                            1,
                                            1,
                                            android.graphics.Bitmap.Config.ARGB_8888
                                        )
                                    }
                                }
                                webViewClient = object : android.webkit.WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: android.webkit.WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val url = request?.url?.toString().orEmpty()
                                        if (isAdRequestUrl(url)) {
                                            return WebResourceResponse("text/plain", "utf-8", null)
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onPageStarted(
                                        view: android.webkit.WebView?,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?
                                    ) {
                                        val ccVal = if (latestCaptionsEnabled.value) "true" else "false"
                                        view?.evaluateJavascript(
                                            """
                                            try {
                                                var exp = Date.now() + 2592000000;
                                                localStorage.setItem('yt-player-quality', JSON.stringify({
                                                    data: JSON.stringify({ quality: $preferredWebQuality, previousQuality: $preferredWebQuality }),
                                                    expiration: exp,
                                                    creation: Date.now()
                                                }));
                                                localStorage.setItem('yt-player-caption-display-settings', JSON.stringify({
                                                    data: JSON.stringify({ visibility: $ccVal }),
                                                    expiration: exp,
                                                    creation: Date.now()
                                                }));
                                            } catch (e) {}
                                            """.trimIndent(),
                                            null
                                        )
                                    }

                                    override fun onPageCommitVisible(view: android.webkit.WebView?, url: String?) {
                                        injectCleanPlayerJs(view)
                                        applyClosedCaptionsJs(
                                            webView = view,
                                            enabled = latestCaptionsEnabled.value,
                                            vttText = latestFallbackVttText.value,
                                            label = resolveCaptionTrack(latestActiveCaptions.value, latestCaption.value)?.label.orEmpty()
                                        )
                                    }

                                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                        injectCleanPlayerJs(view)
                                        applyClosedCaptionsJs(
                                            webView = view,
                                            enabled = latestCaptionsEnabled.value,
                                            vttText = latestFallbackVttText.value,
                                            label = resolveCaptionTrack(latestActiveCaptions.value, latestCaption.value)?.label.orEmpty()
                                        )
                                    }
                                }

                                val startSec = pendingResumeMs / 1000L
                                val watchUrl = if (startSec > 0L) {
                                    "https://m.youtube.com/watch?v=$videoId&t=${startSec}s"
                                } else {
                                    "https://m.youtube.com/watch?v=$videoId"
                                }
                                loadUrl(watchUrl)
                                webViewRef = this
                                webViewLease = leaseId
                                PlaybackSessionHolder.attachWebPlayer(
                                    context = ctx,
                                    webView = this,
                                    videoId = videoId,
                                    title = details?.title ?: fallbackTitle.orEmpty(),
                                    channelName = details?.channelName ?: fallbackChannel.orEmpty(),
                                    hasPrevious = hasPreviousVideo,
                                    hasNext = hasNextVideo
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                val layoutRes = if (ctx.isTvDevice()) {
                                    R.layout.view_video_player_tv
                                } else {
                                    R.layout.view_video_player
                                }
                                (LayoutInflater.from(ctx).inflate(layoutRes, null) as PlayerView).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    useController = false
                                    isFocusable = false
                                    isFocusableInTouchMode = false
                                    player = exoPlayer
                                    keepScreenOn = true
                                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                                    setKeepContentOnPlayerReset(true)
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    (videoSurfaceView as? android.view.SurfaceView)?.background = null
                                }
                            },
                            update = { playerView ->
                                if (playerView.player !== exoPlayer) {
                                    playerView.player = exoPlayer
                                }
                                playerView.keepScreenOn = isPlaying
                                playerView.subtitleView?.apply {
                                    setStyle(
                                        androidx.media3.ui.CaptionStyleCompat(
                                            android.graphics.Color.WHITE,
                                            android.graphics.Color.TRANSPARENT,
                                            android.graphics.Color.TRANSPARENT,
                                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                                            android.graphics.Color.BLACK,
                                            null
                                        )
                                    )
                                    setFractionalTextSize(if (context.isTvDevice()) 0.032f else 0.048f)
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            if (isLoading || (isBuffering && !useFallbackPlayer && errorMessage == null)) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            // Embedded (draggable) players have nowhere else to print the error, so show it
            // over the black surface instead of leaving an unexplained blank video.
            errorMessage?.let { message ->
                if (!isLoading) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.78f))
                    ) {
                        Text(
                            text = message,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(24.dp)
                        )
                    }
                }
            }

            // Optional floating pill notification when a segment is skipped
            if (showExpandedControls && skipBannerText != null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.80f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 54.dp)
                ) {
                    Text(
                        text = skipBannerText.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }



            val showSlimProgressBar = !showControls && durationSeconds > 0L && showExpandedControls && controlsVisible &&
                (!isLandscape || isGestureScrubbing || isScrubbing)
            if (showSlimProgressBar) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                ) {
                    ThemedProgressBar(
                        progress = sliderValue,
                        isPlaying = isPlaying,
                        height = 3.dp,
                        activeColor = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        enableGyro = true,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (sponsorBlockEnabled && durationSeconds > 0L && activeSegments.isNotEmpty()) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val totalSec = durationSeconds.toFloat()
                            activeSegments.forEach { seg ->
                                val startFrac = (seg.startSec / totalSec).coerceIn(0f, 1f)
                                val endFrac = (seg.endSec / totalSec).coerceIn(startFrac, 1f)
                                val leftPx = startFrac * size.width
                                val widthPx = ((endFrac - startFrac) * size.width).coerceAtLeast(2.dp.toPx())

                                drawRect(
                                    color = seg.category.badgeColor.copy(alpha = 0.65f),
                                    topLeft = Offset(leftPx, 0f),
                                    size = Size(widthPx, size.height)
                                )
                            }
                        }
                    }
                }
            }
        },
        // Buttons and the scrubber must sit above the gesture layer; taps on the video
        // surface itself fall through to the gesture layer so they can reveal these.
        foregroundContent = {
            Box(modifier = Modifier.fillMaxSize()) {
            if (showExpandedControls) {
                VideoPlayerControlsOverlay(
                    visible = showControls && controlsVisible,
                    isPlaying = isPlaying,
                    onUserInteraction = { controlsResetToken++ },
                    getCurrentPositionMs = { watchedPositionMs },
                    durationSeconds = durationSeconds,
                    hasPreviousVideo = hasPreviousVideo,
                    hasNextVideo = hasNextVideo,
                    sponsorSegments = if (sponsorBlockEnabled) activeSegments else emptyList(),
                    showPipButton = showPipButton,
                    onEnterPip = onEnterPip,
                    currentQuality = currentQuality,
                    currentCaption = currentCaption,
                    availableQualities = availableQualities,
                    availableCaptions = availableCaptions,
                    onQualitySelected = { q ->
                        currentQuality = q
                        applyVideoQualityJs(webViewRef, q)
                    },
                    onCaptionSelected = { c ->
                        currentCaption = c
                        captionsEnabled = (c != "Off")
                        val selectedTrack = resolveCaptionTrack(activeCaptions, c)
                        if (!useFallbackPlayer) {
                            applyCaptionTrackSelection(exoPlayer, selectedTrack, isGenericCaptionSelection(c))
                        } else {
                            applyClosedCaptionsJs(
                                webView = webViewRef,
                                enabled = captionsEnabled,
                                vttText = if (captionsEnabled) fallbackVttText else null,
                                label = selectedTrack?.label.orEmpty()
                            )
                        }
                    },
                    onPreviousVideo = onPreviousVideo,
                    onReplay10 = { seekRelativeSeconds(-10L) },
                    onTogglePlayPause = { PlaybackSessionHolder.togglePlayPause() },
                    onForward10 = { seekRelativeSeconds(10L) },
                    onNextVideo = onNextVideo,
                    onSeekToSeconds = { targetSec ->
                        currentSeconds = targetSec
                        watchedPositionMs = targetSec * 1000L
                        snapshot.pos = targetSec
                        snapshot.canSave = true
                        saveSnapshotNow()
                        if (!useFallbackPlayer) {
                            exoPlayer.seekTo(targetSec * 1000L)
                        }
                        webViewRef?.evaluateJavascript(
                            """
                            (function() {
                                var mp = document.getElementById('movie_player');
                                if (mp && typeof mp.seekTo === 'function') mp.seekTo($targetSec, true);
                                var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                                if (v && isFinite(v.duration)) v.currentTime = $targetSec;
                            })();
                            """.trimIndent(),
                            null
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Speed / speed-limit pill (car sensor or GPS + OSM limit). Self-gates
            // on location permission and on having a real speed sample.
            SpeedLimitOverlay(
                visible = showControls && controlsVisible,
                okHttpClient = okHttpClient,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 54.dp)
            )
            }
            }
        )
    }

    if (embeddedMode) {
        playerContent()
    } else {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                playerContent()

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                if (!isLandscape) {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    ) {
                        item {
                            val displayTitle = details?.title ?: fallbackTitle ?: "Loading..."
                            val displayChannel = details?.channelName ?: fallbackChannel.orEmpty()

                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (displayChannel.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = displayChannel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Comments (${comments.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        items(items = comments, key = { it.id }) { comment ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = comment.author,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = comment.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (comment.likeCount.isNotEmpty() || comment.publishedTime.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = listOf(
                                            if (comment.likeCount.isNotEmpty()) "${comment.likeCount} likes" else "",
                                            comment.publishedTime
                                        ).filter { it.isNotEmpty() }.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Label shown in the player menu for the quality chosen in Settings. */
private fun qualityLabelForHeight(height: Int, fps: Int): String = when {
    height <= 0 -> "Auto"
    fps >= 60 -> "${height}p 60fps"
    else -> "${height}p"
}

private fun applyVideoQualityJs(webView: android.webkit.WebView?, quality: String) {
    val height = Regex("""(\d+)p""").find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val qCode = when (height) {
        1080 -> "hd1080"
        720 -> "hd720"
        480 -> "large"
        360 -> "medium"
        else -> "default"
    }
    webView?.evaluateJavascript(
        """
        (function() {
            var mp = document.getElementById('movie_player');
            if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                mp.setPlaybackQualityRange('$qCode');
            }
            if (mp && typeof mp.setPlaybackQuality === 'function') {
                mp.setPlaybackQuality('$qCode');
            }
        })();
        """.trimIndent(),
        null
    )
}

@OptIn(UnstableApi::class)
private fun buildStreamMediaSource(
    sourceFactory: DefaultMediaSourceFactory,
    stream: ResolvedStream,
    captions: List<CaptionTrack>
): MediaSource {
    val subtitles = captions.map { caption ->
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(caption.url))
            .setMimeType(MimeTypes.TEXT_VTT)
            .setLanguage(caption.languageCode)
            .setLabel(caption.label)
            .build()
    }
    return when (stream) {
        is ResolvedStream.Single -> sourceFactory.createMediaSource(
            MediaItem.Builder()
                .setUri(stream.url)
                .setSubtitleConfigurations(subtitles)
                .build()
        )
        is ResolvedStream.Adaptive -> {
            // DefaultMediaSourceFactory merges subtitle configurations into the video
            // source, so the text tracks arrive alongside the adaptive video/audio legs.
            val video = sourceFactory.createMediaSource(
                MediaItem.Builder()
                    .setUri(stream.videoUrl)
                    .setSubtitleConfigurations(subtitles)
                    .build()
            )
            val audio = sourceFactory.createMediaSource(MediaItem.fromUri(stream.audioUrl))
            MergingMediaSource(true, true, video, audio)
        }
    }
}

/**
 * "On" prefers human-authored captions and "Auto" prefers auto-generated captions.
 * Both select the track matching the device language before falling back to any
 * available track, so the CC menu only needs the three generic choices.
 */
internal fun resolveCaptionTrack(
    captions: List<CaptionTrack>,
    selection: String,
    locale: Locale = Locale.getDefault()
): CaptionTrack? {
    if (selection == "Off") return null
    if (selection != "On" && selection != "Auto") {
        return captions.firstOrNull { it.label == selection }
    }

    val preferAutoGenerated = selection == "Auto"
    val systemLanguageMatches = captions
        .map { it to it.systemLanguageMatchRank(locale) }
        .filter { (_, rank) -> rank > 0 }
        .sortedByDescending { (_, rank) -> rank }
        .map { (caption, _) -> caption }

    return systemLanguageMatches.firstOrNull { it.isAutoGenerated == preferAutoGenerated }
        ?: systemLanguageMatches.firstOrNull()
        ?: captions.firstOrNull { it.isAutoGenerated == preferAutoGenerated }
        ?: captions.firstOrNull()
}

private fun CaptionTrack.systemLanguageMatchRank(locale: Locale): Int {
    val captionTag = normalizedLanguageTag(languageCode)
    val systemTag = locale.normalizedTag()
    val systemLanguage = normalizedLanguage(locale.language)
    return when {
        captionTag == systemTag -> 4
        captionTag == systemLanguage -> 3
        captionTag.substringBefore('-') == systemLanguage -> 2
        else -> 0
    }
}

private fun Locale.normalizedTag(): String {
    val language = normalizedLanguage(this.language)
    val script = script.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
    val country = country.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
    return listOfNotNull(language, script, country).joinToString("-")
}

private fun normalizedLanguageTag(tag: String): String {
    val parts = tag.split('-', '_').filter { it.isNotBlank() }
    if (parts.isEmpty()) return ""
    val language = normalizedLanguage(parts[0])
    return if (parts.size > 1) "$language-${parts[1].lowercase(Locale.ROOT)}" else language
}

private fun normalizedLanguage(language: String): String =
    when (language.lowercase(Locale.ROOT)) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        else -> language.lowercase(Locale.ROOT)
    }

internal fun isGenericCaptionSelection(selection: String): Boolean =
    selection == "On" || selection == "Auto"

/** Selects the requested caption track, or fully disables text tracks for "Off". */
internal fun applyCaptionTrackSelection(
    player: ExoPlayer,
    caption: CaptionTrack?,
    enableIfNoTrack: Boolean = false
) {
    val builder = player.trackSelectionParameters.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)

    if (caption == null) {
        // With no parsed track to select, "On"/"Auto" still enable any embedded
        // text tracks (for example subtitles carried inside an HLS manifest).
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enableIfNoTrack)
            .setPreferredTextLanguage(null)
        player.trackSelectionParameters = builder.build()
        return
    }

    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setPreferredTextLanguage(caption.languageCode)

    // Prefer the exact track when it is already available; setPreferredTextLanguage
    // above still selects it if the subtitle tracks load a moment later.
    var override: TrackSelectionOverride? = null
    var languageFallback: TrackSelectionOverride? = null
    for (group in player.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_TEXT || !group.isSupported) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            if (format.label?.equals(caption.label, ignoreCase = true) == true) {
                override = TrackSelectionOverride(group.mediaTrackGroup, i)
                break
            }
            if (languageFallback == null && format.language.equals(caption.languageCode, ignoreCase = true)) {
                languageFallback = TrackSelectionOverride(group.mediaTrackGroup, i)
            }
        }
        if (override != null) break
    }
    (override ?: languageFallback)?.let { builder.setOverrideForType(it) }
    player.trackSelectionParameters = builder.build()
}

/**
 * Renders WebVTT captions directly inside the fallback WebView. YouTube's mobile player
 * exposes its own caption API, but it is unreliable in a WebView (the button is hidden by
 * our clean-player CSS and setOption often no-ops). Drawing the cues ourselves works for
 * Off/On/Auto and survives ads and quality changes.
 */
private fun applyClosedCaptionsJs(
    webView: android.webkit.WebView?,
    enabled: Boolean,
    vttText: String?,
    label: String
) {
    val wantJs = if (enabled) "true" else "false"
    val vttJs = JSONObject.quote(vttText.orEmpty())
    val labelJs = JSONObject.quote(label)
    webView?.evaluateJavascript(
        """
        (function() {
            var want = $wantJs;
            var vtt = $vttJs;
            var label = $labelJs;

            if (!window.__fpCcRuntimeInstalled) {
                window.__fpCcRuntimeInstalled = true;

                window.__fpCcParseTime = function(value) {
                    var parts = String(value || '0').split(':');
                    var seconds = parseFloat(parts[parts.length - 1]) || 0;
                    if (parts.length > 1) seconds += (parseInt(parts[parts.length - 2], 10) || 0) * 60;
                    if (parts.length > 2) seconds += (parseInt(parts[parts.length - 3], 10) || 0) * 3600;
                    return seconds;
                };

                window.__fpCcParseVtt = function(text) {
                    var cues = [];
                    var lines = String(text || '').replace(/\r/g, '').split('\n');
                    for (var i = 0; i < lines.length; i++) {
                        if (lines[i].indexOf('-->') < 0) continue;
                        var timing = lines[i].split('-->');
                        if (timing.length < 2) continue;
                        var start = window.__fpCcParseTime(timing[0].trim().split(' ')[0]);
                        var end = window.__fpCcParseTime(timing[1].trim().split(' ')[0]);
                        var cueLines = [];
                        i++;
                        while (i < lines.length && lines[i].trim() !== '') {
                            cueLines.push(lines[i]);
                            i++;
                        }
                        if (cueLines.length > 0) {
                            cues.push({ start: start, end: end, text: cueLines.join('\n') });
                        }
                    }
                    return cues;
                };

                window.__fpCcOverlay = function() {
                    var overlay = document.getElementById('fp-caption-overlay');
                    if (!overlay) {
                        overlay = document.createElement('div');
                        overlay.id = 'fp-caption-overlay';
                        overlay.style.cssText = 'position:fixed;left:0;right:0;bottom:13%;z-index:2147483647;' +
                            'text-align:center;pointer-events:none;color:#fff;' +
                            'white-space:pre-line;' +
                            'font:600 clamp(14px,2.8vw,32px)/1.25 Roboto,Arial,sans-serif;' +
                            'text-shadow:0 2px 4px #000,0 0 8px #000;display:none;';
                        (document.body || document.documentElement).appendChild(overlay);
                    }
                    return overlay;
                };

                window.__fpCcTick = function() {
                    var state = window.__fpCcState || {};
                    var overlay = window.__fpCcOverlay();
                    var video = document.querySelector('video.html5-main-video') || document.querySelector('video');
                    var cue = null;
                    if (state.enabled && video && state.cues && state.cues.length > 0) {
                        var t = video.currentTime;
                        for (var i = 0; i < state.cues.length; i++) {
                            var candidate = state.cues[i];
                            if (t >= candidate.start && t < candidate.end) {
                                cue = candidate;
                                break;
                            }
                        }
                    }
                    if (cue) {
                        overlay.textContent = cue.text.replace(/<[^>]*>/g, '');
                        overlay.style.display = 'block';
                    } else {
                        overlay.style.display = 'none';
                    }
                    requestAnimationFrame(window.__fpCcTick);
                };
                requestAnimationFrame(window.__fpCcTick);
            }

            var state = window.__fpCcState || (window.__fpCcState = {});
            var key = label + '|' + vtt.length;
            if (state.key !== key || state.enabled !== want) {
                state.key = key;
                state.enabled = want;
                state.cues = want && vtt ? window.__fpCcParseVtt(vtt) : [];
            }

            // Suppress YouTube's own caption renderer so cues are not duplicated.
            var style = document.getElementById('fp-cc-style');
            if (!style && document.head) {
                style = document.createElement('style');
                style.id = 'fp-cc-style';
                document.head.appendChild(style);
            }
            if (style) {
                style.textContent = '.ytp-caption-window-container, .ytp-caption-window-bottom, ' +
                    '.ytp-caption-window-top, .caption-window { display: none !important; }';
            }
            var button = document.querySelector('.ytp-subtitles-button, .ytp-subtitles-button-renderer, button[aria-label*="Subtitles"], button[title*="Subtitles"]');
            if (button) {
                var pressed = button.getAttribute('aria-pressed') === 'true' || button.classList.contains('ytp-button-selected');
                if (pressed) { try { button.click(); } catch (e) {} }
            }
        })();
        """.trimIndent(),
        null
    )
}

private fun formatDuration(totalSeconds: Long): String {
    return formatDurationSeconds(totalSeconds.toInt())
}

/** Ad/tracking hosts and URL markers that never serve the actual video content. */
private fun isAdRequestUrl(url: String): Boolean {
    if (url.isBlank()) return false
    val lower = url.lowercase(Locale.ROOT)
    val blockedHosts = listOf(
        "doubleclick.net", "googleadservices.com", "googlesyndication.com",
        "google-analytics.com", "googletagmanager.com", "adsense.com",
        "adservice.google.com", "googleadservices", "ad.youtube.com"
    )
    if (blockedHosts.any { lower.contains(it) }) return true
    val blockedPaths = listOf(
        "/pagead/", "/ads/", "/ad_", "/getvideoinfo", "/airwrap", "/instreamad"
    )
    return blockedPaths.any { lower.contains(it) }
}

private fun injectCleanPlayerJs(webView: android.webkit.WebView?) {
    webView?.evaluateJavascript(
        """
        (function() {
            try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; } });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; } });
                window.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
                document.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
                window.addEventListener('resize', function(e) { e.stopImmediatePropagation(); }, true);
            } catch (e) {}

            var style = document.getElementById('fp-clean-style');
            if (!style && document.head) {
                style = document.createElement('style');
                style.id = 'fp-clean-style';
                document.head.appendChild(style);
            }
            if (style) {
                style.textContent = `
                    ytm-mobile-topbar-renderer,
                    #header-bar,
                    .watch-below-the-player,
                    ytm-slim-video-metadata-section-renderer,
                    ytm-item-section-renderer,
                    ytm-single-column-watch-next-results-renderer > ytm-item-section-renderer,
                    /* Suppress all YouTube mobile & desktop player buttons, next/prev, and overlays */
                    ytm-custom-control,
                    .player-controls-background-container,
                    .player-controls-content,
                    .player-controls-top,
                    .player-controls-middle,
                    .player-controls-bottom,
                    .ytp-chrome-top,
                    .ytp-chrome-bottom,
                    .ytp-gradient-top,
                    .ytp-gradient-bottom,
                    .ytp-large-play-button,
                    .ytp-cued-thumbnail-overlay,
                    .ytp-spinner,
                    .ytp-ce-element,
                    .html5-endscreen,
                    .ytp-autonav-endscreen-upnext-container,
                    .ytp-upnext,
                    .ytp-videowall-still,
                    .ytp-pause-overlay,
                    /* Ad artwork/text shown as a post-roll overlay. Skip controls are
                       deliberately not hidden so the ad killer can still click them. */
                    .ytp-ad-image-overlay,
                    .ytp-ad-text-overlay,
                    .ytp-ad-player-overlay,
                    .ytp-ad-overlay-container,
                    .ytp-ad-action-interstitial,
                    .ytp-ad-bumper,
                    .ytp-ad-message-container,
                    .ytp-ad-preview-container,
                    .ytp-ad-progress-list,
                    .ytp-ad-module,
                    .ytp-ad-overlay-close-button,
                    .ytp-ad-click-overlay,
                    .ytp-ad-player-overlay-inflow,
                    .ytp-ad-player-overlay-layout,
                    .ytp-ad-player-overlay-skip-or-preview,
                    .ytp-ad-player-overlay-footer,
                    .ytp-ad-player-overlay-details,
                    .ytp-ad-info-dialog,
                    ytm-ad-badge-renderer,
                    ytm-autonav-overlay-renderer,
                    .ytm-autonav-bar,
                    .ytp-unmute,
                    .ytp-mute-button,
                    video::-webkit-media-controls-start-playback-button {
                        display: none !important;
                        opacity: 0 !important;
                        visibility: hidden !important;
                        pointer-events: none !important;
                    }
                    /* Full-screen ambient canvas/blur behind the player throttles the
                       decoder and causes audio to lead the video. */
                    ytm-cinematic-container-renderer,
                    #cinematics,
                    .ytp-ambient-light,
                    canvas.ytp-ambient-canvas {
                        display: none !important;
                        visibility: hidden !important;
                    }
                    html, body, ytm-app {
                        background: #000 !important;
                        overflow: hidden !important;
                        margin: 0 !important;
                        padding: 0 !important;
                        width: 100% !important;
                        height: 100% !important;
                    }
                    #player-container-id,
                    #player,
                    #movie_player,
                    .html5-video-container {
                        position: fixed !important;
                        top: 0 !important;
                        left: 0 !important;
                        right: 0 !important;
                        bottom: 0 !important;
                        width: 100% !important;
                        height: 100% !important;
                        margin: 0 !important;
                        padding: 0 !important;
                        z-index: 9999 !important;
                    }
                    video,
                    video.html5-main-video {
                        position: fixed !important;
                        top: 0 !important;
                        left: 0 !important;
                        width: 100% !important;
                        height: 100% !important;
                        max-width: 100% !important;
                        max-height: 100% !important;
                        object-fit: contain !important;
                        transform: none !important;
                    }
                `;
            }

            // Unmute through YouTube's own player API - setting the DOM flag alone
            // is overwritten by the player's internal mute state on mobile web.
            var mp = document.getElementById('movie_player');
            if (mp) {
                try { if (typeof mp.unMute === 'function') mp.unMute(); } catch (e) {}
                try { if (typeof mp.setVolume === 'function') mp.setVolume(100); } catch (e) {}
            }
            var video = document.querySelector('video.html5-main-video') || document.querySelector('video');
            if (video) {
                video.controls = false;
                video.muted = false;
                video.volume = 1.0;
            }

            // Post-roll ads do not always set YouTube's ad-showing class. Kill any
            // secondary ad video and click visible skip controls on a fast timer,
            // independent of the Compose watcher below.
            if (!window.__fpAdKillerInstalled) {
                window.__fpAdKillerInstalled = true;
                window.__fpAdKillCount = 0;
                window.__fpSkipAd = function() {
                    var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    var allVideos = Array.prototype.slice.call(document.querySelectorAll('video'));
                    var mainVideo = document.querySelector('video.html5-main-video') || allVideos[0];
                    var adShowing = !!(player && (
                        player.classList.contains('ad-showing') ||
                        player.classList.contains('ad-interrupting') ||
                        player.classList.contains('ytp-ad-player-overlay') ||
                        (typeof player.getAdState === 'function' && player.getAdState() > 0)
                    ));
                    var adContainers = document.querySelectorAll(
                        '.ytp-ad-player-overlay, .ytp-ad-image-overlay, .ytp-ad-text-overlay, .ytp-ad-action-interstitial'
                    );
                    var adOverlayVisible = false;
                    for (var o = 0; o < adContainers.length; o++) {
                        var cs = window.getComputedStyle(adContainers[o]);
                        if (cs.display !== 'none' && cs.visibility !== 'hidden' && adContainers[o].getClientRects().length > 0) {
                            adOverlayVisible = true;
                            break;
                        }
                    }
                    var skipSelectors = [
                        '.ytp-ad-skip-button',
                        '.ytp-skip-ad-button',
                        '.ytp-ad-skip-button-modern',
                        '.ytp-ad-skip-button-slot button',
                        '.ytp-ad-skip-button-container button',
                        '.ytm-ad-skip-button',
                        '.skip-ad-button',
                        '[data-testid*="skip-ad"]',
                        '[aria-label*="Skip ad" i]'
                    ];
                    var skipBtn = null;
                    for (var s = 0; s < skipSelectors.length; s++) {
                        var candidates = document.querySelectorAll(skipSelectors[s]);
                        for (var c = 0; c < candidates.length; c++) {
                            var candidate = candidates[c];
                            if (candidate.disabled || candidate.getAttribute('aria-disabled') === 'true') continue;
                            var s2 = window.getComputedStyle(candidate);
                            if (s2.display === 'none' || s2.visibility === 'hidden' || candidate.getClientRects().length === 0) continue;
                            skipBtn = candidate;
                            break;
                        }
                        if (skipBtn) break;
                    }
                    if (skipBtn) {
                        try { skipBtn.click(); window.__fpAdKillCount++; } catch (e) {}
                    }

                    // Kill any short secondary video: preroll, midroll pods, and postroll all
                    // create a separate element while the main video keeps its timeline.
                    var killedAdVideo = false;
                    for (var i = 0; i < allVideos.length; i++) {
                        var adVideo = allVideos[i];
                        if (adVideo === mainVideo) continue;
                        if (!isFinite(adVideo.duration) || adVideo.duration <= 0 || adVideo.duration > 180) continue;
                        if (adVideo.ended) continue;
                        try {
                            adVideo.muted = true;
                            adVideo.playbackRate = 16.0;
                            adVideo.currentTime = adVideo.duration;
                            if (!adVideo.paused) killedAdVideo = true;
                        } catch (e) {}
                    }

                    if ((adShowing || adOverlayVisible) && player && typeof player.skip === 'function') {
                        try { player.skip(); killedAdVideo = true; window.__fpAdKillCount++; } catch (e) {}
                    }
                    // Last resort for postroll pods where no skip button appears. Only
                    // touch the fallback "first video" element when there is no distinct
                    // html5-main-video (otherwise that is real content and must never be seeked).
                    var hasDistinctMainVideo = !!document.querySelector('video.html5-main-video');
                    if (!hasDistinctMainVideo && adShowing && !killedAdVideo && mainVideo && !mainVideo.ended && isFinite(mainVideo.duration) && mainVideo.duration > 0 && mainVideo.duration <= 180) {
                        try {
                            mainVideo.muted = true;
                            mainVideo.playbackRate = 16.0;
                            mainVideo.currentTime = mainVideo.duration;
                            killedAdVideo = true;
                            window.__fpAdKillCount++;
                        } catch (e) {}
                    }
                    return killedAdVideo || !!skipBtn || adShowing || adOverlayVisible;
                };
                setInterval(window.__fpSkipAd, 120);
                document.addEventListener('ended', function(e) {
                    if (!e.target || e.target.tagName !== 'VIDEO') return;
                    if (e.target !== (document.querySelector('video.html5-main-video') || document.querySelector('video'))) return;
                    try { e.target.pause(); } catch (err) {}
                    window.__fpSkipAd();
                }, true);
                // Also catch newly inserted ad video elements immediately.
                try {
                    new MutationObserver(function() { window.__fpSkipAd(); }).observe(
                        document.documentElement || document.body,
                        { childList: true, subtree: true }
                    );
                } catch (e) {}
            }
        })();
        """.trimIndent(),
        null
    )
}
