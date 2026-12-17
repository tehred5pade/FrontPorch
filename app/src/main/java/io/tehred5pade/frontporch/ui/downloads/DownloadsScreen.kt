package io.tehred5pade.frontporch.ui.downloads

import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.util.tvFocusHighlight

import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.LayoutInflater
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.app.Activity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.R
import io.tehred5pade.frontporch.data.download.VideoDownloadManager
import io.tehred5pade.frontporch.data.local.DownloadedVideoDao
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.playlist.PlaylistEntry
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockRepository
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSegment
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSkipBehavior
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.ui.common.InlineMenu
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.components.ResumeProgressBar
import io.tehred5pade.frontporch.ui.components.ThemedProgressBar
import io.tehred5pade.frontporch.ui.feed.DurationBadge
import io.tehred5pade.frontporch.ui.feed.WatchProgressBar
import io.tehred5pade.frontporch.ui.player.KeepScreenOnEffect
import io.tehred5pade.frontporch.ui.player.PlayerGestureOverlay
import io.tehred5pade.frontporch.ui.player.VideoPlayerControlsOverlay
import io.tehred5pade.frontporch.ui.playlist.PlaylistDialog
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import io.tehred5pade.frontporch.util.resolveDownloadedMediaUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed

/** Deletes the Room record together with the local video and thumbnail files. */
suspend fun deleteDownloadedVideos(
    videos: List<DownloadedVideoEntity>,
    dao: DownloadedVideoDao,
    context: android.content.Context
) {
    withContext(Dispatchers.IO) {
        videos.forEach { item ->
            runCatching {
                val videoPath = item.localVideoPath
                if (videoPath.isNotBlank()) {
                    val uri = Uri.parse(videoPath)
                    if (uri.scheme == "content") {
                        runCatching { context.contentResolver.delete(uri, null, null) }
                        runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() }
                    } else {
                        fileSystemPath(videoPath)?.let { File(it).delete() }
                    }
                }

                val thumbPath = item.localThumbnailPath
                if (!thumbPath.isNullOrBlank()) {
                    val thumbUri = Uri.parse(thumbPath)
                    if (thumbUri.scheme == "content") {
                        runCatching { context.contentResolver.delete(thumbUri, null, null) }
                        runCatching { DocumentFile.fromSingleUri(context, thumbUri)?.delete() }
                    } else {
                        fileSystemPath(thumbPath)?.let { File(it).delete() }
                    }
                }
            }
            dao.deleteById(item.videoId)
        }
    }
}

