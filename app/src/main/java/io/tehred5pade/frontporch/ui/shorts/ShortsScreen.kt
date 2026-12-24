package io.tehred5pade.frontporch.ui.shorts

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import io.tehred5pade.frontporch.util.isTvDevice
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.R
import io.tehred5pade.frontporch.ResolvedShortStream
import io.tehred5pade.frontporch.ResolvedStream
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.innertube.fetchShortsAudioPivot
import io.tehred5pade.frontporch.data.innertube.resolveShortStreamForPlayback
import io.tehred5pade.frontporch.data.innertube.resolveShortChannelIdentityForPlayback
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockRepository
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSegment
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSkipBehavior
import io.tehred5pade.frontporch.data.util.ShortsAudio
import io.tehred5pade.frontporch.data.util.ShortsLanguageFilter
import io.tehred5pade.frontporch.player.AudioLanguageMatcher
import io.tehred5pade.frontporch.ui.models.ShortItem
import io.tehred5pade.frontporch.ui.player.KeepScreenOnEffect
import io.tehred5pade.frontporch.ui.player.applyCaptionTrackSelection
import io.tehred5pade.frontporch.ui.player.isGenericCaptionSelection
import io.tehred5pade.frontporch.ui.player.resolveCaptionTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHORT_PREPARE_TIMEOUT_MS = 25_000L
private const val SHORT_RENDER_TIMEOUT_MS = 15_000L
private const val SHORT_WATCHDOG_POLL_MS = 200L
// Absolute cap for the watchdog including time spent resolving/buffering, where
// the per-phase timers reset. Without it a player stuck in STATE_BUFFERING
// (stalled socket, looping manifest) spun the user forever instead of moving on.
private const val SHORT_TOTAL_TIMEOUT_MS = 60_000L

/**
 * One-shot request from another tab to play a specific Short. The token makes repeat
 * selections of the same Short distinct so Compose always treats them as a new request.
 */
data class ShortLaunchRequest(
    val token: Int,
    val videoId: String,
    val title: String,
    val channelId: String = "",
    val channelTitle: String = "",
    val searchQuery: String = "",
    val audioTitle: String = "",
    val fromSearch: Boolean = false
)

private fun isResumed(lifecycle: Lifecycle?): Boolean =
    lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

/** Dislikes required before the Shorts tab offers a channel-block action. */
private const val SHORTS_BLOCK_DISLIKE_THRESHOLD = 5

