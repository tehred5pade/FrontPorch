package io.tehred5pade.frontporch.ui.podcasts

import io.tehred5pade.frontporch.util.isTvDevice

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.data.db.PodcastEpisodeEntity
import io.tehred5pade.frontporch.data.db.PodcastSubscriptionEntity
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository
import io.tehred5pade.frontporch.data.podcast.PodcastMediaType
import io.tehred5pade.frontporch.data.podcast.PodcastSearchResult
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.components.ResumeProgressBar
import io.tehred5pade.frontporch.ui.search.FrostedTopSearchBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PodcastMainTab(val label: String) {
    EPISODES("Episodes"),
    DOWNLOADS("Downloads"),
    SUBSCRIBED("Subscribed"),
    CATEGORIES("Categories")
}

data class OpenPodcastTarget(
    val id: String,
    val title: String,
    val author: String,
    val artworkUrl: String,
    val feedUrl: String,
    val description: String = "",
    val mediaType: PodcastMediaType = PodcastMediaType.UNKNOWN
)

private val PODCAST_CATEGORIES = listOf(
    "Arts", "Business", "Comedy", "Education", "Fiction",
    "Politics", "Health", "Family", "Music", "News",
    "Religion", "Science", "Culture", "Sports", "Technology",
    "True Crime", "Film"
)

/** Drives the delete bar rendered by MainActivity as a root-level overlay above the tab bar. */
data class PodcastEpisodeSelectionState(
    val selectedEpisodeIds: List<String>,
    val onClearSelection: () -> Unit,
    val onDeleteSelection: () -> Unit
)

/**
 * Trash button for podcast episode multi-select. MainActivity draws this as a sibling of the
 * haze source (like the feed selection bar) so it appears over the frosted tab bar instead of
 * being covered by it.
 */
@Composable
fun PodcastEpisodeSelectionBar(
    state: PodcastEpisodeSelectionState,
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    modifier: Modifier = Modifier
) {
    val hasSelection = state.selectedEpisodeIds.isNotEmpty()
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = state.onDeleteSelection,
                enabled = hasSelection,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (hasSelection) Color.Red else Color(0xFFB71C1C))
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete selected episodes",
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

