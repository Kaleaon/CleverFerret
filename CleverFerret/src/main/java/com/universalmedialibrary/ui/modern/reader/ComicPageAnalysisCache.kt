package com.universalmedialibrary.ui.modern.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val ANALYSIS_THUMBNAIL_MAX_DIM = 256
private const val DEFAULT_ASPECT_RATIO = 0.7f
private const val WHITE_LUMINANCE_THRESHOLD = 238
private const val BLACK_LUMINANCE_THRESHOLD = 20
private const val MAX_EDGE_CROP_FRACTION = 0.25f
private const val MIN_CONTENT_FRACTION = 0.5f
private const val BORDER_PIXEL_MATCH_RATIO = 0.96f
private const val RED_CHANNEL_SHIFT = 16
private const val GREEN_CHANNEL_SHIFT = 8
private const val CHANNEL_MASK = 0xFF
private const val LUMA_RED_WEIGHT = 299
private const val LUMA_GREEN_WEIGHT = 587
private const val LUMA_BLUE_WEIGHT = 114
private const val LUMA_DIVISOR = 1000
private const val MAX_CACHE_ENTRIES = 256

/**
 * Normalized [0f, 1f] content bounds inside a comic page.
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    fun toPixelRect(width: Int, height: Int): Rect {
        val safeW = max(1, width)
        val safeH = max(1, height)
        val l = floor(left.coerceIn(0f, 1f) * safeW).toInt().coerceIn(0, safeW - 1)
        val t = floor(top.coerceIn(0f, 1f) * safeH).toInt().coerceIn(0, safeH - 1)
        val r = ceil(right.coerceIn(0f, 1f) * safeW).toInt().coerceIn(l + 1, safeW)
        val b = ceil(bottom.coerceIn(0f, 1f) * safeH).toInt().coerceIn(t + 1, safeH)
        return Rect(l, t, r, b)
    }

    companion object {
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Cached intrinsic geometry and border-crop bounds for a single comic page.
 */
data class ComicPageAnalysis(
    val width: Int,
    val height: Int,
    val cropRectNormalized: NormalizedCropRect = NormalizedCropRect.FULL
) {
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else DEFAULT_ASPECT_RATIO

    val isLandscape: Boolean
        get() = width > 0 && height > 0 && width > height

    fun effectiveAspectRatio(cropEnabled: Boolean): Float {
        if (!cropEnabled || width <= 0 || height <= 0) return aspectRatio
        val rect = cropRectNormalized.toPixelRect(width, height)
        val w = rect.width().coerceAtLeast(1)
        val h = rect.height().coerceAtLeast(1)
        return w.toFloat() / h.toFloat()
    }

    fun toSourceRect(cropEnabled: Boolean): Rect {
        val safeW = max(1, width)
        val safeH = max(1, height)
        return if (cropEnabled) {
            cropRectNormalized.toPixelRect(safeW, safeH)
        } else {
            Rect(0, 0, safeW, safeH)
        }
    }
}

/**
 * Pure pixel-buffer border detector for unit-testable margin analysis.
 */
object ComicBorderDetector {

    fun detectNormalizedCrop(
        pixels: IntArray,
        width: Int,
        height: Int,
        cropMode: ComicBorderCropMode
    ): NormalizedCropRect {
        val validInput = cropMode != ComicBorderCropMode.OFF && width > 2 && height > 2 && pixels.size >= width * height
        val targetIsWhite = if (validInput) resolveBorderPolarity(pixels, width, height, cropMode) else null
        if (targetIsWhite == null) {
            return NormalizedCropRect.FULL
        }

        val maxHorizontalCrop = (width * MAX_EDGE_CROP_FRACTION).toInt()
        val maxVerticalCrop = (height * MAX_EDGE_CROP_FRACTION).toInt()

        val top = scanTop(pixels, width, maxVerticalCrop, targetIsWhite)
        val bottom = scanBottom(pixels, width, height, maxVerticalCrop, targetIsWhite)
        val left = scanLeft(pixels, width, height, maxHorizontalCrop, targetIsWhite)
        val right = scanRight(pixels, width, height, maxHorizontalCrop, targetIsWhite)

        val contentW = (right - left).toFloat() / width.toFloat()
        val contentH = (bottom - top).toFloat() / height.toFloat()
        return if (contentW < MIN_CONTENT_FRACTION || contentH < MIN_CONTENT_FRACTION) {
            NormalizedCropRect.FULL
        } else {
            NormalizedCropRect(
                left = left.toFloat() / width.toFloat(),
                top = top.toFloat() / height.toFloat(),
                right = right.toFloat() / width.toFloat(),
                bottom = bottom.toFloat() / height.toFloat()
            )
        }
    }

