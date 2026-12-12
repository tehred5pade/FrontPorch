package io.tehred5pade.frontporch.shorts

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

@Entity(tableName = "shorts_pool_channels")
data class PoolChannelEntity(
    @PrimaryKey val channelUrl: String,
    val channelName: String,
    /** 1 = Direct user subscription, 2 = Subscribed/featured by a Tier-1 channel, 3 = Liked video neighbor */
    val sourceTier: Int,
    /** Parent channel URL that led to discovering this channel (null for Tier 1) */
    val discoveredViaChannelUrl: String? = null,
    /** Dynamic selection weight; drops toward 0 as dislikes accumulate */
    val poolWeight: Double = 0.0,
    val dislikeCount: Int = 0,
    val lastFetchedMs: Long = 0L
)

@Entity(tableName = "shorts_seen")
data class SeenShortEntity(
    @PrimaryKey val videoId: String,
    val channelUrl: String,
    val seenAtMs: Long = System.currentTimeMillis()
)

@Dao
interface TwoHopShortsDao {

    @Query("SELECT * FROM shorts_pool_channels WHERE channelUrl = :url LIMIT 1")
    suspend fun getChannel(url: String): PoolChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannel(channel: PoolChannelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(channel: PoolChannelEntity)

    /** Only returns channels that still have positive pool weight */
    @Query("SELECT * FROM shorts_pool_channels WHERE poolWeight > 0.0 ORDER BY poolWeight DESC")
    suspend fun getActivePoolChannels(): List<PoolChannelEntity>

    @Query("SELECT channelUrl FROM shorts_pool_channels WHERE poolWeight <= 0.0")
    suspend fun getExcludedChannelUrls(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markSeen(seen: SeenShortEntity)

    @Query("SELECT videoId FROM shorts_seen")
    suspend fun getAllSeenIds(): List<String>

    @Query("DELETE FROM shorts_seen WHERE seenAtMs < :olderThanMs")
    suspend fun pruneSeenOlderThan(olderThanMs: Long)
}
