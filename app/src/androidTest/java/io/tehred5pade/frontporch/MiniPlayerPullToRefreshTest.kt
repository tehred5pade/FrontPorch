package io.tehred5pade.frontporch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeSource
import io.tehred5pade.frontporch.ui.player.MiniPodcastBar
import io.tehred5pade.frontporch.ui.player.PodcastPlayerOverlay
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import io.tehred5pade.frontporch.FrontPorchApp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Structural replica of the app hierarchy around the subscriptions feed:
 * HorizontalPager -> PullToRefreshBox -> LazyColumn, with each mini-player
 * overlay variant drawn as a later sibling (same as in MainActivity).
 * Verifies a pull-down at the top of the list still triggers onRefresh.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
class MiniPlayerPullToRefreshTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var refreshCount = 0

    @androidx.compose.runtime.Composable
    private fun FeedReplica(pagerEnabled: Boolean, usePager: Boolean = true) {
        val pullState = rememberPullToRefreshState()
        val listState = rememberLazyListState()
        val feed: @androidx.compose.runtime.Composable () -> Unit = {
            PullToRefreshBox(
                isRefreshing = false,
                onRefresh = { refreshCount++ },
                state = pullState,
                modifier = Modifier.fillMaxSize(),
                indicator = {}
            ) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items((0 until 20).toList()) { index ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {}
                                )
                                .padding(12.dp)
                        ) {
                            Text("item $index")
                        }
                    }
                }
            }
        }
        if (usePager) {
            val pagerState = rememberPagerState(initialPage = 0) { 2 }
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pagerEnabled,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                if (page == 0) feed() else Spacer(Modifier.fillMaxSize())
            }
        } else {
            feed()
        }
    }

    /** PodcastPlayerOverlay minimized branch: plain full-size Box, bar docked at bottom. */
    @androidx.compose.runtime.Composable
    private fun PodcastMinimizedReplica() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 80.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(Color.DarkGray)
                    .clickable { }
            )
        }
    }

    /** PodcastPlayerOverlay intermediate branch at fraction 0.7 AFTER the fix:
     *  dim Box carries no clickable (it blocked the feed even when disabled) and
     *  the fading sheet has no drag handler past halfway, so only the mini bar
     *  at the bottom intercepts touches. */
    @androidx.compose.runtime.Composable
    private fun PodcastIntermediateReplica() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center
        ) {
            // Fading sheet area (no pointer input at fraction >= 0.5).
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .height(300.dp)
                    .background(Color.Gray.copy(alpha = 0.3f))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 80.dp)
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(Color.DarkGray)
                    .clickable { }
            )
        }
    }

    /** DraggableVideoPlayerOverlay minimized: full-size root, only the docked
     *  bar (with its drag pointerInput) occupies the bottom strip. */
    @androidx.compose.runtime.Composable
    private fun DraggableMinimizedReplica() {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val barTop = maxHeight - 80.dp - 64.dp
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, barTop.roundToPx()) }
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(Color.DarkGray)
                    .pointerInput(Unit) {
                        detectDragGestures { _, _ -> }
                    }
                    .clickable { }
            )
        }
    }

    /** FloatingVideoWindow: full-size plain root, small draggable window top-right. */
    @androidx.compose.runtime.Composable
    private fun FloatingReplica() {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 32.dp)
                    .fillMaxWidth(0.6f)
                    .height(140.dp)
                    .background(Color.DarkGray)
                    .pointerInput(Unit) {
                        detectDragGestures { _, _ -> }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .combinedClickable(onClick = {}, onLongClick = {})
                )
            }
        }
    }

    private fun pullDownAndAssertRefresh(
        label: String,
        startXFrac: Float = 0.5f,
        startYFrac: Float = 0.08f
    ) {
        refreshCount = 0
        composeRule.onNodeWithTag("root").performTouchInput {
            swipe(
                start = Offset(width * startXFrac, height * startYFrac),
                end = Offset(width * startXFrac, height * (startYFrac + 0.57f).coerceAtMost(0.95f)),
                durationMillis = 900
            )
        }
        composeRule.waitForIdle()
        assertTrue("$label: onRefresh was not triggered (count=$refreshCount)", refreshCount > 0)
    }

    private fun setContent(pagerEnabled: Boolean = true, usePager: Boolean = true, overlay: @androidx.compose.runtime.Composable () -> Unit = {}) {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag("root")) {
                    FeedReplica(pagerEnabled = pagerEnabled, usePager = usePager)
                    overlay()
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun baseline_noOverlay_pagerEnabled() {
        setContent()
        pullDownAndAssertRefresh("baseline")
    }

    @Test
    fun baseline_noOverlay_noPager() {
        setContent(usePager = false)
        pullDownAndAssertRefresh("baseline-no-pager")
    }

    @Test
    fun baseline_noOverlay_pagerDisabled() {
        setContent(pagerEnabled = false)
        pullDownAndAssertRefresh("baseline-pager-disabled")
    }

    @Test
    fun podcastMinimized_pagerEnabled() {
        setContent { PodcastMinimizedReplica() }
        pullDownAndAssertRefresh("podcast-minimized")
    }

    @Test
    fun podcastMinimized_pagerDisabled() {
        setContent(pagerEnabled = false) { PodcastMinimizedReplica() }
        pullDownAndAssertRefresh("podcast-minimized-pager-disabled")
    }

    @Test
    fun podcastIntermediate_pagerEnabled() {
        setContent { PodcastIntermediateReplica() }
        pullDownAndAssertRefresh("podcast-intermediate-top")
        // Pull starting on the fading sheet area (center of screen) must also
        // reach the feed once fraction >= 0.5.
        pullDownAndAssertRefresh("podcast-intermediate-center", startYFrac = 0.45f)
    }

    @Test
    fun draggableMinimized_pagerEnabled() {
        setContent { DraggableMinimizedReplica() }
        pullDownAndAssertRefresh("draggable-minimized")
    }

    /** DraggableVideoPlayerOverlay mid-collapse (p = 0.6) AFTER the fix: the
     *  comments layer is already unmounted (it fades out by p = 0.4), so a pull
     *  starting in the former comments area reaches the feed. The morphing
     *  player bar itself still owns touches on the video surface. */
    @androidx.compose.runtime.Composable
    private fun DraggableIntermediateReplica() {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val p = 0.6f
            val dockedTop = maxHeight - 80.dp - 64.dp
            val barTop = (dockedTop.value * p).dp
            val barHeight = (230.dp.value + (64.dp.value - 230.dp.value) * p).dp
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, barTop.roundToPx()) }
                    .fillMaxWidth()
                    .height(barHeight)
                    .background(Color.DarkGray)
                    .pointerInput(Unit) {
                        detectDragGestures { _, _ -> }
                    }
            )
        }
    }

    @Test
    fun draggableIntermediate_pagerEnabled() {
        setContent { DraggableIntermediateReplica() }
        // Pull starting where the (now unmounted) comments layer used to be.
        pullDownAndAssertRefresh("draggable-intermediate", startYFrac = 0.30f)
    }

    @Test
    fun floatingWindow_pagerEnabled() {
        setContent { FloatingReplica() }
        // The floating window legitimately owns drags that start on it; a pull
        // starting beside it (left side) must still reach the feed.
        pullDownAndAssertRefresh("floating-left", startXFrac = 0.08f)
    }

    // --- Exact copy of PodcastPlayerOverlay's settle/branch logic ---

    private var lastFraction = 0f
    private var externallyMinimizedState by mutableStateOf(false)

    @androidx.compose.runtime.Composable
    private fun RealSettleReplica() {
        val scope = rememberCoroutineScope()
        var collapseProgress by remember { mutableFloatStateOf(0f) }
        var collapseAnimationJob by remember { mutableStateOf<Job?>(null) }

        // Copied from PodcastPlayerOverlay.settleCollapse
        val settleCollapse: (Float) -> Unit = remember {
            { target: Float ->
                collapseAnimationJob?.cancel()
                collapseAnimationJob = scope.launch {
                    val start = collapseProgress
                    animate(
                        initialValue = start,
                        targetValue = target,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    ) { value, _ ->
                        collapseProgress = value
                        lastFraction = value
                    }
                }
            }
        }

        // Copied from PodcastPlayerOverlay's LaunchedEffect(isMinimized)
        LaunchedEffect(externallyMinimizedState) {
            if (externallyMinimizedState && collapseProgress < 0.99f) {
                settleCollapse(1f)
            } else if (!externallyMinimizedState && collapseProgress > 0.01f) {
                settleCollapse(0f)
            }
        }

        val fraction = collapseProgress.coerceIn(0f, 1f)
        if (fraction >= 0.99f) {
            // Minimized branch (plain full-size Box + docked bar)
            Box(
                modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                        .background(Color.DarkGray).clickable { settleCollapse(0f) }
                )
            }
        } else {
            // Intermediate/expanded branch: full-screen dim Box whose dismiss
            // clickable is only attached while fraction < 0.5 (post-fix).
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f * (1f - fraction)))
                    .then(
                        if (fraction < 0.5f) Modifier.clickable { settleCollapse(1f) } else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(0.9f).height(300.dp)
                        .background(Color.Gray)
                )
                if (fraction > 0.01f) {
                    Box(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 80.dp)
                            .fillMaxWidth().height(64.dp)
                            .background(Color.DarkGray)
                            .clickable { settleCollapse(0f) }
                    )
                }
            }
        }
    }

    @Test
    fun podcastRealSettle_minimizeThenPull() {
        externallyMinimizedState = false
        lastFraction = 0f
        setContent { RealSettleReplica() }
        // Simulate tapping another tab: MainActivity sets isPlayerMinimized = true.
        externallyMinimizedState = true
        // Wait until the settle animation reports the minimized end state.
        composeRule.waitUntil(timeoutMillis = 5_000) { lastFraction >= 0.99f }
        composeRule.waitForIdle()
        assertTrue(
            "settle animation should reach fraction >= 0.99, stuck at $lastFraction",
            lastFraction >= 0.99f
        )
        pullDownAndAssertRefresh("podcast-real-settle-minimized")
    }

    @Test
    fun podcastRealMiniBar_minimizedContainer_pull() {
        val hazeState = HazeState()
        val glassStyle = HazeStyle(
            backgroundColor = Color.Black,
            tints = listOf(HazeTint(Color.Gray.copy(alpha = 0.62f))),
            blurRadius = 26.dp
        )
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag("root")) {
                    Box(modifier = Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                        FeedReplica(pagerEnabled = true)
                    }
                    // Real minimized branch container + real MiniPodcastBar.
                    Box(
                        modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        MiniPodcastBar(
                            title = "Song",
                            channelName = "Artist",
                            artworkUrl = null,
                            isPlaying = true,
                            positionMs = 1_000L,
                            durationMs = 10_000L,
                            hazeState = hazeState,
                            glassStyle = glassStyle,
                            isMusicTrack = true,
                            isLiked = false,
                            isDisliked = false,
                            onLikeChanged = {},
                            onDislikeChanged = {},
                            onPreviousTrack = {},
                            onNextTrack = {},
                            onClick = {},
                            onPlayPauseClick = {},
                            onStopPlayback = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        pullDownAndAssertRefresh("real-mini-bar")
    }

    @Test
    fun realPodcastOverlay_minimizeViaState_thenPull() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as FrontPorchApp
        val db = FrontPorchDatabase.getDatabase(context)
        val repo = WatchProgressRepository(db.watchHistoryDao(), db.downloadedVideoDao())
        val hazeState = HazeState()
        val glassStyle = HazeStyle(
            backgroundColor = Color.Black,
            tints = listOf(HazeTint(Color.Gray.copy(alpha = 0.62f))),
            blurRadius = 26.dp
        )
        var extMinimized by mutableStateOf(false)
        var lastCollapse = 0f
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag("root")) {
                    Box(modifier = Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                        FeedReplica(pagerEnabled = true)
                    }
                    PodcastPlayerOverlay(
                        videoId = "testSong123",
                        title = "Test Song",
                        channelName = "Test Artist",
                        artworkUrl = null,
                        description = null,
                        mediaUrl = null,
                        localVideoPath = null,
                        expandTick = 0,
                        bottomBarHeightPx = 200,
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        watchProgressRepository = repo,
                        okHttpClient = app.apiHttpClient,
                        isMusicTrack = true,
                        isMinimized = extMinimized,
                        onMinimizedChange = { extMinimized = it },
                        onCollapseProgressChange = { lastCollapse = it },
                        onClosePlayer = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // Simulate tapping another tab (MainActivity sets isPlayerMinimized = true).
        extMinimized = true
        composeRule.waitUntil(timeoutMillis = 8_000) { lastCollapse >= 0.99f }
        composeRule.waitForIdle()
        assertTrue(
            "real overlay collapse should reach >= 0.99, stuck at $lastCollapse",
            lastCollapse >= 0.99f
        )
        pullDownAndAssertRefresh("real-overlay-minimized")
    }

    @Test
    fun realPodcastOverlay_dragSheetDown_thenPull() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as FrontPorchApp
        val db = FrontPorchDatabase.getDatabase(context)
        val repo = WatchProgressRepository(db.watchHistoryDao(), db.downloadedVideoDao())
        val hazeState = HazeState()
        val glassStyle = HazeStyle(
            backgroundColor = Color.Black,
            tints = listOf(HazeTint(Color.Gray.copy(alpha = 0.62f))),
            blurRadius = 26.dp
        )
        var extMinimized by mutableStateOf(false)
        var lastCollapse = 0f
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag("root")) {
                    Box(modifier = Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                        FeedReplica(pagerEnabled = true)
                    }
                    PodcastPlayerOverlay(
                        videoId = "testSong456",
                        title = "Drag Song",
                        channelName = "Test Artist",
                        artworkUrl = null,
                        description = null,
                        mediaUrl = null,
                        localVideoPath = null,
                        expandTick = 0,
                        bottomBarHeightPx = 200,
                        hazeState = hazeState,
                        glassStyle = glassStyle,
                        watchProgressRepository = repo,
                        okHttpClient = app.apiHttpClient,
                        isMusicTrack = true,
                        isMinimized = extMinimized,
                        onMinimizedChange = { extMinimized = it },
                        onCollapseProgressChange = { lastCollapse = it },
                        onClosePlayer = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // Drag the expanded sheet downward past the settle threshold; the drag
        // crosses fraction 0.5 mid-gesture and must stay attached, then settle
        // docked. Exercising this guards the sheetDragEnabled gating.
        composeRule.onNodeWithTag("root").performTouchInput {
            swipe(
                start = Offset(width / 2f, height * 0.35f),
                end = Offset(width / 2f, height * 0.85f),
                durationMillis = 700
            )
        }
        composeRule.waitUntil(timeoutMillis = 8_000) { lastCollapse >= 0.99f }
        composeRule.waitForIdle()
        pullDownAndAssertRefresh("real-overlay-dragged-minimized")
    }
}
