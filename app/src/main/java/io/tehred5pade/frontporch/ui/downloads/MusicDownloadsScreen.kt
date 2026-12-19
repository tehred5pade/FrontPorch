package io.tehred5pade.frontporch.ui.downloads

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.platform.LocalConfiguration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.data.download.VideoDownloadManager
import io.tehred5pade.frontporch.data.local.DownloadedVideoDao
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

enum class MusicDownloadSort(val label: String) {
    SONG_NAME("Song Name"),
    ARTIST("Artist"),
    NEWEST("Newest Download"),
    OLDEST("Oldest Download")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicDownloadsScreen(
    reloadTick: Int = 0,
    dao: DownloadedVideoDao,
    downloadManager: VideoDownloadManager,
    okHttpClient: OkHttpClient,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    currentlyPlayingVideoId: String? = null,
    isPlaying: Boolean = false,
    onPlayDownloadedMusic: (List<DownloadedVideoEntity>, Int) -> Unit = { _, _ -> },
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    LaunchedEffect(reloadTick) {
        if (reloadTick > 0) listState.scrollToItem(0)
    }

    val downloads by dao.observeAll().collectAsState(initial = emptyList())
    val activeProgress by downloadManager.activeDownloads.collectAsState()

    val isAudioItem: (DownloadedVideoEntity) -> Boolean = { item ->
        item.localVideoPath.endsWith(".m4a", ignoreCase = true) ||
            item.localVideoPath.contains("m4a", ignoreCase = true) ||
            item.localVideoPath.endsWith(".mp3", ignoreCase = true) ||
            item.localVideoPath.endsWith(".aac", ignoreCase = true)
    }

    val musicDownloads = remember(downloads) {
        downloads.filter { isAudioItem(it) }
    }

    var selectedSort by remember { mutableStateOf(MusicDownloadSort.SONG_NAME) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val sortedMusic = remember(musicDownloads, selectedSort) {
        when (selectedSort) {
            MusicDownloadSort.SONG_NAME -> musicDownloads.sortedBy { it.title.trim().lowercase() }
            MusicDownloadSort.ARTIST -> musicDownloads.sortedBy { it.channelName.trim().lowercase() }
            MusicDownloadSort.NEWEST -> musicDownloads.sortedByDescending { it.downloadedAtMs }
            MusicDownloadSort.OLDEST -> musicDownloads.sortedBy { it.downloadedAtMs }
        }
    }

    val availableById by produceState<Map<String, Boolean>>(emptyMap(), musicDownloads) {
        value = withContext(Dispatchers.IO) {
            musicDownloads.associate { it.videoId to isDownloadedMediaAvailable(it.localVideoPath) }
        }
    }

    val playableMusic = remember(sortedMusic, availableById) {
        sortedMusic.filter { availableById[it.videoId] != false }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = if (isLandscape && !isPlaying) 3 else 1
    val gridState = rememberLazyGridState()

    LaunchedEffect(reloadTick) {
        if (reloadTick > 0) gridState.scrollToItem(0)
    }

    // Multi-select
    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedVideoIds = remember { mutableStateListOf<String>() }

    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedVideoIds.clear()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = startContentPadding + 16.dp,
                end = 16.dp + endContentPadding,
                top = topContentPadding + 16.dp,
                bottom = bottomContentPadding + 88.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (sortedMusic.isEmpty() && activeProgress.isEmpty()) {
                item(span = { GridItemSpan(columns) }, key = "empty_music_downloads") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp)
                    ) {
                        Text(
                            text = "No downloaded music songs yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(sortedMusic, key = { it.videoId }, span = { GridItemSpan(1) }) { item ->
                    val isCurrentlyPlayingTrack = currentlyPlayingVideoId == item.videoId
                    DownloadedMusicRow(
                        item = item,
                        isPlayingThisTrack = isCurrentlyPlayingTrack && isPlaying,
                        isSelected = item.videoId in selectedVideoIds,
                        isSelectionMode = isSelectionMode,
                        onClick = {
                            if (isSelectionMode) {
                                if (item.videoId in selectedVideoIds) {
                                    selectedVideoIds.remove(item.videoId)
                                } else {
                                    selectedVideoIds.add(item.videoId)
                                }
                            } else {
                                val playIdx = playableMusic.indexOfFirst { it.videoId == item.videoId }
                                if (playIdx >= 0) {
                                    onPlayDownloadedMusic(playableMusic, playIdx)
                                } else {
                                    Toast.makeText(context, "Audio file is missing", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onLongClick = {
                            if (!isSelectionMode) {
                                isSelectionMode = true
                                selectedVideoIds.add(item.videoId)
                            }
                        },
                        onDelete = {
                            scope.launch { deleteDownloadedVideos(listOf(item), dao, context) }
                        }
                    )
                }
            }
        }

        // Sort pill pinned top-right
        if (sortedMusic.isNotEmpty() || activeProgress.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        end = 16.dp + endContentPadding,
                        top = topContentPadding
                    )
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(50),
                        elevation = 6.dp
                    )
            ) {
                IconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = "Sort downloads",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    MusicDownloadSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (selectedSort == option) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                selectedSort = option
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }

        // Selection Action Bar
        if (isSelectionMode) {
            val selectionBarShape = RoundedCornerShape(18.dp)
            Surface(
                color = Color.Transparent,
                shape = selectionBarShape,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomContentPadding)
                    .padding(horizontal = 16.dp)
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = selectionBarShape,
                        elevation = 10.dp
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    IconButton(
                        enabled = selectedVideoIds.isNotEmpty(),
                        onClick = {
                            val toDelete = musicDownloads.filter { item -> item.videoId in selectedVideoIds }
                            scope.launch {
                                deleteDownloadedVideos(toDelete, dao, context)
                                selectedVideoIds.clear()
                                isSelectionMode = false
                            }
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(
                                if (selectedVideoIds.isNotEmpty()) scheme.primary else scheme.onSurface.copy(alpha = 0.12f)
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Delete selected music downloads",
                            tint = if (selectedVideoIds.isNotEmpty()) scheme.onPrimary else scheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Sort pill pinned top-right
        if (sortedMusic.isNotEmpty() || activeProgress.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        end = 16.dp + endContentPadding,
                        top = topContentPadding
                    )
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(50),
                        elevation = 6.dp
                    )
            ) {
                IconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = "Sort downloads",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    MusicDownloadSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (selectedSort == option) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                selectedSort = option
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        } else if (sortedMusic.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = bottomContentPadding + 16.dp)
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(50),
                        elevation = 6.dp
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (playableMusic.isNotEmpty()) {
                                onPlayDownloadedMusic(playableMusic.shuffled(), 0)
                            }
                        },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shuffle,
                            contentDescription = "Shuffle",
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(width = 1.dp, height = 22.dp)
                            .background(scheme.onSurface.copy(alpha = 0.12f))
                    )

                    IconButton(
                        onClick = {
                            if (playableMusic.isNotEmpty()) {
                                onPlayDownloadedMusic(playableMusic, 0)
                            }
                        },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Play All",
                            tint = scheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }

        // Sort pill pinned top-right
        if (sortedMusic.isNotEmpty() || activeProgress.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        end = 16.dp + endContentPadding,
                        top = topContentPadding
                    )
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(50),
                        elevation = 6.dp
                    )
            ) {
                IconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = "Sort downloads",
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    MusicDownloadSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (selectedSort == option) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                selectedSort = option
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadedMusicRow(
    item: DownloadedVideoEntity,
    isPlayingThisTrack: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val thumbFile = item.localThumbnailPath?.let { File(it) }
    val bitmap = remember(item.localThumbnailPath) {
        thumbFile?.takeIf { it.exists() }?.let {
            BitmapFactory.decodeFile(it.absolutePath)
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (isPlayingThisTrack) scheme.primaryContainer.copy(alpha = 0.6f) else scheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(10.dp)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(scheme.primary.copy(alpha = 0.15f))
                ) {
                    Icon(
                        imageVector = Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isPlayingThisTrack) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPlayingThisTrack) scheme.primary else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.channelName,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete download",
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}


