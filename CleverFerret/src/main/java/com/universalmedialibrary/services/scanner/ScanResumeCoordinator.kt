package com.universalmedialibrary.services.scanner

import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.data.local.entity.ScanWorkItem
import com.universalmedialibrary.data.local.entity.ScanWorkItemState
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reconciled recovery plan returned by [ScanResumeCoordinator] on service startup.
 */
data class ScanResumePlan(
    val session: ScanSession,
    val pendingWorkItems: List<ScanWorkItem>,
    val latestCheckpoint: ScanCursorCheckpoint?,
    val orphanedRequeuedCount: Int,
    val retryableRequeuedCount: Int
)

/**
 * Coordinates startup recovery for interrupted scan sessions:
 * 1. Inspects non-terminal [ScanSession] rows.
 * 2. Verifies config/model schema compatibility.
 * 3. Marks expired leases as ORPHANED and requeues them to PENDING.
 * 4. Requeues eligible RETRYABLE_FAILED items whose backoff has elapsed.
 * 5. Rehydrates the pending work queue from durable checkpoints.
 */
@Singleton
class ScanResumeCoordinator @Inject constructor(
    private val scanCheckpointDao: ScanCheckpointDao
) {

    suspend fun inspectAndReconcileOnStartup(
        nowEpochMs: Long = System.currentTimeMillis()
    ): ScanResumePlan? {
        val session = scanCheckpointDao.getMostRecentNonTerminalSession() ?: return null
        return reconcileSession(session, nowEpochMs)
    }

    suspend fun reconcileSessionByRoot(
        scanRoot: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ScanResumePlan? {
        val session = scanCheckpointDao.getActiveSessionForRoot(scanRoot) ?: return null
        return reconcileSession(session, nowEpochMs)
    }

    suspend fun reconcileSession(
        session: ScanSession,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ScanResumePlan? {
        if (!isSchemaCompatible(session)) {
            terminateIncompatibleSession(session.sessionId, nowEpochMs)
            return null
        }

        val orphanedRequeued = scanCheckpointDao.reconcileExpiredLeases(
            sessionId = session.sessionId,
            nowEpochMs = nowEpochMs
        )
        val retryableRequeued = scanCheckpointDao.requeueEligibleRetryableWorkItems(
            sessionId = session.sessionId,
            nowEpochMs = nowEpochMs
        )

        val pendingItems = scanCheckpointDao.getWorkItemsByStatus(
            sessionId = session.sessionId,
            status = ScanWorkItemState.PENDING.name
        )

        if (pendingItems.isEmpty()) {
            completeSessionIfDrained(session.sessionId, nowEpochMs)
            return null
        }

        scanCheckpointDao.updateSessionStatus(
            sessionId = session.sessionId,
            status = ScanSessionStatus.RESUMING.name,
            updatedAt = nowEpochMs,
            completedAt = null
        )

        val latestCheckpoint = scanCheckpointDao.getCheckpoint(
            sessionId = session.sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_FILE_PATH
        )

        return ScanResumePlan(
            session = session.copy(
                status = ScanSessionStatus.RESUMING.name,
                updatedAt = nowEpochMs
            ),
            pendingWorkItems = pendingItems,
            latestCheckpoint = latestCheckpoint,
            orphanedRequeuedCount = orphanedRequeued,
            retryableRequeuedCount = retryableRequeued
        )
    }

    suspend fun cancelActiveSessions(nowEpochMs: Long = System.currentTimeMillis()): Int {
        val sessions = scanCheckpointDao.getNonTerminalSessions()
        sessions.forEach { session ->
            scanCheckpointDao.cancelNonTerminalWorkItems(
                sessionId = session.sessionId,
                updatedAt = nowEpochMs
            )
            scanCheckpointDao.updateSessionStatus(
                sessionId = session.sessionId,
                status = ScanSessionStatus.CANCELLED.name,
                updatedAt = nowEpochMs,
                completedAt = nowEpochMs
            )
        }
        return sessions.size
    }

    private fun isSchemaCompatible(session: ScanSession): Boolean {
        return session.configVersion == ScanSession.CURRENT_CONFIG_VERSION &&
            session.targetModelVersion == ScanSession.CURRENT_TARGET_MODEL_VERSION
    }

    private suspend fun terminateIncompatibleSession(sessionId: String, nowEpochMs: Long) {
        scanCheckpointDao.cancelNonTerminalWorkItems(sessionId = sessionId, updatedAt = nowEpochMs)
        scanCheckpointDao.updateSessionStatus(
            sessionId = sessionId,
            status = ScanSessionStatus.FAILED.name,
            updatedAt = nowEpochMs,
            completedAt = nowEpochMs
        )
    }

    private suspend fun completeSessionIfDrained(sessionId: String, nowEpochMs: Long) {
        val allItems = scanCheckpointDao.getWorkItemsForSession(sessionId)
        val allTerminal = allItems.all { it.stateEnum().isTerminal }
        if (allTerminal) {
            scanCheckpointDao.updateSessionStatus(
                sessionId = sessionId,
                status = ScanSessionStatus.COMPLETED.name,
                updatedAt = nowEpochMs,
                completedAt = nowEpochMs
            )
        }
    }
}
