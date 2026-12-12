package io.tehred5pade.frontporch.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private class LiquidWaveMotion(
    val tilt: State<Float>,
    val slosh: State<Float>,
    val frontPhase: State<Float>,
    val backPhase: State<Float>
)

/**
 * Shared gravity/gyro + wave animation state for the liquid progress widgets. Only the
 * widgets that opt in register sensors so list thumbnails don't create one listener each.
 */
@Composable
private fun rememberLiquidWaveMotion(enableSensors: Boolean): LiquidWaveMotion {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current

    // Target tilt slope from gravity (-1f = tilted left, +1f = tilted right)
    var rawTiltX by remember { mutableFloatStateOf(0f) }
    // Extra wave turbulence injected by gyroscope rotation spikes
    val sloshImpulse = remember { mutableFloatStateOf(0f) }

    // Smoothly damp the tilt angle so sensor jitter doesn't flicker the waterline
    val smoothedTilt = animateFloatAsState(
        targetValue = rawTiltX,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 180f),
        label = "gravity_tilt"
    )

    // Decay slosh turbulence smoothly back to calm resting ripples (only active when sloshing)
    val hasSlosh = sloshImpulse.floatValue > 0.001f
    LaunchedEffect(enableSensors, hasSlosh) {
        if (!enableSensors || !hasSlosh) return@LaunchedEffect
        while (sloshImpulse.floatValue > 0.001f) {
            delay(16L) // ~60fps decay tick
            sloshImpulse.floatValue = (sloshImpulse.floatValue * 0.93f).coerceAtLeast(0f)
        }
    }

    // Register Gravity + Gyroscope sensors safely with Compose lifecycle
    if (enableSensors && !isPreview) {
        DisposableEffect(context) {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    when (event.sensor.type) {
                        Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                            // Normalize lateral gravity (-9.81..+9.81 m/s^2) to -1..+1 slope
                            val normalizedX = (event.values[0] / SensorManager.GRAVITY_EARTH)
                                .coerceIn(-0.85f, 0.85f)
                            rawTiltX = normalizedX
                        }

                        Sensor.TYPE_GYROSCOPE -> {
                            // Angular velocity (rad/s) around Z (screen roll) and Y (twist)
                            val spinSpeed = abs(event.values[2]) + (abs(event.values[1]) * 0.5f)
                            if (spinSpeed > 0.35f) {
                                sloshImpulse.floatValue = (
                                    sloshImpulse.floatValue + spinSpeed * 0.22f
                                    ).coerceIn(0f, 1.8f)
                            }
                        }
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }

            gravitySensor?.let {
                sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
            }
            gyroSensor?.let {
                sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
            }

            onDispose {
                sensorManager.unregisterListener(listener)
            }
        }
    }

    // Continuous horizontal wave travel
    val infiniteTransition = rememberInfiniteTransition(label = "liquid_wave")
    val frontPhase = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "front_phase"
    )
    val backPhase = infiniteTransition.animateFloat(
        initialValue = (2f * PI).toFloat(),
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "back_phase"
    )

    return LiquidWaveMotion(
        tilt = smoothedTilt,
        slosh = sloshImpulse,
        frontPhase = frontPhase,
        backPhase = backPhase
    )
}

