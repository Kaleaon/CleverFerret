package com.universalmedialibrary.services.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.universalmedialibrary.services.reader.core.BookSource
import com.universalmedialibrary.services.reader.core.Locator
import com.universalmedialibrary.services.reader.core.ReaderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import kotlin.math.min
import kotlin.math.roundToInt

private const val MARGIN_PROBE_MAX_DIM = 300
private const val WHITE_CHANNEL_THRESHOLD = 245
private const val CROP_PADDING_FRACTION = 0.02f
private const val MIN_CROP_SIZE_FRACTION = 0.1f
private const val FULL_PAGE_COVERAGE_THRESHOLD = 0.98f
private const val MAX_RENDER_BITMAP_DIM = 4096
private const val ALPHA_MIN_VISIBLE = 16

/**
 * Normalized content bounding box in [0f, 1f] coordinates.
 */
data class NormalizedCropBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val widthFraction: Float get() = (right - left).coerceAtLeast(MIN_CROP_SIZE_FRACTION)
    val heightFraction: Float get() = (bottom - top).coerceAtLeast(MIN_CROP_SIZE_FRACTION)

    fun toRectF(): RectF = RectF(left, top, right, bottom)

    companion object {
        val FULL_PAGE = NormalizedCropBounds(0f, 0f, 1f, 1f)
    }
}

private fun isNonWhitePixel(pixel: Int, whiteThreshold: Int): Boolean {
    if (Color.alpha(pixel) < ALPHA_MIN_VISIBLE) return false
    return Color.red(pixel) < whiteThreshold ||
        Color.green(pixel) < whiteThreshold ||
        Color.blue(pixel) < whiteThreshold
}

private data class PixelBox(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int
)

private fun buildPaddedBounds(
    box: PixelBox,
    width: Int,
    height: Int,
    paddingFraction: Float
): NormalizedCropBounds {
    val paddedLeft = (box.minX.toFloat() / width.toFloat() - paddingFraction).coerceAtLeast(0f)
    val paddedTop = (box.minY.toFloat() / height.toFloat() - paddingFraction).coerceAtLeast(0f)
    val paddedRight = ((box.maxX + 1).toFloat() / width.toFloat() + paddingFraction).coerceAtMost(1f)
    val paddedBottom = ((box.maxY + 1).toFloat() / height.toFloat() + paddingFraction).coerceAtMost(1f)

    val croppedWidth = paddedRight - paddedLeft
    val croppedHeight = paddedBottom - paddedTop
    val isFullCoverage = croppedWidth >= FULL_PAGE_COVERAGE_THRESHOLD &&
        croppedHeight >= FULL_PAGE_COVERAGE_THRESHOLD
    val isTooSmall = croppedWidth < MIN_CROP_SIZE_FRACTION || croppedHeight < MIN_CROP_SIZE_FRACTION
    return if (isFullCoverage || isTooSmall) {
        NormalizedCropBounds.FULL_PAGE
    } else {
        NormalizedCropBounds(paddedLeft, paddedTop, paddedRight, paddedBottom)
    }
}

/**
 * Detect non-white content bounds in an ARGB_8888 pixel buffer and return normalized [0..1] bounds
 * with a small safety padding so body text is never clipped.
 */
internal fun detectContentBounds(
    pixels: IntArray,
    width: Int,
    height: Int,
    whiteThreshold: Int = WHITE_CHANNEL_THRESHOLD,
    paddingFraction: Float = CROP_PADDING_FRACTION
): NormalizedCropBounds {
    val hasValidBuffer = width > 0 && height > 0 && pixels.size >= width * height
    if (!hasValidBuffer) {
        return NormalizedCropBounds.FULL_PAGE
    }

    var minX = width
    var minY = height
    var maxX = -1
    var maxY = -1

    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            if (!isNonWhitePixel(pixels[rowOffset + x], whiteThreshold)) continue
            minX = min(minX, x)
            maxX = maxOf(maxX, x)
            minY = min(minY, y)
            maxY = maxOf(maxY, y)
        }
    }

    if (maxX < minX || maxY < minY) {
        return NormalizedCropBounds.FULL_PAGE
    }

    return buildPaddedBounds(PixelBox(minX, minY, maxX, maxY), width, height, paddingFraction)
}

/**
 * PDF Reader Engine using Android's PdfRenderer.
 *
 * Features:
 * - Basic PDF rendering with page-by-page view
 * - Automatic white-margin bounding-box detection and cropped rendering
 * - Zoom and pan support
 * - Page navigation
 * - Bookmark support at page level
 * - Progress tracking by page number
 */
class PdfReaderEngine @Inject constructor() : ReaderEngine {

    override val bookId: String get() = currentBookId

    private var currentBookId: String = ""
    private var pdfRenderer: PdfRenderer? = null
    private var parcelFileDescriptor: ParcelFileDescriptor? = null
    private var tempCacheFile: File? = null
    private var currentPageIndex: Int = 0
    private var totalPages: Int = 0
    private val cropBoundsCache = mutableMapOf<Int, NormalizedCropBounds>()

