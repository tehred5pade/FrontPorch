package io.tehred5pade.frontporch.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Returns true if the current device is an Android TV / Google TV device.
 */
fun Context.isTvDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    return runCatching {
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    }.getOrDefault(false)
}

fun getTvHardwareCapabilities(context: Context): Pair<Int, Boolean> {
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    val mode = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
    val maxDisplayHeight = mode?.physicalHeight?.coerceIn(1080, 2160) ?: 1080

    val hasHardwareAv1 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            !info.isEncoder &&
                info.isHardwareAccelerated &&
                info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }
        }
    } else {
        false
    }

    return maxDisplayHeight to hasHardwareAv1
}

/**
 * Adds a visible TV focus ring (high-contrast border + scale up) when focused via D-pad on Android TV / Google TV.
 * On Google TV, the scale change is instant (no animation) for smoother performance.
 * Must be used inside a @Composable function.
 */
@Composable
fun Modifier.tvFocusHighlight(
    shape: Shape = RoundedCornerShape(12.dp),
    focusBorderWidth: Dp = 3.dp,
    focusedScale: Float = 1.05f,
    focusColor: Color = Color.White
): Modifier {
    var isFocused by remember { mutableStateOf(false) }
    val scale = if (isFocused) focusedScale else 1.0f

    return this
        .onFocusChanged { isFocused = it.isFocused }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (isFocused) {
                Modifier.border(focusBorderWidth, focusColor, shape)
            } else {
                Modifier
            }
        )
}