@Composable
fun GyroLiquidWaveProgress(
    progress: Float, // 0.0f to 1.0f
    modifier: Modifier = Modifier,
    size: Dp = 110.dp,
    waveColor: Color = MaterialTheme.colorScheme.primary,
    borderColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
    showPercentage: Boolean = true
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val motion = rememberLiquidWaveMotion(enableSensors = true)

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(2.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = this.size.width
            val height = this.size.height
            val smoothedTilt = motion.tilt.value
            val sloshImpulse = motion.slosh.value

            val baseWaterY = height * (1f - clampedProgress)
            val edgeDamping = sin(clampedProgress * PI).toFloat()

            // Base ripple height + extra height from gyroscope shake/slosh
            val baseAmplitude = height * 0.045f
            val dynamicAmplitude = (baseAmplitude + (height * 0.065f * sloshImpulse)) * edgeDamping
            val angularFrequency = (2f * PI / width).toFloat()

            // Maximum vertical offset from left edge to right edge when tilted
            val maxTiltOffset = (height * 0.38f) * edgeDamping

            fun buildSloshingWavePath(phase: Float, frequencyMultiplier: Float): Path {
                return Path().apply {
                    moveTo(0f, height)

                    var x = 0f
                    while (x <= width) {
                        // Normalized horizontal position from -0.5 (left) to +0.5 (right)
                        val centeredX = (x / width) - 0.5f
                        val tiltYOffset = centeredX * smoothedTilt * maxTiltOffset * 2f

                        val waveY = baseWaterY +
                            tiltYOffset +
                            dynamicAmplitude * sin(x * angularFrequency * frequencyMultiplier + phase)

                        if (x == 0f) lineTo(0f, waveY) else lineTo(x, waveY)
                        x += 4f
                    }

                    val rightWaveY = baseWaterY +
                        (0.5f * smoothedTilt * maxTiltOffset * 2f) +
                        dynamicAmplitude * sin(width * angularFrequency * frequencyMultiplier + phase)
                    lineTo(width, rightWaveY)
                    lineTo(width, height)
                    close()
                }
            }

            // Back translucent layer
            drawPath(
                path = buildSloshingWavePath(
                    phase = motion.backPhase.value,
                    frequencyMultiplier = 1.25f
                ),
                color = waveColor.copy(alpha = 0.38f)
            )

            // Front primary wave layer
            drawPath(
                path = buildSloshingWavePath(
                    phase = motion.frontPhase.value,
                    frequencyMultiplier = 1.0f
                ),
                color = waveColor.copy(alpha = 0.85f)
            )
        }

        if (showPercentage) {
            Text(
                text = "${(clampedProgress * 100).toInt()}%",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (clampedProgress > 0.52f) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

/**
 * Horizontal version of the gyro water wave, used wherever a compact progress bar is
 * needed. The filled portion ripples and tilts with the device when [enableGyro] is on.
 */
@Composable
fun GyroLiquidWaveBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    waveColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.18f),
    enableGyro: Boolean = false
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val motion = rememberLiquidWaveMotion(enableSensors = enableGyro)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(percent = 50))
    ) {
        val width = size.width
        val barHeight = size.height
        if (width <= 0f || barHeight <= 0f) return@Canvas

        drawRect(color = trackColor)

        val fillWidth = width * clampedProgress
        if (fillWidth <= 0f) return@Canvas

        val tilt = motion.tilt.value
        val slosh = motion.slosh.value
        // Keep motion visible even near start/end so the wave remains pronounced.
        val edgeDamping = (0.45f + 0.55f * sin(clampedProgress * PI).toFloat()).coerceIn(0f, 1f)
        val dynamicAmplitude =
            (barHeight * 0.30f + barHeight * 0.40f * slosh) * edgeDamping
        val maxTiltOffset = barHeight * 0.60f * edgeDamping
        // Base wave geometry on the filled portion so the right edge lands at the current timestamp.
        val waveSpan = fillWidth.coerceAtLeast(1f)
        val angularFrequency = (2f * PI / waveSpan).toFloat()
        val baseWaterY = barHeight * 0.38f

        fun buildWavePath(phase: Float, frequencyMultiplier: Float): Path {
            return Path().apply {
                moveTo(0f, barHeight)

                var x = 0f
                while (x <= fillWidth) {
                    val centeredX = (x / waveSpan) - 0.5f
                    val tiltYOffset = centeredX * tilt * maxTiltOffset * 2f
                    val waveY = baseWaterY +
                        tiltYOffset +
                        dynamicAmplitude * sin(x * angularFrequency * frequencyMultiplier + phase)
                    lineTo(x, waveY.coerceIn(0f, barHeight))
                    x += 3f
                }

                val endCenteredX = 0.5f
                val endTiltYOffset = endCenteredX * tilt * maxTiltOffset * 2f
                val endWaveY = baseWaterY +
                    endTiltYOffset +
                    dynamicAmplitude *
                    sin(fillWidth * angularFrequency * frequencyMultiplier + phase)
                lineTo(fillWidth, endWaveY.coerceIn(0f, barHeight))
                lineTo(fillWidth, barHeight)
                close()
            }
        }

        // Back translucent layer
        drawPath(
            path = buildWavePath(
                phase = motion.backPhase.value,
                frequencyMultiplier = 1.25f
            ),
            color = waveColor.copy(alpha = 0.38f)
        )

        // Front primary wave layer
        drawPath(
            path = buildWavePath(
                phase = motion.frontPhase.value,
                frequencyMultiplier = 1.0f
            ),
            color = waveColor.copy(alpha = 0.85f)
        )
    }
}
