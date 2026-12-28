package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth for reading and playback progress across all media formats.
 *
 * Persists normalized (0.0..1.0) progress into `media_progress` and appends ordered
 * entries into `progress_sync_journal` so external media server adapters (Plex,
 * Jellyfin, Emby) remain synchronized.
 */
@Singleton
class UnifiedProgressRepository @Inject constructor(
    private val mediaProgressDao: MediaProgressDao,
    private val progressSyncJournalDao: ProgressSyncJournalDao
) {

    fun getProgress(mediaItemId: String, mediaType: String): Flow<MediaProgress?> =
        mediaProgressDao.getProgress(mediaItemId, mediaType)

    suspend fun getProgressSnapshot(mediaItemId: String, mediaType: String): MediaProgress? =
        mediaProgressDao.getProgressSnapshot(mediaItemId, mediaType)

    fun getProgressByItemId(mediaItemId: String): Flow<MediaProgress?> =
        mediaProgressDao.getProgressByItemId(mediaItemId)

    suspend fun getProgressByItemIdSnapshot(mediaItemId: String): MediaProgress? =
        mediaProgressDao.getProgressByItemIdSnapshot(mediaItemId)

    fun getInProgressItems(): Flow<List<MediaProgress>> =
        mediaProgressDao.getInProgressItems()

    fun getRecentInProgressItems(limit: Int = MediaProgressDao.DEFAULT_RECENT_LIMIT): Flow<List<MediaProgress>> =
        mediaProgressDao.getRecentInProgressItems(limit)

    fun getCompletedItems(): Flow<List<MediaProgress>> =
        mediaProgressDao.getCompletedItems()

    fun getProgressByType(mediaType: String): Flow<List<MediaProgress>> =
        mediaProgressDao.getProgressByType(mediaType)

    fun getAllProgress(): Flow<List<MediaProgress>> =
        mediaProgressDao.getAllProgress()

    suspend fun getAllProgressSnapshot(): List<MediaProgress> =
        mediaProgressDao.getAllProgressSnapshot()

    /**
     * Upserts normalized progress into `media_progress` and optionally appends a
     * `ProgressSyncJournal` entry for external media server synchronization.
     */
    suspend fun upsertProgress(
        progress: MediaProgress,
        actionType: String = ACTION_PROGRESS,
        recordJournal: Boolean = true
    ): MediaProgress {
        val existing = mediaProgressDao.getProgressSnapshot(progress.mediaItemId, progress.mediaType)
        val normalizedPct = normalizePercentage(progress.percentage, progress.isCompleted)
        val isCompleted = progress.isCompleted || normalizedPct >= PERCENT_COMPLETE
        val nextSequence = if (recordJournal) {
            val latestJournalSeq = progressSyncJournalDao.getLatestSequenceNumber(progress.mediaItemId) ?: 0L
            val baseSeq = maxOf(existing?.sequenceNumber ?: 0L, latestJournalSeq)
            maxOf(progress.sequenceNumber, baseSeq + 1L)
        } else {
            progress.sequenceNumber
        }

        val normalized = progress.copy(
            percentage = if (isCompleted) PERCENT_COMPLETE else normalizedPct,
            isCompleted = isCompleted,
            sequenceNumber = nextSequence,
            vectorClock = progress.vectorClock.ifBlank { existing?.vectorClock ?: EMPTY_VECTOR_CLOCK }
        )

        mediaProgressDao.upsertProgress(normalized)

        if (recordJournal) {
            progressSyncJournalDao.insert(
                ProgressSyncJournal(
                    itemId = normalized.mediaItemId,
                    position = normalized.positionMs,
                    actionType = actionType,
                    sequenceNumber = normalized.sequenceNumber,
                    vectorClock = normalized.vectorClock,
                    createdAt = normalized.lastUpdated
                )
            )
        }

        return normalized
    }

    /**
     * Marks an item completed or uncompleted in `media_progress` and records a
     * `ProgressSyncJournal` event for downstream server sync adapters.
     */
    suspend fun markCompleted(
        mediaItemId: String,
        mediaType: String,
        isCompleted: Boolean,
        lastUpdated: Long = System.currentTimeMillis()
    ): MediaProgress {
        val existing = mediaProgressDao.getProgressSnapshot(mediaItemId, mediaType)
            ?: mediaProgressDao.getProgressByItemIdSnapshot(mediaItemId)
        val effectiveType = existing?.mediaType ?: mediaType
        val updated = (existing ?: MediaProgress(
            mediaItemId = mediaItemId,
            mediaType = effectiveType
        )).copy(
            mediaType = effectiveType,
            percentage = if (isCompleted) PERCENT_COMPLETE else 0f,
            isCompleted = isCompleted,
            lastUpdated = lastUpdated
        )
        return upsertProgress(
            progress = updated,
            actionType = if (isCompleted) ACTION_STOP else ACTION_PROGRESS,
            recordJournal = true
        )
    }

    suspend fun deleteProgress(mediaItemId: String, mediaType: String) {
        mediaProgressDao.deleteProgress(mediaItemId, mediaType)
    }

    suspend fun deleteProgressByItemId(mediaItemId: String) {
        mediaProgressDao.deleteProgressByItemId(mediaItemId)
    }

    companion object {
        const val ACTION_PROGRESS = "PROGRESS"
        const val ACTION_PAUSE = "PAUSE"
        const val ACTION_PLAY = "PLAY"
        const val ACTION_STOP = "STOP"
        const val ACTION_SEEK = "SEEK"
        const val DEFAULT_MEDIA_TYPE = "BOOK"
        private const val PERCENT_COMPLETE = 1f
        private const val PERCENT_SCALE_MAX = 100f
        private const val EMPTY_VECTOR_CLOCK = "{}"

        fun normalizePercentage(rawPercentage: Float, isCompleted: Boolean = false): Float {
            if (isCompleted) return PERCENT_COMPLETE
            val scaled = if (rawPercentage > PERCENT_COMPLETE) {
                rawPercentage / PERCENT_SCALE_MAX
            } else {
                rawPercentage
            }
            return scaled.coerceIn(0f, PERCENT_COMPLETE)
        }
    }
}
