package io.tehred5pade.frontporch.ui.common

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import io.tehred5pade.frontporch.util.isTvDevice

/**
 * The app's single frosted-glass recipe. Used by the tab bar and floating controls.
 *
 * - Android 12+ (API 31+) on phone/tablet: Full hardware-accelerated Haze GPU glass blur.
 * - Android 11 and older (API <= 30), Android TV, or Low-RAM devices: Clean solid surface fallback
 *   to ensure smooth performance and zero rendering issues.
 */
@Composable
fun Modifier.frostedGlass(
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    shape: Shape,
    elevation: Dp = 10.dp,
    // Overrides the glass tint (and the opaque fallback) for callers whose
    // palette differs from the ambient color scheme, e.g. Music's light
    // palettes inside its dark theme wrapper.
    containerColor: Color? = null
): Modifier {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val isLowRam = remember(context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.isLowRamDevice == true
    }
    val supportsGpuBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isTv && !isLowRam

    if (!supportsGpuBlur || hazeState == null || glassStyle == null) {
        // On Android 11 & older, Android TV, or Low-RAM hardware, use clean opaque surface
        return this
            .shadow(elevation = elevation, shape = shape)
            .clip(shape)
            .background(containerColor ?: MaterialTheme.colorScheme.surface)
    }

    val container = (containerColor ?: MaterialTheme.colorScheme.surfaceContainer).copy(alpha = 0.62f)
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.45f),
            spotColor = Color.Black.copy(alpha = 0.45f)
        )
        .clip(shape)
        .hazeEffect(state = hazeState, style = glassStyle)
        .background(container)
}

/**
 * Adaptive GPU blur / scrim modifier:
 *
 * - Android 12+ (API 31+) on standard hardware: Hardware GPU blur + subtle background tint.
 * - Android 11 & older (API <= 30), Android TV, or Low-RAM devices: Clean dark scrim overlay
 *   for text legibility and smooth 60/120fps UI rendering.
 */
@Composable
fun Modifier.adaptiveBlurOrScrim(
    blurRadius: Dp = 20.dp,
    fallbackScrim: Color = Color.Black.copy(alpha = 0.82f)
): Modifier {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val isLowRam = remember(context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.isLowRamDevice == true
    }

    return if (!isTv && !isLowRam && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this
            .background(fallbackScrim.copy(alpha = 0.5f))
            .blur(blurRadius)
    } else {
        this.background(fallbackScrim)
    }
}
