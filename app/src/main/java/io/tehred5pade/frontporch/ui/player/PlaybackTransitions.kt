package io.tehred5pade.frontporch.ui.player

import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure helpers for gapless/crossfade track transitions in the music player.
 * Kept free of ExoPlayer types so the transition math is unit-testable.
 */

/** Equal-power crossfade gains: at [progress]=0 the outgoing track is full, at 1 the incoming is. */
internal fun crossfadeGains(progress: Float): Pair<Float, Float> {
    val p = progress.coerceIn(0f, 1f)
    val angle = p * (Math.PI.toFloat() / 2f)
    return cos(angle) to sin(angle)
}

/**
 * Crossfade progress for a position inside the outgoing track.
 * Returns 0 before the fade window, 1 at/after the end of the track.
 */
internal fun crossfadeProgress(positionMs: Long, durationMs: Long, fadeDurationMs: Long): Float {
    if (durationMs <= 0L) return 0f
    if (fadeDurationMs <= 0L) return if (positionMs >= durationMs) 1f else 0f
    val fadeStartMs = (durationMs - fadeDurationMs).coerceAtLeast(0L)
    if (positionMs < fadeStartMs) return 0f
    if (positionMs >= durationMs) return 1f
    val windowMs = (durationMs - fadeStartMs).coerceAtLeast(1L)
    return ((positionMs - fadeStartMs).toFloat() / windowMs.toFloat()).coerceIn(0f, 1f)
}

/** Resume position for a track entering playback, mirroring the main load path's rules. */
internal fun transitionResumeMs(startAtMs: Long, savedPositionMs: Long?): Long = when {
    startAtMs > 0L -> startAtMs
    savedPositionMs != null && savedPositionMs > 3_000L -> savedPositionMs
    else -> 0L
}

/** Effective fade length: crossfade only applies when enabled and the track is longer than the fade. */
internal fun effectiveCrossfadeMs(
    enabled: Boolean,
    requestedFadeMs: Long,
    durationMs: Long
): Long {
    if (!enabled || requestedFadeMs <= 0L || durationMs <= 0L) return 0L
    // Never fade across more than half of a short track (jingles/stingers stay intact).
    return minOf(requestedFadeMs, durationMs / 2L)
}
