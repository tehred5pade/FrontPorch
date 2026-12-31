package io.tehred5pade.frontporch

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Rational
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import io.tehred5pade.frontporch.data.sync.ListenTogetherManager
import io.tehred5pade.frontporch.data.sync.RoomRole
import io.tehred5pade.frontporch.ui.sync.ListenTogetherDialog
import io.tehred5pade.frontporch.data.search.iTunesGenreRepository
import io.tehred5pade.frontporch.data.importexport.FrontPorchBackupManager
import io.tehred5pade.frontporch.auto.CarVideoBridge
import io.tehred5pade.frontporch.auto.CarVideoInfo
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
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Whatshot
import io.tehred5pade.frontporch.ui.downloads.DownloadsScreen
import io.tehred5pade.frontporch.ui.downloads.MusicDownloadsScreen
import io.tehred5pade.frontporch.ui.trending.TrendingScreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import kotlinx.coroutines.CoroutineScope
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
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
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
import io.tehred5pade.frontporch.data.download.MusicFolderScanner
import io.tehred5pade.frontporch.data.importexport.ImportCounts
import io.tehred5pade.frontporch.data.importexport.NewPipeSubscriptionImporter
import io.tehred5pade.frontporch.data.innertube.FeedVideoItem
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
import io.tehred5pade.frontporch.currentStreamMaxHeight
import io.tehred5pade.frontporch.currentStreamTargetFps
import io.tehred5pade.frontporch.isStreamQualityAuto
import io.tehred5pade.frontporch.data.prefs.MusicQuality
import io.tehred5pade.frontporch.data.prefs.SongFeedback
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.ai.GeminiRadioService
import io.tehred5pade.frontporch.data.ai.RadioTrack
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchResult
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.video.VideoMetadataRepository
import okhttp3.Request
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
import io.tehred5pade.frontporch.ui.player.buildMusicastExoPlayer
import io.tehred5pade.frontporch.ui.player.fetchFastYtmAudioUrl
import io.tehred5pade.frontporch.ui.player.preloadLoadControl
import io.tehred5pade.frontporch.ui.player.sharedMusicHttpClient
import io.tehred5pade.frontporch.ui.player.SpeedLimitOverlay
import io.tehred5pade.frontporch.ui.player.selectMusicQualityCandidate
import io.tehred5pade.frontporch.ui.player.VideoDetailsAndCommentsSection
import io.tehred5pade.frontporch.ui.player.VideoPlayerScreen
import io.tehred5pade.frontporch.ui.podcasts.PodcastEpisodeSelectionBar
import io.tehred5pade.frontporch.ui.podcasts.PodcastEpisodeSelectionState
import io.tehred5pade.frontporch.ui.podcasts.PodcastScreen
import io.tehred5pade.frontporch.ui.music.MusicScreen
import io.tehred5pade.frontporch.ui.music.MusicSearchBarState
import io.tehred5pade.frontporch.ui.music.rememberMusicThemePalette
import io.tehred5pade.frontporch.ui.search.FrostedTopSearchBar
import io.tehred5pade.frontporch.ui.search.SearchFilterBarState
import io.tehred5pade.frontporch.ui.search.SearchFilterPill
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
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

