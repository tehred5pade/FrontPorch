package io.tehred5pade.frontporch.ui.player

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.data.ryd.ReturnYouTubeDislikeClient
import io.tehred5pade.frontporch.data.ryd.ReturnYouTubeDislikeStats
import io.tehred5pade.frontporch.data.ryd.adjustedReturnYouTubeDislikeCounts
import io.tehred5pade.frontporch.data.ryd.formatReturnYouTubeDislikeCount
import io.tehred5pade.frontporch.data.video.VideoDetailsAndComments
import io.tehred5pade.frontporch.data.video.VideoMetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun VideoDetailsAndCommentsSection(
    videoId: String,
    fallbackTitle: String,
    fallbackChannel: String,
    metadataRepo: VideoMetadataRepository,
    rydClient: ReturnYouTubeDislikeClient? = null,
    returnYouTubeDislikeEnabled: Boolean = true,
    subscribedChannelIds: Set<String> = emptySet(),
    onToggleSubscribe: (channelId: String, channelTitle: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var details by remember(videoId) {
        mutableStateOf(
            VideoDetailsAndComments(
                title = fallbackTitle,
                channelName = fallbackChannel,
                description = "",
                comments = emptyList()
            )
        )
    }
    var isLoadingComments by remember(videoId) { mutableStateOf(true) }
    var descriptionExpanded by remember(videoId) { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var rydStats by remember(videoId, rydClient) { mutableStateOf<ReturnYouTubeDislikeStats?>(null) }
    var rydVote by remember(videoId, rydClient) {
        mutableStateOf(rydClient?.storedVote(videoId) ?: 0)
    }
    var rydVoteInProgress by remember(videoId) { mutableStateOf(false) }
    var rydVoteError by remember(videoId) { mutableStateOf<String?>(null) }
    val scheme = MaterialTheme.colorScheme
    val channelId = details.channelId
    val isSubscribed = channelId.isNotBlank() && channelId in subscribedChannelIds

    LaunchedEffect(videoId) {
        isLoadingComments = true
        details = metadataRepo.loadDetailsAndComments(videoId, fallbackTitle, fallbackChannel)
        isLoadingComments = false
    }

    LaunchedEffect(videoId, rydClient, returnYouTubeDislikeEnabled) {
        val client = rydClient ?: return@LaunchedEffect
        rydVote = client.storedVote(videoId)
        if (!returnYouTubeDislikeEnabled) {
            rydStats = null
            rydVoteError = null
            return@LaunchedEffect
        }
        rydStats = runCatching { client.fetchStats(videoId) }.getOrNull()
    }

    fun submitRydVote(targetVote: Int) {
        val client = rydClient ?: return
        if (!returnYouTubeDislikeEnabled || rydVoteInProgress) return

        val previousVote = rydVote
        val previousStats = rydStats
        val requestedVote = if (previousVote == targetVote) 0 else targetVote
        val (nextLikes, nextDislikes) = adjustedReturnYouTubeDislikeCounts(
            likes = previousStats?.likes,
            dislikes = previousStats?.dislikes,
            fromVote = previousVote,
            toVote = requestedVote
        )

        rydVote = requestedVote
        if (previousStats != null) {
            rydStats = previousStats.copy(
                likes = nextLikes ?: previousStats.likes,
                dislikes = nextDislikes ?: previousStats.dislikes
            )
        }
        rydVoteInProgress = true
        rydVoteError = null

        coroutineScope.launch {
            try {
                rydVote = client.submitVote(videoId, requestedVote)
                if (previousStats == null) {
                    rydStats = runCatching { client.fetchStats(videoId) }.getOrNull()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                rydVote = previousVote
                rydStats = previousStats
                rydVoteError = "Couldn't save your vote. Try again."
            } finally {
                rydVoteInProgress = false
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Title & Channel Name
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = details.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface
                )
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = details.channelName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/watch?v=$videoId")
                        }
                        val chooser = Intent.createChooser(shareIntent, "Share Video").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(chooser) }
                    }) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share Video",
                            tint = scheme.onSurfaceVariant
                        )
                    }
                }
                if (channelId.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = { onToggleSubscribe(channelId, details.channelName) },
                        modifier = Modifier.height(32.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSubscribed) scheme.surfaceContainerHigh else scheme.primary,
                            contentColor = if (isSubscribed) scheme.onSurface else scheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (isSubscribed) "Unsubscribe" else "Subscribe",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                if (rydClient != null && returnYouTubeDislikeEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    ReturnYouTubeDislikeVoteBar(
                        likesLabel = formatReturnYouTubeDislikeCount(rydStats?.likes),
                        dislikesLabel = formatReturnYouTubeDislikeCount(rydStats?.dislikes),
                        rydStats = rydStats,
                        vote = rydVote,
                        enabled = !rydVoteInProgress,
                        onVote = { targetVote -> submitRydVote(targetVote) }
                    )
                    if (rydVoteError != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = rydVoteError!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.error
                        )
                    } else if (rydStats != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Counts via Return YouTube Dislike",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Collapsible Description Card
        if (details.description.isNotBlank()) {
            item(key = "description") {
                Surface(
                    color = scheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { descriptionExpanded = !descriptionExpanded }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = if (descriptionExpanded) "Description (tap to collapse)" else "Description",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = details.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Comments Header
        item(key = "comments_header") {
            HorizontalDivider(color = scheme.outlineVariant)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isLoadingComments) "Comments..." else "Comments (${details.comments.size})",
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface
            )
        }

        // Comments List
        items(details.comments, key = { it.id }) { comment ->
            Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = comment.author,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant
                )
                Text(
                    text = comment.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface
                )
                val metaLine = listOfNotNull(
                    comment.likeCount.takeIf { it.isNotBlank() }?.let { "$it likes" },
                    comment.publishedTime.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ReturnYouTubeDislikeVoteBar(
    likesLabel: String,
    dislikesLabel: String,
    rydStats: ReturnYouTubeDislikeStats?,
    vote: Int,
    enabled: Boolean,
    onVote: (Int) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val likesCount = rydStats?.likes ?: 0L
    val dislikesCount = rydStats?.dislikes ?: 0L
    val total = likesCount + dislikesCount
    val likeRatio = if (total > 0L) (likesCount.toFloat() / total.toFloat()).coerceIn(0.05f, 0.95f) else 0.5f

    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            color = scheme.surfaceVariant,
            shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                ReturnYouTubeDislikeVoteSegment(
                    icon = Icons.Default.ThumbUp,
                    label = likesLabel,
                    contentDescription = if (vote == 1) "Unlike, $likesLabel likes" else "Like, $likesLabel likes",
                    selected = vote == 1,
                    enabled = enabled,
                    onClick = { onVote(if (vote == 1) 0 else 1) }
                )
                VerticalDivider(
                    modifier = Modifier
                        .height(24.dp)
                        .width(1.dp),
                    color = scheme.outlineVariant
                )
                ReturnYouTubeDislikeVoteSegment(
                    icon = Icons.Default.ThumbDown,
                    label = dislikesLabel,
                    contentDescription = if (vote == -1) "Undislike, $dislikesLabel dislikes" else "Dislike, $dislikesLabel dislikes",
                    selected = vote == -1,
                    enabled = enabled,
                    onClick = { onVote(if (vote == -1) 0 else -1) }
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        // Like and Dislike Ratio Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(scheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(likeRatio)
                    .background(Color(0xFFFA243C))
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(1f - likeRatio)
                    .background(scheme.outlineVariant)
            )
        }
    }
}

@Composable
private fun RowScope.ReturnYouTubeDislikeVoteSegment(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val foreground = if (selected) Color(0xFFFA243C) else scheme.onSurfaceVariant
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .then(if (selected) Modifier.background(scheme.primaryContainer) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(horizontal = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground.copy(alpha = if (enabled) 1f else 0.55f),
                modifier = Modifier.height(20.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = foreground.copy(alpha = if (enabled) 1f else 0.55f),
                maxLines = 1
            )
        }
    }
}
