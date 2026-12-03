package io.tehred5pade.frontporch.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun AnimatedWavyProgressBar(
    progress: Float,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.18f),
    height: Dp = 6.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "wavy_progress")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    // Smoothly flatten the wave into a straight line when paused.
    val amplitudeMultiplier by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "wave_amplitude"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val clamped = progress.coerceIn(0f, 1f)
        val centerY = size.height / 2f
        val activeWidth = size.width * clamped
        val trackStroke = (size.height * 0.30f).coerceAtLeast(1.dp.toPx())
        // Ripple strength tracks the playhead: smoothstep keeps the very beginning of a
        // video almost flat and then the wave builds up as playback advances, so a short
        // filled segment never looks like one big crest sitting on the left.
        val positionRamp = clamped * clamped * (3f - 2f * clamped)

        // Remaining straight track.
        if (activeWidth < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(activeWidth, centerY),
                end = Offset(size.width, centerY),
                strokeWidth = trackStroke,
                cap = StrokeCap.Round
            )
        }

        // Active animated sine-wave progress line.
        if (activeWidth > 0f) {
            // A shorter wavelength puts noticeably more ripples across the filled part.
            val wavelengthPx = (size.height * 2.4f).coerceAtLeast(12.dp.toPx())
            // Tall crests plus a filled body: the wave has to stay legible even when the
            // bar is only a few dp tall.
            val amplitude = (size.height * 0.30f) * amplitudeMultiplier * positionRamp
            // Thicker while playing, collapsing back to the track weight when paused.
            val halfBand =
                (size.height * 0.15f) + (size.height * 0.02f * amplitudeMultiplier * positionRamp)
            val step = 2.dp.toPx()

            fun waveY(x: Float, phaseOffset: Float): Float = sin(
                (((x / wavelengthPx) * 2f * PI).toFloat() - phase + phaseOffset).toDouble()
            ).toFloat()

            fun topY(x: Float): Float = centerY - halfBand + waveY(x, 0f) * amplitude
            fun bottomY(x: Float): Float = centerY + halfBand + waveY(x, 0.45f) * amplitude

            val band = Path()
            var x = 0f
            while (x <= activeWidth) {
                val y = topY(x)
                if (x == 0f) band.moveTo(x, y) else band.lineTo(x, y)
                x += step
            }
            band.lineTo(activeWidth, topY(activeWidth))

            x = activeWidth
            while (x >= 0f) {
                band.lineTo(x, bottomY(x))
                x -= step
            }
            band.close()

            // Filled wave body with a subtle vertical gradient for depth.
            drawPath(
                path = band,
                brush = Brush.verticalGradient(
                    colors = listOf(activeColor, activeColor.copy(alpha = 0.72f)),
                    startY = centerY - halfBand - amplitude,
                    endY = centerY + halfBand + amplitude
                )
            )

            // Bright crest highlight so the ripple silhouette reads at a glance.
            if (amplitude > 0.01f) {
                val crest = Path()
                x = 0f
                while (x <= activeWidth) {
                    val y = topY(x)
                    if (x == 0f) crest.moveTo(x, y) else crest.lineTo(x, y)
                    x += step
                }
                crest.lineTo(activeWidth, topY(activeWidth))
                drawPath(
                    path = crest,
                    color = Color.White.copy(alpha = 0.35f * amplitudeMultiplier * positionRamp),
                    style = Stroke(
                        width = (size.height * 0.09f).coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                )
            }
        }
    }
}
