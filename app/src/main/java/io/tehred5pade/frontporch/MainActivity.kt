package io.tehred5pade.frontporch

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import io.tehred5pade.frontporch.data.importexport.FrontPorchBackupManager
import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.util.tvFocusHighlight
import androidx.compose.ui.text.font.FontWeight
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Whatshot
import io.tehred5pade.frontporch.ui.trending.TrendingScreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import io.tehred5pade.frontporch.data.db.PodcastEpisodeEntity
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.download.DownloadSettingsStore
import io.tehred5pade.frontporch.data.importexport.ImportCounts
import io.tehred5pade.frontporch.data.importexport.NewPipeSubscriptionImporter
import io.tehred5pade.frontporch.data.innertube.InnerTubeShortsService
import io.tehred5pade.frontporch.data.innertube.SubscriptionFeedService
import io.tehred5pade.frontporch.data.local.FeedCacheStore
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.playlist.PlaylistEntry
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository
import io.tehred5pade.frontporch.data.podcast.PodcastUpdateScheduler
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.video.VideoMetadataRepository
import okhttp3.Request
import java.io.File
import kotlinx.coroutines.Dispatchers
import io.tehred5pade.frontporch.service.PlaybackQueueController
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.service.QueueVideoItem
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.downloads.DownloadQuality
import io.tehred5pade.frontporch.ui.downloads.DownloadsScreen
import io.tehred5pade.frontporch.ui.feed.FeedNewVideosState
import io.tehred5pade.frontporch.ui.feed.FeedScreen
import io.tehred5pade.frontporch.ui.feed.FeedSelectionBar
import io.tehred5pade.frontporch.ui.feed.FeedSelectionBarState
import io.tehred5pade.frontporch.ui.feed.FeedVideoMenuOverlay
import io.tehred5pade.frontporch.ui.feed.FeedVideoMenuState
import io.tehred5pade.frontporch.ui.feed.FeedViewModel
import io.tehred5pade.frontporch.ui.player.DraggableVideoPlayerOverlay
import io.tehred5pade.frontporch.ui.player.FloatingVideoWindow
import io.tehred5pade.frontporch.ui.player.KeepScreenOnEffect
import io.tehred5pade.frontporch.ui.player.PodcastPlayerOverlay
import io.tehred5pade.frontporch.ui.player.VideoDetailsAndCommentsSection
import io.tehred5pade.frontporch.ui.player.VideoPlayerScreen
import io.tehred5pade.frontporch.ui.podcasts.PodcastEpisodeSelectionBar
import io.tehred5pade.frontporch.ui.podcasts.PodcastEpisodeSelectionState
import io.tehred5pade.frontporch.ui.podcasts.PodcastScreen
import io.tehred5pade.frontporch.ui.search.SearchScreen
import io.tehred5pade.frontporch.ui.settings.SettingsScreen
import io.tehred5pade.frontporch.ui.shorts.AudioShortsGridScreen
import io.tehred5pade.frontporch.ui.shorts.ShortLaunchRequest
import io.tehred5pade.frontporch.ui.shorts.ShortsScreen
import io.tehred5pade.frontporch.ui.shorts.ShortsViewModel
import io.tehred5pade.frontporch.ui.subscriptions.ChannelDetailScreen
import io.tehred5pade.frontporch.ui.subscriptions.ChannelDetailViewModel
import io.tehred5pade.frontporch.ui.subscriptions.ChannelListScreen
import io.tehred5pade.frontporch.ui.theme.FrontPorchTheme
import io.tehred5pade.frontporch.ui.theme.LocalEffectiveBackgroundTheme
import io.tehred5pade.frontporch.ui.theme.ThemePreferences
import io.tehred5pade.frontporch.ui.theme.rememberMusicastGlassStyle
import io.tehred5pade.frontporch.update.AppUpdater
import io.tehred5pade.frontporch.update.ReleaseInfo
import io.tehred5pade.frontporch.update.UpdateCheckResult
import io.tehred5pade.frontporch.util.YouTubeLink
import io.tehred5pade.frontporch.util.YouTubeLinkParser
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ActiveVideoMeta(
    val videoId: String,
    val title: String,
    val channelName: String,
    val startAtMs: Long = 0L,
    val localVideoPath: String? = null,
    val isPodcast: Boolean = false,
    val artworkUrl: String? = null,
    val mediaUrl: String? = null,
    val description: String? = null
)

enum class PlaybackMode {
    NORMAL,
    FLOATING,
    BACKGROUND_AUDIO
}

enum class AppTab(val label: String, val icon: ImageVector) {
    SUBSCRIPTIONS("Subscriptions", Icons.Default.Subscriptions),
    TRENDING("Trending", Icons.Default.Whatshot),
    DOWNLOADS("Downloads", Icons.Default.Download),
    SHORTS("Shorts", Icons.Default.PlayArrow),
    SEARCH("Search", Icons.Default.Search),
    PODCASTS("Podcasts", Icons.Default.Podcasts),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    private lateinit var settingsRepository: UserSettingsRepository
    private val pendingYouTubeLink = mutableStateOf<YouTubeLink?>(null)

    private fun consumeYouTubeLink(intent: Intent?): YouTubeLink? {
        val link = YouTubeLinkParser.parse(intent?.data?.toString())
        // Clear the URI so a configuration change or activity restart does not replay it.
        intent?.data = null
        return link
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingYouTubeLink.value = consumeYouTubeLink(intent)
    }

