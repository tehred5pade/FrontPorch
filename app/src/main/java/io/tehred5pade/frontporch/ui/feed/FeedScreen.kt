package io.tehred5pade.frontporch.ui.feed

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.data.download.VideoDownloadManager
import io.tehred5pade.frontporch.data.innertube.FeedVideoItem
import io.tehred5pade.frontporch.data.innertube.formatRelativeTime
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.playlist.PlaylistEntry
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.components.ResumeProgressBar
import io.tehred5pade.frontporch.ui.downloads.DownloadQuality
import io.tehred5pade.frontporch.ui.downloads.DownloadQualityDialog
import io.tehred5pade.frontporch.ui.playlist.PlaylistDialog
import io.tehred5pade.frontporch.util.isTvDevice
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import io.tehred5pade.frontporch.util.tvFocusHighlight
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

data class FeedSelectionBarState(
    val selectedCount: Int,
    val onClear: () -> Unit,
    val onDownload: () -> Unit
)

data class FeedVideoMenuState(
    val video: FeedVideoItem,
    val onDismiss: () -> Unit,
    val onActionSelected: (VideoMenuAction) -> Unit
)

/**
 * Drives the status-bar "New" overlay in MainActivity. [visible] is true only while new
 * videos are pending and the user is scrolled away from them; [onReveal] returns to the top
 * and consumes the flag.
 */
data class FeedNewVideosState(
    val visible: Boolean,
    val onReveal: () -> Unit
)

/**
 * The multi-select action bar. Drawn by MainActivity as a sibling of the haze source,
 * using the same haze state and glass style as the tab bar so blur/transparency match.
 */
@Composable
fun FeedSelectionBar(
    state: FeedSelectionBarState,
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.Transparent,
        modifier = modifier.frostedGlass(
            hazeState = hazeState,
            glassStyle = glassStyle,
            shape = RoundedCornerShape(
                topStart = 0.dp,
                topEnd = 0.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp
            ),
            elevation = 10.dp
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            IconButton(onClick = state.onClear) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Cancel selection"
                )
            }
            Text(
                text = "${state.selectedCount} selected",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = state.onDownload) {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = "Download selected",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download")
            }
        }
    }
}

/**
 * Long-press video action menu. Drawn by MainActivity as a sibling of the haze source so
 * its scrim does not blur the feed, while the menu still samples the feed's haze state.
 */