@Composable
fun PodcastScreen(
    repository: ApplePodcastRepository,
    subscriptions: List<PodcastSubscriptionEntity>,
    episodes: List<PodcastEpisodeEntity>,
    autoRefreshEnabled: Boolean = false,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    isPageActive: Boolean = true,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    reloadTick: Int = 0,
    watchProgressRepository: WatchProgressRepository,
    settingsRepository: UserSettingsRepository,
    downloadedVideoIds: Set<String> = emptySet(),
    downloadedFileSizes: Map<String, Long> = emptyMap(),
    downloadProgressMap: Map<String, Float> = emptyMap(),
    downloadBytesMap: Map<String, Pair<Long, Long>> = emptyMap(),
    onPlayEpisode: (PodcastEpisodeEntity) -> Unit = {},
    onDownloadEpisode: (PodcastEpisodeEntity) -> Unit = {},
    onEpisodeSelectionStateChanged: (PodcastEpisodeSelectionState?) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val numColumns = if (isLandscape) 6 else 5

    val progressMap by watchProgressRepository.progressFlow.collectAsState(initial = emptyMap())
    val podcastSettings by settingsRepository.settingsFlow.collectAsState(initial = UserSettings())
    val hidePlayedEpisodes = podcastSettings.hidePlayedPodcastEpisodes
    val playedEpisodeIds = podcastSettings.playedPodcastEpisodeIds

    val visibleEpisodes = episodes.filter { episode ->
        val isDownloaded = episode.episodeId in downloadedVideoIds
        val progress = progressMap[episode.episodeId] ?: 0f
        val isPlayed = progress > 0f || episode.episodeId in playedEpisodeIds
        // Downloaded episodes stay visible even when played; they only disappear when deleted.
        isDownloaded || !hidePlayedEpisodes || !isPlayed
    }

    val isTv = remember(context) { context.isTvDevice() }
    val availableTabs = remember(isTv) {
        if (isTv) {
            listOf(PodcastMainTab.EPISODES, PodcastMainTab.SUBSCRIBED, PodcastMainTab.CATEGORIES)
        } else {
            PodcastMainTab.entries
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(PodcastMainTab.EPISODES) }
    LaunchedEffect(isTv) {
        if (isTv && selectedTab == PodcastMainTab.DOWNLOADS) {
            selectedTab = PodcastMainTab.EPISODES
        }
    }
    var selectedCategory by rememberSaveable { mutableStateOf(PODCAST_CATEGORIES.first()) }
    var categoryPodcasts by remember { mutableStateOf<List<PodcastSearchResult>>(emptyList()) }
    var isCategoryLoading by remember { mutableStateOf(false) }

    var isSearchOverlayActive by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PodcastSearchResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    var isRefreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var openedPodcast by remember { mutableStateOf<OpenPodcastTarget?>(null) }

    // Long-press episode selection + delete flow (mirrors the Downloads tab multi-select).
    var isEpisodeSelectionMode by remember { mutableStateOf(false) }
    val selectedEpisodeIds = remember { mutableStateListOf<String>() }

    fun clearEpisodeSelection() {
        isEpisodeSelectionMode = false
        selectedEpisodeIds.clear()
    }

    fun toggleEpisodeSelection(episodeId: String) {
        if (selectedEpisodeIds.contains(episodeId)) {
            selectedEpisodeIds.remove(episodeId)
            if (selectedEpisodeIds.isEmpty()) isEpisodeSelectionMode = false
        } else {
            selectedEpisodeIds.add(episodeId)
            isEpisodeSelectionMode = true
        }
    }

    fun deleteSelectedPodcastEpisodes() {
        val targets = episodes.filter { it.episodeId in selectedEpisodeIds }
        if (targets.isEmpty()) {
            isEpisodeSelectionMode = false
            selectedEpisodeIds.clear()
            return
        }
        scope.launch {
            targets.forEach { episode ->
                repository.deleteEpisodeDownload(episode.episodeId)
                settingsRepository.markPodcastEpisodePlayed(episode.episodeId)
            }
        }
        clearEpisodeSelection()
    }

    // Report the selection up to MainActivity, which renders the delete bar as a
    // root-level overlay so it draws above the frosted tab bar.
    val episodeSelectionBarState = remember(isEpisodeSelectionMode, selectedEpisodeIds) {
        if (!isEpisodeSelectionMode || selectedEpisodeIds.isEmpty()) {
            null
        } else {
            PodcastEpisodeSelectionState(
                selectedEpisodeIds = selectedEpisodeIds.toList(),
                onClearSelection = { clearEpisodeSelection() },
                onDeleteSelection = { deleteSelectedPodcastEpisodes() }
            )
        }
    }
    LaunchedEffect(episodeSelectionBarState) {
        onEpisodeSelectionStateChanged(episodeSelectionBarState)
    }
    DisposableEffect(Unit) {
        onDispose { onEpisodeSelectionStateChanged(null) }
    }

    fun openPodcastChannel(target: OpenPodcastTarget) {
        openedPodcast = target
        if (subscriptions.none { it.podcastId == target.id }) {
            scope.launch {
                repository.subscribe(
                    PodcastSearchResult(
                        id = target.id,
                        title = target.title,
                        author = target.author,
                        artworkUrl = target.artworkUrl,
                        feedUrl = target.feedUrl,
                        description = target.description,
                        genre = "",
                        mediaType = target.mediaType
                    )
                )
            }
        }
    }

    fun runSearch() {
        val query = input.trim()
        submittedQuery = query
        if (query.isBlank()) {
            searchResults = emptyList()
            message = null
            return
        }
        isSearching = true
        message = null
        scope.launch {
            repository.searchPodcasts(query)
                .onSuccess { found ->
                    searchResults = found
                }
                .onFailure { error ->
                    searchResults = emptyList()
                    message = error.message ?: "Podcast search failed."
                }
            isSearching = false
        }
    }

    fun refreshAll() {
        isRefreshing = true
        scope.launch {
            val updated = repository.refreshSubscriptions()
            message = if (updated > 0) {
                "Updated $updated podcast${if (updated == 1) "" else "s"}."
            } else {
                "No podcast updates available."
            }
            isRefreshing = false
        }
    }

    LaunchedEffect(selectedCategory, selectedTab) {
        if (selectedTab == PodcastMainTab.CATEGORIES) {
            isCategoryLoading = true
            repository.searchPodcasts(selectedCategory)
                .onSuccess { found -> categoryPodcasts = found }
                .onFailure { categoryPodcasts = emptyList() }
            isCategoryLoading = false
        }
    }

    LaunchedEffect(reloadTick) {
        if (reloadTick > 0) refreshAll()
    }

    BackHandler(enabled = isSearchOverlayActive) {
        isSearchOverlayActive = false
        input = ""
    }

    BackHandler(enabled = isEpisodeSelectionMode) {
        clearEpisodeSelection()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp + startContentPadding, end = 16.dp + endContentPadding)
                    .padding(top = topContentPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    FrostedTopSearchBar(
                        query = input,
                        isSearchActive = false,
                        showBackButton = false,
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        onQueryChange = {
                            input = it
                            isSearchOverlayActive = true
                            runSearch()
                        },
                        onActivateSearch = {
                            isSearchOverlayActive = true
                        },
                        onCloseSearch = {
                            input = ""
                        },
                        onSubmitSearch = {
                            isSearchOverlayActive = true
                            runSearch()
                        },
                        isLoading = isSearching,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                val hasUnplayed = episodes.any {
                    val progress = progressMap[it.episodeId] ?: 0f
                    progress <= 0f && it.episodeId !in playedEpisodeIds
                }
                IconButton(
                    onClick = {
                        if (hasUnplayed) {
                            scope.launch {
                                settingsRepository.markPodcastEpisodesPlayed(episodes.map { it.episodeId })
                            }
                            episodes.forEach { episode ->
                                val progress = progressMap[episode.episodeId] ?: 0f
                                if (progress <= 0f) {
                                    watchProgressRepository.save(
                                        videoId = episode.episodeId,
                                        title = episode.title,
                                        channelTitle = episode.podcastTitle,
                                        durationMs = episode.durationMs,
                                        positionMs = episode.durationMs
                                    )
                                }
                            }
                            message = "Marked all episodes as played"
                        }
                    },
                    modifier = Modifier.size(if (isLandscape) 40.dp else 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Mark all episodes played",
                        tint = if (hasUnplayed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
                Spacer(modifier = Modifier.width(2.dp))
                IconButton(
                    onClick = {
                        scope.launch { settingsRepository.toggleHidePlayedPodcastEpisodes() }
                    },
                    modifier = Modifier.size(if (isLandscape) 40.dp else 48.dp)
                ) {
                    Icon(
                        imageVector = if (hidePlayedEpisodes) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (hidePlayedEpisodes) "Show played episodes" else "Hide played episodes",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { refreshAll() },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp + startContentPadding,
                        end = 16.dp + endContentPadding,
                        top = 12.dp,
                        bottom = bottomContentPadding + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                availableTabs.forEach { tab ->
                                    val selected = selectedTab == tab
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                                else Color.Transparent
                                            )
                                            .clickable { selectedTab = tab }
                                            .padding(vertical = 10.dp, horizontal = 2.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    message?.let { notice ->
                        item {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    when (selectedTab) {
                        PodcastMainTab.EPISODES -> {
                            item { PodcastSectionTitle("Episodes") }
                            items(visibleEpisodes, key = { it.episodeId }) { episode ->
                                val progress = progressMap[episode.episodeId] ?: 0f
                                val isPlayed = progress > 0f || episode.episodeId in playedEpisodeIds
                                val isDownloaded = episode.episodeId in downloadedVideoIds
                                val downloadProgress = downloadProgressMap[episode.episodeId]
                                val downloadBytes = downloadBytesMap[episode.episodeId]
                                val fileSize = downloadedFileSizes[episode.episodeId]

                                PodcastEpisodeCard(
                                    episode = episode,
                                    isPlayed = isPlayed,
                                    isDownloaded = isDownloaded,
                                    downloadProgress = downloadProgress,
                                    downloadBytes = downloadBytes,
                                    fileSize = fileSize,
                                    playbackProgress = progress,
                                    isSelectionMode = isEpisodeSelectionMode,
                                    isSelected = selectedEpisodeIds.contains(episode.episodeId),
                                    onPlay = {
                                        scope.launch {
                                            settingsRepository.markPodcastEpisodePlayed(episode.episodeId)
                                        }
                                        onPlayEpisode(episode)
                                    },
                                    onDownload = { onDownloadEpisode(episode) },
                                    onDeleteDownload = {
                                        scope.launch { repository.deleteEpisodeDownload(episode.episodeId) }
                                    },
                                    onLongPress = { toggleEpisodeSelection(episode.episodeId) },
                                    onToggleSelect = { toggleEpisodeSelection(episode.episodeId) }
                                )
                            }
                        }

                        PodcastMainTab.DOWNLOADS -> {
                            item { PodcastSectionTitle("Downloads") }
                            val downloadedEpisodes = episodes.filter { it.episodeId in downloadedVideoIds || !it.localVideoPath.isNullOrBlank() }
                            if (downloadedEpisodes.isEmpty()) {
                                item { PodcastEmptyCard("No downloaded podcast episodes.") }
                            } else {
                                items(downloadedEpisodes, key = { it.episodeId }) { episode ->
                                    val progress = progressMap[episode.episodeId] ?: 0f
                                    val isPlayed = progress > 0f || episode.episodeId in playedEpisodeIds
                                    val isDownloaded = true
                                    val downloadProgress = downloadProgressMap[episode.episodeId]
                                    val downloadBytes = downloadBytesMap[episode.episodeId]
                                    val fileSize = downloadedFileSizes[episode.episodeId]

                                    PodcastEpisodeCard(
                                        episode = episode,
                                        isPlayed = isPlayed,
                                        isDownloaded = isDownloaded,
                                        downloadProgress = downloadProgress,
                                        downloadBytes = downloadBytes,
                                        fileSize = fileSize,
                                        playbackProgress = progress,
                                        isSelectionMode = isEpisodeSelectionMode,
                                        isSelected = selectedEpisodeIds.contains(episode.episodeId),
                                        onPlay = {
                                            scope.launch {
                                                settingsRepository.markPodcastEpisodePlayed(episode.episodeId)
                                            }
                                            onPlayEpisode(episode)
                                        },
                                        onDownload = { onDownloadEpisode(episode) },
                                        onDeleteDownload = {
                                            scope.launch { repository.deleteEpisodeDownload(episode.episodeId) }
                                        },
                                        onLongPress = { toggleEpisodeSelection(episode.episodeId) },
                                        onToggleSelect = { toggleEpisodeSelection(episode.episodeId) }
                                    )
                                }
                            }
                        }

                        PodcastMainTab.SUBSCRIBED -> {
                            item { PodcastSectionTitle("Subscribed") }
                            if (subscriptions.isEmpty()) {
                                item { PodcastEmptyCard("No podcasts yet. Search or explore Categories to subscribe.") }
                            } else {
                                item {
                                    androidx.compose.foundation.layout.FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                        maxItemsInEachRow = numColumns
                                    ) {
                                        subscriptions.forEach { podcast ->
                                            Box(
                                                modifier = Modifier
                                                    .width(130.dp)
                                                    .height(170.dp)
                                            ) {
                                                PodcastGridItem(
                                                    title = podcast.title,
                                                    artworkUrl = podcast.artworkUrl,
                                                    onClick = {
                                                        openPodcastChannel(
                                                            OpenPodcastTarget(
                                                                id = podcast.podcastId,
                                                                title = podcast.title,
                                                                author = podcast.author,
                                                                artworkUrl = podcast.artworkUrl,
                                                                feedUrl = podcast.feedUrl,
                                                                description = podcast.description,
                                                                mediaType = PodcastMediaType.fromStored(podcast.mediaType)
                                                            )
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        PodcastMainTab.CATEGORIES -> {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PodcastSectionTitle("Categories")
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        items(PODCAST_CATEGORIES, key = { it }) { cat ->
                                            FilterChip(
                                                selected = selectedCategory == cat,
                                                onClick = { selectedCategory = cat },
                                                label = { Text(cat) }
                                            )
                                        }
                                    }
                                }
                            }

                            if (isCategoryLoading) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(32.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator()
                                    }
                                }
                            } else if (categoryPodcasts.isEmpty()) {
                                item { PodcastEmptyCard("No podcasts found for $selectedCategory.") }
                            } else {
                                item {
                                    androidx.compose.foundation.layout.FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                        maxItemsInEachRow = numColumns
                                    ) {
                                        categoryPodcasts.forEach { result ->
                                            Box(
                                                modifier = Modifier
                                                    .width(130.dp)
                                                    .height(170.dp)
                                            ) {
                                                PodcastGridItem(
                                                    title = result.title,
                                                    artworkUrl = result.artworkUrl,
                                                    onClick = {
                                                        openPodcastChannel(
                                                            OpenPodcastTarget(
                                                                id = result.id,
                                                                title = result.title,
                                                                author = result.author,
                                                                artworkUrl = result.artworkUrl,
                                                                feedUrl = result.feedUrl,
                                                                description = result.description,
                                                                mediaType = result.mediaType
                                                            )
                                                        )
                                                    }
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

        // Full Search Overlay
        if (isSearchOverlayActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    FrostedTopSearchBar(
                        query = input,
                        isSearchActive = true,
                        showBackButton = true,
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        onQueryChange = {
                            input = it
                            runSearch()
                        },
                        onActivateSearch = {},
                        onCloseSearch = {
                            isSearchOverlayActive = false
                            input = ""
                        },
                        onSubmitSearch = { runSearch() },
                        isLoading = isSearching,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp + startContentPadding, end = 16.dp + endContentPadding)
                            .padding(top = topContentPadding)
                    )

                    if (isSearching) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else if (searchResults.isEmpty() && submittedQuery.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No podcasts found for \"$submittedQuery\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 16.dp + startContentPadding,
                                end = 16.dp + endContentPadding,
                                top = 12.dp,
                                bottom = bottomContentPadding + 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    maxItemsInEachRow = numColumns
                                ) {
                                    searchResults.forEach { result ->
                                        Box(
                                            modifier = Modifier
                                                .width(130.dp)
                                                .height(170.dp)
                                        ) {
                                            PodcastGridItem(
                                                title = result.title,
                                                artworkUrl = result.artworkUrl,
                                                onClick = {
                                                    openPodcastChannel(
                                                        OpenPodcastTarget(
                                                            id = result.id,
                                                            title = result.title,
                                                            author = result.author,
                                                            artworkUrl = result.artworkUrl,
                                                            feedUrl = result.feedUrl,
                                                            description = result.description,
                                                            mediaType = result.mediaType
                                                        )
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (selectedTab == PodcastMainTab.EPISODES && visibleEpisodes.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (hidePlayedEpisodes) {
                                "No new episodes."
                            } else {
                                "No episodes yet. Subscribe to a podcast or check Categories."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    openedPodcast?.let { target ->
        val isSubscribed = subscriptions.any { it.podcastId == target.id }
        val targetEpisodes = episodes.filter { it.podcastId == target.id }
        PodcastDetailDialog(
            target = target,
            isSubscribed = isSubscribed,
            episodes = targetEpisodes,
            progressMap = progressMap,
            playedEpisodeIds = playedEpisodeIds,
            hidePlayed = hidePlayedEpisodes,
            downloadedVideoIds = downloadedVideoIds,
            downloadedFileSizes = downloadedFileSizes,
            downloadProgressMap = downloadProgressMap,
            downloadBytesMap = downloadBytesMap,
            onDismiss = { openedPodcast = null },
            onToggleSubscribe = {
                scope.launch {
                    if (isSubscribed) {
                        repository.unsubscribe(target.id)
                        message = "Unsubscribed from ${target.title}."
                    } else {
                        repository.subscribe(
                            PodcastSearchResult(
                                id = target.id,
                                title = target.title,
                                author = target.author,
                                artworkUrl = target.artworkUrl,
                                feedUrl = target.feedUrl,
                                description = target.description,
                                genre = "",
                                mediaType = target.mediaType
                            )
                        )
                        message = "Subscribed to ${target.title}."
                    }
                }
            },
            onPlayEpisode = { episode ->
                scope.launch {
                    settingsRepository.markPodcastEpisodePlayed(episode.episodeId)
                }
                onPlayEpisode(episode)
            },
            onDownloadEpisode = { episode -> onDownloadEpisode(episode) },
            onLongPressEpisode = { episode -> toggleEpisodeSelection(episode.episodeId) },
            onToggleSelectEpisode = { episodeId -> toggleEpisodeSelection(episodeId) },
            isSelectionMode = isEpisodeSelectionMode,
            selectedEpisodeIds = selectedEpisodeIds
        )
    }
}

@Composable
private fun PodcastGridItem(
    title: String,
    artworkUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        AsyncImage(
            model = artworkUrl,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PodcastDetailDialog(
    target: OpenPodcastTarget,
    isSubscribed: Boolean,
    episodes: List<PodcastEpisodeEntity>,
    progressMap: Map<String, Float>,
    playedEpisodeIds: Set<String>,
    hidePlayed: Boolean,
    downloadedVideoIds: Set<String>,
    downloadedFileSizes: Map<String, Long>,
    downloadProgressMap: Map<String, Float>,
    downloadBytesMap: Map<String, Pair<Long, Long>>,
    onDismiss: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onPlayEpisode: (PodcastEpisodeEntity) -> Unit,
    onDownloadEpisode: (PodcastEpisodeEntity) -> Unit,
    onLongPressEpisode: (PodcastEpisodeEntity) -> Unit = {},
    onToggleSelectEpisode: (String) -> Unit = {},
    isSelectionMode: Boolean = false,
    selectedEpisodeIds: List<String> = emptyList()
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Podcast",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PodcastArtwork(target.artworkUrl, 72.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = target.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (target.author.isNotBlank()) {
                            Text(
                                text = target.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = onToggleSubscribe,
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(if (isSubscribed) "Remove" else "Subscribe")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val visibleDialogEpisodes = episodes.filter { episode ->
                    val isDownloaded = episode.episodeId in downloadedVideoIds
                    val progress = progressMap[episode.episodeId] ?: 0f
                    val isPlayed = progress > 0f || episode.episodeId in playedEpisodeIds
                    // Keep downloaded episodes listed regardless of the played/unplayed toggle.
                    isDownloaded || !hidePlayed || !isPlayed
                }

                Text(
                    text = "Episodes (${visibleDialogEpisodes.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(8.dp))

                if (visibleDialogEpisodes.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (hidePlayed) "No new episodes." else "Loading episodes...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleDialogEpisodes, key = { it.episodeId }) { episode ->
                            val progress = progressMap[episode.episodeId] ?: 0f
                            val isPlayed = progress > 0f || episode.episodeId in playedEpisodeIds
                            val isDownloaded = episode.episodeId in downloadedVideoIds
                            val downloadProgress = downloadProgressMap[episode.episodeId]
                            val downloadBytes = downloadBytesMap[episode.episodeId]
                            val fileSize = downloadedFileSizes[episode.episodeId]

                            PodcastEpisodeCard(
                                episode = episode,
                                isPlayed = isPlayed,
                                isDownloaded = isDownloaded,
                                downloadProgress = downloadProgress,
                                downloadBytes = downloadBytes,
                                fileSize = fileSize,
                                playbackProgress = progress,
                                isSelectionMode = isSelectionMode,
                                isSelected = selectedEpisodeIds.contains(episode.episodeId),
                                onPlay = { onPlayEpisode(episode) },
                                onDownload = { onDownloadEpisode(episode) },
                                onLongPress = { onLongPressEpisode(episode) },
                                onToggleSelect = { onToggleSelectEpisode(episode.episodeId) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun PodcastEmptyCard(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
private fun PodcastArtwork(url: String, size: Dp) {
    val modifier = Modifier
        .size(size)
        .clip(RoundedCornerShape(10.dp))
    if (url.isBlank()) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier) {
            Box(Modifier.fillMaxSize())
        }
    } else {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    }
}

@Composable
private fun MediaTypeLabel(type: PodcastMediaType) {
    val label = when (type) {
        PodcastMediaType.AUDIO -> "Audio"
        PodcastMediaType.VIDEO -> "Video"
        PodcastMediaType.MIXED -> "Audio + video"
        PodcastMediaType.UNKNOWN -> "Media type unknown"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun PodcastEpisodeCard(
    episode: PodcastEpisodeEntity,
    isPlayed: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Float?,
    downloadBytes: Pair<Long, Long>?,
    fileSize: Long?,
    playbackProgress: Float = 0f,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDeleteDownload: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onLongPress: () -> Unit = {},
    onToggleSelect: () -> Unit = {}
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (isSelectionMode) onToggleSelect() else onPlay() },
                onLongClick = { onLongPress() }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PodcastArtwork(episode.artworkUrl, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!isPlayed) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(
                            episode.podcastTitle,
                            formatDate(episode.publishedAt),
                            formatDuration(episode.durationMs)
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MediaTypeLabel(PodcastMediaType.fromMimeType(episode.mimeType))

                    if (isDownloaded && fileSize != null && fileSize > 0L && downloadProgress == null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = formatBytes(fileSize),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (isDownloaded) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Downloaded",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(4.dp)
                        )
                        if (onDeleteDownload != null) {
                            IconButton(onClick = onDeleteDownload) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete download",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                } else if (downloadProgress != null) {
                    CircularProgressIndicator(
                        progress = { downloadProgress },
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp
                    )
                } else {
                    IconButton(onClick = onDownload) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download episode",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (downloadProgress != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
                Spacer(Modifier.height(4.dp))
                val downloadedStr = formatBytes(downloadBytes?.first ?: 0L)
                val totalStr = formatBytes(downloadBytes?.second ?: 0L)
                Text(
                    text = "$downloadedStr / $totalStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            ResumeProgressBar(
                fraction = playbackProgress,
                durationMs = episode.durationMs,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024 * 1024)
    return if (mb >= 1024) {
        String.format(Locale.getDefault(), "%.1f GB", mb / 1024)
    } else {
        String.format(Locale.getDefault(), "%.1f MB", mb)
    }
}

private fun formatDate(timestampMs: Long): String? {
    if (timestampMs <= 0L) return null
    return runCatching {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMs))
    }.getOrNull()
}

private fun formatDuration(durationMs: Long): String? {
    if (durationMs <= 0L) return null
    val totalMinutes = durationMs / 60_000
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}