    private fun resolveBorderPolarity(
        pixels: IntArray,
        width: Int,
        height: Int,
        cropMode: ComicBorderCropMode
    ): Boolean? = when (cropMode) {
        ComicBorderCropMode.WHITE_ONLY -> true
        ComicBorderCropMode.BLACK_ONLY -> false
        ComicBorderCropMode.AUTO -> detectEdgePolarity(pixels, width, height)
        ComicBorderCropMode.OFF -> null
    }

    private fun detectEdgePolarity(pixels: IntArray, width: Int, height: Int): Boolean? {
        val corners = intArrayOf(
            pixels[0],
            pixels[width - 1],
            pixels[(height - 1) * width],
            pixels[height * width - 1]
        )
        val avgLuma = corners.map { computeLuminance(it) }.average()
        return when {
            avgLuma >= WHITE_LUMINANCE_THRESHOLD -> true
            avgLuma <= BLACK_LUMINANCE_THRESHOLD -> false
            else -> null
        }
    }

    private fun scanTop(pixels: IntArray, width: Int, maxCrop: Int, targetIsWhite: Boolean): Int {
        var row = 0
        while (row < maxCrop && isBorderRow(pixels, width, row, targetIsWhite)) {
            row++
        }
        return row
    }

    private fun scanBottom(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxCrop: Int,
        targetIsWhite: Boolean
    ): Int {
        var row = height - 1
        val minRow = height - maxCrop
        while (row > minRow && isBorderRow(pixels, width, row, targetIsWhite)) {
            row--
        }
        return min(height, row + 1)
    }

    private fun scanLeft(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxCrop: Int,
        targetIsWhite: Boolean
    ): Int {
        var col = 0
        while (col < maxCrop && isBorderCol(pixels, width, height, col, targetIsWhite)) {
            col++
        }
        return col
    }

    private fun scanRight(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxCrop: Int,
        targetIsWhite: Boolean
    ): Int {
        var col = width - 1
        val minCol = width - maxCrop
        while (col > minCol && isBorderCol(pixels, width, height, col, targetIsWhite)) {
            col--
        }
        return min(width, col + 1)
    }

    private fun isBorderRow(pixels: IntArray, width: Int, row: Int, targetIsWhite: Boolean): Boolean {
        val rowStart = row * width
        var matched = 0
        for (x in 0 until width) {
            if (isBorderPixel(pixels[rowStart + x], targetIsWhite)) matched++
        }
        return matched.toFloat() / width.toFloat() >= BORDER_PIXEL_MATCH_RATIO
    }

    private fun isBorderCol(
        pixels: IntArray,
        width: Int,
        height: Int,
        col: Int,
        targetIsWhite: Boolean
    ): Boolean {
        var matched = 0
        for (y in 0 until height) {
            if (isBorderPixel(pixels[y * width + col], targetIsWhite)) matched++
        }
        return matched.toFloat() / height.toFloat() >= BORDER_PIXEL_MATCH_RATIO
    }

    private fun isBorderPixel(argb: Int, targetIsWhite: Boolean): Boolean {
        val luma = computeLuminance(argb)
        return if (targetIsWhite) luma >= WHITE_LUMINANCE_THRESHOLD else luma <= BLACK_LUMINANCE_THRESHOLD
    }

