package io.tehred5pade.frontporch.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "podcast_subscriptions")
data class PodcastSubscriptionEntity(
    @PrimaryKey val podcastId: String,
    val title: String,
    val author: String,
    val artworkUrl: String,
    val feedUrl: String,
    val description: String,
    val mediaType: String,
    val subscribedAt: Long,
    val lastRefreshedAt: Long = 0L
)

@Entity(tableName = "podcast_episodes")
data class PodcastEpisodeEntity(
    @PrimaryKey val episodeId: String,
    val podcastId: String,
    val podcastTitle: String,
    val title: String,
    val description: String,
    val publishedAt: Long,
    val durationMs: Long,
    val mediaUrl: String,
    val mimeType: String,
    val artworkUrl: String,
    val localVideoPath: String? = null
)

@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcast_subscriptions ORDER BY subscribedAt DESC")
    fun observeSubscriptions(): Flow<List<PodcastSubscriptionEntity>>

    @Query("SELECT * FROM podcast_subscriptions ORDER BY subscribedAt DESC")
    suspend fun getSubscriptionsOnce(): List<PodcastSubscriptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(subscription: PodcastSubscriptionEntity)

    @Query("DELETE FROM podcast_subscriptions WHERE podcastId = :podcastId")
    suspend fun deleteSubscription(podcastId: String)

    @Query("UPDATE podcast_subscriptions SET lastRefreshedAt = :refreshedAt, mediaType = :mediaType WHERE podcastId = :podcastId")
    suspend fun markRefreshed(podcastId: String, refreshedAt: Long, mediaType: String)

    @Query("SELECT * FROM podcast_episodes ORDER BY publishedAt DESC")
    fun observeEpisodes(): Flow<List<PodcastEpisodeEntity>>

    @Query("SELECT * FROM podcast_episodes WHERE podcastId = :podcastId ORDER BY publishedAt DESC")
    suspend fun getEpisodesOnce(podcastId: String): List<PodcastEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEpisodes(episodes: List<PodcastEpisodeEntity>)

    @Query("DELETE FROM podcast_episodes WHERE podcastId = :podcastId")
    suspend fun deleteEpisodesForPodcast(podcastId: String)

    @Query("SELECT * FROM podcast_episodes WHERE episodeId = :episodeId LIMIT 1")
    suspend fun getEpisodeById(episodeId: String): PodcastEpisodeEntity?

    @Query("UPDATE podcast_episodes SET localVideoPath = :localPath WHERE episodeId = :episodeId")
    suspend fun updateEpisodeLocalPath(episodeId: String, localPath: String?)

    @Query("DELETE FROM podcast_episodes WHERE episodeId = :episodeId")
    suspend fun deleteEpisodeById(episodeId: String)
}
