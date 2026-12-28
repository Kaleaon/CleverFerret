package com.universalmedialibrary.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.universalmedialibrary.data.local.entity.MediaProgress
import kotlinx.coroutines.flow.Flow

/**
 * Unified Room DAO for reading and playback progress across all media formats.
 */
@Dao
interface MediaProgressDao {

    @Upsert
    suspend fun upsertProgress(progress: MediaProgress)

    @Upsert
    suspend fun upsertAll(progressList: List<MediaProgress>)

    @Query("SELECT * FROM media_progress WHERE mediaItemId = :mediaItemId AND mediaType = :mediaType LIMIT 1")
    fun getProgress(mediaItemId: String, mediaType: String): Flow<MediaProgress?>

    @Query("SELECT * FROM media_progress WHERE mediaItemId = :mediaItemId AND mediaType = :mediaType LIMIT 1")
    suspend fun getProgressSnapshot(mediaItemId: String, mediaType: String): MediaProgress?

    @Query("SELECT * FROM media_progress WHERE mediaItemId = :mediaItemId ORDER BY lastUpdated DESC LIMIT 1")
    fun getProgressByItemId(mediaItemId: String): Flow<MediaProgress?>

    @Query("SELECT * FROM media_progress WHERE mediaItemId = :mediaItemId ORDER BY lastUpdated DESC LIMIT 1")
    suspend fun getProgressByItemIdSnapshot(mediaItemId: String): MediaProgress?

    @Query("SELECT * FROM media_progress WHERE mediaItemId IN (:mediaItemIds) ORDER BY lastUpdated DESC")
    fun getProgressForItems(mediaItemIds: List<String>): Flow<List<MediaProgress>>
    @Query(
        "SELECT * FROM media_progress " +
            "WHERE isCompleted = 0 AND (percentage > 0 OR positionMs > 0 OR currentPage > 0) " +
            "ORDER BY lastUpdated DESC"
    )
    fun getInProgressItems(): Flow<List<MediaProgress>>

    @Query(
        "SELECT COUNT(*) FROM media_progress " +
            "WHERE isCompleted = 0 AND (percentage > 0 OR positionMs > 0 OR currentPage > 0)"
    )
    suspend fun getInProgressCount(): Int

    @Query(
        "SELECT * FROM media_progress " +
            "WHERE isCompleted = 0 AND (percentage > 0 OR positionMs > 0 OR currentPage > 0) " +
            "ORDER BY lastUpdated DESC LIMIT :limit"
    )
    fun getRecentInProgressItems(limit: Int = DEFAULT_RECENT_LIMIT): Flow<List<MediaProgress>>

    @Query("SELECT * FROM media_progress WHERE isCompleted = 1 ORDER BY lastUpdated DESC")
    fun getCompletedItems(): Flow<List<MediaProgress>>

    @Query("SELECT * FROM media_progress WHERE mediaType = :mediaType ORDER BY lastUpdated DESC")
    fun getProgressByType(mediaType: String): Flow<List<MediaProgress>>

    @Query("SELECT * FROM media_progress ORDER BY lastUpdated DESC")
    fun getAllProgress(): Flow<List<MediaProgress>>

    @Query("SELECT * FROM media_progress ORDER BY lastUpdated DESC")
    suspend fun getAllProgressSnapshot(): List<MediaProgress>

    @Query(
        "UPDATE media_progress " +
            "SET isCompleted = :isCompleted, " +
            "percentage = CASE WHEN :isCompleted = 1 THEN 1.0 ELSE percentage END, " +
            "lastUpdated = :lastUpdated " +
            "WHERE mediaItemId = :mediaItemId AND mediaType = :mediaType"
    )
    suspend fun markCompleted(
        mediaItemId: String,
        mediaType: String,
        isCompleted: Boolean,
        lastUpdated: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM media_progress WHERE mediaItemId = :mediaItemId AND mediaType = :mediaType")
    suspend fun deleteProgress(mediaItemId: String, mediaType: String)

    @Query("DELETE FROM media_progress WHERE mediaItemId = :mediaItemId")
    suspend fun deleteProgressByItemId(mediaItemId: String)

    companion object {
        const val DEFAULT_RECENT_LIMIT = 10
    }
}
