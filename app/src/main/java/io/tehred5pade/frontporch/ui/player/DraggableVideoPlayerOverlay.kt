package io.tehred5pade.frontporch.ui.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.ui.components.ThemedProgressBar
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Holds the latest [LayoutCoordinates] without triggering recomposition on every
 * layout pass (the player bar moves continuously during a drag).
 */
internal class LayoutCoordinatesRef {
    var value: LayoutCoordinates? = null
}

@Composable
fun DraggableVideoPlayerOverlay(
    videoId: String,
    title: String,
    channelName: String,
    okHttpClient: OkHttpClient,
    visitorData: String?,
    watchProgressRepository: WatchProgressRepository,
    bottomBarHeightPx: Int,
    hazeState: HazeState,
    glassStyle: HazeStyle,
    hasPreviousVideo: Boolean = false,
    hasNextVideo: Boolean = false,
    onPreviousVideo: () -> Unit = {},
    onNextVideo: () -> Unit = {},
    onClosePlayer: () -> Unit,
    onPlaybackEnded: () -> Unit = {},
    isExternallyMinimized: Boolean = false,
    onMinimizedChange: (Boolean) -> Unit,
    onCollapseProgressChange: (Float) -> Unit = {},
    preferredAudioLanguage: String = "en",
    maxVideoHeight: Int = 2160,
    targetVideoFps: Int = 0,
    autoQuality: Boolean = false,
    startAtMs: Long = 0L,
    localVideoPath: String? = null,
    fallbackTitle: String? = null,
    fallbackChannel: String? = null,
    playerGesturesEnabled: Boolean = true,
    isInPip: Boolean = false,
    onEnterPip: () -> Unit = {},
    commentsContent: @Composable ColumnScope.() -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // 0f = Fullscreen Expanded, 1f = Docked Mini-Player.
    // Plain state (not Animatable): drag deltas are applied in the same frame. Driving an
    // Animatable with one `scope.launch { snapTo() }` per pointer event queued the updates
    // through the mutex and made the video trail behind the finger.
    val collapseProgress = remember { mutableFloatStateOf(0f) }
    val dismissOffset = remember { mutableFloatStateOf(0f) }
    val collapseAnimationJob = remember { mutableStateOf<Job?>(null) }
    val dismissAnimationJob = remember { mutableStateOf<Job?>(null) }

    fun snapCollapse(value: Float) {
        collapseAnimationJob.value?.cancel()
        collapseAnimationJob.value = null
        collapseProgress.floatValue = value.coerceIn(0f, 1f)
    }

    fun settleCollapse(target: Float) {
        collapseAnimationJob.value?.cancel()
        collapseAnimationJob.value = scope.launch {
            animate(
                initialValue = collapseProgress.floatValue,
                targetValue = target.coerceIn(0f, 1f),
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) { value, _ -> collapseProgress.floatValue = value }
        }
    }

    LaunchedEffect(videoId) {
        dismissAnimationJob.value?.cancel()
        dismissOffset.floatValue = 0f
        settleCollapse(0f)
    }

    LaunchedEffect(isLandscape) {
        if (isLandscape && collapseProgress.floatValue > 0f) {
            snapCollapse(0f)
        }
    }

    val isMinimized by remember {
        derivedStateOf { !isInPip && collapseProgress.floatValue > 0.92f }
    }

    val barCoords = remember { LayoutCoordinatesRef() }
    val latestIsMinimized = rememberUpdatedState(isMinimized)
    val latestPlayerGesturesEnabled = rememberUpdatedState(playerGesturesEnabled)
    val latestOnClosePlayer = rememberUpdatedState(onClosePlayer)

    LaunchedEffect(isMinimized) {
        onMinimizedChange(isMinimized)
    }

    LaunchedEffect(isExternallyMinimized) {
        if (isExternallyMinimized && collapseProgress.floatValue < 0.99f) {
            settleCollapse(1f)
        } else if (!isExternallyMinimized && collapseProgress.floatValue > 0.01f) {
            settleCollapse(0f)
        }
    }

    // Publish the raw drag progress so the bottom tab bar can cross-fade with
    // the comments/scrim instead of popping in only when fully minimized.
    val reportCollapseProgress = rememberUpdatedState(onCollapseProgressChange)
    LaunchedEffect(Unit) {
        snapshotFlow { collapseProgress.floatValue }
            .collect { value -> reportCollapseProgress.value(value) }
    }

    // Only hide full system bars in landscape so portrait NavigationBar never shifts or breaks
    DisposableEffect(isLandscape) {
        val window = (context as? android.app.Activity)?.window
        if (window != null) {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            if (isLandscape) {
                controller.systemBarsBehavior =
                    androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    BackHandler {
        if (localVideoPath != null || isMinimized) {
            // Back from offline video or mini player leaves the video section entirely.
            PlaybackSessionHolder.stopAndReleaseAll()
            onClosePlayer()
        } else {
            // Back from the expanded player docks it so the main tabs are usable again.
            settleCollapse(1f)
        }
    }

    val nowPlaying by PlaybackSessionHolder.nowPlaying.collectAsState()
    val isPlaying = nowPlaying?.isPlaying ?: true

    // Pad the overlay's coordinate space by the status bar so the expanded player
    // sits below it. A small extra portrait gap keeps the video from touching the
    // status bar; the docked mini player still lands in the same absolute spot
    // because dockedBarTop is measured from this padded height.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(if (!isLandscape) Modifier.statusBarsPadding() else Modifier)
    ) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val portraitTopGap = 0.dp

        val expandedVideoWidth = screenWidth
        val expandedVideoHeight = screenWidth * (9f / 16f)

        val miniBarHeight = 64.dp
        val miniVideoHeight = 52.dp
        val miniVideoWidth = miniVideoHeight * (16f / 9f)
        val miniVerticalPadding = (miniBarHeight - miniVideoHeight) / 2f

        val p = if (isLandscape || isInPip) 0f else collapseProgress.floatValue.coerceIn(0f, 1f)

        val currentVideoWidth = if (isLandscape) screenWidth else lerp(expandedVideoWidth, miniVideoWidth, p)
        val currentVideoHeight = if (isLandscape) screenHeight else lerp(expandedVideoHeight, miniVideoHeight, p)
        // The video surface is laid out once at the expanded size and only scaled while
        // morphing. Resizing the TextureView every frame reallocated its buffer, which is
        // what made the video flash/warp during the drag.
        val fixedVideoWidth = if (isLandscape) screenWidth else expandedVideoWidth
        val fixedVideoHeight = if (isLandscape) screenHeight else expandedVideoHeight
        val fixedVideoWidthPx = with(density) { fixedVideoWidth.roundToPx() }
        val fixedVideoHeightPx = with(density) { fixedVideoHeight.roundToPx() }
        val videoScale = if (isLandscape) 1f else currentVideoWidth.value / expandedVideoWidth.value
        // The player morphs from a sharp fullscreen surface into a dock that caps
        // the bottom tab bar: only the top corners round off as it minimizes.
        val topCornerRadius = if (isLandscape) 0.dp else lerp(0.dp, 20.dp, p)
        val morphedDockShape = RoundedCornerShape(
            topStart = topCornerRadius,
            topEnd = topCornerRadius,
            bottomStart = 0.dp,
            bottomEnd = 0.dp
        )

        // Exact bottom bar height measured from Scaffold's NavigationBar
        val measuredNavHeightDp = with(density) {
            if (bottomBarHeightPx > 0) bottomBarHeightPx.toDp() else 80.dp
        }
        val dockedBarTop = (screenHeight - measuredNavHeightDp - miniBarHeight).coerceAtLeast(0.dp)
        val travelPx = with(density) {
            (dockedBarTop - portraitTopGap).coerceAtLeast(1.dp).toPx()
        }

        // Stable callback identities. VideoPlayerScreen receives these as parameters, so
        // recreating them on every progress change would recompose the whole player
        // (AndroidView included) on each pointer move.
        val latestTravelPx = rememberUpdatedState(travelPx)
        val latestIsLandscape = rememberUpdatedState(isLandscape)

        val onPullDownStable: (Float) -> Unit = remember {
            { dragAmountY ->
                if (!latestIsLandscape.value) {
                    collapseAnimationJob.value?.cancel()
                    // The gesture overlay reports deltas in window pixels, so they stay
                    // true to the finger even while the video is scaled/translated.
                    collapseProgress.floatValue = (
                        collapseProgress.floatValue +
                            dragAmountY / latestTravelPx.value.coerceAtLeast(1f)
                        ).coerceIn(0f, 1f)
                }
            }
        }

        val onPullDownEndStable: (Float) -> Unit = remember {
            { velocityY ->
                if (!latestIsLandscape.value) {
                    val shouldMinimize = when {
                        velocityY > 900f -> true
                        velocityY < -900f -> false
                        else -> collapseProgress.floatValue > 0.35f
                    }
                    settleCollapse(if (shouldMinimize) 1f else 0f)
                }
            }
        }

        val onBackStable: () -> Unit = remember { { settleCollapse(1f) } }

        // Custom vertical/horizontal drag for the bar. It measures deltas in window
        // coordinates instead of local ones: the bar itself moves with the drag, so
        // local deltas cancel out and the gesture would advance at half speed (or
        // stutter) and feel like it lags behind the finger.
        val barDragModifier = Modifier
            .onGloballyPositioned { barCoords.value = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A child control (thumbnail, play/pause, close) already claimed this
                    // touch; leave the tap to it.
                    val downClaimedByChild = down.isConsumed
                    val startedMinimized = latestIsMinimized.value
                    val barEnabled = !latestIsLandscape.value &&
                        (startedMinimized || !latestPlayerGesturesEnabled.value)
                    if (!barEnabled) return@awaitEachGesture

                    var pointer = down
                    var lastWindow = barCoords.value?.localToWindow(down.position) ?: down.position
                    var lastTime = down.uptimeMillis
                    var velocityPx = 0f
                    var mode = 0 // 0 = undecided, 1 = vertical, 2 = horizontal
                    var totalX = 0f
                    var totalY = 0f
                    var endedWithUp = false
                    val slop = viewConfiguration.touchSlop

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointer.id } ?: break
                        if (!change.pressed) {
                            endedWithUp = true
                            break
                        }
                        val window = barCoords.value?.localToWindow(change.position) ?: change.position
                        val dx = window.x - lastWindow.x
                        val dy = window.y - lastWindow.y
                        lastWindow = window
                        val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                        lastTime = change.uptimeMillis
                        pointer = change

                        if (mode == 0) {
                            totalX += dx
                            totalY += dy
                            if (abs(totalX) > slop || abs(totalY) > slop) {
                                mode = if (abs(totalX) > abs(totalY)) 2 else 1
                            }
                        } else {
                            change.consume()
                            if (mode == 1) {
                                velocityPx = dy / dt * 1000f
                                collapseAnimationJob.value?.cancel()
                                collapseProgress.floatValue = (
                                    collapseProgress.floatValue +
                                        dy / latestTravelPx.value.coerceAtLeast(1f)
                                    ).coerceIn(0f, 1f)
                            } else if (latestIsMinimized.value) {
                                velocityPx = dx / dt * 1000f
                                dismissAnimationJob.value?.cancel()
                                dismissOffset.floatValue += dx
                            }
                        }
                    }

                    when (mode) {
                        0 -> {
                            // A plain tap on the docked bar expands the player. Ignore taps
                            // that a child control already handled, and gestures that were
                            // cancelled rather than released.
                            if (endedWithUp && !downClaimedByChild && latestIsMinimized.value) {
                                settleCollapse(0f)
                            }
                        }
                        1 -> {
                            // Asymmetric threshold: pulling down from the expanded
                            // player docks after a third of the travel, while dragging
                            // the mini player back up expands on any deliberate lift.
                            val dockThreshold = if (startedMinimized) 0.75f else 0.35f
                            val shouldMinimize = when {
                                velocityPx > 900f -> true
                                velocityPx < -900f -> false
                                else -> collapseProgress.floatValue > dockThreshold
                            }
                            settleCollapse(if (shouldMinimize) 1f else 0f)
                        }
                        2 -> {
                            val dismissThreshold = size.width * 0.35f
                            if (abs(dismissOffset.floatValue) > dismissThreshold ||
                                abs(velocityPx) > 1200f
                            ) {
                                PlaybackSessionHolder.stopAndReleaseAll()
                                latestOnClosePlayer.value()
                            } else {
                                dismissAnimationJob.value?.cancel()
                                dismissAnimationJob.value = scope.launch {
                                    animate(
                                        initialValue = dismissOffset.floatValue,
                                        targetValue = 0f,
                                        animationSpec = spring()
                                    ) { value, _ -> dismissOffset.floatValue = value }
                                }
                            }
                        }
                    }
                }
            }

        // 1. Comments layer - unmounted once it has faded out (alpha hits 0 at
        //    p = 0.4) so vertical feed scrolls, pull-to-refresh, and horizontal
        //    tab swipes pass straight through above the mini-player instead of
        //    being swallowed by the invisible comments list for the rest of
        //    the collapse animation.
        //    It carries its own background (instead of a full-screen scrim) so the
        //    feed behind the player stays visible around it while the player is
        //    dragged down, rather than the whole screen going black.
        if (!isLandscape && !isInPip && p <= 0.4f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = expandedVideoHeight + portraitTopGap)
                    // graphicsLayer must come before background so the fade applies to
                    // the backdrop too, otherwise it stays opaque over the feed.
                    .graphicsLayer {
                        val progress = collapseProgress.floatValue.coerceIn(0f, 1f)
                        alpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
                        translationY = progress * 180f
                    }
                    .background(MaterialTheme.colorScheme.background)
            ) {
                commentsContent()
            }
        }

        // 2. Sliding Player Bar (docks cleanly above the bottom NavigationBar, morphing into tab bar)
        Box(
            modifier = Modifier
                .offset {
                    val progress = if (isLandscape) 0f else collapseProgress.floatValue.coerceIn(0f, 1f)
                    val barTopPx = lerp(portraitTopGap, dockedBarTop, progress).toPx()
                    IntOffset(
                        x = dismissOffset.floatValue.roundToInt(),
                        y = barTopPx.roundToInt()
                    )
                }
                .fillMaxWidth()
                .height(if (isLandscape) screenHeight else lerp(expandedVideoHeight, miniBarHeight, p))
                .shadow(
                    // Fade the border/shadow out at the dock so it merges seamlessly
                    // into the tab bar's glass panel.
                    elevation = lerp(0.dp, 10.dp, p) * (1f - p),
                    shape = morphedDockShape,
                    ambientColor = Color.Black,
                    spotColor = Color.Black
                )
                .clip(morphedDockShape)
                .then(
                    when {
                        // Only use the frosted glass once docked. While morphing, the haze
                        // samples the feed behind the overlay, so a translucent bar let the
                        // feed thumbnail bleed through and look like a second video.
                        !isLandscape && isMinimized -> Modifier
                            .hazeEffect(state = hazeState, style = glassStyle)
                            .background(scheme.surfaceContainer.copy(alpha = 0.62f))
                        !isLandscape && p > 0.02f -> Modifier.background(scheme.surfaceContainer)
                        else -> Modifier.background(Color.Black)
                    }
                )
                .then(barDragModifier)
        ) {
            // Mini-player metadata & controls (Musicast layout)
            if (p > 0.35f && !isLandscape && !isInPip) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxSize()
                        // Tap-to-expand is handled by the bar's own gesture handler so a
                        // horizontal dismiss drag can never also register as a tap.
                        .padding(start = miniVideoWidth + 18.dp, end = 6.dp)
                        .graphicsLayer {
                            val progress = collapseProgress.floatValue.coerceIn(0f, 1f)
                            alpha = if (progress > 0.35f) ((progress - 0.35f) / 0.65f).coerceIn(0f, 1f) else 0f
                        }
                ) {
                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = title,
                            color = scheme.onSurface,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = channelName,
                            color = scheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = { PlaybackSessionHolder.togglePlayPause() }) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = scheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = {
                            PlaybackSessionHolder.stopAndReleaseAll()
                            onClosePlayer()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close player",
                            tint = scheme.onSurfaceVariant
                        )
                    }
                }

                // Animated wave tucked directly under the video thumbnail;
                // it flattens to a straight line when paused.
                val progressMap by watchProgressRepository.progressFlow.collectAsState(initial = emptyMap())
                val currentProgress = progressMap[videoId] ?: 0f
                if (currentProgress > 0f) {
                    ThemedProgressBar(
                        progress = currentProgress,
                        isPlaying = isPlaying,
                        enableGyro = true,
                        activeColor = scheme.primary,
                        trackColor = scheme.onSurface.copy(alpha = 0.16f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = lerp(0.dp, 12.dp, p))
                            .width(currentVideoWidth)
                            .graphicsLayer {
                                val progress = collapseProgress.floatValue.coerceIn(0f, 1f)
                                alpha = if (progress > 0.35f) ((progress - 0.35f) / 0.65f).coerceIn(0f, 1f) else 0f
                            }
                    )
                }

            }

            // The video surface keeps its expanded layout size for the entire drag and is
            // only scaled down with a graphicsLayer. Resizing the TextureView on every
            // frame reallocated its buffer, which caused the flashing/warping video.
            Box(
                modifier = Modifier
                    .padding(
                        start = lerp(0.dp, 12.dp, p),
                        top = lerp(0.dp, miniVerticalPadding, p)
                    )
                    .width(currentVideoWidth)
                    .height(currentVideoHeight)
                    .clip(RoundedCornerShape(lerp(0.dp, 10.dp, p)))
                    .background(Color.Black)
                    .then(
                        if (isMinimized) {
                            Modifier.clickable { settleCollapse(0f) }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Box(
                    modifier = Modifier
                        // Lay the player out once at the expanded size, report the current
                        // (smaller) size to the bar, and pin it to the top-left. The
                        // graphicsLayer then scales it down without ever reallocating the
                        // video surface. Once fully docked (p >= 0.99) switch to measuring
                        // at the mini size with unit scale: a one-time realloc at dock
                        // time, but the surface's hit area shrinks to the visible thumb
                        // instead of keeping expanded-size bounds that swallow feed
                        // drags (breaking pull-to-refresh) above the mini player.
                        .layout { measurable, constraints ->
                            val docked = p >= 0.99f
                            val measureW = if (docked) with(density) { currentVideoWidth.roundToPx() } else fixedVideoWidthPx
                            val measureH = if (docked) with(density) { currentVideoHeight.roundToPx() } else fixedVideoHeightPx
                            val placeable = measurable.measure(
                                Constraints.fixed(measureW, measureH)
                            )
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(0, 0)
                            }
                        }
                        .graphicsLayer {
                            val docked = p >= 0.99f
                            val dockScale = if (docked) 1f else videoScale
                            scaleX = dockScale
                            scaleY = dockScale
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                ) {
                    VideoPlayerScreen(
                        videoId = videoId,
                        okHttpClient = okHttpClient,
                        visitorData = visitorData,
                        watchProgressRepository = watchProgressRepository,
                        preferredAudioLanguage = preferredAudioLanguage,
                        maxVideoHeight = maxVideoHeight,
                        targetVideoFps = targetVideoFps,
                        autoQuality = autoQuality,
                        startAtMs = startAtMs,
                        localVideoPath = localVideoPath,
                        fallbackTitle = fallbackTitle,
                        fallbackChannel = fallbackChannel,
                        embeddedMode = true,
                        // Keep the controls mounted for the whole drag and fade them out
                        // instead of unmounting at a threshold (which popped mid-swipe).
                        showExpandedControls = !isMinimized && !isInPip,
                        showPipButton = !isInPip,
                        controlsVisible = p < 0.25f && !isInPip,
                        hasPreviousVideo = hasPreviousVideo,
                        hasNextVideo = hasNextVideo,
                        onPreviousVideo = onPreviousVideo,
                        onNextVideo = onNextVideo,
                        onPlaybackEnded = onPlaybackEnded,
                        // The mini player has no gesture controls; the bar handles its taps.
                        playerGesturesEnabled = playerGesturesEnabled && !isMinimized && !isInPip,
                        onEnterPip = onEnterPip,
                        onPullDown = onPullDownStable,
                        onPullDownEnd = onPullDownEndStable,
                        onBack = onBackStable
                    )
                }
            }
        }
    }
}
