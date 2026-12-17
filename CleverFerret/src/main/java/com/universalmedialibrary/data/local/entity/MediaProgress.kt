package com.universalmedialibrary.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import kotlinx.serialization.Serializable

/**
 * Centralized cross-media progress entity unifying playback and reading state
 * across books, comics, audiobooks, podcasts, videos, music, and web fiction.
 */
@Serializable
@Entity(
    tableName = "media_progress",
    primaryKeys = ["mediaItemId", "mediaType"],
    indices = [
        Index(value = ["lastUpdated"]),
        Index(value = ["isCompleted"]),
        Index(value = ["isCompleted", "lastUpdated"]),
        Index(value = ["mediaType"])
    ]
)
data class MediaProgress(
    val mediaItemId: String,
    val mediaType: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val currentChapter: Int = 0,
    val percentage: Float = 0f,
    val isCompleted: Boolean = false,
    val lastUpdated: Long = System.currentTimeMillis(),
    val locator: String? = null,
    val sequenceNumber: Long = 0L,
    val vectorClock: String = "{}"
) {
    /**
     * Returns the progress percentage clamped to [0f, 1f], falling back to
     * position/duration or page/totalPages ratio when [percentage] is unset.
     */
    fun normalizedPercentage(): Float {
        if (isCompleted) return 1f
        val computed = when {
            percentage > 0f -> percentage
            durationMs > 0L && positionMs > 0L -> positionMs.toFloat() / durationMs.toFloat()
            totalPages > 0 && currentPage > 0 -> currentPage.toFloat() / totalPages.toFloat()
            else -> 0f
        }
        return computed.coerceIn(0f, 1f)
    }
}
