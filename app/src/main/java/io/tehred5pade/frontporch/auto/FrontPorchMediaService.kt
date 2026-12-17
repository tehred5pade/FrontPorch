package io.tehred5pade.frontporch.auto

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.os.bundleOf
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.MainActivity
import io.tehred5pade.frontporch.currentMusicQuality
import io.tehred5pade.frontporch.data.ai.RadioTrack
import io.tehred5pade.frontporch.data.db.PodcastEpisodeEntity
import io.tehred5pade.frontporch.data.local.CachedFeedVideoEntity
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.prefs.MusicQuality
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.prefs.decodeTracks
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchResult
import io.tehred5pade.frontporch.player.ResolveResult
import io.tehred5pade.frontporch.player.ResolvedPlaybackSource
import io.tehred5pade.frontporch.player.StreamAutoResolver
import io.tehred5pade.frontporch.ui.player.buildMusicastExoPlayer
import io.tehred5pade.frontporch.ui.player.createSmartHttpDataSourceFactory
import io.tehred5pade.frontporch.ui.player.fetchFastYtmAudioUrl
import io.tehred5pade.frontporch.ui.player.resolveYtmAudioStream
import io.tehred5pade.frontporch.util.isDownloadedMediaAvailable
import io.tehred5pade.frontporch.util.resolveDownloadedMediaUri
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private const val EXTRA_KIND = "frontporch.kind"
private const val EXTRA_VIDEO_ID = "frontporch.videoId"
private const val EXTRA_SEARCH_QUERY = "frontporch.searchQuery"
private const val EXTRA_MEDIA_URL = "frontporch.mediaUrl"
private const val EXTRA_LOCAL_PATH = "frontporch.localPath"
private const val KIND_SUBSCRIPTION = "subscription"
private const val KIND_MUSIC = "music"
private const val KIND_PODCAST = "podcast"

/** Fake scheme used for queue entries whose real YouTube URL is resolved lazily on load. */
private const val RESOLVE_SCHEME = "frontporch-resolve"
private const val QUERY_MEDIA_ID = "id"
private const val RESOLVED_URL_TTL_MS = 20 * 60 * 1000L
private const val SEARCH_TTL_MS = 60 * 1000L
private const val MAX_SEARCH_RESULTS = 20
private const val PREFS_NAME = "frontporch_car_media"
private const val KEY_LAST_MEDIA_ID = "last_media_id"
private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

