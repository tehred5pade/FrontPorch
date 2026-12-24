package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.ui.player.LoudnessGainTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioNormalizationTest {

    private fun feed(tracker: LoudnessGainTracker, meanSquare: Double, blocks: Int): Double {
        var gain = tracker.currentGain
        repeat(blocks) { gain = tracker.update(meanSquare, frames = 4096, sampleRate = 48_000) }
        return gain
    }

    @Test
    fun loudMaterialIsAttenuatedTowardTarget() {
        val tracker = LoudnessGainTracker()
        // RMS 0.8 (near full scale) for ~10 seconds of blocks.
        val gain = feed(tracker, meanSquare = 0.64, blocks = 120)
        assertTrue("gain=$gain", gain in 0.20..0.30)
    }

    @Test
    fun quietMaterialIsBoostedTowardTarget() {
        val tracker = LoudnessGainTracker()
        // RMS 0.02 (very quiet) for ~20 seconds of blocks.
        val gain = feed(tracker, meanSquare = 0.0004, blocks = 240)
        assertTrue("gain=$gain", gain >= 2.5)
    }

    @Test
    fun resetRestoresUnityGain() {
        val tracker = LoudnessGainTracker()
        feed(tracker, meanSquare = 0.64, blocks = 60)
        tracker.reset()
        assertEquals(1.0, tracker.currentGain, 1e-9)
    }

    @Test
    fun silenceDoesNotExplodeGainBeyondCap() {
        val tracker = LoudnessGainTracker()
        val gain = feed(tracker, meanSquare = 0.0, blocks = 240)
        assertTrue("gain=$gain", gain <= LoudnessGainTracker.MAX_GAIN)
        assertTrue("gain=$gain", gain >= 1.0)
    }
}
