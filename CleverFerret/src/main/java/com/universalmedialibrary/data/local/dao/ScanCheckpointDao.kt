package com.universalmedialibrary.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import com.universalmedialibrary.data.local.entity.ScanMutationJournal
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.data.local.entity.ScanWorkItem
import com.universalmedialibrary.data.local.entity.ScanWorkItemState

/**
 * Atomic checkpoint commit payload combining cursor, work item progress, and mutation receipts.
 */
data class ScanCheckpointCommitBundle(
    val sessionId: String,
    val workItemId: String,
    val checkpoint: ScanCursorCheckpoint,
    val workItemProcessedCount: Int,
    val sessionProcessedItems: Int,
    val lastEntryKey: String?,
    val leaseExpiresAt: Long,
    val updatedAt: Long,
    val journalEntries: List<ScanMutationJournal> = emptyList()
)

/**
 * Data Access Object for persistent scan sessions, work items, cursor checkpoints,
 * and idempotent mutation journals.
 */
@Dao
interface ScanCheckpointDao {

    // --- ScanSession operations ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ScanSession)

    @Query("SELECT * FROM scan_sessions WHERE sessionId = :sessionId")
    suspend fun getSessionById(sessionId: String): ScanSession?

    @Query(
        """
        SELECT * FROM scan_sessions
        WHERE status IN (:nonTerminalStatuses)
        ORDER BY updatedAt DESC
        LIMIT 1
        """
    )
    suspend fun getMostRecentNonTerminalSession(
        nonTerminalStatuses: List<String> = ScanSessionStatus.NON_TERMINAL_STATUSES
    ): ScanSession?

    @Query(
        """
        SELECT * FROM scan_sessions
        WHERE status IN (:nonTerminalStatuses)
        ORDER BY updatedAt DESC
        """
    )
    suspend fun getNonTerminalSessions(
        nonTerminalStatuses: List<String> = ScanSessionStatus.NON_TERMINAL_STATUSES
    ): List<ScanSession>

    @Query(
        """
        SELECT * FROM scan_sessions
        WHERE scanRoot = :scanRoot AND status IN (:nonTerminalStatuses)
        ORDER BY updatedAt DESC
        LIMIT 1
        """
    )
    suspend fun getActiveSessionForRoot(
        scanRoot: String,
        nonTerminalStatuses: List<String> = ScanSessionStatus.NON_TERMINAL_STATUSES
    ): ScanSession?

    @Query(
        """
        SELECT * FROM scan_sessions
        WHERE scanType = :scanType
        ORDER BY updatedAt DESC
        LIMIT 1
        """
    )
    suspend fun getLatestSessionByType(scanType: String): ScanSession?

    @Query(
        """
        UPDATE scan_sessions
        SET status = :status, updatedAt = :updatedAt, completedAt = :completedAt
        WHERE sessionId = :sessionId
        """
    )
    suspend fun updateSessionStatus(
        sessionId: String,
        status: String,
        updatedAt: Long,
        completedAt: Long? = null
    )

    @Query(
        """
        UPDATE scan_sessions
        SET processedItems = :processedItems, updatedAt = :updatedAt
        WHERE sessionId = :sessionId
        """
    )
    suspend fun updateSessionProgress(
        sessionId: String,
        processedItems: Int,
        updatedAt: Long
    )

    // --- ScanWorkItem operations ---

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWorkItems(items: List<ScanWorkItem>)

    @Update
    suspend fun updateWorkItem(item: ScanWorkItem)

    @Query("SELECT * FROM scan_work_items WHERE workItemId = :workItemId")
    suspend fun getWorkItemById(workItemId: String): ScanWorkItem?

    @Query("SELECT * FROM scan_work_items WHERE sessionId = :sessionId ORDER BY partitionKey ASC")
    suspend fun getWorkItemsForSession(sessionId: String): List<ScanWorkItem>

    @Query(
        """
        SELECT * FROM scan_work_items
        WHERE sessionId = :sessionId AND status = :status
        ORDER BY partitionKey ASC
        """
    )
    suspend fun getWorkItemsByStatus(sessionId: String, status: String): List<ScanWorkItem>

