package com.universalmedialibrary.ui.modern.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import java.io.File

/**
 * High-level rendering strategy for the modern comic reader.
 */
enum class ComicViewerStrategy {
    PAGED,
    WEBTOON
}

/**
 * Tap zone intent resolved from pointer coordinates.
 */
enum class TapZoneAction {
    LEFT_OR_PREV,
    CENTER_TOGGLE,
    RIGHT_OR_NEXT
}

/**
 * Pure navigation and bitmap decoding helpers for comic viewers.
 */
object ComicViewerNavigation {
    private const val TAG = "ComicViewerNavigation"
    private const val TAP_ZONE_LEADING_RATIO = 0.33f
    private const val TAP_ZONE_CENTER_FALLBACK = 0.5f
    private const val TAP_ZONE_TRAILING_RATIO = 0.67f
    private const val DEFAULT_MAX_BITMAP_DIM = 2048

    /**
     * Map a ReadingMode to either the paged or webtoon viewer strategy.
     */
    fun resolveViewerStrategy(readingMode: ReadingMode): ComicViewerStrategy = when (readingMode) {
        ReadingMode.WEBTOON,
        ReadingMode.CONTINUOUS_VERTICAL -> ComicViewerStrategy.WEBTOON
        ReadingMode.PAGE_BY_PAGE,
        ReadingMode.CONTINUOUS_HORIZONTAL -> ComicViewerStrategy.PAGED
    }

    /**
     * Compute target page index for the leading (left or top) control.
     * In RTL manga mode, tapping left advances to the next page.
     */
    fun computeLeftActionPage(
        currentPage: Int,
        totalPages: Int,
        readingDirection: ReadingDirection
    ): Int {
        if (totalPages <= 0) return 0
        val lastIndex = totalPages - 1
        return when (readingDirection) {
            ReadingDirection.RIGHT_TO_LEFT -> (currentPage + 1).coerceAtMost(lastIndex)
            ReadingDirection.LEFT_TO_RIGHT,
            ReadingDirection.VERTICAL -> (currentPage - 1).coerceAtLeast(0)
        }
    }

    /**
     * Compute target page index for the trailing (right or bottom) control.
     * In RTL manga mode, tapping right returns to the previous page.
     */
    fun computeRightActionPage(
        currentPage: Int,
        totalPages: Int,
        readingDirection: ReadingDirection
    ): Int {
        if (totalPages <= 0) return 0
        val lastIndex = totalPages - 1
        return when (readingDirection) {
            ReadingDirection.RIGHT_TO_LEFT -> (currentPage - 1).coerceAtLeast(0)
            ReadingDirection.LEFT_TO_RIGHT,
            ReadingDirection.VERTICAL -> (currentPage + 1).coerceAtMost(lastIndex)
        }
    }

    /**
     * Check whether the leading (left or top) button can navigate further.
     */
    fun isLeftActionEnabled(
        currentPage: Int,
        totalPages: Int,
        readingDirection: ReadingDirection
    ): Boolean {
        if (totalPages <= 1) return false
        return when (readingDirection) {
            ReadingDirection.RIGHT_TO_LEFT -> currentPage < totalPages - 1
            ReadingDirection.LEFT_TO_RIGHT,
            ReadingDirection.VERTICAL -> currentPage > 0
        }
    }

    /**
     * Check whether the trailing (right or bottom) button can navigate further.
     */
    fun isRightActionEnabled(
        currentPage: Int,
        totalPages: Int,
        readingDirection: ReadingDirection
    ): Boolean {
        if (totalPages <= 1) return false
        return when (readingDirection) {
            ReadingDirection.RIGHT_TO_LEFT -> currentPage > 0
            ReadingDirection.LEFT_TO_RIGHT,
            ReadingDirection.VERTICAL -> currentPage < totalPages - 1
        }
    }

    /**
     * Resolve a tap position to leading, center, or trailing action.
     */
    fun resolveTapZone(
        tapX: Float,
        tapY: Float,
        width: Float,
        height: Float,
        readingDirection: ReadingDirection
    ): TapZoneAction {
        val ratio = if (readingDirection == ReadingDirection.VERTICAL) {
            if (height <= 0f) TAP_ZONE_CENTER_FALLBACK else tapY / height
        } else {
            if (width <= 0f) TAP_ZONE_CENTER_FALLBACK else tapX / width
        }
        return when {
            ratio < TAP_ZONE_LEADING_RATIO -> TapZoneAction.LEFT_OR_PREV
            ratio > TAP_ZONE_TRAILING_RATIO -> TapZoneAction.RIGHT_OR_NEXT
            else -> TapZoneAction.CENTER_TOGGLE
        }
    }

    /**
     * Decode a sampled bitmap within the given dimension bounds.
     */
    fun decodeSampledBitmap(
        file: File?,
        maxWidth: Int = DEFAULT_MAX_BITMAP_DIM,
        maxHeight: Int = DEFAULT_MAX_BITMAP_DIM
    ): Bitmap? {
        if (file == null || !file.exists()) return null
        return runCatching {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(file.absolutePath, options)
            options.inSampleSize = calculateInSampleSize(options, maxWidth, maxHeight)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(file.absolutePath, options)
        }.onFailure { error ->
            Log.w(TAG, "Failed to decode comic bitmap", error)
        }.getOrNull()
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
