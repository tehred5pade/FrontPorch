package io.tehred5pade.frontporch.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** The current proportional scale applied to every dp/sp value in the app. */
val LocalUiScale = compositionLocalOf { 1f }

private const val REFERENCE_SMALLEST_WIDTH_DP = 390
private const val MIN_SCALE = 0.88f
private const val MAX_SCALE = 1.15f

/**
 * Keeps the app's spacing, control sizes and type in the same proportions on phones of
 * different physical sizes.
 *
 * Rather than rewriting every hardcoded `dp` in the app, this provides a scaled
 * [LocalDensity] from the theme root. Every dp/sp conversion below it then scales by the
 * same factor, so the layout the user already likes is preserved exactly — just larger on
 * bigger displays and smaller on compact ones. Insets and `BoxWithConstraints` sizes stay
 * correct because they use the same density for both conversion and application.
 *
 * The smaller screen dimension is used so rotating to a short landscape display does not
 * inflate the UI into the available height.
 */
@Composable
fun AdaptiveDensity(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val baseDensity = LocalDensity.current
    val smallestWidthDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp)
    val scale = (smallestWidthDp.toFloat() / REFERENCE_SMALLEST_WIDTH_DP)
        .coerceIn(MIN_SCALE, MAX_SCALE)

    CompositionLocalProvider(
        LocalUiScale provides scale,
        LocalDensity provides Density(
            density = baseDensity.density * scale,
            fontScale = baseDensity.fontScale * scale
        ),
        content = content
    )
}
