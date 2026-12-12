package io.tehred5pade.frontporch.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

data class MusicShelfCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String
)

data class MusicTrackRowItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val isLiked: Boolean = false
)

@Composable
fun FrontPorchMusicTab(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    quickPicks: List<MusicShelfCard>,
    shelves: List<Pair<String, List<MusicShelfCard>>>,
    tracks: List<MusicTrackRowItem>,
    currentlyPlayingVideoId: String?,
    isDesktopOrTv: Boolean,
    bottomPlayerPadding: Dp, // Pass your existing Mini Player height so rows never hide behind it
    onStartAiRadio: () -> Unit,
    onShelfCardClick: (MusicShelfCard) -> Unit,
    onTrackClick: (MusicTrackRowItem) -> Unit,
    onRateTrack: (MusicTrackRowItem, Int) -> Unit // +1 like, -1 dislike for AI Radio
) {
    val filters = listOf("All", "AI Radio", "Liked", "Mixes")
    var selectedFilter by remember { mutableStateOf("All") }
    val gridColumns = if (isDesktopOrTv) 4 else 2

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MusicSpotifyColors.CanvasBlack),
        contentPadding = PaddingValues(
            top = 12.dp,
            bottom = bottomPlayerPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Spotify-style High-Contrast Search Field
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                placeholder = {
                    Text(
                        "Search songs, artists, or mixes",
                        color = Color(0xFF535353),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search Music",
                        tint = Color(0xFF121212)
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedTextColor = Color(0xFF121212),
                    unfocusedTextColor = Color(0xFF121212),
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )
        }

        // 2. Pill Filter Chips
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filters) { filter ->
                    val active = filter == selectedFilter
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (active) MusicSpotifyColors.SpotifyGreen
                                else MusicSpotifyColors.TileFill
                            )
                            .clickable {
                                selectedFilter = filter
                                if (filter == "AI Radio") onStartAiRadio()
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = filter,
                            color = if (active) Color.Black else MusicSpotifyColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. Compact Quick-Pick Grid (2 cols on Mobile, 4 cols on DeX/TV)
        if (searchQuery.isBlank() && quickPicks.isNotEmpty()) {
            val rows = quickPicks.take(8).chunked(gridColumns)
            items(rows) { rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { item ->
                        SpotifyQuickPickTile(
                            item = item,
                            modifier = Modifier.weight(1f),
                            onClick = { onShelfCardClick(item) }
                        )
                    }
                    repeat(gridColumns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 4. Horizontal Carousel Shelves
        if (searchQuery.isBlank()) {
            items(shelves) { (heading, cards) ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = heading,
                        color = MusicSpotifyColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(cards) { card ->
                            SpotifyShelfCard(card = card, onClick = { onShelfCardClick(card) })
                        }
                    }
                }
            }
        }

        // 5. Dense Spotify Track List (Search Results / Queue / Liked Songs)
        if (tracks.isNotEmpty()) {
            item {
                Text(
                    text = if (searchQuery.isBlank()) "Up Next & AI Radio" else "Songs",
                    color = MusicSpotifyColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            items(tracks, key = { it.videoId }) { track ->
                val isPlaying = track.videoId == currentlyPlayingVideoId
                SpotifyTrackRow(
                    track = track,
                    isPlaying = isPlaying,
                    onClick = { onTrackClick(track) },
                    onLike = { onRateTrack(track, +1) },
                    onDislike = { onRateTrack(track, -1) }
                )
            }
        }
    }
}

@Composable
private fun SpotifyQuickPickTile(
    item: MusicShelfCard,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(56.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MusicSpotifyColors.TileFill)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = item.artworkUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp)
        )
        Text(
            text = item.title,
            color = MusicSpotifyColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 15.sp,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
        )
    }
}

@Composable
private fun SpotifyShelfCard(
    card: MusicShelfCard,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(148.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box {
            AsyncImage(
                model = card.artworkUrl,
                contentDescription = card.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(148.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MusicSpotifyColors.ElevatedCard)
            )
            // Floating Spotify-green play badge on bottom-right of cover
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MusicSpotifyColors.SpotifyGreen),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play ${card.title}",
                    tint = Color.Black,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Text(
            text = card.title,
            color = MusicSpotifyColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = card.subtitle,
            color = MusicSpotifyColors.TextSecondary,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 15.sp
        )
    }
}

@Composable
private fun SpotifyTrackRow(
    track: MusicTrackRowItem,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MusicSpotifyColors.ElevatedCard)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isPlaying) MusicSpotifyColors.SpotifyGreen else MusicSpotifyColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                color = MusicSpotifyColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onLike, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Default.ThumbUp,
                contentDescription = "Like",
                tint = if (track.isLiked) MusicSpotifyColors.SpotifyGreen else MusicSpotifyColors.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
        IconButton(onClick = onDislike, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Default.ThumbDown,
                contentDescription = "Dislike",
                tint = MusicSpotifyColors.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
