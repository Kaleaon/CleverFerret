package com.universalmedialibrary.services.reader

import com.universalmedialibrary.data.local.dao.AnnotationDao
import com.universalmedialibrary.data.local.dao.EnhancedAnnotationDao
import com.universalmedialibrary.data.local.dao.SearchIndexDao
import com.universalmedialibrary.data.local.dao.ReadingStatisticsDao
import com.universalmedialibrary.data.local.entity.TextAnnotation
import com.universalmedialibrary.data.local.entity.SearchIndex
import com.universalmedialibrary.data.local.entity.ReadingStatistics
import com.universalmedialibrary.data.local.entity.AnnotationColor
import com.universalmedialibrary.data.local.entity.AnnotationStyle
import com.universalmedialibrary.data.local.entity.EnhancedAnnotation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private const val MILLIS_PER_DAY = 86_400_000L

/**
 * Service for managing annotations, highlights, and search functionality
 */
@Singleton
class AnnotationService @Inject constructor(
    private val annotationDao: AnnotationDao,
    private val enhancedAnnotationDao: EnhancedAnnotationDao,
    private val searchIndexDao: SearchIndexDao,
    private val readingStatisticsDao: ReadingStatisticsDao
) {

    /**
     * Create a new highlight
     */
    suspend fun createHighlight(
        itemId: Long,
        chapterIndex: Int,
        chapterTitle: String?,
        startOffset: Int,
        endOffset: Int,
        selectedText: String,
        highlightColor: String = "#FFFF00",
        contextBefore: String? = null,
        contextAfter: String? = null
    ): Long = withContext(Dispatchers.IO) {
        val annotation = TextAnnotation(
            itemId = itemId,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            startOffset = startOffset,
            endOffset = endOffset,
            selectedText = selectedText,
            highlightColor = highlightColor,
            annotationType = "HIGHLIGHT",
            contextBefore = contextBefore,
            contextAfter = contextAfter
        )
        val annotationId = annotationDao.insertAnnotation(annotation)
        enhancedAnnotationDao.saveEnhancedAnnotation(
            annotationId = annotationId,
            annotation = annotation,
            selectedText = selectedText,
            noteText = null,
            highlightColor = highlightColor
        )
        annotationId
    }

    /**
     * Create a new note annotation
     */
    suspend fun createNote(
        itemId: Long,
        chapterIndex: Int,
        chapterTitle: String?,
        startOffset: Int,
        endOffset: Int,
        selectedText: String,
        noteText: String,
        highlightColor: String = "#FFE4B5",
        contextBefore: String? = null,
        contextAfter: String? = null
    ): Long = withContext(Dispatchers.IO) {
        val annotation = TextAnnotation(
            itemId = itemId,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            startOffset = startOffset,
            endOffset = endOffset,
            selectedText = selectedText,
            highlightColor = highlightColor,
            annotationType = "NOTE",
            noteText = noteText,
            contextBefore = contextBefore,
            contextAfter = contextAfter
        )
        val annotationId = annotationDao.insertAnnotation(annotation)
        enhancedAnnotationDao.saveEnhancedAnnotation(
            annotationId = annotationId,
            annotation = annotation,
            selectedText = selectedText,
            noteText = noteText,
            highlightColor = highlightColor
        )
        annotationId
    }

    /**
     * Update an existing annotation
     */
    suspend fun updateAnnotation(annotation: TextAnnotation) = withContext(Dispatchers.IO) {
        val updatedAnnotation = annotation.copy(dateModified = System.currentTimeMillis())
        annotationDao.updateAnnotation(updatedAnnotation)

        enhancedAnnotationDao.getAnnotationById(annotation.annotationId)?.let { existing ->
            val updatedEnhanced = existing.copy(
                text = updatedAnnotation.selectedText,
                note = updatedAnnotation.noteText,
                quote = updatedAnnotation.selectedText,
                chapterId = updatedAnnotation.chapterIndex.toLong(),
                chapterName = updatedAnnotation.chapterTitle,
                position = 0f,
                colorTag = mapColor(updatedAnnotation.highlightColor),
                stylePreset = mapStyle(updatedAnnotation.annotationType),
                modifiedAt = updatedAnnotation.dateModified
            )
            enhancedAnnotationDao.updateAnnotation(updatedEnhanced)
        }
    }

    /**
     * Delete an annotation
     */
    suspend fun deleteAnnotation(annotationId: Long) = withContext(Dispatchers.IO) {
        annotationDao.deleteAnnotation(annotationId)
        enhancedAnnotationDao.deleteAnnotationById(annotationId)
    }

    /**
     * Get all annotations for a book
     */
    fun getAnnotationsForBook(itemId: Long): Flow<List<TextAnnotation>> {
        return annotationDao.getAnnotationsForBook(itemId)
    }

    fun getEnhancedAnnotationsForBook(itemId: Long): Flow<List<EnhancedAnnotation>> =
        enhancedAnnotationDao.getAnnotationsByItemId(itemId)

    /**
     * Get all annotations for a specific chapter
     */
    fun getAnnotationsForChapter(itemId: Long, chapterIndex: Int): Flow<List<TextAnnotation>> {
        return annotationDao.getAnnotationsForChapter(itemId, chapterIndex)
    }

    fun getEnhancedAnnotationsByChapter(itemId: Long, chapterId: Long): Flow<List<EnhancedAnnotation>> =
        enhancedAnnotationDao.getAnnotationsByChapter(itemId, chapterId)

    /**
     * Get all annotations with notes
     */
    fun getAnnotationsWithNotes(): Flow<List<TextAnnotation>> {
        return annotationDao.getAnnotationsWithNotes()
    }

    /**
     * Search within a specific book
     */
    suspend fun searchInBook(itemId: Long, query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val results = searchIndexDao.searchInBook(itemId, query.lowercase())
        results.map { indexEntry ->
            SearchResult(
                itemId = indexEntry.itemId,
                chapterIndex = indexEntry.chapterIndex,
                chapterTitle = indexEntry.chapterTitle,
                startOffset = indexEntry.startOffset,
                endOffset = indexEntry.endOffset,
                matchedText = indexEntry.originalText,
                query = query
            )
        }
    }

    /**
     * Search across all books
     */
    suspend fun searchAcrossBooks(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val results = searchIndexDao.searchAcrossBooks(query.lowercase())
        results.map { indexEntry ->
            SearchResult(
                itemId = indexEntry.itemId,
                chapterIndex = indexEntry.chapterIndex,
                chapterTitle = indexEntry.chapterTitle,
                startOffset = indexEntry.startOffset,
                endOffset = indexEntry.endOffset,
                matchedText = indexEntry.originalText,
                query = query
            )
        }
    }

    /**
     * Index a chapter for full-text search
     */
    suspend fun indexChapterForSearch(
        itemId: Long,
        chapterIndex: Int,
        chapterTitle: String?,
        content: String
    ) = withContext(Dispatchers.IO) {
        // Clear existing index for this chapter
        searchIndexDao.deleteSearchIndexForBook(itemId)

        // Process content into searchable chunks
        val words = content.split(Regex("\\s+"))
        val searchIndexes = mutableListOf<SearchIndex>()

        // Create overlapping text chunks for better search results
        val chunkSize = 50 // words per chunk
        val overlap = 10   // overlapping words

        for (i in words.indices step (chunkSize - overlap)) {
            val endIndex = minOf(i + chunkSize, words.size)
            val chunk = words.subList(i, endIndex)
            val chunkText = chunk.joinToString(" ")

            searchIndexes.add(
                SearchIndex(
                    itemId = itemId,
                    chapterIndex = chapterIndex,
                    chapterTitle = chapterTitle,
                    searchText = chunkText.lowercase(),
                    originalText = chunkText,
                    startOffset = i,
                    endOffset = endIndex
                )
            )
        }

        searchIndexDao.insertSearchIndexes(searchIndexes)
    }

    /**
     * Record reading statistics
     */
    @Suppress("LongParameterList")
    suspend fun recordReadingSession(
        itemId: Long,
        readingTimeMinutes: Int,
        pagesRead: Int = 0,
        chaptersCompleted: Int = 0,
        wordsRead: Int = 0,
        startProgress: Float = 0f,
        endProgress: Float = 0f,
        date: Long = (System.currentTimeMillis() / MILLIS_PER_DAY) * MILLIS_PER_DAY
    ) = withContext(Dispatchers.IO) {
        if (readingTimeMinutes <= 0) return@withContext
        val dayDate = (date / MILLIS_PER_DAY) * MILLIS_PER_DAY
        val existing = readingStatisticsDao.getStatisticsForBookAndDate(itemId, dayDate)

        if (existing != null) {
            // Update existing statistics
            val updated = existing.copy(
                readingTimeMinutes = existing.readingTimeMinutes + readingTimeMinutes,
                pagesRead = existing.pagesRead + pagesRead,
                chaptersCompleted = existing.chaptersCompleted + chaptersCompleted,
                wordsRead = existing.wordsRead + wordsRead,
                endProgress = endProgress,
                sessionCount = existing.sessionCount + 1,
                lastUpdated = System.currentTimeMillis()
            )
            readingStatisticsDao.updateStatistics(updated)
        } else {
            // Create new statistics entry
            val statistics = ReadingStatistics(
                itemId = itemId,
                date = dayDate,
                readingTimeMinutes = readingTimeMinutes,
                pagesRead = pagesRead,
                chaptersCompleted = chaptersCompleted,
                wordsRead = wordsRead,
                startProgress = startProgress,
                endProgress = endProgress
            )
            readingStatisticsDao.insertStatistics(statistics)
        }
    }

    /**
     * Get reading statistics for a book
     */
    fun getReadingStatisticsForBook(itemId: Long): Flow<List<ReadingStatistics>> {
        return readingStatisticsDao.getStatisticsForBook(itemId)
    }

    /**
     * Get all reading dates
     */
    fun getAllReadingDates(): Flow<List<Long>> {
        return readingStatisticsDao.getAllReadingDates()
    }

    /**
     * Get all reading statistics
     */
    fun getAllReadingStatistics(): Flow<List<ReadingStatistics>> {
        return readingStatisticsDao.getAllStatistics()
    }

    /**
     * Get total reading time for a book
     */
    suspend fun getTotalReadingTimeForBook(itemId: Long): Int = withContext(Dispatchers.IO) {
        readingStatisticsDao.getTotalReadingTimeForBook(itemId) ?: 0
    }

    /**
     * Export all active annotations for a book in the requested format.
     * Returns an empty string when the book has no active annotations.
     */
    suspend fun exportAnnotations(
        itemId: Long,
        bookTitle: String,
        bookAuthor: String? = null,
        format: AnnotationExportFormat = AnnotationExportFormat.MARKDOWN
    ): String = withContext(Dispatchers.IO) {
        val annotations = annotationDao.getAnnotationsForBookSync(itemId)
        when (format) {
            AnnotationExportFormat.MARKDOWN ->
                formatAnnotationsAsMarkdown(annotations, bookTitle, bookAuthor)
            AnnotationExportFormat.PLAIN_TEXT ->
                formatAnnotationsAsPlainText(annotations, bookTitle, bookAuthor)
        }
    }

    /**
     * Export all active annotations for a book as Markdown.
     * Returns an empty string when the book has no active annotations.
     */
    suspend fun exportAnnotationsToMarkdown(
        itemId: Long,
        bookTitle: String,
        bookAuthor: String? = null
    ): String = exportAnnotations(
        itemId = itemId,
        bookTitle = bookTitle,
        bookAuthor = bookAuthor,
        format = AnnotationExportFormat.MARKDOWN
    )

    /**
     * Export all active annotations for a book as plain text.
     * Returns an empty string when the book has no active annotations.
     */
    suspend fun exportAnnotationsToPlainText(
        itemId: Long,
        bookTitle: String,
        bookAuthor: String? = null
    ): String = exportAnnotations(
        itemId = itemId,
        bookTitle = bookTitle,
        bookAuthor = bookAuthor,
        format = AnnotationExportFormat.PLAIN_TEXT
    )

    /**
     * Format a list of annotations as Markdown with book metadata, chapter headings,
     * blockquotes for highlights, and user notes.
     */
    fun formatAnnotationsAsMarkdown(
        annotations: List<TextAnnotation>,
        bookTitle: String,
        bookAuthor: String? = null
    ): String {
        if (annotations.isEmpty()) return ""

        val title = sanitizeMarkdownText(bookTitle.ifBlank { DEFAULT_BOOK_TITLE })
        return buildString {
            append("# ").append(title).append('\n')
            if (!bookAuthor.isNullOrBlank()) {
                append("*by ").append(sanitizeMarkdownText(bookAuthor)).append("*\n")
            }
            append("\n---\n")

            appendMarkdownChapters(annotations)
        }.trimEnd() + "\n"
    }

    /**
     * Format a list of annotations as plain text with book metadata, chapter titles,
     * highlights, and user notes.
     */
    fun formatAnnotationsAsPlainText(
        annotations: List<TextAnnotation>,
        bookTitle: String,
        bookAuthor: String? = null
    ): String {
        if (annotations.isEmpty()) return ""

        val title = bookTitle.ifBlank { DEFAULT_BOOK_TITLE }
        return buildString {
            append(title).append('\n')
            if (!bookAuthor.isNullOrBlank()) {
                append("by ").append(bookAuthor).append('\n')
            }
            append(PLAIN_TEXT_TITLE_DIVIDER).append('\n')

            appendPlainTextChapters(annotations)
        }.trimEnd() + "\n"
    }

    private fun StringBuilder.appendMarkdownChapters(annotations: List<TextAnnotation>) {
        var lastChapterKey: Pair<Int, String>? = null
        annotations.forEach { annotation ->
            val chapterLabel = resolveChapterTitle(annotation)
            val chapterKey = annotation.chapterIndex to chapterLabel
            if (chapterKey != lastChapterKey) {
                append("\n## ").append(sanitizeMarkdownText(chapterLabel)).append("\n\n")
                lastChapterKey = chapterKey
            }

            val quoteLines = normalizeLineEndings(annotation.selectedText).split('\n')
            quoteLines.forEach { line ->
                append("> ").append(sanitizeMarkdownText(line)).append('\n')
            }

            if (!annotation.noteText.isNullOrBlank()) {
                val note = sanitizeMarkdownText(normalizeLineEndings(annotation.noteText))
                append("\n**Note:** ").append(note).append('\n')
            }
            append('\n')
        }
    }

    private fun StringBuilder.appendPlainTextChapters(annotations: List<TextAnnotation>) {
        var lastChapterKey: Pair<Int, String>? = null
        annotations.forEach { annotation ->
            val chapterLabel = resolveChapterTitle(annotation)
            val chapterKey = annotation.chapterIndex to chapterLabel
            if (chapterKey != lastChapterKey) {
                append('\n').append(chapterLabel).append('\n')
                append(PLAIN_TEXT_CHAPTER_DIVIDER).append("\n\n")
                lastChapterKey = chapterKey
            }

            append('"').append(normalizeLineEndings(annotation.selectedText)).append("\"\n")
            if (!annotation.noteText.isNullOrBlank()) {
                append("Note: ").append(normalizeLineEndings(annotation.noteText)).append('\n')
            }
            append('\n')
        }
    }

    private fun resolveChapterTitle(annotation: TextAnnotation): String =
        annotation.chapterTitle?.takeIf { it.isNotBlank() } ?: "Chapter ${annotation.chapterIndex + 1}"

    private fun normalizeLineEndings(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    internal fun sanitizeMarkdownText(text: String): String {
        val result = StringBuilder(text.length)
        for (ch in text) {
            if (ch in MARKDOWN_SPECIAL_CHARS) {
                result.append('\\')
            }
            result.append(ch)
        }
        return result.toString()
    }

    companion object {
        private const val DEFAULT_BOOK_TITLE = "Untitled Book"
        private const val PLAIN_TEXT_TITLE_DIVIDER = "========================================"
        private const val PLAIN_TEXT_CHAPTER_DIVIDER = "----------------------------------------"
        private const val MARKDOWN_SPECIAL_CHARS = "\\*_`[]~#>|"
    }
}

/**
 * Supported text export formats for book annotations.
 */
enum class AnnotationExportFormat {
    MARKDOWN,
    PLAIN_TEXT
}

/**
 * Data class for search results
 */
data class SearchResult(
    val itemId: Long,
    val chapterIndex: Int,
    val chapterTitle: String?,
    val startOffset: Int,
    val endOffset: Int,
    val matchedText: String,
    val query: String
) {
    /**
     * Get highlighted text with query matches
     */
    fun getHighlightedText(): String {
        return matchedText.replace(
            query,
            "<mark>$query</mark>",
            ignoreCase = true
        )
    }
}

private suspend fun EnhancedAnnotationDao.saveEnhancedAnnotation(
    annotationId: Long,
    annotation: TextAnnotation,
    selectedText: String,
    noteText: String?,
    highlightColor: String
) {
    val enhanced = EnhancedAnnotation(
        annotationId = annotationId,
        itemId = annotation.itemId,
        text = selectedText,
        note = noteText,
        quote = selectedText,
        chapterId = annotation.chapterIndex.toLong(),
        chapterName = annotation.chapterTitle,
        pageNumber = null,
        position = annotation.startOffset.toFloat(),
        colorTag = mapColor(highlightColor),
        stylePreset = mapStyle(annotation.annotationType),
        createdAt = annotation.dateCreated,
        modifiedAt = annotation.dateModified,
        tags = emptyList()
    )
    this.insertAnnotation(enhanced)
}

private fun mapColor(hex: String): AnnotationColor = when (hex.uppercase()) {
    "#FFFF00" -> AnnotationColor.YELLOW
    "#90EE90" -> AnnotationColor.GREEN
    "#ADD8E6" -> AnnotationColor.BLUE
    "#FF0000", "#FF6B6B" -> AnnotationColor.RED
    "#DDA0DD" -> AnnotationColor.PURPLE
    "#FFA500" -> AnnotationColor.ORANGE
    "#FFB6C1" -> AnnotationColor.PINK
    "#808080", "#A0A0A0" -> AnnotationColor.GRAY
    else -> AnnotationColor.YELLOW
}

private fun mapStyle(annotationType: String): AnnotationStyle = when (annotationType.uppercase()) {
    "NOTE" -> AnnotationStyle.NOTE
    "UNDERLINE" -> AnnotationStyle.UNDERLINE
    "STRIKETHROUGH" -> AnnotationStyle.STRIKETHROUGH
    "BOOKMARK" -> AnnotationStyle.BOOKMARK
    else -> AnnotationStyle.HIGHLIGHT
}

/**
 * Highlight colors
 */
object HighlightColors {
    const val YELLOW = "#FFFF00"
    const val GREEN = "#90EE90"
    const val BLUE = "#ADD8E6"
    const val PINK = "#FFB6C1"
    const val ORANGE = "#FFA500"
    const val PURPLE = "#DDA0DD"
}