    private val _currentLocator = MutableStateFlow(
        Locator(href = "", locations = emptyMap())
    )
    override val currentLocator: Flow<Locator> = _currentLocator.asStateFlow()

    override suspend fun open(context: Context, source: BookSource): Result<Unit> {
        return withContext(Dispatchers.IO) {
            closeSync()
            try {
                val file = resolveSourceFile(context, source)
                    ?: return@withContext Result.failure(
                        IllegalArgumentException("Unsupported or unreadable PDF source")
                    )

                if (!file.exists()) {
                    closeSync()
                    return@withContext Result.failure(
                        IllegalArgumentException("PDF file not found")
                    )
                }

                // Open PDF with PdfRenderer
                parcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                pdfRenderer = PdfRenderer(parcelFileDescriptor!!)

                totalPages = pdfRenderer!!.pageCount
                currentBookId = file.absolutePath
                currentPageIndex = 0

                // Initialize locator to first page
                updateCurrentLocator(0)

                Result.success(Unit)
            } catch (e: Exception) {
                closeSync()
                Result.failure(e)
            }
        }
    }

    private fun resolveSourceFile(context: Context, source: BookSource): File? {
        return when (source) {
            is BookSource.File -> {
                when (source.uri.scheme) {
                    "file", null -> File(source.uri.path ?: "")
                    "content" -> copyContentUriToTempFile(context, source.uri)
                    else -> null
                }
            }
            is BookSource.Stream -> null
        }
    }

