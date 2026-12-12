package io.tehred5pade.frontporch.ui.trending

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeSource
import io.tehred5pade.frontporch.discover.DiscoverCategory
import io.tehred5pade.frontporch.discover.DiscoverRepository
import io.tehred5pade.frontporch.ui.common.frostedGlass
import io.tehred5pade.frontporch.ui.feed.YouTubeThumbnail
import io.tehred5pade.frontporch.ui.models.VideoItem
import io.tehred5pade.frontporch.util.isTvDevice
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import io.tehred5pade.frontporch.util.tvFocusHighlight
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrendingScreen(
    enabledCategories: Set<String>,
    onUpdateEnabledCategories: (Set<String>) -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    okHttpClient: OkHttpClient,
    hazeState: HazeState?,
    glassStyle: HazeStyle?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    reloadTick: Int = 0
) {
    val repository = remember(okHttpClient) { DiscoverRepository(client = okHttpClient) }
    val scope = rememberCoroutineScope()

    // The tab bar is a sibling of the app's haze source. Give Trending its own source so the
    // edit menu can be a sibling too — that is what lets Haze blur the videos behind it.
    val menuHazeState = remember { HazeState() }

    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    var showEditDialog by remember { mutableStateOf(false) }
    var selectedCategoryFilter by remember { mutableStateOf<DiscoverCategory?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }

    val activeCategories = remember(enabledCategories) {
        DiscoverCategory.entries.filter { enabledCategories.contains(it.id) || enabledCategories.contains(it.name) }
    }

    val categoryVideosMap = remember { mutableStateMapOf<DiscoverCategory, List<VideoItem>>() }
    val categoryLoadingMap = remember { mutableStateMapOf<DiscoverCategory, Boolean>() }

    fun loadCategory(cat: DiscoverCategory, force: Boolean = false) {
        if (!force && categoryVideosMap.containsKey(cat)) return
        categoryLoadingMap[cat] = true
        scope.launch {
            val videos = repository.fetchCategoryVideoItems(cat)
            categoryVideosMap[cat] = videos
            categoryLoadingMap[cat] = false
        }
    }

    LaunchedEffect(activeCategories, reloadTick) {
        activeCategories.forEach { cat ->
            loadCategory(cat, force = reloadTick > 0)
        }
    }

    fun refreshAll() {
        isRefreshing = true
        scope.launch {
            activeCategories.forEach { cat ->
                categoryLoadingMap[cat] = true
                val videos = repository.fetchCategoryVideoItems(cat)
                categoryVideosMap[cat] = videos
                categoryLoadingMap[cat] = false
            }
            isRefreshing = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .hazeSource(state = menuHazeState)
    ) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { refreshAll() },
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = topContentPadding,
                        bottom = bottomContentPadding
                    )
            ) {
                // Top Title & Edit Button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + startContentPadding, end = 16.dp + endContentPadding, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Trending",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (isTv) {
                        Button(onClick = { refreshAll() }) {
                            Text("Refresh", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    IconButton(onClick = { showEditDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit Trending Sections",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (activeCategories.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "No trending sections enabled",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = { showEditDialog = true }) {
                                Text("Edit Sections")
                            }
                        }
                    }
                } else {
                    // Category Filter Chips
                    LazyRow(
                        contentPadding = PaddingValues(start = 16.dp + startContentPadding, end = 16.dp + endContentPadding, top = 4.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            FilterChip(
                                selected = selectedCategoryFilter == null,
                                onClick = { selectedCategoryFilter = null },
                                label = { Text("All") }
                            )
                        }
                        items(activeCategories) { cat ->
                            FilterChip(
                                selected = selectedCategoryFilter == cat,
                                onClick = {
                                    selectedCategoryFilter = if (selectedCategoryFilter == cat) null else cat
                                },
                                label = { Text(cat.label) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val displayCategory = selectedCategoryFilter
                    if (displayCategory != null) {
                        // Single Category Detailed View
                        val videos = categoryVideosMap[displayCategory].orEmpty()
                        val isLoading = categoryLoadingMap[displayCategory] == true

                        if (isLoading && videos.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else if (videos.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No videos found for ${displayCategory.label}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 300.dp),
                                contentPadding = PaddingValues(
                                    start = startContentPadding + 16.dp,
                                    end = 16.dp + endContentPadding,
                                    top = 8.dp,
                                    bottom = 8.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(videos, key = { it.id }) { video ->
                                    TrendingVideoCard(
                                        video = video,
                                        okHttpClient = okHttpClient,
                                        onClick = { onVideoClick(video) }
                                    )
                                }
                            }
                        }
                    } else {
                        // Multi-Category Sections View
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = startContentPadding + 16.dp,
                                end = 16.dp + endContentPadding,
                                top = 8.dp,
                                bottom = 8.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(24.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(activeCategories, key = { it.id }) { cat ->
                                val videos = categoryVideosMap[cat].orEmpty()
                                val isLoading = categoryLoadingMap[cat] == true

                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = cat.label,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        TextButton(onClick = { selectedCategoryFilter = cat }) {
                                            Text("See all")
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    if (isLoading && videos.isEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(180.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator()
                                        }
                                    } else if (videos.isEmpty()) {
                                        Text(
                                            text = "No videos available right now",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    } else {
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(videos, key = { it.id }) { video ->
                                                TrendingHorizontalVideoCard(
                                                    video = video,
                                                    okHttpClient = okHttpClient,
                                                    onClick = { onVideoClick(video) }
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
    }
    }

    // Sibling of the Trending haze source, like the tab bar is of the app's source.
    if (showEditDialog) {
        TrendingCategoriesDialog(
            enabledCategories = enabledCategories,
            onUpdateEnabledCategories = onUpdateEnabledCategories,
            onDismiss = { showEditDialog = false },
            hazeState = menuHazeState,
            glassStyle = glassStyle
        )
    }
    }
}

@Composable
fun TrendingCategoriesDialog(
    enabledCategories: Set<String>,
    onUpdateEnabledCategories: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    hazeState: HazeState?,
    glassStyle: HazeStyle?
) {
    var tempCategories by remember(enabledCategories) {
        mutableStateOf(
            if (enabledCategories.isEmpty()) {
                DiscoverCategory.entries.map { it.id }.toSet()
            } else {
                enabledCategories
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .heightIn(max = 520.dp)
                .frostedGlass(
                    hazeState = hazeState,
                    glassStyle = glassStyle,
                    shape = RoundedCornerShape(20.dp),
                    elevation = 0.dp
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        items(DiscoverCategory.entries) { cat ->
                            val isChecked = tempCategories.contains(cat.id) || tempCategories.contains(cat.name)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val next = tempCategories.toMutableSet()
                                        if (isChecked) {
                                            next.remove(cat.id)
                                            next.remove(cat.name)
                                        } else {
                                            next.add(cat.id)
                                        }
                                        tempCategories = next
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = cat.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                                Switch(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        val next = tempCategories.toMutableSet()
                                        if (checked) {
                                            next.add(cat.id)
                                        } else {
                                            next.remove(cat.id)
                                            next.remove(cat.name)
                                        }
                                        tempCategories = next
                                    }
                                )
                            }
                        }
                    }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss
                    ) {
                        Text(
                            text = "Cancel",
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    TextButton(
                        onClick = {
                            onUpdateEnabledCategories(tempCategories)
                            onDismiss()
                        }
                    ) {
                        Text(
                            text = "Save",
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendingVideoCard(
    video: VideoItem,
    okHttpClient: OkHttpClient,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp)) else Modifier)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            YouTubeThumbnail(
                videoId = video.id,
                contentDescription = video.title,
                okHttpClient = okHttpClient,
                thumbnailUrl = video.thumbnailUrl,
                modifier = Modifier.fillMaxSize()
            )

            if (video.durationText.isNotBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = video.durationText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = video.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = buildString {
                append(video.channelTitle)
                if (video.viewCountText.isNotBlank()) {
                    append(" • ")
                    append(video.viewCountText)
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TrendingHorizontalVideoCard(
    video: VideoItem,
    okHttpClient: OkHttpClient,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Column(
        modifier = Modifier
            .width(220.dp)
            .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)) else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
                .clip(RoundedCornerShape(10.dp))
        ) {
            YouTubeThumbnail(
                videoId = video.id,
                contentDescription = video.title,
                okHttpClient = okHttpClient,
                thumbnailUrl = video.thumbnailUrl,
                modifier = Modifier.fillMaxSize()
            )

            if (video.durationText.isNotBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = video.durationText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = video.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = video.channelTitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