    /**
     * Atomic compare-and-set lease claim: PENDING -> CLAIMED.
     * Returns number of updated rows (1 if claimed, 0 if another worker claimed it).
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'CLAIMED',
            workerId = :workerId,
            leaseExpiresAt = :leaseExpiresAt,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status = 'PENDING'
        """
    )
    suspend fun claimWorkItem(
        workItemId: String,
        workerId: String,
        leaseExpiresAt: Long,
        updatedAt: Long
    ): Int

    /**
     * Transition CLAIMED -> RUNNING exclusively by the lease owner.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'RUNNING',
            leaseExpiresAt = :leaseExpiresAt,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status = 'CLAIMED' AND workerId = :workerId
        """
    )
    suspend fun markWorkItemRunning(
        workItemId: String,
        workerId: String,
        leaseExpiresAt: Long,
        updatedAt: Long
    ): Int

    /**
     * Transition RUNNING -> CHECKPOINTING.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'CHECKPOINTING', updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status = 'RUNNING'
        """
    )
    suspend fun markWorkItemCheckpointing(workItemId: String, updatedAt: Long): Int

    /**
     * Transition CHECKPOINTING -> RUNNING with updated progress and lease extension.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'RUNNING',
            processedCount = :processedCount,
            lastEntryKey = :lastEntryKey,
            leaseExpiresAt = :leaseExpiresAt,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status = 'CHECKPOINTING'
        """
    )
    suspend fun completeWorkItemCheckpoint(
        workItemId: String,
        processedCount: Int,
        lastEntryKey: String?,
        leaseExpiresAt: Long,
        updatedAt: Long
    ): Int

    /**
     * Transition RUNNING/CHECKPOINTING -> COMPLETED.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'COMPLETED',
            processedCount = :processedCount,
            lastEntryKey = :lastEntryKey,
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status IN ('RUNNING', 'CHECKPOINTING')
        """
    )
    suspend fun markWorkItemCompleted(
        workItemId: String,
        processedCount: Int,
        lastEntryKey: String?,
        updatedAt: Long
    ): Int

    /**
     * Transition RUNNING -> RETRYABLE_FAILED with backoff metadata.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'RETRYABLE_FAILED',
            retryCount = retryCount + 1,
            nextAttemptAt = :nextAttemptAt,
            lastError = :errorMessage,
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status IN ('RUNNING', 'CHECKPOINTING')
        """
    )
    suspend fun markWorkItemRetryableFailed(
        workItemId: String,
        nextAttemptAt: Long,
        errorMessage: String?,
        updatedAt: Long
    ): Int

    /**
     * Transition RUNNING/RETRYABLE_FAILED -> FATAL_FAILED.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'FATAL_FAILED',
            lastError = :errorMessage,
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :updatedAt
        WHERE workItemId = :workItemId AND status NOT IN ('COMPLETED', 'FATAL_FAILED', 'CANCELLED')
        """
    )
    suspend fun markWorkItemFatalFailed(
        workItemId: String,
        errorMessage: String?,
        updatedAt: Long
    ): Int

    /**
     * Step 1 of lease reconciliation: mark expired active-lease items as ORPHANED.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'ORPHANED', updatedAt = :nowEpochMs
        WHERE sessionId = :sessionId
          AND status IN (:activeLeaseStates)
          AND leaseExpiresAt IS NOT NULL
          AND leaseExpiresAt <= :nowEpochMs
        """
    )
    suspend fun markExpiredLeasesOrphaned(
        sessionId: String,
        nowEpochMs: Long,
        activeLeaseStates: List<String> = ScanWorkItemState.ACTIVE_LEASE_STATES
    ): Int

    /**
     * Step 2 of lease reconciliation: requeue ORPHANED items back to PENDING.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'PENDING',
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :nowEpochMs
        WHERE sessionId = :sessionId AND status = 'ORPHANED'
        """
    )
    suspend fun requeueOrphanedWorkItems(sessionId: String, nowEpochMs: Long): Int

    /**
     * Requeue eligible RETRYABLE_FAILED work items whose backoff window has elapsed.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'PENDING',
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :nowEpochMs
        WHERE sessionId = :sessionId
          AND status = 'RETRYABLE_FAILED'
          AND retryCount < maxRetries
          AND (nextAttemptAt IS NULL OR nextAttemptAt <= :nowEpochMs)
        """
    )
    suspend fun requeueEligibleRetryableWorkItems(sessionId: String, nowEpochMs: Long): Int

    /**
     * Cancel all non-terminal work items for a session.
     */
    @Query(
        """
        UPDATE scan_work_items
        SET status = 'CANCELLED',
            workerId = NULL,
            leaseExpiresAt = NULL,
            updatedAt = :updatedAt
        WHERE sessionId = :sessionId AND status NOT IN (:terminalStates)
        """
    )
    suspend fun cancelNonTerminalWorkItems(
        sessionId: String,
        updatedAt: Long,
        terminalStates: List<String> = ScanWorkItemState.TERMINAL_STATES
    ): Int

