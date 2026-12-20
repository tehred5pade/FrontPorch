package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.ui.player.crossfadeGains
import io.tehred5pade.frontporch.ui.player.crossfadeProgress
import io.tehred5pade.frontporch.ui.player.effectiveCrossfadeMs
import io.tehred5pade.frontporch.ui.player.transitionResumeMs
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

class PlaybackTransitionsTest {

    @Test
    fun crossfadeGainsEqualPowerAtProgress() {
        // At progress 0, outgoing track should be full volume (1.0) and incoming 0.0
        val (outStart, inStart) = crossfadeGains(0f)
        assertEquals(1.0f, outStart, 1e-4f)
        assertEquals(0.0f, inStart, 1e-4f)

        // At progress 0.5, equal-power gains (cos(pi/4), sin(pi/4)) should both equal 1/sqrt(2) ~ 0.7071
        val (outMid, inMid) = crossfadeGains(0.5f)
        val expectedMid = (1.0 / sqrt(2.0)).toFloat()
        assertEquals(expectedMid, outMid, 1e-4f)
        assertEquals(expectedMid, inMid, 1e-4f)

        // At progress 1.0, outgoing is 0.0 and incoming is 1.0
        val (outEnd, inEnd) = crossfadeGains(1.0f)
        assertEquals(0.0f, outEnd, 1e-4f)
        assertEquals(1.0f, inEnd, 1e-4f)
    }

    @Test
    fun crossfadeProgressWindowCalculation() {
        val durationMs = 180_000L // 3 minutes
        val fadeMs = 2_000L // 2 second crossfade
        val fadeStartMs = durationMs - fadeMs // 178,000 ms

        // Position before fade start -> progress 0
        assertEquals(0.0f, crossfadeProgress(100_000L, durationMs, fadeMs), 1e-4f)

        // Position exactly at fade start -> progress 0
        assertEquals(0.0f, crossfadeProgress(fadeStartMs, durationMs, fadeMs), 1e-4f)

        // Midpoint of fade -> progress 0.5
        assertEquals(0.5f, crossfadeProgress(fadeStartMs + 1_000L, durationMs, fadeMs), 1e-4f)

        // End of track -> progress 1.0
        assertEquals(1.0f, crossfadeProgress(durationMs, durationMs, fadeMs), 1e-4f)

        // Past end of track -> progress clamped to 1.0
        assertEquals(1.0f, crossfadeProgress(durationMs + 1_000L, durationMs, fadeMs), 1e-4f)
    }

    @Test
    fun effectiveCrossfadeMsCapsShortTracks() {
        // Disabled -> 0 ms fade
        assertEquals(0L, effectiveCrossfadeMs(enabled = false, requestedFadeMs = 2_000L, durationMs = 180_000L))

        // Normal long track -> full requested fade duration
        assertEquals(2_000L, effectiveCrossfadeMs(enabled = true, requestedFadeMs = 2_000L, durationMs = 180_000L))

        // Short track (e.g. 2s jingle) -> capped at half of duration (1s)
        assertEquals(1_000L, effectiveCrossfadeMs(enabled = true, requestedFadeMs = 2_000L, durationMs = 2_000L))

        // Zero duration -> 0 ms fade
        assertEquals(0L, effectiveCrossfadeMs(enabled = true, requestedFadeMs = 2_000L, durationMs = 0L))
    }

    @Test
    fun transitionResumeMsLogic() {
        // Explicit startAtMs takes priority
        assertEquals(15_000L, transitionResumeMs(startAtMs = 15_000L, savedPositionMs = 45_000L))

        // Saved position above 3s threshold is restored
        assertEquals(45_000L, transitionResumeMs(startAtMs = 0L, savedPositionMs = 45_000L))

        // Saved position <= 3s starts from 0
        assertEquals(0L, transitionResumeMs(startAtMs = 0L, savedPositionMs = 2_000L))

        // No saved position starts from 0
        assertEquals(0L, transitionResumeMs(startAtMs = 0L, savedPositionMs = null))
    }
}