/**
 * Media browser/library service for Android Auto and other media controllers.
 *
 * The car cannot play YouTube URLs directly, and it can start the service before the phone UI
 * has ever been launched. Everything therefore has to be resolvable from persisted state here:
 *  - browse tabs for Subscriptions, Music (Continue Listening / playlists) and Podcasts,
 *  - search results for the car's search box and Google Assistant ("play X on Front Porch"),
 *  - lazy stream resolution, so tapping an item starts immediately instead of pre-resolving the
 *    whole list,
 *  - playback resumption, so the car's "recent" card and the steering-wheel play button work.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class FrontPorchMediaService : MediaLibraryService() {

    companion object {
        var instance: FrontPorchMediaService? = null
            private set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var player: Player? = null
    // The only player this service owns (built in buildCarExoPlayer). A phone player
    // adopted via attachPlayer/onCreate is borrowed: releasing it here killed phone
    // playback when Android Auto disconnected, and the phone UI kept reusing the
    // released instance, so no song would play again until force-close.
    private var ownedCarPlayer: ExoPlayer? = null
    private var preferredAudioLanguage: String = "en"
    @Volatile private var currentSettings: UserSettings? = null

    private val resolvedUriCache = ConcurrentHashMap<String, Pair<Long, Uri>>()
    private val searchCache = ConcurrentHashMap<String, Pair<Long, List<MediaItem>>>()
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val app by lazy { application as FrontPorchApp }
    private val searchRepository by lazy { YouTubeSearchRepository(app.apiHttpClient) }

    override fun onCreate() {
        super.onCreate()
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                Log.w(TAG, "Media3 notification could not start the service in the foreground")
            }
        })
        instance = this

        serviceScope.launch {
            runCatching {
                UserSettingsRepository(applicationContext).settingsFlow.collect { settings ->
                    currentSettings = settings
                    preferredAudioLanguage = settings.preferredAudioLanguage
                }
            }
        }

        val exoPlayer = PlaybackSessionHolder.activeExoPlayer
            ?: buildCarExoPlayer().also { ownedCarPlayer = it }
        player = exoPlayer
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaLibrarySession = MediaLibrarySession.Builder(this, exoPlayer, LibraryCallback(this, app))
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // Phone playback is owned by BackgroundPlaybackService, which also drives
        // the WebView player (no Media3 player exists for it). Posting Media3's
        // default notification as well produced a second, duplicate media
        // notification — and the phone players' items carry no MediaMetadata, so
        // that copy showed blank. Car-initiated playback leaves nowPlaying null
        // and keeps the Media3 notification below.
        if (PlaybackSessionHolder.nowPlaying.value != null) {
            cancelMedia3Notification()
            return
        }
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    private fun cancelMedia3Notification() {
        getSystemService(NotificationManager::class.java)
            ?.cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        serviceScope.cancel()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        // Only release the player built here. If the session was driving the phone's
        // borrowed player, that player belongs to the phone UI and must outlive us.
        ownedCarPlayer?.release()
        ownedCarPlayer = null
        player = null
        super.onDestroy()
    }

    fun attachPlayer(exoPlayer: ExoPlayer, title: String, artist: String) {
        player = exoPlayer
        mediaLibrarySession?.let { session ->
            if (session.player !== exoPlayer) {
                session.player = exoPlayer
            }
        }
    }

    /**
     * The phone player the session has been borrowing is going away (stopped by
     * PlaybackSessionHolder; its owner releases it on dispose). Point the session
     * back at this service's own player so car controls never drive a dead player.
     * The owned player is kept alive while borrowed so it can serve as the fallback.
     */
    fun detachSharedPlayer(released: ExoPlayer) {
        val session = mediaLibrarySession ?: return
        if (player !== released) return
        val fallback = ownedCarPlayer ?: buildCarExoPlayer().also { ownedCarPlayer = it }
        player = fallback
        session.player = fallback
    }

    // ------------------------------------------------------------------------------------
    // Player + lazy URL resolution
    // ------------------------------------------------------------------------------------

    private fun buildCarExoPlayer(): ExoPlayer {
        val userAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val smartHttpFactory = createSmartHttpDataSourceFactory(app.okHttpClient, userAgent)
        // Queue entries only carry a media id; the direct googlevideo URL is fetched when the
        // item actually starts. This keeps Browse/selection instant and avoids resolving dozens
        // of tracks that may never be played.
        val resolvingFactory = ResolvingDataSource.Factory(smartHttpFactory) { dataSpec ->
            resolveDataSpec(dataSpec)
        }
        return buildMusicastExoPlayer(
            context = applicationContext,
            okHttpClient = app.okHttpClient,
            extractorUserAgent = userAgent,
            dataSourceFactoryOverride = resolvingFactory
        )
    }

    private fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != RESOLVE_SCHEME) return dataSpec
        val mediaId = uri.getQueryParameter(QUERY_MEDIA_ID)
            ?: throw IOException("Missing media id for ${dataSpec.uri}")
        val resolved = resolveMediaId(mediaId)
            ?: throw IOException("Unable to resolve a playable stream for $mediaId")
        return dataSpec.withUri(resolved)
    }

    private fun resolveMediaId(mediaId: String): Uri? {
        val now = SystemClock.elapsedRealtime()
        resolvedUriCache[mediaId]?.let { (resolvedAt, uri) ->
            if (now - resolvedAt < RESOLVED_URL_TTL_MS) return uri
        }

        // Resolution touches the network and NewPipeExtractor; this runs on the ExoPlayer
        // loading thread, so blocking here is safe and keeps the data source API synchronous.
        val uri = runBlocking { resolveMediaIdInternal(mediaId) } ?: return null
        resolvedUriCache[mediaId] = now to uri
        return uri
    }

    private fun extractVideoId(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.matches(VIDEO_ID_REGEX)) return trimmed
        if (trimmed.contains("v=")) {
            val candidate = trimmed.substringAfter("v=").substringBefore("&").substringBefore("?")
            if (candidate.matches(VIDEO_ID_REGEX)) return candidate
        }
        if (trimmed.contains("youtu.be/")) {
            val candidate = trimmed.substringAfter("youtu.be/").substringBefore("&").substringBefore("?")
            if (candidate.matches(VIDEO_ID_REGEX)) return candidate
        }
        val regexMatch = VIDEO_ID_REGEX.find(trimmed)?.value
        if (regexMatch != null && regexMatch.length == 11) return regexMatch
        return null
    }

    private suspend fun resolveMediaIdInternal(mediaId: String): Uri? {
        val cleanMediaId = mediaId.trim()
        val rawKind = cleanMediaId.substringBefore(':', "")
        val value = cleanMediaId.substringAfter(':', "")

        val kind = when (rawKind) {
            KIND_MUSIC, KIND_SUBSCRIPTION, KIND_PODCAST, "sub", "subscription" -> rawKind
            else -> {
                val bareId = extractVideoId(cleanMediaId)
                if (bareId != null) return resolveVideoAudio(bareId) else null
            }
        }
        if (value.isBlank()) return null

        if (kind == KIND_PODCAST) {
            val podcastUri = resolvePodcastAudio(value)
            if (podcastUri != null) return podcastUri
            val videoId = extractVideoId(value)
            if (videoId != null) return resolveVideoAudio(videoId)
            return null
        }

        val videoId = extractVideoId(value)
            ?: if (kind == KIND_MUSIC) {
                runCatching {
                    val page = searchRepository.searchFirstPage(value)
                    val items = page.items
                    items.filterIsInstance<YouTubeSearchResult.Video>().firstOrNull()?.id
                        ?: items.filterIsInstance<YouTubeSearchResult.Short>().firstOrNull()?.id
                }.getOrNull()
            } else {
                null
            } ?: return null

        return resolveVideoAudio(videoId)
    }

    private suspend fun resolvePodcastAudio(episodeId: String): Uri? {
        val episode = runCatching {
            FrontPorchDatabase.getDatabase(applicationContext)
                .podcastDao()
                .getEpisodeById(episodeId)
        }.getOrNull()

        if (episode != null) {
            if (isDownloadedMediaAvailable(episode.localVideoPath)) {
                return resolveDownloadedMediaUri(episode.localVideoPath)
            }
            if (episode.mediaUrl.isNotBlank()) {
                return Uri.parse(episode.mediaUrl)
            }
        }

        val embeddedUrl = episodeId.substringAfter("::", "").trim()
        if (embeddedUrl.startsWith("http://", ignoreCase = true) ||
            embeddedUrl.startsWith("https://", ignoreCase = true)
        ) {
            return Uri.parse(embeddedUrl)
        }
        if (episodeId.startsWith("http://", ignoreCase = true) ||
            episodeId.startsWith("https://", ignoreCase = true)
        ) {
            return Uri.parse(episodeId)
        }

        return null
    }

    private suspend fun resolveVideoAudio(videoId: String): Uri? {
        val downloaded = runCatching {
            FrontPorchDatabase.getDatabase(applicationContext)
                .downloadedVideoDao()
                .getDownloadedVideo(videoId)
        }.getOrNull()
        if (downloaded != null && isDownloadedMediaAvailable(downloaded.localVideoPath)) {
            return resolveDownloadedMediaUri(downloaded.localVideoPath)
        }

        // Mirror the phone player: the fast YouTube-Music endpoint starts playback quickly and
        // NewPipe fills in anything it misses. StreamAutoResolver is the final safety net.
        val musicQuality = currentSettings?.let { applicationContext.currentMusicQuality(it) }
            ?: MusicQuality.HIGH
        fetchFastYtmAudioUrl(app.apiHttpClient, videoId, "auto", musicQuality)?.let { result ->
            if (result.url.isNotBlank()) return Uri.parse(result.url)
        }

        runCatching { resolveYtmAudioStream(videoId, "auto", musicQuality)?.content }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { return Uri.parse(it) }

        val resolved = runCatching {
            StreamAutoResolver(applicationContext, app.apiHttpClient).resolve(
                videoId = videoId,
                preferredAudioLanguage = preferredAudioLanguage,
                maxHeight = 2160,
                maxAudioBitrateKbps = musicQuality.maxBitrateKbps.takeIf { it < Int.MAX_VALUE } ?: 0
            )
        }.getOrNull()

        return when (resolved) {
            is ResolveResult.Success -> when (val source = resolved.source) {
                is ResolvedPlaybackSource.SingleStream -> Uri.parse(source.url)
                is ResolvedPlaybackSource.AdaptivePair -> Uri.parse(source.audioUrl)
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------------------------
    // Media item helpers
    // ------------------------------------------------------------------------------------



    private fun placeholderUri(mediaId: String): Uri = Uri.Builder()
        .scheme(RESOLVE_SCHEME)
        .authority("resolve")
        .appendQueryParameter(QUERY_MEDIA_ID, mediaId)
        .build()

    /**
     * Returns a copy of a browsable item that the car player can actually play. Direct files and
     * podcast URLs keep their real URI; YouTube items get a placeholder that is resolved lazily.
     */
    private fun makePlayable(item: MediaItem): MediaItem {
        if (item.localConfiguration?.uri != null) return item
        val extras = item.mediaMetadata.extras
        val localPath = extras?.getString(EXTRA_LOCAL_PATH).orEmpty()
        val mediaUrl = extras?.getString(EXTRA_MEDIA_URL).orEmpty()
        val uri = when {
            localPath.isNotBlank() && isDownloadedMediaAvailable(localPath) -> {
                resolveDownloadedMediaUri(localPath)
            }
            mediaUrl.startsWith("http://", ignoreCase = true) ||
                mediaUrl.startsWith("https://", ignoreCase = true) -> Uri.parse(mediaUrl)
            item.mediaId.isNotBlank() -> placeholderUri(item.mediaId)
            else -> null
        }
        return if (uri != null) item.buildUpon().setUri(uri).build() else item
    }

    private fun parentIdFor(mediaId: String): String? = when {
        mediaId == "root" -> null
        mediaId.startsWith("tab_") -> "root"
        mediaId.startsWith("sub:") || mediaId.startsWith("$KIND_SUBSCRIPTION:") -> "tab_subscriptions"
        mediaId.startsWith("$KIND_MUSIC:") -> "tab_music"
        mediaId.startsWith("$KIND_PODCAST:") -> "tab_podcasts"
        else -> null
    }

    private fun videoIdFromUri(uri: Uri): String? {
        if (uri.host?.contains("youtu.be") == true) {
            return uri.lastPathSegment?.takeIf { it.matches(VIDEO_ID_REGEX) }
        }
        val fromQuery = uri.getQueryParameter("v")
        if (fromQuery != null && fromQuery.matches(VIDEO_ID_REGEX)) return fromQuery
        return uri.pathSegments.firstOrNull { it.matches(VIDEO_ID_REGEX) }
    }

    // ------------------------------------------------------------------------------------
    // Library browser
    // ------------------------------------------------------------------------------------

    private inner class LibraryCallback(
        private val service: FrontPorchMediaService,
        private val app: FrontPorchApp
    ) : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId("root")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Front Porch")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch {
                // Never leave the future pending: Android Auto shows a spinner and eventually
                // fails the whole media app when a browse request does not answer.
                val items = runCatching {
                    withContext(Dispatchers.IO) { loadChildren(parentId) }
                }.getOrElse { error ->
                    Log.w(TAG, "Unable to load children for $parentId", error)
                    emptyList()
                }
                future.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
            }
            return future
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val future = SettableFuture.create<LibraryResult<MediaItem>>()
            serviceScope.launch {
                val parent = parentIdFor(mediaId) ?: "root"
                val items = withContext(Dispatchers.IO) {
                    runCatching { loadChildren(parent) }.getOrDefault(emptyList())
                }
                val match = items.firstOrNull { it.mediaId == mediaId } ?: itemFromMediaId(mediaId)
                if (match != null) {
                    future.set(LibraryResult.ofItem(match, null))
                } else {
                    future.set(LibraryResult.ofError(androidx.media3.session.SessionError.ERROR_BAD_VALUE))
                }
            }
            return future
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val future = SettableFuture.create<LibraryResult<Void>>()
            serviceScope.launch {
                val results = runCatching {
                    withContext(Dispatchers.IO) { searchResults(query) }
                }.getOrElse { error ->
                    Log.w(TAG, "Search failed for $query", error)
                    emptyList()
                }
                session.notifySearchResultChanged(browser, query, results.size, params)
                future.set(LibraryResult.ofVoid())
            }
            return future
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch {
                val results = runCatching {
                    withContext(Dispatchers.IO) { searchResults(query) }
                }.getOrElse { error ->
                    Log.w(TAG, "Search results failed for $query", error)
                    emptyList()
                }
                val from = (page * pageSize).coerceIn(0, results.size)
                val to = (from + pageSize).coerceIn(from, results.size)
                future.set(
                    LibraryResult.ofItemList(ImmutableList.copyOf(results.subList(from, to)), params)
                )
            }
            return future
        }

        override fun onSetMediaItems(
            session: MediaSession,
            browser: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaItemsWithStartPosition>()
            serviceScope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    runCatching { buildPlaybackQueue(mediaItems, startIndex, startPositionMs) }
                        .getOrElse { error ->
                            Log.w(TAG, "Unable to prepare car queue", error)
                            val fallback = mediaItems.map(::makePlayable)
                            val target = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, fallback.lastIndex.coerceAtLeast(0))
                            MediaItemsWithStartPosition(fallback, target, startPositionMs)
                        }
                }
                val current = resolved.mediaItems.getOrNull(resolved.startIndex)
                    ?: resolved.mediaItems.firstOrNull()
                if (current != null) {
                    prefs.edit().putString(KEY_LAST_MEDIA_ID, current.mediaId).apply()
                }
                future.set(resolved)
            }
            return future
        }

        override fun onAddMediaItems(
            session: MediaSession,
            browser: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            val future = SettableFuture.create<List<MediaItem>>()
            serviceScope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    runCatching {
                        mediaItems.flatMap { item ->
                            val query = item.requestMetadata.searchQuery?.toString()?.trim().orEmpty()
                            if (query.isNotBlank() && item.localConfiguration?.uri == null) {
                                searchResults(query).ifEmpty { listOf(makePlayable(item)) }
                            } else {
                                listOf(makePlayable(item))
                            }
                        }.map(::makePlayable)
                    }.getOrElse { error ->
                        Log.w(TAG, "Add media items failed", error)
                        mediaItems.map(::makePlayable)
                    }
                }
                future.set(resolved)
            }
            return future
        }

        override fun onPlaybackResumption(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaItemsWithStartPosition>()
            serviceScope.launch {
                val activePlayer = PlaybackSessionHolder.activeExoPlayer
                if (activePlayer != null && activePlayer.playbackState != Player.STATE_IDLE && activePlayer.mediaItemCount > 0) {
                    val items = (0 until activePlayer.mediaItemCount).map { activePlayer.getMediaItemAt(it) }
                    val index = activePlayer.currentMediaItemIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))
                    val pos = activePlayer.currentPosition
                    future.set(MediaItemsWithStartPosition(items, index, pos))
                    return@launch
                }
                val queue = withContext(Dispatchers.IO) {
                    runCatching {
                        val music = loadChildren("tab_music")
                        if (music.isNotEmpty()) music else loadChildren("tab_podcasts")
                    }.getOrDefault(emptyList())
                }
                if (queue.isEmpty()) {
                    future.set(MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET))
                    return@launch
                }
                val lastId = prefs.getString(KEY_LAST_MEDIA_ID, null)
                val index = queue.indexOfFirst { it.mediaId == lastId }.takeIf { it >= 0 } ?: 0
                future.set(
                    MediaItemsWithStartPosition(queue.map(::makePlayable), index, C.TIME_UNSET)
                )
            }
            return future
        }

        // --------------------------------------------------------------------------------
        // Search + queue building
        // --------------------------------------------------------------------------------

        private suspend fun searchResults(query: String): List<MediaItem> {
            val key = query.trim().lowercase()
            if (key.isBlank()) return emptyList()
            val now = SystemClock.elapsedRealtime()
            searchCache[key]?.let { (cachedAt, items) ->
                if (now - cachedAt < SEARCH_TTL_MS) return items
            }

            // Search the user's own library first so saved songs and podcast episodes are
            // reachable by voice even when YouTube search is throttled or offline.
            val localItems = searchLocalItems(query).take(MAX_SEARCH_RESULTS)

            val page = runCatching { searchRepository.searchFirstPage(query) }.getOrNull()
            val youtubeItems = page?.items.orEmpty().mapNotNull { result ->
                when (result) {
                    is YouTubeSearchResult.Video -> buildSearchItem(
                        videoId = result.id,
                        title = result.title,
                        artist = result.channelName,
                        thumbnailUrl = result.thumbnailUrl
                    )
                    is YouTubeSearchResult.Short -> buildSearchItem(
                        videoId = result.id,
                        title = result.title,
                        artist = result.channelTitle,
                        thumbnailUrl = result.thumbnailUrl
                    )
                    else -> null
                }
            }

            val items = (localItems + youtubeItems)
                .distinctBy { it.mediaId }
                .take(MAX_SEARCH_RESULTS)

            if (items.isNotEmpty()) searchCache[key] = now to items
            return items
        }

        private suspend fun searchLocalItems(query: String): List<MediaItem> {
            val needle = query.trim().lowercase()
            if (needle.isBlank()) return emptyList()
            val tokens = needle.split(Regex("\\s+")).filter { it.length > 1 }
            if (tokens.isEmpty()) return emptyList()

            fun MediaItem.matchesSearch(): Boolean {
                val haystack = buildString {
                    append(mediaMetadata.title?.toString().orEmpty())
                    append(' ')
                    append(mediaMetadata.artist?.toString().orEmpty())
                    append(' ')
                    append(mediaMetadata.subtitle?.toString().orEmpty())
                }.lowercase()
                val tokenMatch = tokens.all { haystack.contains(it) }
                return tokenMatch || haystack.contains(needle)
            }

            val music = runCatching { loadMusicItems() }.getOrDefault(emptyList())
                .filter { it.matchesSearch() }
            val podcasts = runCatching { loadPodcastItems() }.getOrDefault(emptyList())
                .filter { it.matchesSearch() }
            val subscriptions = runCatching { loadSubscriptionItems() }.getOrDefault(emptyList())
                .filter { it.matchesSearch() }

            return (music + podcasts + subscriptions).distinctBy { it.mediaId }
        }

        private fun buildSearchItem(
            videoId: String,
            title: String,
            artist: String,
            thumbnailUrl: String?
        ): MediaItem = buildMusicItem(
            RadioTrack(
                title = title,
                artist = artist,
                reason = "YouTube",
                searchQuery = "$title $artist".trim(),
                thumbnailUrl = thumbnailUrl,
                videoId = videoId
            )
        )

        private suspend fun buildPlaybackQueue(
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): MediaItemsWithStartPosition {
            if (mediaItems.isEmpty()) {
                return MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, startPositionMs)
            }

            // Google Assistant / legacy playFromSearch hands over a query rather than an id.
            val searchQuery = mediaItems.firstNotNullOfOrNull { item ->
                item.requestMetadata.searchQuery?.toString()?.trim()?.takeIf { it.isNotBlank() }
            }
            if (searchQuery != null) {
                val results = searchResults(searchQuery).ifEmpty {
                    // Some Assistant intents include words like "play ... on Front Porch";
                    // retry with the raw query before giving up.
                    searchResults(searchQuery.removeSuffix(" on Front Porch"))
                }
                if (results.isNotEmpty()) {
                    return MediaItemsWithStartPosition(
                        results.map(::makePlayable),
                        0,
                        C.TIME_UNSET
                    )
                }
            }

            if (mediaItems.size > 1) {
                val prepared = mediaItems.map(::makePlayable)
                val target = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, prepared.lastIndex)
                return MediaItemsWithStartPosition(prepared, target, startPositionMs)
            }

            val item = mediaItems.first()

            // Legacy playFromUri with a YouTube watch link.
            item.localConfiguration?.uri?.let { uri ->
                val videoId = videoIdFromUri(uri)
                if (videoId != null) {
                    val rebuilt = buildMusicItem(
                        RadioTrack(
                            title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { videoId },
                            artist = item.mediaMetadata.artist?.toString().orEmpty(),
                            reason = "",
                            searchQuery = videoId,
                            thumbnailUrl = item.mediaMetadata.artworkUri?.toString(),
                            videoId = videoId
                        )
                    )
                    return MediaItemsWithStartPosition(listOf(makePlayable(rebuilt)), 0, startPositionMs)
                }
            }

            // A normal item tapped in one of our lists: expand the sibling list so Next and
            // auto-advance work on the head unit too.
            val parent = parentIdFor(item.mediaId)
            if (parent != null) {
                val siblings = runCatching { loadChildren(parent) }.getOrDefault(emptyList())
                val index = siblings.indexOfFirst { it.mediaId == item.mediaId }
                if (index >= 0) {
                    return MediaItemsWithStartPosition(
                        siblings.map(::makePlayable),
                        index,
                        startPositionMs
                    )
                }
            }

            // Search result or liked/saved track outside the browse lists: turn its saved query
            // into a queue so playback continues.
            val itemQuery = item.mediaMetadata.extras?.getString(EXTRA_SEARCH_QUERY).orEmpty()
                .ifBlank { item.mediaMetadata.title?.toString().orEmpty() }
                .trim()
            if (itemQuery.isNotBlank() && item.mediaId.startsWith("$KIND_MUSIC:")) {
                val results = searchResults(itemQuery)
                val index = results.indexOfFirst { it.mediaId == item.mediaId }
                if (index >= 0) {
                    return MediaItemsWithStartPosition(
                        results.map(::makePlayable),
                        index,
                        startPositionMs
                    )
                }
            }

            return MediaItemsWithStartPosition(listOf(makePlayable(item)), 0, startPositionMs)
        }

        private fun itemFromMediaId(mediaId: String): MediaItem? {
            val kind = mediaId.substringBefore(':', "")
            val value = mediaId.substringAfter(':', "")
            if (value.isBlank()) return null
            return when (kind) {
                KIND_MUSIC -> buildMusicItem(
                    RadioTrack(
                        title = value,
                        artist = "",
                        reason = "",
                        searchQuery = value,
                        thumbnailUrl = null,
                        videoId = value.takeIf { it.matches(VIDEO_ID_REGEX) }
                    )
                )
                else -> null
            }
        }

        // --------------------------------------------------------------------------------
        // Browse tabs
        // --------------------------------------------------------------------------------

        private suspend fun loadChildren(parentId: String): List<MediaItem> = withContext(Dispatchers.IO) {
            when (parentId) {
                "root" -> listOf(
                    buildTabItem("tab_subscriptions", "Subscriptions"),
                    buildTabItem("tab_music", "Music"),
                    buildTabItem("tab_podcasts", "Podcasts")
                )
                "tab_subscriptions" -> loadSubscriptionItems()
                "tab_music" -> loadMusicItems()
                "tab_podcasts" -> loadPodcastItems()
                else -> emptyList()
            }
        }

        private suspend fun loadSubscriptionItems(): List<MediaItem> = runCatching {
            FrontPorchDatabase.getDatabase(applicationContext)
                .cachedFeedVideoDao()
                .observeFeed(100)
                .first()
        }.getOrDefault(emptyList()).map(::buildSubscriptionItem)

        private suspend fun loadMusicItems(): List<MediaItem> {
            val settings = runCatching {
                UserSettingsRepository(applicationContext).settingsFlow.first()
            }.getOrNull()

            val continueTracks = settings?.let { decodeTracks(it.continueListeningTracksJson) }.orEmpty()
            if (continueTracks.isNotEmpty()) return continueTracks.map(::buildMusicItem)

            // Continue Listening can be empty for a new install. Fall back to playlists, then the
            // last played song so the car is never left with an empty Music tab.
            val playlistTracks = PlaylistStore(applicationContext).playlists.value.flatMap { playlist ->
                playlist.entries.map { entry ->
                    RadioTrack(
                        title = entry.title,
                        artist = entry.channelName,
                        reason = "From ${playlist.name}",
                        searchQuery = "${entry.title} ${entry.channelName}".trim(),
                        thumbnailUrl = entry.thumbnailUrl,
                        videoId = entry.videoId
                    )
                }
            }
            if (playlistTracks.isNotEmpty()) return playlistTracks.map(::buildMusicItem)

            val lastVideoId = settings?.lastPlayedSongVideoId.orEmpty()
            val lastTitle = settings?.lastPlayedSongTitle.orEmpty()
            if (lastVideoId.isNotBlank() || lastTitle.isNotBlank()) {
                return listOf(
                    buildMusicItem(
                        RadioTrack(
                            title = lastTitle.ifBlank { lastVideoId },
                            artist = settings?.lastPlayedSongArtist.orEmpty(),
                            reason = "Last played",
                            searchQuery = "$lastTitle ${settings?.lastPlayedSongArtist.orEmpty()}".trim(),
                            thumbnailUrl = settings?.lastPlayedSongThumbnailUrl,
                            videoId = lastVideoId.takeIf { it.isNotBlank() }
                        )
                    )
                )
            }
            return emptyList()
        }

        private suspend fun loadPodcastItems(): List<MediaItem> = runCatching {
            FrontPorchDatabase.getDatabase(applicationContext)
                .podcastDao()
                .observeEpisodes()
                .first()
        }.getOrDefault(emptyList()).map(::buildPodcastItem)

        private fun buildTabItem(id: String, title: String): MediaItem =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()

        private fun buildSubscriptionItem(video: CachedFeedVideoEntity): MediaItem =
            MediaItem.Builder()
                .setMediaId("sub:${video.videoId}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(video.title)
                        .setArtist(video.channelName)
                        .setArtworkUri(Uri.parse("https://img.youtube.com/vi/${video.videoId}/hqdefault.jpg"))
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setExtras(
                            bundleOf(
                                EXTRA_KIND to KIND_SUBSCRIPTION,
                                EXTRA_VIDEO_ID to video.videoId
                            )
                        )
                        .build()
                )
                .build()

        private fun buildMusicItem(track: RadioTrack): MediaItem {
            val videoId = track.videoId?.takeIf { it.isNotBlank() }
                ?: track.resolvedVideoId.takeIf { it.isNotBlank() }
            val mediaIdValue = videoId ?: track.searchQuery.ifBlank { track.title }
            return MediaItem.Builder()
                .setMediaId("$KIND_MUSIC:$mediaIdValue")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artist)
                        .setSubtitle(track.reason)
                        .setArtworkUri(track.thumbnailUrl?.takeIf { it.isNotBlank() }?.let(Uri::parse))
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setExtras(
                            bundleOf(
                                EXTRA_KIND to KIND_MUSIC,
                                EXTRA_VIDEO_ID to track.videoId.orEmpty(),
                                EXTRA_SEARCH_QUERY to track.searchQuery
                            )
                        )
                        .build()
                )
                .build()
        }

        private fun buildPodcastItem(episode: PodcastEpisodeEntity): MediaItem =
            MediaItem.Builder()
                .setMediaId("$KIND_PODCAST:${episode.episodeId}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(episode.title)
                        .setArtist(episode.podcastTitle)
                        .setSubtitle(episode.description)
                        .setArtworkUri(episode.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setExtras(
                            bundleOf(
                                EXTRA_KIND to KIND_PODCAST,
                                EXTRA_MEDIA_URL to episode.mediaUrl,
                                EXTRA_LOCAL_PATH to episode.localPathForPlayback(),
                                EXTRA_VIDEO_ID to episode.episodeId
                            )
                        )
                        .build()
                )
                .build()

        private fun PodcastEpisodeEntity.localPathForPlayback(): String =
            if (isDownloadedMediaAvailable(localVideoPath)) localVideoPath.orEmpty() else ""
    }
}

private const val TAG = "FrontPorchCarMedia"
