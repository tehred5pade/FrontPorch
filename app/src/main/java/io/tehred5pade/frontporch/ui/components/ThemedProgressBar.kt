package io.tehred5pade.frontporch.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.ui.player.AnimatedWavyProgressBar
import io.tehred5pade.frontporch.ui.theme.AppProgressBarTheme
import io.tehred5pade.frontporch.ui.theme.LocalEffectiveProgressBarTheme

/**
 * Progress bar that follows the style chosen in Settings. Used everywhere a video's
 * watched progress is shown (mini player, thumbnails, player scrubbers) so the whole
 * app stays consistent with the selected theme.
 */
@Composable
fun ThemedProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    height: Dp = 6.dp,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.18f),
    enableGyro: Boolean = false
) {
    when (LocalEffectiveProgressBarTheme.current) {
        AppProgressBarTheme.WAVY -> AnimatedWavyProgressBar(
            progress = progress,
            isPlaying = isPlaying,
            modifier = modifier,
            activeColor = activeColor,
            trackColor = trackColor,
            height = height
        )

        AppProgressBarTheme.WATER -> GyroLiquidWaveBar(
            progress = progress,
            modifier = modifier,
            height = height,
            waveColor = activeColor,
            trackColor = trackColor,
            enableGyro = enableGyro
        )

        AppProgressBarTheme.MINIMAL -> MinimalProgressBar(
            progress = progress,
            modifier = modifier,
            height = height,
            activeColor = activeColor,
            trackColor = trackColor
        )
    }
}

@Composable
private fun MinimalProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.18f)
) {
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val radius = size.height / 2f
        val corner = CornerRadius(radius, radius)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner
        )
        val filledWidth = size.width * clamped
        if (filledWidth > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset.Zero,
                size = Size(filledWidth, size.height),
                cornerRadius = corner
            )
        }
    }
}
