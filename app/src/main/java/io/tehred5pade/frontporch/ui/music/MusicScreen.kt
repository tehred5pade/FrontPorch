package io.tehred5pade.frontporch.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.theme.AppBackgroundTheme
import io.tehred5pade.frontporch.ui.theme.LocalEffectiveBackgroundTheme
import io.tehred5pade.frontporch.data.ai.GeminiRadioService
import io.tehred5pade.frontporch.data.ai.RadioTrack
import io.tehred5pade.frontporch.data.playlist.Playlist
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.prefs.CONTINUE_LISTENING_SIZE
import io.tehred5pade.frontporch.data.prefs.MusicGenreCatalog
import io.tehred5pade.frontporch.data.prefs.SongFeedback
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.data.prefs.decodeTracks
import io.tehred5pade.frontporch.data.prefs.encodeTracks
import io.tehred5pade.frontporch.data.search.SongArtworkResolver
import io.tehred5pade.frontporch.data.search.iTunesGenreRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.data.search.YouTubeSearchResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private data class ContinueListening(
    val tracks: List<RadioTrack>,
    val sourceSize: Int,
    val sourceType: String = "",
    val sourceId: String = ""
)

/**
 * Reported up to MainActivity, which renders the Music search bar as a sibling
 * of the haze source (like the tab bar) so its frosted blur/color match. The
 * trailing icons stay owned by MusicScreen, where their state/handlers live.
 */
data class MusicSearchBarState(
    val trailingAction: @Composable () -> Unit
)

/** Last played song first, followed by the rest of its playlist or genre. */
private fun buildContinueListening(
    settings: UserSettings,
    playlists: List<Playlist>,
    baseSongs: List<RadioTrack>
): ContinueListening {
    val lastTitle = settings.lastPlayedSongTitle?.takeIf { it.isNotBlank() }
    val sourceType = settings.lastPlayedSourceType.orEmpty()
    val sourceId = settings.lastPlayedSourceId.orEmpty()
    val stored = decodeTracks(settings.continueListeningTracksJson)
        .filter { it.title.isNotBlank() || !it.videoId.isNullOrBlank() }

    fun rotatedStored(): ContinueListening? {
        if (stored.isEmpty() || lastTitle.isNullOrBlank()) return null
        if (settings.lastPlayedSourceType != sourceType ||
            settings.lastPlayedSourceId.orEmpty() != sourceId
        ) return null
        val match = stored.indexOfFirst {
            it.title.equals(lastTitle, ignoreCase = true) ||
                (!settings.lastPlayedSongVideoId.isNullOrBlank() && it.videoId == settings.lastPlayedSongVideoId)
        }
        val rotated = if (match >= 0) stored.drop(match) + stored.take(match) else stored
        val paddedRotated = if (rotated.size < CONTINUE_LISTENING_SIZE && rotated.isNotEmpty()) {
            val pad = generateSequence(0) { it + 1 }
                .map { rotated[it % rotated.size] }
                .take(CONTINUE_LISTENING_SIZE - rotated.size)
                .toList()
            rotated + pad
        } else rotated

        return ContinueListening(
            tracks = paddedRotated.take(CONTINUE_LISTENING_SIZE),
            sourceSize = settings.continueListeningSourceSize.takeIf { it > 0 } ?: paddedRotated.size,
            sourceType = sourceType,
            sourceId = sourceId
        )
    }

    // Only continue from the last genre or playlist the user listened to.
    val isSupportedSource = (sourceType == "genre" && sourceId.isNotBlank()) ||
        (sourceType == "playlist" && sourceId.isNotBlank())
    if (!isSupportedSource || lastTitle.isNullOrBlank()) {
        return ContinueListening(emptyList(), 0, sourceType, sourceId)
    }

    // If we already have a good saved queue for the same source, keep it.
    rotatedStored()?.let { existing ->
        if (existing.tracks.size >= CONTINUE_LISTENING_SIZE) return existing
    }

    val playlist = if (sourceType == "playlist") {
        playlists.firstOrNull { it.id == sourceId }
    } else {
        null
    }

    // Playlist source but playlists haven't loaded yet: keep existing stored queue if any;
    // otherwise wait (avoid persisting a bogus 1-item/blank list).
    if (sourceType == "playlist" && playlist == null) {
        return rotatedStored() ?: ContinueListening(emptyList(), 0, sourceType, sourceId)
    }

    val pool: List<RadioTrack> = when {
        sourceType == "playlist" && playlist != null -> playlist.entries.map { entry ->
            RadioTrack(
                title = entry.title,
                artist = entry.channelName,
                reason = "From ${playlist.name}",
                searchQuery = listOf(entry.title, entry.channelName).filter { it.isNotBlank() }.joinToString(" "),
                thumbnailUrl = entry.thumbnailUrl,
                videoId = entry.videoId
            )
        }
        sourceType == "genre" -> iTunesGenreRepository.getPreloadedSongsForGenre(sourceId)
            .ifEmpty { getFallbackSongsForGenre(sourceId) }
        else -> emptyList()
    }

    val resolvedSourceId = if (sourceType == "playlist") (playlist?.id ?: sourceId) else sourceId

    if (pool.isEmpty()) {
        return rotatedStored() ?: ContinueListening(emptyList(), 0, sourceType, resolvedSourceId)
    }

    val storedPosition = settings.lastPlayedSongPosition
    val matchedPosition = pool.indexOfFirst {
        it.title.equals(lastTitle, ignoreCase = true) ||
            (!settings.lastPlayedSongVideoId.isNullOrBlank() && it.videoId == settings.lastPlayedSongVideoId)
    }
    val startIndex = when {
        storedPosition in pool.indices -> storedPosition
        matchedPosition >= 0 -> matchedPosition
        else -> 0
    }

    // Build exactly CONTINUE_LISTENING_SIZE (10) unique tracks starting from startIndex in pool.
    val tracks = mutableListOf<RadioTrack>()
    var idx = 0
    while (tracks.size < CONTINUE_LISTENING_SIZE && idx < pool.size * 2) {
        val candidate = pool[(startIndex + idx).mod(pool.size)]
        val isDuplicate = tracks.any { existing ->
            (existing.videoId?.isNotBlank() == true && existing.videoId == candidate.videoId) ||
                existing.title.equals(candidate.title, ignoreCase = true)
        }
        if (!isDuplicate) {
            tracks.add(candidate)
        }
        idx++
    }

    while (tracks.size < CONTINUE_LISTENING_SIZE && pool.isNotEmpty()) {
        for (candidate in pool) {
            if (tracks.size >= CONTINUE_LISTENING_SIZE) break
            tracks.add(candidate)
        }
        if (tracks.size < CONTINUE_LISTENING_SIZE) {
            tracks.add(tracks.first())
        }
    }

    return ContinueListening(
        tracks = tracks.take(CONTINUE_LISTENING_SIZE),
        sourceSize = pool.size,
        sourceType = sourceType,
        sourceId = resolvedSourceId
    )
}

@OptIn(ExperimentalMaterial3Api::class)
enum class MusicSortMode(val label: String) {
    SONGS("Songs (A-Z)"),
    ARTIST("Artist (A-Z)"),
    GENRE("Genre")
}

fun sortMusicTracks(tracks: List<RadioTrack>, mode: MusicSortMode): List<RadioTrack> {
    return when (mode) {
        MusicSortMode.SONGS -> tracks.sortedBy { it.title.lowercase() }
        MusicSortMode.ARTIST -> tracks.sortedBy { it.artist.lowercase() }
        MusicSortMode.GENRE -> tracks.sortedBy { it.reason.lowercase() }
    }
}

