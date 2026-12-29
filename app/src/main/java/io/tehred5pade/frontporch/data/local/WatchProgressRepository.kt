package io.tehred5pade.frontporch.data.local

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.net.URI

/**
 * Stores how far the user has watched each video and restores that position when the video
 * is opened again. Writes run on an application-scoped coroutine so they still complete after
 * the player screen has been disposed.
 */
class WatchProgressRepository(
    private val dao: WatchHistoryDao,
    private val downloadedVideoDao: DownloadedVideoDao? = null,
    private val shouldAutoDelete: suspend () -> Boolean = { true },
    private val context: Context? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    /**
     * Watched fraction (0..1) per video, keyed by videoId. Drives the progress bar drawn on
     * video thumbnails; videos watched to the end are stored at 0 and therefore omitted.
     */
    val progressFlow: Flow<Map<String, Float>> = dao.observeProgress()
        .map { entries ->
            buildMap {
                for (entry in entries) {
                    if (entry.duration > 0L && entry.playbackPosition > 0L) {
                        put(
                            entry.videoId,
                            (entry.playbackPosition.toFloat() / entry.duration.toFloat())
                                .coerceIn(0f, 1f)
                        )
                    }
                }
            }
        }
        .distinctUntilChanged()

    /**
     * Returns the saved playback position for [videoId], or null when there is nothing to
     * resume from (never watched, or watched to the end).
     */
    suspend fun positionFor(videoId: String): Long? {
        val entry = dao.getForVideo(videoId) ?: return null
        val position = entry.playbackPosition
        if (position <= 0L) return null
        val duration = entry.duration
        if (duration > 0L && position >= duration - COMPLETION_SLACK_MS) return null
        return position
    }

    /**
     * Persists [positionMs] for [videoId]. A position within [COMPLETION_SLACK_MS] of the end
     * is treated as finished and stored as 0 so the next open starts from the beginning.
     */
    fun save(
        videoId: String,
        title: String,
        channelTitle: String,
        durationMs: Long,
        positionMs: Long,
        thumbnailUrl: String = if (videoId.length == 11) "https://img.youtube.com/vi/$videoId/0.jpg" else "",
        isPlaybackEnding: Boolean = false,
        isCompleted: Boolean = false
    ) {
        if (videoId.isBlank()) return

        val safeDuration = durationMs.coerceAtLeast(0L)
        val safePosition = positionMs.coerceAtLeast(0L)
        val positionToStore = if (
            isCompleted || (safeDuration > 0L && safePosition >= safeDuration - COMPLETION_SLACK_MS)
        ) {
            0L
        } else {
            safePosition
        }

        scope.launch {
            dao.insertHistory(
                WatchHistoryEntity(
                    videoId = videoId,
                    title = title,
                    channelTitle = channelTitle,
                    thumbnailUrl = thumbnailUrl,
                    duration = safeDuration,
                    playbackPosition = positionToStore,
                    watchedTimestamp = System.currentTimeMillis()
                )
            )
            // Auto-delete the downloaded file ONLY when playback is stopping/exiting
            // AND watch progress reached >= 90% or completed. Never delete while actively watching!
            if (shouldAutoDeleteDownload(isPlaybackEnding, isCompleted, safeDuration, safePosition)) {
                downloadedVideoDao?.setWatched(videoId, true)
                if (shouldAutoDelete()) {
                    downloadedVideoDao?.getDownloadedVideo(videoId)?.let { entity ->
                        deleteLocalMediaFile(entity.localVideoPath, context)
                        entity.localThumbnailPath?.let { deleteLocalMediaFile(it, context) }
                        downloadedVideoDao.deleteById(videoId)
                    }
                }
            }
        }
    }

    internal companion object {
        const val COMPLETION_SLACK_MS = 5_000L
        const val AUTO_DELETE_THRESHOLD = 0.90f

        internal fun shouldAutoDeleteDownload(
            isPlaybackEnding: Boolean,
            isCompleted: Boolean,
            durationMs: Long,
            positionMs: Long
        ): Boolean {
            if (!isPlaybackEnding) return false
            if (isCompleted) return true
            if (durationMs <= 0L || positionMs <= 0L) return false
            val reachedThreshold = positionMs.toFloat() / durationMs.toFloat() >= AUTO_DELETE_THRESHOLD
            val withinCompletionSlack = positionMs >= durationMs - COMPLETION_SLACK_MS
            return reachedThreshold || withinCompletionSlack
        }

        internal fun deleteLocalMediaFile(rawPath: String, context: Context? = null) {
            if (rawPath.isBlank()) return
            runCatching {
                when {
                    rawPath.startsWith("content://") -> {
                        if (context != null) {
                            val uri = Uri.parse(rawPath)
                            runCatching { context.contentResolver.delete(uri, null, null) }
                            runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() }
                        }
                    }
                    rawPath.startsWith("file://") -> {
                        val path = runCatching { URI(rawPath).path }.getOrNull()
                            ?: rawPath.removePrefix("file://")
                        if (path.isNotBlank()) File(path).delete()
                    }
                    rawPath.startsWith("/") -> {
                        File(rawPath).delete()
                    }
                }
            }
        }
    }
}