data class ActiveVideoMeta(
    val videoId: String,
    val title: String,
    val channelName: String,
    val startAtMs: Long = 0L,
    val localVideoPath: String? = null,
    val isPodcast: Boolean = false,
    val isMusicTrack: Boolean = false,
    val artworkUrl: String? = null,
    val mediaUrl: String? = null,
    // User-Agent the mediaUrl was minted with (fast player-request URLs only
    // play reliably when replayed with the same UA/session headers).
    val mediaUserAgent: String? = null,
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
    DOWNLOADS("Video Downloads", Icons.Default.Download),
    SHORTS("Shorts", Icons.Default.PlayArrow),
    SEARCH("Search", Icons.Default.Search),
    MUSIC("Music", Icons.Default.MusicNote),
    MUSIC_DOWNLOADS("Music Downloads", Icons.Default.LibraryMusic),
    PODCASTS("Podcasts", Icons.Default.Podcasts),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    private lateinit var settingsRepository: UserSettingsRepository
    private val pendingYouTubeLink = mutableStateOf<YouTubeLink?>(null)
    private val isInPipModeState = mutableStateOf(false)

    companion object {
        const val ACTION_PIP_CONTROL = "io.tehred5pade.frontporch.PIP_CONTROL"
        const val EXTRA_PIP_ACTION = "extra_pip_action"
        const val PIP_ACTION_PLAY_PAUSE = "play_pause"
        const val PIP_ACTION_NEXT = "next"
        const val PIP_ACTION_PREVIOUS = "previous"
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_CONTROL) {
                when (intent.getStringExtra(EXTRA_PIP_ACTION)) {
                    PIP_ACTION_PLAY_PAUSE -> PlaybackSessionHolder.togglePlayPause()
                    PIP_ACTION_NEXT -> PlaybackSessionHolder.onSkipNext?.invoke()
                    PIP_ACTION_PREVIOUS -> PlaybackSessionHolder.onSkipPrevious?.invoke()
                }
            }
        }
    }

    fun updatePipParams(isPlaying: Boolean = true) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .setActions(buildPipActions(isPlaying))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(true)
            }
            runCatching { setPictureInPictureParams(builder.build()) }
        }
    }

    private fun buildPipActions(isPlaying: Boolean): List<RemoteAction> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        val actions = mutableListOf<RemoteAction>()

        val prevIntent = PendingIntent.getBroadcast(
            this, 1,
            Intent(ACTION_PIP_CONTROL).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_PREVIOUS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        actions.add(
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "Previous", "Previous", prevIntent
            )
        )

        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (isPlaying) "Pause" else "Play"
        val playPauseIntent = PendingIntent.getBroadcast(
            this, 2,
            Intent(ACTION_PIP_CONTROL).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_PLAY_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        actions.add(
            RemoteAction(
                Icon.createWithResource(this, playPauseIcon),
                playPauseTitle, playPauseTitle, playPauseIntent
            )
        )

        val nextIntent = PendingIntent.getBroadcast(
            this, 3,
            Intent(ACTION_PIP_CONTROL).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        actions.add(
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "Next", "Next", nextIntent
            )
        )

        return actions
    }

    fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .setActions(buildPipActions(true))
                .build()
            runCatching { enterPictureInPictureMode(params) }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            val nowPlaying = PlaybackSessionHolder.nowPlaying.value
            if (nowPlaying != null && nowPlaying.isPlaying && nowPlaying.kind == PlaybackSessionHolder.PlaybackKind.VIDEO) {
                enterPipMode()
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState.value = isInPictureInPictureMode
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(pipReceiver) }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            val isCarActive = io.tehred5pade.frontporch.auto.FrontPorchCarAppService.hasActiveSession() ||
                (getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR ||
                io.tehred5pade.frontporch.auto.FrontPorchMediaService.instance != null
            if (isCarActive) {
                // Consume phone physical volume button down events when Android Auto is active.
                // The vehicle's volume controls handle the volume.
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            val isCarActive = io.tehred5pade.frontporch.auto.FrontPorchCarAppService.hasActiveSession() ||
                (getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR ||
                io.tehred5pade.frontporch.auto.FrontPorchMediaService.instance != null
            if (isCarActive) {
                // Consume phone physical volume button up events when Android Auto is active.
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.registerReceiver(
                this,
                pipReceiver,
                IntentFilter(ACTION_PIP_CONTROL),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        pendingYouTubeLink.value = consumeYouTubeLink(intent)
        SponsorBlockPreferences.init(applicationContext)
        val app = applicationContext as FrontPorchApp
        settingsRepository = UserSettingsRepository(applicationContext)
        val database = FrontPorchDatabase.getDatabase(applicationContext)
        val subscriptionDao = database.subscriptionsDao()
        val podcastDao = database.podcastDao()
        val shortsService = InnerTubeShortsService(app.apiHttpClient)
        val cachedFeedDao = database.cachedFeedVideoDao()
        val downloadedDao = database.downloadedVideoDao()
        val feedService = SubscriptionFeedService(app.apiHttpClient, cachedFeedDao, downloadedDao)
        val feedCacheStore = FeedCacheStore(applicationContext)
        val watchProgressRepository = WatchProgressRepository(
            dao = database.watchHistoryDao(),
            downloadedVideoDao = database.downloadedVideoDao(),
            shouldAutoDelete = { settingsRepository.settingsFlow.first().autoDeleteUnavailableDownloads },
            context = applicationContext
        )

        enableEdgeToEdge()
        setContent {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val context = LocalContext.current
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ -> }
                LaunchedEffect(Unit) {
                    if (ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            val nowPlayingMeta by PlaybackSessionHolder.nowPlaying.collectAsState()
            KeepScreenOnEffect(keepScreenOn = nowPlayingMeta?.isPlaying == true)

            val userSettings by settingsRepository.settingsFlow.collectAsState(initial = UserSettings())
            LaunchedEffect(userSettings.audioDownloadTreeUri) {
                runCatching {
                    MusicFolderScanner.scanAndImport(
                        applicationContext,
                        downloadedDao,
                        app.okHttpClient,
                        userSettings.audioDownloadTreeUri
                    )
                }
            }
            LaunchedEffect(userSettings.musicGenres) {
                iTunesGenreRepository.preloadGenres(app.okHttpClient, userSettings.musicGenres)
            }
            LaunchedEffect(userSettings.audioNormalizationEnabled) {
                io.tehred5pade.frontporch.ui.player.AudioNormalizationState.enabled =
                    userSettings.audioNormalizationEnabled
            }
            val subscriptions by subscriptionDao.observeAll().collectAsState(initial = emptyList())
            val podcastSubscriptions by podcastDao.observeSubscriptions().collectAsState(initial = emptyList())
            val podcastEpisodes by podcastDao.observeEpisodes().collectAsState(initial = emptyList())
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route ?: "tabs"
            val scope = rememberCoroutineScope()
            val appScope = remember { CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main) }

            // Compose stops scheduling frames once the activity is stopped. The player listener
            // still runs, so background auto-advance needs to know whether it can rely on a
            // recomposition (foreground) or has to swap the media item on the live player.
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> PlaybackSessionHolder.isAppForeground = true
                        Lifecycle.Event.ON_STOP -> PlaybackSessionHolder.isAppForeground = false
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                PlaybackSessionHolder.isAppForeground =
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            var activeVideo by remember { mutableStateOf<ActiveVideoMeta?>(null) }
            // Songs played this session (and artist radio stations) form the music queue
            // used by the player's Previous / Next buttons.
            val musicQueueState = remember {
                object {
                    var queue by mutableStateOf<List<ActiveVideoMeta>>(emptyList())
                    var index by mutableIntStateOf(-1)
                    var pending by mutableStateOf<List<RadioTrack>>(emptyList())
                    var resolvingNext by mutableStateOf(false) // Gemini suggestion fetch in flight
                    var resolvingTrack by mutableStateOf(false) // resolving one pending track for playback
                    var isAiRadio by mutableStateOf(false)
                    var pendingSkipDelta by mutableStateOf<Int?>(null)
                    // Video ids with a stream-URL resolution already in flight, so
                    // repeated prefetch calls cannot pile up duplicate extractor work.
                    val streamWarmInFlight: MutableSet<String> =
                        java.util.Collections.synchronizedSet(mutableSetOf())
                    // Title keys of songs played this session, recorded synchronously
                    // at track start so blocking never lags behind DataStore writes.
                    val playedTitleKeys: MutableSet<String> =
                        java.util.Collections.synchronizedSet(mutableSetOf())
                }
            }
            var maybePrefetchAiRadioRef by remember { mutableStateOf<() -> Unit>({}) }
            var skipMusicTrackRef by remember { mutableStateOf<(Int) -> Unit>({}) }
            var prefetchNextMusicTrackRef by remember { mutableStateOf<() -> Unit>({}) }
            var stopPlaybackRef by remember { mutableStateOf<() -> Unit>({}) }
            // Dislikes applied during this session. The DataStore flow can lag a frame behind
            // the tap, so AI Radio filtering also consults these keys to never re-queue a
            // track the user just disliked.
            var sessionDislikedSongKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
            var playbackMode by remember { mutableStateOf(PlaybackMode.NORMAL) }
            val queueController = remember { PlaybackQueueController() }

            val listenTogetherManager = remember {
                ListenTogetherManager(applicationContext, app.apiHttpClient, queueController)
            }
            var showListenTogetherDialog by remember { mutableStateOf(false) }
            val roomState by listenTogetherManager.roomState.collectAsState()

            val artistSkipCounts = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
            val blockedSessionArtists = remember { androidx.compose.runtime.mutableStateListOf<String>() }
            var artistSkipPromptArtist by remember { mutableStateOf<String?>(null) }

            fun hasEverLikedArtist(likedSongIds: Set<String>, artistName: String): Boolean {
                val cleanArtist = SongFeedback.normalize(artistName)
                if (cleanArtist.isBlank()) return false
                return likedSongIds.any { entry ->
                    val cleanEntry = SongFeedback.normalize(entry)
                    cleanEntry.contains(cleanArtist) || SongFeedback.entryMatches(entry, title = "", artist = artistName)
                }
            }

            if (artistSkipPromptArtist != null) {
                val promptArtist = artistSkipPromptArtist!!
                AlertDialog(
                    onDismissRequest = { artistSkipPromptArtist = null },
                    title = { Text("Stop Playing Artist?") },
                    text = {
                        Text("You've skipped $promptArtist 4 times. Would you like to stop playing $promptArtist in this playlist or AI radio?")
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val artistToStop = artistSkipPromptArtist
                                artistSkipPromptArtist = null
                                if (!artistToStop.isNullOrBlank()) {
                                    val key = SongFeedback.normalize(artistToStop)
                                    blockedSessionArtists.add(key)
                                    musicQueueState.queue = musicQueueState.queue.filterNot {
                                        val cNorm = SongFeedback.normalize(it.channelName)
                                        cNorm.contains(key) || key.contains(cNorm)
                                    }
                                    musicQueueState.pending = musicQueueState.pending.filterNot {
                                        val aNorm = SongFeedback.normalize(it.artist)
                                        aNorm.contains(key) || key.contains(aNorm)
                                    }
                                    val active = activeVideo
                                    if (active != null) {
                                        val activeNorm = SongFeedback.normalize(active.channelName)
                                        if (activeNorm.contains(key) || key.contains(activeNorm)) {
                                            skipMusicTrackRef(1)
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFA243C))
                        ) {
                            Text("Stop Artist", color = Color.White)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { artistSkipPromptArtist = null }) {
                            Text("Keep Playing")
                        }
                    }
                )
            }

            if (showListenTogetherDialog) {
                ListenTogetherDialog(
                    manager = listenTogetherManager,
                    onDismiss = { showListenTogetherDialog = false }
                )
            }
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
                    if (isTvByConfig && (tab == AppTab.SHORTS || tab == AppTab.DOWNLOADS || tab == AppTab.MUSIC_DOWNLOADS)) {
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
            val musicIndex = tabs.indexOf(AppTab.MUSIC).coerceAtLeast(0)
            val podcastIndex = tabs.indexOf(AppTab.PODCASTS).coerceAtLeast(0)
            val downloadsIndex = tabs.indexOf(AppTab.DOWNLOADS).coerceAtLeast(0)
            val musicDownloadsIndex = tabs.indexOf(AppTab.MUSIC_DOWNLOADS).coerceAtLeast(0)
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



            // Auto-restore backup from Download/frontporch_full_backup.zip or frontporch_full_backup.json if database is currently empty
            LaunchedEffect(subscriptions.size) {
                if (subscriptions.isEmpty()) {
                    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val jsonFile = File(downloadsDir, "frontporch_full_backup.json")
                    val zipFile = File(downloadsDir, "frontporch_full_backup.zip")
                    val backupFile = if (zipFile.exists() && zipFile.canRead()) zipFile else jsonFile
                    if (backupFile.exists() && backupFile.canRead()) {
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                backupFile.inputStream().use { stream ->
                                    FrontPorchBackupManager.importBackupFromStream(
                                        applicationContext,
                                        database,
                                        subscriptionDao,
                                        playlistStore,
                                        stream
                                    ).getOrThrow()
                                }
                            }.onSuccess { summary ->
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        applicationContext,
                                        "Restored ${summary.channelsImported} channels, ${summary.playlistsImported} playlists & settings from backup",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                }
            }

            // Automatic update check on launch (disabled in F-Droid builds). Only a newer GitHub
            // release is surfaced; being up to date stays silent so startup isn't interrupted.
            var startupUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
            LaunchedEffect(Unit) {
                if (!BuildConfig.ENABLE_SELF_UPDATER) return@LaunchedEffect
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
            var lastActiveTabIndex by remember { mutableIntStateOf(currentTabIndex) }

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
                } else if (currentTabIndex != lastActiveTabIndex) {
                    if (activeVideo != null && !isPlayerMinimized) {
                        isPlayerMinimized = true
                        playerCollapseProgress = 1f
                    }
                }
                lastActiveTabIndex = currentTabIndex
            }

            val searchRepo = remember { YouTubeSearchRepository(app.apiHttpClient) }
            val podcastRepository = remember { ApplePodcastRepository(app.apiHttpClient, podcastDao) }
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
            var musicSearchQuery by rememberSaveable { mutableStateOf("") }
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

                // Clicking any tab while a player is expanded auto-collapses it to the mini player.
                if (activeVideo != null && !isPlayerMinimized) {
                    isPlayerMinimized = true
                    playerCollapseProgress = 1f
                }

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
                            context = applicationContext,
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
            stopPlaybackRef = { stopPlayback() }

            fun effectiveDislikedSongKeys(): Set<String> =
                userSettings.dislikedSongIds + sessionDislikedSongKeys

            // Once DataStore reports the persisted dislikes, the temporary session cache has
            // done its job and can be dropped (this also lets the Settings/feedback screen
            // remove a dislike and immediately re-enable the song).
            LaunchedEffect(userSettings.dislikedSongIds) {
                if (sessionDislikedSongKeys.isNotEmpty() &&
                    userSettings.dislikedSongIds.containsAll(sessionDislikedSongKeys)
                ) {
                    sessionDislikedSongKeys = emptySet()
                }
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

            // Keep the Car App Library surface screen in sync with whatever is playing here.
            // The head unit cannot read the online ExoPlayer through PlaybackSessionHolder, so
            // this bridge is the single source of truth for car-side video.
            LaunchedEffect(activeVideo) {
                CarVideoBridge.publish(
                    context.applicationContext,
                    activeVideo?.let { video ->
                        CarVideoInfo(
                            videoId = video.videoId,
                            title = video.title,
                            channelName = video.channelName,
                            startAtMs = video.startAtMs,
                            isPodcast = video.isPodcast,
                            localVideoPath = video.localVideoPath,
                            mediaUrl = video.mediaUrl,
                            description = video.description,
                            isCarInitiated = false
                        )
                    }
                )
            }

            // The car player asks the phone to pause before it starts its own stream.
            DisposableEffect(Unit) {
                val pausePhone: () -> Unit = {
                    PlaybackSessionHolder.setPlaying(false)
                    PlaybackSessionHolder.onPauseForExternalPlayback?.invoke()
                }
                CarVideoBridge.onPausePhonePlayback = pausePhone
                onDispose {
                    if (CarVideoBridge.onPausePhonePlayback === pausePhone) {
                        CarVideoBridge.onPausePhonePlayback = null
                    }
                }
            }

            suspend fun resolveYtmAudioStream(
                videoId: String,
                preferredAudioLanguage: String,
                musicQuality: MusicQuality
            ): String? = withContext(Dispatchers.IO) {
                runCatching {
                    val watchUrl = "https://music.youtube.com/watch?v=$videoId"
                    val streamInfo = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(org.schabi.newpipe.extractor.ServiceList.YouTube, watchUrl)
                    fun score(stream: org.schabi.newpipe.extractor.stream.AudioStream): Int =
                        io.tehred5pade.frontporch.player.AudioLanguageMatcher.score(
                            preferred = preferredAudioLanguage,
                            trackId = stream.audioTrackId,
                            trackName = stream.audioTrackName,
                            locale = stream.audioLocale,
                            isOriginalType = stream.audioTrackType ==
                                org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL
                        )
                    val candidates = streamInfo.audioStreams.filter { !it.content.isNullOrBlank() }
                    val bestScore = candidates.maxOfOrNull { score(it) } ?: return@runCatching null
                    selectMusicQualityCandidate(
                        candidates = candidates.filter { score(it) == bestScore },
                        quality = musicQuality,
                        bitrate = { it.averageBitrate }
                    )?.content
                }.getOrNull()
            }

            // Races NewPipe extraction against the direct player-request chain.
            // Sequential NewPipe-first made every unprefetched launch wait
            // seconds on StreamInfo.getInfo; the first non-null URL now wins
            // (preferring NewPipe when it lands within a short grace window).
            // Losers are cancelled, never awaited, so a hung resolver cannot
            // stall playback start.
            suspend fun resolveMusicAudioUrlFastest(videoId: String, quality: MusicQuality): Pair<String, String?>? {
                // Sequential single-extraction (see resolveMusicAudioSourceRaced):
                // one ANDROID player request, then NewPipe, then the full chain.
                io.tehred5pade.frontporch.ui.player.fetchAndroidStepAudioUrl(
                    app.apiHttpClient, videoId, "auto", quality, applicationContext
                )?.let { return it.url to it.userAgent }
                withTimeoutOrNull(15_000L) {
                    resolveYtmAudioStream(videoId, "auto", quality)
                }?.let { return it to null }
                return fetchFastYtmAudioUrl(
                    app.apiHttpClient, videoId, "auto", quality, applicationContext
                )?.let { it.url to it.userAgent }
            }

            // Same-title blocklist for AI radio: normalized title keys of every
            // song actually played (persisted history + this session), so a
            // title stays blocked across versions/covers for 50+ songs.
            fun blockedTitleKeySet(): Set<String> {
                val out = mutableSetOf<String>()
                out.addAll(userSettings.recentPlayedTitleKeys)
                synchronized(musicQueueState.playedTitleKeys) {
                    out.addAll(musicQueueState.playedTitleKeys)
                }
                userSettings.lastPlayedSongIds.forEach {
                    out.addAll(SongFeedback.titleKeyCandidates(it))
                }
                return out
            }

            fun isBlockedTitle(title: String, artist: String?): Boolean {
                val blocked = blockedTitleKeySet()
                if (blocked.isEmpty()) return false
                return SongFeedback.titleKeyCandidates(title, artist).any { it in blocked }
            }

            fun recordPlayedTitleKeys(title: String, artist: String?) {
                val keys = SongFeedback.titleKeyCandidates(title, artist)
                if (keys.isEmpty()) return
                musicQueueState.playedTitleKeys.addAll(keys)
                scope.launch(Dispatchers.IO) {
                    settingsRepository.recordPlayedTitleKeys(keys)
                }
            }

            fun playMusicMeta(meta: ActiveVideoMeta) {
                recordPlayedTitleKeys(meta.title, meta.channelName)
                activeVideo = meta
                playbackMode = PlaybackMode.NORMAL
                isOfflineVideoPlaying = false
            }

            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            fun openMusicSong(videoId: String, title: String, artist: String, thumbnailUrl: String?) {
                if (videoId.isBlank()) return

                val cachedMeta = musicQueueState.queue.firstOrNull { it.videoId == videoId }
                val cachedMediaUrl = cachedMeta?.mediaUrl
                val meta = ActiveVideoMeta(
                    videoId = videoId,
                    title = title,
                    channelName = artist,
                    isPodcast = true,
                    isMusicTrack = true,
                    artworkUrl = thumbnailUrl,
                    mediaUrl = cachedMediaUrl,
                    mediaUserAgent = cachedMeta?.mediaUserAgent
                )

                musicQueueState.queue = if (musicQueueState.queue.any { it.videoId == videoId }) {
                    musicQueueState.queue.map { if (it.videoId == videoId) it.copy(mediaUrl = cachedMediaUrl ?: it.mediaUrl) else it }
                } else {
                    musicQueueState.queue + meta
                }
                musicQueueState.index = musicQueueState.queue.indexOfFirst { it.videoId == videoId }

                // Start player UI immediately; PodcastPlayerOverlay resolves the stream when
                // mediaUrl is null (fast YT music URL first), avoiding an extra blocking hop.
                playMusicMeta(meta)
                isPlayerMinimized = false
                playerCollapseProgress = 0f
                podcastExpandTick++
                maybePrefetchAiRadioRef()
                prefetchNextMusicTrackRef()

                // While the activity is stopped Compose does not recompose, so the overlay never
                // sees the new videoId. Advance by swapping the live player's media directly and
                // refresh the notification metadata; the UI catches up when it comes back.
                val livePlayer = PlaybackSessionHolder.activeExoPlayer
                val standbyPlayer = PlaybackSessionHolder.standbyExoPlayer
                val standbyMatches = standbyPlayer != null &&
                    PlaybackSessionHolder.standbyVideoId == videoId &&
                    standbyPlayer.playbackState != androidx.media3.common.Player.STATE_IDLE &&
                    standbyPlayer.mediaItemCount > 0
                android.util.Log.d("FP_PLAYBACK", "openMusicSong id=$videoId fg=${PlaybackSessionHolder.isAppForeground} standbyMatch=$standbyMatches live=${livePlayer != null} cachedUrl=${cachedMediaUrl != null} idx=${musicQueueState.index}")
                if (!PlaybackSessionHolder.isAppForeground && standbyMatches && standbyPlayer != null) {
                    runCatching {
                        standbyPlayer.volume = 1f
                        PlaybackSessionHolder.clearStandbyPlayer(standbyPlayer)
                        PlaybackSessionHolder.attachOfflinePlayer(
                            context = applicationContext,
                            exoPlayer = standbyPlayer,
                            videoId = videoId,
                            title = title,
                            channelName = artist,
                            kind = PlaybackSessionHolder.PlaybackKind.MUSIC,
                            isLiked = SongFeedback.isLiked(
                                userSettings.likedSongIds,
                                title,
                                artist,
                                videoId
                            ),
                            hasPrevious = musicQueueState.index > 0,
                            hasNext = (musicQueueState.index + 1) in musicQueueState.queue.indices ||
                                musicQueueState.pending.isNotEmpty() ||
                                musicQueueState.isAiRadio
                        )
                        if (!standbyPlayer.isPlaying) {
                            standbyPlayer.play()
                        }
                        if (livePlayer != null && livePlayer !== standbyPlayer) {
                            runCatching { livePlayer.stop() }
                            runCatching { livePlayer.release() }
                        }
                    }
                } else if (!PlaybackSessionHolder.isAppForeground && livePlayer != null) {
                    scope.launch(Dispatchers.IO) {
                        val quality = applicationContext.currentMusicQuality(userSettings)
                        val resolvedBg = cachedMediaUrl?.let { it to cachedMeta?.mediaUserAgent }
                            ?: resolveMusicAudioUrlFastest(videoId, quality)
                        val url = resolvedBg?.first
                        val urlUserAgent = resolvedBg?.second
                        if (!url.isNullOrBlank()) {
                            withContext(Dispatchers.Main) {
                                val stillCurrent = activeVideo?.videoId == videoId
                                if (stillCurrent && PlaybackSessionHolder.activeExoPlayer === livePlayer) {
                                    runCatching {
                                        val bgItem = MediaItem.Builder()
                                            .setMediaId(videoId)
                                            .setUri(url)
                                            .build()
                                        if (!urlUserAgent.isNullOrBlank()) {
                                            val factory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                                                io.tehred5pade.frontporch.ui.player.createSmartHttpDataSourceFactory(
                                                    app.apiHttpClient ?: sharedMusicHttpClient, urlUserAgent
                                                )
                                            )
                                            livePlayer.setMediaSource(factory.createMediaSource(bgItem))
                                        } else {
                                            livePlayer.setMediaItem(bgItem)
                                        }
                                        // A reused player can still carry the previous
                                        // track's crossfade-out gain; start at full gain.
                                        livePlayer.volume = 1f
                                        livePlayer.prepare()
                                        livePlayer.play()
                                        PlaybackSessionHolder.updateNowPlaying(
                                            videoId = videoId,
                                            title = title,
                                            channelName = artist,
                                            kind = PlaybackSessionHolder.PlaybackKind.MUSIC,
                                            isLiked = SongFeedback.isLiked(
                                                userSettings.likedSongIds,
                                                title,
                                                artist,
                                                videoId
                                            ),
                                            hasPrevious = musicQueueState.index > 0,
                                            hasNext = (musicQueueState.index + 1) in musicQueueState.queue.indices ||
                                                musicQueueState.pending.isNotEmpty() ||
                                                musicQueueState.isAiRadio
                                        )
                                    }
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                if (activeVideo?.videoId == videoId) {
                                    skipMusicTrackRef(1)
                                }
                            }
                        }
                    }
                }
            }

            // Apple hi-res artwork is cosmetic, and its iTunes RTT sat on the
            // launch critical path of every AI track. Metas now return at once
            // with the YouTube thumbnail; the hi-res upgrade is backfilled in
            // the background by video id.
            fun backfillAppleArtwork(videoId: String, title: String, artist: String) {
                appScope.launch(Dispatchers.IO) {
                    val art = io.tehred5pade.frontporch.data.search.SongArtworkResolver.fetchAppleMusicArtwork(
                        okHttpClient = app.apiHttpClient,
                        title = title,
                        artist = artist
                    ) ?: return@launch
                    withContext(Dispatchers.Main) {
                        musicQueueState.queue = musicQueueState.queue.map {
                            if (it.videoId == videoId) it.copy(artworkUrl = art) else it
                        }
                        if (activeVideo?.videoId == videoId) {
                            activeVideo = activeVideo?.copy(artworkUrl = art)
                        }
                    }
                }
            }

            suspend fun resolveRadioTrack(track: RadioTrack): ActiveVideoMeta? {
                val knownId = track.resolvedVideoId.takeIf { it.isNotBlank() }
                if (knownId != null) {
                    backfillAppleArtwork(knownId, track.title, track.artist)
                    return ActiveVideoMeta(
                        videoId = knownId,
                        title = track.title,
                        channelName = track.artist,
                        isPodcast = true,
                        isMusicTrack = true,
                        artworkUrl = track.thumbnailUrl,
                        mediaUrl = null
                    )
                }

                // Generated suggestions have no id/artwork, so resolution depends entirely on
                // search. Retry with a plain "title artist" query and accept Shorts as audio
                // tracks before giving up on the suggestion.
                val queries = listOf(track.searchQuery.trim(), "${track.title} ${track.artist}".trim())
                    .filter { it.isNotBlank() }
                    .distinct()
                val artistKey = SongFeedback.normalize(track.artist)
                suspend fun pickVideo(query: String): YouTubeSearchResult.Video? {
                    val items = runCatching { searchRepo.searchFirstPage(query) }.getOrNull()?.items.orEmpty()
                    // Rank hits so AI radio moves on to a new song instead of replaying the
                    // same one in another form:
                    //  1. actually by the suggested artist (first hit is often a cover),
                    //  2. the plain studio recording over a live/acoustic/remix/… version,
                    //  3. original search order.
                    val videos = items.filterIsInstance<YouTubeSearchResult.Video>()
                    fun artistMatches(candidate: YouTubeSearchResult.Video): Boolean {
                        if (artistKey.isBlank()) return false
                        val channelKey = SongFeedback.normalize(candidate.channelName)
                        return channelKey == artistKey || channelKey.startsWith(artistKey) ||
                            SongFeedback.normalize(candidate.title).contains(artistKey)
                    }
                    val video = videos.withIndex()
                        .sortedWith(
                            compareByDescending<IndexedValue<YouTubeSearchResult.Video>> { if (artistMatches(it.value)) 1 else 0 }
                                .thenBy { if (SongFeedback.isVersionVariant(it.value.title)) 1 else 0 }
                                .thenBy { it.index }
                        )
                        .firstOrNull()?.value
                        ?: items.filterIsInstance<YouTubeSearchResult.Short>().firstOrNull()?.let { short ->
                            YouTubeSearchResult.Video(
                                id = short.id,
                                title = short.title,
                                channelName = short.channelTitle,
                                channelId = short.channelId,
                                durationText = "",
                                metaText = short.viewsText,
                                thumbnailUrl = short.thumbnailUrl
                            )
                        }
                    return video
                }

                // Race both queries: whichever answers first with a usable video
                // wins instead of waiting out a slow first query. The search
                // governor allows two permits, so both run concurrently.
                val video: YouTubeSearchResult.Video? = if (queries.size == 1) {
                    pickVideo(queries.first())
                } else {
                    val first = appScope.async(Dispatchers.IO) { pickVideo(queries[0]) }
                    val second = appScope.async(Dispatchers.IO) { pickVideo(queries[1]) }
                    try {
                        val (secondWon, firstVideo) = select {
                            first.onAwait { false to it }
                            second.onAwait { true to it }
                        }
                        firstVideo ?: if (secondWon) first.await() else second.await()
                    } finally {
                        first.cancel()
                        second.cancel()
                    }
                }
                if (video == null) return null

                // Label the meta with the video actually found, not the suggestion.
                // Stamping the suggestion title hid the real song from every later
                // dedupe check (a live version of an already-queued song slipped
                // through as a "new" suggestion), and mislabelled what was playing.
                backfillAppleArtwork(video.id, track.title, track.artist)
                return ActiveVideoMeta(
                    videoId = video.id,
                    title = video.title.ifBlank { track.title },
                    channelName = video.channelName.ifBlank { track.artist },
                    isPodcast = true,
                    isMusicTrack = true,
                    artworkUrl = video.thumbnailUrl.ifBlank { null } ?: track.thumbnailUrl,
                    mediaUrl = null
                )
            }

            // Fetches AI suggestions and stores them as unresolved pending tracks.
            suspend fun generateFallbackRadioTracks(
                disliked: Set<String>,
                // Song-title keys (see SongFeedback.songTitleKey) already in the
                // queue/pending: the same song by a different singer is a repeat.
                existingTitleKeys: MutableSet<String>,
                targetCount: Int = 15
            ): List<RadioTrack> {
                val candidates = mutableListOf<RadioTrack>()

                val tasteSignals = mutableListOf<String>()
                // Clean readable titles only: raw liked entries are storage keys
                // ("title artist|yt:VIDEOID") that make useless search queries.
                tasteSignals.addAll(SongFeedback.promptText(userSettings.likedSongIds))
                tasteSignals.addAll(SongFeedback.promptText(userSettings.lastPlayedSongIds.toSet()))
                musicQueueState.queue.forEach { meta ->
                    if (meta.channelName.isNotBlank()) tasteSignals.add("${meta.title} ${meta.channelName}")
                }
                if (tasteSignals.isEmpty()) {
                    tasteSignals.addAll(listOf("top hits official audio", "popular music", "rock official audio", "pop music"))
                }

                // Genre-following replacements: draw from the charts of genres
                // whose songs match artists already in this station (queue /
                // liked), so regenerated tracks stay in the station's genre
                // instead of drifting to generic chart hits. Same-title
                // blocking is shared via existingTitleKeys.
                run {
                    val wantedArtists = (musicQueueState.queue.map { SongFeedback.normalize(it.channelName) } +
                        SongFeedback.promptText(userSettings.likedSongIds).map { SongFeedback.normalize(it) })
                        .filter { it.isNotBlank() }.toSet()
                    if (wantedArtists.isNotEmpty()) {
                        val followGenres = userSettings.musicGenres.mapNotNull { genre ->
                            val chart = iTunesGenreRepository.getPreloadedSongsForGenre(genre)
                            val hits = chart.count { track ->
                                val a = SongFeedback.normalize(track.artist)
                                a.isNotBlank() && wantedArtists.any { it == a || a.contains(it) || it.contains(a) }
                            }
                            if (hits > 0) genre to hits else null
                        }.sortedByDescending { it.second }.take(3).map { it.first }
                        for (genre in followGenres) {
                            if (candidates.size >= targetCount) break
                            val chart = iTunesGenreRepository.getSongsForGenre(app.apiHttpClient, genre, 50)
                            android.util.Log.d("FP_PLAYBACK", "fallback genre='$genre' chart=${chart.size}")
                            for (track in chart.shuffled()) {
                                if (candidates.size >= targetCount) break
                                if (SongFeedback.isDisliked(disliked, track.title, track.artist, track.resolvedVideoId)) continue
                                val keys = SongFeedback.titleKeyCandidates(track.title, track.artist)
                                if (keys.any { it in existingTitleKeys }) continue
                                existingTitleKeys.addAll(keys)
                                candidates.add(track)
                            }
                        }
                    }
                }

                val seedsToTry = tasteSignals.shuffled().take(4)
                for (seed in seedsToTry) {
                    if (candidates.size >= targetCount) break
                    val page = runCatching { searchRepo.searchFirstPage("$seed official audio") }.getOrNull() ?: continue
                    for (item in page.items) {
                        if (candidates.size >= targetCount) break
                        if (item !is YouTubeSearchResult.Video) continue
                        val songKeys = SongFeedback.titleKeyCandidates(item.title, item.channelName)
                        if (SongFeedback.isDisliked(disliked, item.title, item.channelName, item.id)) continue
                        if (songKeys.any { it in existingTitleKeys }) continue
                        existingTitleKeys.addAll(songKeys)
                        candidates.add(
                            RadioTrack(
                                title = item.title,
                                artist = item.channelName,
                                reason = "AI Radio Station",
                                searchQuery = "${item.title} ${item.channelName}",
                                thumbnailUrl = item.thumbnailUrl,
                                videoId = item.id
                            )
                        )
                    }
                }

                if (candidates.isEmpty() && musicQueueState.queue.isNotEmpty()) {
                    val nonDisliked = musicQueueState.queue.filterNot {
                        SongFeedback.isDisliked(disliked, it.title, it.channelName, it.videoId)
                    }
                    for (meta in nonDisliked.shuffled()) {
                        if (candidates.size >= targetCount) break
                        val queuedKeys = SongFeedback.titleKeyCandidates(meta.title, meta.channelName)
                        if (queuedKeys.any { it in existingTitleKeys }) continue
                        existingTitleKeys.addAll(queuedKeys)
                        candidates.add(
                            RadioTrack(
                                title = meta.title,
                                artist = meta.channelName,
                                reason = "AI Radio Station",
                                searchQuery = "${meta.title} ${meta.channelName}",
                                thumbnailUrl = meta.artworkUrl,
                                videoId = meta.videoId
                            )
                        )
                    }
                }

                return candidates
            }

            // Fetches AI suggestions and stores them as unresolved pending tracks.
            // Actual YouTube search/stream resolution happens on-demand for the next track only.
            suspend fun refillAiRadioQueue(targetCount: Int = 20): Int {
                val apiKey = userSettings.geminiApiKey.orEmpty().trim()
                val disliked = effectiveDislikedSongKeys()

                // Dedupe by underlying song (title only), not title+artist:
                // the same song sung by a different singer is still a repeat.
                val existingTitleKeys = mutableSetOf<String>().apply {
                    musicQueueState.queue.forEach { meta ->
                        addAll(SongFeedback.titleKeyCandidates(meta.title, meta.channelName))
                    }
                    musicQueueState.pending.forEach { track ->
                        addAll(SongFeedback.titleKeyCandidates(track.title, track.artist))
                    }
                    // Hard-filter recently played songs (persisted across sessions), not just
                    // naming them in the prompt: the model ignores "do not suggest" often
                    // enough that radio looped back to versions of the last song. The
                    // fallback generator below shares this set, so it is filtered too.
                    // Stored entries are bare titles (often "Artist - Title"), whose
                    // no-artist key never equals the resolved song key, so every
                    // candidate form of each played entry must be blocked.
                    userSettings.lastPlayedSongIds.forEach { played ->
                        addAll(SongFeedback.titleKeyCandidates(played))
                    }
                    // Persisted + session played-title history (50+ songs back).
                    addAll(blockedTitleKeySet())
                }

                val recent = (userSettings.lastPlayedSongIds +
                    blockedTitleKeySet() +
                    musicQueueState.queue.map { "${it.title} ${it.channelName}".trim() } +
                    musicQueueState.pending.map { "${it.title} ${it.artist}".trim() }).toSet()

                if (apiKey.isNotBlank()) {
                    val result = GeminiRadioService.generateRadioStation(
                        okHttpClient = app.apiHttpClient,
                        apiKey = apiKey,
                        likedSongs = userSettings.likedSongIds,
                        // Video-id keys are for matching only; keep the prompt readable.
                        dislikedSongs = SongFeedback.promptText(disliked),
                        recentSongs = recent,
                        count = targetCount
                    )

                    val fresh = result.getOrNull().orEmpty()
                        .filter { t ->
                            val keys = SongFeedback.titleKeyCandidates(t.title, t.artist)
                            !SongFeedback.isDisliked(disliked, t.title, t.artist, t.videoId) &&
                                (keys.isEmpty() ||
                                    (keys.none { it in existingTitleKeys } &&
                                        existingTitleKeys.addAll(keys)))
                        }

                    android.util.Log.d("FP_PLAYBACK", "refill gemini success=${result.isSuccess} err=${result.exceptionOrNull()?.message} fresh=${fresh.size}")
                    if (result.isSuccess && fresh.isNotEmpty()) {
                        settingsRepository.incrementGeminiApiUsage()
                        withContext(Dispatchers.Main) {
                            musicQueueState.pending = musicQueueState.pending + fresh
                        }
                        return fresh.size
                    }
                }

                // Fallback for AI Radio when Gemini is missing, fails, or returns no new tracks:
                val fallback = generateFallbackRadioTracks(disliked, existingTitleKeys, targetCount)
                android.util.Log.d("FP_PLAYBACK", "refill fallback size=${fallback.size}")
                if (fallback.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        musicQueueState.pending = musicQueueState.pending + fallback
                    }
                    return fallback.size
                }

                return 0
            }

            // Resolves the next pending suggestion into the playable queue (one track).
            suspend fun resolveNextPendingTrack(): ActiveVideoMeta? {
                while (musicQueueState.pending.isNotEmpty()) {
                    val next = musicQueueState.pending.first()
                    android.util.Log.d("FP_PLAYBACK", "resolveLoop next='${next.title}' by '${next.artist}' pendLeft=${musicQueueState.pending.size} q=${musicQueueState.queue.size}")
                    withContext(Dispatchers.Main) {
                        musicQueueState.pending = musicQueueState.pending.drop(1)
                    }
                    // The user may have disliked this suggestion while it sat in the queue.
                    if (SongFeedback.isDisliked(effectiveDislikedSongKeys(), next.title, next.artist, next.videoId)) {
                        continue
                    }
                    val meta = resolveRadioTrack(next)
                    android.util.Log.d("FP_PLAYBACK", "resolveLoop meta=${meta?.videoId} title='${meta?.title}'")
                    if (meta == null) continue
                    if (SongFeedback.isDisliked(effectiveDislikedSongKeys(), meta.title, meta.channelName, meta.videoId)) {
                        continue
                    }
                    val existingIds = musicQueueState.queue.map { it.videoId }.toHashSet()
                    if (!existingIds.add(meta.videoId)) continue
                    // A different video of a song already in the queue (a cover
                    // by another singer) is still the same song: skip it.
                    val metaTitleKeys = SongFeedback.titleKeyCandidates(meta.title, meta.channelName)
                    val existingTitleKeys = mutableSetOf<String>().apply {
                        musicQueueState.queue.forEach {
                            addAll(SongFeedback.titleKeyCandidates(it.title, it.channelName))
                        }
                    }
                    if (metaTitleKeys.any { it in existingTitleKeys }) continue
                    // The suggestion was new, but search may have resolved it to a version
                    // of a recently played song; that is still the same song, so move on.
                    if (isBlockedTitle(meta.title, meta.channelName)) {
                        android.util.Log.d("FP_PLAYBACK", "resolveLoop BLOCKED title='${meta.title}' by '${meta.channelName}'")
                        continue
                    }
                    withContext(Dispatchers.Main) {
                        val ids = musicQueueState.queue.map { it.videoId }.toHashSet()
                        val titleKeys = mutableSetOf<String>().apply {
                            musicQueueState.queue.forEach {
                                addAll(SongFeedback.titleKeyCandidates(it.title, it.channelName))
                            }
                        }
                        if (ids.add(meta.videoId) &&
                            metaTitleKeys.none { it in titleKeys }
                        ) {
                            android.util.Log.d("FP_PLAYBACK", "resolveLoop appended=${meta.videoId} qWas=${musicQueueState.queue.size}")
                            musicQueueState.queue = musicQueueState.queue + meta
                        } else {
                            android.util.Log.d("FP_PLAYBACK", "resolveLoop appendSkippedRace id=${meta.videoId}")
                        }
                    }
                    return meta
                }
                return null
            }

            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            fun warmMusicStream(meta: ActiveVideoMeta, buildStandby: Boolean) {
                val videoId = meta.videoId
                if (videoId.isBlank()) return
                if (!buildStandby && !meta.mediaUrl.isNullOrBlank()) return
                if (buildStandby && !meta.mediaUrl.isNullOrBlank() &&
                    PlaybackSessionHolder.standbyVideoId == videoId
                ) {
                    return
                }
                if (!musicQueueState.streamWarmInFlight.add(videoId)) return
                appScope.launch(Dispatchers.IO) {
                    try {
                        val quality = applicationContext.currentMusicQuality(userSettings)
                        val knownMeta = musicQueueState.queue.firstOrNull { it.videoId == videoId }
                        val resolved = knownMeta?.mediaUrl?.takeIf { !it.isNullOrBlank() }
                            ?.let { it to knownMeta.mediaUserAgent }
                            ?: resolveMusicAudioUrlFastest(videoId, quality)
                        val url = resolved?.first
                        val urlUserAgent = resolved?.second
                        if (!url.isNullOrBlank()) {
                            withContext(Dispatchers.Main) {
                                musicQueueState.queue = musicQueueState.queue.map {
                                    if (it.videoId == videoId && it.mediaUrl.isNullOrBlank()) it.copy(mediaUrl = url, mediaUserAgent = urlUserAgent) else it
                                }
                                if (activeVideo?.videoId == videoId && activeVideo?.mediaUrl.isNullOrBlank()) {
                                    activeVideo = activeVideo?.copy(mediaUrl = url, mediaUserAgent = urlUserAgent)
                                }

                                if (buildStandby && PlaybackSessionHolder.standbyVideoId != videoId) {
                                    runCatching {
                                        PlaybackSessionHolder.standbyExoPlayer?.release()
                                        val standby = buildMusicastExoPlayer(
                                            context = applicationContext,
                                            okHttpClient = app.apiHttpClient ?: sharedMusicHttpClient,
                                            loadControl = preloadLoadControl,
                                            handleAudioFocus = true,
                                            audioOnly = true
                                        )
                                        // Background auto-advance adopts this standby
                                        // while the overlay is stopped and cannot
                                        // install its listener there; without an
                                        // ENDED listener here playback would stop
                                        // silently at the end of this track.
                                        if (PlaybackSessionHolder.tryMarkPlayerWithMainListener(standby)) {
                                            var standbyErrorSkips = 0
                                            standby.addListener(object : androidx.media3.common.Player.Listener {
                                                override fun onPlaybackStateChanged(playbackState: Int) {
                                                    if (playbackState == androidx.media3.common.Player.STATE_READY) {
                                                        standbyErrorSkips = 0
                                                    }
                                                    if (playbackState == androidx.media3.common.Player.STATE_ENDED &&
                                                        PlaybackSessionHolder.nowPlaying.value?.videoId == videoId
                                                    ) {
                                                        android.util.Log.d("FP_PLAYBACK", "standby ENDED skip id=$videoId")
                                                        skipMusicTrackRef(1)
                                                    }
                                                }

                                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                                    if (error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
                                                        invalidatePlayerSession()
                                                    }
                                                    if (standbyErrorSkips < 3 &&
                                                        PlaybackSessionHolder.nowPlaying.value?.videoId == videoId
                                                    ) {
                                                        standbyErrorSkips++
                                                        android.util.Log.d("FP_PLAYBACK", "standby ERROR skip id=$videoId err=${error.errorCodeName} n=$standbyErrorSkips")
                                                        skipMusicTrackRef(1)
                                                    }
                                                }
                                            })
                                        }
                                        val standbyItem = MediaItem.Builder().setMediaId(videoId).setUri(Uri.parse(url)).build()
                                        if (!urlUserAgent.isNullOrBlank()) {
                                            val factory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                                                io.tehred5pade.frontporch.ui.player.createSmartHttpDataSourceFactory(
                                                    app.apiHttpClient ?: sharedMusicHttpClient, urlUserAgent
                                                )
                                            )
                                            standby.setMediaSource(factory.createMediaSource(standbyItem))
                                        } else {
                                            standby.setMediaItem(standbyItem)
                                        }
                                        standby.prepare()
                                        PlaybackSessionHolder.setStandbyPlayer(standby, videoId)
                                    }
                                }
                            }
                        }
                    } finally {
                        musicQueueState.streamWarmInFlight.remove(videoId)
                    }
                }
            }

            fun prefetchNextMusicTrack() {
                val currentIndex = when {
                    musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                    else -> activeVideo?.videoId?.let { id -> musicQueueState.queue.indexOfFirst { it.videoId == id } } ?: -1
                }
                val next = musicQueueState.queue.getOrNull(currentIndex + 1) ?: return
                warmMusicStream(next, buildStandby = true)
                // Warm the stream URL of the track after next too (no standby
                // player for it): rapid skips then land on tracks whose search
                // AND stream resolution already finished in the background,
                // instead of stalling on extractor work at launch time.
                musicQueueState.queue.getOrNull(currentIndex + 2)?.let {
                    warmMusicStream(it, buildStandby = false)
                }
            }
            prefetchNextMusicTrackRef = { prefetchNextMusicTrack() }

            // Ensure the next track is resolved into the queue (from pending tracks/suggestions) and prefetched.
            fun ensureNextTrackReady() {
                val currentIndex = when {
                    musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                    else -> activeVideo?.videoId?.let { id -> musicQueueState.queue.indexOfFirst { it.videoId == id } } ?: 0
                }
                val hasNextResolved = currentIndex + 1 in musicQueueState.queue.indices

                // Refill Gemini suggestions in background when pending is getting low for AI radio.
                if (musicQueueState.isAiRadio && !musicQueueState.resolvingNext && musicQueueState.pending.size <= 3) {
                    musicQueueState.resolvingNext = true
                    appScope.launch(Dispatchers.IO) {
                        try {
                            refillAiRadioQueue(targetCount = 20)
                        } finally {
                            withContext(Dispatchers.Main) {
                                musicQueueState.resolvingNext = false
                                val pending = musicQueueState.pendingSkipDelta
                                if (pending != null) {
                                    musicQueueState.pendingSkipDelta = null
                                    skipMusicTrackRef(pending)
                                } else {
                                    ensureNextTrackReady()
                                }
                            }
                        }
                    }
                }

                if (hasNextResolved) {
                    prefetchNextMusicTrack()
                    // Keep TWO tracks resolved ahead for AI radio: with only one
                    // ready, rapid skips stall on search + stream resolution.
                    // Two deep hides that latency behind the current track.
                    val aheadResolved = (musicQueueState.queue.lastIndex - currentIndex).coerceAtLeast(0)
                    if (aheadResolved >= 2 || musicQueueState.pending.isEmpty() ||
                        musicQueueState.resolvingTrack || !musicQueueState.isAiRadio
                    ) {
                        return
                    }
                }

                // Resolve exactly one pending track into the queue so Next is instant.
                if (musicQueueState.resolvingTrack || musicQueueState.pending.isEmpty()) return
                musicQueueState.resolvingTrack = true
                appScope.launch(Dispatchers.IO) {
                    try {
                        resolveNextPendingTrack()
                    } finally {
                        withContext(Dispatchers.Main) {
                            musicQueueState.resolvingTrack = false
                            prefetchNextMusicTrack()
                            val pending = musicQueueState.pendingSkipDelta
                            android.util.Log.d("FP_PLAYBACK", "ensureFinally pendingSkip=$pending q=${musicQueueState.queue.size} pend=${musicQueueState.pending.size}")
                            if (pending != null) {
                                musicQueueState.pendingSkipDelta = null
                                skipMusicTrackRef(pending)
                            } else {
                                // Keep one more resolved ahead if possible.
                                val idx = when {
                                    musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                                    else -> activeVideo?.videoId?.let { id -> musicQueueState.queue.indexOfFirst { it.videoId == id } } ?: 0
                                }
                                if (idx + 2 !in musicQueueState.queue.indices && musicQueueState.pending.isNotEmpty()) {
                                    ensureNextTrackReady()
                                }
                            }
                        }
                    }
                }
            }

            fun maybePrefetchAiRadio() {
                ensureNextTrackReady()
            }
            maybePrefetchAiRadioRef = { maybePrefetchAiRadio() }

            fun skipMusicTrack(delta: Int) {
                android.util.Log.d("FP_PLAYBACK", "skipMusicTrack delta=$delta idx=${musicQueueState.index} q=${musicQueueState.queue.size} pend=${musicQueueState.pending.size} resolvingTrack=${musicQueueState.resolvingTrack} resolvingNext=${musicQueueState.resolvingNext} ai=${musicQueueState.isAiRadio} active=${activeVideo?.videoId}")
                if (musicQueueState.queue.isEmpty() && musicQueueState.pending.isEmpty() && !musicQueueState.resolvingTrack && !musicQueueState.resolvingNext) {
                    if (musicQueueState.isAiRadio) {
                        musicQueueState.resolvingNext = true
                        scope.launch(Dispatchers.IO) {
                            try {
                                refillAiRadioQueue(targetCount = 20)
                            } finally {
                                withContext(Dispatchers.Main) {
                                    musicQueueState.resolvingNext = false
                                    val p = musicQueueState.pendingSkipDelta ?: delta
                                    musicQueueState.pendingSkipDelta = null
                                    skipMusicTrackRef(p)
                                }
                            }
                        }
                        return
                    } else {
                        Toast.makeText(context, "No tracks in queue", Toast.LENGTH_SHORT).show()
                        return
                    }
                }

                // Drop any tracks that were disliked after they entered the queue (for example
                // from Settings) before picking the next one.
                val dislikedNow = effectiveDislikedSongKeys()
                if (dislikedNow.isNotEmpty()) {
                    val keptQueue = musicQueueState.queue.filterNot {
                        SongFeedback.isDisliked(dislikedNow, it.title, it.channelName, it.videoId)
                    }
                    if (keptQueue.size != musicQueueState.queue.size) {
                        musicQueueState.queue = keptQueue
                        musicQueueState.pending = musicQueueState.pending.filterNot {
                            SongFeedback.isDisliked(dislikedNow, it.title, it.artist, it.videoId)
                        }
                        val activeId = activeVideo?.videoId
                        musicQueueState.index = if (activeId.isNullOrBlank()) {
                            -1
                        } else {
                            keptQueue.indexOfFirst { it.videoId == activeId }
                        }
                    }
                }

                // Tracking 4 skips for an artist in AI Radio or Playlist
                if (delta > 0 && (musicQueueState.isAiRadio || userSettings.lastPlayedSourceType == "playlist")) {
                    val curIdx = when {
                        musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                        else -> {
                            val activeId = activeVideo?.videoId
                            if (!activeId.isNullOrBlank()) musicQueueState.queue.indexOfFirst { it.videoId == activeId } else -1
                        }
                    }
                    val currentTrack = if (curIdx >= 0) musicQueueState.queue.getOrNull(curIdx) else null
                    if (currentTrack != null) {
                        val artistName = currentTrack.channelName
                        val artistKey = SongFeedback.normalize(artistName)
                        if (artistKey.isNotBlank() && !hasEverLikedArtist(userSettings.likedSongIds, artistName)) {
                            val count = (artistSkipCounts[artistKey] ?: 0) + 1
                            artistSkipCounts[artistKey] = count
                            if (count == 4 && !blockedSessionArtists.contains(artistKey)) {
                                artistSkipPromptArtist = artistName
                            }
                        }
                    }
                }

                // Drop any tracks by blocked session artists
                if (blockedSessionArtists.isNotEmpty()) {
                    val keptQueue = musicQueueState.queue.filterNot { item ->
                        val cNorm = SongFeedback.normalize(item.channelName)
                        blockedSessionArtists.any { key -> cNorm.contains(key) || key.contains(cNorm) }
                    }
                    if (keptQueue.size != musicQueueState.queue.size) {
                        musicQueueState.queue = keptQueue
                        musicQueueState.pending = musicQueueState.pending.filterNot { item ->
                            val aNorm = SongFeedback.normalize(item.artist)
                            blockedSessionArtists.any { key -> aNorm.contains(key) || key.contains(aNorm) }
                        }
                        val activeId = activeVideo?.videoId
                        musicQueueState.index = if (activeId.isNullOrBlank()) {
                            -1
                        } else {
                            keptQueue.indexOfFirst { it.videoId == activeId }
                        }
                    }
                }

                val currentIndex = when {
                    musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                    else -> {
                        val activeId = activeVideo?.videoId
                        val byId = if (!activeId.isNullOrBlank()) musicQueueState.queue.indexOfFirst { it.videoId == activeId } else -1
                        if (byId >= 0) byId else 0
                    }
                }
                val target = currentIndex + delta

                // Move within the already-resolved queue (no wrap for AI radio).
                if (target in musicQueueState.queue.indices) {
                    val meta = musicQueueState.queue[target]
                    musicQueueState.index = target
                    openMusicSong(meta.videoId, meta.title, meta.channelName, meta.artworkUrl)
                    if (delta > 0) maybePrefetchAiRadio()
                    return
                }

                // Before first track: in AI radio, loop to start of queue
                if (target < 0) {
                    if (musicQueueState.isAiRadio && musicQueueState.queue.isNotEmpty()) {
                        musicQueueState.index = 0
                        val meta = musicQueueState.queue[0]
                        openMusicSong(meta.videoId, meta.title, meta.channelName, meta.artworkUrl)
                    } else {
                        Toast.makeText(context, "Start of queue", Toast.LENGTH_SHORT).show()
                    }
                    return
                }

                // Past end of resolved queue: if pending tracks exist (for playlists, genres, continue listening, or AI radio),
                // resolve the next pending track on demand.
                if (musicQueueState.pending.isNotEmpty()) {
                    if (musicQueueState.resolvingTrack) {
                        android.util.Log.d("FP_PLAYBACK", "skipMusicTrack past-end but resolvingTrack -> pendingSkipDelta=$delta")
                        musicQueueState.pendingSkipDelta = delta
                        return
                    }
                    musicQueueState.resolvingTrack = true
                    android.util.Log.d("FP_PLAYBACK", "skipMusicTrack past-end launching resolve delta=$delta")
                    appScope.launch(Dispatchers.IO) {
                        val meta = try {
                            resolveNextPendingTrack()
                        } finally {
                            withContext(Dispatchers.Main) { musicQueueState.resolvingTrack = false }
                        }
                        withContext(Dispatchers.Main) {
                            val nextMeta = meta ?: musicQueueState.queue.getOrNull(currentIndex + 1)
                            if (nextMeta != null) {
                                val nextIndex = musicQueueState.queue.indexOfFirst { it.videoId == nextMeta.videoId }
                                    .takeIf { it >= 0 } ?: (currentIndex + 1).coerceAtMost(musicQueueState.queue.lastIndex)
                                if (nextIndex in musicQueueState.queue.indices) {
                                    musicQueueState.index = nextIndex
                                    openMusicSong(
                                        musicQueueState.queue[nextIndex].videoId,
                                        musicQueueState.queue[nextIndex].title,
                                        musicQueueState.queue[nextIndex].channelName,
                                        musicQueueState.queue[nextIndex].artworkUrl
                                    )
                                    musicQueueState.pendingSkipDelta = null
                                    ensureNextTrackReady()
                                    return@withContext
                                }
                            }
                            if (musicQueueState.isAiRadio) {
                                musicQueueState.pendingSkipDelta = delta
                                ensureNextTrackReady()
                            } else if (musicQueueState.pending.isEmpty() && !musicQueueState.resolvingNext) {
                                musicQueueState.pendingSkipDelta = null
                                Toast.makeText(context, "End of queue", Toast.LENGTH_SHORT).show()
                            } else {
                                // Suggestions may still be loading; retry when ready.
                                musicQueueState.pendingSkipDelta = delta
                                ensureNextTrackReady()
                            }
                        }
                    }
                    return
                }

                // Past end of queue with no pending tracks: non-AI radio queues stop here.
                if (!musicQueueState.isAiRadio) {
                    Toast.makeText(context, "End of queue", Toast.LENGTH_SHORT).show()
                    return
                }

                // No pending suggestions: fetch suggestions then auto-skip when ready.
                if (musicQueueState.resolvingNext) {
                    musicQueueState.pendingSkipDelta = delta
                    return
                }
                musicQueueState.pendingSkipDelta = delta
                musicQueueState.resolvingNext = true
                appScope.launch(Dispatchers.IO) {
                    val added = try {
                        refillAiRadioQueue(targetCount = 20)
                    } finally {
                        withContext(Dispatchers.Main) { musicQueueState.resolvingNext = false }
                    }
                    withContext(Dispatchers.Main) {
                        if (added <= 0 && musicQueueState.pending.isEmpty() && currentIndex + 1 !in musicQueueState.queue.indices) {
                            val disliked = effectiveDislikedSongKeys()
                            val recyclable = musicQueueState.queue.filterNot {
                                SongFeedback.isDisliked(disliked, it.title, it.channelName, it.videoId) ||
                                    it.videoId == activeVideo?.videoId ||
                                    isBlockedTitle(it.title, it.channelName)
                            }
                            // Last resort only: if every queued song is inside the
                            // blocked window, replay the least-recently heard one
                            // rather than stalling playback entirely.
                            val pickPool = recyclable.ifEmpty {
                                musicQueueState.queue.filterNot {
                                    SongFeedback.isDisliked(disliked, it.title, it.channelName, it.videoId) ||
                                        it.videoId == activeVideo?.videoId
                                }
                            }
                            if (pickPool.isNotEmpty()) {
                                // Least-recently heard first (farthest behind the
                                // playhead) instead of a random pick that can
                                // re-deal the just-played song.
                                val pick = pickPool.maxByOrNull {
                                    kotlin.math.abs(
                                        musicQueueState.queue.indexOfFirst { q -> q.videoId == it.videoId } - currentIndex
                                    )
                                } ?: pickPool.first()
                                val pIndex = musicQueueState.queue.indexOfFirst { it.videoId == pick.videoId }.coerceAtLeast(0)
                                musicQueueState.index = pIndex
                                openMusicSong(pick.videoId, pick.title, pick.channelName, pick.artworkUrl)
                                musicQueueState.pendingSkipDelta = null
                                return@withContext
                            }
                        }
                        val pending = musicQueueState.pendingSkipDelta
                        if (pending != null) {
                            musicQueueState.pendingSkipDelta = null
                            skipMusicTrackRef(pending)
                        } else {
                            ensureNextTrackReady()
                        }
                    }
                }
            }
            skipMusicTrackRef = { delta -> skipMusicTrack(delta) }

            fun playDownloadedMusicQueue(tracks: List<DownloadedVideoEntity>, startIndex: Int = 0) {
                if (tracks.isEmpty()) return
                val clampedIndex = startIndex.coerceIn(0, tracks.lastIndex)
                val metas = tracks.map { track ->
                    val artwork = track.localThumbnailPath?.let { File(it) }?.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }
                        ?: "https://i.ytimg.com/vi/${track.videoId}/hqdefault.jpg"
                    ActiveVideoMeta(
                        videoId = track.videoId,
                        title = track.title,
                        channelName = track.channelName,
                        localVideoPath = track.localVideoPath,
                        isPodcast = true,
                        isMusicTrack = true,
                        artworkUrl = artwork
                    )
                }
                musicQueueState.queue = metas
                musicQueueState.index = clampedIndex
                musicQueueState.isAiRadio = false
                musicQueueState.pending = emptyList()
                musicQueueState.pendingSkipDelta = null
                musicQueueState.resolvingNext = false
                musicQueueState.resolvingTrack = false

                val selectedMeta = metas[clampedIndex]
                if (activeVideo != null) stopPlayback()
                playMusicMeta(selectedMeta)
                isPlayerMinimized = false
                playerCollapseProgress = 0f
                podcastExpandTick++
            }

            // Normal music queue (playlist/genre/continue listening) - no Gemini refill.
            fun playNormalMusicQueue(tracks: List<RadioTrack>, startIndex: Int = 0) {
                if (tracks.isEmpty()) return
                scope.launch(Dispatchers.IO) {
                    val disliked = effectiveDislikedSongKeys()
                    val allowed = tracks.filterNot {
                        SongFeedback.isDisliked(disliked, it.title, it.artist, it.resolvedVideoId.ifBlank { it.videoId.orEmpty() })
                    }
                    if (allowed.isEmpty()) return@launch
                    val startTrack = allowed.getOrNull(startIndex.coerceIn(0, allowed.lastIndex)) ?: allowed.first()
                    val firstMeta = resolveRadioTrack(startTrack) ?: return@launch
                    val startIdx = allowed.indexOf(startTrack).takeIf { it >= 0 } ?: 0
                    val remaining = (if (startIdx < allowed.lastIndex) {
                        allowed.drop(startIdx + 1) + allowed.take(startIdx)
                    } else {
                        allowed.take(startIdx)
                    }).distinctBy { track ->
                        // Source lists (charts / continue-listening) can contain
                        // the same song several times; each duplicate burned a
                        // resolve cycle and drained the pending queue without
                        // growing the playable queue, ending playback early.
                        val knownTrackId = track.resolvedVideoId
                        if (knownTrackId.isNotBlank()) {
                            "id:$knownTrackId"
                        } else {
                            SongFeedback.songTitleKey(track.title, track.artist)
                        }
                    }.filter { track ->
                        val knownTrackId = track.resolvedVideoId
                        knownTrackId.isBlank() || knownTrackId != firstMeta.videoId
                    }

                    withContext(Dispatchers.Main) {
                        musicQueueState.queue = listOf(firstMeta)
                        musicQueueState.index = 0
                        musicQueueState.isAiRadio = false
                        musicQueueState.pending = remaining
                        musicQueueState.pendingSkipDelta = null
                        musicQueueState.resolvingNext = false
                        musicQueueState.resolvingTrack = false
                        openMusicSong(firstMeta.videoId, firstMeta.title, firstMeta.channelName, firstMeta.artworkUrl)
                        prefetchNextMusicTrackRef()
                    }
                }
            }

            // AI Radio: ask Gemini first so the station opens with an AI pick rather than the
            // local Continue Listening seed. The seed is only a fallback when Gemini is
            // unavailable or returns nothing playable. Only one suggestion is resolved ahead.
            fun playMusicRadioQueue(tracks: List<RadioTrack>) {
                if (tracks.isEmpty()) return
                scope.launch(Dispatchers.IO) {
                    val disliked = effectiveDislikedSongKeys()

                    // Start from a clean station so the prompt is not biased by a previous queue.
                    withContext(Dispatchers.Main) {
                        musicQueueState.queue = emptyList()
                        musicQueueState.index = -1
                        musicQueueState.pending = emptyList()
                        musicQueueState.pendingSkipDelta = null
                        musicQueueState.resolvingNext = true
                        musicQueueState.resolvingTrack = false
                    }
                    if (userSettings.geminiApiKey.orEmpty().isNotBlank()) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Finding songs for your AI station…", Toast.LENGTH_SHORT).show()
                        }
                    }

                    val added = try {
                        refillAiRadioQueue(targetCount = 20)
                    } finally {
                        withContext(Dispatchers.Main) { musicQueueState.resolvingNext = false }
                    }

                    // Resolve the first AI suggestion; resolveNextPendingTrack appends it to the queue.
                    var first: ActiveVideoMeta? = null
                    if (added > 0 && musicQueueState.pending.isNotEmpty()) {
                        withContext(Dispatchers.Main) { musicQueueState.resolvingTrack = true }
                        try {
                            first = resolveNextPendingTrack()
                        } finally {
                            withContext(Dispatchers.Main) { musicQueueState.resolvingTrack = false }
                        }
                    }

                    if (first == null) {
                        first = tracks
                            .filterNot {
                                SongFeedback.isDisliked(
                                    disliked, it.title, it.artist, it.resolvedVideoId.ifBlank { it.videoId.orEmpty() }
                                )
                            }
                            .firstNotNullOfOrNull { resolveRadioTrack(it) }
                    }
                    if (first == null) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Couldn't start radio station", Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }

                    withContext(Dispatchers.Main) {
                        musicQueueState.queue = listOf(first)
                        musicQueueState.index = 0
                        musicQueueState.isAiRadio = true
                        musicQueueState.pendingSkipDelta = null
                        musicQueueState.resolvingTrack = false
                        openMusicSong(first.videoId, first.title, first.channelName, first.artworkUrl)
                    }

                    // Keep one more AI track resolved + prefetched so Next/auto-advance is instant.
                    val nextMeta = withContext(Dispatchers.Main) {
                        val hasNext = 1 in musicQueueState.queue.indices
                        if (hasNext) null else musicQueueState.pending.firstOrNull()
                    }
                    if (nextMeta != null) {
                        withContext(Dispatchers.Main) { musicQueueState.resolvingTrack = true }
                        try {
                            resolveNextPendingTrack()
                        } finally {
                            withContext(Dispatchers.Main) { musicQueueState.resolvingTrack = false }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        prefetchNextMusicTrackRef()
                        val pendingSkip = musicQueueState.pendingSkipDelta
                        if (pendingSkip != null) {
                            musicQueueState.pendingSkipDelta = null
                            skipMusicTrackRef(pendingSkip)
                        }
                    }
                }
            }

            // The radio button next to the artist starts a station built around that artist.
            // This one does not use AI: it gathers the artist's songs from the current queue,
            // pending suggestions, and YouTube search, then plays them.
            fun startArtistRadio(artist: String) {
                if (artist.isBlank()) return
                scope.launch(Dispatchers.IO) {
                    val disliked = effectiveDislikedSongKeys()
                    val seenIds = mutableSetOf<String>()
                    val candidates = mutableListOf<RadioTrack>()

                    fun addKnownTrack(track: RadioTrack) {
                        val id = track.videoId?.takeIf { it.isNotBlank() } ?: track.resolvedVideoId
                        if (id.isNullOrBlank() || !seenIds.add(id)) return
                        candidates.add(track)
                    }

                    // Already-known tracks (current queue + pending suggestions) that match the artist.
                    musicQueueState.queue.forEach { meta ->
                        if (meta.channelName == artist) {
                            addKnownTrack(
                                RadioTrack(
                                    title = meta.title,
                                    artist = meta.channelName,
                                    reason = "",
                                    searchQuery = meta.title,
                                    thumbnailUrl = meta.artworkUrl,
                                    videoId = meta.videoId
                                )
                            )
                        }
                    }
                    musicQueueState.pending.forEach {
                        if (it.artist == artist) addKnownTrack(it)
                    }

                    // Additional songs by the artist via search (no AI).
                    if (candidates.size < 10) {
                        for (query in listOf(artist, "$artist official audio")) {
                            if (candidates.size >= 10) break
                            val page = runCatching { searchRepo.searchFirstPage(query) }.getOrNull() ?: continue
                            for (item in page.items) {
                                if (candidates.size >= 10 || item !is YouTubeSearchResult.Video) continue
                                if (!seenIds.add(item.id)) continue
                                candidates += RadioTrack(
                                    title = item.title,
                                    artist = item.channelName.ifBlank { artist },
                                    reason = "Artist radio",
                                    searchQuery = item.title,
                                    thumbnailUrl = item.thumbnailUrl,
                                    videoId = item.id
                                )
                            }
                        }
                    }

                    val metas = candidates
                        .filterNot { SongFeedback.isDisliked(disliked, it.title, it.artist, it.videoId) }
                        .mapNotNull { track -> resolveRadioTrack(track) }
                        .distinctBy { it.videoId }
                    if (metas.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            musicQueueState.queue = metas
                            musicQueueState.index = 0
                            musicQueueState.isAiRadio = false
                            musicQueueState.pending = emptyList()
                            musicQueueState.pendingSkipDelta = null
                            musicQueueState.resolvingTrack = false
                            musicQueueState.resolvingNext = false
                            openMusicSong(metas[0].videoId, metas[0].title, metas[0].channelName, metas[0].artworkUrl)
                        }
                    }
                }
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
                activeVideo = ActiveVideoMeta(
                    videoId = item.videoId,
                    title = item.title,
                    channelName = item.channelName,
                    localVideoPath = item.localVideoPath
                )
                isPlayerMinimized = false
                playerCollapseProgress = 0f

                val livePlayer = PlaybackSessionHolder.activeExoPlayer
                if (!PlaybackSessionHolder.isAppForeground && livePlayer != null) {
                    appScope.launch(Dispatchers.IO) {
                        val audioLang = userSettings.preferredAudioLanguage
                        val quality = applicationContext.currentMusicQuality(userSettings)
                        val localPath = item.localVideoPath
                        val streamUrl = if (!localPath.isNullOrBlank() && isDownloadedMediaAvailable(localPath)) {
                            localPath
                        } else {
                            resolveYtmAudioStream(item.videoId, audioLang, quality)
                                ?: fetchFastYtmAudioUrl(
                                    app.apiHttpClient,
                                    item.videoId,
                                    audioLang,
                                    quality,
                                    applicationContext
                                )?.url
                        }
                        if (!streamUrl.isNullOrBlank()) {
                            withContext(Dispatchers.Main) {
                                if (activeVideo?.videoId == item.videoId && PlaybackSessionHolder.activeExoPlayer === livePlayer) {
                                    runCatching {
                                        val uri = if (streamUrl.startsWith("http://") || streamUrl.startsWith("https://")) {
                                            Uri.parse(streamUrl)
                                        } else {
                                            io.tehred5pade.frontporch.util.resolveDownloadedMediaUri(streamUrl)
                                        }
                                        livePlayer.setMediaItem(
                                            MediaItem.Builder()
                                                .setMediaId(item.videoId)
                                                .setUri(uri)
                                                .build()
                                        )
                                        livePlayer.prepare()
                                        livePlayer.play()
                                        PlaybackSessionHolder.updateNowPlaying(
                                            videoId = item.videoId,
                                            title = item.title,
                                            channelName = item.channelName,
                                            kind = PlaybackSessionHolder.PlaybackKind.VIDEO,
                                            hasPrevious = queueController.hasPrevious,
                                            hasNext = queueController.hasNext
                                        )
                                    }
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                if (activeVideo?.videoId == item.videoId && queueController.hasNext) {
                                    queueController.playNext()?.let { switchQueueVideo(it) }
                                }
                            }
                        }
                    }
                }
            }

            fun playPodcastEpisodeFromQueue(item: QueueVideoItem) {
                val dbEp = podcastEpisodes.firstOrNull { it.episodeId == item.videoId }
                val rawMediaUrl = dbEp?.mediaUrl?.ifBlank {
                    if (item.videoId.contains("::http")) item.videoId.substringAfter("::") else ""
                } ?: ""
                val resolvedMediaUrl = ApplePodcastRepository.cleanMediaUrl(rawMediaUrl)
                val localPath = item.localVideoPath ?: dbEp?.localVideoPath

                activeVideo = ActiveVideoMeta(
                    videoId = item.videoId,
                    title = item.title,
                    channelName = item.channelName,
                    localVideoPath = localPath,
                    isPodcast = true,
                    isMusicTrack = false,
                    artworkUrl = dbEp?.artworkUrl,
                    mediaUrl = resolvedMediaUrl,
                    description = dbEp?.description
                )
                isPlayerMinimized = false
                playerCollapseProgress = 0f
                podcastExpandTick++

                val livePlayer = PlaybackSessionHolder.activeExoPlayer
                if (!PlaybackSessionHolder.isAppForeground && livePlayer != null) {
                    appScope.launch(Dispatchers.IO) {
                        val audioUrl = if (!localPath.isNullOrBlank() && isDownloadedMediaAvailable(localPath)) {
                            localPath
                        } else if (resolvedMediaUrl.isNotBlank()) {
                            resolvedMediaUrl
                        } else {
                            val ep = database.podcastDao().getEpisodeById(item.videoId)
                            ep?.localVideoPath?.takeIf { isDownloadedMediaAvailable(it) }
                                ?: ApplePodcastRepository.cleanMediaUrl(ep?.mediaUrl.orEmpty())
                        }

                        if (audioUrl.isNotBlank()) {
                            withContext(Dispatchers.Main) {
                                if (activeVideo?.videoId == item.videoId && PlaybackSessionHolder.activeExoPlayer === livePlayer) {
                                    runCatching {
                                        val uri = if (audioUrl.startsWith("http://") || audioUrl.startsWith("https://")) {
                                            Uri.parse(audioUrl)
                                        } else {
                                            io.tehred5pade.frontporch.util.resolveDownloadedMediaUri(audioUrl)
                                        }
                                        livePlayer.setMediaItem(
                                            MediaItem.Builder()
                                                .setMediaId(item.videoId)
                                                .setUri(uri)
                                                .build()
                                        )
                                        livePlayer.prepare()
                                        livePlayer.play()
                                        PlaybackSessionHolder.updateNowPlaying(
                                            videoId = item.videoId,
                                            title = item.title,
                                            channelName = item.channelName,
                                            kind = PlaybackSessionHolder.PlaybackKind.PODCAST,
                                            hasPrevious = queueController.hasPrevious,
                                            hasNext = queueController.hasNext
                                        )
                                    }
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                if (activeVideo?.videoId == item.videoId && queueController.hasNext) {
                                    queueController.playNext()?.let { playPodcastEpisodeFromQueue(it) }
                                }
                            }
                        }
                    }
                }
            }

            fun openPlaylistEntry(entry: PlaylistEntry, contextEntries: List<PlaylistEntry> = listOf(entry)) {
                // Carry the whole playlist into the queue so Prev/Next and
                // end-of-track advance have somewhere to go. This used to queue
                // only the tapped entry, so playlist playback always stopped at
                // the end of the first song.
                val contextItems = contextEntries.map { ctx ->
                    QueueVideoItem(
                        videoId = ctx.videoId,
                        title = ctx.title,
                        channelName = ctx.channelName,
                        localVideoPath = ctx.localVideoPath?.takeIf { isDownloadedMediaAvailable(it) }
                    )
                }
                val item = contextItems.firstOrNull { it.videoId == entry.videoId }
                    ?: QueueVideoItem(entry.videoId, entry.title, entry.channelName)
                if (entry.localVideoPath != null && isDownloadedMediaAvailable(entry.localVideoPath)) {
                    if (activeVideo != null) PlaybackSessionHolder.stopAndReleaseAll()
                    queueController.openVideo(item, contextItems)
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
                    openQueueVideo(item, contextItems)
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
                fun musicTrackActive(): Boolean {
                    val current = activeVideo ?: return false
                    return current.isMusicTrack || musicQueueState.queue.any { it.videoId == current.videoId }
                }
                fun podcastActive(): Boolean {
                    val current = activeVideo ?: return false
                    return current.isPodcast && !current.isMusicTrack
                }
                val skipPrevious: () -> Unit = {
                    when {
                        musicTrackActive() -> skipMusicTrackRef(-1)
                        podcastActive() -> queueController.playPrevious()?.let { playPodcastEpisodeFromQueue(it) }
                        else -> queueController.playPrevious()?.let { switchQueueVideo(it) }
                    }
                }
                val skipNext: () -> Unit = {
                    when {
                        musicTrackActive() -> skipMusicTrackRef(1)
                        podcastActive() -> queueController.playNext()?.let { playPodcastEpisodeFromQueue(it) }
                        else -> queueController.playNext()?.let { switchQueueVideo(it) }
                    }
                }
                PlaybackSessionHolder.onSkipPrevious = skipPrevious
                PlaybackSessionHolder.onSkipNext = skipNext

                // Thumbs up/down for the currently playing video, mirroring the in-app
                // like/dislike controls (they toggle the current track).
                fun currentFeedbackVideo(): ActiveVideoMeta? {
                    activeVideo?.let { return it }
                    val meta = PlaybackSessionHolder.nowPlaying.value ?: return null
                    return ActiveVideoMeta(
                        videoId = meta.videoId,
                        title = meta.title,
                        channelName = meta.channelName
                    )
                }
                fun likeCurrentVideo(current: ActiveVideoMeta) {
                    val liked = SongFeedback.isLiked(
                        userSettings.likedSongIds,
                        current.title,
                        current.channelName,
                        current.videoId
                    )
                    scope.launch {
                        settingsRepository.setSongLiked(current.title, current.channelName, current.videoId, !liked)
                    }
                }
                val likeCurrent: () -> Unit = { currentFeedbackVideo()?.let(::likeCurrentVideo) }
                PlaybackSessionHolder.onLikeCurrent = likeCurrent
                PlaybackSessionHolder.onDislikeCurrent = null
                // Notification/session stop: clear the overlay too (via the ref, so
                // this always calls the latest stopPlayback), not just the player.
                val stopExternally: () -> Unit = { stopPlaybackRef() }
                PlaybackSessionHolder.onStoppedExternally = stopExternally
                onDispose {
                    if (PlaybackSessionHolder.onStoppedExternally === stopExternally) {
                        PlaybackSessionHolder.onStoppedExternally = null
                    }
                    if (PlaybackSessionHolder.onSkipPrevious === skipPrevious) {
                        PlaybackSessionHolder.onSkipPrevious = null
                    }
                    if (PlaybackSessionHolder.onSkipNext === skipNext) {
                        PlaybackSessionHolder.onSkipNext = null
                    }
                    if (PlaybackSessionHolder.onLikeCurrent === likeCurrent) {
                        PlaybackSessionHolder.onLikeCurrent = null
                    }
                }
            }

            // Keep the notification's like/dislike buttons in sync with the current
            // track's feedback state (music). Background auto-advance while the
            // activity is stopped cannot recompose, so the state can lag until the
            // UI returns — the toggles themselves always act on the live track.
            LaunchedEffect(
                activeVideo?.videoId,
                nowPlayingMeta?.videoId,
                nowPlayingMeta?.title,
                userSettings.likedSongIds,
                userSettings.dislikedSongIds,
                sessionDislikedSongKeys
            ) {
                val currentTitle = activeVideo?.title ?: nowPlayingMeta?.title
                val currentArtist = activeVideo?.channelName ?: nowPlayingMeta?.channelName
                val currentId = activeVideo?.videoId ?: nowPlayingMeta?.videoId

                if (currentId.isNullOrBlank() || currentTitle.isNullOrBlank()) {
                    PlaybackSessionHolder.updateFeedbackState(isLiked = false, isDisliked = false)
                } else {
                    PlaybackSessionHolder.updateFeedbackState(
                        isLiked = SongFeedback.isLiked(
                            userSettings.likedSongIds,
                            currentTitle,
                            currentArtist.orEmpty(),
                            currentId
                        ),
                        isDisliked = SongFeedback.isDisliked(
                            effectiveDislikedSongKeys(),
                            currentTitle,
                            currentArtist.orEmpty(),
                            currentId
                        )
                    )
                }
            }

            val shortsViewModel: ShortsViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return ShortsViewModel(
                            application = app,
                            okHttpClient = app.apiHttpClient,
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
            val blockedShortChannelIds by shortsViewModel.blockedShortChannelIds.collectAsState()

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
                    // Android draws a translucent black contrast scrim behind system bars.
                    // Keep status bar and navigation bar transparent so the frosted glass overlays
                    // blur the content underneath.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        window.isNavigationBarContrastEnforced = false
                        window.isStatusBarContrastEnforced = false
                    }
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                }

                val configuration = androidx.compose.ui.platform.LocalConfiguration.current
                val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val isWatchRoute = currentRoute.startsWith("watch/")
                val hasVisiblePlayer =
                    activeVideo != null && playbackMode != PlaybackMode.BACKGROUND_AUDIO
                val hasOfflineFullscreenPlayer = isOfflineVideoPlaying && activeVideo == null

                val isShortsSection = currentRoute == "tabs" &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SHORTS

                // Lock screen orientation to PORTRAIT when on the Shorts tab. Car displays
                // have a fixed orientation and often don't expose a portrait screen, so only
                // request portrait when the device actually supports it.
                DisposableEffect(isShortsSection) {
                    val activity = (ctx as? Activity)
                    if (activity != null) {
                        val supportsPortrait = ctx.packageManager
                            .hasSystemFeature(android.content.pm.PackageManager.FEATURE_SCREEN_PORTRAIT)
                        if (isShortsSection && supportsPortrait) {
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
                    val activity = ctx as? android.app.Activity
                    if (activity != null) {
                        val window = activity.window
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            val controller = window.decorView.windowInsetsController
                            if (showStatusBar) {
                                controller?.show(android.view.WindowInsets.Type.statusBars())
                            } else {
                                controller?.hide(android.view.WindowInsets.Type.statusBars())
                            }
                        } else {
                            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).let { controller ->
                                if (showStatusBar) {
                                    controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                                } else {
                                    controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                                }
                            }
                        }
                    }
                    onDispose { }
                }

                val hazeState = remember { HazeState() }
                var bottomBarHeightPx by remember { mutableIntStateOf(0) }
                var feedSelectionBar by remember { mutableStateOf<FeedSelectionBarState?>(null) }
                var musicSearchBar by remember { mutableStateOf<MusicSearchBarState?>(null) }
                var searchFilterBar by remember { mutableStateOf<SearchFilterBarState?>(null) }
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
                    // The landscape panel takes half of the width left of the rail;
                    // end clearance reserves rail + panel so lists stop before both.
                    val landscapePlayerWidth = (screenWidth - measuredTabBarDp) * 0.5f
                    val railStartClearance = when {
                        isLandscape && isTvByConfig -> measuredTabBarDp
                        else -> 0.dp
                    }
                    val railEndClearance = when {
                        podcastLandscapePlaying -> measuredTabBarDp + landscapePlayerWidth + 8.dp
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
                                                onPlayPlaylistEntry = { entry, context -> openPlaylistEntry(entry, context) },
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
                                                okHttpClient = app.apiHttpClient,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                reloadTick = tabReloadTicks[trendingIndex]
                                            )

                                            AppTab.MUSIC -> MusicScreen(
                                                userSettings = userSettings,
                                                settingsRepository = settingsRepository,
                                                okHttpClient = app.okHttpClient,
                                                searchRepo = searchRepo,
                                                playlistStore = playlistStore,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                reloadTick = tabReloadTicks[musicIndex],
                                                onPlaySong = { title, artist, videoId, thumbnailUrl ->
                                                    openMusicSong(videoId, title, artist, thumbnailUrl)
                                                },
                                                onPlayQueue = { tracks -> playMusicRadioQueue(tracks) },
                                                onPlayNormalQueue = { tracks, startIndex -> playNormalMusicQueue(tracks, startIndex) },
                                                onDownloadSong = { track ->
                                                    val resolvedId = track.resolvedVideoId.ifBlank { track.videoId.orEmpty() }
                                                    val videoItem = FeedVideoItem(
                                                        videoId = resolvedId,
                                                        title = track.title,
                                                        channelId = "",
                                                        channelName = track.artist,
                                                        publishedIso = "",
                                                        publishedEpochMs = 0L,
                                                        thumbnailUrl = track.thumbnailUrl.orEmpty()
                                                    )
                                                    downloadManager.enqueueVideos(
                                                        videos = listOf(videoItem),
                                                        quality = DownloadQuality.AUDIO_ONLY,
                                                        preferredAudioLanguage = "auto"
                                                    )
                                                    Toast.makeText(context, "Downloading \"${track.title}\"...", Toast.LENGTH_SHORT).show()
                                                },
                                                onOpenDownloads = { selectTabByAppTab(AppTab.DOWNLOADS) },
                                                onOpenListenTogether = { showListenTogetherDialog = true },
                                                listenTogetherActive = roomState.role != RoomRole.NONE,
                                                searchQuery = musicSearchQuery,
                                                onSearchQueryChange = { musicSearchQuery = it },
                                                onMusicSearchBarStateChanged = { musicSearchBar = it }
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
                                                            val sameShowEpisodes = podcastEpisodes
                                                                .filter { it.podcastId == episode.podcastId || (it.podcastTitle == episode.podcastTitle && episode.podcastTitle.isNotBlank()) }
                                                                .sortedByDescending { it.publishedAt }
                                                            val podcastQueueItems = sameShowEpisodes.map { ep ->
                                                                QueueVideoItem(
                                                                    videoId = ep.episodeId,
                                                                    title = ep.title,
                                                                    channelName = ep.podcastTitle,
                                                                    localVideoPath = ep.localVideoPath?.takeIf { isDownloadedMediaAvailable(it) }
                                                                )
                                                            }
                                                            val tappedItem = podcastQueueItems.firstOrNull { it.videoId == episode.episodeId }
                                                                ?: QueueVideoItem(
                                                                    videoId = episode.episodeId,
                                                                    title = episode.title,
                                                                    channelName = episode.podcastTitle,
                                                                    localVideoPath = episode.localVideoPath
                                                                )
                                                            queueController.openVideo(tappedItem, podcastQueueItems)

                                                            playbackMode = PlaybackMode.NORMAL
                                                            isOfflineVideoPlaying = false
                                                            val rawMediaUrl = episode.mediaUrl.ifBlank {
                                                                if (episode.episodeId.contains("::http")) episode.episodeId.substringAfter("::") else ""
                                                            }
                                                            val resolvedMediaUrl = ApplePodcastRepository.cleanMediaUrl(rawMediaUrl)
                                                            activeVideo = ActiveVideoMeta(
                                                                videoId = episode.episodeId,
                                                                title = episode.title,
                                                                channelName = episode.podcastTitle,
                                                                localVideoPath = episode.localVideoPath,
                                                                isPodcast = true,
                                                                isMusicTrack = false,
                                                                artworkUrl = episode.artworkUrl,
                                                                mediaUrl = resolvedMediaUrl,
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
                                                okHttpClient = app.apiHttpClient,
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
                                                onBackOverlayChanged = { key, visible -> setBackOverlay(key, visible) },
                                                onFilterBarStateChanged = { searchFilterBar = it }
                                            )

                                            AppTab.DOWNLOADS -> DownloadsScreen(
                                                reloadTick = tabReloadTicks[downloadsIndex],
                                                dao = database.downloadedVideoDao(),
                                                downloadManager = downloadManager,
                                                watchProgressRepository = watchProgressRepository,
                                                okHttpClient = app.apiHttpClient,
                                                sortNewestFirst = downloadSortNewestFirst,
                                                autoDeleteUnavailableDownloads = userSettings.autoDeleteUnavailableDownloads,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                                playerGesturesEnabled = userSettings.playerGesturesEnabled,
                                                playlistStore = playlistStore,
                                                onPlayPlaylistEntry = { entry, context -> openPlaylistEntry(entry, context) },
                                                onOfflinePlayingChanged = { playing ->
                                                    isOfflineVideoPlaying = playing
                                                    if (playing && activeVideo != null) {
                                                        stopPlayback()
                                                    }
                                                },
                                                onPlayVideo = { item ->
                                                    if (activeVideo != null) stopPlayback()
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

                                            AppTab.MUSIC_DOWNLOADS -> MusicDownloadsScreen(
                                                reloadTick = tabReloadTicks[musicDownloadsIndex],
                                                dao = database.downloadedVideoDao(),
                                                downloadManager = downloadManager,
                                                okHttpClient = app.apiHttpClient,
                                                hazeState = activeHazeState,
                                                glassStyle = activeGlassStyle,
                                                topContentPadding = feedTopClearance,
                                                bottomContentPadding = feedBottomClearance,
                                                startContentPadding = railStartClearance,
                                                endContentPadding = railEndClearance,
                                                currentlyPlayingVideoId = activeVideo?.videoId ?: nowPlayingMeta?.videoId,
                                                isPlaying = nowPlayingMeta?.isPlaying == true,
                                                onPlayDownloadedMusic = { tracks, startIndex ->
                                                    playDownloadedMusicQueue(tracks, startIndex)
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
                                                likedShortIds = userSettings.likedShortIds,
                                                dislikedShortIds = userSettings.dislikedShortIds,
                                                dislikedChannelCounts = userSettings.dislikedShortChannelCounts,
                                                blockedShortChannelIds = blockedShortChannelIds,
                                                onLikeShort = { short -> shortsViewModel.likeShort(short) },
                                                onDislikeShort = { short -> shortsViewModel.dislikeShort(short) },
                                                onBlockChannel = { channelId, channelTitle ->
                                                    scope.launch {
                                                        shortsViewModel.blockChannel(channelId, channelTitle)
                                                    }
                                                },
                                                onNotInterestedChannel = { short ->
                                                    shortsViewModel.notInterestedOrBlockChannel(short)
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
                                                onClearMusicFeedback = {
                                                    settingsRepository.clearAllLikedSongs()
                                                    artistSkipCounts.clear()
                                                    blockedSessionArtists.clear()
                                                },
                                                onGeminiApiKeyChanged = { key ->
                                                    scope.launch { settingsRepository.updateGeminiApiKey(key) }
                                                },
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
                                                onReturnYouTubeDislikeChanged = { enabled ->
                                                    scope.launch {
                                                        settingsRepository.updateReturnYouTubeDislikeEnabled(enabled)
                                                    }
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
                                                onWifiMusicQualityChanged = { quality ->
                                                    scope.launch { settingsRepository.updateWifiMusicQuality(quality) }
                                                },
                                                onMobileMusicQualityChanged = { quality ->
                                                    scope.launch { settingsRepository.updateMobileMusicQuality(quality) }
                                                },
                                                onWifiMusicDownloadQualityChanged = { quality ->
                                                    scope.launch { settingsRepository.updateWifiMusicDownloadQuality(quality) }
                                                },
                                                onMobileMusicDownloadQualityChanged = { quality ->
                                                    scope.launch { settingsRepository.updateMobileMusicDownloadQuality(quality) }
                                                },
                                                onGaplessPlaybackChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateGaplessPlaybackEnabled(enabled) }
                                                },
                                                onCrossfadeChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateCrossfadeEnabled(enabled) }
                                                },
                                                onCrossfadeDurationChanged = { seconds ->
                                                    scope.launch { settingsRepository.updateCrossfadeDurationSeconds(seconds) }
                                                },
                                                onAudioNormalizationChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateAudioNormalizationEnabled(enabled) }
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
                                                autoDeleteUnavailableDownloads = userSettings.autoDeleteUnavailableDownloads,
                                                onAutoDeleteUnavailableDownloadsChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateAutoDeleteUnavailableDownloads(enabled) }
                                                },
                                                onPlayerGesturesChanged = { enabled ->
                                                    scope.launch { settingsRepository.updatePlayerGesturesEnabled(enabled) }
                                                },
                                                onSpeedOverlayChanged = { enabled ->
                                                    scope.launch { settingsRepository.updateSpeedOverlayEnabled(enabled) }
                                                },
                                                onPreferredAudioLanguageChanged = { languageCode ->
                                                    scope.launch { settingsRepository.updatePreferredAudioLanguage(languageCode) }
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
                                                onAudioDownloadUriChanged = { uri ->
                                                    scope.launch { settingsRepository.updateDownloadUris(null, uri) }
                                                },
                                                onVideoDownloadUriChanged = { uri ->
                                                    scope.launch { settingsRepository.updateDownloadUris(uri, null) }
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
                                                onUnblockShortChannel = { channelId -> shortsViewModel.unblockChannel(channelId) },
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
                                            okHttpClient = app.apiHttpClient,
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

                val newVideos = feedNewVideos
                val hasNewVideos = newVideos?.visible == true
                val showNewVideosNotch = (feedIsRefreshing || hasNewVideos) &&
                    showStatusBar &&
                    !isWatchRoute &&
                    feedSelectionBar == null &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SUBSCRIPTIONS

                val notchReveal by animateFloatAsState(
                    targetValue = if (showNewVideosNotch) 1f else 0f,
                    animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                    label = "newVideosNotchReveal"
                )
                val notchExpand by animateFloatAsState(
                    targetValue = if (hasNewVideos && showNewVideosNotch) 1f else 0f,
                    animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                    label = "newVideosNotchExpand"
                )

                val notchTabHeight = 36.dp * notchReveal
                val notchTabWidth = lerp(56.dp, 160.dp, notchExpand)
                val notchShoulderWidth = lerp(26.dp, 34.dp, notchExpand)
                val notchBottomRadius = lerp(16.dp, 14.dp, notchExpand)

                // Frosted status bar overlay in portrait mode. When refreshing or showing
                // New Videos on the Subscriptions tab, its bottom edge morphs seamlessly
                // downward into a flared tab with a flat bottom — no double tint or seam.
                if (showStatusBar) {
                    val density = LocalDensity.current
                    val notchShape = remember(
                        statusBarTop,
                        notchTabWidth,
                        notchTabHeight,
                        notchShoulderWidth,
                        notchBottomRadius,
                        notchReveal
                    ) {
                        if (notchReveal <= 0.001f) {
                            androidx.compose.ui.graphics.RectangleShape
                        } else {
                            with(density) {
                                statusBarNotchShape(
                                    statusBarHeightPx = statusBarTop.toPx(),
                                    tabWidthPx = notchTabWidth.toPx(),
                                    tabHeightPx = notchTabHeight.toPx(),
                                    shoulderWidthPx = notchShoulderWidth.toPx(),
                                    bottomCornerRadiusPx = notchBottomRadius.toPx()
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(statusBarTop + notchTabHeight)
                            .zIndex(2f)
                            .frostedGlass(
                                hazeState = if (isTvByConfig) null else hazeState,
                                glassStyle = if (isTvByConfig) null else sharedGlassStyle,
                                shape = notchShape,
                                elevation = 10.dp
                            )
                    )
                }

                // Search tab bar. Drawn as a sibling of the haze source, exactly
                // like the tab bar and feed selection bar, so its blur/tint/color
                // actually match them: an effect inside the pager (inside the
                // source) only gets the translucent tint over sharp content.
                if (
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SEARCH &&
                    (activeVideo == null || isPlayerMinimized) &&
                    !hasOfflineFullscreenPlayer
                ) {
                    FrostedTopSearchBar(
                        query = searchQuery,
                        isSearchActive = false,
                        showBackButton = false,
                        hazeState = activeHazeState,
                        glassStyle = activeGlassStyle,
                        onQueryChange = { searchQuery = it },
                        onActivateSearch = {},
                        onCloseSearch = { searchQuery = "" },
                        onSubmitSearch = {},
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(4f)
                            .padding(start = 16.dp + railStartClearance, end = 16.dp + railEndClearance)
                            .widthIn(max = 330.dp)
                            .fillMaxWidth()
                            .padding(top = feedTopClearance)
                    )
                }

                // Music tab search bar, likewise a haze-source sibling so its
                // frosted blur/color match the tab bar. MusicScreen reports
                // its trailing icons (downloads toggle, AI radio) up into
                // [musicSearchBar]; the query itself is hoisted here.
                val musicBar = musicSearchBar
                val musicPalette = rememberMusicThemePalette()
                if (
                    musicBar != null &&
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.MUSIC &&
                    (activeVideo == null || isPlayerMinimized) &&
                    !hasOfflineFullscreenPlayer
                ) {
                    FrostedTopSearchBar(
                        query = musicSearchQuery,
                        isSearchActive = false,
                        showBackButton = false,
                        hazeState = activeHazeState,
                        glassStyle = activeGlassStyle,
                        onQueryChange = { musicSearchQuery = it },
                        onActivateSearch = {},
                        onCloseSearch = { musicSearchQuery = "" },
                        onSubmitSearch = {},
                        placeholderText = "Search music or artists...",
                        // palette.surface is only the glass tint: Music's own
                        // theme wrapper is dark, so the ambient scheme tint
                        // would be wrong in light palettes.
                        containerColor = musicPalette.surface,
                        contentColor = musicPalette.textPrimary,
                        trailingAction = musicBar.trailingAction,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(4f)
                            .padding(start = 20.dp + railStartClearance, end = 20.dp + railEndClearance)
                            .widthIn(max = 330.dp)
                            .fillMaxWidth()
                            .padding(top = feedTopClearance)
                    )
                }

                // Search tab filter pill (Relevance/All/Videos/Shorts/Channels),
                // likewise a haze-source sibling so it matches the tab bar and
                // the search bar above it. The results screen reserves its
                // height in its top content padding.
                val filterBar = searchFilterBar
                if (
                    filterBar != null &&
                    !isWatchRoute &&
                    tabs.getOrNull(pagerState.currentPage) == AppTab.SEARCH &&
                    (activeVideo == null || isPlayerMinimized) &&
                    !hasOfflineFullscreenPlayer
                ) {
                    SearchFilterPill(
                        selectedSort = filterBar.selectedSort,
                        selectedFilter = filterBar.selectedFilter,
                        onSortSelected = filterBar.onSortSelected,
                        onFilterSelected = filterBar.onFilterSelected,
                        hazeState = activeHazeState,
                        glassStyle = activeGlassStyle,
                        startContentPadding = railStartClearance,
                        endContentPadding = railEndClearance,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(4f)
                            .padding(top = feedTopClearance + 52.dp + 8.dp)
                            .fillMaxWidth()
                    )
                }

                // New-videos / refresh progress content positioned inside the morphed status bar notch.
                if (notchReveal > 0.001f && showStatusBar) {
                    NewVideosStatusBarOverlay(
                        isRefreshing = feedIsRefreshing,
                        hasNewVideos = hasNewVideos,
                        statusBarHeight = statusBarTop,
                        tabWidth = notchTabWidth,
                        tabHeight = notchTabHeight,
                        revealProgress = notchReveal,
                        expandProgress = notchExpand,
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

                // 3. Frosted tab bar. Phone tab bar remains at the bottom (or side in landscape).
                if (!isWatchRoute) {
                    if (isLandscape) {
                        val hideTabBar = ((activeVideo != null && !activeVideo!!.isPodcast) || hasOfflineFullscreenPlayer) && !isPlayerMinimized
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
                        val isVideoPlaying = ((activeVideo != null && !activeVideo!!.isPodcast) || hasOfflineFullscreenPlayer) && !isPlayerMinimized
                        val tabBarAlpha = if (isVideoPlaying) 0f else 1f
                        val tabBarShape = RoundedCornerShape(
                            topStart = 0.dp,
                            topEnd = 0.dp,
                            bottomStart = 0.dp,
                            bottomEnd = 0.dp
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .zIndex(if (isVideoPlaying) -10f else 3f)
                                .graphicsLayer { alpha = tabBarAlpha }
                                .onSizeChanged { size ->
                                    if (size.height > 0) bottomBarHeightPx = size.height
                                }
                                .frostedGlass(
                                    hazeState = if (isTvByConfig) null else hazeState,
                                    glassStyle = if (isTvByConfig) null else sharedGlassStyle,
                                    shape = tabBarShape,
                                    elevation = 10.dp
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

                // 4. System Picture-in-Picture or Player host
                activeVideo?.let { video ->
                        val onPlaybackEndedForMode: () -> Unit = {
                            val next = if (queueController.hasNext) queueController.playNext() else null
                            if (next != null) {
                                switchQueueVideo(next)
                            } else {
                                val isOffline = video.localVideoPath != null
                                stopPlayback()
                                if (isOffline) {
                                    selectTabByAppTab(AppTab.DOWNLOADS)
                                }
                            }
                        }

                        when (playbackMode) {
                            PlaybackMode.NORMAL -> {
                                if (video.isPodcast && !isOfflineVideoPlaying) {
                                    val currentMusicIndex = if (musicQueueState.index in musicQueueState.queue.indices) {
                                        musicQueueState.index
                                    } else {
                                        musicQueueState.queue.indexOfFirst { it.videoId == video.videoId }
                                    }
                                    val nextMusicMeta = musicQueueState.queue.getOrNull(currentMusicIndex + 1)
                                    PodcastPlayerOverlay(
                                        videoId = video.videoId,
                                        title = video.title,
                                        channelName = video.channelName,
                                        artworkUrl = video.artworkUrl,
                                        description = video.description,
                                        mediaUrl = video.mediaUrl,
                                        mediaUserAgent = video.mediaUserAgent,
                                        localVideoPath = video.localVideoPath,
                                        isMusicTrack = video.isMusicTrack,
                                        expandTick = podcastExpandTick,
                                        bottomBarHeightPx = bottomBarHeightPx,
                                        navRailWidth = if (isLandscape && !isTvByConfig) measuredTabBarDp else 0.dp,
                                        hazeState = hazeState,
                                        glassStyle = sharedGlassStyle,
                                        watchProgressRepository = watchProgressRepository,
                                        startAtMs = video.startAtMs,
                                        okHttpClient = app.apiHttpClient,
                                        preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                        musicQuality = applicationContext.currentMusicQuality(userSettings),
                                        gaplessPlaybackEnabled = userSettings.gaplessPlaybackEnabled,
                                        crossfadeEnabled = userSettings.crossfadeEnabled,
                                        crossfadeDurationMs = userSettings.crossfadeDurationSeconds * 1_000L,
                                        isMinimized = isPlayerMinimized,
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
                                        onClosePlayer = { stopPlayback() },
                                        isLiked = SongFeedback.isLiked(
                                            userSettings.likedSongIds,
                                            video.title,
                                            video.channelName,
                                            video.videoId
                                        ),
                                        onLikeChanged = { liked ->
                                            scope.launch {
                                                settingsRepository.setSongLiked(
                                                    video.title,
                                                    video.channelName,
                                                    video.videoId,
                                                    liked
                                                )
                                            }
                                        },
                                        onDownloadTrack = {
                                            val videoItem = FeedVideoItem(
                                                videoId = video.videoId,
                                                title = video.title,
                                                channelId = "",
                                                channelName = video.channelName,
                                                publishedIso = "",
                                                publishedEpochMs = 0L,
                                                thumbnailUrl = video.artworkUrl.orEmpty()
                                            )
                                            downloadManager.enqueueVideos(
                                                videos = listOf(videoItem),
                                                quality = DownloadQuality.AUDIO_ONLY,
                                                preferredAudioLanguage = "auto"
                                            )
                                            Toast.makeText(context, "Downloading \"${video.title}\"...", Toast.LENGTH_SHORT).show()
                                        },
                                        onPreviousTrack = {
                                            if (video.isMusicTrack) {
                                                skipMusicTrack(-1)
                                            } else {
                                                queueController.playPrevious()?.let { playPodcastEpisodeFromQueue(it) }
                                            }
                                        },
                                        onNextTrack = {
                                            if (video.isMusicTrack) {
                                                skipMusicTrack(1)
                                            } else {
                                                queueController.playNext()?.let { playPodcastEpisodeFromQueue(it) }
                                            }
                                        },
                                        hasPreviousTrack = if (video.isMusicTrack) musicQueueState.index > 0 else queueController.hasPrevious,
                                        hasNextTrack = if (video.isMusicTrack) {
                                            (musicQueueState.index + 1 in musicQueueState.queue.indices) ||
                                                musicQueueState.pending.isNotEmpty() ||
                                                musicQueueState.isAiRadio
                                        } else {
                                            queueController.hasNext
                                        },
                                        nextTrackVideoId = nextMusicMeta?.videoId,
                                        nextTrackMediaUrl = nextMusicMeta?.mediaUrl,
                                        nextTrackStartAtMs = nextMusicMeta?.startAtMs ?: 0L,
                                        onPlaybackEnded = {
                                            if (video.isMusicTrack) {
                                                val idx = when {
                                                    musicQueueState.index in musicQueueState.queue.indices -> musicQueueState.index
                                                    else -> musicQueueState.queue.indexOfFirst { it.videoId == video?.videoId }
                                                }
                                                val hasNext = (idx + 1 in musicQueueState.queue.indices) ||
                                                    musicQueueState.pending.isNotEmpty() ||
                                                    musicQueueState.isAiRadio
                                                if (hasNext) skipMusicTrackRef(1)
                                            } else {
                                                val next = queueController.playNext()
                                                if (next != null) {
                                                    playPodcastEpisodeFromQueue(next)
                                                } else {
                                                    stopPlayback()
                                                }
                                            }
                                        },
                                        onStartRadio = { artist -> startArtistRadio(artist) },
                                        onOpenListenTogether = { showListenTogetherDialog = true },
                                        listenTogetherActive = roomState.role != RoomRole.NONE
                                    )
                                } else {
                                    val metadataRepo = remember { VideoMetadataRepository(app.apiHttpClient) }
                                    DraggableVideoPlayerOverlay(
                                        videoId = video.videoId,
                                        title = video.title,
                                        channelName = video.channelName,
                                        startAtMs = video.startAtMs,
                                        localVideoPath = video.localVideoPath,
                                        fallbackTitle = video.title,
                                        fallbackChannel = video.channelName,
                                        okHttpClient = app.apiHttpClient,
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
                                        isExternallyMinimized = isPlayerMinimized,
                                        onMinimizedChange = { isPlayerMinimized = it },
                                        onCollapseProgressChange = { playerCollapseProgress = it },
                                        preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                        maxVideoHeight = applicationContext.currentStreamMaxHeight(userSettings),
                                        targetVideoFps = applicationContext.currentStreamTargetFps(userSettings),
                                        autoQuality = applicationContext.isStreamQualityAuto(userSettings),
                                        playerGesturesEnabled = userSettings.playerGesturesEnabled,
                                        isInPip = isInPipModeState.value,
                                        onEnterPip = { enterPipMode() },
                                        commentsContent = {
                                            VideoDetailsAndCommentsSection(
                                                videoId = video.videoId,
                                                fallbackTitle = video.title,
                                                fallbackChannel = video.channelName,
                                                metadataRepo = metadataRepo,
                                                rydClient = app.returnYouTubeDislikeClient,
                                                returnYouTubeDislikeEnabled = userSettings.returnYouTubeDislikeEnabled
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
                                    okHttpClient = app.apiHttpClient,
                                    visitorData = shortsViewModel.visitorData,
                                    watchProgressRepository = watchProgressRepository,
                                    preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                    maxVideoHeight = applicationContext.currentStreamMaxHeight(userSettings),
                                    targetVideoFps = applicationContext.currentStreamTargetFps(userSettings),
                                    autoQuality = applicationContext.isStreamQualityAuto(userSettings),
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
                                        playbackMode = PlaybackMode.NORMAL
                                        isPlayerMinimized = false
                                        playerCollapseProgress = 0f
                                    },
                                    onClose = { stopPlayback() }
                                )
                            }

                            PlaybackMode.BACKGROUND_AUDIO -> {
                                Box(
                                    modifier = Modifier
                                        .size(1.dp)
                                        .alpha(0f)
                                ) {
                                    VideoPlayerScreen(
                                        videoId = video.videoId,
                                        okHttpClient = app.apiHttpClient,
                                        visitorData = shortsViewModel.visitorData,
                                        watchProgressRepository = watchProgressRepository,
                                        preferredAudioLanguage = userSettings.preferredAudioLanguage,
                                        maxVideoHeight = applicationContext.currentStreamMaxHeight(userSettings),
                                        targetVideoFps = applicationContext.currentStreamTargetFps(userSettings),
                                        autoQuality = applicationContext.isStreamQualityAuto(userSettings),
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

                // Speed / speed-limit overlay is restricted to the Android Auto car display
                // (FrontPorchCarAppService) and disabled on the phone UI.
                val showSpeedOverlay = false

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
 * Interactive content (refresh spinner or "New Videos" button) seated directly inside the
 * status bar's morphed notch. The frosted glass background itself is rendered by the status
 * bar overlay via [statusBarNotchShape] so there is no double tint or seam.
 */
@Composable
private fun NewVideosStatusBarOverlay(
    isRefreshing: Boolean,
    hasNewVideos: Boolean,
    statusBarHeight: Dp,
    tabWidth: Dp,
    tabHeight: Dp,
    revealProgress: Float,
    expandProgress: Float,
    onReveal: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .padding(top = statusBarHeight)
            .width(tabWidth)
            .height(tabHeight)
            .clickable(
                enabled = hasNewVideos,
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onReveal?.invoke() },
        contentAlignment = Alignment.Center
    ) {
        if (revealProgress > 0.35f) {
            val contentAlpha = ((revealProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .graphicsLayer { alpha = contentAlpha }
                    .padding(horizontal = 12.dp)
            ) {
                if (isRefreshing && !hasNewVideos) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else if (hasNewVideos || expandProgress > 0.2f) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = "New videos available",
                        modifier = Modifier.size(15.dp),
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

/**
 * Single continuous shape for the status bar plus a centered hanging notch. The left and
 * right shoulders flare smoothly (horizontally tangent) into the bottom edge of the status
 * bar, and the bottom edge of the notch is strictly flat with rounded bottom corners.
 */
private fun statusBarNotchShape(
    statusBarHeightPx: Float,
    tabWidthPx: Float,
    tabHeightPx: Float,
    shoulderWidthPx: Float,
    bottomCornerRadiusPx: Float
): Shape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val barY = statusBarHeightPx.coerceIn(0f, h)
    val effectiveTabH = (h - barY).coerceAtMost(tabHeightPx.coerceAtLeast(0f))

    moveTo(0f, 0f)
    lineTo(w, 0f)
    lineTo(w, barY)

    if (effectiveTabH <= 0.5f || tabWidthPx <= 0.5f) {
        lineTo(0f, barY)
        close()
        return@GenericShape
    }

    val cx = w / 2f
    val halfTabW = (tabWidthPx / 2f).coerceAtMost(cx)
    val shoulderW = shoulderWidthPx.coerceIn(0f, (cx - halfTabW).coerceAtLeast(0f))
    val rightShoulderEnd = cx + halfTabW + shoulderW
    val leftShoulderStart = cx - halfTabW - shoulderW
    val rightTabX = cx + halfTabW
    val leftTabX = cx - halfTabW
    val bottomY = barY + effectiveTabH
    val br = bottomCornerRadiusPx.coerceIn(0f, minOf(halfTabW, effectiveTabH * 0.6f))

    lineTo(rightShoulderEnd, barY)
    // Right shoulder: leaves the status bar horizontally and sweeps down into the flat bottom.
    cubicTo(
        rightShoulderEnd - shoulderW * 0.52f, barY,
        rightTabX + shoulderW * 0.08f, bottomY,
        rightTabX - br, bottomY
    )
    // Flat horizontal bottom edge.
    lineTo(leftTabX + br, bottomY)
    // Left shoulder: leaves the flat bottom horizontally and sweeps up into the status bar.
    cubicTo(
        leftTabX - shoulderW * 0.08f, bottomY,
        leftShoulderStart + shoulderW * 0.52f, barY,
        leftShoulderStart, barY
    )
    lineTo(0f, barY)
    close()
}