/** Only file-backed paths can be deleted directly; SAF content:// URIs are system-managed. */
private fun fileSystemPath(rawPath: String): String? {
    if (rawPath.isBlank()) return null
    return when {
        rawPath.startsWith("file://") -> Uri.parse(rawPath).path
        rawPath.startsWith("/") -> rawPath
        else -> null
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(
    // Bumped when the Downloads tab is tapped again: return to the top.
    reloadTick: Int = 0,
    dao: DownloadedVideoDao,
    downloadManager: VideoDownloadManager,
    watchProgressRepository: WatchProgressRepository,
    okHttpClient: OkHttpClient,
    sortNewestFirst: Boolean,
    // Shared with the tab bar so the floating Play button can use the same frosted glass.
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    preferredAudioLanguage: String = "en",
    playerGesturesEnabled: Boolean = true,
    playlistStore: PlaylistStore? = null,
    onPlayPlaylistEntry: (PlaylistEntry) -> Unit = {},
    onOfflinePlayingChanged: (Boolean) -> Unit = {},
    onPlayVideo: (DownloadedVideoEntity) -> Unit = {},
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(reloadTick) {
        if (reloadTick == 0) return@LaunchedEffect
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

    val downloads by dao.observeAll().collectAsState(initial = emptyList())
    val activeProgress by downloadManager.activeDownloads.collectAsState()
    val progressById by watchProgressRepository.progressFlow.collectAsState(initial = emptyMap())

    var internalSortNewestFirst by remember { mutableStateOf(sortNewestFirst) }
    val sortedDownloads = remember(downloads, internalSortNewestFirst) {
        if (internalSortNewestFirst) {
            downloads.sortedByDescending { it.downloadedAtMs }
        } else {
            downloads.sortedBy { it.downloadedAtMs }
        }
    }

    // A download row can outlive its media file: Android Auto Backup restores the database
    // after a reinstall but skips the large videos in the external files directory. Check the
    // files off the main thread and prune unusable rows so they stop appearing as playable
    // (and stop opening a black player).
    val availableById by produceState<Map<String, Boolean>>(emptyMap(), downloads) {
        value = withContext(Dispatchers.IO) {
            downloads.associate { it.videoId to isDownloadedMediaAvailable(it.localVideoPath) }
        }
    }
    LaunchedEffect(downloads, availableById) {
        if (availableById.isEmpty()) return@LaunchedEffect
        val missing = downloads.filter { availableById[it.videoId] == false }
        if (missing.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) { missing.forEach { dao.deleteById(it.videoId) } }
        val label = if (missing.size == 1) "download" else "downloads"
        Toast.makeText(
            context,
            "Removed ${missing.size} unavailable $label — the video file is missing",
            Toast.LENGTH_LONG
        ).show()
    }
    var selectedCategory by rememberSaveable { mutableStateOf("VIDEOS") }
    val isAudioItem: (DownloadedVideoEntity) -> Boolean = { item ->
        item.localVideoPath.endsWith(".m4a", ignoreCase = true) ||
            item.localVideoPath.contains("m4a", ignoreCase = true) ||
            item.localVideoPath.endsWith(".mp3", ignoreCase = true) ||
            item.localVideoPath.endsWith(".aac", ignoreCase = true)
    }

    val filteredDownloads = remember(sortedDownloads, selectedCategory) {
        if (selectedCategory == "MUSIC") {
            sortedDownloads.filter { isAudioItem(it) }
        } else {
            sortedDownloads.filter { !isAudioItem(it) }
        }
    }
    val playableDownloads = remember(filteredDownloads, availableById) {
        filteredDownloads.filter { availableById[it.videoId] != false }
    }

    // Multi-select & long-press menu state
    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedVideoIds = remember { mutableStateListOf<String>() }
    var menuExpandedForId by remember { mutableStateOf<String?>(null) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var playlistDialogEntry by remember { mutableStateOf<PlaylistEntry?>(null) }
    var selectedErrorText by remember { mutableStateOf<String?>(null) }

    // Snapshot of the ordered list + starting index so DB updates at 90% don't interrupt playback
    var activePlaylist by remember { mutableStateOf<List<DownloadedVideoEntity>>(emptyList()) }
    var activePlaylistStartIndex by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(isSelectionMode) {
        onBackOverlayChanged("downloads-selection", isSelectionMode)
        onDispose { onBackOverlayChanged("downloads-selection", false) }
    }
    DisposableEffect(menuExpandedForId != null) {
        onBackOverlayChanged("downloads-item-menu", menuExpandedForId != null)
        onDispose { onBackOverlayChanged("downloads-item-menu", false) }
    }
    val isPlaylistDialogOpen = showPlaylistDialog || playlistDialogEntry != null
    DisposableEffect(isPlaylistDialogOpen) {
        onBackOverlayChanged("playlist-dialog", isPlaylistDialogOpen)
        onDispose { onBackOverlayChanged("playlist-dialog", false) }
    }

    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedVideoIds.clear()
    }

    LaunchedEffect(sortedDownloads.size) {
        if (sortedDownloads.isEmpty()) {
            isSelectionMode = false
            selectedVideoIds.clear()
        }
    }

    if (playlistStore != null && isPlaylistDialogOpen) {
        PlaylistDialog(
            store = playlistStore,
            okHttpClient = okHttpClient,
            entry = playlistDialogEntry,
            hazeState = hazeState,
            glassStyle = glassStyle,
            onPlayEntry = onPlayPlaylistEntry,
            onDismiss = {
                showPlaylistDialog = false
                playlistDialogEntry = null
            }
        )
    }

    val startIdx = activePlaylistStartIndex
    if (startIdx != null && activePlaylist.isNotEmpty()) {
        OfflineVideoPlayer(
            playlist = activePlaylist,
            startIndex = startIdx,
            watchProgressRepository = watchProgressRepository,
            playerGesturesEnabled = playerGesturesEnabled,
            sponsorBlockRepo = remember { SponsorBlockRepository(okHttpClient) },
            onMarkVideoWatched = { watchedVideoId ->
                scope.launch {
                    dao.setWatched(watchedVideoId, true)
                }
            },
            onPlayingStateChanged = onOfflinePlayingChanged,
            onClose = {
                activePlaylistStartIndex = null
                activePlaylist = emptyList()
                onOfflinePlayingChanged(false)
            }
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val headerContent: @Composable () -> Unit = {
            if (isSelectionMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    IconButton(
                        onClick = {
                            isSelectionMode = false
                            selectedVideoIds.clear()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cancel selection",
                            tint = scheme.onBackground
                        )
                    }
                    Text(
                        text = "${selectedVideoIds.size} selected",
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (selectedVideoIds.size == filteredDownloads.size) {
                                selectedVideoIds.clear()
                            } else {
                                selectedVideoIds.clear()
                                selectedVideoIds.addAll(filteredDownloads.map { it.videoId })
                            }
                        }
                    ) {
                        Text(
                            text = if (selectedVideoIds.size == filteredDownloads.size) {
                                "Deselect All"
                            } else {
                                "Select All"
                            },
                            color = scheme.primary
                        )
                    }
                }
            }
        }

        val emptyContent: @Composable () -> Unit = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 48.dp)
            ) {
                Text(
                    text = if (selectedCategory == "MUSIC") "No downloaded music songs yet." else "No downloaded videos yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
            }
        }

        val activeDownloadsContent: @Composable (Any) -> Unit = { activeAny ->
            val active = activeAny as? io.tehred5pade.frontporch.data.download.ActiveDownloadItem
            if (active != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = active.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${active.channelName} • ${active.qualityLabel} • ${active.statusText}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (active.isFailed) MaterialTheme.colorScheme.error else scheme.onSurfaceVariant,
                            modifier = Modifier.let {
                                if (active.isFailed) {
                                    it.clickable { selectedErrorText = active.statusText }
                                } else it
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LinearProgressIndicator(
                                progress = { active.progress },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            if (active.isFailed) {
                                TextButton(
                                    onClick = { downloadManager.retryDownload(active.videoId) },
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(text = "Retry")
                                }
                            }
                            IconButton(
                                onClick = { downloadManager.cancelDownload(active.videoId) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = if (active.isFailed) {
                                        "Remove failed download"
                                    } else {
                                        "Cancel download"
                                    },
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLandscape) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(
                    start = startContentPadding + 16.dp,
                    end = 96.dp + endContentPadding,
                    top = topContentPadding.coerceAtLeast(60.dp) + 52.dp,
                    bottom = 16.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(span = { GridItemSpan(3) }, key = "downloads_header") {
                    headerContent()
                }

                if (filteredDownloads.isEmpty() && activeProgress.isEmpty()) {
                    item(span = { GridItemSpan(3) }, key = "empty_downloads") {
                        emptyContent()
                    }
                } else {
                    gridItems(activeProgress.values.toList(), key = { "active_${it.videoId}" }, span = { GridItemSpan(3) }) { active ->
                        activeDownloadsContent(active)
                    }

                    gridItemsIndexed(
                        items = filteredDownloads,
                        key = { _, item -> item.videoId }
                    ) { index, item ->
                        DownloadedVideoRow(
                            item = item,
                            watchedFraction = progressById[item.videoId] ?: 0f,
                            isSelectionMode = isSelectionMode,
                            isSelected = item.videoId in selectedVideoIds,
                            isMenuExpanded = menuExpandedForId == item.videoId,
                            isLandscape = isLandscape,
                            hazeState = hazeState,
                            glassStyle = glassStyle,
                            onClick = {
                                if (isSelectionMode) {
                                    if (item.videoId in selectedVideoIds) {
                                        selectedVideoIds.remove(item.videoId)
                                    } else {
                                        selectedVideoIds.add(item.videoId)
                                    }
                                } else {
                                    val playIndex = playableDownloads.indexOfFirst { it.videoId == item.videoId }
                                    if (playIndex >= 0) {
                                        activePlaylist = playableDownloads
                                        activePlaylistStartIndex = playIndex
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "This download's video file is missing",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onLongClick = {
                                if (!isSelectionMode) menuExpandedForId = item.videoId
                            },
                            onSelect = {
                                menuExpandedForId = null
                                isSelectionMode = true
                                if (item.videoId !in selectedVideoIds) {
                                    selectedVideoIds.add(item.videoId)
                                }
                            },
                            onDelete = {
                                menuExpandedForId = null
                                scope.launch { deleteDownloadedVideos(listOf(item), dao, context) }
                            },
                            onAddToPlaylist = {
                                menuExpandedForId = null
                                playlistDialogEntry = PlaylistEntry(
                                    videoId = item.videoId,
                                    title = item.title,
                                    channelName = item.channelName,
                                    localVideoPath = item.localVideoPath,
                                    localThumbnailPath = item.localThumbnailPath
                                )
                            },
                            onDismissMenu = { menuExpandedForId = null }
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = startContentPadding + 16.dp,
                    end = 16.dp + endContentPadding,
                    top = topContentPadding + 52.dp,
                    bottom = bottomContentPadding + 76.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "downloads_header") {
                    headerContent()
                }

                if (filteredDownloads.isEmpty() && activeProgress.isEmpty()) {
                    item(key = "empty_downloads") {
                        emptyContent()
                    }
                } else {
                    items(activeProgress.values.toList(), key = { "active_${it.videoId}" }) { active ->
                        activeDownloadsContent(active)
                    }

                    itemsIndexed(
                        items = filteredDownloads,
                        key = { _, item -> item.videoId }
                    ) { index, item ->
                        DownloadedVideoRow(
                            item = item,
                            watchedFraction = progressById[item.videoId] ?: 0f,
                            isSelectionMode = isSelectionMode,
                            isSelected = item.videoId in selectedVideoIds,
                            isMenuExpanded = menuExpandedForId == item.videoId,
                            isLandscape = isLandscape,
                            hazeState = hazeState,
                            glassStyle = glassStyle,
                            onClick = {
                                if (isSelectionMode) {
                                    if (item.videoId in selectedVideoIds) {
                                        selectedVideoIds.remove(item.videoId)
                                    } else {
                                        selectedVideoIds.add(item.videoId)
                                    }
                                } else {
                                    val playIndex = playableDownloads.indexOfFirst { it.videoId == item.videoId }
                                    if (playIndex >= 0) {
                                        activePlaylist = playableDownloads
                                        activePlaylistStartIndex = playIndex
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "This download's video file is missing",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onLongClick = {
                                if (!isSelectionMode) menuExpandedForId = item.videoId
                            },
                            onSelect = {
                                menuExpandedForId = null
                                isSelectionMode = true
                                if (item.videoId !in selectedVideoIds) {
                                    selectedVideoIds.add(item.videoId)
                                }
                            },
                            onDelete = {
                                menuExpandedForId = null
                                scope.launch { deleteDownloadedVideos(listOf(item), dao, context) }
                            },
                            onAddToPlaylist = {
                                menuExpandedForId = null
                                playlistDialogEntry = PlaylistEntry(
                                    videoId = item.videoId,
                                    title = item.title,
                                    channelName = item.channelName,
                                    localVideoPath = item.localVideoPath,
                                    localThumbnailPath = item.localThumbnailPath
                                )
                            },
                            onDismissMenu = { menuExpandedForId = null }
                        )
                    }
                }
            }
        }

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
                            val toDelete = sortedDownloads.filter { item -> item.videoId in selectedVideoIds }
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
                                if (selectedVideoIds.isNotEmpty()) {
                                    scheme.primary
                                } else {
                                    scheme.onSurface.copy(alpha = 0.12f)
                                }
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Delete selected videos",
                            tint = if (selectedVideoIds.isNotEmpty()) {
                                scheme.onPrimary
                            } else {
                                scheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        } else if (sortedDownloads.isNotEmpty() || playlistStore != null) {
            // Category pills (Videos vs Music) centered at top
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topContentPadding)
                    .frostedGlass(
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        shape = RoundedCornerShape(50),
                        elevation = 6.dp
                    )
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { selectedCategory = "VIDEOS" },
                    shape = RoundedCornerShape(50),
                    color = if (selectedCategory == "VIDEOS") scheme.primaryContainer else Color.Transparent,
                    modifier = Modifier.height(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                        Text(
                            text = "Videos",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (selectedCategory == "VIDEOS") scheme.onPrimaryContainer else scheme.onSurface
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Surface(
                    onClick = { selectedCategory = "MUSIC" },
                    shape = RoundedCornerShape(50),
                    color = if (selectedCategory == "MUSIC") scheme.primaryContainer else Color.Transparent,
                    modifier = Modifier.height(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                        Text(
                            text = "Music",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (selectedCategory == "MUSIC") scheme.onPrimaryContainer else scheme.onSurface
                        )
                    }
                }
            }

            // Sort pill pinned top-right
            if (sortedDownloads.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(
                            end = if (isLandscape) 96.dp + endContentPadding else 16.dp + endContentPadding,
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
                        onClick = { internalSortNewestFirst = !internalSortNewestFirst },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = if (internalSortNewestFirst) "Sorted Newest First" else "Sorted Oldest First",
                            tint = scheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Playlist button + Play All button combined into a pill at bottom-right
            if (playlistStore != null || sortedDownloads.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = if (isLandscape) 96.dp + endContentPadding else 16.dp + endContentPadding,
                            bottom = if (isLandscape) 16.dp else bottomContentPadding
                        )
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
                        if (playlistStore != null) {
                            IconButton(
                                onClick = { showPlaylistDialog = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                    contentDescription = "Playlists",
                                    tint = scheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        if (playlistStore != null && sortedDownloads.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(width = 1.dp, height = 24.dp)
                                    .background(scheme.onSurface.copy(alpha = 0.12f))
                            )
                        }

                        if (sortedDownloads.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    if (playableDownloads.isNotEmpty()) {
                                        activePlaylist = playableDownloads
                                        activePlaylistStartIndex = 0
                                    }
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Play All",
                                    tint = scheme.onSurface,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectedErrorText != null) {
        AlertDialog(
            onDismissRequest = { selectedErrorText = null },
            title = { Text("Download Error Details") },
            text = {
                SelectionContainer {
                    Text(
                        text = selectedErrorText ?: "",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedErrorText = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadedVideoRow(
    item: DownloadedVideoEntity,
    watchedFraction: Float,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    isMenuExpanded: Boolean,
    isLandscape: Boolean = false,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDismissMenu: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val thumbBitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        key1 = item.localThumbnailPath
    ) {
        value = withContext(Dispatchers.IO) {
            val path = item.localThumbnailPath ?: return@withContext null
            val file = File(path)
            if (!file.exists()) return@withContext null
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }
    }

    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            color = if (isSelected) {
                scheme.primary.copy(alpha = 0.18f)
            } else {
                scheme.surfaceVariant.copy(alpha = 0.55f)
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isSelected) {
                        Modifier.border(
                            width = 1.dp,
                            color = scheme.primary,
                            shape = RoundedCornerShape(12.dp)
                        )
                    } else {
                        Modifier
                    }
                )
                .clip(RoundedCornerShape(12.dp))
                .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp)) else Modifier)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        ) {
            Row(
                verticalAlignment = if (isLandscape) {
                    Alignment.Top
                } else {
                    Alignment.CenterVertically
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                if (isSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Outlined.RadioButtonUnchecked
                        },
                        contentDescription = if (isSelected) "Selected" else "Not selected",
                        tint = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(24.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .width(136.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black)
                ) {
                    thumbBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    DurationBadge(
                        durationSeconds = item.durationSeconds,
                        isShort = item.isShort,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                    WatchProgressBar(
                        fraction = watchedFraction,
                        modifier = Modifier.align(Alignment.BottomStart)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        minLines = if (isLandscape) 2 else 1,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = item.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isLandscape) {
                        // Always reserve the resume slot so cells with and without a
                        // resume point keep the same height and the thumbnails stay
                        // aligned across the grid row.
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .fillMaxWidth()
                                .height(6.dp)
                        ) {
                            if (!item.isShort) {
                                ResumeProgressBar(
                                    fraction = watchedFraction,
                                    durationMs = item.durationSeconds.toLong() * 1000L,
                                    showLabel = false,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else if (!item.isShort) {
                        ResumeProgressBar(
                            fraction = watchedFraction,
                            durationMs = item.durationSeconds.toLong() * 1000L,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .zIndex(2f)
        ) {
            InlineMenu(
                expanded = isMenuExpanded,
                onDismiss = onDismissMenu
            ) {
                DropdownMenuItem(
                    text = { Text("Select") },
                    onClick = onSelect
                )
                DropdownMenuItem(
                    text = { Text("Add to playlist") },
                    onClick = onAddToPlaylist
                )
                DropdownMenuItem(
                    text = { Text("Delete") },
                    onClick = onDelete
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun OfflineVideoPlayer(
    playlist: List<DownloadedVideoEntity>,
    startIndex: Int,
    watchProgressRepository: WatchProgressRepository,
    sponsorBlockRepo: SponsorBlockRepository,
    onMarkVideoWatched: (videoId: String) -> Unit,
    onPlayingStateChanged: (Boolean) -> Unit,
    onClose: () -> Unit,
    playerGesturesEnabled: Boolean = true
) {
    val context = LocalContext.current

    var currentIndex by remember(playlist, startIndex) {
        mutableIntStateOf(startIndex.coerceIn(0, playlist.lastIndex.coerceAtLeast(0)))
    }
    val currentVideo = playlist.getOrNull(currentIndex) ?: return
    val markedWatchedIds = remember(playlist) { mutableStateListOf<String>() }

    var showControls by remember { mutableStateOf(true) }
    var controlsResetToken by remember { mutableIntStateOf(0) }
    // Horizontal swipe-to-seek comes from PlayerGestureOverlay.
    var isGestureScrubbing by remember { mutableStateOf(false) }
    var playbackError by remember(currentVideo.videoId) { mutableStateOf<String?>(null) }
    val latestVideo by rememberUpdatedState(currentVideo)

    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val previousBackground = window?.decorView?.background
        window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))

        onDispose {
            if (previousBackground != null) {
                window.setBackgroundDrawable(previousBackground)
            }
        }
    }

    BackHandler {
        onClose()
    }

    DisposableEffect(currentIndex, playlist) {
        onPlayingStateChanged(true)
        PlaybackSessionHolder.onSkipNext = {
            if (currentIndex < playlist.lastIndex) {
                currentIndex++
            }
        }
        PlaybackSessionHolder.onSkipPrevious = {
            if (currentIndex > 0) {
                currentIndex--
            }
        }
        onDispose {
            onPlayingStateChanged(false)
            PlaybackSessionHolder.onSkipNext = null
            PlaybackSessionHolder.onSkipPrevious = null
        }
    }

    val loadControl = remember {
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
            .build()
    }

    val exoPlayer = remember(currentVideo.videoId) {
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build()
            .apply {
                // Local files only, so a local wake lock is enough to keep the decoder alive
                // when the screen turns off.
                setWakeMode(C.WAKE_MODE_LOCAL)
                playWhenReady = true
                // Downloaded videos play once; reaching the end closes instead of looping.
                repeatMode = Player.REPEAT_MODE_OFF
            }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var currentSeconds by remember { mutableLongStateOf(0L) }
    var durationSeconds by remember { mutableLongStateOf(0L) }

    KeepScreenOnEffect(keepScreenOn = isPlaying)

    LaunchedEffect(currentVideo.videoId) {
        // A stale row (see the pruning in DownloadsScreen) must not hand ExoPlayer a missing
        // file: that only produces a black surface and an I/O error. Surface it instead.
        if (!isDownloadedMediaAvailable(currentVideo.localVideoPath)) {
            playbackError = "This video's file is missing from storage."
            return@LaunchedEffect
        }
        // Starting another item from the playlist should behave like opening it fresh.
        showControls = true
        isGestureScrubbing = false
        currentSeconds = 0L
        durationSeconds = currentVideo.durationSeconds.toLong()
        playbackError = null
        val fileUri = resolveDownloadedMediaUri(currentVideo.localVideoPath)
        exoPlayer.setMediaItem(MediaItem.fromUri(fileUri))
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        exoPlayer.prepare()

        val saved = watchProgressRepository.positionFor(currentVideo.videoId)
        val startAt = if (saved != null && saved > 3000L) saved else 0L
        if (startAt > 0L) {
            exoPlayer.seekTo(startAt)
            currentSeconds = startAt / 1000L
        }

        exoPlayer.playWhenReady = true
        PlaybackSessionHolder.attachOfflinePlayer(
            context = context,
            exoPlayer = exoPlayer,
            videoId = currentVideo.videoId,
            title = currentVideo.title,
            channelName = currentVideo.channelName
        )
    }

    // Button overlays time out after 3 seconds and hand control back to the gesture
    // layer (when the user has gestures enabled in Settings).
    LaunchedEffect(showControls, isGestureScrubbing, controlsResetToken) {
        if (showControls && !isGestureScrubbing) {
            delay(3000L)
            showControls = false
        }
    }

    // When the current downloaded video ends, mark watched and close back to downloads tab
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                PlaybackSessionHolder.updatePlayState(playing)
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = "Playback failed: ${error.errorCodeName}"
                isPlaying = false
                PlaybackSessionHolder.updatePlayState(false)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // Freeze at the end so a late recomposition cannot restart the file.
                    exoPlayer.playWhenReady = false
                    exoPlayer.pause()
                    val endedVideo = latestVideo
                    if (endedVideo.videoId !in markedWatchedIds) {
                        markedWatchedIds.add(endedVideo.videoId)
                        onMarkVideoWatched(endedVideo.videoId)
                    }
                    watchProgressRepository.save(
                        videoId = endedVideo.videoId,
                        title = endedVideo.title,
                        channelTitle = endedVideo.channelName,
                        durationMs = exoPlayer.duration.coerceAtLeast(0L),
                        positionMs = 0L,
                        isPlaybackEnding = true
                    )
                    if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    } else {
                        onClose()
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (pos > 0L && dur > 0L) {
                watchProgressRepository.save(
                    videoId = latestVideo.videoId,
                    title = latestVideo.title,
                    channelTitle = latestVideo.channelName,
                    durationMs = dur,
                    positionMs = pos,
                    isPlaybackEnding = true
                )
            }
            exoPlayer.removeListener(listener)
            // Only stop the holder session if it still points at this player; a
            // player attached after this one must not be stopped by our disposal.
            if (PlaybackSessionHolder.activeExoPlayer === exoPlayer) {
                PlaybackSessionHolder.stopAndReleaseAll()
            }
            exoPlayer.release()
        }
    }

    val sponsorBlockEnabled by SponsorBlockPreferences.isEnabled.collectAsState()
    val categoryBehaviors by SponsorBlockPreferences.categoryBehaviors.collectAsState()
    var rawOfflineSegments by remember(currentVideo.videoId) { mutableStateOf<List<SponsorSegment>>(emptyList()) }
    val skippedOfflineUuids = remember(currentVideo.videoId) { mutableStateListOf<String>() }
    var offlineSkipBannerText by remember(currentVideo.videoId) { mutableStateOf<String?>(null) }

    val activeOfflineSegments = remember(rawOfflineSegments, categoryBehaviors, sponsorBlockEnabled) {
        if (!sponsorBlockEnabled) emptyList()
        else rawOfflineSegments.filter { seg ->
            (categoryBehaviors[seg.category] ?: seg.category.defaultBehavior) != SponsorSkipBehavior.NOTHING
        }
    }

    LaunchedEffect(currentVideo.videoId, sponsorBlockEnabled) {
        skippedOfflineUuids.clear()
        offlineSkipBannerText = null
        rawOfflineSegments = if (sponsorBlockEnabled) {
            sponsorBlockRepo.getSegments(currentVideo.videoId)
        } else {
            emptyList()
        }
    }

    // Poll progress, skip sponsor segments, and trigger the watched checkmark
    val latestShowControls by rememberUpdatedState(showControls)
    val latestIsGestureScrubbing by rememberUpdatedState(isGestureScrubbing)
    LaunchedEffect(exoPlayer, currentVideo.videoId, activeOfflineSegments, categoryBehaviors, sponsorBlockEnabled) {
        while (true) {
            val isPlaying = exoPlayer.isPlaying
            val pollDelay = when {
                latestIsGestureScrubbing -> 200L
                !isPlaying -> 1000L
                latestShowControls -> 250L
                else -> 500L
            }
            delay(pollDelay)
            val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val durMs = exoPlayer.duration.takeIf { it > 0L } ?: (currentVideo.durationSeconds.toLong() * 1000L)
            durationSeconds = durMs / 1000L

            // While the user is swipe-scrubbing the player is seeking continuously;
            // don't overwrite the UI with intermediate samples.
            if (!latestIsGestureScrubbing) {
                currentSeconds = posMs / 1000L
                if (durMs > 0L && posMs > 0L) {
                    watchProgressRepository.save(
                        videoId = currentVideo.videoId,
                        title = currentVideo.title,
                        channelTitle = currentVideo.channelName,
                        durationMs = durMs,
                        positionMs = posMs
                    )
                }
            }

            if (sponsorBlockEnabled && activeOfflineSegments.isNotEmpty()) {
                val currentSec = posMs / 1000f
                val autoHit = activeOfflineSegments.firstOrNull { seg ->
                    val mode = categoryBehaviors[seg.category] ?: seg.category.defaultBehavior
                    mode == SponsorSkipBehavior.AUTO_SKIP &&
                        seg.actionType == "skip" &&
                        seg.uuid !in skippedOfflineUuids &&
                        currentSec >= (seg.startSec - 0.25f) &&
                        currentSec < (seg.endSec - 0.10f)
                }

                if (autoHit != null) {
                    skippedOfflineUuids.add(autoHit.uuid)
                    val totalDurSec = durMs / 1000f
                    val isEndOfVideo = totalDurSec > 0f && autoHit.endSec >= (totalDurSec - 0.75f)
                    val targetMs = if (isEndOfVideo) durMs else (autoHit.endSec * 1000f).toLong()
                    exoPlayer.seekTo(targetMs)
                    offlineSkipBannerText = "Skipped ${autoHit.category.title}"
                }
            }

            if (durMs > 0L &&
                (posMs.toFloat() / durMs.toFloat()) >= 0.90f &&
                currentVideo.videoId !in markedWatchedIds
            ) {
                markedWatchedIds.add(currentVideo.videoId)
                onMarkVideoWatched(currentVideo.videoId)
            }

            PlaybackSessionHolder.updateProgress(
                positionMs = posMs,
                durationMs = durMs,
                hasPrevious = currentIndex > 0,
                hasNext = currentIndex < playlist.lastIndex,
                bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            )
        }
    }

    LaunchedEffect(offlineSkipBannerText) {
        if (offlineSkipBannerText != null) {
            delay(2200L)
            offlineSkipBannerText = null
        }
    }

    // Shared by the swipe gesture and the replay/forward buttons.
    fun seekBy(deltaMs: Long) {
        val duration = exoPlayer.duration
        val maxMs = if (duration > 0L) duration else Long.MAX_VALUE
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, maxMs)
        exoPlayer.seekTo(target)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.view_offline_video_player, null) as PlayerView).apply {
                    player = exoPlayer
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    keepScreenOn = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    (videoSurfaceView as? android.view.SurfaceView)?.background = null
                }
            },
            update = { playerView ->
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
                playerView.keepScreenOn = isPlaying
                playerView.subtitleView?.apply {
                    setStyle(
                        androidx.media3.ui.CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                    )
                    setFractionalTextSize(if (context.isTvDevice()) 0.032f else 0.048f)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        PlayerGestureOverlay(
            gesturesEnabled = playerGesturesEnabled,
            isPlaying = isPlaying,
            isControlsVisible = showControls,
            videoId = currentVideo.videoId,
            localThumbnailPath = currentVideo.localThumbnailPath,
            durationMs = durationSeconds * 1000L,
            currentPositionMs = currentSeconds * 1000L,
            onTogglePlayPause = { PlaybackSessionHolder.togglePlayPause() },
            onSeekRelative = { deltaMs: Long -> seekBy(deltaMs) },
            onSeekToMs = { targetMs: Long -> exoPlayer.seekTo(targetMs) },
            onSingleTap = {
                showControls = !showControls
                if (showControls) controlsResetToken++
            },
            onShowControls = {
                showControls = true
                controlsResetToken++
            },
            onScrubStart = { isGestureScrubbing = true },
            onScrubEnd = { isGestureScrubbing = false },
            modifier = Modifier.fillMaxSize(),
            // Controls sit above the gesture layer so their buttons receive taps;
            // taps on the video surface fall through to the gesture layer.
            foregroundContent = {
                VideoPlayerControlsOverlay(
                    visible = showControls,
                    isPlaying = isPlaying,
                    onUserInteraction = { controlsResetToken++ },
                    getCurrentPositionMs = { currentSeconds * 1000L },
                    durationSeconds = durationSeconds,
                    hasPreviousVideo = currentIndex > 0,
                    hasNextVideo = currentIndex < playlist.lastIndex,
                    sponsorSegments = activeOfflineSegments,
                    showQualityButton = false,
                    showCaptionButton = false,
                    onPreviousVideo = { if (currentIndex > 0) currentIndex-- },
                    onReplay10 = { seekBy(-10_000L) },
                    onTogglePlayPause = { PlaybackSessionHolder.togglePlayPause() },
                    onForward10 = { seekBy(10_000L) },
                    onNextVideo = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                    onSeekToSeconds = { targetSec -> exoPlayer.seekTo(targetSec * 1000L) },
                    // This player is always full screen (unlike the embedded streaming
                    // surface), so keep the bottom bar clear of the system nav gesture area.
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                )

                // Same thin playhead the streaming player shows while its controls are hidden.
                if (!showControls && durationSeconds > 0L) {
                    ThemedProgressBar(
                        progress = (currentSeconds.toFloat() / durationSeconds.toFloat())
                            .coerceIn(0f, 1f),
                        isPlaying = isPlaying,
                        height = 3.dp,
                        activeColor = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        enableGyro = true,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.dp)
                    )
                }

                // Same floating pill the streaming player shows after a sponsor skip.
                offlineSkipBannerText?.let { banner ->
                    Surface(
                        color = Color.Black.copy(alpha = 0.80f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 54.dp)
                    ) {
                        Text(
                            text = banner,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        )

        // Replaces the black surface when the file is gone or the decoder rejects it.
        playbackError?.let { message ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(onClick = onClose) {
                        Text(text = "Close", color = Color.White)
                    }
                }
            }
        }
    }
}