@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    viewModel: ShortsViewModel,
    // Bumped when the Shorts tab is tapped again: reload and restart from the first Short.
    reloadTick: Int = 0,
    requestedShort: ShortLaunchRequest? = null,
    onRequestedShortHandled: (Int) -> Unit = {},
    shorts: List<ShortItem>,
    isLoading: Boolean,
    errorMessage: String?,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    isPageActive: Boolean = true,
    maxStreamHeight: Int = 1080,
    streamTargetFps: Int = 0,
    preferredAudioLanguage: String = "en",
    subscribedChannelIds: Set<String> = emptySet(),
    likedShortIds: Set<String> = emptySet(),
    dislikedShortIds: Set<String> = emptySet(),
    dislikedChannelCounts: Map<String, Int> = emptyMap(),
    blockedShortChannelIds: Set<String> = emptySet(),
    onLikeShort: (ShortItem) -> Unit = {},
    onDislikeShort: (ShortItem) -> Unit = {},
    onBlockChannel: (String, String) -> Unit = { _, _ -> },
    onNotInterestedChannel: (ShortItem) -> Unit = { short ->
        onBlockChannel(short.channelId, short.channelTitle)
    },
    onOpenChannel: (channelId: String, channelTitle: String) -> Unit = { _, _ -> },
    onToggleSubscribe: (channelId: String, channelTitle: String) -> Unit = { _, _ -> },
    onOpenAudioSearch: (videoId: String, audioTitle: String, shortTitle: String) -> Unit = { _, _, _ -> },
    onNavigateToSubscriptions: () -> Unit = {},
    onReturnToSearch: () -> Unit = {}
) {
    val pagerState = rememberPagerState(pageCount = { shorts.size })
    val backScope = rememberCoroutineScope()

    // Keep the request alive until the exact video has painted a frame. Clearing it as soon
    // as the pager is told to scroll lets a background reload swap in a random Short first.
    var activeRequest by remember { mutableStateOf<ShortLaunchRequest?>(null) }
    // Preserve search-origin across request completion so back still returns to Search results.
    var returnToSearchOnBack by remember { mutableStateOf(false) }

    BackHandler(enabled = isPageActive) {
        // If this Short came from Search, back should return to Search results.
        // Back from Shorts pages through the feed first; only leave the tab past page zero.
        if (pagerState.currentPage > 0) {
            backScope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
        } else {
            if (returnToSearchOnBack) {
                activeRequest?.let { onRequestedShortHandled(it.token) }
                activeRequest = null
                returnToSearchOnBack = false
                onReturnToSearch()
            } else {
                // Refresh the Shorts tab/feed when backing out from the Shorts experience.
                backScope.launch { pagerState.scrollToPage(0) }
                viewModel.reloadFeed()
            }
        }
    }

    KeepScreenOnEffect(keepScreenOn = isPageActive && shorts.isNotEmpty())

    val context = LocalContext.current
    val app = context.applicationContext as FrontPorchApp

    // A Short opened from Search or a Channel page stays pending until this tab is visible.
    // This effect must run even while the feed is empty: otherwise a cold-start Search tap
    // leaves the request queued behind the "No Shorts available" early return forever.
    LaunchedEffect(requestedShort?.token, isPageActive) {
        val request = requestedShort ?: return@LaunchedEffect
        if (!isPageActive) return@LaunchedEffect
        if (activeRequest?.token == request.token) return@LaunchedEffect
        activeRequest = request
        if (request.fromSearch) returnToSearchOnBack = true
        android.util.Log.d("FRONTPORCH_SHORTS", "launch request token=${request.token} id=${request.videoId}")

        if (!viewModel.canOpenRequestedShort(request.videoId, request.channelId)) {
            onRequestedShortHandled(request.token)
            activeRequest = null
            if (request.fromSearch) returnToSearchOnBack = false
            return@LaunchedEffect
        }

        viewModel.openRequestedShort(
            ShortItem(
                id = request.videoId,
                title = request.title,
                channelTitle = request.channelTitle,
                channelId = request.channelId,
                audioTrackTitle = request.audioTitle.takeIf { it.isNotBlank() },
                isShortForm = true
            ),
            request.searchQuery
        )
    }

    LaunchedEffect(reloadTick) {
        // Tapping the Shorts tab icon always fetches a fresh first batch. Registered above
        // the empty feed return so an empty tab can still recover on a tap.
        if (!viewModel.consumeReloadTick(reloadTick)) return@LaunchedEffect
        viewModel.refreshFromTop()
    }

    if (shorts.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> CircularProgressIndicator(color = Color.White)
                errorMessage != null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(text = errorMessage, color = Color.White)
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("Retry") }
                    }
                }
                else -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "No Shorts available", color = Color.White)
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("Retry") }
                    }
                }
            }
        }
        return
    }

    // Keep the pager index valid when a batch shrinks (e.g. a broken Short is hidden).
    LaunchedEffect(shorts.size) {
        if (pagerState.currentPage >= shorts.size) {
            pagerState.scrollToPage((shorts.size - 1).coerceAtLeast(0))
        }
    }

    // A Shorts tab-icon tap/reselection restarts the feed at the first Short and refreshes it.
    // The handled tick is remembered so ordinary recompositions (or returning to a restored tab)
    // leave the user's place alone; only an actual new tap triggers reload+refresh.
    var handledReloadTick by rememberSaveable { mutableStateOf(reloadTick) }
    LaunchedEffect(reloadTick) {
        if (reloadTick == handledReloadTick) return@LaunchedEffect
        handledReloadTick = reloadTick
        returnToSearchOnBack = false
        activeRequest?.let { onRequestedShortHandled(it.token) }
        activeRequest = null
        pagerState.scrollToPage(0)
        viewModel.reloadFeed()
    }

    // Keep the pager aimed at the requested Short while it loads. The request is only
    // released after a frame from this exact video has rendered (see the effect below).
    LaunchedEffect(activeRequest?.token, shorts) {
        val request = activeRequest ?: return@LaunchedEffect
        val existingIndex = shorts.indexOfFirst { it.id == request.videoId }
        if (existingIndex >= 0 && pagerState.currentPage != existingIndex) {
            pagerState.scrollToPage(existingIndex)
        }
    }

    val overscrollY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val streamCache = remember { mutableStateMapOf<String, ResolvedShortStream>() }
    val identityEnrichedIds = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }
    // A bot-check response means YouTube throttled this session, not that the Short is bad.
    // Pausing speculative lookups keeps the next real swipe from hitting the same wall.
    var resolvePausedUntil by remember { mutableStateOf(0L) }

    /**
     * Audio must be in the selected language. Unlabeled originals count only
     * when the title itself reads as the selected language (the feed gate
     * already enforces this for discovered items; this also covers
     * search-origin Shorts that bypass the feed gather).
     */
    fun audioLanguageOk(short: ShortItem, resolved: ResolvedShortStream): Boolean =
        resolved.hasPreferredAudio &&
            (resolved.audioLanguageKnown ||
                ShortsLanguageFilter.isLikelyInLanguage(
                    short.title,
                    short.channelTitle,
                    preferredAudioLanguage
                ))

    // The player response exposes the real creator even when the Search result did not.
    // Write it back once so liking a Search Short grows the liked-channel scope.
    fun cacheResolvedShort(id: String, resolved: ResolvedShortStream) {
        streamCache[id] = resolved
        if ((resolved.channelId.isNotBlank() || resolved.channelTitle.isNotBlank()) && identityEnrichedIds.add(id)) {
            viewModel.updateShortIdentity(id, resolved.channelId, resolved.channelTitle)
        }
    }

    // Per-Short failure count for failShort (declared here, defined after the
    // player pool so it can clear slot state; see below).
    val shortFailCounts = remember { java.util.concurrent.ConcurrentHashMap<String, Int>() }

    // Upcoming streams are resolved here, outside the pager's LaunchedEffects. Those effects
    // are canceled on every swipe, so prefetching inside them would abort mid-request and
    // leave the next Short waiting on a fresh 1-10s YouTube player request.
    val prefetchRootJob = remember { SupervisorJob() }
    val prefetchScope = remember { CoroutineScope(prefetchRootJob + Dispatchers.IO) }
    val prefetchInFlight = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }

    // Single-flight stream resolution: the prefetch pass and the playback effect
    // used to resolve the same Short concurrently (duplicate YouTube player
    // requests for one swipe), doubling latency and bot-gate exposure. Every
    // resolve now goes through here so concurrent callers share one flight
    // running in prefetchScope (survives page swipes, unlike effect scopes).
    val resolveFlights = remember {
        java.util.concurrent.ConcurrentHashMap<String, Deferred<Result<ResolvedShortStream>>>()
    }

    fun resolveShortSingleFlight(
        id: String,
        forceInvidious: Boolean = false
    ): Deferred<Result<ResolvedShortStream>> {
        // Language is part of the key: a stream resolved for the previous
        // Settings language must never be reused after the user changes it.
        val key = (if (forceInvidious) "$id#invidious" else id) + "|" + preferredAudioLanguage
        resolveFlights[key]?.takeIf { !it.isCompleted }?.let { return it }
        val flight = prefetchScope.async {
            resolveShortStreamForPlayback(
                app, id, app.cachedVisitorData,
                maxStreamHeight, preferredAudioLanguage, streamTargetFps,
                forceInvidious
            )
        }
        resolveFlights[key] = flight
        flight.invokeOnCompletion { resolveFlights.remove(key, flight) }
        return flight
    }

    // Leave no speculative lookups running once the tab is off-screen. The effects below
    // start new ones only while active, so a background tab does no network work at all.
    LaunchedEffect(isPageActive) {
        if (!isPageActive) {
            prefetchRootJob.cancelChildren()
            prefetchInFlight.clear()
        }
    }

    // Ensure prefetch work cannot outlive this screen when it leaves composition.
    DisposableEffect(Unit) {
        onDispose {
            prefetchRootJob.cancel()
            prefetchInFlight.clear()
        }
    }

    // Pre-resolve the first Short immediately so opening the tab starts instantly with zero delay.
    // Prefetch is skipped while the tab is off-screen so background tabs don't keep loading Shorts.
    LaunchedEffect(shorts.firstOrNull()?.id) {
        val firstShort = shorts.firstOrNull() ?: return@LaunchedEffect
        if (!isPageActive) return@LaunchedEffect
        if (System.currentTimeMillis() < resolvePausedUntil) return@LaunchedEffect
        if (firstShort.id.isNotBlank() && firstShort.resolvedStream == null && firstShort.id !in streamCache) {
            val shortId = firstShort.id
            if (prefetchInFlight.add(shortId)) {
                prefetchScope.launch {
                    try {
                        resolveShortSingleFlight(shortId).await().getOrNull()
                            ?.let { cacheResolvedShort(shortId, it) }
                    } finally {
                        prefetchInFlight.remove(shortId)
                    }
                }
            }
        }
    }

    var showShortsControls by remember { mutableStateOf(true) }
    var currentShortCaption by remember { mutableStateOf("Off") }

    // Used by the watchdog to avoid counting time while the screen is off or the app is
    // backgrounded, when no surface can paint regardless of stream health.
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle

    val slotBuffering = remember { mutableStateListOf(false, false, false) }
    var isResolvingCurrent by remember { mutableStateOf(false) }
    // Player listeners are created once, so they must read the live tab state rather than
    // capturing the initial isPageActive value.
    var pageActiveForPlayer by remember { mutableStateOf(isPageActive) }
    LaunchedEffect(isPageActive) { pageActiveForPlayer = isPageActive }

    // The videoId currently loaded into each player slot. Declared before the player pool so
    // the error listener can map a failing slot back to the Short that caused it.
    val preparedVideoIds = remember { mutableStateListOf<String?>(null, null, null) }

    // A 403 means a URL/UA pair went stale. Give that Short one fresh resolve before hiding it;
    // otherwise a single throttled response skips it and cascades through the whole feed.
    val recoveredShortIds = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }
    // Player listeners are created once; hold the recovery callback in a stable State holder so
    // later recompositions can replace it without rebuilding the players.
    val errorHandlerRef = remember { mutableStateOf<((Int, String, PlaybackException, Boolean) -> Unit)?>(null) }

    // Set once a slot actually paints a frame. A Short that resolves but never reaches this
    // point is the blank-black-screen case the watchdog blocks.
    val renderedFirstFrame = remember { mutableStateListOf(false, false, false) }
    val slotReady = remember { mutableStateListOf(false, false, false) }
    // Prepare timestamps per slot, for first-frame latency logging.
    val slotPreparedAt = remember { LongArray(3) }
    // Page-settle timestamps per slot (set when a page becomes current), for
    // settle->first-frame latency logging.
    val slotSettledAt = remember { LongArray(3) }
    val slotLooped = remember { mutableStateMapOf<Int, Boolean>() }
    val slotFirstFrameAtMs = remember { mutableStateListOf(0L, 0L, 0L) }
    val onActiveShortLoopedRef = remember { mutableStateOf<((String, Long) -> Unit)?>(null) }
    val suppressedImplicitVideoIds = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }

    val defaultShortsUserAgent =
        "Mozilla/5.0 (Linux; Android 15; mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    // Googlevideo URLs are bound to the client that resolved them. Replaying a URL with a
    // different User-Agent earns an immediate HTTP 403, so each Short keeps the exact UA (and
    // session cookie) captured by its resolver instead of sharing this one factory.
    fun mediaSourceFactoryFor(resolved: ResolvedShortStream): DefaultMediaSourceFactory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(resolved.userAgent.ifBlank { defaultShortsUserAgent })
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (!resolved.cookieHeader.isNullOrBlank()) {
                    setDefaultRequestProperties(mapOf("Cookie" to resolved.cookieHeader!!))
                }
            }
        return DefaultMediaSourceFactory(httpFactory)
    }

    val defaultMediaSourceFactory = remember {
        DefaultMediaSourceFactory(
            DefaultHttpDataSource.Factory()
                .setUserAgent(defaultShortsUserAgent)
                .setAllowCrossProtocolRedirects(true)
        )
    }

    // 3 pooled ExoPlayers: current + next two prerolled.
    val playerPool = remember {
        List(3) { slotIndex ->
            val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                // Start playback after only 150ms buffered (was 500ms): Shorts
                // are short and the standby preload keeps filling ahead while
                // playing, so the lower start threshold wins first-frame time
                // without meaningfully raising mid-play rebuffer risk.
                // minBuffer is also the download target for PAUSED standby
                // players, so 5s here means the next shorts are buffered
                // ~5s deep before you swipe instead of stopping at ~1s;
                // maxBuffer 30s lets the playing short fill well ahead too.
                // (10s standby targets measured worse: two standby downloads
                // plus the playing short saturate the link and slow each
                // other's first-frames.)
                .setBufferDurationsMs(5000, 30000, 150, 1000)
                .build()
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(defaultMediaSourceFactory)
                .setLoadControl(loadControl)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_OFF
                    trackSelectionParameters = trackSelectionParameters
                        .buildUpon()
                        .apply {
                            if (preferredAudioLanguage.isNotBlank() && preferredAudioLanguage != "auto") {
                                setPreferredAudioLanguage(preferredAudioLanguage)
                            } else {
                                setPreferredAudioLanguage(null)
                            }
                        }
                        .build()
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            slotBuffering[slotIndex] = (playbackState == Player.STATE_BUFFERING)
                            if (playbackState == Player.STATE_BUFFERING) {
                                android.util.Log.d(
                                    "FRONTPORCH_SHORTS",
                                    "shorts buffering slot=$slotIndex id=${preparedVideoIds.getOrNull(slotIndex)} ahead=${(bufferedPosition - currentPosition).coerceAtLeast(0L)}ms"
                                )
                            }
                            if (playbackState == Player.STATE_READY) {
                                slotReady[slotIndex] = true
                            }
                            if (playbackState == Player.STATE_ENDED &&
                                pageActiveForPlayer && slotIndex == pagerState.currentPage % 3
                            ) {
                                slotLooped[slotIndex] = true
                                preparedVideoIds[slotIndex]?.let { loopedId ->
                                    onActiveShortLoopedRef.value?.invoke(loopedId, duration.coerceAtLeast(0L))
                                }
                                seekTo(0L)
                                play()
                            }
                        }

                        override fun onRenderedFirstFrame() {
                            renderedFirstFrame[slotIndex] = true
                            if (slotFirstFrameAtMs[slotIndex] == 0L) {
                                slotFirstFrameAtMs[slotIndex] = System.currentTimeMillis()
                            }
                            val nowMs = android.os.SystemClock.uptimeMillis()
                            val settledAt = slotSettledAt[slotIndex]
                            val preparedAt = slotPreparedAt[slotIndex]
                            if (settledAt > 0L) {
                                android.util.Log.d(
                                    "FRONTPORCH_SHORTS",
                                    "shorts settled->frame slot=$slotIndex ${nowMs - settledAt}ms"
                                )
                                slotSettledAt[slotIndex] = 0L
                                slotPreparedAt[slotIndex] = 0L
                            } else if (preparedAt > 0L) {
                                android.util.Log.d(
                                    "FRONTPORCH_SHORTS",
                                    "shorts preroll-frame slot=$slotIndex ${nowMs - preparedAt}ms"
                                )
                                slotPreparedAt[slotIndex] = 0L
                            }
                        }

                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (isPlaying) {
                                // Playing again earns this Short a fresh one-shot
                                // recovery for any later transient failure instead
                                // of consuming its only retry for the whole session.
                                preparedVideoIds[slotIndex]?.let { recoveredShortIds.remove(it) }
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            // Forward standby errors too: a prerolled player that
                            // 403s during buffering can be repaired (re-resolve +
                            // re-prepare) BEFORE it settles, instead of surfacing
                            // the failure mid-swipe. Hiding/failing remains
                            // current-page-only in the handler below.
                            val videoId = preparedVideoIds[slotIndex] ?: return
                            val isCurrent = slotIndex == pagerState.currentPage % 3
                            android.util.Log.w(
                                "FRONTPORCH_SHORTS",
                                "shorts player-error slot=$slotIndex id=$videoId code=${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName}"
                            )
                            val handler = errorHandlerRef.value
                            if (handler != null) {
                                handler(slotIndex, videoId, error, isCurrent)
                            } else {
                                // Handler is assigned later in the same composition;
                                // a player error before that (pool just built) has
                                // no current Short to blame yet.
                                android.util.Log.w(
                                    "FRONTPORCH_SHORTS",
                                    "player error before handler ready slot=$slotIndex id=$videoId"
                                )
                            }
                        }
                    })
                }
        }
    }

    // A pinned Search Short that cannot play must release its request so the user can retry
    // or continue through the feed instead of leaving the launch stuck forever.
    //
    // Definitive failures (wrong-language preference, long/AI videos, decoder
    // errors) hide the Short immediately. Everything else — timeouts, network
    // drops, 403/429s, bot-gates — is usually transient: the old behavior hid the
    // Short on the first such failure (permanently for non-throttled reasons),
    // which is exactly the "sometimes fails and auto-skips" report. Transient
    // failures now keep the Short in the feed, clear its slot so a revisit
    // re-resolves, advance past it if it's on screen, and only hide it after
    // repeated failures.
    fun failShort(id: String, reason: String) {
        suppressedImplicitVideoIds.add(id)
        if (activeRequest?.videoId == id) {
            val fromSearch = activeRequest?.fromSearch == true
            activeRequest?.let { onRequestedShortHandled(it.token) }
            activeRequest = null
            if (fromSearch) returnToSearchOnBack = false
        }
        if (reason.contains("LOGIN_REQUIRED", ignoreCase = true) ||
            reason.contains("UNPLAYABLE", ignoreCase = true) ||
            reason.contains("bot", ignoreCase = true)
        ) {
            // Short pause: long enough to not hammer a bot-gated session with
            // speculative resolves, short enough that swipes a few seconds
            // later are prefetched again instead of resolving cold at swipe time.
            resolvePausedUntil = System.currentTimeMillis() + 8_000L
        }
        val definitive = reason.contains("audio track", ignoreCase = true) ||
            reason.contains("skipped long video", ignoreCase = true) ||
            reason.contains("AI-disclosed", ignoreCase = true) ||
            reason.contains("DECODER", ignoreCase = true) ||
            reason.contains("codec", ignoreCase = true)
        val failures = (shortFailCounts[id] ?: 0) + 1
        shortFailCounts[id] = failures
        if (definitive || failures >= 3) {
            viewModel.hideBrokenShort(id, reason)
            return
        }
        android.util.Log.w(
            "FRONTPORCH_SHORTS",
            "transient failure #$failures for $id ($reason); keeping in feed for retry"
        )
        streamCache.remove(id)
        val index = shorts.indexOfFirst { it.id == id }
        if (index >= 0) {
            val slot = index % 3
            if (preparedVideoIds.getOrNull(slot) == id) {
                preparedVideoIds[slot] = null
                renderedFirstFrame[slot] = false
                slotReady[slot] = false
                playerPool.getOrNull(slot)?.stop()
            }
            if (pagerState.currentPage == index && index < shorts.lastIndex) {
                scope.launch { pagerState.animateScrollToPage(index + 1) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            prefetchScope.cancel()
            playerPool.forEach { it.release() }
        }
    }

    // The Settings default audio language is authoritative for Shorts. When it
    // changes: re-apply track selection to the pooled players (built once with
    // the then-current value) and drop streams/failures resolved under the old
    // language, otherwise upcoming Shorts keep playing the previous language's
    // audio from cache until the process restarts.
    LaunchedEffect(preferredAudioLanguage) {
        streamCache.clear()
        resolveFlights.clear()
        shortFailCounts.clear()
        val target = if (AudioLanguageMatcher.isAuto(preferredAudioLanguage)) null
            else preferredAudioLanguage.lowercase()
        playerPool.forEach { player ->
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(target)
                .build()
        }
    }

    val sponsorBlockRepo = remember { SponsorBlockRepository(app.apiHttpClient) }
    val sponsorBlockEnabled by SponsorBlockPreferences.isEnabled.collectAsState()
    val categoryBehaviors by SponsorBlockPreferences.categoryBehaviors.collectAsState()

    val currentShortId = shorts.getOrNull(pagerState.currentPage)?.id
    val activeCaptionTracks = streamCache[currentShortId]?.captions
        ?: shorts.getOrNull(pagerState.currentPage)?.resolvedCaptions.orEmpty()
    val availableShortCaptions = listOf("Off", "On", "Auto")
    LaunchedEffect(currentShortId) {
        currentShortCaption = "Off"
    }

    // The Shorts feed carries no audio metadata, so resolve the real track from the audio-pivot
    // panel for the Short actually on screen. Without this every sound row stays stuck on the
    // "Original Sound - @creator" fallback until the user taps it. The pivot lookup is cached, so
    // re-visiting a Short is free, and the audio title is part of the effect key so feed reloads
    // that drop the metadata re-run the (now cached) resolution.
    LaunchedEffect(currentShortId, shorts.getOrNull(pagerState.currentPage)?.audioTrackTitle, isPageActive) {
        if (!isPageActive) return@LaunchedEffect
        val id = currentShortId ?: return@LaunchedEffect
        val current = shorts.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (!ShortsAudio.needsResolution(current.audioTrackTitle, current.title)) return@LaunchedEffect
        // Let a quick swipe settle before spending the watch-page + pivot requests on it.
        delay(350L)
        val pivot = withContext(Dispatchers.IO) {
            fetchShortsAudioPivot(app.apiHttpClient, id)
        }
        pivot?.let { resolved ->
            val displayLabel = resolved.displayTitle(current.title)
            android.util.Log.d(
                "FRONTPORCH_AUDIO",
                "sound for $id -> \"$displayLabel\" (short=\"${current.title}\" artist=${resolved.artist})"
            )
            viewModel.updateAudioTitle(id, displayLabel)
        }
    }

    // Some feed sources (notably shorts lockup grids) omit creator identity. Resolve it for the
    // visible Short so the overlay shows a real channel name instead of a placeholder/ID.
    LaunchedEffect(currentShortId, isPageActive) {
        if (!isPageActive) return@LaunchedEffect
        val id = currentShortId ?: return@LaunchedEffect
        val current = shorts.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        val label = current.channelTitle.trim()
        val needsIdentity = current.channelId.isBlank() ||
            label.isBlank() ||
            label.equals("YouTube Creator", ignoreCase = true) ||
            label.equals("Creator", ignoreCase = true) ||
            (label.startsWith("UC") && label.length >= 20)
        if (!needsIdentity || !identityEnrichedIds.add("identity:$id")) return@LaunchedEffect
        val resolved = withContext(Dispatchers.IO) {
            resolveShortChannelIdentityForPlayback(app, id, app.cachedVisitorData)
        }
        if (resolved != null) {
            viewModel.updateShortIdentity(id, resolved.first, resolved.second)
        } else {
            // Allow a later retry if lookup failed transiently.
            identityEnrichedIds.remove("identity:$id")
        }
    }

    // Only release a Search/Channel request once its own frame is on screen. Until then the
    // parent keeps the request alive and the ViewModel keeps the Short pinned at page 0.
    LaunchedEffect(activeRequest?.token, currentShortId, isPageActive) {
        if (!isPageActive) return@LaunchedEffect
        val request = activeRequest ?: return@LaunchedEffect
        if (currentShortId != request.videoId) return@LaunchedEffect
        val slot = pagerState.currentPage % 3
        var waited = 0L
        fun isRequestedFrameReady(): Boolean =
            preparedVideoIds[slot] == request.videoId && renderedFirstFrame[slot]

        while (!isRequestedFrameReady()) {
            if (currentShortId != request.videoId) return@LaunchedEffect
            if (!isResumed(lifecycle) || slotBuffering[slot]) {
                delay(SHORT_WATCHDOG_POLL_MS)
                continue
            }
            if (waited >= SHORT_PREPARE_TIMEOUT_MS + SHORT_RENDER_TIMEOUT_MS) break
            waited += SHORT_WATCHDOG_POLL_MS
            delay(SHORT_WATCHDOG_POLL_MS)
        }
        if (isRequestedFrameReady() && currentShortId == request.videoId) {
            android.util.Log.d("FRONTPORCH_SHORTS", "requested Short rendered id=${request.videoId}")
            viewModel.clearRequestedShortPin(request.videoId)
            onRequestedShortHandled(request.token)
            activeRequest = null
            // Keep returnToSearchOnBack flag set when this launch came from Search,
            // so backing out later returns to Search results.
        }
    }

    var rawShortSegments by remember(currentShortId) { mutableStateOf<List<SponsorSegment>>(emptyList()) }
    val skippedShortUuids = remember(currentShortId) { mutableStateListOf<String>() }
    var shortSkipBannerText by remember(currentShortId) { mutableStateOf<String?>(null) }

    val activeShortSegments = remember(rawShortSegments, categoryBehaviors, sponsorBlockEnabled) {
        if (!sponsorBlockEnabled) emptyList()
        else rawShortSegments.filter { seg ->
            (categoryBehaviors[seg.category] ?: seg.category.defaultBehavior) != SponsorSkipBehavior.NOTHING
        }
    }

    LaunchedEffect(currentShortId, sponsorBlockEnabled) {
        skippedShortUuids.clear()
        shortSkipBannerText = null
        rawShortSegments = if (sponsorBlockEnabled && !currentShortId.isNullOrBlank()) {
            sponsorBlockRepo.getSegments(currentShortId)
        } else {
            emptyList()
        }
    }

    // High-frequency position watcher to auto-skip ads, sponsors, self-promos, and intros/outros on YouTube Shorts
    LaunchedEffect(currentShortId, isPageActive, activeShortSegments, categoryBehaviors, sponsorBlockEnabled) {
        if (!isPageActive || !sponsorBlockEnabled || activeShortSegments.isEmpty() || currentShortId.isNullOrBlank()) return@LaunchedEffect

        while (true) {
            delay(120L)
            val activeSlot = pagerState.currentPage % 3
            val activePlayer = playerPool.getOrNull(activeSlot) ?: continue
            if (!activePlayer.isPlaying || activePlayer.playbackState != Player.STATE_READY) continue

            val currentSec = activePlayer.currentPosition / 1000f
            val totalDurSec = if (activePlayer.duration > 0L) activePlayer.duration / 1000f else 0f

            val autoHit = activeShortSegments.firstOrNull { seg ->
                val mode = categoryBehaviors[seg.category] ?: seg.category.defaultBehavior
                mode == SponsorSkipBehavior.AUTO_SKIP &&
                    seg.actionType == "skip" &&
                    seg.uuid !in skippedShortUuids &&
                    currentSec >= (seg.startSec - 0.25f) &&
                    currentSec < (seg.endSec - 0.10f)
            }

            if (autoHit != null) {
                skippedShortUuids.add(autoHit.uuid)
                val isEndOfVideo = totalDurSec > 0f && autoHit.endSec >= (totalDurSec - 0.75f)
                if (isEndOfVideo) {
                    if (pagerState.currentPage < shorts.lastIndex) {
                        pagerState.animateScrollToPage(pagerState.currentPage + 1)
                    } else {
                        activePlayer.seekTo(activePlayer.duration)
                    }
                } else {
                    activePlayer.seekTo((autoHit.endSec * 1000f).toLong())
                }
                shortSkipBannerText = "Skipped ${autoHit.category.title}"
            }
        }
    }

    LaunchedEffect(shortSkipBannerText) {
        if (shortSkipBannerText != null) {
            delay(2200L)
            shortSkipBannerText = null
        }
    }

    LaunchedEffect(currentShortCaption, activeCaptionTracks) {
        val selected = resolveCaptionTrack(activeCaptionTracks, currentShortCaption)
        val enableIfNoTrack = isGenericCaptionSelection(currentShortCaption)
        playerPool.forEach { player ->
            applyCaptionTrackSelection(player, selected, enableIfNoTrack)
        }
    }

    // HorizontalPager keeps adjacent pages mounted, so pause Shorts as soon as the
    // user swipes away and resume only when this tab is visible again.
    // Only bind ExoPlayer to the settled page to prevent surface conflicts between
    // adjacent PlayerViews. playerPool slot = pagerState.currentPage % 3 (3 slots: current + next two prerolled).
    LaunchedEffect(pagerState.currentPage, isPageActive) {
        val currentIndex = pagerState.currentPage
        val isCurrentTab = isPageActive && currentIndex in shorts.indices

        if (!isCurrentTab) {
            // User left the Shorts tab or tab is disposed - release all players
            playerPool.forEach { player ->
                player.playWhenReady = false
                player.pause()
            }
        } else {
            val activeSlot = currentIndex % 3
            val shortId = shorts.getOrNull(currentIndex)?.id
            playerPool.forEachIndexed { slot, player ->
                val shouldPlay = slot == activeSlot && shortId != null && preparedVideoIds.getOrNull(slot) == shortId
                if (shouldPlay) {
                    player.playWhenReady = true
                    player.play()
                } else {
                    player.playWhenReady = false
                    player.pause()
                }
            }
        }
    }

    // Trigger pagination 10 Shorts before the end for seamless infinite scrolling.
    // Never fetch more while the tab is off-screen — that keeps loading in the background.
    // A load that overlaps another one used to be dropped on the floor: the trigger only
    // re-ran when the page or list size changed, which never happens while the user sits on
    // the last Short. Watching isLoading lets the trigger retry after that pass finishes,
    // with a small cap so an genuinely exhausted feed cannot spin forever.
    var loadMoreAttemptedAtSize by remember { mutableStateOf(-1) }
    var emptyLoadMorePasses by remember { mutableStateOf(0) }
    LaunchedEffect(pagerState.currentPage, shorts.size, isPageActive, isLoading) {
        if (!isPageActive || isLoading || shorts.isEmpty()) return@LaunchedEffect

        if (loadMoreAttemptedAtSize >= 0) {
            if (shorts.size > loadMoreAttemptedAtSize) {
                emptyLoadMorePasses = 0
            } else {
                emptyLoadMorePasses++
            }
            loadMoreAttemptedAtSize = -1
        }

        if (pagerState.currentPage < shorts.size - 10) {
            emptyLoadMorePasses = 0
            return@LaunchedEffect
        }
        if (emptyLoadMorePasses >= 4) return@LaunchedEffect

        loadMoreAttemptedAtSize = shorts.size
        onLoadMore()
    }

    // Resolve only the next couple of Shorts. A 10-Short burst of player requests is what
    // trips YouTube's bot check and makes every following Short unplayable. Skipped while the
    // tab is not active so background tabs do not keep loading Shorts.
    LaunchedEffect(shorts, pagerState.currentPage) {
        if (!isPageActive) return@LaunchedEffect
        if (System.currentTimeMillis() < resolvePausedUntil) return@LaunchedEffect
        val first = pagerState.currentPage + 1
        if (first > shorts.lastIndex) return@LaunchedEffect
        val last = (first + 2).coerceAtMost(shorts.lastIndex)
        for (index in first..last) {
            if (prefetchInFlight.size >= 10) break
            val short = shorts.getOrNull(index) ?: continue
            if (short.id.isBlank() || short.resolvedStream != null || short.id in streamCache) continue
            if (!prefetchInFlight.add(short.id)) continue
            prefetchScope.launch {
                try {
                    resolveShortSingleFlight(short.id).await().getOrNull()?.let { resolved ->
                        if (!AudioLanguageMatcher.isAuto(preferredAudioLanguage) && !audioLanguageOk(short, resolved)) {
                            withContext(Dispatchers.Main) {
                                failShort(short.id, "no $preferredAudioLanguage audio track")
                            }
                        } else {
                            cacheResolvedShort(short.id, resolved)
                        }
                    }
                } finally {
                    prefetchInFlight.remove(short.id)
                }
            }
        }
    }

    // Helper to load a resolved stream into a specific player slot
    fun prepareStreamOnPlayer(
        playerIndex: Int,
        videoId: String,
        resolved: ResolvedShortStream,
        autoPlay: Boolean
    ) {
        val player = playerPool[playerIndex]
        val sourceFactory = mediaSourceFactoryFor(resolved)
        val subtitles = resolved.captions.map { caption ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(caption.url))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(caption.languageCode)
                .setLabel(caption.label)
                .build()
        }
        when (val stream = resolved.stream) {
            is ResolvedStream.Single -> player.setMediaSource(
                sourceFactory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(stream.url)
                        .setSubtitleConfigurations(subtitles)
                        .build()
                )
            )
            is ResolvedStream.Adaptive -> {
                val video = sourceFactory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(stream.videoUrl)
                        .setSubtitleConfigurations(subtitles)
                        .build()
                )
                val audio = sourceFactory.createMediaSource(MediaItem.fromUri(stream.audioUrl))
                // true, true aligns mismatched start timestamps and clips trailing silence
                player.setMediaSource(MergingMediaSource(true, true, video, audio))
            }
        }
        // Never let the next Short inherit the previous one's caption selection.
        // Audio language is (re)applied at prepare time from the *current*
        // Settings value: the pool players were built once with whatever
        // language was set then, which silently went stale after a change.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setPreferredTextLanguage(null)
            .setPreferredAudioLanguage(
                if (AudioLanguageMatcher.isAuto(preferredAudioLanguage)) null
                else preferredAudioLanguage.lowercase()
            )
            .build()
        preparedVideoIds[playerIndex] = videoId
        renderedFirstFrame[playerIndex] = false
        slotReady[playerIndex] = false
        slotPreparedAt[playerIndex] = android.os.SystemClock.uptimeMillis()
        slotFirstFrameAtMs[playerIndex] = 0L
        slotLooped[playerIndex] = false
        player.playWhenReady = autoPlay
        player.prepare()
    }

    // Prepare (but don't play) the next TWO Shorts in the standby slots.
    // Runs in prefetchScope so a quick swipe cannot cancel preparation
    // mid-flight; the Main-thread re-checks drop launches whose target is no
    // longer next. Prerolling +2 as well gives fast swipes a second dwell of
    // head start for resolve+buffer instead of one.
    LaunchedEffect(shorts, pagerState.currentPage, isPageActive) {
        if (!isPageActive) return@LaunchedEffect
        val currentIndex = pagerState.currentPage
        for (offset in 1..2) {
            val targetShort = shorts.getOrNull(currentIndex + offset) ?: continue
            if (targetShort.id.isBlank()) continue
            val targetSlot = (currentIndex + offset) % 3
            if (preparedVideoIds[targetSlot] == targetShort.id) continue
            prefetchScope.launch {
                if (!pageActiveForPlayer) return@launch
                val nextResolved = targetShort.resolvedStream?.let {
                    ResolvedShortStream(it, targetShort.resolvedCaptions)
                }
                    ?: streamCache[targetShort.id]
                    ?: if (System.currentTimeMillis() < resolvePausedUntil) {
                        // Bot-gate pause suppresses new resolves, but an already
                        // cached URL above still prepares.
                        null
                    } else {
                        resolveShortSingleFlight(targetShort.id).await().getOrNull()?.also {
                            cacheResolvedShort(targetShort.id, it)
                        }
                    }
                if (nextResolved == null) return@launch
                withContext(Dispatchers.Main) {
                    if (!pageActiveForPlayer) return@withContext
                    if (pagerState.currentPage != currentIndex) return@withContext
                    if (preparedVideoIds[targetSlot] == targetShort.id) return@withContext
                    if (!AudioLanguageMatcher.isAuto(preferredAudioLanguage) && !audioLanguageOk(targetShort, nextResolved)) {
                        streamCache.remove(targetShort.id)
                        failShort(targetShort.id, "no $preferredAudioLanguage audio track")
                    } else {
                        val preloadPlayer = playerPool[targetSlot]
                        preloadPlayer.stop()
                        prepareStreamOnPlayer(targetSlot, targetShort.id, nextResolved, autoPlay = false)
                    }
                }
            }
        }
    }

    // A throttled direct stream can fail even after a successful resolve. Retry once through the
    // Invidious proxy before treating the Short as broken and moving to the next one.
    errorHandlerRef.value = recover@{ slot, videoId, error, isCurrent ->
        if (!pageActiveForPlayer) return@recover
        val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        // Recoverable = the stream/network failed, not the Short itself: stale
        // IP-bound URLs (403), throttling (429), server errors (5xx), expired
        // URLs (404) and plain connectivity loss all get ONE fresh resolve.
        // Previously only 403/429 retried, so a momentary network drop during
        // load hid the Short outright.
        val retryable = httpCode == 403 || httpCode == 429 || httpCode == 404 ||
            (httpCode != null && httpCode >= 500) ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.cause is java.io.IOException
        if (!retryable) {
            // Only hide from the on-screen slot: a standby error may belong to
            // the video the slot held before reassignment, not this Short.
            if (isCurrent) failShort(videoId, "player-error-${error.errorCodeName}")
            return@recover
        }
        if (!recoveredShortIds.add(videoId)) {
            if (isCurrent) failShort(videoId, "player-error-${httpCode ?: error.errorCodeName}")
            return@recover
        }
        streamCache.remove(videoId)
        prefetchScope.launch {
            val fresh = runCatching {
                // 403 = direct URL is IP/session-bound dead, go straight to the
                // proxy. Other failures may be a momentary network blip, so try
                // a fresh direct resolve first (the resolver falls back to
                // Invidious itself when direct fails).
                resolveShortSingleFlight(videoId, forceInvidious = httpCode == 403)
                    .await()
                    .getOrNull()
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (fresh != null && preparedVideoIds[slot] == videoId) {
                    // Repair in place: for a standby slot this re-prepares during
                    // preroll so the upcoming settle is instant instead of
                    // discovering the dead URL mid-swipe.
                    prepareStreamOnPlayer(
                        slot,
                        videoId,
                        fresh,
                        autoPlay = slot == pagerState.currentPage % 3 && pageActiveForPlayer
                    )
                } else if (isCurrent) {
                    failShort(videoId, "player-error-${httpCode ?: error.errorCodeName}")
                }
                // Standby + no fresh stream: leave the slot alone; when the
                // Short becomes current the playback effect re-resolves cold
                // (the previous behavior).
            }
        }
    }

    var lastActiveIndex by remember { mutableStateOf(-1) }
    var lastActiveShort by remember { mutableStateOf<ShortItem?>(null) }
    var reportedFullWatchForShortId by remember { mutableStateOf<String?>(null) }

    onActiveShortLoopedRef.value = { loopedVideoId, durationMs ->
        if (loopedVideoId !in suppressedImplicitVideoIds && reportedFullWatchForShortId != loopedVideoId) {
            val activeIdx = pagerState.currentPage
            val activeShort = shorts.getOrNull(activeIdx)?.takeIf { it.id == loopedVideoId }
            if (activeShort != null) {
                reportedFullWatchForShortId = loopedVideoId
                viewModel.recordShortWatch(
                    short = activeShort,
                    completionPercent = 100.0,
                    watchedMs = durationMs.coerceAtLeast(1L),
                    looped = true,
                    renderedFrame = true,
                    currentPagerIndex = activeIdx,
                    prevPagerIndex = activeIdx
                )
            }
        }
    }

    // Key ONLY on page index and current videoId so list appends never restart playback
    LaunchedEffect(pagerState.currentPage, currentShortId, isPageActive) {
        // All stream resolution and player preparation stop when the tab is off-screen.
        // Without this, background tabs keep resolving Shorts and the watchdog keeps
        // hiding them, which in turn triggers fresh feed loads in an endless loop.
        if (!isPageActive) {
            val prevShort = lastActiveShort
            if (prevShort != null &&
                prevShort.id !in suppressedImplicitVideoIds &&
                reportedFullWatchForShortId != prevShort.id
            ) {
                val prevSlot = lastActiveIndex.coerceAtLeast(0) % 3
                val prevPlayer = playerPool.getOrNull(prevSlot)
                val slotMatches = preparedVideoIds.getOrNull(prevSlot) == prevShort.id
                val durationMs = if (slotMatches) (prevPlayer?.duration ?: 0L) else 0L
                val positionMs = if (slotMatches) (prevPlayer?.currentPosition ?: 0L) else 0L
                val wasLooped = slotLooped[prevSlot] == true
                val pct = when {
                    wasLooped -> 100.0
                    durationMs > 0L -> ((positionMs.toDouble() / durationMs.toDouble()) * 100.0).coerceIn(0.0, 100.0)
                    else -> 0.0
                }
                if (wasLooped || pct >= 85.0) {
                    val firstFrameMs = slotFirstFrameAtMs.getOrNull(prevSlot) ?: 0L
                    val watchedMs = if (firstFrameMs > 0L) {
                        maxOf(positionMs, (System.currentTimeMillis() - firstFrameMs).coerceAtLeast(0L))
                    } else {
                        positionMs.coerceAtLeast(0L)
                    }
                    reportedFullWatchForShortId = prevShort.id
                    viewModel.recordShortWatch(
                        short = prevShort,
                        completionPercent = pct,
                        watchedMs = watchedMs,
                        looped = wasLooped,
                        renderedFrame = true,
                        currentPagerIndex = pagerState.currentPage,
                        prevPagerIndex = lastActiveIndex
                    )
                }
            }
            return@LaunchedEffect
        }
        val currentIndex = pagerState.currentPage
        val currentShort = shorts.getOrNull(currentIndex) ?: return@LaunchedEffect

        viewModel.recordShortViewed(currentShort.id)

        val prevShort = lastActiveShort
        if (prevShort != null && prevShort.id != currentShort.id) {
            if (prevShort.id !in suppressedImplicitVideoIds && reportedFullWatchForShortId != prevShort.id) {
                val prevSlot = lastActiveIndex.coerceAtLeast(0) % 3
                val prevPlayer = playerPool.getOrNull(prevSlot)
                val slotMatches = preparedVideoIds.getOrNull(prevSlot) == prevShort.id
                val durationMs = if (slotMatches) (prevPlayer?.duration ?: 0L) else 0L
                val positionMs = if (slotMatches) (prevPlayer?.currentPosition ?: 0L) else 0L
                val wasLooped = slotLooped[prevSlot] == true
                val firstFrameMs = slotFirstFrameAtMs.getOrNull(prevSlot) ?: 0L
                val rendered = firstFrameMs > 0L || wasLooped || positionMs > 0L
                val watchedMs = if (firstFrameMs > 0L) {
                    maxOf(positionMs, (System.currentTimeMillis() - firstFrameMs).coerceAtLeast(0L))
                } else {
                    positionMs.coerceAtLeast(0L)
                }
                val completionPercent = when {
                    wasLooped -> 100.0
                    durationMs > 0L -> ((positionMs.toDouble() / durationMs.toDouble()) * 100.0).coerceIn(0.0, 100.0)
                    else -> 0.0
                }

                viewModel.recordShortWatch(
                    short = prevShort,
                    completionPercent = completionPercent,
                    watchedMs = watchedMs,
                    looped = wasLooped,
                    renderedFrame = rendered,
                    currentPagerIndex = currentIndex,
                    prevPagerIndex = lastActiveIndex
                )
                slotLooped[prevSlot] = false
            }
        }
        lastActiveIndex = currentIndex
        lastActiveShort = currentShort
        reportedFullWatchForShortId = null

        val activeSlot = currentIndex % 3
        val activePlayer = playerPool[activeSlot]
        slotSettledAt[activeSlot] = android.os.SystemClock.uptimeMillis()

        // Pause both standby players immediately (next-two preroll slots).
        for (slot in playerPool.indices) {
            if (slot != activeSlot) {
                playerPool[slot].playWhenReady = false
                playerPool[slot].pause()
            }
        }

        if (preparedVideoIds[activeSlot] == currentShort.id && activePlayer.playbackState != Player.STATE_IDLE) {
            if (renderedFirstFrame[activeSlot]) {
                android.util.Log.d(
                    "FRONTPORCH_SHORTS",
                    "shorts settled prerolled slot=$activeSlot buffered=${(activePlayer.bufferedPosition - activePlayer.currentPosition).coerceAtLeast(0L)}ms (frame already rendered)"
                )
                slotSettledAt[activeSlot] = 0L
                slotPreparedAt[activeSlot] = 0L
                slotFirstFrameAtMs[activeSlot] = System.currentTimeMillis()
                slotLooped[activeSlot] = false
            }
            isResolvingCurrent = false
            if (isPageActive) {
                activePlayer.playWhenReady = true
                activePlayer.play()
            } else {
                activePlayer.playWhenReady = false
                activePlayer.pause()
            }
        } else {
            android.util.Log.d(
                "FRONTPORCH_SHORTS",
                "shorts settle-cold id=${currentShort.id} slot=$activeSlot cached=${currentShort.id in streamCache}"
            )
            activePlayer.stop()
            isResolvingCurrent = true
            var resolveError: String? = null
            val resolved = currentShort.resolvedStream?.let { ResolvedShortStream(it, currentShort.resolvedCaptions) }
                ?: streamCache[currentShort.id]
                ?: resolveShortSingleFlight(currentShort.id).await().let { result ->
                    result.getOrNull()?.also { cacheResolvedShort(currentShort.id, it) }
                        ?: run {
                            resolveError = result.exceptionOrNull()?.message ?: "unknown error"
                            null
                        }
                }

            isResolvingCurrent = false

            if (resolved != null) {
                // The selected language is forced. A Short whose audio is not in
                // it (or is unlabeled with a non-matching title) must be skipped
                // rather than played in the creator's original language.
                if (!AudioLanguageMatcher.isAuto(preferredAudioLanguage) && !audioLanguageOk(currentShort, resolved)) {
                    failShort(currentShort.id, "no $preferredAudioLanguage audio track")
                    return@LaunchedEffect
                }
                prepareStreamOnPlayer(activeSlot, currentShort.id, resolved, autoPlay = isPageActive)
            } else {
                failShort(
                    currentShort.id,
                    resolveError?.let { "resolve-failed: $it" } ?: "resolve-failed"
                )
                return@LaunchedEffect
            }
        }

        // Next-Short preparation lives in its own prefetchScope effect below:
        // this effect is cancelled by every swipe, which used to abort the
        // preload mid-flight and leave the next Short cold.
    }

    // Watchdog: a resolved stream can still fail to produce frames (unsupported codec,
    // audio-only selection, decoder stall), which shows up as a permanently black page.
    // If the visible Short never renders, block it so the pager moves on instead of
    // leaving the user staring at a black screen.
    LaunchedEffect(pagerState.currentPage, currentShortId, isPageActive) {
        if (!isPageActive) return@LaunchedEffect
        val index = pagerState.currentPage
        val short = shorts.getOrNull(index) ?: return@LaunchedEffect
        val slot = index % 3
        val player = playerPool[slot]

        // Wait until the playback effect has handed this Short to its player slot.
        var waited = 0L
        var totalWaited = 0L
        while (preparedVideoIds[slot] != short.id) {
            totalWaited += SHORT_WATCHDOG_POLL_MS
            if (player.playerError != null && short.id !in recoveredShortIds) {
                failShort(short.id, "prep-player-error")
                return@LaunchedEffect
            }
            if (totalWaited >= SHORT_TOTAL_TIMEOUT_MS) {
                failShort(short.id, "prep-timeout")
                return@LaunchedEffect
            }
            if (!isResumed(lifecycle)) {
                waited = 0L
            } else if (isResolvingCurrent) {
                // Resolution is legitimately in flight in the playback effect;
                // counting it against the prepare timer hid slow-but-fine
                // Shorts mid-resolve. The total cap above still bounds it.
                waited = 0L
            } else if (slotBuffering[slot]) {
                waited = 0L
            } else if (waited >= SHORT_PREPARE_TIMEOUT_MS) {
                failShort(short.id, "prep-timeout")
                return@LaunchedEffect
            } else {
                waited += SHORT_WATCHDOG_POLL_MS
            }
            delay(SHORT_WATCHDOG_POLL_MS)
        }

        // Then require an actual rendered frame. A player that reports a video track but
        // never paints is exactly the blank-black-screen case.
        waited = 0L
        totalWaited = 0L
        while (!renderedFirstFrame[slot]) {
            totalWaited += SHORT_WATCHDOG_POLL_MS
            if (player.playerError != null && short.id !in recoveredShortIds) {
                failShort(short.id, "render-player-error")
                return@LaunchedEffect
            }
            if (totalWaited >= SHORT_TOTAL_TIMEOUT_MS) {
                failShort(short.id, "render-timeout")
                return@LaunchedEffect
            }
            if (!isResumed(lifecycle)) {
                waited = 0L
            } else if (slotBuffering[slot]) {
                waited = 0L
            } else if (waited >= SHORT_RENDER_TIMEOUT_MS) {
                failShort(short.id, "render-timeout")
                return@LaunchedEffect
            } else {
                waited += SHORT_WATCHDOG_POLL_MS
            }
            delay(SHORT_WATCHDOG_POLL_MS)
        }
    }

    // Top-edge spring bounce when pulling down on the first Short
    val topBounceConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (pagerState.currentPage == 0 && available.y > 0f) {
                    scope.launch {
                        val damped = (overscrollY.value + available.y * 0.35f).coerceAtMost(180f)
                        overscrollY.snapTo(damped)
                    }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (overscrollY.value > 0f) {
                    overscrollY.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    )
                }
                return Velocity.Zero
            }
        }
    }

    VerticalPager(
        state = pagerState,
        beyondViewportPageCount = 2,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .nestedScroll(topBounceConnection)
            .graphicsLayer { translationY = overscrollY.value }
    ) { page ->
        val activeSlot = page % 3
        val slotPlayer = playerPool[activeSlot]
        val isCurrentPage = (page == pagerState.currentPage)
        val pageShort = shorts.getOrNull(page)
        // Keep the loading indicator visible until the player actually paints a frame so a
        // ExoPlayer's surface paints black until the first frame arrives, so keep the poster
        // above the PlayerView until this exact Short has actually rendered its first frame.
        val hasRenderedFrame = pageShort != null &&
            preparedVideoIds.getOrNull(activeSlot) == pageShort.id &&
            renderedFirstFrame[activeSlot]
        val showSpinner = isCurrentPage && isPageActive &&
            (isResolvingCurrent || slotBuffering[activeSlot] || (!hasRenderedFrame && preparedVideoIds.getOrNull(activeSlot) == pageShort?.id))
        val showPoster = !isCurrentPage || !isPageActive || !hasRenderedFrame

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        if (isCurrentPage && isPageActive) {
                            // Tap the video to pause/play. Compose control buttons consume their
                            // own taps, so they don't reach this handler.
                            val exo = playerPool[activeSlot]
                            // Don't allow a pause before the first frame: the render watchdog
                            // would then "fix" a healthy Short by blocking it as broken.
                            if (exo.playbackState != Player.STATE_IDLE && renderedFirstFrame[activeSlot]) {
                                val shouldPlay = !exo.playWhenReady
                                exo.playWhenReady = shouldPlay
                                if (shouldPlay) exo.play() else exo.pause()
                            }
                        } else {
                            showShortsControls = !showShortsControls
                        }
                    })
                }
        ) {
            // Only attach a surface while Shorts is the visible tab. This keeps video from
            // bleeding into neighbouring tabs while the screen itself stays mounted, so the
            // pager position and buffered players survive tab switches.
            // The NEXT page also gets a surface (behind its poster) so the standby
            // player can preroll its first frame while paused; on settle it just
            // plays instead of paying surface-attach + decoder start at swipe time.
            val isSettledPage = page == pagerState.currentPage
            val isPreloadPage = page == pagerState.currentPage + 1 || page == pagerState.currentPage + 2
            if ((isCurrentPage || isPreloadPage) && isPageActive) {
                AndroidView(
                    factory = { ctx ->
                        @Suppress("InflateParams")
                        (LayoutInflater.from(ctx).inflate(R.layout.view_shorts_player, null) as PlayerView).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            player = null
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            setKeepContentOnPlayerReset(true)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            (videoSurfaceView as? android.view.SurfaceView)?.background = null
                        }
                    },
                    update = { view ->
                        // Bind ExoPlayer to the settled page and to the preload
                        // (next) page so the standby player prerolls behind its
                        // poster. Each slot has its own player/view pair, so the
                        // two surfaces never fight over one player.
                        val targetPlayer = if (isSettledPage || isPreloadPage) slotPlayer else null
                        if (view.player != targetPlayer) {
                            view.player = targetPlayer
                            if (targetPlayer != null && targetPlayer.playbackState == Player.STATE_READY) {
                                // Nudge the surface to render the current frame after (re)binding.
                                targetPlayer.seekTo(targetPlayer.currentPosition)
                            }
                        }
                        view.setKeepContentOnPlayerReset(true)
                        // PlayerView owns subtitleView visibility; only style the view.
                        view.subtitleView?.apply {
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
                    onRelease = { view ->
                        view.player = null
                    },
                    modifier = Modifier.fillMaxSize().background(Color.Black)
                )
            }

            // Poster sits above the player surface until this exact Short renders its first
            // frame. During resolution/buffering the user sees the video thumbnail instead of
            // ExoPlayer's black surface; it disappears as soon as real video is on screen.
            if (showPoster) {
                pageShort?.let { posterShort ->
                    AsyncImage(
                        model = "https://i.ytimg.com/vi/${posterShort.id}/hqdefault.jpg",
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f))
                    )
                }
            }

            if (showSpinner) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            if (isCurrentPage && shortSkipBannerText != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Black.copy(alpha = 0.80f),
                    modifier = Modifier
                        .padding(top = 56.dp)
                        .align(Alignment.TopCenter)
                ) {
                    Text(
                        text = shortSkipBannerText.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (isCurrentPage && showShortsControls && pageShort != null) {
                val channelId = pageShort.channelId
                val channelLabel = pageShort.channelTitle.ifBlank { "Creator" }
                val isSubscribed = channelId.isNotBlank() && channelId in subscribedChannelIds

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, bottom = 80.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Tapping the creator opens their in-app Shorts channel page.
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.5f))
                                .clickable {
                                    if (channelId.isNotBlank()) {
                                        onOpenChannel(channelId, channelLabel)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = channelLabel.take(1).uppercase(),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "@$channelLabel",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }

                        if (channelId.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (isSubscribed) Color.White.copy(alpha = 0.2f)
                                        else MaterialTheme.colorScheme.primary
                                    )
                                    .clickable { onToggleSubscribe(channelId, channelLabel) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (isSubscribed) "Subscribed" else "Subscribe",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        val canBlockChannel = channelId.isBlank() || channelId !in blockedShortChannelIds
                        if (canBlockChannel) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Red.copy(alpha = 0.85f))
                                    .clickable {
                                        suppressedImplicitVideoIds.add(pageShort.id)
                                        shortSkipBannerText = if (channelLabel.isNotBlank() &&
                                            !channelLabel.equals("YouTube Creator", ignoreCase = true) &&
                                            !channelLabel.equals("Creator", ignoreCase = true)
                                        ) {
                                            "Blocked @$channelLabel"
                                        } else {
                                            "Channel blocked"
                                        }
                                        onNotInterestedChannel(pageShort)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Not Interested",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    val soundText = ShortsAudio.displayAudioTitle(pageShort.audioTrackTitle, pageShort.channelTitle)
                    Spacer(Modifier.height(6.dp))
                    // A pill (not bare text) so the same-audio action is an obvious, reliable tap
                    // target. Tapping opens the pivot grid of every Short using this sound.
                    Row(
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable {
                                onOpenAudioSearch(pageShort.id, soundText, pageShort.title)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = soundText,
                            color = Color.White.copy(alpha = 0.9f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (isCurrentPage && showShortsControls && pageShort != null) {
                var captionMenuExpanded by remember { mutableStateOf(false) }
                var moreOptionsExpanded by remember { mutableStateOf(false) }
                val isLiked = pageShort.id in likedShortIds

                // Like / dislike sit directly above the CC and More options button on the right edge.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 80.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(
                        onClick = { onLikeShort(pageShort) },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = if (isLiked) "Unlike Short" else "Like Short",
                            tint = if (isLiked) Color(0xFFFA243C) else Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/shorts/${pageShort.id}")
                            }
                            val chooser = Intent.createChooser(shareIntent, "Share Short").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(chooser) }
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share Short",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Box {
                        IconButton(
                            onClick = { captionMenuExpanded = true },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ClosedCaption,
                                contentDescription = "Closed Captions",
                                tint = if (currentShortCaption != "Off") MaterialTheme.colorScheme.primary else Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = captionMenuExpanded,
                            onDismissRequest = { captionMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Subtitles / CC") },
                                onClick = {},
                                enabled = false
                            )
                            HorizontalDivider()
                            availableShortCaptions.forEach { cap ->
                                DropdownMenuItem(
                                    text = { Text(cap) },
                                    onClick = {
                                        captionMenuExpanded = false
                                        currentShortCaption = cap
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { moreOptionsExpanded = true },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More Options",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = moreOptionsExpanded,
                            onDismissRequest = { moreOptionsExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Not Interested / Block Channel") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Block,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    moreOptionsExpanded = false
                                    suppressedImplicitVideoIds.add(pageShort.id)
                                    val label = pageShort.channelTitle.ifBlank { "Creator" }
                                    shortSkipBannerText = if (label.isNotBlank() &&
                                        !label.equals("YouTube Creator", ignoreCase = true) &&
                                        !label.equals("Creator", ignoreCase = true)
                                    ) {
                                        "Blocked @$label"
                                    } else {
                                        "Channel blocked"
                                    }
                                    onNotInterestedChannel(pageShort)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
