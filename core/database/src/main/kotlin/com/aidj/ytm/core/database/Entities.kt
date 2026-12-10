package com.aidj.ytm.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "listening_events")
data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val listenedMs: Long,
    val engagementScore: Double,
    val seekBackCount: Int,
    val explicitLike: Boolean,
    val endReason: String,
    val vibeSummary: String,
    val timestampEpochMs: Long,
)

@Entity(tableName = "saved_stations")
data class SavedStationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val subtitle: String,
    val seedPrompt: String,
    val createdAtEpochMs: Long,
    val lastPlayedEpochMs: Long,
)

@Entity(tableName = "session_cooldowns")
data class SessionCooldownEntity(
    @PrimaryKey val key: String,
    val kind: String,
    val value: String,
    val expiresAtEpochMs: Long,
)

@Entity(tableName = "taste_snapshot")
data class TasteSnapshotEntity(
    @PrimaryKey val id: Int = 1,
    val jsonPayload: String,
    val updatedAtEpochMs: Long,
)
