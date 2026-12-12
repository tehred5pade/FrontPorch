package io.tehred5pade.frontporch.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

enum class PreferredResolution(val maxWidth: Int, val maxHeight: Int) {
    FHD_1080P(1920, 1080),
    QHD_2K(2560, 1440),
    UHD_4K(3840, 2160)
}

@OptIn(UnstableApi::class)
fun buildTrackSelector(
    context: Context,
    preferredResolution: PreferredResolution,
    lockResolutionMidStream: Boolean = true
): DefaultTrackSelector {
    return DefaultTrackSelector(
        context,
        AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ if (lockResolutionMidStream) Int.MAX_VALUE else 10_000,
            /* maxDurationForQualityDecreaseMs = */ 25_000,
            /* minDurationToRetainAfterDiscardMs = */ 25_000,
            /* bandwidthFraction = */ 0.75f
        )
    ).apply {
        parameters = buildUponParameters()
            .setMaxVideoSize(preferredResolution.maxWidth, preferredResolution.maxHeight)
            .setForceHighestSupportedBitrate(true)
            .build()
    }
}

object SmartTubeExoPlayerFactory {

    // Shared HTTP client with connection pooling to eliminate per-segment TLS handshakes
    private val streamHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        isTvDongle: Boolean,
        maxHeight: Int = 1080,
        preferredResolution: PreferredResolution? = null,
        preferredAudioLanguage: String = "en"
    ): ExoPlayer {
        val resolvedMaxHeight = when (preferredResolution) {
            PreferredResolution.UHD_4K -> 2160
            PreferredResolution.QHD_2K -> 1440
            PreferredResolution.FHD_1080P -> 1080
            null -> maxHeight
        }
        val preferredRes = when {
            isTvDongle -> PreferredResolution.UHD_4K
            resolvedMaxHeight >= 2160 -> PreferredResolution.UHD_4K
            resolvedMaxHeight >= 1440 -> PreferredResolution.QHD_2K
            else -> PreferredResolution.FHD_1080P
        }

        // 1. Instant-start LoadControl (0.5s buffer before playback)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (isTvDongle) 15_000 else 15_000,
                /* maxBufferMs = */ if (isTvDongle) 35_000 else 45_000,
                /* bufferForPlaybackMs = */ 500,              // Start playing after 0.5s buffer
                /* bufferForPlaybackAfterRebufferMs = */ 1_000  // Recover fast after seek/stall
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val targetAudioLang = if (preferredAudioLanguage.isBlank() || preferredAudioLanguage.equals("auto", ignoreCase = true)) null else preferredAudioLanguage

        // 2. TrackSelector tuned for TV hardware capabilities & locked mid-stream resolution
        val trackSelector = buildTrackSelector(
            context = context,
            preferredResolution = preferredRes,
            lockResolutionMidStream = true
        ).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage(targetAudioLang)
                .build()
        }

        // 3. RenderersFactory with automatic decoder fallback (prevents 60fps codec hangs on dongles)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        // 4. Pooled OkHttp DataSource for DASH/progressive chunks
        val dataSourceFactory = OkHttpDataSource.Factory(streamHttpClient)
            .setUserAgent("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36")

        return ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }
}