    private fun computeLuminance(argb: Int): Int {
        val r = (argb shr RED_CHANNEL_SHIFT) and CHANNEL_MASK
        val g = (argb shr GREEN_CHANNEL_SHIFT) and CHANNEL_MASK
        val b = argb and CHANNEL_MASK
        return (r * LUMA_RED_WEIGHT + g * LUMA_GREEN_WEIGHT + b * LUMA_BLUE_WEIGHT) / LUMA_DIVISOR
    }
}

/**
 * Thread-safe background cache of comic page intrinsic dimensions and normalized border-crop rectangles.
 */
class ComicPageAnalysisCache {
    private val cache = ConcurrentHashMap<String, ComicPageAnalysis>()

    fun getCached(file: File, cropMode: ComicBorderCropMode): ComicPageAnalysis? =
        cache[cacheKey(file, cropMode)]

    fun snapshotForMode(cropMode: ComicBorderCropMode): Map<String, ComicPageAnalysis> {
        val suffix = ":${cropMode.name}"
        return cache.entries
            .filter { it.key.endsWith(suffix) }
            .associate { it.key.removeSuffix(suffix) to it.value }
    }

    suspend fun analyze(file: File, cropMode: ComicBorderCropMode): ComicPageAnalysis {
        val key = cacheKey(file, cropMode)
        cache[key]?.let { return it }

        val computed = withContext(Dispatchers.Default) {
            analyzeFile(file, cropMode)
        }
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.keys.take(MAX_CACHE_ENTRIES / 2).forEach { cache.remove(it) }
        }
        cache[key] = computed
        return computed
    }

    fun prefetch(
        files: List<File>,
        cropMode: ComicBorderCropMode,
        scope: CoroutineScope
    ) {
        scope.launch(Dispatchers.Default) {
            files.forEach { file ->
                if (cache[cacheKey(file, cropMode)] == null && file.exists()) {
                    analyze(file, cropMode)
                }
            }
        }
    }

    fun clearForDirectory(dirPath: String) {
        val normalized = if (dirPath.endsWith(File.separator)) dirPath else dirPath + File.separator
        cache.keys.removeAll { it.startsWith(normalized) }
    }

    fun clear() {
        cache.clear()
    }

    private fun analyzeFile(file: File, cropMode: ComicBorderCropMode): ComicPageAnalysis {
        if (!file.exists()) return ComicPageAnalysis(width = 0, height = 0)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth.coerceAtLeast(0)
        val height = bounds.outHeight.coerceAtLeast(0)
        if (width <= 0 || height <= 0 || cropMode == ComicBorderCropMode.OFF) {
            return ComicPageAnalysis(width = width, height = height)
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeThumbnailSampleSize(width, height)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val thumbnail = runCatching {
            BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
        }.getOrNull()

        return if (thumbnail == null) {
            ComicPageAnalysis(width = width, height = height)
        } else {
            try {
                val thumbW = thumbnail.width
                val thumbH = thumbnail.height
                val pixels = IntArray(thumbW * thumbH)
                thumbnail.getPixels(pixels, 0, thumbW, 0, 0, thumbW, thumbH)
                val cropRect = ComicBorderDetector.detectNormalizedCrop(pixels, thumbW, thumbH, cropMode)
                ComicPageAnalysis(width = width, height = height, cropRectNormalized = cropRect)
            } finally {
                if (!thumbnail.isRecycled) {
                    thumbnail.recycle()
                }
            }
        }
    }

    private fun computeThumbnailSampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= ANALYSIS_THUMBNAIL_MAX_DIM ||
            height / (sample * 2) >= ANALYSIS_THUMBNAIL_MAX_DIM
        ) {
            sample *= 2
        }
        return sample
    }

    private fun cacheKey(file: File, cropMode: ComicBorderCropMode): String =
        "${file.absolutePath}:${cropMode.name}"
}
