package io.tehred5pade.frontporch.auto

import android.app.Presentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.tehred5pade.frontporch.R
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.ScreenManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import io.tehred5pade.frontporch.data.local.CachedFeedVideoEntity
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.tehred5pade.frontporch.currentStreamMaxHeight
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.player.AutoRecoveringPlayerController
import io.tehred5pade.frontporch.player.PreferredResolution
import io.tehred5pade.frontporch.player.SmartTubeExoPlayerFactory
import io.tehred5pade.frontporch.player.StreamAutoResolver
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import io.tehred5pade.frontporch.util.resolveDownloadedMediaUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Entry point for the self-distributed video-on-head-unit feature.
 *
 * Android Auto only exposes a drawing [android.view.Surface] to navigation/POI Car App
 * Library apps, so this service deliberately registers as a navigation app. It returns a
 * [NavigationTemplate] and paints a normal [Presentation] onto the host surface through a
 * [VirtualDisplay]. That is the same loophole used by CarStream/AAbrowser-style apps.
 *
 * This is parked-use only. Watching video while driving is illegal or dangerous in most
 * places, and Google may close this hole at any time.
 */
class FrontPorchCarAppService : CarAppService() {

    companion object {
        private const val TAG = "FrontPorchCarAppService"
        const val ACTION_PLAY_VIDEO = "io.tehred5pade.frontporch.car.PLAY_VIDEO"
        const val EXTRA_VIDEO_ID = "videoId"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CHANNEL = "channel"

        /** The host only creates a CarContext while a session is alive. */
        @Volatile
        private var activeCarContext: CarContext? = null

        fun hasActiveSession(): Boolean = activeCarContext != null

        /**
         * Hands a video selected in the Android Auto *media* tab to the head-unit video screen.
         * MediaBrowser playback is audio-only by platform design, so publishing the video and
         * foregrounding this Car App session is the only way to get picture on the display.
         */
        fun requestVideoPlayback(appContext: Context, info: CarVideoInfo) {
            CarVideoBridge.publish(appContext.applicationContext, info)
            val carContext = activeCarContext ?: return
            val intent = Intent(ACTION_PLAY_VIDEO).apply {
                component = ComponentName(appContext, FrontPorchCarAppService::class.java)
                putExtra(EXTRA_VIDEO_ID, info.videoId)
                putExtra(EXTRA_TITLE, info.title)
                putExtra(EXTRA_CHANNEL, info.channelName)
                putExtra("startAtMs", info.startAtMs)
            }
            runCatching { carContext.startCarApp(intent) }
                .onFailure { Log.w(TAG, "Unable to foreground car video screen", it) }
        }
    }

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 6
            })
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return object : Session() {
            override fun onCreateScreen(intent: Intent): Screen {
                activeCarContext = carContext
                handleVideoIntent(intent)
                return FrontPorchCarVideoScreen(carContext, httpClient)
            }

            override fun onNewIntent(intent: Intent) {
                super.onNewIntent(intent)
                activeCarContext = carContext
                handleVideoIntent(intent)
            }
        }
    }

    private fun handleVideoIntent(intent: Intent) {
        val videoId = intent.getStringExtra(EXTRA_VIDEO_ID)?.takeIf { it.isNotBlank() } ?: return
        CarVideoBridge.publish(
            applicationContext,
            CarVideoInfo(
                videoId = videoId,
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                channelName = intent.getStringExtra(EXTRA_CHANNEL).orEmpty(),
                startAtMs = intent.getLongExtra("startAtMs", 0L)
            )
        )
    }

    override fun onDestroy() {
        activeCarContext = null
        super.onDestroy()
    }
}

/**
 * Navigation screen that owns the host surface and a head-unit-side ExoPlayer.
 *
 * It follows [CarVideoBridge.current], so opening a video in Front Porch on the phone
 * immediately starts the same video here. When no phone video is open it offers the last
 * published video as a resume action.
 */
