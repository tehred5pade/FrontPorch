package io.tehred5pade.frontporch.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSegment
import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.util.tvFocusHighlight
import kotlinx.coroutines.delay

private fun formatDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0:00"
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

@Composable
fun PlayerSeekBarOverlay(
    getCurrentPositionMs: () -> Long,
    durationSeconds: Long,
    sponsorSegments: List<SponsorSegment>,
    onSeekToSeconds: (Long) -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    var positionMs by remember { mutableLongStateOf(getCurrentPositionMs()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            if (!isScrubbing) {
                positionMs = getCurrentPositionMs()
            }
            delay(100L)
        }
    }

    val currentSeconds = positionMs / 1000L
    val displayedSeconds = if (isScrubbing && durationSeconds > 0L) {
        (scrubFraction * durationSeconds).toLong()
    } else {
        currentSeconds
    }
    val sliderValue = if (isScrubbing) {
        scrubFraction
    } else if (durationSeconds > 0L) {
        (currentSeconds.toFloat() / durationSeconds.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Text(
            text = formatDuration(displayedSeconds),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall
        )

        SegmentedDotScrubber(
            value = sliderValue,
            durationSeconds = durationSeconds,
            sponsorSegments = sponsorSegments,
            onValueChange = { frac ->
                isScrubbing = true
                scrubFraction = frac
            },
            onValueChangeFinished = {
                val targetSec = (scrubFraction * durationSeconds).toLong()
                isScrubbing = false
                onSeekToSeconds(targetSec)
            },
            accentColor = accentColor,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
        )

        Text(
            text = formatDuration(durationSeconds),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoPlayerControlsOverlay(
    visible: Boolean,
    isPlaying: Boolean,
    getCurrentPositionMs: () -> Long,
    durationSeconds: Long,
    hasPreviousVideo: Boolean,
    hasNextVideo: Boolean,
    sponsorSegments: List<SponsorSegment>,
    currentQuality: String = "Auto",
    availableQualities: List<String> = listOf("Auto", "1080p", "720p", "480p", "360p"),
    currentCaption: String = "Off",
    availableCaptions: List<String> = listOf("Off", "On", "Auto"),
    onQualitySelected: (String) -> Unit = {},
    onCaptionSelected: (String) -> Unit = {},
    onPreviousVideo: () -> Unit,
    onReplay10: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward10: () -> Unit,
    onNextVideo: () -> Unit,
    onSeekToSeconds: (Long) -> Unit,
    showQualityButton: Boolean = true,
    showCaptionButton: Boolean = true,
    showPipButton: Boolean = true,
    onEnterPip: () -> Unit = {},
    onUserInteraction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val qualityFocusRequester = remember { FocusRequester() }
    val captionFocusRequester = remember { FocusRequester() }
    val lastRightButtonFocusRequester = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    val latestOnUserInteraction by rememberUpdatedState(onUserInteraction)

    LaunchedEffect(visible) {
        if (visible && isTv) {
            delay(120L)
            runCatching { playPauseFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        latestOnUserInteraction?.invoke()
                    }
                    false
                }
        ) {
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // Top Right Quality & PiP Controls Overlay
                if (showQualityButton || showPipButton) {
                    var qualityMenuExpanded by remember { mutableStateOf(false) }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                    ) {
                        if (showPipButton) {
                            Surface(
                                onClick = onEnterPip,
                                shape = RoundedCornerShape(16.dp),
                                color = Color.Black.copy(alpha = 0.5f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PictureInPictureAlt,
                                        contentDescription = "Pop-Up / Picture-in-Picture",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        if (showQualityButton) {
                            Box {
                                Surface(
                                    onClick = { qualityMenuExpanded = true },
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.Black.copy(alpha = 0.5f),
                                    modifier = Modifier
                                        .focusRequester(qualityFocusRequester)
                                        .focusProperties {
                                            down = playPauseFocusRequester
                                        }
                                        .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(16.dp)) else Modifier)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = currentQuality,
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = qualityMenuExpanded,
                                    onDismissRequest = { qualityMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Quality: $currentQuality") },
                                        onClick = {},
                                        enabled = false
                                    )
                                    HorizontalDivider()
                                    availableQualities.forEach { q ->
                                        DropdownMenuItem(
                                            text = { Text(q) },
                                            onClick = {
                                                qualityMenuExpanded = false
                                                onQualitySelected(q)
                                            },
                                            modifier = if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(4.dp)) else Modifier
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom Right Closed Caption Overlay (above progress bar)
                if (showCaptionButton) {
                    var captionMenuExpanded by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 48.dp)
                    ) {
                        IconButton(
                            onClick = { captionMenuExpanded = true },
                            modifier = Modifier
                                .size(36.dp)
                                .focusRequester(captionFocusRequester)
                                .focusProperties {
                                    left = lastRightButtonFocusRequester
                                }
                                .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ClosedCaption,
                                contentDescription = "Closed Captions",
                                tint = if (currentCaption != "Off") scheme.primary else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = captionMenuExpanded,
                            onDismissRequest = { captionMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Subtitles / CC") },
                                onClick = {},
                                enabled = false
                            )
                            HorizontalDivider()
                            availableCaptions.forEach { cap ->
                                DropdownMenuItem(
                                    text = { Text(cap) },
                                    onClick = {
                                        captionMenuExpanded = false
                                        onCaptionSelected(cap)
                                    },
                                    modifier = if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(4.dp)) else Modifier
                                )
                            }
                        }
                    }
                }

                // Play/Pause is always dead-center: side buttons live in equal-weight
                // sections on either side, so asymmetric rows (first/last track)
                // don't shift it. All sizes scale down proportionally when the
                // full row would overflow the available width.
                BoxWithConstraints(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                ) {
                    val sideCount = (if (hasPreviousVideo) 1 else 0) + 2 +
                        (if (hasNextVideo) 1 else 0)
                    val desiredWidthDp = 58f + sideCount * 44f + sideCount * 18f
                    val scale = if (maxWidth.value < desiredWidthDp) {
                        (maxWidth.value / desiredWidthDp).coerceAtLeast(0.55f)
                    } else {
                        1f
                    }
                    val centerButton = (58f * scale).dp
                    val sideButton = (44f * scale).dp
                    val gap = (18f * scale).dp
                    val centerIcon = (34f * scale).dp.coerceAtLeast(20.dp)
                    val skipIcon = (28f * scale).dp.coerceAtLeast(18.dp)
                    val seekIcon = (26f * scale).dp.coerceAtLeast(18.dp)

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(centerButton)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (hasPreviousVideo) {
                                IconButton(
                                    onClick = onPreviousVideo,
                                    modifier = Modifier
                                        .size(sideButton)
                                        .focusProperties { up = qualityFocusRequester }
                                        .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipPrevious,
                                        contentDescription = "Previous video",
                                        tint = Color.White,
                                        modifier = Modifier.size(skipIcon)
                                    )
                                }
                            }

                            IconButton(
                                onClick = onReplay10,
                                modifier = Modifier
                                    .size(sideButton)
                                    .focusProperties { up = qualityFocusRequester }
                                    .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Replay10,
                                    contentDescription = "Rewind 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(seekIcon)
                                )
                            }
                        }

                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .size(centerButton)
                                .focusRequester(playPauseFocusRequester)
                                .focusProperties { up = qualityFocusRequester }
                                .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(centerIcon)
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.Start),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = onForward10,
                                modifier = Modifier
                                    .size(sideButton)
                                    .then(if (!hasNextVideo) Modifier.focusRequester(lastRightButtonFocusRequester) else Modifier)
                                    .focusProperties {
                                        up = qualityFocusRequester
                                        if (!hasNextVideo) right = captionFocusRequester
                                    }
                                    .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Forward10,
                                    contentDescription = "Forward 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(seekIcon)
                                )
                            }

                            if (hasNextVideo) {
                                IconButton(
                                    onClick = onNextVideo,
                                    modifier = Modifier
                                        .size(sideButton)
                                        .focusRequester(lastRightButtonFocusRequester)
                                        .focusProperties {
                                            up = qualityFocusRequester
                                            right = captionFocusRequester
                                        }
                                        .then(if (isTv) Modifier.tvFocusHighlight(shape = CircleShape) else Modifier)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipNext,
                                        contentDescription = "Next video",
                                        tint = Color.White,
                                        modifier = Modifier.size(skipIcon)
                                    )
                                }
                            }
                        }
                    }
                }

                // Isolated seek bar overlay: progress ticks run here so parent screen & AndroidView never recompose!
                PlayerSeekBarOverlay(
                    getCurrentPositionMs = getCurrentPositionMs,
                    durationSeconds = durationSeconds,
                    sponsorSegments = sponsorSegments,
                    onSeekToSeconds = onSeekToSeconds,
                    accentColor = scheme.primary,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)) else Modifier)
                )
            }
        }
    }
}
