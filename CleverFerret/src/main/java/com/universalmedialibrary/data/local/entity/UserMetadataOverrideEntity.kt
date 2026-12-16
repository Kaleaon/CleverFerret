package com.universalmedialibrary.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverride

/**
 * Persistent manual user metadata override stored in Room so locked edits survive
 * subsequent metadata fetches and cataloging re-scans.
 */
@Entity(
    tableName = "user_metadata_overrides",
    indices = [
        Index(value = ["itemId", "field"], unique = true)
    ]
)
data class UserMetadataOverrideEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val itemId: String,
    val field: String,
    val valueJson: String,
    val policy: String,
    val updatedAtEpochMs: Long,
    val confidenceThreshold: Double = UserMetadataOverride.DEFAULT_CONFIDENCE_THRESHOLD
)
