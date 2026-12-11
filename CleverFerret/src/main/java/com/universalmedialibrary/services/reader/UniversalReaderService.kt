package com.universalmedialibrary.services.reader

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ReadingProgressDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.services.epub.EpubChapter
import com.universalmedialibrary.services.epub.EpubProgress
import com.universalmedialibrary.services.epub.EpubReaderEngine
import com.universalmedialibrary.services.reader.core.BookSource
import com.universalmedialibrary.services.reader.core.Locator
import com.universalmedialibrary.services.reader.core.ReaderEngine
import com.universalmedialibrary.services.reader.model.BookFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.google.gson.Gson
import javax.inject.Inject
import javax.inject.Singleton
import com.universalmedialibrary.services.reading.ReadingAnalyticsService

/**
 * Enhanced Universal Reader Service that manages reading sessions across all supported formats.
 *
 * Features:
 * - Format-agnostic reading interface
 * - Persistent reading progress
 * - Session management
 * - Cross-format navigation consistency
 * - Automatic progress saving
 */
@Singleton
class EnhancedUniversalReaderService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val readerEngineFactory: ReaderEngineFactory,
    private val readingProgressDao: ReadingProgressDao,
    private val mediaProgressDao: MediaProgressDao,
    private val readingAnalyticsService: ReadingAnalyticsService
) {

    private val gson = Gson()

    private val _readerState = MutableStateFlow(UniversalReaderState())
    val readerState: Flow<UniversalReaderState> = _readerState.asStateFlow()

    private var currentEngine: ReaderEngine? = null
    private var currentBookId: Long = 0
    private var currentFormat: BookFormat = BookFormat.UNKNOWN

    /**
     * Open a book for reading
     */
    suspend fun openBook(
        bookId: Long,
        uri: Uri,
        format: BookFormat
    ): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                // Close current book if any
                closeCurrentBook()

                if (!readerEngineFactory.isFormatSupported(format)) {
                    return@withContext Result.failure(
                        UnsupportedOperationException("Format not supported: $format")
                    )
                }

                // Create appropriate reader engine
                val engine = readerEngineFactory.createReaderEngine(format)

                // Open the book
                val source = BookSource.File(uri)
                val result = engine.open(context, source)

                if (result.isSuccess) {
                    currentEngine = engine
                    currentBookId = bookId
                    currentFormat = format

                    // Load saved reading progress
                    val startProgress = loadReadingProgress(bookId) ?: 0f

                    readingAnalyticsService.startReadingSession(
                        itemId = bookId,
                        startProgress = startProgress
                    )

                    _readerState.value = _readerState.value.copy(
                        isBookOpen = true,
                        bookId = bookId,
                        format = format,
                        error = null
                    )
                }

                result

            } catch (e: Exception) {
                _readerState.value = _readerState.value.copy(
                    error = "Failed to open book: ${e.message}"
                )
                Result.failure(e)
            }
        }
    }

    /**
     * Navigate to a specific location in the book
     */
    suspend fun goToLocation(locator: Locator): Result<Unit> {
        val engine = currentEngine ?: return Result.failure(
            IllegalStateException("No book is currently open")
        )

        val result = engine.goTo(locator)
        if (result.isSuccess) {
            saveReadingProgress(locator)
        }
        return result
    }

    /**
     * Go to next page/chapter
     */
    suspend fun goNext(): Boolean {
        val engine = currentEngine ?: return false

        val success = engine.next()
        if (success) {
            val currentLocator = engine.currentLocator.first()
            saveReadingProgress(currentLocator)
        }
        return success
    }

    /**
     * Go to previous page/chapter
     */
    suspend fun goPrevious(): Boolean {
        val engine = currentEngine ?: return false

        val success = engine.previous()
        if (success) {
            val currentLocator = engine.currentLocator.first()
            saveReadingProgress(currentLocator)
        }
        return success
    }

    /**
     * Search within the current book
     */
    suspend fun searchInBook(query: String): List<Locator> {
        val engine = currentEngine ?: return emptyList()
        return engine.search(query)
    }

    /**
     * Get current reading position
     */
    fun getCurrentLocator(): Flow<Locator>? {
        return currentEngine?.currentLocator
    }

    /**
     * Close current book
     */
    suspend fun closeCurrentBook() {
        var finalProgress = 0f
        currentEngine?.let { engine ->
            val currentLocator = engine.currentLocator.first()
            finalProgress = saveReadingProgress(currentLocator) ?: finalProgress
            engine.close()
        }

        readingAnalyticsService.endCurrentSession(endProgress = finalProgress)

        currentEngine = null
        currentBookId = 0
        currentFormat = BookFormat.UNKNOWN

        _readerState.value = _readerState.value.copy(
            isBookOpen = false,
            bookId = 0,
            format = BookFormat.UNKNOWN
        )
    }

    /**
     * Get current reader engine (for format-specific operations)
     */
    fun getCurrentEngine(): ReaderEngine? = currentEngine

    /**
     * Get current book format
     */
    fun getCurrentFormat(): BookFormat = currentFormat

    /**
     * Check if a book is currently open
     */
    fun isBookOpen(): Boolean = currentEngine != null

    suspend fun goToChapter(chapterIndex: Int): Boolean {
        val engine = currentEngine ?: return false
        val success = when (engine) {
            is EpubReaderEngine -> engine.goToChapter(chapterIndex)
            else -> false
        }
        if (success) {
            val currentLocator = engine.currentLocator.first()
            saveReadingProgress(currentLocator)
        }
        return success
    }

    fun getCurrentChapterContent(): String? = when (val engine = currentEngine) {
        is EpubReaderEngine -> engine.getCurrentChapterContent()
        else -> null
    }

    fun getCurrentChapterTitle(): String? = when (val engine = currentEngine) {
        is EpubReaderEngine -> engine.getCurrentChapterTitle()
        else -> null
    }

    fun getTableOfContents(): List<EpubChapter> = when (val engine = currentEngine) {
        is EpubReaderEngine -> engine.getTableOfContents()
        else -> emptyList()
    }

    fun getEpubProgress(): EpubProgress? = when (val engine = currentEngine) {
        is EpubReaderEngine -> engine.getProgress()
        else -> null
    }

    private suspend fun loadReadingProgress(bookId: Long): Float? {
        try {
            val progress = readingProgressDao.getProgress(bookId).first()
            progress?.let {
                // Parse the saved locator and navigate to it
                val locator = gson.fromJson(it.locator ?: "{}", Locator::class.java)
                currentEngine?.goTo(locator)
                return it.percentage
            }
        } catch (e: Exception) {
            // Failed to load progress, start from beginning
        }
        return null
    }

    private suspend fun saveReadingProgress(locator: Locator): Float? {
        if (currentBookId <= 0) return null

        return withContext(Dispatchers.IO) {
            try {
                val locatorJson = gson.toJson(locator)
                val totalPages = (locator.locations["totalPages"] as? Number)?.toInt() ?: 0
                val chapterIndex = (locator.locations["chapterIndex"] as? Number)?.toInt()
                val currentPage = (locator.locations["pageNumber"] as? Number)?.toInt()
                    ?: ((chapterIndex ?: 0) + 1)
                val currentChapter = chapterIndex?.plus(1) ?: 0

                val fallbackProgression = (locator.locations["progression"] as? Number)?.toFloat() ?: 0f
                val progressPercentage = when {
                    totalPages > 0 -> (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
                    fallbackProgression > 0f -> fallbackProgression.coerceIn(0f, 1f)
                    else -> 0f
                }

                val timestamp = System.currentTimeMillis()
                val isCompleted = (totalPages > 0 && currentPage >= totalPages) ||
                    progressPercentage >= COMPLETION_THRESHOLD

                val mediaProgress = MediaProgress(
                    mediaItemId = currentBookId.toString(),
                    mediaType = resolveMediaType(currentFormat),
                    currentPage = currentPage,
                    totalPages = totalPages,
                    currentChapter = currentChapter,
                    percentage = progressPercentage,
                    isCompleted = isCompleted,
                    lastUpdated = timestamp
                )
                mediaProgressDao.upsertProgress(mediaProgress)

                // Keep legacy ReadingProgress table updated for backwards compatibility
                try {
                    val progress = ReadingProgress(
                        itemId = currentBookId,
                        currentPage = currentPage,
                        currentChapter = currentChapter.coerceAtLeast(1),
                        percentage = progressPercentage,
                        isCompleted = isCompleted,
                        locator = locatorJson,
                        lastUpdate = timestamp,
                        lastModified = timestamp
                    )
                    readingProgressDao.upsert(progress)
                } catch (_: SQLiteConstraintException) {
                    // Foreign key constraint failed - media item may not exist in media_items
                }

                progressPercentage
            } catch (_: Exception) {
                // Failed to save progress, continue reading
                null
            }
        }
    }

    private fun resolveMediaType(format: BookFormat): String = when (format) {
        BookFormat.CBZ, BookFormat.CBR, BookFormat.CBT, BookFormat.CB7 -> MEDIA_TYPE_COMIC
        else -> MEDIA_TYPE_BOOK
    }

    companion object {
        private const val MEDIA_TYPE_BOOK = "BOOK"
        private const val MEDIA_TYPE_COMIC = "COMIC"
        private const val COMPLETION_THRESHOLD = 0.99f
    }
}

/**
 * State of the universal reader
 */
data class UniversalReaderState(
    val isBookOpen: Boolean = false,
    val bookId: Long = 0,
    val format: BookFormat = BookFormat.UNKNOWN,
    val error: String? = null
)
