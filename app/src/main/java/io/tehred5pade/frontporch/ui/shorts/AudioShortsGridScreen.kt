package io.tehred5pade.frontporch.ui.shorts

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.data.innertube.InnerTubeShortsService
import io.tehred5pade.frontporch.data.innertube.ShortsAudioPivot
import io.tehred5pade.frontporch.data.innertube.fetchShortsAudioPivot
import io.tehred5pade.frontporch.data.innertube.fetchShortsAudioPivotContinuation
import io.tehred5pade.frontporch.data.util.ShortsAudio
import io.tehred5pade.frontporch.ui.feed.YouTubeThumbnail
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private const val TOP_AUDIO_SHORTS_LIMIT = 25
private const val MAX_AUDIO_PAGES_TO_FETCH = 4

/** Normalizes an "1.8M views"-style string into a comparable Double, or -1 when unknown. */
private fun audioViews(short: ShortItem): Double {
    val text = short.overlayViews?.trim() ?: return -1.0
    val number = text.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return -1.0
    val upper = text.uppercase()
    return when {
        upper.contains("B") -> number * 1_000_000_000.0
        upper.contains("M") -> number * 1_000_000.0
        upper.contains("K") -> number * 1_000.0
        else -> number
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioShortsGridScreen(
    videoId: String,
    audioTitle: String,
    shortsService: InnerTubeShortsService,
    okHttpClient: OkHttpClient,
    visitorData: String?,
    preferredAudioLanguage: String,
    /** Title of the Short that opened this screen, used to recognise creator-owned audio pivots. */
    sourceTitle: String = "",
    onBack: () -> Unit,
    onAudioTitleResolved: (String) -> Unit = {},
    onShortClick: (
        videoId: String,
        title: String,
        channelId: String,
        channelTitle: String,
        audioTitle: String
    ) -> Unit
) {
    var shorts by remember { mutableStateOf<List<ShortItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var retryCount by remember { mutableStateOf(0) }
    var resolvedTitle by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(videoId, retryCount) {
        isLoading = true
        errorMessage = null

        // The Shorts feed never carries audio metadata, so resolve the real track from the
        // Shorts watch page's audio-pivot panel. That panel also returns the exact set of
        // Shorts using the audio (the same list desktop YouTube shows when tapping the sound).
        val pivot = withContext(Dispatchers.IO) {
            fetchShortsAudioPivot(okHttpClient, videoId)
        }
        if (pivot != null) {
            val title = pivot.displayTitle(sourceTitle)
            resolvedTitle = title
            onAudioTitleResolved(title)
            // Gather the same-audio grid pages until we have a meaningful slate of Shorts (the
            // first page YouTube returns is usually only ~15). The user asked for the top Shorts
            // using the audio, so keep paging while YouTube has more and slice off the top.
            val gathered = LinkedHashMap<String, ShortItem>()
            var next = pivot.nextContinuation
            var current: ShortsAudioPivot = pivot
            var pagesFetched = 0
            while (true) {
                current.shorts.forEach { gathered[it.id] = it }
                pagesFetched += 1
                if (next == null || pagesFetched >= MAX_AUDIO_PAGES_TO_FETCH) break
                val nextPivot = withContext(Dispatchers.IO) {
                    fetchShortsAudioPivotContinuation(okHttpClient, next)
                }
                if (nextPivot == null) break
                next = nextPivot.nextContinuation
                current = nextPivot
            }
            if (gathered.isNotEmpty()) {
                // Rank the same-audio Shorts by how many views they pulled, so the grid leads with
                // the most viewed Shorts that used this audio instead of an arbitrary page order.
                Log.d(
                    "FRONTPORCH_AUDIO",
                    "audio grid $videoId gathered=${gathered.size} nextToken=${pivot.nextContinuation?.take(16)}"
                )
                val ranked = gathered.values
                    .sortedWith(compareByDescending { audioViews(it) })
                    .take(TOP_AUDIO_SHORTS_LIMIT)
                Log.d(
                    "FRONTPORCH_AUDIO",
                    "audio grid $videoId ranked=${ranked.size} resolved=${resolvedTitle} first=${ranked.firstOrNull()?.id}"
                )
                shorts = ranked.map { it.copy(audioTrackTitle = title) }
                isLoading = false
                return@LaunchedEffect
            }
            Log.d("FRONTPORCH_AUDIO", "audio grid $videoId pivot had no shorts, falling back to search")
            // Header resolved but no Shorts could be gathered: search by the real track name
            // instead of showing an empty screen.
        }

        // Pivot unavailable (region/consent/network). Fall back to an audio-name search rather
        // than showing an empty screen.
        val query = ShortsAudio.buildAudioSearchQuery(resolvedTitle ?: audioTitle)
        val result = withContext(Dispatchers.IO) {
            shortsService.searchShortsByQuery(
                query = query,
                visitorData = visitorData,
                paramsOverride = InnerTubeShortsService.SHORTS_SEARCH_PARAMS,
                preferredAudioLanguage = preferredAudioLanguage
            )
        }
        isLoading = false
        result.onSuccess { items ->
            shorts = items
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to load shorts for audio"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Audio: ${resolvedTitle ?: audioTitle}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(36.dp)
                            .align(Alignment.Center)
                    )
                }
                errorMessage != null -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = errorMessage!!, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { retryCount += 1 }) {
                            Text("Retry")
                        }
                    }
                }
                shorts.isEmpty() -> {
                    Text(
                        text = "No Shorts found for this audio.",
                        modifier = Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(shorts, key = { it.id }) { short ->
                            AudioShortGridCard(
                                short = short,
                                okHttpClient = okHttpClient,
                                onClick = {
                                    onShortClick(
                                        short.id,
                                        short.title,
                                        short.channelId,
                                        short.channelTitle,
                                        short.audioTrackTitle.orEmpty()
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

@Composable
private fun AudioShortGridCard(
    short: ShortItem,
    okHttpClient: OkHttpClient,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            YouTubeThumbnail(
                videoId = short.id,
                contentDescription = short.title,
                okHttpClient = okHttpClient,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        color = Color.Black.copy(alpha = 0.35f)
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = short.title,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (short.channelTitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = short.channelTitle,
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