class FrontPorchCarVideoScreen(
    carContext: CarContext,
    private val httpClient: OkHttpClient
) : Screen(carContext), SurfaceCallback {

    private val appContext: Context = carContext.applicationContext
    private val settingsRepository = UserSettingsRepository(appContext)
    private val speedTracker = CarSpeedTracker(carContext)
    private val speedLimitRepository = OsmSpeedLimitRepository(httpClient)
    private val resolver = StreamAutoResolver(appContext, httpClient)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val settingsReady = CompletableDeferred<Unit>()
    private var settings = UserSettings()
    private val playMutex = Mutex()

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: CarVideoPresentation? = null
    private var player: ExoPlayer? = null
    private var controller: AutoRecoveringPlayerController? = null
    private var loadedVideo: CarVideoInfo? = null
    private var resumeCandidate: CarVideoInfo? = CarVideoBridge.lastKnown(appContext)

    private var lastLimitMph: Int? = null
    private var lastFetchedLat = 0.0
    private var lastFetchedLon = 0.0
    private var lastSpeedLogText: String? = null
    private var destroyed = false

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)

        scope.launch {
            settingsRepository.settingsFlow.collect { current ->
                settings = current
                if (!settingsReady.isCompleted) settingsReady.complete(Unit)
                updateSpeedOverlay()
            }
        }

        scope.launch {
            CarVideoBridge.current.collectLatest { info -> onBridgeVideoChanged(info) }
        }

        speedTracker.start { onSpeedSample() }

        // The phone overlay polls the tracker for the same reason: the GPS path updates the
        // speed value without invoking the car-sensor callback.
        scope.launch {
            while (true) {
                onSpeedSample()
                kotlinx.coroutines.delay(1_000L)
            }
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                teardown()
            }
        })
    }

    // ------------------------------------------------------------------------------------
    // Surface lifecycle
    // ------------------------------------------------------------------------------------

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        val width = surfaceContainer.width
        val height = surfaceContainer.height
        val dpi = surfaceContainer.dpi
        if (width <= 0 || height <= 0 || dpi <= 0) return

        val displayManager = carContext.getSystemService(DisplayManager::class.java)
        val display = virtualDisplay
        if (display == null) {
            runCatching {
                val created = displayManager.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    width,
                    height,
                    dpi,
                    surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                )
                virtualDisplay = created
                val carPresentation = CarVideoPresentation(carContext, created.display)
                carPresentation.onCloseVideoClicked = {
                    closeVideoAndGoToSubscriptions()
                }
                presentation = carPresentation
                try {
                    carPresentation.show()
                } catch (error: Exception) {
                    // Never leave a virtual display without a presentation behind: the host
                    // surface would stay attached to a blank display forever.
                    presentation = null
                    virtualDisplay = null
                    runCatching { created.release() }
                    throw error
                }
                carPresentation.attachPlayer(player)
                updateStatus()
                updateSpeedOverlay()
            }.onFailure { error ->
                Log.e(TAG, "Unable to create car video surface", error)
            }
        } else {
            runCatching {
                display.resize(width, height, dpi)
                display.surface = surface
            }.onFailure { error ->
                Log.e(TAG, "Unable to resize car video surface", error)
            }
        }

        // The phone may have published a video before the head unit handed us a surface.
        val pending = CarVideoBridge.current.value
        if (loadedVideo == null && pending != null && pending.isCarInitiated) {
            scope.launch { play(pending) }
        } else if (loadedVideo == null) {
            resumeCandidate = pending ?: CarVideoBridge.lastKnown(appContext)
            updateStatus()
            requestInvalidate()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        // Keep the player and presentation alive across transient surface loss (for example
        // when the host briefly re-lays out). Re-attaching a new surface resumes rendering.
        runCatching { virtualDisplay?.surface = null }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) = Unit

    override fun onStableAreaChanged(stableArea: Rect) = Unit

    override fun onClick(x: Float, y: Float) {
        togglePlayPause()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        // Horizontal swipes scrub; vertical swipes are left to the host.
        if (abs(distanceX) > abs(distanceY)) {
            seekBy((distanceX * 120f).toLong())
        }
    }

    override fun onFling(velocityX: Float, velocityY: Float) = Unit

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) = Unit

    // ------------------------------------------------------------------------------------
    // Template
    // ------------------------------------------------------------------------------------

    override fun onGetTemplate(): Template {
        // NavigationTemplate.Builder.build() throws ("Action strip for this
        // template must be set") when neither an action strip nor a map action
        // strip is present — omitting the strip while playing killed the
        // session the moment playback started. Always set the strip;
        // buildActionStrip already adapts its contents to the playing state.
        return NavigationTemplate.Builder()
            .setActionStrip(buildActionStrip())
            .build()
    }

    private fun buildActionStrip(): ActionStrip {
        val strip = ActionStrip.Builder()
        strip.addAction(
            Action.Builder()
                .setTitle("Subscriptions")
                .setOnClickListener {
                    carContext.getCarService(ScreenManager::class.java).push(
                        FrontPorchCarSubscriptionsScreen(carContext) { info ->
                            scope.launch { play(info) }
                        }
                    )
                }
                .build()
        )
        val exo = player
        if (exo != null && loadedVideo != null) {
            strip.addAction(
                Action.Builder()
                    .setTitle("Rewind")
                    .setOnClickListener { seekBy(-SEEK_STEP_MS) }
                    .build()
            )
            strip.addAction(
                Action.Builder()
                    .setTitle(if (exo.isPlaying) "Pause" else "Play")
                    .setOnClickListener { togglePlayPause() }
                    .build()
            )
            strip.addAction(
                Action.Builder()
                    .setTitle("Forward")
                    .setOnClickListener { seekBy(SEEK_STEP_MS) }
                    .build()
            )
        } else {
            resumeCandidate?.let { resume ->
                strip.addAction(
                    Action.Builder()
                        .setTitle("Resume")
                        .setOnClickListener { scope.launch { play(resume.copy(isCarInitiated = true)) } }
                        .build()
                )
                strip.addAction(
                    Action.Builder()
                        .setTitle("Forget")
                        .setOnClickListener {
                            CarVideoBridge.clearLast(appContext)
                            resumeCandidate = null
                            updateStatus()
                            requestInvalidate()
                        }
                        .build()
                )
            }
        }
        return strip.build()
    }

    // ------------------------------------------------------------------------------------
    // Playback
    // ------------------------------------------------------------------------------------

    private suspend fun onBridgeVideoChanged(info: CarVideoInfo?) {
        if (info == null) {
            if (loadedVideo != null) stopPlayback()
            resumeCandidate = CarVideoBridge.lastKnown(appContext)
            updateStatus()
            requestInvalidate()
            return
        }
        resumeCandidate = info
        if (info.isCarInitiated && virtualDisplay != null) {
            play(info)
        } else {
            updateStatus()
            requestInvalidate()
        }
    }

    private suspend fun play(info: CarVideoInfo) = playMutex.withLock {
        if (info.videoId.isBlank() && info.localVideoPath.isNullOrBlank() && info.mediaUrl.isNullOrBlank()) {
            return@withLock
        }
        if (info.videoId == loadedVideo?.videoId && player != null && player?.isPlaying == true) return@withLock

        withTimeoutOrNull(3_000L) { settingsReady.await() }
        CarVideoBridge.onPausePhonePlayback?.invoke()

        // Switching media: release the old player so the recovery controller cannot retry
        // the previous media id against the new media.
        if (player != null) stopPlayback()

        loadedVideo = info
        presentation?.setCloseButtonVisible(!info.isPodcast)
        val exo = ensurePlayer()
        val localPath = info.localVideoPath
        val mediaUrl = info.mediaUrl

        when {
            !localPath.isNullOrBlank() && isDownloadedMediaAvailable(localPath) -> {
                exo.setMediaItem(MediaItem.fromUri(resolveDownloadedMediaUri(localPath)))
                if (info.startAtMs > 0L) exo.seekTo(info.startAtMs)
                exo.prepare()
                exo.playWhenReady = true
            }

            !mediaUrl.isNullOrBlank() -> {
                exo.setMediaItem(MediaItem.fromUri(mediaUrl))
                if (info.startAtMs > 0L) exo.seekTo(info.startAtMs)
                exo.prepare()
                exo.playWhenReady = true
            }

            else -> {
                // Online media: let the existing resolver/media-source pipeline do the work,
                // including the audio-language matcher and automatic tier fallback.
                localPath?.let { Log.w(TAG, "Downloaded file missing, resolving online: $it") }
                controller?.loadVideo(
                    videoId = info.videoId,
                    isShort = false,
                    startTier = 1,
                    resumePositionMs = info.startAtMs
                )
            }
        }

        updateStatus()
        requestInvalidate()
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }

        val exo = SmartTubeExoPlayerFactory.create(
            context = appContext,
            isTvDongle = false,
            preferredResolution = PreferredResolution.FHD_1080P,
            preferredAudioLanguage = settings.preferredAudioLanguage
        )
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateStatus()
                requestInvalidate()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                updateStatus()
                requestInvalidate()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                updateStatus()
                requestInvalidate()
            }
        })

        controller = AutoRecoveringPlayerController(
            player = exo,
            resolver = resolver,
            scope = scope,
            preferredAudioLanguage = settings.preferredAudioLanguage,
            maxHeight = appContext.currentStreamMaxHeight(settings),
            onFatalVideoError = { reason ->
                presentation?.setStatus("Unable to play: $reason")
                requestInvalidate()
            }
        )

        player = exo
        presentation?.attachPlayer(exo)
        return exo
    }

    private fun stopPlayback() {
        controller = null
        player?.let { exo ->
            runCatching {
                exo.stop()
                exo.release()
            }
        }
        player = null
        loadedVideo = null
        presentation?.attachPlayer(null)
        presentation?.setCloseButtonVisible(false)
    }

    private fun closeVideoAndGoToSubscriptions() {
        stopPlayback()
        CarVideoBridge.clearLast(appContext)
        loadedVideo = null
        presentation?.setCloseButtonVisible(false)
        requestInvalidate()
        carContext.getCarService(ScreenManager::class.java).push(
            FrontPorchCarSubscriptionsScreen(carContext) { info ->
                scope.launch { play(info) }
            }
        )
    }

    private fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
        updateStatus()
        requestInvalidate()
    }

    private fun seekBy(deltaMs: Long) {
        val exo = player ?: return
        val max = if (exo.duration > 0L) exo.duration else Long.MAX_VALUE
        exo.seekTo((exo.currentPosition + deltaMs).coerceIn(0L, max))
        requestInvalidate()
    }

    // ------------------------------------------------------------------------------------
    // Speed overlay
    // ------------------------------------------------------------------------------------

    private fun onSpeedSample() {
        updateSpeedOverlay()
        maybeFetchSpeedLimit()
    }

    private fun updateSpeedOverlay() {
        if (destroyed) {
            presentation?.setSpeed(0, null)
            return
        }

        val speed = speedTracker.currentSpeedMph
        presentation?.setSpeed(speed, lastLimitMph)
        // Log only on change: this runs at 1Hz from the poll loop, and the log is
        // the only way to diagnose "no speed on the head unit" reports (no
        // reading vs no permission vs limit lookup failing) after the fact.
        val logText = "speed=$speed hasReading=${speedTracker.hasSpeedReading} " +
            "hasLocation=${speedTracker.hasLocationPermission} limit=$lastLimitMph"
        if (logText != lastSpeedLogText) {
            lastSpeedLogText = logText
            Log.d(TAG, "speed overlay: $logText")
        }
    }

    private fun maybeFetchSpeedLimit() {
        if (!speedTracker.hasLocationPermission || destroyed) return
        val lat = speedTracker.lastLat
        val lon = speedTracker.lastLon
        if (lat == 0.0 && lon == 0.0) return

        val movedMeters = hypot(lat - lastFetchedLat, lon - lastFetchedLon) * 111_000
        if (lastFetchedLat != 0.0 && movedMeters <= 50.0) return

        lastFetchedLat = lat
        lastFetchedLon = lon
        scope.launch {
            val limit = speedLimitRepository.getSpeedLimitMph(lat, lon)
            if (limit != null && limit != lastLimitMph) {
                lastLimitMph = limit
                updateSpeedOverlay()
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Presentation state
    // ------------------------------------------------------------------------------------

    private fun updateStatus() {
        if (destroyed) return
        val exo = player
        val status = when {
            loadedVideo == null -> {
                val resume = resumeCandidate
                if (resume != null) {
                    "Ready to resume: ${resume.title}\nUse Resume in the action strip to play it."
                } else {
                    "Open a video in Front Porch on your phone to play it here."
                }
            }
            exo == null -> "Preparing player…"
            exo.playerError != null -> "Playback error. Try Resume or open the video again."
            exo.playbackState == Player.STATE_BUFFERING -> "Buffering…"
            else -> null
        }
        presentation?.setTitle(loadedVideo?.title)
        presentation?.setStatus(status)
    }

    private fun requestInvalidate() {
        if (!destroyed) invalidate()
    }

    private fun teardown() {
        if (destroyed) return
        destroyed = true
        runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(null) }
        speedTracker.stop()
        runCatching {
            player?.release()
        }
        player = null
        controller = null
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
        scope.cancel()
    }

    private companion object {
        const val TAG = "FrontPorchCar"
        const val VIRTUAL_DISPLAY_NAME = "FrontPorchCarVideo"
        const val SEEK_STEP_MS = 10_000L
    }
}

/**
 * Window shown on the [VirtualDisplay] that renders the head-unit video, title and speed
 * overlay. Plain Android views keep this independent of the phone's Compose tree.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class CarVideoPresentation(
    context: Context,
    display: Display
) : Presentation(context, display) {

    private val density = context.resources.displayMetrics.density

    // Inflated (not constructed) so the PlayerView gets a TextureView surface
    // from XML; see car_video_presentation.xml. A programmatic PlayerView
    // defaults to SurfaceView, whose separate surface can cover sibling
    // overlay views (title/status/speed) depending on host compositing.
    private val root: FrameLayout =
        LayoutInflater.from(context).inflate(R.layout.car_video_presentation, null) as FrameLayout
    private val playerView: PlayerView = root.findViewById(R.id.car_player_view)
    private val titleView = TextView(context)
    private val limitView = TextView(context)
    private val speedValueView = TextView(context)
    private val speedLabelView = TextView(context)
    private val speedContainer = LinearLayout(context)
    private val statusView = TextView(context)
    private val closeButton = TextView(context)

    var onCloseVideoClicked: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )

        playerView.useController = false
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        playerView.setShutterBackgroundColor(Color.BLACK)

        closeButton.apply {
            text = "✕ Close"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(0xCC000000.toInt())
            }
            visibility = View.GONE
            setOnClickListener {
                onCloseVideoClicked?.invoke()
            }
        }
        root.addView(
            closeButton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(12f)
            }
        )

        titleView.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(dp(4f).toFloat(), 0f, dp(1f).toFloat(), Color.BLACK)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            visibility = View.GONE
        }
        root.addView(
            titleView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = dp(12f)
                leftMargin = dp(12f)
            }
        )

        // Speed pill mirroring the phone overlay: white limit disc with a red
        // ring beside the big MPH readout. Anchored top-end: the bottom of the
        // surface sits under the host's action strip on many head units, which
        // occluded the old bottom-end pill entirely.
        limitView.apply {
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(3f), 0xFFD32F2F.toInt())
            }
            text = "--"
        }
        speedValueView.apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            text = "0"
        }
        speedLabelView.apply {
            gravity = Gravity.CENTER
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            text = "MPH"
        }
        val speedColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(speedValueView)
            addView(speedLabelView)
        }
        speedContainer.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(0xCC000000.toInt())
            }
            setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
            addView(
                limitView,
                LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { rightMargin = dp(8f) }
            )
            addView(speedColumn)
            visibility = View.VISIBLE
        }
        root.addView(
            speedContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(16f)
                rightMargin = dp(16f)
            }
        )

        statusView.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(16f), dp(24f), dp(16f))
        }
        root.addView(
            statusView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        // Belt and braces on z-order: the speed pill must be the topmost layer
        // over the video surface on every host.
        speedContainer.bringToFront()

        setContentView(root)
    }

    fun attachPlayer(exoPlayer: ExoPlayer?) {
        playerView.player = exoPlayer
    }

    fun setCloseButtonVisible(visible: Boolean) {
        closeButton.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setTitle(title: String?) {
        titleView.text = title
        titleView.visibility = if (title.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    fun setSpeed(speedMph: Int, limitMph: Int?) {
        limitView.text = limitMph?.toString() ?: "--"
        speedValueView.text = speedMph.toString()
        // Same speeding cue as the phone overlay: red readout 5+ over the limit.
        val speeding = limitMph != null && speedMph > limitMph + 5
        speedValueView.setTextColor(if (speeding) 0xFFFF5252.toInt() else Color.WHITE)
        speedLabelView.setTextColor(
            if (speeding) 0xCCFF5252.toInt() else 0xCCFFFFFF.toInt()
        )
        speedContainer.visibility = View.VISIBLE
        speedContainer.bringToFront()
    }

    fun setStatus(text: String?) {
        statusView.text = text
        statusView.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun dp(value: Float): Int = (value * density).toInt()
}

class FrontPorchCarSubscriptionsScreen(
    carContext: CarContext,
    private val onPlayVideo: (CarVideoInfo) -> Unit
) : Screen(carContext) {

    private val db = FrontPorchDatabase.getDatabase(carContext.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var videos = emptyList<CachedFeedVideoEntity>()

    // List templates are host-rendered, so there is no custom overlay surface
    // here: the live speed readout rides in the template's action strip (the
    // pinned bottom row) and is refreshed only when the text actually changes.
    private val speedTracker = CarSpeedTracker(carContext)
    private val speedLimitRepository = OsmSpeedLimitRepository(
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    )
    private var speedText = "0 mph"
    private var lastLimitMph: Int? = null
    private var lastFetchedLat = 0.0
    private var lastFetchedLon = 0.0

    init {
        scope.launch {
            db.cachedFeedVideoDao().observeFeed(50).collect { list ->
                videos = list
                invalidate()
            }
        }

        speedTracker.start {}
        scope.launch {
            while (true) {
                maybeFetchSpeedLimit()
                val speed = speedTracker.currentSpeedMph
                val newText = if (lastLimitMph != null) {
                    "$speed mph • Limit $lastLimitMph"
                } else {
                    "$speed mph"
                }
                if (newText != speedText) {
                    speedText = newText
                    invalidate()
                }
                kotlinx.coroutines.delay(1_000L)
            }
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                speedTracker.stop()
                scope.cancel()
            }
        })
    }

    private fun maybeFetchSpeedLimit() {
        if (!speedTracker.hasLocationPermission) return
        val lat = speedTracker.lastLat
        val lon = speedTracker.lastLon
        if (lat == 0.0 && lon == 0.0) return
        val movedMeters = hypot(lat - lastFetchedLat, lon - lastFetchedLon) * 111_000
        if (lastFetchedLat != 0.0 && movedMeters <= 50.0) return
        lastFetchedLat = lat
        lastFetchedLon = lon
        scope.launch {
            speedLimitRepository.getSpeedLimitMph(lat, lon)?.let { lastLimitMph = it }
        }
    }

    override fun onGetTemplate(): Template {
        val itemList = ItemList.Builder()
        if (videos.isEmpty()) {
            itemList.addItem(
                Row.Builder()
                    .setTitle("No cached subscription videos")
                    .addText("Open subscriptions on your phone to cache videos.")
                    .build()
            )
        } else {
            videos.forEach { video ->
                itemList.addItem(
                    Row.Builder()
                        .setTitle(video.title)
                        .addText(video.channelName)
                        .setOnClickListener {
                            val info = CarVideoInfo(
                                videoId = video.videoId,
                                title = video.title,
                                channelName = video.channelName,
                                startAtMs = 0L,
                                isPodcast = false,
                                localVideoPath = null,
                                mediaUrl = null,
                                description = "",
                                isCarInitiated = true
                            )
                            onPlayVideo(info)
                            carContext.getCarService(ScreenManager::class.java).pop()
                        }
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setHeader(
                Header.Builder()
                    .setTitle("YouTube Subscriptions")
                    .setStartHeaderAction(Action.BACK)
                    .build()
            )
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle(speedText)
                            .setOnClickListener { }
                            .build()
                    )
                    .build()
            )
            .setSingleList(itemList.build())
            .build()
    }
}
