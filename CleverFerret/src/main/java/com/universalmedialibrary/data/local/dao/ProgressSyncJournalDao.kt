package com.universalmedialibrary.data.local.dao

import androidx.room.*
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for progress synchronization journal entries.
 */
@Dao
interface ProgressSyncJournalDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ProgressSyncJournal): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<ProgressSyncJournal>)

    @Query("SELECT * FROM progress_sync_journal WHERE id = :id")
    suspend fun getEntryById(id: Long): ProgressSyncJournal?

    @Query("SELECT * FROM progress_sync_journal WHERE isProcessed = 0 ORDER BY sequenceNumber ASC, createdAt ASC")
    suspend fun getPendingEvents(): List<ProgressSyncJournal>

    @Query("SELECT * FROM progress_sync_journal WHERE isProcessed = 0 ORDER BY sequenceNumber ASC, createdAt ASC")
    fun observePendingEvents(): Flow<List<ProgressSyncJournal>>

    @Query("SELECT * FROM progress_sync_journal WHERE itemId = :itemId AND isProcessed = 0 ORDER BY sequenceNumber ASC, createdAt ASC")
    suspend fun getPendingEventsForItem(itemId: String): List<ProgressSyncJournal>

    @Query("SELECT * FROM progress_sync_journal WHERE itemId = :itemId ORDER BY sequenceNumber ASC, createdAt ASC")
    suspend fun getAllEventsForItem(itemId: String): List<ProgressSyncJournal>

    @Query("SELECT * FROM progress_sync_journal WHERE id > :lastProcessedId ORDER BY id ASC")
    suspend fun getEventsAfterId(lastProcessedId: Long): List<ProgressSyncJournal>

    @Query("SELECT * FROM progress_sync_journal WHERE itemId = :itemId AND id > :lastProcessedId ORDER BY sequenceNumber ASC, id ASC")
    suspend fun getEventsForItemAfterId(itemId: String, lastProcessedId: Long): List<ProgressSyncJournal>

    @Query("SELECT MAX(sequenceNumber) FROM progress_sync_journal WHERE itemId = :itemId")
    suspend fun getLatestSequenceNumber(itemId: String): Long?

    @Query("UPDATE progress_sync_journal SET isProcessed = 1, processedAt = :processedAt WHERE id = :id")
    suspend fun markProcessed(id: Long, processedAt: Long = System.currentTimeMillis())

    @Query("UPDATE progress_sync_journal SET isProcessed = 1, processedAt = :processedAt WHERE id IN (:ids)")
    suspend fun markProcessed(ids: List<Long>, processedAt: Long = System.currentTimeMillis())

    @Query(
        """
        DELETE FROM progress_sync_journal
        WHERE isProcessed = 1
          AND (processedAt < :threshold OR (processedAt IS NULL AND createdAt < :threshold))
        """
    )
    suspend fun deleteProcessedOlderThan(threshold: Long): Int

    /**
     * Returns the lowest journal cursor across all currently active remote servers
     * (Plex, Jellyfin, Emby). Any active server that has not synced yet contributes 0.
     * Returns null if no active remote servers exist.
     */
    @Query(
        """
        SELECT MIN(cursor_id) FROM (
            SELECT COALESCE(c.lastProcessedJournalId, 0) AS cursor_id
            FROM plex_servers s
            LEFT JOIN remote_sync_cursors c ON c.serverType = 'PLEX' AND c.serverId = s.serverId
            WHERE s.isActive = 1
            UNION ALL
            SELECT COALESCE(c.lastProcessedJournalId, 0) AS cursor_id
            FROM jellyfin_servers s
            LEFT JOIN remote_sync_cursors c ON c.serverType = 'JELLYFIN' AND c.serverId = s.id
            WHERE s.isActive = 1
            UNION ALL
            SELECT COALESCE(c.lastProcessedJournalId, 0) AS cursor_id
            FROM emby_servers s
            LEFT JOIN remote_sync_cursors c ON c.serverType = 'EMBY' AND c.serverId = s.id
            WHERE s.isActive = 1
        )
        """
    )
    suspend fun getLowestActiveServerCursor(): Long?

    @Query("DELETE FROM progress_sync_journal WHERE id <= :maxJournalId AND createdAt < :threshold")
    suspend fun deleteEntriesUpToIdOlderThan(maxJournalId: Long, threshold: Long): Int

    @Query("DELETE FROM progress_sync_journal WHERE createdAt < :threshold")
    suspend fun deleteOlderThan(threshold: Long): Int

    /**
     * Automated pruning logic to purge journal entries that every active remote server cursor
     * has passed and that are older than the retention threshold (default 30 days).
     */
    suspend fun pruneSyncedEntries(retentionPeriodMs: Long = DEFAULT_RETENTION_PERIOD_MS): Int {
        val threshold = System.currentTimeMillis() - retentionPeriodMs
        val lowestActiveCursor = getLowestActiveServerCursor()
        return if (lowestActiveCursor == null) {
            deleteOlderThan(threshold)
        } else {
            deleteEntriesUpToIdOlderThan(lowestActiveCursor, threshold)
        }
    }

    @Query("SELECT COUNT(*) FROM progress_sync_journal WHERE isProcessed = 0")
    suspend fun getPendingCount(): Int

    @Query("DELETE FROM progress_sync_journal")
    suspend fun clearAll()

    companion object {
        const val DEFAULT_RETENTION_PERIOD_MS = 30L * 24 * 60 * 60 * 1000L
    }
}
