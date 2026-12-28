package com.universalmedialibrary.services.sync

import com.universalmedialibrary.data.local.entity.ProgressSyncJournal

/**
 * Shared constants and watermark calculation helpers for per-server progress journal sync cursors.
 */
object SyncCursorSupport {
    const val SERVER_TYPE_PLEX = "PLEX"
    const val SERVER_TYPE_JELLYFIN = "JELLYFIN"
    const val SERVER_TYPE_EMBY = "EMBY"

    /**
     * Computes the highest contiguous journal ID that a server cursor can safely advance to.
     *
     * Every journal entry with `id <= result` was either successfully synced to this server or
     * belonged to another server. If any entry belonging to this server failed (or was blocked
     * behind an earlier failure for the same item), the cursor stops strictly before the lowest
     * failed journal ID so failed events are retried in order on the next sync run.
     */
    fun computeNextCursorWatermark(
        currentCursor: Long,
        eventsAfterCursor: List<ProgressSyncJournal>,
        failedEntryIds: Set<Long>
    ): Long {
        if (eventsAfterCursor.isEmpty()) return currentCursor
        if (failedEntryIds.isEmpty()) {
            return maxOf(currentCursor, eventsAfterCursor.maxOf { it.id })
        }
        val minFailedId = failedEntryIds.min()
        val highestSafeId = eventsAfterCursor
            .asSequence()
            .filter { it.id < minFailedId }
            .maxOfOrNull { it.id }
            ?: currentCursor
        return maxOf(currentCursor, highestSafeId)
    }
}
