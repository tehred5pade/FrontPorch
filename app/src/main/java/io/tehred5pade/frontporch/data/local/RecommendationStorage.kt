package io.tehred5pade.frontporch.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "short_feedback")
data class ShortFeedbackEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val tags: String,
    val feedbackType: String, // "LIKE" or "DISLIKE"
    val timestamp: Long
)

@Entity(tableName = "channel_affinities")
data class ChannelAffinityEntity(
    @PrimaryKey val channelId: String,
    val channelName: String,
    val score: Float,
    val lastUpdated: Long
)

@Entity(tableName = "tag_affinities")
data class TagAffinityEntity(
    @PrimaryKey val tag: String,
    val score: Float,
    val lastUpdated: Long
)

@Entity(tableName = "seen_shorts")
data class SeenShortEntity(
    @PrimaryKey val videoId: String,
    val timestamp: Long,
    val completionPercent: Double = 0.0,
    val implicitApplied: Boolean = false
)

@Entity(tableName = "affinity_scores")
data class AffinityScoreEntity(
    @PrimaryKey val affinityKey: String,
    val type: String,
    val label: String,
    val score: Double,
    val dislikeCount: Int,
    val muted: Boolean,
    val lastUpdated: Long
)

@Entity(tableName = "shorts_channel_weights")
data class ChannelWeightEntity(
    @PrimaryKey val channelId: String,
    val channelName: String,
    val weight: Double = 1.0,
    val fullWatchCount: Int = 0,
    val lastUpdated: Long = System.currentTimeMillis()
)

@Entity(tableName = "shorts_seed_topic_weights")
data class SeedTopicWeightEntity(
    @PrimaryKey val topic: String,
    val weight: Double = 1.0,
    val fullWatchCount: Int = 0,
    val quickSwipeCount: Int = 0,
    val lastUpdated: Long = System.currentTimeMillis()
)

@Entity(tableName = "blocked_short_channels")
data class BlockedShortChannelEntity(
    @PrimaryKey val channelId: String,
    val channelName: String,
    val blockedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "seed_topic_expansions")
