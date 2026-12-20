package io.tehred5pade.frontporch.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import io.tehred5pade.frontporch.data.download.VideoDownloadManager
import io.tehred5pade.frontporch.data.search.YouTubeSearchRepository
import io.tehred5pade.frontporch.ui.downloads.DownloadQuality
import okhttp3.OkHttpClient

/**
 * The Search tab: a pinned search field above the live results list.
 *
 * The field stays editable for as long as this tab is the active pager page. Because the pager
 * keeps every page mounted, [isPageActive] also gates focus and back handling so a backgrounded
 * Search tab never steals the keyboard or consumes the root back gesture.
 */
@Composable
fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    searchRepo: YouTubeSearchRepository,
    okHttpClient: OkHttpClient,
    downloadManager: VideoDownloadManager,
    subscribedChannelIds: Set<String>,
    hazeState: HazeState? = null,
    glassStyle: HazeStyle? = null,
    isPageActive: Boolean,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    preferredAudioLanguage: String = "en",
    defaultDownloadQuality: String = DownloadQuality.BEST_AVAILABLE.name,
    allowHighResDownloads: Boolean = true,
    onPlayVideo: (videoId: String, title: String, channelName: String) -> Unit,
    onPlayShort: (
        videoId: String,
        title: String,
        channelId: String,
        channelTitle: String,
        searchQuery: String
    ) -> Unit,
    onOpenChannel: (channelId: String, channelTitle: String) -> Unit,
    onToggleSubscribe: (channelId: String, channelTitle: String) -> Unit,
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> },
    onFilterBarStateChanged: (SearchFilterBarState?) -> Unit = {}
) {
    // The search bar floats over the results (transparent surround) instead of
    // sitting in a Column slot on an opaque background: in a slot, scrolling
    // thumbnails were hard-clipped in a straight line at the bar's bottom edge.
    // The results screen reserves the bar's height in its top padding, so at
    // rest everything sits where it did before.
    Box(modifier = Modifier.fillMaxSize()) {
        YouTubeSearchResultsScreen(
            query = query,
            searchRepo = searchRepo,
            okHttpClient = okHttpClient,
            downloadManager = downloadManager,
            subscribedChannelIds = subscribedChannelIds,
            hazeState = hazeState,
            glassStyle = glassStyle,
            // 52.dp search bar + the original 8.dp gap below it.
            topContentPadding = topContentPadding + 52.dp + 8.dp,
            bottomContentPadding = bottomContentPadding,
            startContentPadding = startContentPadding,
            endContentPadding = endContentPadding,
            preferredAudioLanguage = preferredAudioLanguage,
            defaultDownloadQuality = defaultDownloadQuality,
            allowHighResDownloads = allowHighResDownloads,
            onPlayVideo = onPlayVideo,
            onPlayShort = onPlayShort,
            onOpenChannel = onOpenChannel,
            onToggleSubscribe = onToggleSubscribe,
            onBackOverlayChanged = onBackOverlayChanged,
            onFilterBarStateChanged = onFilterBarStateChanged,
            onDismiss = { onQueryChange("") },
            handleBack = isPageActive && query.isNotBlank()
        )
        // The search field itself is drawn by MainActivity as a sibling of the
        // haze source (like the tab bar) so its frosted blur/color match; this
        // tab only provides the results list that runs underneath it.
    }
}
