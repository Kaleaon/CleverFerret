package com.universalmedialibrary.services.ingestion

import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed [IncrementalStateStore] that persists incremental sync tokens
 * in `scan_cursor_checkpoints` via [ScanCheckpointDao].
 */
@Singleton
class RoomIncrementalStateStore @Inject constructor(
    private val scanCheckpointDao: ScanCheckpointDao
) : IncrementalStateStore {

    override suspend fun getToken(sourceId: String): String? {
        return scanCheckpointDao.getCheckpoint(
            sessionId = sessionIdForSource(sourceId),
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_INCREMENTAL_TOKEN
        )?.cursorValue
    }

    override suspend fun setToken(sourceId: String, token: String) {
        val now = System.currentTimeMillis()
        val sessionId = sessionIdForSource(sourceId)
        val existing = scanCheckpointDao.getCheckpoint(
            sessionId = sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_INCREMENTAL_TOKEN
        )
        val checkpoint = ScanCursorCheckpoint(
            id = existing?.id ?: 0L,
            sessionId = sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_INCREMENTAL_TOKEN,
            cursorValue = token,
            highWatermark = (existing?.highWatermark ?: 0L) + 1L,
            updatedAt = now,
            version = (existing?.version ?: 0) + 1
        )
        scanCheckpointDao.upsertCheckpoint(checkpoint)
    }

    companion object {
        private const val INCREMENTAL_SESSION_PREFIX = "incremental:"

        fun sessionIdForSource(sourceId: String): String = "$INCREMENTAL_SESSION_PREFIX$sourceId"
    }
}