    private suspend fun downloadPodcastEpisodeFile(
        context: Context,
        app: FrontPorchApp,
        database: FrontPorchDatabase,
        episode: PodcastEpisodeEntity,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Boolean {
        val downloaded = ApplePodcastRepository.downloadEpisodeMedia(
            okHttpClient = app.okHttpClient,
            context = context,
            episodeId = episode.episodeId,
            mediaUrl = episode.mediaUrl,
            onProgress = onProgress
        )
        if (downloaded) {
            val file = File(context.filesDir, ApplePodcastRepository.podcastFileName(episode.episodeId))
            database.podcastDao().updateEpisodeLocalPath(episode.episodeId, file.absolutePath)
        }
        return downloaded
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingYouTubeLink.value = consumeYouTubeLink(intent)
        SponsorBlockPreferences.init(applicationContext)
        val app = applicationContext as FrontPorchApp
        settingsRepository = UserSettingsRepository(applicationContext)
        val database = FrontPorchDatabase.getDatabase(applicationContext)
        val subscriptionDao = database.subscriptionsDao()
        val podcastDao = database.podcastDao()
        val shortsService = InnerTubeShortsService(app.okHttpClient)
        val cachedFeedDao = database.cachedFeedVideoDao()
        val downloadedDao = database.downloadedVideoDao()
        val feedService = SubscriptionFeedService(app.okHttpClient, cachedFeedDao, downloadedDao)
        val feedCacheStore = FeedCacheStore(applicationContext)
        val watchProgressRepository = WatchProgressRepository(database.watchHistoryDao(), database.downloadedVideoDao())

        enableEdgeToEdge()
        setContent {
            val nowPlayingMeta by PlaybackSessionHolder.nowPlaying.collectAsState()
            KeepScreenOnEffect(keepScreenOn = nowPlayingMeta?.isPlaying == true)

            val userSettings by settingsRepository.settingsFlow.collectAsState(initial = UserSettings())
            val subscriptions by subscriptionDao.observeAll().collectAsState(initial = emptyList())
            val podcastSubscriptions by podcastDao.observeSubscriptions().collectAsState(initial = emptyList())
            val podcastEpisodes by podcastDao.observeEpisodes().collectAsState(initial = emptyList())
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route ?: "tabs"
            val scope = rememberCoroutineScope()

            var activeVideo by remember { mutableStateOf<ActiveVideoMeta?>(null) }
            var playbackMode by remember { mutableStateOf(PlaybackMode.NORMAL) }
            val queueController = remember { PlaybackQueueController() }
            var isPlayerMinimized by rememberSaveable { mutableStateOf(false) }
            // Bumped when an episode is tapped so re-tapping the docked episode re-expands it.
            var podcastExpandTick by remember { mutableIntStateOf(0) }
            var podcastDownloadProgress by remember { mutableStateOf(emptyMap<String, Float>()) }
            var podcastDownloadBytes by remember { mutableStateOf(emptyMap<String, Pair<Long, Long>>()) }
            // True while a downloaded (offline) video owns the player. The top search bar is
            // hidden for the duration and restored as soon as playback closes or finishes.
            var isOfflineVideoPlaying by rememberSaveable { mutableStateOf(false) }
            // Raw 0f..1f drag progress of the video overlay, used to cross-fade the tab bar
            var playerCollapseProgress by remember { mutableFloatStateOf(0f) }

            // Check if current device is Google TV (for tab customization)
            // Using remember with a derived State ensures the tab setup
            // updates if the device type changes during app usage
            val isTvByConfig = remember(applicationContext) {
                applicationContext.isTvDevice()
            }
            val tabs = remember(userSettings.enabledTabs, isTvByConfig) {
                AppTab.entries.filter { tab ->
                    if (isTvByConfig && (tab == AppTab.SHORTS || tab == AppTab.DOWNLOADS)) {
                        false
                    } else {
                        tab == AppTab.SETTINGS || userSettings.enabledTabs.contains(tab.name)
                    }
                }
            }
            // Index of each tab within the filtered tabs list. The pager's currentPage is an
            // index into this list, not an AppTab ordinal, so use these for any position lookups.
            val subscriptionsIndex = tabs.indexOf(AppTab.SUBSCRIPTIONS).coerceAtLeast(0)
            val trendingIndex = tabs.indexOf(AppTab.TRENDING).coerceAtLeast(0)
            val podcastIndex = tabs.indexOf(AppTab.PODCASTS).coerceAtLeast(0)
            val downloadsIndex = tabs.indexOf(AppTab.DOWNLOADS).coerceAtLeast(0)
            val searchIndex = tabs.indexOf(AppTab.SEARCH).coerceAtLeast(0)
            val shortsIndex = tabs.indexOf(AppTab.SHORTS).coerceAtLeast(0)
            val settingsIndex = tabs.indexOf(AppTab.SETTINGS).coerceAtLeast(0)
            val pagerState = rememberPagerState(initialPage = 0) { tabs.size }

            // Always open on the first tab, including when the system restored a saved
            // pager position from a previous process.
            LaunchedEffect(Unit) {
                if (pagerState.currentPage != 0) pagerState.scrollToPage(0)
            }

            // Tapping the already-selected tab bumps its tick. Every screen watches its own
            // tick to scroll back to the top and reload. A pending index handles tab taps
            // made while a detail route (channels, a video, …) is on screen: the pager is
            // detached there, so the page change is applied once "tabs" is composed again.
            val tabReloadTicks = remember(tabs.size) {
                mutableStateListOf(*List(tabs.size) { 0 }.toTypedArray())
            }
            var pendingTabIndex by remember { mutableIntStateOf(-1) }

            // Download sort order is owned here so the search bar can host the sort action.
            val context = LocalContext.current
            val downloadSettingsStore = remember(context) { DownloadSettingsStore(context) }
            val playlistStore = remember(context) { PlaylistStore(context) }

            // Keep the noon/midnight podcast refresh alarm in sync with the setting.
            LaunchedEffect(context, userSettings.podcastAutoRefreshEnabled) {
                PodcastUpdateScheduler.configure(
                    context.applicationContext,
                    userSettings.podcastAutoRefreshEnabled
                )
            }

            var downloadSortNewestFirst by rememberSaveable {
                mutableStateOf(downloadSettingsStore.getSortNewestFirst())
            }

            // Existing installs saved their tab set before Podcasts existed.
            LaunchedEffect(Unit) {
                settingsRepository.addPodcastTabIfMissing()
            }

            // Auto-restore backup from Download/frontporch_full_backup.json if database is currently empty
            LaunchedEffect(subscriptions.size) {
                if (subscriptions.isEmpty()) {
                    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val backupFile = File(downloadsDir, "frontporch_full_backup.json")
                    if (backupFile.exists() && backupFile.canRead()) {
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                val json = backupFile.readText()
                                FrontPorchBackupManager.importBackup(
                                    applicationContext,
                                    database,
                                    subscriptionDao,
                                    playlistStore,
                                    json
                                ).getOrThrow()
                            }.onSuccess { summary ->
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        applicationContext,
                                        "Restored ${summary.channelsImported} channels & settings from backup",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                }
            }

            // Automatic update check on launch. Only a newer GitHub release is surfaced;
            // being up to date stays silent so startup isn't interrupted every time.
            var startupUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
            LaunchedEffect(Unit) {
                if (!AppUpdater.isAutoCheckEnabled(context)) return@LaunchedEffect
                when (val result = AppUpdater.checkForUpdates(context)) {
                    is UpdateCheckResult.UpdateAvailable -> startupUpdate = result.release
                    is UpdateCheckResult.UpToDate,
                    is UpdateCheckResult.Error -> Unit // Stay silent at launch.
                }
            }
            // A newly opened video always starts expanded.
            LaunchedEffect(activeVideo?.videoId, activeVideo?.startAtMs) {
                if (activeVideo != null) {
                    isPlayerMinimized = false
                    playerCollapseProgress = 0f
                }
            }

            // Keep the offline flag in sync with the actual player. This restores the search
            // bar whenever the player is closed (or replaced by an online video), even when
            // the close came from a gesture or a tab change rather than DownloadsScreen.
            LaunchedEffect(activeVideo?.videoId, activeVideo?.localVideoPath, activeVideo?.isPodcast) {
                val current = activeVideo
                isOfflineVideoPlaying = current != null &&
                    !current.isPodcast &&
                    current.localVideoPath != null
            }

            // Shorts owns the whole screen and cannot host the mini-player, so release
            // playback as soon as the pager commits (or starts committing) to it.
            // Settings keeps the mini-player docked above the tab bar like every other tab.
            val currentTabIndex = pagerState.currentPage
            val settledTabIndex = pagerState.settledPage
            LaunchedEffect(currentTabIndex, settledTabIndex) {
                val currentTab = tabs.getOrNull(currentTabIndex)
                val settledTab = tabs.getOrNull(settledTabIndex)
                if (currentTab == AppTab.SHORTS || settledTab == AppTab.SHORTS) {
                    if (activeVideo != null || PlaybackSessionHolder.nowPlaying.value != null) {
                        PlaybackSessionHolder.stopAndReleaseAll()
                        queueController.clear()
                        activeVideo = null
                        isPlayerMinimized = false
                        playerCollapseProgress = 0f
                        playbackMode = PlaybackMode.NORMAL
                    }
                }
            }

            val searchRepo = remember { YouTubeSearchRepository(app.okHttpClient) }
            val podcastRepository = remember { ApplePodcastRepository(app.okHttpClient, podcastDao) }
            // Auto-download newly discovered podcast episodes when the user opted in via Settings.
            LaunchedEffect(userSettings.podcastAutoDownloadEnabled) {
                if (userSettings.podcastAutoDownloadEnabled) {
                    podcastRepository.onNewEpisodesDiscovered = { discovered ->
                        scope.launch(Dispatchers.IO) {
                            discovered.forEach { episode ->
                                runCatching {
                                    downloadPodcastEpisodeFile(context, app, database, episode) { bytesRead, totalBytes ->
                                        val progress = (bytesRead.toFloat() / totalBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                                        podcastDownloadProgress = podcastDownloadProgress + (episode.episodeId to progress)
                                        podcastDownloadBytes = podcastDownloadBytes + (episode.episodeId to (bytesRead to totalBytes))
                                    }
                                }.onSuccess {
                                    podcastDownloadProgress = podcastDownloadProgress - episode.episodeId
                                    podcastDownloadBytes = podcastDownloadBytes - episode.episodeId
                                }.onFailure {
                                    podcastDownloadProgress = podcastDownloadProgress - episode.episodeId
                                    podcastDownloadBytes = podcastDownloadBytes - episode.episodeId
                                }
                            }
                        }
                    }
                } else {
                    podcastRepository.onNewEpisodesDiscovered = null
                }
            }
            var searchQuery by rememberSaveable { mutableStateOf("") }
            // Shorts opened from Search carry a unique token so selecting the same Short
            // twice still counts as a fresh request.
            var requestedShort by remember { mutableStateOf<ShortLaunchRequest?>(null) }
            var shortLaunchToken by remember { mutableIntStateOf(0) }

            // Menus and dialogs use popup windows, so their back callbacks can run in
            // addition to the root handler. Children register here while they are open
            // so a back swipe only dismisses the topmost section.
            var blockingBackOverlays by remember { mutableStateOf(emptySet<String>()) }
            val overlayDismissJobs = remember { mutableMapOf<String, kotlinx.coroutines.Job>() }
            fun setBackOverlay(key: String, visible: Boolean) {
                overlayDismissJobs[key]?.cancel()
                if (visible) {
                    blockingBackOverlays = blockingBackOverlays + key
                } else {
                    // Keep the root handler disabled until the back event has fully
                    // finished; popup onDismissRequest runs before the root callback.
                    overlayDismissJobs[key] = scope.launch {
                        delay(200)
                        blockingBackOverlays = blockingBackOverlays - key
                    }
                }
            }

            fun selectTab(index: Int, fromTabBar: Boolean = false) {
                val tab = tabs.getOrNull(index) ?: return
                val isCurrentTab = pagerState.currentPage == index || pagerState.settledPage == index
                // Re-selecting the current tab reloads it and returns it to the top.
                // currentPage and settledPage can briefly disagree right after the pager
                // reattaches from a detail route, so either one is enough to count.
                // The Shorts feed additionally refreshes on every tab-bar tap, including
                // when arriving from another tab (see ShortsScreen/ShortsViewModel).
                if (isCurrentTab || (fromTabBar && tab == AppTab.SHORTS)) {
                    tabReloadTicks[index] = tabReloadTicks[index] + 1
                }
                // Always return to the tab host first. popBackStack is a no-op when "tabs"
                // is already on top, and it removes every detail route otherwise.
                navController.popBackStack("tabs", inclusive = false)
                // The pager is detached while another route owns the screen, so defer the
                // page change until "tabs" is composed again. This also handles same-tab
                // taps, where the route is already "tabs" and no navigation happens.
                // Only set pendingTabIndex if we're not already on the target tab to avoid
                // unwanted tab switches (e.g., clicking settings then switching to podcast after delay).
                if (pagerState.currentPage != index) {
                    pendingTabIndex = index
                } else if (tab == AppTab.SHORTS && !isCurrentTab) {
                    // No page change (already there) but we still want to refresh when coming back
                    // to Shorts via programmatic selection (e.g. back from a launched short flow).
                    // The reload tick above handles this.
                }
            }

            fun selectTabByAppTab(targetTab: AppTab) {
                val index = tabs.indexOf(targetTab)
                if (index >= 0) {
                    selectTab(index)
                }
            }

            LaunchedEffect(pendingTabIndex, currentRoute) {
                // Only scroll to the pending tab when we're definitely on the tabs route.
                // This prevents unwanted tab switches (e.g., clicking settings then
                // switching to podcast after a delay) when the route hasn't fully
                // updated yet or when coming from a detail screen.
                if (pendingTabIndex >= 0 && currentRoute == "tabs" &&
                    pendingTabIndex != pagerState.currentPage
                ) {
                    val target = pendingTabIndex
                    pendingTabIndex = -1
                    pagerState.scrollToPage(target)
                }
            }

            // Re-tapping Search clears the query; the results list resets and scrolls to top.
            val searchReloadTick = if (searchIndex >= 0) tabReloadTicks[searchIndex] else 0
            LaunchedEffect(searchReloadTick) {
                if (searchReloadTick > 0) searchQuery = ""
            }

            // Root back handler: child sections (search, player, dialogs, menus, routes)
            // register their own handlers later and take priority. Only when none of them
            // is active does a back swipe close the app from the main pager.
            BackHandler(
                enabled = currentRoute == "tabs" &&
                    activeVideo == null &&
                    blockingBackOverlays.isEmpty()
            ) {
                (context as? Activity)?.finish()
            }

            val downloadManager = app.downloadManager

            val feedViewModel: FeedViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return FeedViewModel(
                            subscriptionDao = subscriptionDao,
                            feedService = feedService,
                            feedDao = cachedFeedDao,
                            cacheStore = feedCacheStore
                        ) as T
                    }
                }
            )

            val feedVideos by feedViewModel.videos.collectAsState(initial = emptyList())
            val feedIsRefreshing by feedViewModel.isRefreshing.collectAsState()

            // Queue helpers: feed opens carry the subscription feed as context;
            // search/channel/watch open a single-item queue.
            fun stopPlayback() {
                PlaybackSessionHolder.stopAndReleaseAll()
                queueController.clear()
                activeVideo = null
                isOfflineVideoPlaying = false
                isPlayerMinimized = false
                playerCollapseProgress = 0f
                playbackMode = PlaybackMode.NORMAL
            }

            fun openQueueVideo(
                item: QueueVideoItem,
                contextList: List<QueueVideoItem> = emptyList(),
                mode: PlaybackMode = PlaybackMode.NORMAL,
                startAtMs: Long = 0L
            ) {
                if (activeVideo != null) PlaybackSessionHolder.stopAndReleaseAll()
                queueController.openVideo(item, contextList)
                activeVideo = ActiveVideoMeta(
                    videoId = item.videoId,
                    title = item.title,
                    channelName = item.channelName,
                    startAtMs = startAtMs
                )
                playbackMode = mode
                isPlayerMinimized = false
                playerCollapseProgress = 0f
                isOfflineVideoPlaying = false
            }

            // External YouTube links open the same player used by in-app items, with any
            // ?t= / ?start= value carried through so playback begins at the shared moment.
            val incomingYouTubeLink by pendingYouTubeLink
            LaunchedEffect(incomingYouTubeLink) {
                val link = incomingYouTubeLink ?: return@LaunchedEffect
                pendingYouTubeLink.value = null
                if (!YouTubeLinkParser.isValidVideoId(link.videoId)) return@LaunchedEffect
                openQueueVideo(
                    item = QueueVideoItem(link.videoId, "Video", ""),
                    startAtMs = link.startMs
                )
            }

            fun switchQueueVideo(item: QueueVideoItem) {
                activeVideo = ActiveVideoMeta(item.videoId, item.title, item.channelName)
                isPlayerMinimized = false
                playerCollapseProgress = 0f
            }

            fun openPlaylistEntry(entry: PlaylistEntry) {
                if (entry.localVideoPath != null && isDownloadedMediaAvailable(entry.localVideoPath)) {
                    if (activeVideo != null) PlaybackSessionHolder.stopAndReleaseAll()
                    queueController.clear()
                    activeVideo = ActiveVideoMeta(
                        videoId = entry.videoId,
                        title = entry.title,
                        channelName = entry.channelName,
                        localVideoPath = entry.localVideoPath
                    )
                    isOfflineVideoPlaying = true
                    playbackMode = PlaybackMode.NORMAL
                    isPlayerMinimized = false
                    playerCollapseProgress = 0f
                } else {
                    openQueueVideo(QueueVideoItem(entry.videoId, entry.title, entry.channelName))
                }
            }

            // Background audio has no on-screen player to handle back, so one back
            // swipe stops it instead of leaving the user unable to leave the app.
            BackHandler(
                enabled = playbackMode == PlaybackMode.BACKGROUND_AUDIO && activeVideo != null
            ) {
                stopPlayback()
            }

            // Notification / lock-screen Prev and Next taps go through the same queue
            // controller as the in-app transport controls.
            DisposableEffect(queueController) {
                val skipPrevious: () -> Unit = {
                    queueController.playPrevious()?.let { switchQueueVideo(it) }
                }
                val skipNext: () -> Unit = {
                    queueController.playNext()?.let { switchQueueVideo(it) }
                }
                PlaybackSessionHolder.onSkipPrevious = skipPrevious
                PlaybackSessionHolder.onSkipNext = skipNext
                onDispose {
                    if (PlaybackSessionHolder.onSkipPrevious === skipPrevious) {
                        PlaybackSessionHolder.onSkipPrevious = null
                    }
                    if (PlaybackSessionHolder.onSkipNext === skipNext) {
                        PlaybackSessionHolder.onSkipNext = null
                    }
                }
            }

            val shortsViewModel: ShortsViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return ShortsViewModel(
                            application = app,
                            okHttpClient = app.okHttpClient,
                            shortsService = shortsService,
                            settingsRepository = settingsRepository,
                            subscriptionDao = subscriptionDao
                        ) as T
                    }
                }
            )

            val liveShorts by shortsViewModel.shorts.collectAsState()
            val isLoadingShorts by shortsViewModel.isLoading.collectAsState()
            val shortsErrorMessage by shortsViewModel.errorMessage.collectAsState()

            val ctx = LocalContext.current
            val themePrefs = remember { ThemePreferences(ctx) }
            var backgroundTheme by remember { mutableStateOf(themePrefs.getBackgroundTheme()) }
            var highlightColor by remember { mutableStateOf(themePrefs.getHighlightColor()) }
            var progressBarTheme by remember { mutableStateOf(themePrefs.getProgressBarTheme()) }

            FrontPorchTheme(
                backgroundTheme = backgroundTheme,
                highlightColor = highlightColor,
                progressBarTheme = progressBarTheme
            ) {
                val scheme = MaterialTheme.colorScheme
                val sharedGlassStyle = rememberMusicastGlassStyle()

                val isLightTheme = !LocalEffectiveBackgroundTheme.current.isDark
                SideEffect {
                    val window = (ctx as? android.app.Activity)?.window ?: return@SideEffect
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = isLightTheme
                    controller.isAppearanceLightNavigationBars = isLightTheme
                }

                val configuration = androidx.compose.ui.platform.LocalConfiguration.current
                val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val isWatchRoute = currentRoute.startsWith("watch/")
                val hasVisiblePlayer =
                    activeVideo != null && playbackMode != PlaybackMode.BACKGROUND_AUDIO
                val hasOfflineFullscreenPlayer = isOfflineVideoPlaying && activeVideo == null

                val isShortsSection = currentRoute == "tabs" &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SHORTS

                // Lock screen orientation to PORTRAIT when on the Shorts tab
                DisposableEffect(isShortsSection) {
                    val activity = (ctx as? Activity)
                    if (activity != null) {
                        if (isShortsSection) {
                            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    }
                    onDispose {
                        (ctx as? Activity)?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }

                // Status bar is visible everywhere in portrait except YouTube Shorts.
                // In landscape mode, status bar is hidden for maximum viewing area.
                val showStatusBar = !isShortsSection && !isLandscape
                DisposableEffect(showStatusBar) {
                    val activityWindow = (ctx as? android.app.Activity)?.window
                    val controller = activityWindow?.decorView?.windowInsetsController
                    if (showStatusBar) {
                        controller?.show(android.view.WindowInsets.Type.statusBars())
                    } else {
                        controller?.hide(android.view.WindowInsets.Type.statusBars())
                    }
                    onDispose { }
                }

                val hazeState = remember { HazeState() }
                var bottomBarHeightPx by remember { mutableIntStateOf(0) }
                var feedSelectionBar by remember { mutableStateOf<FeedSelectionBarState?>(null) }
                var podcastEpisodeSelection by remember { mutableStateOf<PodcastEpisodeSelectionState?>(null) }
                var feedVideoMenu by remember { mutableStateOf<FeedVideoMenuState?>(null) }
                var feedNewVideos by remember { mutableStateOf<FeedNewVideosState?>(null) }
                val density = LocalDensity.current
                val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val tappableBottom = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
                val isGestureNav = tappableBottom == 0.dp
                val tabBarBottomPadding = if (isGestureNav) 0.dp else navBarBottom

                // Search bar is 52.dp tall plus a 16.dp margin; feed starts below it at scroll 0.
                // In landscape the search bar is gone, so tabs only need the status-bar inset.
                val feedTopClearance = when {
                    isLandscape -> statusBarTop + 8.dp
                    else -> statusBarTop + 16.dp
                }
                // Settings has no pinned search bar, so it only needs status-bar clearance.
                val settingsTopClearance = if (showStatusBar) statusBarTop + 12.dp else 0.dp
                // Tab bar is measured from the real composable so clearance tracks theme/insets.
                val measuredTabBarDp = with(density) {
                    if (bottomBarHeightPx > 0) bottomBarHeightPx.toDp() else 56.dp + tabBarBottomPadding
                }
                val feedBottomClearance = if (isLandscape) {
                    12.dp
                } else {
                    measuredTabBarDp + if (hasVisiblePlayer) 74.dp else 12.dp
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.background)
                ) {
                    val screenWidth = maxWidth
                    val podcastLandscapePlaying = isLandscape && activeVideo?.isPodcast == true
                    val landscapePlayerWidth = screenWidth * 0.35f
                    val railStartClearance = when {
                        isLandscape && isTvByConfig -> measuredTabBarDp
                        else -> 0.dp
                    }
                    val railEndClearance = when {
                        podcastLandscapePlaying -> landscapePlayerWidth + measuredTabBarDp + 12.dp
                        isLandscape && !isTvByConfig -> measuredTabBarDp
                        else -> 0.dp
                    }

                    val activeHazeState = if (isTvByConfig) null else hazeState
                    val activeGlassStyle = if (isTvByConfig) null else sharedGlassStyle

                    // 1. Full-bleed scrolling content; hazeSource covers the whole screen
                    //    behind the pinned search bar, mini-player, and bottom tab bar.
                    Box(
                        modifier = if (isTvByConfig) {
                            Modifier.fillMaxSize().background(Color(0xFF0E0E10))
                        } else {
                            Modifier.fillMaxSize().hazeSource(state = hazeState)
                        }
                    ) {
                            NavHost(
                                navController = navController,
                                startDestination = "tabs",
                                modifier = Modifier.fillMaxSize()
                            ) {
                                composable("tabs") {
                                    HorizontalPager(
                                        state = pagerState,
                                        // On TV keep only current tab mounted to save RAM and CPU
                                        beyondViewportPageCount = if (isTvByConfig) 0 else tabs.size - 1,
                                        userScrollEnabled = if (isTvByConfig) false else ((!hasVisiblePlayer || isPlayerMinimized) && !hasOfflineFullscreenPlayer),
                                        modifier = Modifier.fillMaxSize()
                                    ) { pageIndex ->
                                        if (isTvByConfig && pageIndex != pagerState.currentPage) {
                                            Spacer(modifier = Modifier.fillMaxSize())
                                        } else {
                                            when (tabs[pageIndex]) {
                                            AppTab.SUBSCRIPTIONS -> FeedScreen(
                                                viewModel = feedViewModel,
                                                reloadTick = tabReloadTicks[subscriptionsIndex],
                                                downloadManager = downloadManager,
                                                watchProgressRepository = watchProgressRepository,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                onVideoClick = { video ->
                                                    openQueueVideo(
                                                        QueueVideoItem(video.videoId, video.title, video.channelName),
                                                        feedVideos.map {
                                                            QueueVideoItem(it.videoId, it.title, it.channelName)
                                                        }
                                                    )
                                                },
                                                onNavigateToSettings = { selectTabByAppTab(AppTab.SETTINGS) },
                                                topContentPadding = feedTopClearance +
                                                    if (feedSelectionBar != null) 64.dp else 0.dp,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                                defaultDownloadQuality = DownloadQuality.fromSettings(
                                                    context.currentDownloadMaxHeight(userSettings),
                                                    context.currentDownloadTargetFps(userSettings)
                                                ).name,
                                                allowHighResDownloads = userSettings.allowHighResContent,
                                                playlistStore = playlistStore,
                                                onPlayPlaylistEntry = { entry -> openPlaylistEntry(entry) },
                                                onStartBackgroundPlay = { video ->
                                                    openQueueVideo(
                                                        QueueVideoItem(video.videoId, video.title, video.channelName),
                                                        feedVideos.map {
                                                            QueueVideoItem(it.videoId, it.title, it.channelName)
                                                        },
                                                        PlaybackMode.BACKGROUND_AUDIO
                                                    )
                                                },
                                                onStartPopupPlay = { video ->
                                                    openQueueVideo(
                                                        QueueVideoItem(video.videoId, video.title, video.channelName),
                                                        feedVideos.map {
                                                            QueueVideoItem(it.videoId, it.title, it.channelName)
                                                        },
                                                        PlaybackMode.FLOATING
                                                    )
                                                },
                                                onBackOverlayChanged = { key, visible -> setBackOverlay(key, visible) },
                                                onSelectionBarStateChanged = { feedSelectionBar = it },
                                                onVideoMenuStateChanged = { feedVideoMenu = it },
                                                onNewVideosStateChanged = { feedNewVideos = it }
                                            )

                                            AppTab.TRENDING -> TrendingScreen(
                                                enabledCategories = userSettings.enabledTrendingCategories,
                                                onUpdateEnabledCategories = { categories ->
                                                    scope.launch { settingsRepository.updateEnabledTrendingCategories(categories) }
                                                },
                                                onVideoClick = { video ->
                                                    openQueueVideo(
                                                        QueueVideoItem(video.id, video.title, video.channelTitle),
                                                        emptyList()
                                                    )
                                                },
                                                okHttpClient = app.okHttpClient,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                reloadTick = tabReloadTicks[trendingIndex]
                                            )

                                            AppTab.PODCASTS -> {
                                                PodcastScreen(
                                                    repository = podcastRepository,
                                                    subscriptions = podcastSubscriptions,
                                                    episodes = podcastEpisodes,
                                                    autoRefreshEnabled = userSettings.podcastAutoRefreshEnabled,
                                                    hazeState = activeHazeState,
                                                    glassStyle = activeGlassStyle,
                                                    isPageActive = pagerState.currentPage == podcastIndex,
                                                    topContentPadding = feedTopClearance,
                                                    bottomContentPadding = feedBottomClearance,
                                                    startContentPadding = railStartClearance,
                                                    endContentPadding = railEndClearance,
                                                    reloadTick = tabReloadTicks[podcastIndex],
                                                    watchProgressRepository = watchProgressRepository,
                                                    settingsRepository = settingsRepository,
                                                    downloadedVideoIds = podcastEpisodes.filter { !it.localVideoPath.isNullOrBlank() }.map { it.episodeId }.toSet(),
                                                    downloadedFileSizes = podcastEpisodes.filter { !it.localVideoPath.isNullOrBlank() }.associate { episode ->
                                                        episode.episodeId to runCatching { File(episode.localVideoPath!!).length() }.getOrDefault(0L)
                                                    },
                                                    downloadProgressMap = podcastDownloadProgress,
                                                    downloadBytesMap = podcastDownloadBytes,
                                                    onEpisodeSelectionStateChanged = { podcastEpisodeSelection = it },
                                                    onPlayEpisode = { episode ->
                                                        val alreadyPlayingThisEpisode =
                                                            activeVideo?.isPodcast == true &&
                                                                activeVideo?.videoId == episode.episodeId
                                                        if (!alreadyPlayingThisEpisode) {
                                                            if (activeVideo != null) {
                                                                PlaybackSessionHolder.stopAndReleaseAll()
                                                            }
                                                            queueController.clear()
                                                            playbackMode = PlaybackMode.NORMAL
                                                            isOfflineVideoPlaying = false
                                                            activeVideo = ActiveVideoMeta(
                                                                videoId = episode.episodeId,
                                                                title = episode.title,
                                                                channelName = episode.podcastTitle,
                                                                localVideoPath = episode.localVideoPath,
                                                                isPodcast = true,
                                                                artworkUrl = episode.artworkUrl,
                                                                mediaUrl = episode.mediaUrl,
                                                                description = episode.description
                                                            )
                                                        }
                                                        isPlayerMinimized = false
                                                        playerCollapseProgress = 0f
                                                        podcastExpandTick++
                                                    },
                                                    onDownloadEpisode = { episode ->
                                                        scope.launch(Dispatchers.IO) {
                                                            var isSuccess = false
                                                            runCatching {
                                                                isSuccess = downloadPodcastEpisodeFile(context, app, database, episode) { bytesRead, totalBytes ->
                                                                    val progress = (bytesRead.toFloat() / totalBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                                                                    podcastDownloadProgress = podcastDownloadProgress + (episode.episodeId to progress)
                                                                    podcastDownloadBytes = podcastDownloadBytes + (episode.episodeId to (bytesRead to totalBytes))
                                                                }
                                                            }.onSuccess {
                                                                podcastDownloadProgress = podcastDownloadProgress - episode.episodeId
                                                                podcastDownloadBytes = podcastDownloadBytes - episode.episodeId
                                                                if (!isSuccess) {
                                                                    withContext(Dispatchers.Main) {
                                                                        Toast.makeText(
                                                                            context,
                                                                            "Podcast download failed: ${episode.title}",
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                }
                                                            }.onFailure {
                                                                podcastDownloadProgress = podcastDownloadProgress - episode.episodeId
                                                                podcastDownloadBytes = podcastDownloadBytes - episode.episodeId
                                                                withContext(Dispatchers.Main) {
                                                                    Toast.makeText(
                                                                        context,
                                                                        "Podcast download failed: ${episode.title}",
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                            }
                                                        }
                                                    }
                                                )
                                            }

                                            AppTab.SEARCH -> SearchScreen(
                                                query = searchQuery,
                                                onQueryChange = { searchQuery = it },
                                                searchRepo = searchRepo,
                                                okHttpClient = app.okHttpClient,
                                                downloadManager = downloadManager,
                                                subscribedChannelIds = subscriptions.map { it.channelId }.toSet(),
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                isPageActive = pagerState.currentPage == searchIndex,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                                defaultDownloadQuality = DownloadQuality.fromSettings(
                                                    context.currentDownloadMaxHeight(userSettings),
                                                    context.currentDownloadTargetFps(userSettings)
                                                ).name,
                                                allowHighResDownloads = userSettings.allowHighResContent,
                                                onPlayVideo = { id, title, channel ->
                                                    openQueueVideo(QueueVideoItem(id, title, channel))
                                                },
                                                onPlayShort = { videoId, title, channelId, channelTitle, searchQuery ->
                                                    shortLaunchToken += 1
                                                    requestedShort = ShortLaunchRequest(
                                                        token = shortLaunchToken,
                                                        videoId = videoId,
                                                        title = title,
                                                        channelId = channelId,
                                                        channelTitle = channelTitle,
                                                        searchQuery = searchQuery,
                                                        fromSearch = true
                                                    )
                                                    selectTabByAppTab(AppTab.SHORTS)
                                                },
                                                onOpenChannel = { channelId, channelTitle ->
                                                    navController.navigate(
                                                        "channel/$channelId?name=${Uri.encode(channelTitle)}"
                                                    )
                                                },
                                                onToggleSubscribe = { channelId, channelTitle ->
                                                    scope.launch {
                                                        if (channelId in subscriptions.map { it.channelId }) {
                                                            subscriptionDao.deleteSubscription(channelId)
                                                        } else {
                                                            subscriptionDao.insertSubscription(
                                                                SubscriptionEntity(channelId = channelId, name = channelTitle)
                                                            )
                                                        }
                                                    }
                                                },
                                                onBackOverlayChanged = { key, visible -> setBackOverlay(key, visible) }
                                            )

                                            AppTab.DOWNLOADS -> DownloadsScreen(
                                                reloadTick = tabReloadTicks[downloadsIndex],
                                                dao = database.downloadedVideoDao(),
                                                downloadManager = downloadManager,
                                                watchProgressRepository = watchProgressRepository,
                                                okHttpClient = app.okHttpClient,
                                                sortNewestFirst = downloadSortNewestFirst,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                                playerGesturesEnabled = userSettings.playerGesturesEnabled,
                                                playlistStore = playlistStore,
                                                onPlayPlaylistEntry = { entry -> openPlaylistEntry(entry) },
                                                onOfflinePlayingChanged = { playing ->
                                                    isOfflineVideoPlaying = playing
                                                },
                                                onPlayVideo = { item ->
                                                    playbackMode = PlaybackMode.NORMAL
                                                    isPlayerMinimized = false
                                                    playerCollapseProgress = 0f
                                                    activeVideo = ActiveVideoMeta(
                                                        videoId = item.videoId,
                                                        title = item.title,
                                                        channelName = item.channelName,
                                                        localVideoPath = item.localVideoPath
                                                    )
                                                },
                                                onBackOverlayChanged = { key, visible -> setBackOverlay(key, visible) }
                                            )

                                            AppTab.SHORTS -> ShortsScreen(
                                                viewModel = shortsViewModel,
                                                reloadTick = tabReloadTicks[shortsIndex],
                                                requestedShort = requestedShort,
                                                onRequestedShortHandled = { token ->
                                                    if (requestedShort?.token == token) requestedShort = null
                                                },
                                                shorts = liveShorts,
                                                isLoading = isLoadingShorts,
                                                errorMessage = shortsErrorMessage,
                                                onLoadMore = { shortsViewModel.loadMoreShorts() },
                                                onRetry = { shortsViewModel.reloadFeed() },
                                                onShortViewed = { id ->
                                                    shortsViewModel.recordShortViewed(id)
                                                },
                                                likedShortIds = userSettings.likedShortIds,
                                                dislikedShortIds = userSettings.dislikedShortIds,
                                                dislikedChannelCounts = userSettings.dislikedShortChannelCounts,
                                                blockedShortChannelIds = userSettings.blockedShortChannelIds,
                                                onLikeShort = { short -> shortsViewModel.likeShort(short) },
                                                onDislikeShort = { short -> shortsViewModel.dislikeShort(short) },
                                                onBlockChannel = { channelId, channelTitle ->
                                                    scope.launch {
                                                        shortsViewModel.blockChannel(channelId, channelTitle)
                                                    }
                                                },
                                                isPageActive = pagerState.currentPage == shortsIndex,
                                                maxStreamHeight = context.currentStreamMaxHeight(userSettings),
                                                streamTargetFps = context.currentStreamTargetFps(userSettings),
                                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                                subscribedChannelIds = subscriptions.mapTo(HashSet()) { it.channelId },
                                                onOpenChannel = { channelId, channelTitle ->
                                                    navController.navigate(
                                                        "channel/$channelId?name=${Uri.encode(channelTitle)}"
                                                    )
                                                },
                                                onToggleSubscribe = { channelId, channelTitle ->
                                                    scope.launch {
                                                        if (channelId in subscriptions.map { it.channelId }) {
                                                            subscriptionDao.deleteSubscription(channelId)
                                                        } else {
                                                            subscriptionDao.insertSubscription(
                                                                SubscriptionEntity(
                                                                    channelId = channelId,
                                                                    name = channelTitle
                                                                )
                                                            )
                                                        }
                                                    }
                                                },
                                                onNavigateToSubscriptions = { selectTabByAppTab(AppTab.SUBSCRIPTIONS) },
                                                onReturnToSearch = {
                                                    requestedShort = null
                                                    selectTabByAppTab(AppTab.SEARCH)
                                                },
                                                onOpenAudioSearch = { videoId, audioTitle, shortTitle ->
                                                    navController.navigate(
                                                        "audio_shorts/$videoId?title=${Uri.encode(audioTitle)}&sourceTitle=${Uri.encode(shortTitle)}"
                                                    )
                                                }
                                            )

                                            AppTab.SETTINGS -> SettingsScreen(
                                                reloadTick = tabReloadTicks[settingsIndex],
                                                userSettings = userSettings,
                                                subscriptions = subscriptions,
                                                startContentPadding = railStartClearance,
                                                onNavigateToChannels = { navController.navigate("channels") },
                                                playlistStore = playlistStore,
                                                backgroundTheme = backgroundTheme,
                                                highlightColor = highlightColor,
                                                progressBarTheme = progressBarTheme,
                                                onBackgroundThemeSelected = { theme ->
                                                    themePrefs.setBackgroundTheme(theme)
                                                    backgroundTheme = theme
                                                },
                                                onHighlightColorSelected = { color ->
                                                    themePrefs.setHighlightColor(color)
                                                    highlightColor = color
                                                },
                                                onProgressBarThemeSelected = { barTheme ->
                                                    themePrefs.setProgressBarTheme(barTheme)
                                                    progressBarTheme = barTheme
                                                },
                                                onSponsorBlockChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateSponsorBlock(enabled) }
                                                },
                                                onAudioLanguageChanged = { code ->
                                                    scope.launch { settingsRepository.updatePreferredAudioLanguage(code) }
                                                },
                                                onWifiQualityChanged = { height, fps ->
                                                    scope.launch {
                                                        settingsRepository.updateWifiStreamHeight(height)
                                                        settingsRepository.updateWifiStreamTargetFps(fps)
                                                    }
                                                },
                                                onMobileQualityChanged = { height, fps ->
                                                    scope.launch {
                                                        settingsRepository.updateMobileStreamHeight(height)
                                                        settingsRepository.updateMobileStreamTargetFps(fps)
                                                    }
                                                },
                                                onWifiDownloadQualityChanged = { height, fps ->
                                                    scope.launch {
                                                        settingsRepository.updateWifiDownloadHeight(height)
                                                        settingsRepository.updateWifiDownloadTargetFps(fps)
                                                    }
                                                },
                                                onMobileDownloadQualityChanged = { height, fps ->
                                                    scope.launch {
                                                        settingsRepository.updateMobileDownloadHeight(height)
                                                        settingsRepository.updateMobileDownloadTargetFps(fps)
                                                    }
                                                },
                                                allowHighResContent = userSettings.allowHighResContent,
                                                onAllowHighResContentChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateAllowHighResContent(enabled) }
                                                },
                                                onPlayerGesturesChanged = { enabled ->
                                                    scope.launch { settingsRepository.updatePlayerGesturesEnabled(enabled) }
                                                },
                                                onEnabledTabsChanged = { enabledTabs ->
                                                    scope.launch { settingsRepository.updateEnabledTabs(enabledTabs) }
                                                },
                                                onPodcastAutoRefreshChanged = { enabled ->
                                                    scope.launch {
                                                        settingsRepository.updatePodcastAutoRefresh(enabled)
                                                        PodcastUpdateScheduler.configure(applicationContext, enabled)
                                                    }
                                                },
                                                onPodcastAutoDownloadChanged = { enabled ->
                                                    scope.launch { settingsRepository.updatePodcastAutoDownload(enabled) }
                                                },
                                                onImportUri = { uri ->
                                                    NewPipeSubscriptionImporter.importFromUri(applicationContext, uri)
                                                        .onSuccess { result ->
                                                            if (result.channels.isNotEmpty()) {
                                                                subscriptionDao.insertAll(result.channels)
                                                            }
                                                            if (result.playlists.isNotEmpty()) {
                                                                playlistStore.mergeImported(result.playlists)
                                                            }
                                                        }
                                                        .map { ImportCounts(it.channels.size, it.playlists.size) }
                                                },
                                                recommendationDao = database.recommendationDao(),
                                                onDeleteShortFeedback = { videoId -> shortsViewModel.deleteShortFeedback(videoId) },
                                                onDeleteShortFeedbacks = { videoIds -> shortsViewModel.deleteShortFeedbacks(videoIds) },
                                                onClearShortsFeedback = { shortsViewModel.clearShortsFeedback().join() },
                                                onAddManualSeedChannel = { input, onResult ->
                                                    shortsViewModel.addManualSeedChannel(input, onResult)
                                                },
                                                onRemoveManualSeedChannel = { channelId ->
                                                    shortsViewModel.removeManualSeedChannel(channelId)
                                                },
                                                topContentPadding = settingsTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                endContentPadding = railEndClearance,
                                                onBackOverlayChanged = { key, visible -> setBackOverlay(key, visible) }
                                            )
                                        }
                                    }
                                }
                            }

                            composable("channels") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = measuredTabBarDp)
                                    ) {
                                        ChannelListScreen(
                                            subscriptions = subscriptions,
                                            searchRepo = searchRepo,
                                            onChannelClick = { subscription ->
                                                navController.navigate(
                                                    "channel/${subscription.channelId}?name=${Uri.encode(subscription.name)}"
                                                )
                                            },
                                            onToggleSubscribe = { channel ->
                                                scope.launch {
                                                    if (channel.channelId in subscriptions.map { it.channelId }) {
                                                        subscriptionDao.deleteSubscription(channel.channelId)
                                                    } else {
                                                        subscriptionDao.insertSubscription(channel)
                                                    }
                                                }
                                            },
                                            hazeState = hazeState,
                                            glassStyle = sharedGlassStyle,
                                            onAvatarResolved = { channelId, thumbnailUrl ->
                                                scope.launch {
                                                    subscriptionDao.updateThumbnail(channelId, thumbnailUrl)
                                                }
                                            }
                                        )
                                    }
                                }

                                composable(
                                    route = "channel/{channelId}?name={name}",
                                    arguments = listOf(
                                        navArgument("channelId") { type = NavType.StringType },
                                        navArgument("name") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        }
                                    )
                                ) { backStackEntry ->
                                    val channelId = backStackEntry.arguments?.getString("channelId").orEmpty()
                                    val channelName = backStackEntry.arguments?.getString("name").orEmpty()
                                    val subscription = subscriptions.firstOrNull { it.channelId == channelId }
                                        ?: SubscriptionEntity(
                                            channelId = channelId,
                                            name = channelName.ifBlank { "Channel" }
                                        )
                                    val channelViewModel: ChannelDetailViewModel = viewModel(
                                        key = "channel-$channelId",
                                        factory = object : ViewModelProvider.Factory {
                                            @Suppress("UNCHECKED_CAST")
                                            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                                return ChannelDetailViewModel(
                                                    subscription = subscription,
                                                    feedService = feedService
                                                ) as T
                                            }
                                        }
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = measuredTabBarDp)
                                    ) {
                                        ChannelDetailScreen(
                                            channel = subscription,
                                            viewModel = channelViewModel,
                                            watchProgressRepository = watchProgressRepository,
                                            onBack = { navController.popBackStack() },
                                            onVideoClick = { videoId ->
                                                openQueueVideo(QueueVideoItem(videoId, "Video", subscription.name))
                                            },
                                            onShortClick = { videoId, title, channelId, channelTitle ->
                                                shortLaunchToken += 1
                                                requestedShort = ShortLaunchRequest(
                                                    token = shortLaunchToken,
                                                    videoId = videoId,
                                                    title = title,
                                                    channelId = channelId.ifBlank { subscription.channelId },
                                                    channelTitle = channelTitle.ifBlank { subscription.name }
                                                )
                                                selectTabByAppTab(AppTab.SHORTS)
                                            },
                                            isSubscribed = channelId in subscriptions.map { it.channelId },
                                            onToggleSubscribe = {
                                                scope.launch {
                                                    if (channelId in subscriptions.map { it.channelId }) {
                                                        subscriptionDao.deleteSubscription(channelId)
                                                    } else {
                                                        subscriptionDao.insertSubscription(subscription)
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }

                                composable(
                                    route = "watch/{videoId}?startMs={startMs}",
                                    arguments = listOf(
                                        navArgument("videoId") { type = NavType.StringType },
                                        navArgument("startMs") {
                                            type = NavType.StringType
                                            defaultValue = "0"
                                        }
                                    )
                                ) { backStackEntry ->
                                    val videoId = backStackEntry.arguments?.getString("videoId").orEmpty()
                                    val startMs = backStackEntry.arguments?.getString("startMs")
                                        ?.toLongOrNull()
                                        ?.coerceAtLeast(0L)
                                        ?: 0L
                                    LaunchedEffect(videoId, startMs) {
                                        if (YouTubeLinkParser.isValidVideoId(videoId)) {
                                            openQueueVideo(
                                                item = QueueVideoItem(videoId, "Video", ""),
                                                startAtMs = startMs
                                            )
                                        }
                                        navController.popBackStack()
                                    }
                                }

                                composable(
                                    route = "audio_shorts/{videoId}?title={title}&sourceTitle={sourceTitle}",
                                    arguments = listOf(
                                        navArgument("videoId") { type = NavType.StringType },
                                        navArgument("title") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("sourceTitle") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        }
                                    )
                                ) { backStackEntry ->
                                    val audioVideoId = backStackEntry.arguments?.getString("videoId").orEmpty()
                                    val audioTitle = backStackEntry.arguments?.getString("title").orEmpty()
                                    val sourceTitle = backStackEntry.arguments?.getString("sourceTitle").orEmpty()
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = measuredTabBarDp)
                                    ) {
                                        AudioShortsGridScreen(
                                            videoId = audioVideoId,
                                            audioTitle = audioTitle,
                                            shortsService = shortsService,
                                            okHttpClient = app.okHttpClient,
                                            visitorData = app.cachedVisitorData,
                                            preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                            sourceTitle = sourceTitle,
                                            onBack = { navController.popBackStack() },
                                            onAudioTitleResolved = { resolved ->
                                                shortsViewModel.updateAudioTitle(audioVideoId, resolved)
                                            },
                                            onShortClick = { videoId, title, channelId, channelTitle, resolvedAudioTitle ->
                                                shortLaunchToken += 1
                                                requestedShort = ShortLaunchRequest(
                                                    token = shortLaunchToken,
                                                    videoId = videoId,
                                                    title = title,
                                                    channelId = channelId,
                                                    channelTitle = channelTitle,
                                                    audioTitle = resolvedAudioTitle,
                                                    searchQuery = ""
                                                )
                                                selectTabByAppTab(AppTab.SHORTS)
                                            }
                                        )
                                    }
                                }
                            }
                    }

                // Frosted status bar overlay in portrait mode
                if (showStatusBar) {
                    val topRadiusPx = with(LocalDensity.current) { 24.dp.toPx() }
                    val archDepth = with(LocalDensity.current) { 10.dp.toPx() }
                    val barShape = archedBarShape(archDepth, topRadiusPx)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(statusBarTop + 4.dp)
                            .zIndex(2f)
                            .shadow(
                                elevation = 6.dp,
                                shape = barShape,
                                ambientColor = Color.Black.copy(alpha = 0.25f),
                                spotColor = Color.Black.copy(alpha = 0.25f)
                            )
                            .clip(barShape)
                            .hazeEffect(state = hazeState, style = sharedGlassStyle)
                            .background(scheme.surfaceContainer.copy(alpha = 0.62f))
                    )
                }

                // New-videos / refresh progress indicator under the status bar.
                val newVideos = feedNewVideos
                val hasNewVideos = newVideos?.visible == true
                if (
                    (feedIsRefreshing || hasNewVideos) &&
                    showStatusBar &&
                    !isWatchRoute &&
                    feedSelectionBar == null &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SUBSCRIPTIONS
                ) {
                    NewVideosStatusBarOverlay(
                        isRefreshing = feedIsRefreshing,
                        hasNewVideos = hasNewVideos,
                        statusBarHeight = statusBarTop + 4.dp,
                        hazeState = hazeState,
                        glassStyle = sharedGlassStyle,
                        onReveal = { newVideos?.onReveal() },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(8f)
                    )
                }

                // Feed multi-select bar. It is drawn as a sibling of the haze source,
                // exactly like the tab bar, so it samples the same content with the same
                // haze state/style and therefore matches the tab bar and download dialog.
                val selectionBar = feedSelectionBar
                if (
                    selectionBar != null &&
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SUBSCRIPTIONS
                ) {
                    FeedSelectionBar(
                        state = selectionBar,
                        hazeState = hazeState,
                        glassStyle = sharedGlassStyle,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = statusBarTop)
                            .fillMaxWidth()
                            .zIndex(6f)
                    )
                }

                // Feed video action menu. A sibling of the haze source (not a dialog window)
                // so the scrim cannot blur the feed, and the menu can still sample the feed's
                // haze state for the same frosted-glass look as the tab bar.
                val videoMenu = feedVideoMenu
                if (
                    videoMenu != null &&
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SUBSCRIPTIONS
                ) {
                    FeedVideoMenuOverlay(
                        state = videoMenu,
                        hazeState = hazeState,
                        glassStyle = sharedGlassStyle,
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(7f)
                    )
                }

                // Search now lives in its own centered tab, Channels is opened from
                // Settings, and Downloads has its own sort control. No top pill is needed.

                // 3. Frosted tab bar: NavigationRail on right in landscape, NavigationBar on bottom in portrait.
                if (!isWatchRoute) {
                    if (isLandscape) {
                        val hideTabBar = (activeVideo != null && !activeVideo!!.isPodcast) || hasOfflineFullscreenPlayer
                        val tabBarAlpha = if (hideTabBar) 0f else 1f
                        val tabBarAlignment = if (isTvByConfig) Alignment.CenterStart else Alignment.CenterEnd
                        Box(
                            modifier = Modifier
                                .align(tabBarAlignment)
                                .fillMaxHeight()
                                .width(measuredTabBarDp)
                                .zIndex(if (hideTabBar) -10f else 3f)
                                .graphicsLayer { alpha = tabBarAlpha }
                                .frostedGlass(
                                    hazeState = if (isTvByConfig) null else hazeState,
                                    glassStyle = if (isTvByConfig) null else sharedGlassStyle,
                                    shape = androidx.compose.ui.graphics.RectangleShape
                                )
                        ) {
                            Column(
                                verticalArrangement = Arrangement.SpaceEvenly,
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(vertical = 16.dp)
                            ) {
                                tabs.forEachIndexed { index, tab ->
                                    val isSelected = pagerState.currentPage == index
                                    NavigationRailItem(
                                        selected = isSelected,
                                        onClick = { selectTab(index, fromTabBar = true) },
                                        icon = {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = tab.label
                                            )
                                        },
                                        alwaysShowLabel = false,
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = scheme.primary,
                                            unselectedIconColor = scheme.onSurface,
                                            indicatorColor = scheme.primaryContainer
                                        ),
                                        modifier = if (isTvByConfig) Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp)) else Modifier
                                    )
                                }
                            }
                        }
                    } else {
                        // A podcast player is a compact centered sheet, so the tab bar stays
                        // visible below it even while the player is expanded. Full-screen
                        // video still fades the bar out on the collapse curve.
                        val podcastPlaying = activeVideo?.isPodcast == true
                        val tabBarAlpha = when {
                            podcastPlaying -> 1f
                            activeVideo != null -> (playerCollapseProgress * 2.5f).coerceIn(0f, 1f)
                            hasOfflineFullscreenPlayer -> 0f
                            else -> 1f
                        }
                        // The tab bar's top corners square off as the mini-player docks,
                        // so the two panels become one continuous glass bar.
                        val mergeProgress = if (activeVideo != null) playerCollapseProgress else 0f
                        val tabTopCorner = lerp(20.dp, 0.dp, mergeProgress)
                        val tabBarShape = RoundedCornerShape(
                            topStart = tabTopCorner,
                            topEnd = tabTopCorner,
                            bottomStart = 0.dp,
                            bottomEnd = 0.dp
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .zIndex(if (podcastPlaying || (activeVideo == null && !hasOfflineFullscreenPlayer) || playerCollapseProgress > 0.3f) 3f else -10f)
                                .graphicsLayer { alpha = tabBarAlpha }
                                .onSizeChanged { size ->
                                    if (size.height > 0) bottomBarHeightPx = size.height
                                }
                                .frostedGlass(
                                    hazeState = if (isTvByConfig) null else hazeState,
                                    glassStyle = if (isTvByConfig) null else sharedGlassStyle,
                                    shape = tabBarShape,
                                    elevation = 10.dp * (1f - mergeProgress)
                                )
                        ) {
                            NavigationBar(
                                containerColor = Color.Transparent,
                                contentColor = scheme.onSurface,
                                tonalElevation = 0.dp,
                                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                                modifier = Modifier
                                    .height(56.dp + tabBarBottomPadding)
                                    .padding(bottom = tabBarBottomPadding)
                            ) {
                                tabs.forEachIndexed { index, tab ->
                                    val isSelected = pagerState.currentPage == index
                                    NavigationBarItem(
                                        selected = isSelected,
                                        onClick = { selectTab(index, fromTabBar = true) },
                                        icon = {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = tab.label
                                            )
                                        },
                                        alwaysShowLabel = false,
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = scheme.primary,
                                            indicatorColor = scheme.primaryContainer,
                                            unselectedIconColor = scheme.onSurface
                                        ),
                                        modifier = if (isTvByConfig) Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp)) else Modifier
                                    )
                                }
                            }
                        }
                    }
                }

                // Podcast episode selection trash. Drawn as a sibling of the haze source
                // (like the feed selection bar) with zIndex above the tab bar's 3f, so it
                // appears over the tab bar instead of being covered by it.
                val activePodcastSelection = podcastEpisodeSelection
                if (
                    activePodcastSelection != null &&
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.PODCASTS
                ) {
                    PodcastEpisodeSelectionBar(
                        state = activePodcastSelection,
                        hazeState = hazeState,
                        glassStyle = sharedGlassStyle,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .zIndex(6f)
                    )
                }

                // 4. Player host. Normal uses the draggable full/mini player with comments;
                //    FLOATING is a compact draggable window; BACKGROUND_AUDIO is invisible.
                activeVideo?.let { video ->
                    val onPlaybackEndedForMode: () -> Unit = {
                        val isOffline = video.localVideoPath != null
                        stopPlayback()
                        if (isOffline) {
                            selectTabByAppTab(AppTab.DOWNLOADS)
                        } else if (queueController.hasNext) {
                            queueController.playNext()?.let { switchQueueVideo(it) }
                        }
                    }

                    when (playbackMode) {
                        PlaybackMode.NORMAL -> {
                            if (video.isPodcast) {
                                PodcastPlayerOverlay(
                                    videoId = video.videoId,
                                    title = video.title,
                                    channelName = video.channelName,
                                    artworkUrl = video.artworkUrl,
                                    description = video.description,
                                    mediaUrl = video.mediaUrl,
                                    localVideoPath = video.localVideoPath,
                                    expandTick = podcastExpandTick,
                                    bottomBarHeightPx = bottomBarHeightPx,
                                    navRailWidth = measuredTabBarDp,
                                    hazeState = hazeState,
                                    glassStyle = sharedGlassStyle,
                                    watchProgressRepository = watchProgressRepository,
                                    startAtMs = video.startAtMs,
                                    onMinimizedChange = { isPlayerMinimized = it },
                                    onCollapseProgressChange = { playerCollapseProgress = it },
                                    onExitPlayback = { pos, dur ->
                                        if (dur > 0L && (pos.toFloat() / dur.toFloat()) >= 0.90f) {
                                            val episodeId = video.videoId
                                            scope.launch(Dispatchers.IO) {
                                                podcastRepository.deleteEpisodeDownload(episodeId)
                                            }
                                        }
                                    },
                                    onClosePlayer = { stopPlayback() }
                                )
                            } else {
                                val metadataRepo = remember { VideoMetadataRepository(app.okHttpClient) }
                                DraggableVideoPlayerOverlay(
                                    videoId = video.videoId,
                                    title = video.title,
                                    channelName = video.channelName,
                                    startAtMs = video.startAtMs,
                                    localVideoPath = video.localVideoPath,
                                    fallbackTitle = video.title,
                                    fallbackChannel = video.channelName,
                                    okHttpClient = app.okHttpClient,
                                    visitorData = shortsViewModel.visitorData,
                                    watchProgressRepository = watchProgressRepository,
                                    bottomBarHeightPx = bottomBarHeightPx,
                                    hazeState = hazeState,
                                    glassStyle = sharedGlassStyle,
                                    hasPreviousVideo = queueController.hasPrevious,
                                    hasNextVideo = queueController.hasNext,
                                    onPreviousVideo = {
                                        queueController.playPrevious()?.let { switchQueueVideo(it) }
                                    },
                                    onNextVideo = {
                                        queueController.playNext()?.let { switchQueueVideo(it) }
                                    },
                                    onClosePlayer = {
                                        val isOffline = video.localVideoPath != null
                                        stopPlayback()
                                        if (isOffline) {
                                            selectTabByAppTab(AppTab.DOWNLOADS)
                                        }
                                    },
                                    onPlaybackEnded = onPlaybackEndedForMode,
                                    onMinimizedChange = { isPlayerMinimized = it },
                                    onCollapseProgressChange = { playerCollapseProgress = it },
                                    preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                    playerGesturesEnabled = userSettings.playerGesturesEnabled,
                                    commentsContent = {
                                        VideoDetailsAndCommentsSection(
                                            videoId = video.videoId,
                                            fallbackTitle = video.title,
                                            fallbackChannel = video.channelName,
                                            metadataRepo = metadataRepo
                                        )
                                    }
                                )
                            }
                        }

                        PlaybackMode.FLOATING -> {
                            FloatingVideoWindow(
                                videoId = video.videoId,
                                title = video.title,
                                channelName = video.channelName,
                                startAtMs = video.startAtMs,
                                localVideoPath = video.localVideoPath,
                                okHttpClient = app.okHttpClient,
                                visitorData = shortsViewModel.visitorData,
                                watchProgressRepository = watchProgressRepository,
                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                hasPreviousVideo = queueController.hasPrevious,
                                hasNextVideo = queueController.hasNext,
                                onPreviousVideo = {
                                    queueController.playPrevious()?.let { switchQueueVideo(it) }
                                },
                                onNextVideo = {
                                    queueController.playNext()?.let { switchQueueVideo(it) }
                                },
                                onPlaybackEnded = onPlaybackEndedForMode,
                                onOpenFullPlayer = {
                                    // Portrait promotes to the regular player with comments;
                                    // landscape DraggableVideoPlayerOverlay is already fullscreen.
                                    playbackMode = PlaybackMode.NORMAL
                                    isPlayerMinimized = false
                                    playerCollapseProgress = 0f
                                },
                                onClose = { stopPlayback() }
                            )
                        }

                        PlaybackMode.BACKGROUND_AUDIO -> {
                            // Keep the real player mounted but visually absent. BackgroundWebView
                            // keeps Chromium's audio renderer alive while the app is hidden.
                            Box(
                                modifier = Modifier
                                    .size(1.dp)
                                    .alpha(0f)
                            ) {
                                VideoPlayerScreen(
                                    videoId = video.videoId,
                                    okHttpClient = app.okHttpClient,
                                    visitorData = shortsViewModel.visitorData,
                                    watchProgressRepository = watchProgressRepository,
                                    preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                    startAtMs = video.startAtMs,
                                    localVideoPath = video.localVideoPath,
                                    fallbackTitle = video.title,
                                    fallbackChannel = video.channelName,
                                    embeddedMode = true,
                                    showExpandedControls = false,
                                    hasPreviousVideo = queueController.hasPrevious,
                                    hasNextVideo = queueController.hasNext,
                                    onPreviousVideo = {
                                        queueController.playPrevious()?.let { switchQueueVideo(it) }
                                    },
                                    onNextVideo = {
                                        queueController.playNext()?.let { switchQueueVideo(it) }
                                    },
                                    onPlaybackEnded = onPlaybackEndedForMode
                                )
                            }
                        }
                    }
                }
                }

                // Only a newer release is surfaced at launch.
                startupUpdate?.let { release ->
                    StartupUpdateDialog(
                        release = release,
                        onDismiss = { startupUpdate = null }
                    )
                }
            }
        }
    }
}

