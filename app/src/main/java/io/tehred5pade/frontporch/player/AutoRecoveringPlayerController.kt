package io.tehred5pade.frontporch.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class AutoRecoveringPlayerController(
    private val player: ExoPlayer,
    private val resolver: StreamAutoResolver,
    private val scope: CoroutineScope,
    private val preferredAudioLanguage: String = "en",
    private val maxHeight: Int = 2160,
    private val onShortUnplayable: (videoId: String) -> Unit = {},
    private val onFatalVideoError: (String) -> Unit = {}
) {
    private var activeVideoId: String = ""
    private var activeTier: Int = 1
    private var isShortMode: Boolean = false
    private var lastPositionMs: Long = 0L
    private var loadJob: Job? = null

    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")

    private val mediaSourceFactory = DefaultMediaSourceFactory(httpDataSourceFactory)

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (activeVideoId.isBlank()) return
                lastPositionMs = player.currentPosition.coerceAtLeast(0L)

                // Step up to the next resolution tier automatically
                val nextTier = activeTier + 1
                if (nextTier <= 4) {
                    loadVideo(
                        videoId = activeVideoId,
                        isShort = isShortMode,
                        startTier = nextTier,
                        resumePositionMs = lastPositionMs
                    )
                } else if (isShortMode) {
                    // For Shorts, mark seen and auto-advance to the next item instead of blocking UI
                    onShortUnplayable(activeVideoId)
                } else {
                    onFatalVideoError("Unable to play stream (${error.errorCodeName})")
                }
            }
        })
    }

    fun loadVideo(
        videoId: String,
        isShort: Boolean,
        startTier: Int = 1,
        resumePositionMs: Long = 0L
    ) {
        loadJob?.cancel()
        activeVideoId = videoId
        isShortMode = isShort

        loadJob = scope.launch {
            when (val result = resolver.resolve(
                videoId = videoId,
                startTier = startTier,
                preferSingleStreamForShorts = isShort,
                preferredAudioLanguage = preferredAudioLanguage,
                maxHeight = maxHeight
            )) {
                is ResolveResult.Success -> {
                    activeTier = result.tierUsed
                    val mediaSource = buildMediaSource(result.source)
                    player.setMediaSource(mediaSource)
                    if (resumePositionMs > 0L) {
                        player.seekTo(resumePositionMs)
                    }
                    player.prepare()
                    player.playWhenReady = true
                }
                is ResolveResult.Unrecoverable -> {
                    if (isShort) {
                        onShortUnplayable(videoId)
                    } else {
                        onFatalVideoError(result.reason)
                    }
                }
            }
        }
    }

    private fun buildMediaSource(source: ResolvedPlaybackSource): MediaSource {
        return when (source) {
            is ResolvedPlaybackSource.SingleStream -> {
                mediaSourceFactory.createMediaSource(MediaItem.fromUri(source.url))
            }
            is ResolvedPlaybackSource.AdaptivePair -> {
                val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(source.videoUrl))
                val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(source.audioUrl))
                MergingMediaSource(true, true, videoSource, audioSource)
            }
        }
    }
}
