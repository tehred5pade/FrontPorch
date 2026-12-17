package io.tehred5pade.frontporch.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> }
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        FrostedTopSearchBar(
            query = query,
            // This tab owns the search field, but opening the tab must not pop
            // the keyboard: only user taps focus the field (like the other tabs'
            // pinned search fields).
            isSearchActive = false,
            showBackButton = false,
            hazeState = hazeState,
            glassStyle = glassStyle,
            onQueryChange = onQueryChange,
            onActivateSearch = {},
            onCloseSearch = { onQueryChange("") },
            onSubmitSearch = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp + startContentPadding, end = 16.dp + endContentPadding)
                .padding(top = topContentPadding)
        )

        YouTubeSearchResultsScreen(
            query = query,
            searchRepo = searchRepo,
            okHttpClient = okHttpClient,
            downloadManager = downloadManager,
            subscribedChannelIds = subscribedChannelIds,
            hazeState = hazeState,
            glassStyle = glassStyle,
            topContentPadding = 8.dp,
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
            onDismiss = { onQueryChange("") },
            handleBack = isPageActive && query.isNotBlank()
        )
    }
}
