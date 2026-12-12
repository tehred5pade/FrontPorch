package io.tehred5pade.frontporch.ui.music

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

object MusicSpotifyColors {
    val CanvasBlack = Color(0xFF121212)
    val ElevatedCard = Color(0xFF242424)
    val TileFill = Color(0xFF2E2E2E)
    val TileHover = Color(0xFF383838)
    val SpotifyGreen = Color(0xFF1ED760)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB3B3B3)
    val Divider = Color(0xFF333333)
}

@Composable
fun FrontPorchMusicTheme(
    content: @Composable () -> Unit
) {
    val spotifyColorScheme = darkColorScheme(
        background = MusicSpotifyColors.CanvasBlack,
        surface = MusicSpotifyColors.CanvasBlack,
        surfaceVariant = MusicSpotifyColors.ElevatedCard,
        surfaceContainer = MusicSpotifyColors.TileFill,
        primary = MusicSpotifyColors.SpotifyGreen,
        onPrimary = Color.Black,
        onBackground = MusicSpotifyColors.TextPrimary,
        onSurface = MusicSpotifyColors.TextPrimary,
        onSurfaceVariant = MusicSpotifyColors.TextSecondary,
        outline = MusicSpotifyColors.Divider
    )
    MaterialTheme(
        colorScheme = spotifyColorScheme
    ) {
        CompositionLocalProvider(
            LocalContentColor provides spotifyColorScheme.onBackground
        ) {
            content()
        }
    }
}
