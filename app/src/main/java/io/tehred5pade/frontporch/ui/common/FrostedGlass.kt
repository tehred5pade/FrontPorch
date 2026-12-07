package io.tehred5pade.frontporch.ui.common

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
 * The app's single frosted-glass recipe. Used by the tab bar and by floating controls so
 * their transparency, blur, tint and shadow are guaranteed to match.
 */
@Composable
fun Modifier.frostedGlass(
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    shape: Shape,
    elevation: Dp = 10.dp
): Modifier {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    if (isTv || hazeState == null || glassStyle == null) {
        // On Google TV or when haze is disabled, use solid opaque surface for maximum performance
        return this
            .shadow(elevation = elevation, shape = shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
    }

    val container = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.62f)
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