@Composable
fun MusicScreen(
    userSettings: UserSettings,
    settingsRepository: UserSettingsRepository,
    okHttpClient: OkHttpClient,
    searchRepo: YouTubeSearchRepository,
    playlistStore: PlaylistStore? = null,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    reloadTick: Int = 0,
    onPlaySong: (title: String, artist: String, videoId: String, thumbnailUrl: String?) -> Unit = { _, _, _, _ -> },
    onPlayQueue: (List<RadioTrack>) -> Unit = {},
    onPlayNormalQueue: (List<RadioTrack>, Int) -> Unit = { _, _ -> },
    onDownloadSong: (RadioTrack) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenListenTogether: (() -> Unit)? = null,
    listenTogetherActive: Boolean = false,
    // Owned by MainActivity, which draws the search bar as a haze-source sibling.
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    onMusicSearchBarStateChanged: (MusicSearchBarState?) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val database = remember(context) { FrontPorchDatabase.getDatabase(context) }
    val downloadedEntities by database.downloadedVideoDao().observeAll().collectAsState(initial = emptyList())

    val isAudioItem: (DownloadedVideoEntity) -> Boolean = { item ->
        item.localVideoPath.endsWith(".m4a", ignoreCase = true) ||
            item.localVideoPath.contains("m4a", ignoreCase = true) ||
            item.localVideoPath.endsWith(".mp3", ignoreCase = true) ||
            item.localVideoPath.endsWith(".aac", ignoreCase = true)
    }

    val downloadedMusicTracks = remember(downloadedEntities) {
        downloadedEntities.filter { isAudioItem(it) }.map { entity ->
            RadioTrack(
                title = entity.title,
                artist = entity.channelName,
                reason = "Downloaded Song",
                searchQuery = "${entity.title} ${entity.channelName}",
                thumbnailUrl = entity.localThumbnailPath ?: "https://i.ytimg.com/vi/${entity.videoId}/mqdefault.jpg",
                videoId = entity.videoId
            )
        }
    }

    var showDownloadedMusicView by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(MusicSortMode.SONGS) }
    var showSortMenu by remember { mutableStateOf(false) }

    val playlists by (playlistStore?.playlists ?: flowOf(emptyList())).collectAsState(initial = emptyList())
    var baseSongs by remember { mutableStateOf<List<RadioTrack>>(emptyList()) }
    var continueListeningSongs by remember { mutableStateOf<List<RadioTrack>>(emptyList()) }
    var continueSourceSize by remember { mutableStateOf(0) }
    var activeDetailGenre by remember { mutableStateOf<String?>(null) }

    var showGenrePicker by remember { mutableStateOf(false) }

    LaunchedEffect(userSettings.musicGenres) {
        iTunesGenreRepository.preloadGenres(okHttpClient, userSettings.musicGenres)
    }

    var isGeneratingRadio by remember { mutableStateOf(false) }
    // AI Radio is only useful with a Gemini key; hide the star until one is configured.
    val hasGeminiKey = userSettings.geminiApiKey.orEmpty().trim().isNotBlank()

    var searchResults by remember { mutableStateOf<List<RadioTrack>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        kotlinx.coroutines.delay(350L)
        val page = runCatching {
            searchRepo.searchFirstPage(searchQuery)
        }.getOrNull()
        searchResults = page?.items
            ?.filterIsInstance<YouTubeSearchResult.Video>()
            ?.map { video ->
                RadioTrack(
                    title = video.title,
                    artist = video.channelName,
                    reason = "YouTube Music Search",
                    searchQuery = "${video.title} ${video.channelName}",
                    thumbnailUrl = video.thumbnailUrl,
                    videoId = video.id
                )
            }.orEmpty()
        isSearching = false
    }

    val continueListeningUi = remember(continueListeningSongs) {
        continueListeningSongs.map { track ->
            MusicTrackUi(
                id = track.videoId ?: track.title,
                title = track.title,
                artist = track.artist,
                artworkUrl = track.thumbnailUrl,
                subtitle = track.reason
            )
        }
    }

    val likedSongsUi = remember(baseSongs, userSettings.likedSongIds) {
        baseSongs.filter { SongFeedback.isLiked(userSettings.likedSongIds, it.title, it.artist, it.videoId) }
            .map { track ->
                MusicTrackUi(
                    id = track.videoId ?: track.title,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.thumbnailUrl
                )
            }
    }

    val genreGradients = remember {
        listOf(
            Color(0xFFFA243C) to Color(0xFFFF5E62),
            Color(0xFF8E2DE2) to Color(0xFF4A00E0),
            Color(0xFF00C6FF) to Color(0xFF0072FF),
            Color(0xFFF857A6) to Color(0xFFFF5858),
            Color(0xFF11998E) to Color(0xFF38EF7D),
            Color(0xFFFF8008) to Color(0xFFFFC837)
        )
    }

    val genresUi = remember(userSettings.musicGenres) {
        MusicGenreCatalog.visibleInCatalogOrder(userSettings.musicGenres).mapIndexed { index, genre ->
            val (start, end) = genreGradients[index % genreGradients.size]
            MusicGenreUi(
                id = genre,
                name = genre,
                accentStart = start,
                accentEnd = end
            )
        }
    }

    // Resolves the video, records where playback came from, and starts the podcast player.
    fun playSong(track: RadioTrack, sourceType: String = "", sourceId: String? = null, position: Int = -1) {
        scope.launch {
            // Curated/radio tracks usually carry a resolved videoId already. Searching again
            // added a full Innertube round trip (and a visible pause) before every play.
            val knownId = track.resolvedVideoId.takeIf { it.isNotBlank() }
            val videoItem = if (knownId == null) {
                runCatching { searchRepo.searchFirstPage(track.searchQuery) }.getOrNull()
                    ?.items?.filterIsInstance<YouTubeSearchResult.Video>()?.firstOrNull()
            } else {
                null
            }
            val videoId = knownId ?: videoItem?.id.orEmpty()
            val appleArtwork = SongArtworkResolver.fetchAppleMusicArtwork(
                okHttpClient = okHttpClient,
                title = track.title,
                artist = track.artist
            )
            val artwork = appleArtwork
                ?: track.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: videoItem?.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: videoId.takeIf { it.isNotBlank() }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
            settingsRepository.recordMusicPlayback(
                title = track.title,
                artist = track.artist,
                videoId = videoId,
                thumbnailUrl = artwork,
                sourceType = sourceType,
                sourceId = sourceId,
                position = position
            )
            onPlaySong(track.title, track.artist, videoId, artwork)
        }
    }

    // Fallback songs (used for AI-radio instant seed / empty states).
    val loadSongs: () -> Unit = {
        if (baseSongs.isEmpty()) {
            baseSongs = listOf(
            RadioTrack("Starboy", "The Weeknd", "Top hit", "Starboy The Weeknd", "https://i.ytimg.com/vi/34Na4j8AVgA/mqdefault.jpg"),
            RadioTrack("Get Lucky", "Daft Punk ft. Pharrell Williams", "Top hit", "Get Lucky Daft Punk", "https://i.ytimg.com/vi/5NV6Rdv1a3I/mqdefault.jpg"),
            RadioTrack("Instant Crush", "Daft Punk ft. Julian Casablancas", "Top hit", "Instant Crush Daft Punk", "https://i.ytimg.com/vi/a5uQMwRMHcs/mqdefault.jpg"),
            RadioTrack("The Less I Know The Better", "Tame Impala", "Top hit", "The Less I Know The Better Tame Impala", "https://i.ytimg.com/vi/sBzrzS1Ag_g/mqdefault.jpg"),
            RadioTrack("Midnight City", "M83", "Top hit", "Midnight City M83", "https://i.ytimg.com/vi/dX3k_QDnzHE/mqdefault.jpg"),
            RadioTrack("New Gold", "Gorillaz ft. Tame Impala & Bootie Brown", "Top hit", "New Gold Gorillaz", "https://i.ytimg.com/vi/qJa-VFwPpYA/mqdefault.jpg"),
            RadioTrack("Feel Good Inc.", "Gorillaz", "Top hit", "Feel Good Inc Gorillaz", "https://i.ytimg.com/vi/HyHNuVaZJ-k/mqdefault.jpg"),
            RadioTrack("Levitating", "Dua Lipa", "Top hit", "Levitating Dua Lipa", "https://i.ytimg.com/vi/TUVcZfQe-Kw/mqdefault.jpg"),
            RadioTrack("As It Was", "Harry Styles", "Top hit", "As It Was Harry Styles", "https://i.ytimg.com/vi/H5v3kku4y6Q/mqdefault.jpg"),
            RadioTrack("Stay", "The Kid LAROI & Justin Bieber", "Top hit", "Stay The Kid LAROI", "https://i.ytimg.com/vi/kTJczUoc26U/mqdefault.jpg")
            )
        }
    }

    LaunchedEffect(userSettings.geminiApiKey) {
        loadSongs()
    }

    // Rebuild on every playback change so the list follows the last playlist / genre,
    // and persist the ordered result so the same queue survives an app restart.
    LaunchedEffect(userSettings, playlists, baseSongs) {
        val rebuilt = buildContinueListening(userSettings, playlists, baseSongs)
        continueListeningSongs = rebuilt.tracks
        continueSourceSize = rebuilt.sourceSize

        // Don't overwrite a valid saved queue with an empty/transient result (e.g. while
        // playlists are still loading after app restart).
        val shouldPersist = rebuilt.tracks.isNotEmpty() || userSettings.lastPlayedSongTitle.isNullOrBlank()
        val encoded = encodeTracks(rebuilt.tracks)
        if (shouldPersist && (
                userSettings.continueListeningTracksJson != encoded ||
                userSettings.continueListeningSourceType != rebuilt.sourceType ||
                userSettings.continueListeningSourceId != rebuilt.sourceId ||
                userSettings.continueListeningSourceSize != rebuilt.sourceSize
            )
        ) {
            settingsRepository.saveContinueListening(
                tracksJson = encoded,
                sourceType = rebuilt.sourceType,
                sourceId = rebuilt.sourceId,
                sourceSize = rebuilt.sourceSize
            )
        }
    }

    FrontPorchMusicTheme {
        if (showGenrePicker) {
            GenrePickerScreen(
                visibleGenres = userSettings.musicGenres,
                onToggleGenre = { genre, added ->
                    scope.launch { settingsRepository.setMusicGenreAdded(genre, added) }
                },
                onBack = { showGenrePicker = false },
                bottomContentPadding = bottomContentPadding,
                hazeState = hazeState,
                glassStyle = glassStyle
            )
        } else if (activeDetailGenre != null) {
            GenreDetailScreen(
                genre = activeDetailGenre!!,
                userSettings = userSettings,
                settingsRepository = settingsRepository,
                okHttpClient = okHttpClient,
                searchRepo = searchRepo,
                onBack = { activeDetailGenre = null },
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                onPlaySong = onPlaySong,
                onPlayNormalQueue = onPlayNormalQueue,
                onDownloadSong = onDownloadSong
            )
        } else {
            val context = LocalContext.current
            val palette = rememberMusicThemePalette()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.backgroundBrush)
    ) {
        // The search bar floats over the list (transparent surround, like the
        // bottom tab bar and Play All pill) instead of occupying a Column slot:
        // in a slot the list viewport starts below the bar, so scrolling artwork
        // was hard-clipped in a straight line at the bar's bottom edge. The bar
        // itself is drawn by MainActivity as a haze-source sibling (like the
        // tab bar) so its blur/color match; MusicScreen only reports the
        // trailing icons, whose state and handlers live here.
        val musicSearchBarState = remember(
            showDownloadedMusicView, isGeneratingRadio, listenTogetherActive,
            hasGeminiKey, userSettings, baseSongs, continueListeningSongs, palette
        ) {
            MusicSearchBarState(trailingAction = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    onOpenListenTogether?.let { onOpen ->
                        IconButton(
                            onClick = onOpen,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = "Listen Together",
                                tint = if (listenTogetherActive) palette.accentRed else palette.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { showDownloadedMusicView = !showDownloadedMusicView },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = "Music Downloads",
                            tint = if (showDownloadedMusicView) palette.accentRed else palette.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (hasGeminiKey) {
                        IconButton(
                            onClick = {
                                if (isGeneratingRadio) return@IconButton

                                val likedSet = userSettings.likedSongIds
                                val lastGenreId = if (userSettings.lastPlayedSourceType == "genre" && !userSettings.lastPlayedSourceId.isNullOrBlank()) {
                                    userSettings.lastPlayedSourceId
                                } else null
                                val genreSongs = lastGenreId?.let { iTunesGenreRepository.getPreloadedSongsForGenre(it).ifEmpty { getFallbackSongsForGenre(it) } } ?: emptyList()
                                fun isTrackLiked(track: RadioTrack): Boolean =
                                    SongFeedback.isLiked(likedSet, track.title, track.artist, track.videoId)
                                // Hearts only: red (liked) songs seed first, everything
                                // else is neutral fallback — dislikes are ignored.
                                val likedGenreSongs = genreSongs.filter { isTrackLiked(it) }
                                val likedAnySongs = baseSongs.filter { isTrackLiked(it) }
                                val seedPool: List<RadioTrack> = when {
                                    likedGenreSongs.isNotEmpty() -> likedGenreSongs
                                    likedAnySongs.isNotEmpty() -> likedAnySongs
                                    genreSongs.isNotEmpty() -> genreSongs
                                    continueListeningSongs.isNotEmpty() -> continueListeningSongs
                                    else -> baseSongs
                                }
                                val seed = if (seedPool.isNotEmpty()) seedPool.random() else null
                                val seedTrack = seed ?: RadioTrack("Blinding Lights", "The Weeknd", "Starter", "Blinding Lights The Weeknd official audio", "https://i.ytimg.com/vi/4NRXx6U8ABQ/mqdefault.jpg")
                                onPlayQueue(listOf(seedTrack))
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            if (isGeneratingRadio) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accentRed)
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "AI Radio Station",
                                    tint = palette.accentRed,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            })
        }
        LaunchedEffect(musicSearchBarState) { onMusicSearchBarStateChanged(musicSearchBarState) }
        DisposableEffect(Unit) { onDispose { onMusicSearchBarStateChanged(null) } }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // Reserve the floating bar's height (52.dp) plus its top inset
            // and the original 16.dp gap, so the first item rests exactly
            // where it did in the old Column layout.
            contentPadding = PaddingValues(
                start = 20.dp + startContentPadding,
                end = 20.dp + endContentPadding,
                top = topContentPadding + 52.dp + 16.dp,
                bottom = bottomContentPadding + 110.dp
            ),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            if (showDownloadedMusicView) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Downloaded Music (${downloadedMusicTracks.size})",
                            color = palette.textPrimary,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = "Sort Music",
                                    tint = palette.textPrimary
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                MusicSortMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text(mode.label) },
                                        onClick = {
                                            sortMode = mode
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                val sortedList = sortMusicTracks(downloadedMusicTracks, sortMode)
                if (sortedList.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No downloaded music songs yet.\nLong press any song to download it for offline playback.",
                                color = palette.textSecondary,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    itemsIndexed(sortedList, key = { _, song -> song.videoId ?: song.title }) { index, song ->
                        SongRowItem(
                            song = song,
                            isLiked = SongFeedback.isLiked(userSettings.likedSongIds, song.title, song.artist, song.videoId),
                            onLikeChanged = { liked ->
                                scope.launch { settingsRepository.setSongLiked(song.title, song.artist, song.videoId, liked) }
                            },
                            onDownloadClick = null,
                            okHttpClient = okHttpClient,
                            onClick = { onPlayNormalQueue(sortedList, index) }
                        )
                    }
                }
            } else if (searchQuery.isNotBlank()) {
                item {
                    Text(
                        text = "Search Results",
                        color = palette.textPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (isSearching) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = palette.accentRed)
                        }
                    }
                } else if (searchResults.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No songs found for \"$searchQuery\"",
                                color = palette.textSecondary,
                                fontSize = 15.sp
                            )
                        }
                    }
                } else {
                    items(searchResults.chunked(2)) { rowSongs ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowSongs.forEachIndexed { idx, song ->
                                val songIndex = searchResults.indexOf(song).takeIf { it >= 0 } ?: idx
                                SongGridCard(
                                    song = song,
                                    isLastPlayed = false,
                                    modifier = Modifier.weight(1f),
                                    okHttpClient = okHttpClient,
                                    onDownloadClick = { onDownloadSong(song) },
                                    onClick = {
                                        scope.launch {
                                            settingsRepository.recordMusicPlayback(
                                                title = song.title,
                                                artist = song.artist,
                                                videoId = song.resolvedVideoId.ifBlank { song.videoId.orEmpty() },
                                                thumbnailUrl = song.thumbnailUrl,
                                                sourceType = "search",
                                                sourceId = searchQuery,
                                                position = songIndex
                                            )
                                        }
                                        onPlayNormalQueue(searchResults, songIndex)
                                    }
                                )
                            }
                            if (rowSongs.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                // Top bold editorial header
                item {
                    Text(
                        text = "Listen Now",
                        color = palette.textPrimary,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp
                    )
                }

                // 1. Continue Listening: 2 songs side-by-side fitting the display
                item {
                    val displaySongs = continueListeningSongs.take(2)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Continue Listening", palette = palette)
                        if (displaySongs.isEmpty()) {
                            val hasContinueSource = !userSettings.lastPlayedSongTitle.isNullOrBlank() &&
                                (userSettings.lastPlayedSourceType == "genre" ||
                                    userSettings.lastPlayedSourceType == "playlist") &&
                                !userSettings.lastPlayedSourceId.isNullOrBlank()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (hasContinueSource) {
                                        "Loading your last playlist/genre..."
                                    } else {
                                        "Play a song from a genre or playlist to build Continue Listening"
                                    },
                                    color = palette.textSecondary,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                displaySongs.forEachIndexed { index, song ->
                                    val trackUi = MusicTrackUi(
                                        id = song.videoId ?: song.title,
                                        title = song.title,
                                        artist = song.artist,
                                        artworkUrl = song.thumbnailUrl,
                                        subtitle = song.reason
                                    )
                                    ContinueListeningCard(
                                        track = trackUi,
                                        modifier = Modifier.weight(1f),
                                        palette = palette,
                                        onClick = {
                                            val storedPosition = userSettings.lastPlayedSongPosition
                                            val position = if (storedPosition < 0 || continueSourceSize <= 0) {
                                                -1
                                            } else if (index == 0) {
                                                storedPosition
                                            } else {
                                                (storedPosition + index) % continueSourceSize
                                            }
                                            scope.launch {
                                                settingsRepository.recordMusicPlayback(
                                                    title = song.title,
                                                    artist = song.artist,
                                                    videoId = song.resolvedVideoId.ifBlank { song.videoId.orEmpty() },
                                                    thumbnailUrl = song.thumbnailUrl,
                                                    sourceType = userSettings.lastPlayedSourceType.orEmpty(),
                                                    sourceId = userSettings.lastPlayedSourceId,
                                                    position = position
                                                )
                                            }
                                            onPlayNormalQueue(displaySongs, index)
                                        }
                                    )
                                }
                                if (displaySongs.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // 2. Liked Songs: Single rounded card container holding up to 5 compact rows
                item {
                    val likedList = remember(baseSongs, continueListeningSongs, userSettings.likedSongIds) {
                        val pool = (baseSongs + continueListeningSongs).distinctBy { it.videoId ?: it.title }
                        pool.filter { SongFeedback.isLiked(userSettings.likedSongIds, it.title, it.artist, it.videoId) }
                            .take(5)
                    }
                    if (likedList.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionHeader(
                                title = "Liked Songs",
                                onActionClick = {
                                    if (likedList.isNotEmpty()) {
                                        onPlayNormalQueue(likedList, 0)
                                    }
                                },
                                palette = palette
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.surface)
                            ) {
                                likedList.forEachIndexed { index, song ->
                                    val trackUi = MusicTrackUi(
                                        id = song.videoId ?: song.title,
                                        title = song.title,
                                        artist = song.artist,
                                        artworkUrl = song.thumbnailUrl
                                    )
                                    LikedSongRow(
                                        track = trackUi,
                                        palette = palette,
                                        onClick = {
                                            val matchIdx = likedList.indexOf(song).coerceAtLeast(0)
                                            onPlayNormalQueue(likedList, matchIdx)
                                        }
                                    )
                                    if (index < likedList.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                                            thickness = 0.5.dp,
                                            color = palette.divider
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Genres: 2-column grid of rounded gradient tiles
                item {
                    val genreGradients = remember {
                        listOf(
                            Color(0xFFFA243C) to Color(0xFFFF5E62),
                            Color(0xFF8E2DE2) to Color(0xFF4A00E0),
                            Color(0xFF00C6FF) to Color(0xFF0072FF),
                            Color(0xFFF857A6) to Color(0xFFFF5858),
                            Color(0xFF11998E) to Color(0xFF38EF7D),
                            Color(0xFFFF8008) to Color(0xFFFFC837)
                        )
                    }
                    val genresUi = remember(userSettings.musicGenres) {
                        MusicGenreCatalog.visibleInCatalogOrder(userSettings.musicGenres)
                            .mapIndexed { index, genre ->
                            val (start, end) = genreGradients[index % genreGradients.size]
                            MusicGenreUi(
                                id = genre,
                                name = genre,
                                accentStart = start,
                                accentEnd = end
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Genres",
                                color = palette.textPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp
                            )
                            TextButton(
                                onClick = { showGenrePicker = true },
                                colors = ButtonDefaults.textButtonColors(contentColor = palette.textSecondary)
                            ) {
                                Icon(imageVector = Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add / Hide")
                            }
                        }
                        if (genresUi.isEmpty()) {
                            // Fresh start (or every genre hidden): the catalogue
                            // is still on the phone, just nothing is showing yet.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "No genres on the Music tab yet.",
                                    color = palette.textSecondary,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = { showGenrePicker = true },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.accentRed,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add genres")
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                genresUi.chunked(2).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        rowItems.forEach { genreUi ->
                                            GenreTile(
                                                genre = genreUi,
                                                onClick = { activeDetailGenre = genreUi.name },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val currentPlayableTracks = remember(showDownloadedMusicView, downloadedMusicTracks, searchResults, continueListeningSongs, sortMode, searchQuery) {
            val raw = when {
                showDownloadedMusicView -> downloadedMusicTracks
                searchQuery.isNotBlank() -> searchResults
                else -> continueListeningSongs
            }
            sortMusicTracks(raw, sortMode)
        }

        if (currentPlayableTracks.isNotEmpty()) {
            // Centered within the content paddings, not the full screen: in
            // landscape the right half is taken by the expanded player panel,
            // and a full-width-centered pill would slide underneath it.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = startContentPadding,
                        end = endContentPadding,
                        bottom = bottomContentPadding + 12.dp
                    ),
                contentAlignment = Alignment.BottomCenter
            ) {
            Surface(
                modifier = Modifier
                    .zIndex(5f)
                    .shadow(8.dp, RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50)),
                color = palette.surface,
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(
                        onClick = { onPlayNormalQueue(currentPlayableTracks, 0) },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accentRed,
                            contentColor = Color.White
                        )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "Play All",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play All", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .width(1.dp)
                            .height(24.dp),
                        color = palette.divider
                    ) {}

                    Button(
                        onClick = { onPlayNormalQueue(currentPlayableTracks.shuffled(), 0) },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.surfaceElevated,
                            contentColor = palette.textPrimary
                        )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Shuffle,
                                contentDescription = "Shuffle",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Shuffle", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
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

/**
 * Add/Hide picker over the fixed Apple genre catalogue.
 *
 * There is no free-text genre entry: a genre is either added to the Music
 * tab or hidden from it. Hiding only turns the tile off — the genre stays
 * in [MusicGenreCatalog] on the phone and can be re-added here at any time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenrePickerScreen(
    visibleGenres: List<String>,
    onToggleGenre: (genre: String, added: Boolean) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp = 0.dp,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null
) {
    BackHandler(onBack = onBack)

    val visibleSet = remember(visibleGenres) { visibleGenres.toSet() }
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().coerceAtLeast(36.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Bottom clearance matches the main list (bottomContentPadding is the
        // floating tab bar's height): without it the last row sits underneath
        // the tab bar and cannot be scrolled clear of it. Top clearance makes
        // room for the frosted header overlay below, so rows scroll under it.
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarsTop + 64.dp + 16.dp,
                bottom = 16.dp + bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(MusicGenreCatalog.ALL, key = { it }) { genre ->
                    val added = genre in visibleSet
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = genre,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (added) "On Music tab" else "Hidden",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (added) {
                                OutlinedButton(onClick = { onToggleGenre(genre, false) }) {
                                    Text("Hide")
                                }
                            } else {
                                Button(
                                    onClick = { onToggleGenre(genre, true) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFFA243C),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add")
                                }
                            }
                        }
                    }
                }
        }

        // Transparent frosted header over the scrolling list, using the same
        // glass recipe as the tab bar (shared Haze state over the full-screen
        // haze source in MainActivity). Rows blur underneath it as they pass.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = statusBarsTop)
                .fillMaxWidth()
                .height(64.dp)
                .zIndex(1f)
                .frostedGlass(
                    hazeState = hazeState,
                    glassStyle = glassStyle,
                    shape = androidx.compose.ui.graphics.RectangleShape,
                    elevation = 0.dp
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text(
                        text = "Genres",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${visibleSet.size} of ${MusicGenreCatalog.ALL.size} on Music tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenreDetailScreen(
    genre: String,
    userSettings: UserSettings,
    settingsRepository: UserSettingsRepository,
    okHttpClient: OkHttpClient,
    searchRepo: YouTubeSearchRepository,
    onBack: () -> Unit,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    onPlaySong: (title: String, artist: String, videoId: String, thumbnailUrl: String?) -> Unit,
    onPlayNormalQueue: (List<RadioTrack>, Int) -> Unit = { _, _ -> },
    onDownloadSong: (RadioTrack) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    // Seed instantly from the preload cache when available; the effect below
    // refreshes from Apple Music. Keyed by genre so switching genres never
    // shows the previous genre's chart.
    var genreSongs by remember(genre) {
        mutableStateOf(iTunesGenreRepository.getPreloadedSongsForGenre(genre))
    }
    var isLoading by remember(genre) { mutableStateOf(genreSongs.isEmpty()) }
    var loadFailed by remember(genre) { mutableStateOf(false) }
    var reloadTick by remember(genre) { mutableIntStateOf(0) }

    BackHandler(onBack = onBack)

    // Remember the genre and position so Continue Listening can resume this list.
    fun playGenreSong(track: RadioTrack, index: Int) {
        scope.launch {
            settingsRepository.recordMusicPlayback(
                title = track.title,
                artist = track.artist,
                videoId = track.videoId.orEmpty(),
                thumbnailUrl = track.thumbnailUrl,
                sourceType = "genre",
                sourceId = genre,
                position = if (genreSongs.isEmpty()) -1 else index.coerceIn(0, genreSongs.lastIndex)
            )
        }
        val queue = if (genreSongs.isNotEmpty()) genreSongs else listOf(track)
        val start = if (genreSongs.isNotEmpty()) index.coerceIn(0, genreSongs.lastIndex) else 0
        onPlayNormalQueue(queue, start)
    }

    // Load this genre's Apple Music Top 100 (e.g. Country → the Country chart,
    // Rock → the Rock chart). Falls back to a small curated list only when
    // Apple returns nothing (offline, or a genre Apple has no songs for).
    LaunchedEffect(genre, reloadTick) {
        isLoading = genreSongs.isEmpty()
        val songs = iTunesGenreRepository.getSongsForGenre(okHttpClient, genre, limit = 100)
        if (songs.isNotEmpty()) {
            genreSongs = songs
            loadFailed = false
        } else if (genreSongs.isEmpty()) {
            genreSongs = getFallbackSongsForGenre(genre)
            loadFailed = true
        }
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(genre, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (genreSongs.isNotEmpty()) {
                                playGenreSong(genreSongs.first(), 0)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play $genre"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (isLoading && genreSongs.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = "Loading Top 100 $genre songs from Apple Music…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                // Same as the main list: bottom clearance in contentPadding so the
                // viewport extends to the screen edge instead of clipping cards.
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottomContentPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Top 100 $genre",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (loadFailed) {
                                    "Apple Music chart unavailable — showing picks instead"
                                } else {
                                    "Apple Music • ${genreSongs.size} songs"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (genreSongs.isNotEmpty() && !loadFailed) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                ) {
                                    Button(onClick = { playGenreSong(genreSongs.first(), 0) }) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Play All")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val shuffled = genreSongs.shuffled()
                                            val first = shuffled.first()
                                            scope.launch {
                                                settingsRepository.recordMusicPlayback(
                                                    title = first.title,
                                                    artist = first.artist,
                                                    videoId = first.videoId.orEmpty(),
                                                    thumbnailUrl = first.thumbnailUrl,
                                                    sourceType = "genre",
                                                    sourceId = genre,
                                                    position = genreSongs.indexOf(first).coerceAtLeast(0)
                                                )
                                            }
                                            onPlayNormalQueue(shuffled, 0)
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Shuffle,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Shuffle")
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(genreSongs, key = { index, _ -> index }) { index, song ->
                        SongRowItem(
                            song = song,
                            rank = index + 1,
                            isLiked = SongFeedback.isLiked(
                                userSettings.likedSongIds,
                                song.title,
                                song.artist,
                                song.videoId
                            ),
                            onLikeChanged = { liked ->
                                scope.launch {
                                    settingsRepository.setSongLiked(song.title, song.artist, song.videoId, liked)
                                }
                            },
                            onDownloadClick = { onDownloadSong(song) },
                            okHttpClient = okHttpClient,
                            onClick = { playGenreSong(song, index) }
                        )
                    }

                    if (loadFailed) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Couldn't load the Apple Music Top 100 for $genre.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                TextButton(onClick = { reloadTick++ }) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SongArtwork(
    thumbnailUrl: String?,
    title: String? = null,
    artist: String? = null,
    okHttpClient: OkHttpClient? = null,
    modifier: Modifier = Modifier,
    cornerSize: Dp = 8.dp
) {
    var appleArtworkUrl by remember(title, artist, thumbnailUrl) { mutableStateOf<String?>(null) }

    // Chart/search tracks already carry Apple artwork (mzstatic); re-resolving
    // it per row would fire a search request for every song in a Top 100 list.
    val alreadyAppleArtwork = thumbnailUrl?.contains("mzstatic.com") == true
    if (!alreadyAppleArtwork && !title.isNullOrBlank() && !artist.isNullOrBlank() && okHttpClient != null) {
        LaunchedEffect(title, artist, thumbnailUrl) {
            val resolved = SongArtworkResolver.fetchAppleMusicArtwork(okHttpClient, title, artist)
            if (!resolved.isNullOrBlank()) {
                appleArtworkUrl = resolved
            }
        }
    }

    val displayUrl = remember(appleArtworkUrl, thumbnailUrl) {
        appleArtworkUrl ?: thumbnailUrl?.let { url ->
            if (url.contains("mqdefault.jpg")) url.replace("mqdefault.jpg", "hqdefault.jpg") else url
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerSize))
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.secondaryContainer
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (displayUrl.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        } else {
            AsyncImage(
                model = displayUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                error = ColorPainter(MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongGridCard(
    song: RadioTrack?,
    isLastPlayed: Boolean,
    modifier: Modifier = Modifier,
    okHttpClient: OkHttpClient? = null,
    onDownloadClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    if (song == null) {
        Card(
            modifier = modifier
                .height(80.dp)
                .clip(RoundedCornerShape(14.dp)),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            )
        ) { }
        return
    }

    Card(
        modifier = modifier
            .height(80.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onDownloadClick?.invoke() }
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongArtwork(
                thumbnailUrl = song.thumbnailUrl,
                title = song.title,
                artist = song.artist,
                okHttpClient = okHttpClient,
                cornerSize = 10.dp,
                modifier = Modifier.size(56.dp)
            )

            Column(modifier = Modifier.weight(1f)) {
                if (isLastPlayed) {
                    Text(
                        text = "LAST PLAYED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Song • ${song.artist}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun GenreCard(
    genre: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = genre,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRowItem(
    song: RadioTrack,
    isLiked: Boolean,
    rank: Int? = null,
    onLikeChanged: (Boolean) -> Unit,
    onDownloadClick: (() -> Unit)? = null,
    okHttpClient: OkHttpClient? = null,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onDownloadClick?.invoke() }
            ),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (rank != null) {
                Text(
                    text = rank.toString(),
                    modifier = Modifier
                        .width(30.dp)
                        .padding(end = 4.dp),
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (rank in 1..3) FontWeight.Bold else FontWeight.Medium,
                    color = if (rank in 1..3) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SongArtwork(
                    thumbnailUrl = song.thumbnailUrl,
                    title = song.title,
                    artist = song.artist,
                    okHttpClient = okHttpClient,
                    cornerSize = 6.dp,
                    modifier = Modifier.size(44.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // Single heart toggle (same icon as the Liked Songs rows): red
            // means liked, gray means neutral — there is no dislike anymore.
            IconButton(onClick = { onLikeChanged(!isLiked) }, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = if (isLiked) "Unlike" else "Like",
                    tint = if (isLiked) Color(0xFFFA243C) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

fun getFallbackSongsForGenre(genre: String): List<RadioTrack> {
    return when (genre.lowercase()) {
        "christian" -> listOf(
            RadioTrack("Way Maker", "Sinach", "Powerful worship anthem", "Way Maker Sinach", "https://i.ytimg.com/vi/QM8jQHE5AAk/mqdefault.jpg"),
            RadioTrack("Goodness of God", "CeCe Winans", "Inspirational gospel", "Goodness of God CeCe Winans", "https://i.ytimg.com/vi/9sE5kEnitqE/mqdefault.jpg"),
            RadioTrack("Oceans (Where Feet May Fail)", "Hillsong UNITED", "Worship classic", "Oceans Hillsong UNITED", "https://i.ytimg.com/vi/dy9nwe9_xzw/mqdefault.jpg"),
            RadioTrack("King of Kings", "Hillsong Worship", "Majestic worship song", "King of Kings Hillsong Worship", "https://i.ytimg.com/vi/dQl4izxPeNU/mqdefault.jpg"),
            RadioTrack("Trust in God", "Elevation Worship", "Uplifting faith song", "Trust in God Elevation Worship", "https://i.ytimg.com/vi/QS04WbSnxok/mqdefault.jpg"),
            RadioTrack("Gratitude", "Brandon Lake", "Heartfelt worship", "Gratitude Brandon Lake", "https://i.ytimg.com/vi/dQdfs5S6jyA/mqdefault.jpg"),
            RadioTrack("Canvas", "Chris Tomlin", "Modern Christian hit", "Canvas Chris Tomlin", "https://i.ytimg.com/vi/OcDRp0zWGIw/mqdefault.jpg"),
            RadioTrack("Rescue", "Lauren Daigle", "Encouraging ballad", "Rescue Lauren Daigle", "https://i.ytimg.com/vi/gYR0xP1j4PY/mqdefault.jpg"),
            RadioTrack("Jireh", "Elevation Worship & Maverick City Music", "Powerful anthem", "Jireh Elevation Worship", "https://i.ytimg.com/vi/mC-zw0zCCtg/mqdefault.jpg"),
            RadioTrack("In Jesus Name", "Katy Nichole", "Viral faith song", "In Jesus Name Katy Nichole", "https://i.ytimg.com/vi/ihrUIPfvTh8/mqdefault.jpg")
        )
        "gospel" -> listOf(
            RadioTrack("Melodies from Heaven", "Kirk Franklin", "Gospel classic", "Melodies from Heaven Kirk Franklin", "https://i.ytimg.com/vi/_OZ5slPSk2E/mqdefault.jpg"),
            RadioTrack("I Smile", "Kirk Franklin", "Upbeat inspirational", "I Smile Kirk Franklin", "https://i.ytimg.com/vi/Z8SPwT3nQZ8/mqdefault.jpg"),
            RadioTrack("Take Me Back", "Andraé Crouch", "Traditional gospel", "Take Me Back Andrae Crouch", "https://i.ytimg.com/vi/a0I9iEUfRvI/mqdefault.jpg"),
            RadioTrack("Total Praise", "Richard Smallwood", "Choral gospel masterpiece", "Total Praise Richard Smallwood", "https://i.ytimg.com/vi/wVmwuCaUplU/mqdefault.jpg"),
            RadioTrack("You Deserve My Praise", "J.J. Hairston", "Praise and worship", "You Deserve My Praise JJ Hairston", "https://i.ytimg.com/vi/BdmxFS7kyMM/mqdefault.jpg"),
            RadioTrack("Optimistic", "Sounds of Blackness", "Soulful gospel", "Optimistic Sounds of Blackness", "https://i.ytimg.com/vi/Xtne9ojsbBM/mqdefault.jpg")
        )
        "classical" -> listOf(
            RadioTrack("Moonlight Sonata", "Beethoven", "Piano masterpiece", "Moonlight Sonata Beethoven", "https://i.ytimg.com/vi/4Tr0otuiQuU/mqdefault.jpg"),
            RadioTrack("The Four Seasons: Winter", "Vivaldi", "Baroque violin concertos", "Vivaldi Winter Four Seasons", "https://i.ytimg.com/vi/tJAQI7PVofQ/mqdefault.jpg"),
            RadioTrack("Clair de Lune", "Claude Debussy", "Impressionist piano", "Clair de Lune Debussy", "https://i.ytimg.com/vi/WNcsUNKlAKw/mqdefault.jpg"),
            RadioTrack("Canon in D", "Johann Pachelbel", "Classical wedding standard", "Canon in D Pachelbel", "https://i.ytimg.com/vi/NlprozGcs80/mqdefault.jpg"),
            RadioTrack("Nocturne Op. 9 No. 2", "Frédéric Chopin", "Romantic piano", "Nocturne Op 9 No 2 Chopin", "https://i.ytimg.com/vi/9E6b3swbnWg/mqdefault.jpg"),
            RadioTrack("Gymnopédie No. 1", "Erik Satie", "Ambient classical", "Gymnopedie No 1 Satie", "https://i.ytimg.com/vi/S-Xm7s9eGxU/mqdefault.jpg")
        )
        "country" -> listOf(
            RadioTrack("Tennessee Whiskey", "Chris Stapleton", "Smooth country blues", "Tennessee Whiskey Chris Stapleton", "https://i.ytimg.com/vi/4zAThXFOy2c/mqdefault.jpg"),
            RadioTrack("Broken Halos", "Chris Stapleton", "Soulful country hit", "Broken Halos Chris Stapleton", "https://i.ytimg.com/vi/sI0TeFf6uD8/mqdefault.jpg"),
            RadioTrack("Ring of Fire", "Johnny Cash", "Country legend", "Ring of Fire Johnny Cash", "https://i.ytimg.com/vi/1WaV2x8GXj0/mqdefault.jpg"),
            RadioTrack("Take Me Home, Country Roads", "John Denver", "Folk country anthem", "Take Me Home Country Roads John Denver", "https://i.ytimg.com/vi/1vrEljMfXYo/mqdefault.jpg"),
            RadioTrack("Jolene", "Dolly Parton", "Timeless country classic", "Dolly Parton Jolene", "https://i.ytimg.com/vi/Ixrje2rXLMA/mqdefault.jpg"),
            RadioTrack("Humble and Kind", "Tim McGraw", "Heartfelt country", "Humble and Kind Tim McGraw", "https://i.ytimg.com/vi/awzNHuGqoMc/mqdefault.jpg")
        )
        "electronic" -> listOf(
            RadioTrack("Strobe", "Deadmau5", "Progressive house epic", "Strobe Deadmau5", "https://i.ytimg.com/vi/tKi9Z-f6qX4/mqdefault.jpg"),
            RadioTrack("Levels", "Avicii", "Electronic dance anthem", "Levels Avicii", "https://i.ytimg.com/vi/_ovdm2yX4MA/mqdefault.jpg"),
            RadioTrack("Titanium", "David Guetta ft. Sia", "EDM vocal powerhouse", "Titanium David Guetta Sia", "https://i.ytimg.com/vi/JRfuAukYTKg/mqdefault.jpg"),
            RadioTrack("Scary Monsters and Nice Sprites", "Skrillex", "Dubstep classic", "Scary Monsters and Nice Sprites Skrillex", "https://i.ytimg.com/vi/WSeNSzJ2-Jw/mqdefault.jpg"),
            RadioTrack("One More Time", "Daft Punk", "French house legend", "One More Time Daft Punk", "https://i.ytimg.com/vi/FGBhQbmPwH8/mqdefault.jpg"),
            RadioTrack("Animals", "Martin Garrix", "Big room house hit", "Animals Martin Garrix", "https://i.ytimg.com/vi/IPYTxAHeR_o/mqdefault.jpg")
        )
        "blues" -> listOf(
            RadioTrack("The Thrill Is Gone", "B.B. King", "Blues standard", "The Thrill Is Gone BB King", "https://i.ytimg.com/vi/4fk2prKnYnI/mqdefault.jpg"),
            RadioTrack("Cross Road Blues", "Robert Johnson", "Delta blues", "Cross Road Blues Robert Johnson", "https://i.ytimg.com/vi/Kxi4XkIVWLQ/mqdefault.jpg"),
            RadioTrack("Hoochie Coochie Man", "Muddy Waters", "Chicago blues", "Hoochie Coochie Man Muddy Waters", "https://i.ytimg.com/vi/e_l6A7krjrQ/mqdefault.jpg"),
            RadioTrack("Mannish Boy", "Muddy Waters", "Blues anthem", "Mannish Boy Muddy Waters", "https://i.ytimg.com/vi/bSfqNEvykv0/mqdefault.jpg"),
            RadioTrack("Born Under a Bad Sign", "Albert King", "Electric blues", "Born Under a Bad Sign Albert King", "https://i.ytimg.com/vi/F2IqJtBL6yk/mqdefault.jpg"),
            RadioTrack("Sweet Home Chicago", "Robert Johnson", "Classic blues", "Sweet Home Chicago Robert Johnson", "https://i.ytimg.com/vi/b0gmH1QDac8/mqdefault.jpg")
        )
        "decades" -> listOf(
            RadioTrack("Billie Jean", "Michael Jackson", "80s Pop masterpiece", "Billie Jean Michael Jackson", "https://i.ytimg.com/vi/Zi_XLOBDo_Y/mqdefault.jpg"),
            RadioTrack("Take On Me", "a-ha", "80s synth-pop hit", "Take On Me aha", "https://i.ytimg.com/vi/djV11Xbc914/mqdefault.jpg"),
            RadioTrack("Sweet Child O' Mine", "Guns N' Roses", "80s rock anthem", "Sweet Child O Mine Guns N Roses", "https://i.ytimg.com/vi/1w7OgIMMRc4/mqdefault.jpg"),
            RadioTrack("Every Breath You Take", "The Police", "80s classic", "Every Breath You Take The Police", "https://i.ytimg.com/vi/OMOGaugKpzs/mqdefault.jpg"),
            RadioTrack("Livin' on a Prayer", "Bon Jovi", "80s arena rock", "Livin on a Prayer Bon Jovi", "https://i.ytimg.com/vi/lDK9QqIzhwk/mqdefault.jpg")
        )
        "folk" -> listOf(
            RadioTrack("Fast Car", "Tracy Chapman", "Folk storytelling", "Fast Car Tracy Chapman", "https://i.ytimg.com/vi/AIOAlaACuv4/mqdefault.jpg"),
            RadioTrack("The Times They Are a-Changin'", "Bob Dylan", "Folk protest anthem", "The Times They Are a-Changin Bob Dylan", "https://i.ytimg.com/vi/e7qQ6_RV4VQ/mqdefault.jpg"),
            RadioTrack("Both Sides Now", "Joni Mitchell", "Acoustic folk", "Both Sides Now Joni Mitchell", "https://i.ytimg.com/vi/yXr2EFomFkU/mqdefault.jpg"),
            RadioTrack("The Boxer", "Simon & Garfunkel", "Folk harmony", "The Boxer Simon and Garfunkel", "https://i.ytimg.com/vi/l3LFML_pxlY/mqdefault.jpg"),
            RadioTrack("Landslide", "Fleetwood Mac", "Folk-rock classic", "Landslide Fleetwood Mac", "https://i.ytimg.com/vi/WM7-PYtXtJM/mqdefault.jpg")
        )
        "hip-hop" -> listOf(
            RadioTrack("Lose Yourself", "Eminem", "Hip-hop masterpiece", "Lose Yourself Eminem", "https://i.ytimg.com/vi/xFYQQPAOz7Y/mqdefault.jpg"),
            RadioTrack("Juicy", "The Notorious B.I.G.", "East coast rap classic", "Juicy Notorious BIG", "https://i.ytimg.com/vi/_JZom_gVfuw/mqdefault.jpg"),
            RadioTrack("Sicko Mode", "Travis Scott", "Modern hip-hop hit", "Sicko Mode Travis Scott", "https://i.ytimg.com/vi/6ONRf7h3Mdk/mqdefault.jpg"),
            RadioTrack("HUMBLE.", "Kendrick Lamar", "Pulitzer rap anthem", "HUMBLE Kendrick Lamar", "https://i.ytimg.com/vi/tvTRZJ-4EyI/mqdefault.jpg"),
            RadioTrack("In Da Club", "50 Cent", "Club rap classic", "In Da Club 50 Cent", "https://i.ytimg.com/vi/5qm8PH4xAss/mqdefault.jpg")
        )
        "indie and alternative" -> listOf(
            RadioTrack("Riptide", "Vance Joy", "Indie ukulele pop", "Riptide Vance Joy", "https://i.ytimg.com/vi/sqlyIlpV-eA/mqdefault.jpg"),
            RadioTrack("Mr. Brightside", "The Killers", "Alternative rock anthem", "Mr Brightside The Killers", "https://i.ytimg.com/vi/gGdGFtwCNBE/mqdefault.jpg"),
            RadioTrack("Do I Wanna Know?", "Arctic Monkeys", "Indie rock groove", "Do I Wanna Know Arctic Monkeys", "https://i.ytimg.com/vi/bpOSxM0rNPM/mqdefault.jpg"),
            RadioTrack("Sweater Weather", "The Neighbourhood", "Alt-pop hit", "Sweater Weather The Neighbourhood", "https://i.ytimg.com/vi/GCdwKhTtNNw/mqdefault.jpg"),
            RadioTrack("Pumped Up Kicks", "Foster The People", "Indie pop hit", "Pumped Up Kicks Foster The People", "https://i.ytimg.com/vi/SDTZ7iX4vTQ/mqdefault.jpg")
        )
        "j-pop" -> listOf(
            RadioTrack("Yoru ni Kakeru", "YOASOBI", "J-pop chart-topper", "Yoru ni Kakeru YOASOBI", "https://i.ytimg.com/vi/x8VYWazR5mE/mqdefault.jpg"),
            RadioTrack("Idol", "YOASOBI", "Anime hit opening", "Idol YOASOBI", "https://i.ytimg.com/vi/ZRtdQ81jPUQ/mqdefault.jpg"),
            RadioTrack("KICK BACK", "Kenshi Yonezu", "Chainsaw Man opening", "KICK BACK Kenshi Yonezu", "https://i.ytimg.com/vi/dFlDRhvM4L0/mqdefault.jpg"),
            RadioTrack("Pretender", "Official HIGE DANdism", "Melodic J-pop", "Pretender Official HIGE DANdism", "https://i.ytimg.com/vi/TQ8WlA2GXbk/mqdefault.jpg"),
            RadioTrack("Lemon", "Kenshi Yonezu", "Emotional J-pop ballad", "Lemon Kenshi Yonezu", "https://i.ytimg.com/vi/SX_ViT4Ra7k/mqdefault.jpg")
        )
        "k-pop" -> listOf(
            RadioTrack("Dynamite", "BTS", "Global K-pop smash", "Dynamite BTS", "https://i.ytimg.com/vi/gdZLi9oWNZg/mqdefault.jpg"),
            RadioTrack("DDU-DU DDU-DU", "BLACKPINK", "K-pop powerhouse", "DDU-DU DDU-DU BLACKPINK", "https://i.ytimg.com/vi/IHNzOHi8sJs/mqdefault.jpg"),
            RadioTrack("Gangnam Style", "PSY", "Viral K-pop phenomenon", "Gangnam Style PSY", "https://i.ytimg.com/vi/9bZkp7q19f0/mqdefault.jpg"),
            RadioTrack("Super Shy", "NewJeans", "Refreshing K-pop beat", "Super Shy NewJeans", "https://i.ytimg.com/vi/ArmDp-zijuc/mqdefault.jpg"),
            RadioTrack("God's Menu", "Stray Kids", "Powerful K-pop hip-hop", "Gods Menu Stray Kids", "https://i.ytimg.com/vi/QiinjaY1NRM/mqdefault.jpg")
        )
        "jazz" -> listOf(
            RadioTrack("Take Five", "Dave Brubeck", "Jazz standard in 5/4 time", "Take Five Dave Brubeck", "https://i.ytimg.com/vi/JXi3rHqnAIU/mqdefault.jpg"),
            RadioTrack("So What", "Miles Davis", "Modal jazz masterpiece", "So What Miles Davis", "https://i.ytimg.com/vi/zqNTltOGh5c/mqdefault.jpg"),
            RadioTrack("Fly Me to the Moon", "Frank Sinatra", "Vocal jazz standard", "Fly Me to the Moon Frank Sinatra", "https://i.ytimg.com/vi/mQR0bXO_yI8/mqdefault.jpg"),
            RadioTrack("Autumn Leaves", "Cannonball Adderley", "Jazz instrumental", "Autumn Leaves Cannonball Adderley", "https://i.ytimg.com/vi/CpB7-8SGlJ0/mqdefault.jpg"),
            RadioTrack("Giant Steps", "John Coltrane", "Bebop milestone", "Giant Steps John Coltrane", "https://i.ytimg.com/vi/xy_fxxj1mMY/mqdefault.jpg")
        )
        "metal" -> listOf(
            RadioTrack("Master of Puppets", "Metallica", "Thrash metal epic", "Master of Puppets Metallica", "https://i.ytimg.com/vi/xnKhsTXoKCI/mqdefault.jpg"),
            RadioTrack("Enter Sandman", "Metallica", "Heavy metal anthem", "Enter Sandman Metallica", "https://i.ytimg.com/vi/CD-E-LDc384/mqdefault.jpg"),
            RadioTrack("Paranoid", "Black Sabbath", "Heavy metal pioneer", "Paranoid Black Sabbath", "https://i.ytimg.com/vi/0qanF-91aJo/mqdefault.jpg"),
            RadioTrack("Symphony of Destruction", "Megadeth", "Metal classic", "Symphony of Destruction Megadeth", "https://i.ytimg.com/vi/psuRGfAaju4/mqdefault.jpg"),
            RadioTrack("Holy Diver", "Dio", "Melodic metal hit", "Holy Diver Dio", "https://i.ytimg.com/vi/EhGEGIBGLu8/mqdefault.jpg")
        )
        "pop" -> listOf(
            RadioTrack("Blinding Lights", "The Weeknd", "Synth-pop chart breaker", "Blinding Lights The Weeknd", "https://i.ytimg.com/vi/4NRXx6U8ABQ/mqdefault.jpg"),
            RadioTrack("Levitating", "Dua Lipa", "Disco-pop smash", "Levitating Dua Lipa", "https://i.ytimg.com/vi/TUVcZfQe-Kw/mqdefault.jpg"),
            RadioTrack("Anti-Hero", "Taylor Swift", "Pop storytelling", "Anti-Hero Taylor Swift", "https://i.ytimg.com/vi/b1kbLwvqugk/mqdefault.jpg"),
            RadioTrack("Watermelon Sugar", "Harry Styles", "Summer pop hit", "Watermelon Sugar Harry Styles", "https://i.ytimg.com/vi/E07s5ZYygMg/mqdefault.jpg"),
            RadioTrack("As It Was", "Harry Styles", "Melodic pop", "As It Was Harry Styles", "https://i.ytimg.com/vi/H5v3kku4y6Q/mqdefault.jpg")
        )
        "r&b" -> listOf(
            RadioTrack("No Scrubs", "TLC", "90s R&B classic", "No Scrubs TLC", "https://i.ytimg.com/vi/FrLequ6dUdM/mqdefault.jpg"),
            RadioTrack("Thinkin Bout You", "Frank Ocean", "Alternative R&B", "Thinkin Bout You Frank Ocean", "https://i.ytimg.com/vi/6JHu3b-pbh8/mqdefault.jpg"),
            RadioTrack("U Got It Bad", "Usher", "Smooth R&B ballad", "U Got It Bad Usher", "https://i.ytimg.com/vi/o3IWTfcks4k/mqdefault.jpg"),
            RadioTrack("Adorn", "Miguel", "Grammy winning R&B", "Adorn Miguel", "https://i.ytimg.com/vi/8dM5QYdTo08/mqdefault.jpg"),
            RadioTrack("Let Me Love You", "Mario", "R&B love song", "Let Me Love You Mario", "https://i.ytimg.com/vi/HGy9i8vvCxk/mqdefault.jpg")
        )
        "reggae" -> listOf(
            RadioTrack("Three Little Birds", "Bob Marley & The Wailers", "Reggae anthem", "Three Little Birds Bob Marley", "https://i.ytimg.com/vi/zaGUr6wzyT8/mqdefault.jpg"),
            RadioTrack("No Woman, No Cry", "Bob Marley", "Reggae classic", "No Woman No Cry Bob Marley", "https://i.ytimg.com/vi/IT8XvzIfi4U/mqdefault.jpg"),
            RadioTrack("Welcome to Jamrock", "Damian Marley", "Dancehall reggae", "Welcome to Jamrock Damian Marley", "https://i.ytimg.com/vi/_GZlJGERbvE/mqdefault.jpg"),
            RadioTrack("Sweat (A La La La La Long)", "Inner Circle", "Classic reggae pop", "Sweat Inner Circle", "https://i.ytimg.com/vi/yqGgPVWFia0/mqdefault.jpg")
        )
        "rock" -> listOf(
            RadioTrack("Bohemian Rhapsody", "Queen", "Rock masterpiece", "Bohemian Rhapsody Queen", "https://i.ytimg.com/vi/fJ9rUzIMcZQ/mqdefault.jpg"),
            RadioTrack("Hotel California", "Eagles", "Classic rock ballad", "Hotel California Eagles", "https://i.ytimg.com/vi/dLl4PZtxia8/mqdefault.jpg"),
            RadioTrack("Back In Black", "AC/DC", "Hard rock anthem", "Back In Black AC/DC", "https://i.ytimg.com/vi/pAgnJDJN4VA/mqdefault.jpg"),
            RadioTrack("Smells Like Teen Spirit", "Nirvana", "Grunge rock revolution", "Smells Like Teen Spirit Nirvana", "https://i.ytimg.com/vi/hTWKbfoikeg/mqdefault.jpg"),
            RadioTrack("Stairway to Heaven", "Led Zeppelin", "Rock epic", "Stairway to Heaven Led Zeppelin", "https://i.ytimg.com/vi/QkF3oxziUI4/mqdefault.jpg")
        )
        "soundtracks & musicals" -> listOf(
            RadioTrack("City of Stars", "La La Land", "Musical soundtrack", "City of Stars La La Land", "https://i.ytimg.com/vi/GTWqwSNQCcg/mqdefault.jpg"),
            RadioTrack("A Million Dreams", "The Greatest Showman", "Musical anthem", "A Million Dreams Greatest Showman", "https://i.ytimg.com/vi/pSQk-4fddDI/mqdefault.jpg"),
            RadioTrack("Defying Gravity", "Wicked", "Broadway showtune", "Defying Gravity Wicked", "https://i.ytimg.com/vi/cLb5LSlo1Y8/mqdefault.jpg"),
            RadioTrack("You've Got a Friend in Me", "Toy Story", "Pixar classic", "Youve Got a Friend in Me Toy Story", "https://i.ytimg.com/vi/1MPZRcyTrcU/mqdefault.jpg"),
            RadioTrack("Into the Unknown", "Frozen II", "Disney soundtrack", "Into the Unknown Frozen II", "https://i.ytimg.com/vi/gIOyB9ZXn8s/mqdefault.jpg")
        )
        else -> listOf(
            RadioTrack("Top Hit Song 1", "Artist One", "Top track", "Top Hit Song 1", "https://i.ytimg.com/vi/34Na4j8AVgA/mqdefault.jpg"),
            RadioTrack("Top Hit Song 2", "Artist Two", "Hit song", "Top Hit Song 2", "https://i.ytimg.com/vi/5NV6Rdv1a3I/mqdefault.jpg")
        )
    }
}

data class MusicThemePalette(
    val isLight: Boolean,
    val backgroundBrush: Brush,
    val surface: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val accentRed: Color = Color(0xFFFA243C)
)

@Composable
fun rememberMusicThemePalette(): MusicThemePalette {
    val effectiveTheme = LocalEffectiveBackgroundTheme.current
    return remember(effectiveTheme) {
        when (effectiveTheme) {
            AppBackgroundTheme.AMOLED -> MusicThemePalette(
                isLight = false,
                backgroundBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF1F121C),
                        0.25f to Color(0xFF100A10),
                        0.55f to Color(0xFF000000),
                        1.0f to Color(0xFF000000)
                    )
                ),
                surface = Color(0xFF161618),
                surfaceElevated = Color(0xFF212124),
                textPrimary = Color(0xFFFFFFFF),
                textSecondary = Color(0xFFA1A1A6),
                divider = Color(0xFF2C2C2E)
            )
            AppBackgroundTheme.DARK -> MusicThemePalette(
                isLight = false,
                backgroundBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF221422),
                        Color(0xFF161218),
                        Color(0xFF0F0F12)
                    )
                ),
                surface = Color(0xFF1C1C22),
                surfaceElevated = Color(0xFF262630),
                textPrimary = Color(0xFFFFFFFF),
                textSecondary = Color(0xFFA1A1A6),
                divider = Color(0xFF2C2C2E)
            )
            AppBackgroundTheme.SOFT_IVORY -> MusicThemePalette(
                isLight = true,
                backgroundBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFFFF8EE),
                        Color(0xFFFAF3EA),
                        Color(0xFFF7EFE4)
                    )
                ),
                surface = Color(0xFFEFE8DD),
                surfaceElevated = Color(0xFFE4DBCF),
                textPrimary = Color(0xFF1A140E),
                textSecondary = Color(0xFF5C5246),
                divider = Color(0xFFD6CBC0)
            )
            else -> MusicThemePalette(
                isLight = true,
                backgroundBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFFFFFFF),
                        Color(0xFFF8F9FC),
                        Color(0xFFF2F4F8)
                    )
                ),
                surface = Color(0xFFFFFFFF),
                surfaceElevated = Color(0xFFEAEFF5),
                textPrimary = Color(0xFF111115),
                textSecondary = Color(0xFF555562),
                divider = Color(0xFFE0E2E8)
            )
        }
    }
}

data class MusicTrackUi(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val subtitle: String? = null
)

data class MusicGenreUi(
    val id: String,
    val name: String,
    val accentStart: Color,
    val accentEnd: Color
)

@Composable
fun AppleStyleMusicTab(
    continueListening: List<MusicTrackUi>,
    likedSongs: List<MusicTrackUi>,
    genres: List<MusicGenreUi>,
    onTrackClick: (MusicTrackUi) -> Unit,
    onSeeAllLikedClick: () -> Unit,
    onGenreClick: (MusicGenreUi) -> Unit,
    modifier: Modifier = Modifier,
    palette: MusicThemePalette = rememberMusicThemePalette()
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.backgroundBrush),
        contentPadding = PaddingValues(top = 16.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        // Large editorial Apple Music-style title
        item {
            Text(
                text = "Listen Now",
                color = palette.textPrimary,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        // 1. Continue Listening (2 songs side-by-side fitting the display)
        if (continueListening.isNotEmpty()) {
            item {
                val displayList = continueListening.take(2)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(title = "Continue Listening", palette = palette)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        displayList.forEach { track ->
                            ContinueListeningCard(
                                track = track,
                                modifier = Modifier.weight(1f),
                                palette = palette,
                                onClick = { onTrackClick(track) }
                            )
                        }
                        if (displayList.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 2. Liked Songs (Compact Apple Music-style grouped card with rows)
        if (likedSongs.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(
                        title = "Liked Songs",
                        onActionClick = onSeeAllLikedClick,
                        palette = palette
                    )
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 20.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.surface)
                    ) {
                        likedSongs.take(5).forEachIndexed { index, track ->
                            LikedSongRow(
                                track = track,
                                palette = palette,
                                onClick = { onTrackClick(track) }
                            )
                            if (index < likedSongs.take(5).lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                                    thickness = 0.5.dp,
                                    color = palette.divider
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Genres (2-column Apple Music Browse-style gradient tiles)
        if (genres.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(title = "Genres", palette = palette)
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        genres.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowItems.forEach { genre ->
                                    GenreTile(
                                        genre = genre,
                                        onClick = { onGenreClick(genre) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowItems.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    onActionClick: (() -> Unit)? = null,
    palette: MusicThemePalette = rememberMusicThemePalette()
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .then(
                if (onActionClick != null) Modifier.clickable(onClick = onActionClick) else Modifier
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp
        )
        if (onActionClick != null) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "See all $title",
                tint = palette.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun ContinueListeningCard(
    track: MusicTrackUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    palette: MusicThemePalette = rememberMusicThemePalette()
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surfaceElevated)
        ) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Subtle bottom-right play badge
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = track.title,
            color = palette.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.subtitle ?: track.artist,
            color = palette.textSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LikedSongRow(
    track: MusicTrackUi,
    onClick: () -> Unit,
    palette: MusicThemePalette = rememberMusicThemePalette()
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.surfaceElevated)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = palette.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                color = palette.textSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Default.Favorite,
            contentDescription = "Liked",
            tint = palette.accentRed,
            modifier = Modifier
                .padding(start = 8.dp, end = 4.dp)
                .size(18.dp)
        )
    }
}

@Composable
private fun GenreTile(
    genre: MusicGenreUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(genre.accentStart, genre.accentEnd)
                )
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f))
                    )
                )
        )
        Text(
            text = genre.name,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(14.dp)
        )
    }
}