data class SeedTopicExpansionEntity(
    @PrimaryKey val seedTopic: String,
    val expandedPhrasesJson: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface RecommendationDao {
    @Query("SELECT * FROM short_feedback WHERE videoId = :videoId LIMIT 1")
    suspend fun getFeedback(videoId: String): ShortFeedbackEntity?

    @Query("SELECT * FROM short_feedback")
    suspend fun getAllFeedback(): List<ShortFeedbackEntity>

    @Query("SELECT * FROM short_feedback ORDER BY timestamp DESC")
    fun observeAllFeedback(): Flow<List<ShortFeedbackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeedback(feedback: ShortFeedbackEntity)

    @Query("UPDATE short_feedback SET channelId = :channelId, channelName = :channelName WHERE videoId = :videoId")
    suspend fun updateFeedbackChannel(videoId: String, channelId: String, channelName: String)

    @Query("DELETE FROM short_feedback WHERE videoId = :videoId")
    suspend fun deleteFeedback(videoId: String)

    @Query("DELETE FROM short_feedback")
    suspend fun clearAllFeedback()

    @Query("DELETE FROM channel_affinities")
    suspend fun clearAllChannelAffinities()

    @Query("SELECT * FROM channel_affinities")
    suspend fun getAllChannelAffinities(): List<ChannelAffinityEntity>

    @Query("SELECT * FROM channel_affinities WHERE channelId = :channelId LIMIT 1")
    suspend fun getChannelAffinity(channelId: String): ChannelAffinityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannelAffinity(affinity: ChannelAffinityEntity)

    @Query("DELETE FROM tag_affinities")
    suspend fun clearAllTagAffinities()

    @Query("SELECT * FROM tag_affinities")
    suspend fun getAllTagAffinities(): List<TagAffinityEntity>

    @Query("SELECT * FROM tag_affinities WHERE tag = :tag LIMIT 1")
    suspend fun getTagAffinity(tag: String): TagAffinityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTagAffinity(affinity: TagAffinityEntity)

    @Query("DELETE FROM affinity_scores")
    suspend fun clearAllAffinities()

    @Query("SELECT * FROM affinity_scores")
    suspend fun getAllAffinities(): List<AffinityScoreEntity>

    @Query("SELECT * FROM affinity_scores WHERE affinityKey = :key LIMIT 1")
    suspend fun getAffinity(key: String): AffinityScoreEntity?

    @Query("SELECT * FROM affinity_scores WHERE type = :type")
    suspend fun getAffinitiesByType(type: String): List<AffinityScoreEntity>

    @Query("SELECT affinityKey FROM affinity_scores WHERE type = 'CHANNEL' AND muted = 1")
    suspend fun getMutedChannelKeys(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAffinity(affinity: AffinityScoreEntity)

    @Query("SELECT videoId FROM seen_shorts")
    suspend fun getAllSeenIds(): List<String>

    @Query("SELECT * FROM seen_shorts")
    suspend fun getAllSeen(): List<SeenShortEntity>

    @Query("SELECT * FROM seen_shorts WHERE videoId = :videoId LIMIT 1")
    suspend fun getSeen(videoId: String): SeenShortEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSeen(seen: SeenShortEntity)

    @Query("DELETE FROM seen_shorts WHERE timestamp < :cutoffTimestamp")
    suspend fun pruneSeenOlderThan(cutoffTimestamp: Long)

    @Query("SELECT * FROM shorts_channel_weights")
    suspend fun getAllChannelWeights(): List<ChannelWeightEntity>

    @Query("SELECT * FROM shorts_channel_weights WHERE channelId = :channelId LIMIT 1")
    suspend fun getChannelWeight(channelId: String): ChannelWeightEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannelWeight(entity: ChannelWeightEntity)

    @Query("DELETE FROM shorts_channel_weights")
    suspend fun clearAllChannelWeights()

    @Query("SELECT * FROM shorts_seed_topic_weights")
    suspend fun getAllSeedTopicWeights(): List<SeedTopicWeightEntity>

    @Query("SELECT * FROM shorts_seed_topic_weights WHERE topic = :topic LIMIT 1")
    suspend fun getSeedTopicWeight(topic: String): SeedTopicWeightEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeedTopicWeight(entity: SeedTopicWeightEntity)

    @Query("DELETE FROM shorts_seed_topic_weights")
    suspend fun clearAllSeedTopicWeights()

    @Query("SELECT * FROM blocked_short_channels ORDER BY blockedAt DESC")
    fun observeBlockedChannels(): Flow<List<BlockedShortChannelEntity>>

    @Query("SELECT * FROM blocked_short_channels ORDER BY blockedAt DESC")
    suspend fun getBlockedChannels(): List<BlockedShortChannelEntity>

    @Query("SELECT channelId FROM blocked_short_channels")
    suspend fun getBlockedChannelIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlockedChannel(entity: BlockedShortChannelEntity)

    @Query("DELETE FROM blocked_short_channels WHERE channelId = :channelId")
    suspend fun deleteBlockedChannel(channelId: String)

    @Query("DELETE FROM blocked_short_channels")
    suspend fun clearBlockedChannels()

    @Query("SELECT * FROM seed_topic_expansions WHERE seedTopic = :topic LIMIT 1")
    suspend fun getSeedExpansion(topic: String): SeedTopicExpansionEntity?

    @Query("SELECT * FROM seed_topic_expansions")
    suspend fun getAllSeedExpansions(): List<SeedTopicExpansionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeedExpansion(entity: SeedTopicExpansionEntity)

    @Query("DELETE FROM seed_topic_expansions WHERE seedTopic = :topic")
    suspend fun deleteSeedExpansion(topic: String)

    @Query("DELETE FROM seed_topic_expansions")
    suspend fun clearSeedExpansions()
}