@Composable
fun FeedVideoMenuOverlay(
    state: FeedVideoMenuState,
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { state.onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        VideoOptionsPopup(
            expanded = true,
            onDismiss = state.onDismiss,
            onActionSelected = state.onActionSelected,
            hazeState = hazeState,
            glassStyle = glassStyle
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    viewModel: FeedViewModel,
    // Bumped when the Subscriptions tab is tapped again: reload and return to the top.
    reloadTick: Int = 0,
    downloadManager: VideoDownloadManager,
    watchProgressRepository: WatchProgressRepository,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    onVideoClick: (FeedVideoItem) -> Unit,
    onNavigateToSettings: () -> Unit,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    preferredAudioLanguage: String = "en",
    defaultDownloadQuality: String = "BEST_AVAILABLE",
    allowHighResDownloads: Boolean = true,
    playlistStore: PlaylistStore? = null,
    onPlayPlaylistEntry: (PlaylistEntry, List<PlaylistEntry>) -> Unit = { _, _ -> },
    onStartBackgroundPlay: (FeedVideoItem) -> Unit = { onVideoClick(it) },
    onStartPopupPlay: (FeedVideoItem) -> Unit = { onVideoClick(it) },
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> },
    onSelectionBarStateChanged: (FeedSelectionBarState?) -> Unit = {},
    onVideoMenuStateChanged: (FeedVideoMenuState?) -> Unit = {},
    onNewVideosStateChanged: (FeedNewVideosState?) -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as FrontPorchApp
    val okHttpClient = app.apiHttpClient
    val imageHttpClient = app.imageHttpClient
    val isTv = remember(context) { context.isTvDevice() }

    val subscriptionsState by viewModel.subscriptions.collectAsState()
    // Null until Room emits; see FeedViewModel.subscriptions.
    val subscriptions = subscriptionsState
    val videos by viewModel.videos.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val isLoadingMore by viewModel.isLoadingMore.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val newVideosAvailable by viewModel.newVideosAvailable.collectAsState()

    // Watched fraction per videoId, used for the progress bar on each thumbnail.
    val progressById by watchProgressRepository.progressFlow.collectAsState(initial = emptyMap())

    var activeMenuVideo by remember { mutableStateOf<FeedVideoItem?>(null) }
    var selectedVideoIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var pendingDownloadVideos by remember { mutableStateOf<List<FeedVideoItem>>(emptyList()) }
    var availableDownloadQualities by remember { mutableStateOf<Set<DownloadQuality>?>(null) }
    var playlistDialogEntry by remember { mutableStateOf<PlaylistEntry?>(null) }

    val selectionBarState = remember(selectedVideoIds, videos) {
        if (selectedVideoIds.isEmpty()) {
            null
        } else {
            FeedSelectionBarState(
                selectedCount = selectedVideoIds.size,
                onClear = {
                    selectedVideoIds = emptySet()
                    isSelectionMode = false
                },
                onDownload = {
                    pendingDownloadVideos = videos.filter { it.videoId in selectedVideoIds }
                }
            )
        }
    }
    LaunchedEffect(selectionBarState) {
        onSelectionBarStateChanged(selectionBarState)
    }
    DisposableEffect(Unit) {
        onDispose { onSelectionBarStateChanged(null) }
    }

    val videoMenuState = remember(activeMenuVideo, context, playlistStore) {
        val video = activeMenuVideo ?: return@remember null
        FeedVideoMenuState(
            video = video,
            onDismiss = { activeMenuVideo = null },
            onActionSelected = { action ->
                activeMenuVideo = null
                handleVideoMenuAction(
                    context = context,
                    video = video,
                    action = action,
                    onOpenPlaylistDialog = { videoItem ->
                        playlistDialogEntry = PlaylistEntry(
                            videoId = videoItem.videoId,
                            title = videoItem.title,
                            channelName = videoItem.channelName,
                            thumbnailUrl = videoItem.thumbnailUrl
                        )
                    },
                    onQueueDownload = { videoItem ->
                        pendingDownloadVideos = listOf(videoItem)
                    },
                    onStartBackgroundPlay = { videoItem -> onStartBackgroundPlay(videoItem) },
                    onStartPopupPlay = { videoItem -> onStartPopupPlay(videoItem) }
                )
            }
        )
    }
    LaunchedEffect(videoMenuState) {
        onVideoMenuStateChanged(videoMenuState)
    }
    DisposableEffect(Unit) {
        onDispose { onVideoMenuStateChanged(null) }
    }

    // Keep these sections from also triggering the root "exit app" back handler.
    DisposableEffect(activeMenuVideo != null) {
        onBackOverlayChanged("feed-video-menu", activeMenuVideo != null)
        onDispose { onBackOverlayChanged("feed-video-menu", false) }
    }
    DisposableEffect(isSelectionMode) {
        onBackOverlayChanged("feed-selection", isSelectionMode)
        onDispose { onBackOverlayChanged("feed-selection", false) }
    }
    DisposableEffect(pendingDownloadVideos.isNotEmpty()) {
        onBackOverlayChanged("download-quality-dialog", pendingDownloadVideos.isNotEmpty())
        onDispose { onBackOverlayChanged("download-quality-dialog", false) }
    }
    DisposableEffect(playlistDialogEntry != null) {
        onBackOverlayChanged("playlist-dialog", playlistDialogEntry != null)
        onDispose { onBackOverlayChanged("playlist-dialog", false) }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Whether the user was still at the top when the refresh started / while it ran. When
    // they are, new videos are pulled into view; otherwise the status-bar "New" overlay shows.
    var keepAtTop by remember { mutableStateOf(true) }

    LaunchedEffect(reloadTick) {
        if (reloadTick == 0) return@LaunchedEffect
        listState.scrollToItem(0)
        keepAtTop = true
        viewModel.refreshFeed()
    }

    val isScrolledDown by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { isScrolledDown to isRefreshing }.collect { (scrolled, refreshing) ->
            // Once new videos have arrived, the list may re-anchor and look scrolled;
            // do not let that overwrite the decision made while the refresh was running.
            if (refreshing && !newVideosAvailable) keepAtTop = !scrolled
        }
    }

    LaunchedEffect(newVideosAvailable, isScrolledDown) {
        if (!newVideosAvailable) return@LaunchedEffect
        if (keepAtTop || !isScrolledDown) {
            keepAtTop = true
            listState.animateScrollToItem(0)
            viewModel.clearNewVideosAvailable()
        }
    }

    // MainActivity draws the morphing status-bar "New" overlay from this state so it can sit
    // above the frosted status bar instead of being clipped inside the scrolling feed.
    val newVideosState = remember(newVideosAvailable, isScrolledDown) {
        FeedNewVideosState(
            visible = newVideosAvailable && isScrolledDown,
            onReveal = {
                keepAtTop = true
                viewModel.clearNewVideosAvailable()
                scope.launch { listState.animateScrollToItem(0) }
            }
        )
    }
    LaunchedEffect(newVideosState) {
        onNewVideosStateChanged(newVideosState)
    }
    DisposableEffect(Unit) {
        onDispose { onNewVideosStateChanged(null) }
    }

    val shouldLoadMore = remember {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= (totalItems - 5)
        }
    }

    LaunchedEffect(shouldLoadMore.value) {
        if (shouldLoadMore.value) {
            viewModel.loadNextPage()
        }
    }

    // Probe the actual H.264 streams for the selected videos before showing options, so a
    // video capped at 480p never offers 1080p and a 30fps-only source never offers 60fps.
    LaunchedEffect(pendingDownloadVideos) {
        if (pendingDownloadVideos.isEmpty()) {
            availableDownloadQualities = null
            return@LaunchedEffect
        }
        availableDownloadQualities = null
        val probed = downloadManager.probeAvailableDownloadQualities(pendingDownloadVideos)
        // An empty probe means NewPipe could not inspect the video at all. Falling back to the
        // allowed list keeps existing behavior; a genuinely empty filtered set is left empty so
        // the dialog can say that nothing is downloadable under the current settings.
        availableDownloadQualities = probed.ifEmpty {
            DownloadQuality.allowedDownloadQualities(allowHighResDownloads).toSet()
        }
    }

    if (pendingDownloadVideos.isNotEmpty()) {
        DownloadQualityDialog(
            videoCount = pendingDownloadVideos.size,
            defaultQualityName = defaultDownloadQuality,
            availableQualities = availableDownloadQualities,
            allowHighResDownloads = allowHighResDownloads,
            hazeState = hazeState,
            glassStyle = glassStyle,
            onDismiss = { pendingDownloadVideos = emptyList() },
            onConfirm = { quality ->
                val targets = pendingDownloadVideos
                pendingDownloadVideos = emptyList()
                val effectiveQuality = if (
                    !allowHighResDownloads &&
                    (quality == DownloadQuality.BEST_AVAILABLE || DownloadQuality.isHighRes(quality))
                ) {
                    DownloadQuality.BEST_AVAILABLE_HD
                } else {
                    quality
                }
                downloadManager.enqueueVideos(targets, effectiveQuality, preferredAudioLanguage)
                selectedVideoIds = emptySet()
                isSelectionMode = false
                Toast.makeText(
                    context,
                    "Downloading ${targets.size} video(s) (${effectiveQuality.label})",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    val dialogEntry = playlistDialogEntry
    if (dialogEntry != null && playlistStore != null) {
        PlaylistDialog(
            store = playlistStore,
            okHttpClient = okHttpClient,
            entry = dialogEntry,
            hazeState = hazeState,
            glassStyle = glassStyle,
            onPlayEntry = onPlayPlaylistEntry,
            onDismiss = { playlistDialogEntry = null }
        )
    }

    fun handleMenuAction(video: FeedVideoItem, action: VideoMenuAction) {
        handleVideoMenuAction(
            context = context,
            video = video,
            action = action,
            onOpenPlaylistDialog = { videoItem ->
                playlistDialogEntry = PlaylistEntry(
                    videoId = videoItem.videoId,
                    title = videoItem.title,
                    channelName = videoItem.channelName,
                    thumbnailUrl = videoItem.thumbnailUrl
                )
            },
            onQueueDownload = { videoItem ->
                pendingDownloadVideos = listOf(videoItem)
            },
            onStartBackgroundPlay = { videoItem -> onStartBackgroundPlay(videoItem) },
            onStartPopupPlay = { videoItem -> onStartPopupPlay(videoItem) }
        )
    }


    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        // A null list means Room has not emitted yet. Wait for the real result so the
        // import prompt never flashes over the feed while the app is starting.
        if (subscriptions != null && subscriptions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "No Subscriptions Imported Yet",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Import your NewPipe subscriptions in Settings to load videos from creators you follow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onNavigateToSettings) {
                        Text("Go to Settings")
                    }
                }
            }
            return@Surface
        }

        Column(modifier = Modifier.fillMaxSize()) {
            val pullToRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    keepAtTop = !isScrolledDown
                    viewModel.refreshFeed()
                },
                state = pullToRefreshState,
                modifier = Modifier.fillMaxSize(),
                indicator = {}
            ) {
                when {
                    videos.isEmpty() && (subscriptions == null || (isRefreshing && errorMessage == null)) -> {
                        // Cold start / first refresh: show progress instead of an empty-feed
                        // message that would be replaced a moment later.
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    videos.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = errorMessage
                                        ?: "Loaded ${subscriptions?.size ?: 0} channels, but no recent videos appeared.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Button(
                                    onClick = { viewModel.refreshFeed() },
                                    modifier = if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier
                                ) {
                                    Text("Refresh Feed")
                                }
                            }
                        }
                    }
                    else -> {
                        val configuration = LocalConfiguration.current
                        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (isLandscape) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(3),
                                    contentPadding = PaddingValues(
                                        start = startContentPadding + 16.dp,
                                        end = 24.dp + endContentPadding,
                                        top = topContentPadding.coerceAtLeast(16.dp),
                                        bottom = 16.dp
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        items = videos,
                                        key = { it.videoId }
                                    ) { video ->
                                        val isSelected = selectedVideoIds.contains(video.videoId)
                                        SubscriptionVideoCard(
                                            video = video,
                                            okHttpClient = imageHttpClient,
                                            hazeState = hazeState,
                                            glassStyle = glassStyle,
                                            watchedFraction = progressById[video.videoId] ?: 0f,
                                            isSelectionMode = isSelectionMode,
                                            isSelected = isSelected,
                                            isMenuExpanded = activeMenuVideo?.videoId == video.videoId,
                                            onDismissMenu = { activeMenuVideo = null },
                                            onMenuAction = { action -> handleMenuAction(video, action) },
                                            onClick = {
                                                if (isSelectionMode) {
                                                    selectedVideoIds = if (isSelected) {
                                                        selectedVideoIds - video.videoId
                                                    } else {
                                                        selectedVideoIds + video.videoId
                                                    }
                                                    if (selectedVideoIds.isEmpty()) {
                                                        isSelectionMode = false
                                                    }
                                                } else {
                                                    onVideoClick(video)
                                                }
                                            },
                                            onLongPress = {
                                                activeMenuVideo = video
                                            }
                                        )
                                    }

                                    if (isLoadingMore) {
                                        item(span = { GridItemSpan(3) }) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(32.dp),
                                                    strokeWidth = 3.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(
                                        start = startContentPadding + 12.dp,
                                        end = 12.dp,
                                        top = topContentPadding,
                                        bottom = bottomContentPadding
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        items = videos,
                                        key = { it.videoId }
                                    ) { video ->
                                        val isSelected = selectedVideoIds.contains(video.videoId)
                                        SubscriptionVideoCard(
                                            video = video,
                                            okHttpClient = imageHttpClient,
                                            hazeState = hazeState,
                                            glassStyle = glassStyle,
                                            watchedFraction = progressById[video.videoId] ?: 0f,
                                            isSelectionMode = isSelectionMode,
                                            isSelected = isSelected,
                                            isMenuExpanded = activeMenuVideo?.videoId == video.videoId,
                                            onDismissMenu = { activeMenuVideo = null },
                                            onMenuAction = { action -> handleMenuAction(video, action) },
                                            onClick = {
                                                if (isSelectionMode) {
                                                    selectedVideoIds = if (isSelected) {
                                                        selectedVideoIds - video.videoId
                                                    } else {
                                                        selectedVideoIds + video.videoId
                                                    }
                                                    if (selectedVideoIds.isEmpty()) {
                                                        isSelectionMode = false
                                                    }
                                                } else {
                                                    onVideoClick(video)
                                                }
                                            },
                                            onLongPress = {
                                                activeMenuVideo = video
                                            }
                                        )
                                    }

                                    if (isLoadingMore) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(32.dp),
                                                    strokeWidth = 3.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Top-Right Refresh Button (Google TV only)
                            if (isTv) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(
                                            top = topContentPadding.coerceAtLeast(12.dp),
                                            end = if (isLandscape) 24.dp else 16.dp
                                        )
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                                        shadowElevation = 6.dp,
                                        modifier = Modifier
                                            .then(Modifier.tvFocusHighlight(shape = CircleShape))
                                            .clickable(
                                                enabled = !isRefreshing,
                                                onClick = {
                                                    keepAtTop = !isScrolledDown
                                                    viewModel.refreshFeed()
                                                }
                                            )
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isRefreshing) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(22.dp),
                                                    strokeWidth = 2.5.dp,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = "Refresh feed",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubscriptionVideoCard(
    video: FeedVideoItem,
    okHttpClient: OkHttpClient,
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    watchedFraction: Float,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    isMenuExpanded: Boolean,
    onDismissMenu: () -> Unit,
    onMenuAction: (VideoMenuAction) -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp)) else Modifier)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    // Exclude Shorts from the long-press action menu
                    if (!video.isShort) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress()
                    }
                }
            )
            .padding(vertical = 4.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                ) {
                    // Only the video artwork is clipped; the action menu is overlaid
                    // at the card level so it can extend past the thumbnail.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        YouTubeThumbnail(
                            videoId = video.videoId,
                            contentDescription = video.title,
                            okHttpClient = okHttpClient,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Length pill and watched-progress bar. Shorts never show a time.
                        if (!video.isShort) {
                            DurationBadge(
                                durationSeconds = video.durationSeconds,
                                isShort = video.isShort,
                                modifier = Modifier.align(Alignment.BottomEnd)
                            )
                            WatchProgressBar(
                                fraction = watchedFraction,
                                modifier = Modifier.align(Alignment.BottomStart)
                            )
                        }
                    }

                    if (isSelectionMode) {
                        Icon(
                            imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "Selected" else "Not selected",
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(28.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val timeLabel = formatRelativeTime(video.publishedEpochMs)
                Text(
                    text = if (timeLabel.isNotEmpty()) "${video.channelName} • $timeLabel" else video.channelName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!video.isShort) {
                    ResumeProgressBar(
                        fraction = watchedFraction,
                        durationMs = video.durationSeconds.toLong() * 1000L,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
    }
}
