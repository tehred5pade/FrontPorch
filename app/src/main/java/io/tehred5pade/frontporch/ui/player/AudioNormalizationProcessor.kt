package io.tehred5pade.frontporch.ui.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/** Global on/off for [AudioNormalizationProcessor] instances (music players). */
object AudioNormalizationState {
    @Volatile
    var enabled: Boolean = false
}

/**
 * Pure gain-tracking math for loudness normalization, split out from the
 * [AudioProcessor] so it can be unit-tested on the JVM. Tracks a smoothed
 * mean-square level and steers the applied gain so the smoothed RMS tends
 * toward [TARGET_RMS], with fast attack (turn down quickly when loud) and
 * slow release (turn up gradually when quiet) to avoid pumping.
 */
internal class LoudnessGainTracker {
    private var smoothedPower: Double = TARGET_RMS * TARGET_RMS

    var currentGain: Double = 1.0
        private set

    fun update(blockMeanSquare: Double, frames: Int, sampleRate: Int): Double {
        if (frames <= 0 || sampleRate <= 0) return currentGain
        val blockRms = sqrt(blockMeanSquare.coerceAtLeast(0.0))
        val smoothedRms = sqrt(smoothedPower)
        val powerAlpha = alpha(tauSeconds = if (blockRms > smoothedRms) 0.15 else 1.2, frames, sampleRate)
        smoothedPower += (blockMeanSquare - smoothedPower) * powerAlpha
        val desired = (TARGET_RMS / sqrt(smoothedPower.coerceAtLeast(1e-12)))
            .coerceIn(MIN_GAIN, MAX_GAIN)
        val gainAlpha = alpha(tauSeconds = if (desired < currentGain) 0.08 else 0.9, frames, sampleRate)
        currentGain += (desired - currentGain) * gainAlpha
        return currentGain
    }

    fun reset() {
        smoothedPower = TARGET_RMS * TARGET_RMS
        currentGain = 1.0
    }

    private fun alpha(tauSeconds: Double, frames: Int, sampleRate: Int): Double =
        1.0 - exp(-frames.toDouble() / (sampleRate * tauSeconds))

    companion object {
        const val TARGET_RMS = 0.18
        const val MIN_GAIN = 0.2
        const val MAX_GAIN = 3.0
        const val PEAK_LIMIT = 0.99
    }
}

/**
 * ExoPlayer [AudioProcessor] that evens out loudness across songs: quiet
 * tracks are boosted and loud tracks attenuated toward a common RMS level,
 * with a per-block peak limiter so boosted material does not clip. When
 * [AudioNormalizationState.enabled] is false, audio passes through unchanged,
 * so toggling takes effect live without rebuilding the player. Wired only
 * into audio-only music players (see [buildMusicastExoPlayer]'s audioOnly
 * path). Unsupported encodings throw [AudioProcessor.UnhandledAudioFormatException]
 * so the sink inserts a converter in front of this processor.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioNormalizationProcessor : AudioProcessor {

    private var inputFormat: AudioProcessor.AudioFormat? = null
    private var outputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private val gainTracker = LoudnessGainTracker()

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputFormat = inputAudioFormat
        gainTracker.reset()
        return inputAudioFormat
    }

    override fun isActive(): Boolean = inputFormat != null

    override fun queueInput(inputBuffer: ByteBuffer) {
        val format = inputFormat
        val remaining = inputBuffer.remaining()
        if (outputBuffer.capacity() < remaining) {
            outputBuffer = ByteBuffer.allocateDirect(remaining).order(ByteOrder.nativeOrder())
        }
        outputBuffer.clear()
        if (format == null || remaining == 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val duplicate = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        inputBuffer.position(inputBuffer.limit())
        if (!AudioNormalizationState.enabled) {
            outputBuffer.put(duplicate)
            outputBuffer.flip()
            return
        }
        val sampleRate = format.sampleRate
        val channelCount = format.channelCount.coerceAtLeast(1)
        if (format.encoding == C.ENCODING_PCM_FLOAT) {
            val samples = duplicate.asFloatBuffer()
            val count = samples.remaining()
            var sumSq = 0.0
            var peak = 0.0f
            for (i in 0 until count) {
                val v = samples.get(i)
                sumSq += v.toDouble() * v.toDouble()
                val a = abs(v)
                if (a > peak) peak = a
            }
            val frames = count / channelCount
            val blockGain = gainTracker.update(if (count > 0) sumSq / count else 0.0, frames, sampleRate)
            val applied = min(blockGain, if (peak > 0f) LoudnessGainTracker.PEAK_LIMIT / peak else blockGain)
            val out = outputBuffer.asFloatBuffer()
            for (i in 0 until count) {
                val scaled = (samples.get(i).toDouble() * applied).toFloat()
                out.put(i, scaled.coerceIn(-1f, 1f))
            }
            outputBuffer.position(count * Float.SIZE_BYTES)
            outputBuffer.flip()
        } else {
            val samples = duplicate.asShortBuffer()
            val count = samples.remaining()
            var sumSq = 0.0
            var peak = 0
            for (i in 0 until count) {
                val v = samples.get(i).toDouble() / Short.MAX_VALUE
                sumSq += v * v
                val a = abs(samples.get(i).toInt())
                if (a > peak) peak = a
            }
            val frames = count / channelCount
            val blockGain = gainTracker.update(if (count > 0) sumSq / count else 0.0, frames, sampleRate)
            val peakNorm = peak.toDouble() / Short.MAX_VALUE
            val applied = min(blockGain, if (peakNorm > 0.0) LoudnessGainTracker.PEAK_LIMIT / peakNorm else blockGain)
            val out = outputBuffer.asShortBuffer()
            for (i in 0 until count) {
                val scaled = (samples.get(i).toDouble() / Short.MAX_VALUE * applied).coerceIn(-1.0, 1.0)
                out.put(i, (scaled * Short.MAX_VALUE).toInt().toShort())
            }
            outputBuffer.position(count * Short.SIZE_BYTES)
            outputBuffer.flip()
        }
    }

    override fun queueEndOfStream() {
        // Processing is synchronous per input block; nothing is buffered.
    }

    override fun getOutput(): ByteBuffer = outputBuffer

    override fun isEnded(): Boolean = true

    @Suppress("DEPRECATION")
    override fun flush() {
        gainTracker.reset()
        outputBuffer.clear()
    }

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        flush()
    }

    override fun reset() {
        inputFormat = null
        flush()
    }
}
