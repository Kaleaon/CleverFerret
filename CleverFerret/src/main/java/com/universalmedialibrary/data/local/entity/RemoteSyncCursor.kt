package com.universalmedialibrary.data.local.entity

import androidx.room.Entity

/**
 * Tracks the highest `progress_sync_journal.id` watermark that a specific remote server
 * has processed (or skipped because entries belonged to other servers).
 *
 * Keyed by `(serverType, serverId)` so Plex, Jellyfin, and Emby servers consume the
 * shared append-only progress journal independently without cross-provider interference.
 */
@Entity(
    tableName = "remote_sync_cursors",
    primaryKeys = ["serverType", "serverId"]
)
data class RemoteSyncCursor(
    val serverType: String,
    val serverId: Long,
    val lastProcessedJournalId: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)