    // --- ScanCursorCheckpoint operations ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheckpoint(checkpoint: ScanCursorCheckpoint): Long

    @Query(
        """
        SELECT * FROM scan_cursor_checkpoints
        WHERE sessionId = :sessionId AND cursorType = :cursorType
        LIMIT 1
        """
    )
    suspend fun getCheckpoint(sessionId: String, cursorType: String): ScanCursorCheckpoint?

    @Query("SELECT * FROM scan_cursor_checkpoints WHERE sessionId = :sessionId ORDER BY updatedAt DESC")
    suspend fun getCheckpointsForSession(sessionId: String): List<ScanCursorCheckpoint>

    // --- ScanMutationJournal operations ---

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertJournalEntries(entries: List<ScanMutationJournal>): List<Long>

    @Query("SELECT * FROM scan_mutation_journals WHERE idempotencyKey = :idempotencyKey LIMIT 1")
    suspend fun getJournalByIdempotencyKey(idempotencyKey: String): ScanMutationJournal?

    @Query(
        """
        SELECT * FROM scan_mutation_journals
        WHERE sessionId = :sessionId AND mutationType = :mutationType
        ORDER BY sequenceNumber ASC
        """
    )
    suspend fun getJournalEntriesForSessionByType(
        sessionId: String,
        mutationType: String
    ): List<ScanMutationJournal>

    @Query("SELECT COUNT(*) FROM scan_mutation_journals WHERE sessionId = :sessionId")
    suspend fun getJournalCountForSession(sessionId: String): Int

    @Query("SELECT MAX(sequenceNumber) FROM scan_mutation_journals WHERE sessionId = :sessionId")
    suspend fun getLatestJournalSequence(sessionId: String): Long?

    // --- Atomic Transaction Bundles ---

    /**
     * Atomically commits cursor checkpoint, work item progress, mutation receipts,
     * and session progress in a single SQLite transaction.
     */
    @Transaction
    suspend fun commitCheckpointBundle(bundle: ScanCheckpointCommitBundle): Long {
        markWorkItemCheckpointing(bundle.workItemId, bundle.updatedAt)
        val checkpointId = upsertCheckpoint(bundle.checkpoint)
        if (bundle.journalEntries.isNotEmpty()) {
            insertJournalEntries(bundle.journalEntries)
        }
        completeWorkItemCheckpoint(
            workItemId = bundle.workItemId,
            processedCount = bundle.workItemProcessedCount,
            lastEntryKey = bundle.lastEntryKey,
            leaseExpiresAt = bundle.leaseExpiresAt,
            updatedAt = bundle.updatedAt
        )
        updateSessionProgress(
            sessionId = bundle.sessionId,
            processedItems = bundle.sessionProcessedItems,
            updatedAt = bundle.updatedAt
        )
        return checkpointId
    }

    /**
     * Atomically marks expired leases as ORPHANED and requeues them to PENDING.
     */
    @Transaction
    suspend fun reconcileExpiredLeases(sessionId: String, nowEpochMs: Long): Int {
        markExpiredLeasesOrphaned(sessionId = sessionId, nowEpochMs = nowEpochMs)
        return requeueOrphanedWorkItems(sessionId = sessionId, nowEpochMs = nowEpochMs)
    }
}