    private fun copyContentUriToTempFile(context: Context, uri: android.net.Uri): File? {
        val tempFile = File.createTempFile("temp_pdf_", ".pdf", context.cacheDir)
        tempCacheFile = tempFile
        val inputStream = context.contentResolver.openInputStream(uri)
        if (inputStream == null) {
            tempFile.delete()
            tempCacheFile = null
            return null
        }
        inputStream.use { input ->
            tempFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return tempFile
    }

    override suspend fun goTo(locator: Locator): Result<Unit> {
        return try {
            val pageIndex = locator.locations["pageIndex"] as? Int ?: 0

            if (pageIndex in 0 until totalPages) {
                currentPageIndex = pageIndex
                updateCurrentLocator(pageIndex)
                Result.success(Unit)
            } else {
                Result.failure(IndexOutOfBoundsException("Page index out of bounds"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun next(): Boolean {
        return if (currentPageIndex < totalPages - 1) {
            currentPageIndex++
            updateCurrentLocator(currentPageIndex)
            true
        } else {
            false
        }
    }

    override suspend fun previous(): Boolean {
        return if (currentPageIndex > 0) {
            currentPageIndex--
            updateCurrentLocator(currentPageIndex)
            true
        } else {
            false
        }
    }

    override suspend fun search(query: String): List<Locator> {
        // Full-text and OCR PDF search is handled by PDFSearchEngine.
        return emptyList()
    }

    override suspend fun close() {
        closeSync()
    }

    /**
     * Synchronously release renderer, file descriptor, crop cache, and any temporary cache file
     * created for content:// URIs. Safe to call from ViewModel.onCleared().
     */
    fun closeSync() {
        runCatching { pdfRenderer?.close() }
        runCatching { parcelFileDescriptor?.close() }
        pdfRenderer = null
        parcelFileDescriptor = null
        tempCacheFile?.let { file ->
            if (file.exists()) {
                runCatching { file.delete() }
            }
        }
        tempCacheFile = null
        cropBoundsCache.clear()
        currentBookId = ""
        currentPageIndex = 0
        totalPages = 0
    }

    /**
     * Render a specific page as bitmap, optionally detecting and cropping outer white margins.
     */
    suspend fun renderPage(
        pageIndex: Int,
        width: Int,
        height: Int,
        transform: Matrix? = null,
        autoCropMargins: Boolean = false
    ): Bitmap? {
        return withContext(Dispatchers.IO) {
            val renderer = pdfRenderer ?: return@withContext null
            if (pageIndex !in 0 until totalPages || width <= 0 || height <= 0) {
                return@withContext null
            }

            try {
                renderer.openPage(pageIndex).use { page ->
                    if (transform != null) {
                        val safeW = width.coerceAtMost(MAX_RENDER_BITMAP_DIM)
                        val safeH = height.coerceAtMost(MAX_RENDER_BITMAP_DIM)
                        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    } else {
                        val cropBounds = if (autoCropMargins) {
                            cropBoundsCache.getOrPut(pageIndex) { detectPageCropBounds(page) }
                        } else {
                            NormalizedCropBounds.FULL_PAGE
                        }
                        renderPageWithBounds(page, width, height, cropBounds)
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun detectPageCropBounds(page: PdfRenderer.Page): NormalizedCropBounds {
        val pageWidth = page.width
        val pageHeight = page.height
        if (pageWidth <= 0 || pageHeight <= 0) return NormalizedCropBounds.FULL_PAGE

        val probeScale = min(
            MARGIN_PROBE_MAX_DIM.toFloat() / pageWidth.toFloat(),
            MARGIN_PROBE_MAX_DIM.toFloat() / pageHeight.toFloat()
        ).coerceAtMost(1f)
        val probeWidth = (pageWidth * probeScale).roundToInt().coerceAtLeast(1)
        val probeHeight = (pageHeight * probeScale).roundToInt().coerceAtLeast(1)

        val probeBitmap = Bitmap.createBitmap(probeWidth, probeHeight, Bitmap.Config.ARGB_8888)
        return try {
            probeBitmap.eraseColor(Color.WHITE)
            page.render(probeBitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val pixels = IntArray(probeWidth * probeHeight)
            probeBitmap.getPixels(pixels, 0, probeWidth, 0, 0, probeWidth, probeHeight)
            detectContentBounds(pixels, probeWidth, probeHeight)
        } finally {
            probeBitmap.recycle()
        }
    }

    private fun renderPageWithBounds(
        page: PdfRenderer.Page,
        requestedWidth: Int,
        requestedHeight: Int,
        bounds: NormalizedCropBounds
    ): Bitmap {
        val pageWidth = page.width.coerceAtLeast(1).toFloat()
        val pageHeight = page.height.coerceAtLeast(1).toFloat()
        val cropWidthPt = (pageWidth * bounds.widthFraction).coerceAtLeast(1f)
        val cropHeightPt = (pageHeight * bounds.heightFraction).coerceAtLeast(1f)

        val clampedMaxW = requestedWidth.coerceAtMost(MAX_RENDER_BITMAP_DIM).toFloat()
        val clampedMaxH = requestedHeight.coerceAtMost(MAX_RENDER_BITMAP_DIM).toFloat()
        val renderScale = min(clampedMaxW / cropWidthPt, clampedMaxH / cropHeightPt)

        val targetWidth = (cropWidthPt * renderScale).roundToInt().coerceIn(1, MAX_RENDER_BITMAP_DIM)
        val targetHeight = (cropHeightPt * renderScale).roundToInt().coerceIn(1, MAX_RENDER_BITMAP_DIM)

        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)

        val matrix = Matrix().apply {
            postTranslate(-pageWidth * bounds.left, -pageHeight * bounds.top)
            postScale(renderScale, renderScale)
        }
        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    /**
     * Get current page as bitmap
     */
    suspend fun getCurrentPageBitmap(width: Int, height: Int): Bitmap? {
        return renderPage(currentPageIndex, width, height)
    }

    /**
     * Navigate to specific page
     */
    suspend fun goToPage(pageIndex: Int): Boolean {
        return if (pageIndex in 0 until totalPages) {
            currentPageIndex = pageIndex
            updateCurrentLocator(pageIndex)
            true
        } else {
            false
        }
    }

    /**
     * Get current page information
     */
    fun getCurrentPageInfo(): PdfPageInfo? {
        val renderer = pdfRenderer ?: return null

        return try {
            val page = renderer.openPage(currentPageIndex)
            val info = PdfPageInfo(
                pageIndex = currentPageIndex,
                pageNumber = currentPageIndex + 1,
                totalPages = totalPages,
                width = page.width,
                height = page.height
            )
            page.close()
            info
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Get progress information
     */
    fun getProgress(): PdfProgress {
        val progressPercentage = if (totalPages > 0) {
            ((currentPageIndex + 1).toFloat() / totalPages.toFloat()) * 100f
        } else 0f

        return PdfProgress(
            currentPage = currentPageIndex + 1,
            totalPages = totalPages,
            progressPercentage = progressPercentage
        )
    }

    /**
     * Get page dimensions
     */
    suspend fun getPageDimensions(pageIndex: Int): Pair<Int, Int>? {
        return withContext(Dispatchers.IO) {
            val renderer = pdfRenderer ?: return@withContext null

            if (pageIndex !in 0 until totalPages) {
                return@withContext null
            }

            try {
                val page = renderer.openPage(pageIndex)
                val dimensions = Pair(page.width, page.height)
                page.close()
                dimensions
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun updateCurrentLocator(pageIndex: Int) {
        _currentLocator.value = Locator(
            href = "page_$pageIndex",
            locations = mapOf(
                "pageIndex" to pageIndex,
                "pageNumber" to pageIndex + 1,
                "totalPages" to totalPages
            ),
            text = "Page ${pageIndex + 1} of $totalPages"
        )
    }
}

/**
 * Information about a PDF page
 */
data class PdfPageInfo(
    val pageIndex: Int,
    val pageNumber: Int,
    val totalPages: Int,
    val width: Int,
    val height: Int
)

/**
 * Progress information for PDF reading
 */
data class PdfProgress(
    val currentPage: Int,
    val totalPages: Int,
    val progressPercentage: Float
)
