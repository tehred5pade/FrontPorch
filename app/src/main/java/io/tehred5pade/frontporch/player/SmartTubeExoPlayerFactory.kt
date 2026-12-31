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
import io.tehred5pade.frontporch.util.getTvHardwareCapabilities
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
    lockResolutionMidStream: Boolean = true,
    forceHighestBitrate: Boolean = true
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
            .setForceHighestSupportedBitrate(forceHighestBitrate)
            .build()
    }
}

object SmartTubeExoPlayerFactory {

    @Volatile
    private var boundProxySelector: java.net.ProxySelector? = null

    @Volatile
    private var cachedStreamHttpClient: OkHttpClient? = null

    private fun getStreamHttpClient(context: Context? = null): OkHttpClient {
        val appSelector = (context?.applicationContext as? io.tehred5pade.frontporch.FrontPorchApp)?.globalProxySelector
        if (appSelector != null && boundProxySelector == null) {
            synchronized(this) {
                if (boundProxySelector == null) {
                    boundProxySelector = appSelector
                    cachedStreamHttpClient = null
                }
            }
        }
        return cachedStreamHttpClient ?: synchronized(this) {
            cachedStreamHttpClient ?: OkHttpClient.Builder()
                .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .apply {
                    boundProxySelector?.let { proxySelector(it) }
                }
                .build()
                .also { cachedStreamHttpClient = it }
        }
    }

    @OptIn(UnstableApi::class)
    fun createStreamDataSourceFactory(
        userAgent: String,
        headers: Map<String, String> = emptyMap(),
        context: Context? = null
    ): OkHttpDataSource.Factory {
        return OkHttpDataSource.Factory(getStreamHttpClient(context))
            .setUserAgent(userAgent)
            .apply {
                if (headers.isNotEmpty()) {
                    setDefaultRequestProperties(headers)
                }
            }
    }

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        isTvDongle: Boolean,
        maxHeight: Int = 1080,
        preferredResolution: PreferredResolution? = null,
        preferredAudioLanguage: String = "en"
    ): ExoPlayer {
        // Ensure the shared stream client picks up the app's proxy selector before any playback.
        getStreamHttpClient(context)
        val tvMaxDisplayHeight = if (isTvDongle) {
            getTvHardwareCapabilities(context).first
        } else {
            2160
        }
        val configuredHeight = when (preferredResolution) {
            PreferredResolution.UHD_4K -> 2160
            PreferredResolution.QHD_2K -> 1440
            PreferredResolution.FHD_1080P -> 1080
            null -> if (maxHeight > 0) maxHeight else tvMaxDisplayHeight
        }
        val resolvedMaxHeight = if (isTvDongle) {
            minOf(configuredHeight, tvMaxDisplayHeight)
        } else {
            configuredHeight
        }
        val preferredRes = when {
            resolvedMaxHeight >= 2160 -> PreferredResolution.UHD_4K
            resolvedMaxHeight >= 1440 -> PreferredResolution.QHD_2K
            else -> PreferredResolution.FHD_1080P
        }

        // 1. LoadControl: phones start fast (0.5s); Google TV uses a deeper buffer
        //    so Wi-Fi jitter / YouTube stream throttling does not cause permanent stalls.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (isTvDongle) 25_000 else 15_000,
                /* maxBufferMs = */ if (isTvDongle) 50_000 else 45_000,
                /* bufferForPlaybackMs = */ if (isTvDongle) 1_500 else 500,
                /* bufferForPlaybackAfterRebufferMs = */ if (isTvDongle) 3_000 else 1_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val targetAudioLang = if (preferredAudioLanguage.isBlank() || preferredAudioLanguage.equals("auto", ignoreCase = true)) null else preferredAudioLanguage

        // 2. TrackSelector: on TV, allow ABR to adapt bitrate instead of locking to the
        //    highest bitrate which can starve slow dongles/Wi-Fi links.
        val trackSelector = buildTrackSelector(
            context = context,
            preferredResolution = preferredRes,
            lockResolutionMidStream = !isTvDongle,
            forceHighestBitrate = !isTvDongle
        ).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage(targetAudioLang)
                .build()
        }

        // 3. RenderersFactory with automatic decoder fallback (prevents codec hangs on TV dongles)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        // 4. Pooled OkHttp DataSource for DASH/HLS/progressive chunks
        val dataSourceFactory = createStreamDataSourceFactory(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"
        )

        // On Google TV HDMI devices, mid-stream display refresh-rate switches can trigger
        // surface resets and permanent stalls; keep frame-rate switching off on TV.
        val frameRateStrategy = if (isTvDongle) {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        } else {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        }

        return ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setVideoChangeFrameRateStrategy(frameRateStrategy)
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
