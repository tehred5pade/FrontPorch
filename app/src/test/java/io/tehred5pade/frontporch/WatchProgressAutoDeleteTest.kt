package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.local.DownloadedVideoDao
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.local.WatchHistoryDao
import io.tehred5pade.frontporch.data.local.WatchHistoryEntity
import io.tehred5pade.frontporch.data.local.WatchProgressEntry
import io.tehred5pade.frontporch.data.local.WatchProgressRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WatchProgressAutoDeleteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun completingVideoDeletesOnlyCompletedVideoAndLeavesNextUntouched() = runBlocking {
        val historyDao = FakeWatchHistoryDao()
        val downloadDao = FakeDownloadedVideoDao()

        val videoAFile = tempFolder.newFile("videoA.mp4")
        val thumbAFile = tempFolder.newFile("videoA.jpg")
        val videoBFile = tempFolder.newFile("videoB.mp4")
        val thumbBFile = tempFolder.newFile("videoB.jpg")

        downloadDao.upsert(downloadedEntity("vidA0000001", videoAFile, thumbAFile))
        downloadDao.upsert(downloadedEntity("vidB0000002", videoBFile, thumbBFile))

        val repo = WatchProgressRepository(
            dao = historyDao,
            downloadedVideoDao = downloadDao,
            shouldAutoDelete = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )

        // Simulate STATE_ENDED for video A.
        repo.save(
            videoId = "vidA0000001",
            title = "Video A",
            channelTitle = "Channel",
            durationMs = 120_000L,
            positionMs = 0L,
            isPlaybackEnding = true,
            isCompleted = true
        )

        assertNull(downloadDao.getDownloadedVideo("vidA0000001"))
        assertFalse(videoAFile.exists())
        assertFalse(thumbAFile.exists())

        // Next downloaded video must remain intact.
        assertNotNull(downloadDao.getDownloadedVideo("vidB0000002"))
        assertTrue(videoBFile.exists())
        assertTrue(thumbBFile.exists())
        assertNull(historyDao.getForVideo("vidB0000002"))
    }

    @Test
    fun exitingAtZeroPositionWithoutCompletionDoesNotDeleteVideo() = runBlocking {
        val historyDao = FakeWatchHistoryDao()
        val downloadDao = FakeDownloadedVideoDao()

        val videoFile = tempFolder.newFile("unwatched.mp4")
        downloadDao.upsert(downloadedEntity("vidUnwatch1", videoFile, null))

        val repo = WatchProgressRepository(
            dao = historyDao,
            downloadedVideoDao = downloadDao,
            shouldAutoDelete = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )

        repo.save(
            videoId = "vidUnwatch1",
            title = "Unwatched",
            channelTitle = "Channel",
            durationMs = 120_000L,
            positionMs = 0L,
            isPlaybackEnding = true,
            isCompleted = false
        )

        assertNotNull(downloadDao.getDownloadedVideo("vidUnwatch1"))
        assertTrue(videoFile.exists())
    }

    @Test
    fun activePlaybackPastNinetyPercentDoesNotAutoDeleteUntilEnding() = runBlocking {
        val historyDao = FakeWatchHistoryDao()
        val downloadDao = FakeDownloadedVideoDao()

        val videoFile = tempFolder.newFile("watching.mp4")
        downloadDao.upsert(downloadedEntity("vidWatch001", videoFile, null))

        val repo = WatchProgressRepository(
            dao = historyDao,
            downloadedVideoDao = downloadDao,
            shouldAutoDelete = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )

        repo.save(
            videoId = "vidWatch001",
            title = "Watching",
            channelTitle = "Channel",
            durationMs = 100_000L,
            positionMs = 95_000L,
            isPlaybackEnding = false
        )

        assertNotNull(downloadDao.getDownloadedVideo("vidWatch001"))
        assertTrue(videoFile.exists())

        // Once playback actually ends at >= 90%, auto-delete triggers.
        repo.save(
            videoId = "vidWatch001",
            title = "Watching",
            channelTitle = "Channel",
            durationMs = 100_000L,
            positionMs = 95_000L,
            isPlaybackEnding = true
        )

        assertNull(downloadDao.getDownloadedVideo("vidWatch001"))
        assertFalse(videoFile.exists())
    }

    @Test
    fun exitingBelowNinetyPercentPreservesDownloadAndSavesProgress() = runBlocking {
        val historyDao = FakeWatchHistoryDao()
        val downloadDao = FakeDownloadedVideoDao()

        val videoFile = tempFolder.newFile("partial.mp4")
        downloadDao.upsert(downloadedEntity("vidPartial1", videoFile, null))

        val repo = WatchProgressRepository(
            dao = historyDao,
            downloadedVideoDao = downloadDao,
            shouldAutoDelete = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )

        repo.save(
            videoId = "vidPartial1",
            title = "Partial",
            channelTitle = "Channel",
            durationMs = 100_000L,
            positionMs = 80_000L,
            isPlaybackEnding = true
        )

        assertNotNull(downloadDao.getDownloadedVideo("vidPartial1"))
        assertTrue(videoFile.exists())
        assertEquals(80_000L, historyDao.getForVideo("vidPartial1")?.playbackPosition)
    }

    @Test
    fun disablingAutoDeleteMarksWatchedWithoutRemovingFile() = runBlocking {
        val historyDao = FakeWatchHistoryDao()
        val downloadDao = FakeDownloadedVideoDao()

        val videoFile = tempFolder.newFile("keep.mp4")
        downloadDao.upsert(downloadedEntity("vidKeep0001", videoFile, null))

        val repo = WatchProgressRepository(
            dao = historyDao,
            downloadedVideoDao = downloadDao,
            shouldAutoDelete = { false },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )

        repo.save(
            videoId = "vidKeep0001",
            title = "Keep Me",
            channelTitle = "Channel",
            durationMs = 100_000L,
            positionMs = 0L,
            isPlaybackEnding = true,
            isCompleted = true
        )

        val remaining = downloadDao.getDownloadedVideo("vidKeep0001")
        assertNotNull(remaining)
        assertTrue(remaining!!.isWatched)
        assertTrue(videoFile.exists())
    }

    private fun downloadedEntity(
        videoId: String,
        videoFile: File,
        thumbFile: File?
    ) = DownloadedVideoEntity(
        videoId = videoId,
        title = "Title $videoId",
        channelName = "Channel",
        localVideoPath = videoFile.absolutePath,
        localThumbnailPath = thumbFile?.absolutePath,
        fileSizeBytes = 1024L,
        durationSeconds = 120
    )

    private class FakeWatchHistoryDao : WatchHistoryDao {
        private val items = MutableStateFlow<Map<String, WatchHistoryEntity>>(emptyMap())

        override fun getHistory(): Flow<List<WatchHistoryEntity>> =
            items.map { it.values.sortedByDescending { e -> e.watchedTimestamp } }

        override suspend fun getHistoryOnce(): List<WatchHistoryEntity> =
            items.value.values.sortedByDescending { it.watchedTimestamp }

        override suspend fun insertHistory(item: WatchHistoryEntity) {
            items.value = items.value + (item.videoId to item)
        }

        override suspend fun getAllWatchedIds(): List<String> = items.value.keys.toList()

        override suspend fun getForVideo(videoId: String): WatchHistoryEntity? = items.value[videoId]

        override fun observeProgress(): Flow<List<WatchProgressEntry>> =
            items.map { map ->
                map.values
                    .filter { it.playbackPosition > 0L && it.duration > 0L }
                    .map { WatchProgressEntry(it.videoId, it.playbackPosition, it.duration) }
            }
    }

    private class FakeDownloadedVideoDao : DownloadedVideoDao {
        private val items = MutableStateFlow<Map<String, DownloadedVideoEntity>>(emptyMap())

        override fun observeAll(): Flow<List<DownloadedVideoEntity>> =
            items.map { it.values.sortedByDescending { e -> e.downloadedAtMs } }

        override suspend fun getAllDownloadedVideosOnce(): List<DownloadedVideoEntity> =
            items.value.values.sortedByDescending { it.downloadedAtMs }

        override suspend fun getAllDownloadedVideoIds(): List<String> = items.value.keys.toList()

        override suspend fun upsert(item: DownloadedVideoEntity) {
            items.value = items.value + (item.videoId to item)
        }

        override suspend fun delete(item: DownloadedVideoEntity) {
            items.value = items.value - item.videoId
        }

        override suspend fun deleteById(videoId: String) {
            items.value = items.value - videoId
        }

        override suspend fun getDownloadedVideo(videoId: String): DownloadedVideoEntity? =
            items.value[videoId]

        override suspend fun setWatched(videoId: String, watched: Boolean) {
            val current = items.value[videoId] ?: return
            items.value = items.value + (videoId to current.copy(isWatched = watched))
        }
    }
}
