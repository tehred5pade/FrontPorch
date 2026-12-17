package io.tehred5pade.frontporch.ui.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness7
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.util.isTvDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class IndicatorType {
    NONE, BRIGHTNESS, VOLUME, REWIND, FAST_FORWARD, PLAY_PAUSE, SEEK_PREVIEW
}

private fun formatTimeDiff(diffMs: Long): String {
    val totalSeconds = abs(diffMs) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val sign = if (diffMs >= 0) "+" else "-"
    return "$sign$minutes:${seconds.toString().padStart(2, '0')}"
}

private fun formatAbsoluteTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

@Composable
fun PlayerGestureOverlay(
    gesturesEnabled: Boolean,
    // Allows the centre-column pull-down to keep working while the button overlays are
    // visible (gesture controls are temporarily disabled in that mode).
    pullDownEnabled: Boolean = false,
    isPlaying: Boolean,
    isControlsVisible: Boolean = false,
    videoId: String? = null,
    localThumbnailPath: String? = null,
    durationMs: Long = 0L,
    currentPositionMs: Long = 0L,
    onTogglePlayPause: () -> Unit,
    onSeekRelative: (deltaMs: Long) -> Unit,
    onSeekToMs: ((Long) -> Unit)? = null,
    onSingleTap: () -> Unit,
    onShowControls: (() -> Unit)? = null,
    onPullDown: ((dragAmountY: Float) -> Unit)? = null,
    onPullDownEnd: ((velocityY: Float) -> Unit)? = null,
    onScrubStart: (() -> Unit)? = null,
    onScrubEnd: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    // The video surface goes in content(); interactive controls that must sit above
    // the gesture detector go in foregroundContent(). Keeping the detector between
    // the two is what lets taps reach the buttons without being swallowed by the
    // video surface (WebView/PlayerView), while empty areas still fall through to
    // the gesture layer.
    content: @Composable BoxScope.() -> Unit = {},
    foregroundContent: @Composable BoxScope.() -> Unit = {}
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // Gesture state must not restart the pointer-input coroutine, so read all
    // changing values through rememberUpdatedState instead of using them as keys.
    val latestGesturesEnabled by rememberUpdatedState(gesturesEnabled)
    val latestCurrentPositionMs by rememberUpdatedState(currentPositionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestOnSeekRelative by rememberUpdatedState(onSeekRelative)
    val latestOnSeekToMs by rememberUpdatedState(onSeekToMs)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestOnShowControls by rememberUpdatedState(onShowControls)
    val latestOnPullDown by rememberUpdatedState(onPullDown)
    val latestOnPullDownEnd by rememberUpdatedState(onPullDownEnd)
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)

    var activeIndicator by remember { mutableStateOf(IndicatorType.NONE) }
    var indicatorValue by remember { mutableFloatStateOf(0f) }
    var seekPreviewDiffMs by remember { mutableLongStateOf(0L) }
    var seekPreviewTargetMs by remember { mutableLongStateOf(0L) }
    var dismissJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var scrubTimeoutJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val gestureCoords = remember { LayoutCoordinatesRef() }

    fun showIndicator(
        type: IndicatorType,
        value: Float = 0f,
        autoDismissMs: Long? = null
    ) {
        activeIndicator = type
        indicatorValue = value
        dismissJob?.cancel()
        dismissJob = if (autoDismissMs != null) {
            scope.launch {
                delay(autoDismissMs)
                if (activeIndicator == type) activeIndicator = IndicatorType.NONE
            }
        } else {
            null
        }
    }

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val activity = context as? Activity
    val brightnessAdjusted = remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            if (brightnessAdjusted.value) {
                val window = (context as? Activity)?.window
                if (window != null) {
                    val lp = window.attributes
                    if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        window.attributes = lp
                    }
                }
            }
        }
    }

    val pixelsPerPercent = with(density) { 4.5f.dp.toPx() }

    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPosition by remember { mutableStateOf(Offset.Zero) }

    val gestureFocusRequester = remember { FocusRequester() }
    val isTv = remember(context) { context.isTvDevice() }

    LaunchedEffect(isControlsVisible, isTv) {
        if (!isControlsVisible && isTv) {
            delay(120L)
            runCatching { gestureFocusRequester.requestFocus() }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Underlying video surface. It must sit below the gesture detector so that
        // taps the native player surface (WebView/PlayerView) would consume still
        // reach the detector.
        content()

        // 2. Unified gesture detector layer (active whether controls are visible or hidden)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { gestureCoords.value = it }
                .focusRequester(gestureFocusRequester)
                .focusable()
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        val keyCode = keyEvent.nativeKeyEvent.keyCode
                        if (!isControlsVisible) {
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT,
                                KeyEvent.KEYCODE_DPAD_RIGHT,
                                KeyEvent.KEYCODE_DPAD_UP,
                                KeyEvent.KEYCODE_DPAD_DOWN,
                                KeyEvent.KEYCODE_DPAD_CENTER,
                                KeyEvent.KEYCODE_ENTER,
                                KeyEvent.KEYCODE_NUMPAD_ENTER,
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_MEDIA_PLAY,
                                KeyEvent.KEYCODE_MEDIA_PAUSE,
                                KeyEvent.KEYCODE_MEDIA_REWIND,
                                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                                    latestOnShowControls?.invoke() ?: latestOnSingleTap()
                                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                                        latestOnSeekRelative(-10_000L)
                                        showIndicator(IndicatorType.REWIND, autoDismissMs = 800L)
                                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                                        latestOnSeekRelative(10_000L)
                                        showIndicator(IndicatorType.FAST_FORWARD, autoDismissMs = 800L)
                                    }
                                    true
                                }
                                else -> false
                            }
                        } else {
                            latestOnShowControls?.invoke()
                            when (keyCode) {
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                    latestOnTogglePlayPause()
                                    true
                                }
                                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                                    if (!isPlaying) latestOnTogglePlayPause()
                                    true
                                }
                                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                    if (isPlaying) latestOnTogglePlayPause()
                                    true
                                }
                                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                                    latestOnSeekRelative(-10_000L)
                                    showIndicator(IndicatorType.REWIND, autoDismissMs = 800L)
                                    true
                                }
                                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                                    latestOnSeekRelative(10_000L)
                                    showIndicator(IndicatorType.FAST_FORWARD, autoDismissMs = 800L)
                                    true
                                }
                                else -> false
                            }
                        }
                    } else false
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            val downPos = down.position
                            val screenWidth = size.width.toFloat().coerceAtLeast(1f)
                            val screenHeight = size.height.toFloat().coerceAtLeast(1f)
                            val xFrac = downPos.x / screenWidth

                            // Check double tap timing and distance
                            val isDoubleTap = (downTime - lastTapTime) < 320L &&
                                    abs(downPos.x - lastTapPosition.x) < 140f &&
                                    abs(downPos.y - lastTapPosition.y) < 140f

                            if (isDoubleTap && latestGesturesEnabled) {
                                lastTapTime = 0L
                                when {
                                    xFrac < 0.35f -> {
                                        latestOnSeekRelative(-10_000L)
                                        showIndicator(IndicatorType.REWIND, autoDismissMs = 700L)
                                    }
                                    xFrac > 0.65f -> {
                                        latestOnSeekRelative(10_000L)
                                        showIndicator(IndicatorType.FAST_FORWARD, autoDismissMs = 700L)
                                    }
                                    else -> {
                                        latestOnTogglePlayPause()
                                        showIndicator(IndicatorType.PLAY_PAUSE, autoDismissMs = 700L)
                                    }
                                }
                                do {
                                    val event = awaitPointerEvent()
                                } while (event.changes.any { it.pressed })
                                continue
                            }

                            lastTapTime = downTime
                            lastTapPosition = downPos

                            var pointer = down
                            var dragStarted = false
                            var isVerticalDrag = false
                            var isHorizontalDrag = false
                            var accumulatedX = 0f
                            var accumulatedY = 0f
                            var isLeftSwipe = false
                            var isRightSwipe = false
                            var isPullDown = false
                            var startPercent = 50f
                            var maxVol = 15
                            var baseSeekMs = latestCurrentPositionMs
                            var scrubActive = false
                            var lastSeekEmitAt = 0L
                            // Smoothed vertical velocity (px/s, positive = downward) so a
                            // quick flick can dock the player without dragging it far.
                            var pullDownVelocity = 0f
                            var lastMoveAt = downTime
                            // Measure deltas in window space: the player bar is translated
                            // and scaled during a pull-down, so local deltas would cancel
                            // out and the drag would trail the finger.
                            val coordsAtDown = gestureCoords.value
                            var lastWindowPos = if (coordsAtDown != null && coordsAtDown.isAttached) {
                                coordsAtDown.localToWindow(downPos)
                            } else {
                                downPos
                            }

                            val touchSlop = viewConfiguration.touchSlop

                            fun endScrub(seekToFinal: Boolean) {
                                if (!scrubActive) return
                                scrubActive = false
                                if (seekToFinal) latestOnSeekToMs?.invoke(seekPreviewTargetMs)
                                latestOnScrubEnd?.invoke()
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointer.id } ?: break
                                    // Another handler (e.g. the mini-player bar drag) claimed
                                    // this gesture; don't apply the same delta twice.
                                    if (change.isConsumed) break
                                    if (!change.pressed) {
                                        scrubTimeoutJob?.cancel()
                                        if (dragStarted) {
                                            if (isHorizontalDrag) {
                                                endScrub(seekToFinal = true)
                                            } else if (isVerticalDrag) {
                                                if (isRightSwipe) {
                                                    val percentDelta = -accumulatedY / pixelsPerPercent
                                                    val finalPercent = (startPercent + percentDelta).coerceIn(0f, 100f)
                                                    val finalFraction = finalPercent / 100f
                                                    val isCarActive = io.tehred5pade.frontporch.auto.FrontPorchCarAppService.hasActiveSession() ||
                                                        (context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR ||
                                                        io.tehred5pade.frontporch.auto.FrontPorchMediaService.instance != null
                                                    if (!isCarActive) {
                                                        val targetVol = (finalFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                                    }
                                                }
                                                // Only the centre-column pull-down changes the
                                                // collapse progress; volume/brightness swipes must
                                                // not settle it.
                                                if (isPullDown) {
                                                    latestOnPullDownEnd?.invoke(pullDownVelocity)
                                                }
                                            }
                                            activeIndicator = IndicatorType.NONE
                                        } else {
                                            val thisTapTime = downTime
                                            scope.launch {
                                                delay(220L)
                                                if (lastTapTime == thisTapTime) {
                                                    latestOnSingleTap()
                                                }
                                            }
                                        }
                                        break
                                    }

                                    val coordsNow = gestureCoords.value
                                    val windowPos = if (coordsNow != null && coordsNow.isAttached) {
                                        coordsNow.localToWindow(change.position)
                                    } else {
                                        change.position
                                    }
                                    val dragDelta = windowPos - lastWindowPos
                                    lastWindowPos = windowPos
                                    val nowMs = change.uptimeMillis
                                    val dtMs = (nowMs - lastMoveAt).coerceAtLeast(1L)
                                    lastMoveAt = nowMs
                                    val instantVelY = dragDelta.y / dtMs * 1000f
                                    pullDownVelocity = pullDownVelocity * 0.7f + instantVelY * 0.3f
                                    pointer = change

                                    if (!dragStarted) {
                                        accumulatedX += dragDelta.x
                                        accumulatedY += dragDelta.y
                                        if (abs(accumulatedX) > touchSlop || abs(accumulatedY) > touchSlop) {
                                            val isVertical = abs(accumulatedY) >= abs(accumulatedX)
                                            val inCenterColumn = xFrac in 0.35f..0.65f
                                            // While the button overlays are up, the only
                                            // gesture left is the centre-column pull-down.
                                            val pullDownAllowed = isVertical &&
                                                inCenterColumn &&
                                                latestOnPullDown != null &&
                                                (latestGesturesEnabled || pullDownEnabled)

                                            if (!latestGesturesEnabled && !pullDownAllowed) break

                                            dragStarted = true
                                            if (!isVertical) {
                                                isHorizontalDrag = true
                                                baseSeekMs = latestCurrentPositionMs
                                                seekPreviewDiffMs = 0L
                                                seekPreviewTargetMs = baseSeekMs
                                                activeIndicator = IndicatorType.SEEK_PREVIEW
                                                scrubTimeoutJob?.cancel()
                                                scrubTimeoutJob = scope.launch {
                                                    delay(5000L)
                                                    if (activeIndicator == IndicatorType.SEEK_PREVIEW) {
                                                        activeIndicator = IndicatorType.NONE
                                                    }
                                                }
                                                scrubActive = true
                                                latestOnScrubStart?.invoke()
                                            } else {
                                                isVerticalDrag = true
                                                isPullDown = pullDownAllowed
                                                isLeftSwipe = latestGesturesEnabled && !isPullDown && xFrac < 0.40f
                                                isRightSwipe = latestGesturesEnabled && !isPullDown && xFrac > 0.60f
                                                if (isRightSwipe) {
                                                    maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                                    val currVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                                    startPercent = (currVol.toFloat() / maxVol.toFloat()) * 100f
                                                }
                                            }
                                        }
                                    } else {
                                        change.consume()
                                        if (isHorizontalDrag) {
                                            accumulatedX += dragDelta.x
                                            val absX = abs(accumulatedX)
                                            val sign = if (accumulatedX >= 0f) 1f else -1f
                                            val quarterWidth = (screenWidth * 0.25f).coerceAtLeast(1f)
                                            val dpMoved = absX / density.density

                                            val deltaSec = if (dpMoved <= (quarterWidth / density.density)) {
                                                // First 25% of display: progressive fine control (0.5s per dp)
                                                dpMoved * 0.5f
                                            } else {
                                                // Past 25% of display: progressive fast jump rate (2.0s per dp)
                                                val firstQSecs = (quarterWidth / density.density) * 0.5f
                                                val remDp = dpMoved - (quarterWidth / density.density)
                                                firstQSecs + remDp * 2.0f
                                            }

                                            val deltaMs = (sign * deltaSec * 1000L).toLong()
                                            val maxMs = latestDurationMs.coerceAtLeast(1L)
                                            val targetMs = (baseSeekMs + deltaMs).coerceIn(0L, maxMs)
                                            seekPreviewDiffMs = targetMs - baseSeekMs
                                            seekPreviewTargetMs = targetMs

                                            // Throttle real seeks so the preview stays smooth and
                                            // ExoPlayer is not re-seeked for every touch sample.
                                            val now = System.currentTimeMillis()
                                            if (now - lastSeekEmitAt >= 50L) {
                                                lastSeekEmitAt = now
                                                latestOnSeekToMs?.invoke(targetMs)
                                            }
                                        } else if (isVerticalDrag) {
                                            accumulatedY += dragDelta.y
                                            if (isPullDown) {
                                                latestOnPullDown?.invoke(dragDelta.y)
                                            } else if (isLeftSwipe) {
                                                val deltaFrac = -dragDelta.y / (screenHeight * 0.40f)
                                                val window = activity?.window
                                                if (window != null) {
                                                    val lp = window.attributes
                                                    val currentB = if (lp.screenBrightness < 0f) {
                                                        try {
                                                            android.provider.Settings.System.getInt(
                                                                context.contentResolver,
                                                                android.provider.Settings.System.SCREEN_BRIGHTNESS
                                                            ) / 255f
                                                        } catch (_: Exception) { 0.5f }
                                                    } else {
                                                        lp.screenBrightness
                                                    }
                                                    val newB = (currentB + deltaFrac).coerceIn(0.01f, 1.0f)
                                                    lp.screenBrightness = newB
                                                    window.attributes = lp
                                                    brightnessAdjusted.value = true
                                                    showIndicator(IndicatorType.BRIGHTNESS, newB)
                                                }
                                            } else if (isRightSwipe) {
                                                val percentDelta = -accumulatedY / pixelsPerPercent
                                                val targetPercent = (startPercent + percentDelta).coerceIn(0f, 100f)
                                                val fraction = targetPercent / 100f

                                                PlaybackSessionHolder.activeExoPlayer?.volume = fraction
                                                PlaybackSessionHolder.activeWebView?.evaluateJavascript(
                                                    "var v=document.querySelector('video'); if(v) v.volume = $fraction;",
                                                    null
                                                )
                                                val isCarActive = io.tehred5pade.frontporch.auto.FrontPorchCarAppService.hasActiveSession() ||
                                                    (context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR ||
                                                    io.tehred5pade.frontporch.auto.FrontPorchMediaService.instance != null
                                                if (!isCarActive) {
                                                    val targetVol = (fraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                                }

                                                showIndicator(IndicatorType.VOLUME, fraction)
                                            }
                                        }
                                    }
                                }
                            } finally {
                                // Cancellation (e.g. gestures toggled off) must not leave the
                                // host stuck in "scrubbing" state.
                                endScrub(seekToFinal = true)
                            }
                        }
                    }
                }
        )

        // 3. Controls that must receive taps before the gesture detector. Empty areas
        // of this layer have no pointer input, so they fall through to the detector.
        foregroundContent()

        // 4. Indicator badges (brightness/volume/rewind/fast-forward/seek preview)
        AnimatedVisibility(
            visible = activeIndicator != IndicatorType.NONE,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            when (activeIndicator) {
                IndicatorType.BRIGHTNESS -> VerticalValueIndicator(
                    icon = Icons.Default.Brightness7,
                    label = "Brightness",
                    value = indicatorValue
                )
                IndicatorType.VOLUME -> VerticalValueIndicator(
                    icon = if (indicatorValue > 0f) Icons.Default.VolumeUp else Icons.Default.VolumeMute,
                    label = "Volume",
                    value = indicatorValue
                )
                IndicatorType.REWIND -> ActionBadge(
                    icon = Icons.Default.FastRewind,
                    text = "10s"
                )
                IndicatorType.FAST_FORWARD -> ActionBadge(
                    icon = Icons.Default.FastForward,
                    text = "10s"
                )
                IndicatorType.PLAY_PAUSE -> ActionBadge(
                    icon = if (isPlaying) Icons.Default.PlayArrow else Icons.Default.Pause,
                    text = if (isPlaying) "Play" else "Pause"
                )
                IndicatorType.SEEK_PREVIEW -> SeekPreviewIndicator(
                    diffMs = seekPreviewDiffMs,
                    targetMs = seekPreviewTargetMs,
                    durationMs = durationMs
                )
                IndicatorType.NONE -> {}
            }
        }
    }
}

@Composable
private fun SeekPreviewIndicator(
    diffMs: Long,
    targetMs: Long,
    durationMs: Long
) {
    Surface(
        color = Color.Black.copy(alpha = 0.85f),
        contentColor = Color.White,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 12.dp
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text(
                text = formatTimeDiff(diffMs),
                style = MaterialTheme.typography.headlineSmall,
                color = if (diffMs >= 0) Color(0xFF4CAF50) else Color(0xFFFF5252)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${formatAbsoluteTime(targetMs)} / ${formatAbsoluteTime(durationMs)}",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun VerticalValueIndicator(
    icon: ImageVector,
    label: String,
    value: Float
) {
    Surface(
        color = Color.Black.copy(alpha = 0.8f),
        contentColor = Color.White,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            val percent = (value * 100).roundToInt()
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.3f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(value.coerceIn(0f, 1f))
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}

@Composable
private fun ActionBadge(
    icon: ImageVector,
    text: String
) {
    Surface(
        color = Color.Black.copy(alpha = 0.8f),
        contentColor = Color.White,
        shape = CircleShape,
        shadowElevation = 8.dp
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
        }
    }
}
