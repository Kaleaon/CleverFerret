package com.universalmedialibrary.data.repository

import android.database.sqlite.SQLiteConstraintException
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ReadingProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReadingProgressRepository @Inject constructor(
    private val unifiedProgressRepository: UnifiedProgressRepository
) {
    fun getProgress(itemId: Long): Flow<ReadingProgress?> =
        unifiedProgressRepository.getProgressByItemId(itemId.toString())
            .map { it?.toReadingProgress() }

    fun getRecentlyRead(limit: Int = DEFAULT_RECENT_LIMIT): Flow<List<ReadingProgress>> =
        unifiedProgressRepository.getRecentInProgressItems(limit)
            .map { list -> list.mapNotNull { it.toReadingProgress() } }

    fun getCompleted(): Flow<List<ReadingProgress>> =
        unifiedProgressRepository.getCompletedItems()
            .map { list -> list.mapNotNull { it.toReadingProgress() } }

    @Suppress("LongParameterList")
    suspend fun updateProgress(
        itemId: Long,
        currentPage: Int,
        percentage: Float,
        currentPosition: Long = 0,
        currentChapter: Int = 1,
        locator: String? = null
    ) {
        try {
            val normalizedPct = UnifiedProgressRepository.normalizePercentage(percentage)
            val isCompleted = normalizedPct >= PERCENT_COMPLETE
            val timestamp = System.currentTimeMillis()
            val existing = unifiedProgressRepository.getProgressByItemIdSnapshot(itemId.toString())
            val mediaType = existing?.mediaType ?: UnifiedProgressRepository.DEFAULT_MEDIA_TYPE
            val updated = (existing ?: MediaProgress(
                mediaItemId = itemId.toString(),
                mediaType = mediaType
            )).copy(
                mediaType = mediaType,
                positionMs = currentPosition,
                currentPage = currentPage,
                currentChapter = currentChapter,
                percentage = normalizedPct,
                locator = locator ?: existing?.locator,
                isCompleted = isCompleted,
                lastUpdated = timestamp
            )
            unifiedProgressRepository.upsertProgress(
                progress = updated,
                actionType = if (isCompleted) {
                    UnifiedProgressRepository.ACTION_STOP
                } else {
                    UnifiedProgressRepository.ACTION_PROGRESS
                }
            )
        } catch (_: SQLiteConstraintException) {
            // Foreign key constraint failed - media item doesn't exist in database
            // This can happen when opening files directly without adding to library
            // Silently ignore to allow file viewing without persistence
        }
    }

    suspend fun markAsRead(itemId: Long) {
        try {
            val existing = unifiedProgressRepository.getProgressByItemIdSnapshot(itemId.toString())
            unifiedProgressRepository.markCompleted(
                mediaItemId = itemId.toString(),
                mediaType = existing?.mediaType ?: UnifiedProgressRepository.DEFAULT_MEDIA_TYPE,
                isCompleted = true
            )
        } catch (_: SQLiteConstraintException) {
            // Ignore foreign key constraint errors
        }
    }

    suspend fun markAsUnread(itemId: Long) {
        unifiedProgressRepository.deleteProgressByItemId(itemId.toString())
    }

    private fun MediaProgress.toReadingProgress(): ReadingProgress? {
        val numericId = mediaItemId.toLongOrNull() ?: return null
        val normalizedPct = normalizedPercentage()
        return ReadingProgress(
            itemId = numericId,
            currentPosition = positionMs,
            currentPage = currentPage.coerceAtLeast(1),
            currentChapter = currentChapter.coerceAtLeast(1),
            percentage = normalizedPct * PERCENT_SCALE,
            isCompleted = isCompleted,
            completedDate = if (isCompleted) lastUpdated else null,
            lastUpdate = lastUpdated,
            lastModified = lastUpdated,
            locator = locator,
            sequenceNumber = sequenceNumber,
            vectorClock = vectorClock
        )
    }

    private companion object {
        const val DEFAULT_RECENT_LIMIT = 10
        const val PERCENT_COMPLETE = 1f
        const val PERCENT_SCALE = 100f
    }
}
