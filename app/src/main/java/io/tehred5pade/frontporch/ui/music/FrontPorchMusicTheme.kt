package io.tehred5pade.frontporch.ui.music

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

object MusicThemeColors {
    val CanvasBlack = Color(0xFF121212)
    val ElevatedCard = Color(0xFF242424)
    val TileFill = Color(0xFF2E2E2E)
    val TileHover = Color(0xFF383838)
    val MusicRed = Color(0xFFFA243C)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB3B3B3)
    val Divider = Color(0xFF333333)
}

// Deprecated compatibility alias so no external call breaks
typealias MusicSpotifyColors = MusicThemeColors

@Composable
fun FrontPorchMusicTheme(
    content: @Composable () -> Unit
) {
    val musicColorScheme = darkColorScheme(
        background = MusicThemeColors.CanvasBlack,
        surface = MusicThemeColors.CanvasBlack,
        surfaceVariant = MusicThemeColors.ElevatedCard,
        surfaceContainer = MusicThemeColors.TileFill,
        primary = MusicThemeColors.MusicRed,
        onPrimary = Color.White,
        onBackground = MusicThemeColors.TextPrimary,
        onSurface = MusicThemeColors.TextPrimary,
        onSurfaceVariant = MusicThemeColors.TextSecondary,
        outline = MusicThemeColors.Divider
    )
    MaterialTheme(
        colorScheme = musicColorScheme
    ) {
        CompositionLocalProvider(
            LocalContentColor provides musicColorScheme.onBackground
        ) {
            content()
        }
    }
}
