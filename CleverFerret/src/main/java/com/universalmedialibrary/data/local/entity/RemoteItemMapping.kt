package com.universalmedialibrary.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Links a local Room `MediaItem.itemId` to its remote server identity `(serverType, serverId, remoteItemId)`.
 *
 * Kept separate from general metadata tables so external metadata scraping or refreshes
 * cannot break remote playback progress synchronization.
 */
@Entity(
    tableName = "remote_item_mappings",
    indices = [
        Index(value = ["localMediaItemId", "serverType", "serverId"], unique = true),
        Index(value = ["serverType", "serverId", "remoteItemId"], unique = true),
        Index(value = ["serverType", "serverId"])
    ]
)
data class RemoteItemMapping(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val localMediaItemId: Long,
    val serverType: String,
    val serverId: Long,
    val remoteItemId: String,
    val updatedAt: Long = System.currentTimeMillis()
)