/**
 * A "New" pill that rises from under the status bar and morphs into it. Its sides slope
 * outward as it merges, so the join flows toward the display edges instead of pinching back
 * into the pill. The temporary glass fades out at the end, leaving the real status bar with
 * "New" on top — no double tint or visible seam. Tapping reveals the new videos.
 */
/**
 * A frosted glass indicator that stays tucked just under the status bar.
 * When refreshing, it shows a progress circle. When new videos are available,
 * it expands into a pill with bottom corners curving down (matching the status bar arch).
 */
@Composable
private fun NewVideosStatusBarOverlay(
    isRefreshing: Boolean,
    hasNewVideos: Boolean,
    statusBarHeight: Dp,
    hazeState: HazeState,
    glassStyle: HazeStyle,
    onReveal: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val morph = remember { Animatable(0f) }
    LaunchedEffect(hasNewVideos) {
        if (hasNewVideos) {
            morph.animateTo(1f, animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing))
        } else {
            morph.snapTo(0f)
        }
    }
    val progress by morph.asState()

    val topPadding = statusBarHeight + 6.dp

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val expandedWidth = minOf(maxWidth - 32.dp, 200.dp)
        val width = lerp(40.dp, expandedWidth, progress)
        val height = 40.dp
        
        val topRadiusPx = with(LocalDensity.current) { 24.dp.toPx() } * progress
        val archDepth = with(LocalDensity.current) { 10.dp.toPx() } * progress
        val shape = if (progress == 0f) {
            CircleShape
        } else {
            archedBarShape(archDepth, topRadiusPx)
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topPadding)
                .width(width)
                .height(height)
                .shadow(
                    elevation = 6.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.25f),
                    spotColor = Color.Black.copy(alpha = 0.25f)
                )
                .clip(shape)
                .hazeEffect(state = hazeState, style = glassStyle)
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.62f))
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topPadding)
                .width(width)
                .height(height)
                .clickable(
                    enabled = hasNewVideos,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { onReveal?.invoke() },
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                if (isRefreshing && !hasNewVideos) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else if (hasNewVideos) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = "New videos available",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "New Videos",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** Dialog shown when the automatic launch check discovers a newer APK on GitHub Releases. */
@Composable
private fun StartupUpdateDialog(
    release: ReleaseInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isDownloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        title = { Text("Update Available (${release.tagName})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Installed: v${AppUpdater.getInstalledVersionName(context)} → Latest: ${release.tagName}",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(release.releaseNotes, style = MaterialTheme.typography.bodySmall)
                if (isDownloading) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isDownloading,
                onClick = {
                    scope.launch {
                        isDownloading = true
                        error = null
                        progress = 0f
                        AppUpdater.downloadAndInstallApk(context, release.apkDownloadUrl) {
                            progress = it
                        }.onFailure {
                            error = it.message
                        }.onSuccess {
                            onDismiss()
                        }
                        isDownloading = false
                    }
                }
            ) {
                Text(if (isDownloading) "Downloading..." else "Download & Install")
            }
        },
        dismissButton = {
            TextButton(enabled = !isDownloading, onClick = onDismiss) {
                Text("Later")
            }
        }
    )
}

private fun archedBarShape(archDepth: Float, topCornerRadius: Float): Shape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val r = minOf(topCornerRadius, w / 2f, h)
    
    moveTo(0f, r)
    quadraticTo(0f, 0f, r, 0f)
    lineTo(w - r, 0f)
    quadraticTo(w, 0f, w, r)
    lineTo(w, h)
    quadraticTo(w / 2f, h + archDepth, 0f, h)
    close()
}
