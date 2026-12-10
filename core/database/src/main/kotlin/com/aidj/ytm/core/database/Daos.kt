package com.aidj.ytm.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ListeningEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: ListeningEventEntity): Long

    @Query("SELECT * FROM listening_events ORDER BY timestampEpochMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 50): List<ListeningEventEntity>

    @Query("SELECT * FROM listening_events ORDER BY timestampEpochMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<ListeningEventEntity>>

    @Query("SELECT videoId FROM listening_events ORDER BY timestampEpochMs DESC LIMIT :limit")
    suspend fun getRecentVideoIds(limit: Int = 50): List<String>

    @Query(
        "SELECT artist FROM listening_events WHERE engagementScore >= 0.5 " +
            "GROUP BY artist ORDER BY COUNT(*) DESC LIMIT :limit",
    )
    suspend fun getTopLikedArtists(limit: Int = 15): List<String>

    @Query(
        "SELECT artist FROM listening_events WHERE engagementScore <= -0.4 " +
            "AND timestampEpochMs >= :sinceEpochMs GROUP BY artist ORDER BY COUNT(*) DESC LIMIT :limit",
    )
    suspend fun getFrequentlySkippedArtists(sinceEpochMs: Long, limit: Int = 15): List<String>
}

@Dao
interface SavedStationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(station: SavedStationEntity)

    @Query("SELECT * FROM saved_stations ORDER BY lastPlayedEpochMs DESC")
    fun observeAll(): Flow<List<SavedStationEntity>>

    @Query("SELECT * FROM saved_stations ORDER BY lastPlayedEpochMs DESC")
    suspend fun getAll(): List<SavedStationEntity>

    @Query("DELETE FROM saved_stations WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SessionCooldownDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(cooldowns: List<SessionCooldownEntity>)

    @Query("SELECT * FROM session_cooldowns WHERE expiresAtEpochMs > :nowEpochMs")
    suspend fun getActive(nowEpochMs: Long): List<SessionCooldownEntity>

    @Query("DELETE FROM session_cooldowns WHERE expiresAtEpochMs <= :nowEpochMs")
    suspend fun pruneExpired(nowEpochMs: Long)

    @Query("DELETE FROM session_cooldowns")
    suspend fun clearAll()
}

@Dao
interface TasteSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: TasteSnapshotEntity)

    @Query("SELECT * FROM taste_snapshot WHERE id = 1")
    suspend fun get(): TasteSnapshotEntity?
}
