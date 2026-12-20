package io.tehred5pade.frontporch.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "downloaded_videos")
data class DownloadedVideoEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channelName: String,
    val localVideoPath: String,
    val localThumbnailPath: String?,
    val fileSizeBytes: Long,
    val downloadedAtMs: Long = System.currentTimeMillis(),
    val durationSeconds: Int = 0,
    val isShort: Boolean = false,
    val isWatched: Boolean = false
)

@Dao
interface DownloadedVideoDao {
    @Query("SELECT * FROM downloaded_videos ORDER BY downloadedAtMs DESC")
    fun observeAll(): Flow<List<DownloadedVideoEntity>>

    @Query("SELECT * FROM downloaded_videos ORDER BY downloadedAtMs DESC")
    suspend fun getAllDownloadedVideosOnce(): List<DownloadedVideoEntity>

    @Query("SELECT videoId FROM downloaded_videos")
    suspend fun getAllDownloadedVideoIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadedVideoEntity)

    @Delete
    suspend fun delete(item: DownloadedVideoEntity)

    @Query("DELETE FROM downloaded_videos WHERE videoId = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("SELECT * FROM downloaded_videos WHERE videoId = :videoId")
    suspend fun getDownloadedVideo(videoId: String): DownloadedVideoEntity?

    @Query("UPDATE downloaded_videos SET isWatched = :watched WHERE videoId = :videoId")
    suspend fun setWatched(videoId: String, watched: Boolean = true)
}
