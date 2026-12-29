package com.universalmedialibrary.ui.reader

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.EnhancedAnnotationDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.reader.PDFSearchEngine
import com.universalmedialibrary.services.reader.PdfOutlineExtractor
import com.universalmedialibrary.services.reader.PdfOutlineItem
import com.universalmedialibrary.services.reader.PdfReaderEngine
import com.universalmedialibrary.services.reader.core.BookSource
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

private const val MIN_ZOOM_LEVEL = 0.5f
private const val MAX_ZOOM_LEVEL = 5f
private const val ZOOM_STEP = 0.25f
private const val MIN_BRIGHTNESS = 0.1f
private const val PERCENTAGE_SCALE = 100f
private const val ROTATION_STEP_DEGREES = 90
private const val FULL_ROTATION_DEGREES = 360
private const val MIN_AUTO_SEARCH_QUERY_LENGTH = 2

internal fun resolvePdfUri(pathOrUri: String): Uri {
    val trimmed = pathOrUri.trim()
    val parsed = Uri.parse(trimmed)
    return when (parsed.scheme?.lowercase()) {
        "content", "file" -> parsed
        else -> Uri.fromFile(File(trimmed))
    }
}

@Suppress("LongParameterList", "LargeClass")
@HiltViewModel
class PDFReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pdfReaderEngine: PdfReaderEngine,
    private val pdfSearchEngine: PDFSearchEngine,
    private val readingProgressRepository: ReadingProgressRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val readerSettingsRepository: ReaderSettingsRepository,
    private val mediaItemDao: MediaItemDao,
    private val enhancedAnnotationDao: EnhancedAnnotationDao,
    private val pdfOutlineExtractor: PdfOutlineExtractor
) : ViewModel() {

    private val _uiState = MutableStateFlow(PDFReaderUiState())
    val uiState: StateFlow<PDFReaderUiState> = _uiState.asStateFlow()

    private val _annotationMode = MutableStateFlow(false)
    val annotationMode: StateFlow<Boolean> = _annotationMode.asStateFlow()

    private val _selectedAnnotationTool = MutableStateFlow(AnnotationTool.HIGHLIGHT)
    val selectedAnnotationTool: StateFlow<AnnotationTool> = _selectedAnnotationTool.asStateFlow()

    private val _annotations = MutableStateFlow<List<Annotation>>(emptyList())
    val annotations: StateFlow<List<Annotation>> = _annotations.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Int>>(emptyList())
    val bookmarks: StateFlow<List<Int>> = _bookmarks.asStateFlow()

    private val bookmarkIdsByPage = mutableMapOf<Int, Long>()
    private var currentItemId: Long? = null
    private var searchJob: Job? = null
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    data class PDFReaderUiState(
        val isLoading: Boolean = false,
        val isLoaded: Boolean = false,
        val error: String? = null,
        val documentTitle: String = "",
        val filePath: String = "",
        val currentPage: Int = 1,
        val totalPages: Int = 0,
        val currentPageContent: String = "",
        val showSearch: Boolean = false,
        val isSearching: Boolean = false,
        val searchQuery: String = "",
        val searchResults: List<SearchResult> = emptyList(),
        val zoomLevel: Float = 1.0f,
        val zoomMode: ZoomMode = ZoomMode.FIT_WIDTH,
        val showPageSelector: Boolean = false,
        val showBookmarks: Boolean = false,
        val outline: List<PdfOutlineItem> = emptyList(),
        val showOutline: Boolean = false,
        val brightness: Float = 1.0f,
        val colorMode: PdfColorMode = PdfColorMode.DAY,
        val nightMode: Boolean = false,
        val autoMarginCrop: Boolean = false,
        val continuousScroll: Boolean = false,
        val pageRotation: Int = 0
    )

    fun loadPDF(filePath: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null,
                filePath = filePath
            )

            try {
                val resolvedUri = resolvePdfUri(filePath)
                val openResult = pdfReaderEngine.open(
                    context = context,
                    source = BookSource.File(resolvedUri)
                )
                if (openResult.isFailure) {
                    throw openResult.exceptionOrNull() ?: IllegalStateException("Unable to open PDF")
                }

                val progress = pdfReaderEngine.getProgress()
                val totalPages = progress.totalPages
                val documentTitle = resolveDisplayTitle(filePath, resolvedUri)
                currentItemId = resolveMediaItemId(filePath, resolvedUri)

                val restoredPage = restoreSavedPage(currentItemId, totalPages, progress.currentPage)
                if (totalPages > 0 && restoredPage != progress.currentPage) {
                    pdfReaderEngine.goToPage(restoredPage - 1)
                }

                loadPersistedBookmarks(currentItemId)
                loadPersistedAnnotations(currentItemId)
                val outlinePath = pdfReaderEngine.bookId.ifBlank { filePath }
                val extractedOutline = pdfOutlineExtractor.extractOutline(outlinePath)
                val persistedColorMode = loadPersistedColorMode()
                val persistedAutoCrop = loadPersistedAutoMarginCrop()

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isLoaded = true,
                    documentTitle = documentTitle,
                    totalPages = totalPages,
                    currentPage = restoredPage,
                    outline = extractedOutline,
                    showOutline = false,
                    colorMode = persistedColorMode,
                    nightMode = persistedColorMode == PdfColorMode.NIGHT,
                    autoMarginCrop = persistedAutoCrop,
                    currentPageContent = "PDF loaded. Rendering page $restoredPage."
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isLoaded = false,
                    error = "Failed to load PDF: ${e.message}"
                )
            }
        }
    }

    private suspend fun resolveMediaItemId(filePath: String, uri: Uri): Long? {
        return try {
            mediaItemDao.getMediaItemByFilePath(filePath)?.itemId
                ?: mediaItemDao.getItemByPath(filePath)?.itemId
                ?: uri.path?.takeIf { it != filePath }?.let { localPath ->
                    mediaItemDao.getMediaItemByFilePath(localPath)?.itemId
                        ?: mediaItemDao.getItemByPath(localPath)?.itemId
                }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun restoreSavedPage(itemId: Long?, totalPages: Int, fallbackPage: Int): Int {
        if (itemId == null || totalPages <= 0) {
            return fallbackPage.coerceAtLeast(1)
        }
        val savedProgress = try {
            readingProgressRepository.getProgress(itemId).firstOrNull()
        } catch (_: Exception) {
            null
        }
        val savedPage = savedProgress?.currentPage
        return if (savedPage != null && savedPage in 1..totalPages) {
            savedPage
        } else {
            fallbackPage.coerceIn(1, totalPages)
        }
    }

    private suspend fun loadPersistedBookmarks(itemId: Long?) {
        bookmarkIdsByPage.clear()
        if (itemId == null) {
            _bookmarks.value = emptyList()
            return
        }
        try {
            val savedBookmarks = bookmarkRepository.getBookmarksForItem(itemId)
            val pages = mutableListOf<Int>()
            for (bookmark in savedBookmarks) {
                val page = bookmark.page ?: continue
                if (page > 0) {
                    bookmarkIdsByPage[page] = bookmark.bookmarkId
                    pages.add(page)
                }
            }
            _bookmarks.value = pages.distinct().sorted()
        } catch (_: Exception) {
            _bookmarks.value = emptyList()
        }
    }

    private suspend fun loadPersistedAnnotations(itemId: Long?) {
        if (itemId == null) {
            _annotations.value = emptyList()
            return
        }
        _annotations.value = withContext(ioDispatcher) {
            try {
                enhancedAnnotationDao.getAnnotationsByItemId(itemId)
                    .firstOrNull()
                    .orEmpty()
                    .map { it.toPdfAnnotation() }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private suspend fun loadPersistedColorMode(): PdfColorMode {
        return try {
            PdfColorMode.fromStorageKey(readerSettingsRepository.getPdfColorMode())
        } catch (_: Exception) {
            PdfColorMode.DAY
        }
    }

    private fun loadPersistedAutoMarginCrop(): Boolean {
        return try {
            readerSettingsRepository.getPdfAutoMarginCrop()
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveDisplayTitle(filePath: String, uri: Uri): String {
        val fromContentResolver = if (uri.scheme == "content") queryContentDisplayName(uri) else null
        val rawName = fromContentResolver
            ?: uri.lastPathSegment?.substringAfterLast("/")
            ?: filePath.substringAfterLast("/")
        return rawName.substringBeforeLast(".").ifBlank { "PDF Document" }
    }

    private fun queryContentDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun nextPage() {
        val currentState = _uiState.value
        if (currentState.currentPage < currentState.totalPages) {
            val newPage = currentState.currentPage + 1
            _uiState.value = currentState.copy(
                currentPage = newPage,
                currentPageContent = "PDF loaded. Rendering page $newPage."
            )
            viewModelScope.launch { pdfReaderEngine.goToPage(newPage - 1) }
            persistProgress()
        }
    }

    fun previousPage() {
        val currentState = _uiState.value
        if (currentState.currentPage > 1) {
            val newPage = currentState.currentPage - 1
            _uiState.value = currentState.copy(
                currentPage = newPage,
                currentPageContent = "PDF loaded. Rendering page $newPage."
            )
            viewModelScope.launch { pdfReaderEngine.goToPage(newPage - 1) }
            persistProgress()
        }
    }

    fun goToPage(pageNumber: Int) {
        val currentState = _uiState.value
        if (currentState.totalPages <= 0) return
        val targetPage = pageNumber.coerceIn(1, currentState.totalPages)
        if (targetPage != currentState.currentPage) {
            _uiState.value = currentState.copy(
                currentPage = targetPage,
                currentPageContent = "PDF loaded. Rendering page $targetPage."
            )
            viewModelScope.launch { pdfReaderEngine.goToPage(targetPage - 1) }
            persistProgress()
        }
    }

    fun toggleAnnotationMode() {
        _annotationMode.value = !_annotationMode.value
    }

    fun setAnnotationTool(tool: AnnotationTool) {
        _selectedAnnotationTool.value = tool
    }

    fun createAnnotation(annotation: Annotation) {
        val normalized = annotation.copy(
            pageNumber = _uiState.value.currentPage,
            position = annotation.position.clampNormalized(),
            size = annotation.size?.clampNormalized(),
            normalizedPoints = annotation.normalizedPoints.map { it.clampNormalized() }
        )
        val itemId = currentItemId
        if (itemId == null) {
            val fallbackId = if (normalized.id > 0L) normalized.id else System.currentTimeMillis()
            _annotations.value = _annotations.value + normalized.copy(id = fallbackId)
            return
        }

        viewModelScope.launch {
            val persistedId = withContext(ioDispatcher) {
                try {
                    enhancedAnnotationDao.insertAnnotation(
                        normalized.toEnhancedAnnotation(itemId = itemId, annotationId = 0L)
                    )
                } catch (_: SQLiteConstraintException) {
                    // Unindexed item - fall back to session-only annotation state
                    if (normalized.id > 0L) normalized.id else System.currentTimeMillis()
                } catch (_: Exception) {
                    if (normalized.id > 0L) normalized.id else System.currentTimeMillis()
                }
            }
            _annotations.value = _annotations.value + normalized.copy(id = persistedId)
        }
    }

    fun deleteAnnotation(annotationId: Long) {
        _annotations.value = _annotations.value.filter { it.id != annotationId }
        if (currentItemId == null) return
        viewModelScope.launch {
            withContext(ioDispatcher) {
                runCatching { enhancedAnnotationDao.deleteAnnotationById(annotationId) }
            }
        }
    }

    fun updateAnnotation(annotation: Annotation) {
        val normalized = annotation.copy(
            position = annotation.position.clampNormalized(),
            size = annotation.size?.clampNormalized(),
            normalizedPoints = annotation.normalizedPoints.map { it.clampNormalized() }
        )
        _annotations.value = _annotations.value.map {
            if (it.id == normalized.id) normalized else it
        }
        val itemId = currentItemId ?: return
        viewModelScope.launch {
            withContext(ioDispatcher) {
                runCatching {
                    enhancedAnnotationDao.updateAnnotation(
                        normalized.toEnhancedAnnotation(itemId = itemId, annotationId = normalized.id)
                    )
                }
            }
        }
    }

    fun toggleSearch() {
        val opening = !_uiState.value.showSearch
        if (!opening) {
            searchJob?.cancel()
        }
        _uiState.value = _uiState.value.copy(
            showSearch = opening,
            isSearching = false,
            searchQuery = if (opening) _uiState.value.searchQuery else "",
            searchResults = if (opening) _uiState.value.searchResults else emptyList()
        )
    }

    fun setSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
        if (query.isBlank()) {
            searchJob?.cancel()
            _uiState.value = _uiState.value.copy(isSearching = false, searchResults = emptyList())
        } else if (query.length >= MIN_AUTO_SEARCH_QUERY_LENGTH) {
            performSearch()
        }
    }

    fun performSearch() {
        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) {
            _uiState.value = _uiState.value.copy(isSearching = false, searchResults = emptyList())
            return
        }

        val searchablePath = pdfReaderEngine.bookId.ifBlank { _uiState.value.filePath }
        if (searchablePath.isBlank()) return

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSearching = true)
            val engineResults = try {
                pdfSearchEngine.searchInPDF(filePath = searchablePath, query = query)
            } catch (_: Exception) {
                emptyList()
            }
            val mappedResults = engineResults.map { match ->
                SearchResult(
                    pageNumber = match.pageNumber,
                    context = match.context,
                    position = Offset(match.matchPosition.toFloat(), 0f)
                )
            }
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                searchResults = mappedResults
            )
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(
            isSearching = false,
            searchQuery = "",
            searchResults = emptyList()
        )
    }

    fun setZoomMode(mode: ZoomMode) {
        _uiState.value = _uiState.value.copy(zoomMode = mode)
    }

    fun setZoomLevel(level: Float) {
        _uiState.value = _uiState.value.copy(zoomLevel = level.coerceIn(MIN_ZOOM_LEVEL, MAX_ZOOM_LEVEL))
    }

    fun zoomIn() {
        setZoomLevel(_uiState.value.zoomLevel + ZOOM_STEP)
    }

    fun zoomOut() {
        setZoomLevel(_uiState.value.zoomLevel - ZOOM_STEP)
    }

    fun resetZoom() {
        _uiState.value = _uiState.value.copy(
            zoomLevel = 1f,
            zoomMode = ZoomMode.FIT_PAGE
        )
    }

    suspend fun renderCurrentPage(width: Int, height: Int): Bitmap? {
        val pageIndex = (_uiState.value.currentPage - 1).coerceAtLeast(0)
        return pdfReaderEngine.renderPage(
            pageIndex = pageIndex,
            width = width,
            height = height,
            autoCropMargins = _uiState.value.autoMarginCrop
        )
    }

    suspend fun getCurrentPageDimensions(): Pair<Int, Int>? {
        val pageIndex = (_uiState.value.currentPage - 1).coerceAtLeast(0)
        return pdfReaderEngine.getPageDimensions(pageIndex)
    }

    fun showPageSelector() {
        _uiState.value = _uiState.value.copy(showPageSelector = true)
    }

    fun hidePageSelector() {
        _uiState.value = _uiState.value.copy(showPageSelector = false)
    }

    fun showBookmarks() {
        _uiState.value = _uiState.value.copy(showBookmarks = true)
    }

    fun hideBookmarks() {
        _uiState.value = _uiState.value.copy(showBookmarks = false)
    }

    fun showOutline() {
        _uiState.value = _uiState.value.copy(showOutline = true)
    }

    fun hideOutline() {
        _uiState.value = _uiState.value.copy(showOutline = false)
    }

    fun toggleBookmark() {
        toggleBookmarkForPage(_uiState.value.currentPage)
    }

    fun toggleBookmarkForPage(page: Int) {
        val itemId = currentItemId
        val currentlyBookmarked = page in _bookmarks.value

        if (itemId == null) {
            val updated = _bookmarks.value.toMutableList()
            if (currentlyBookmarked) {
                updated.remove(page)
            } else {
                updated.add(page)
                updated.sort()
            }
            _bookmarks.value = updated
            return
        }

        viewModelScope.launch {
            if (currentlyBookmarked) {
                removeBookmarkFromRepository(itemId, page)
            } else {
                addBookmarkToRepository(itemId, page)
            }
        }
    }

    private suspend fun addBookmarkToRepository(itemId: Long, page: Int) {
        val totalPages = _uiState.value.totalPages
        val percentage = if (totalPages > 0) page.toFloat() / totalPages.toFloat() else 0f
        try {
            val id = bookmarkRepository.insertBookmark(
                Bookmark(
                    itemId = itemId,
                    title = "Page $page",
                    page = page,
                    position = page.toLong(),
                    percentage = percentage,
                    bookmarkType = "MANUAL"
                )
            )
            bookmarkIdsByPage[page] = id
        } catch (_: SQLiteConstraintException) {
            // Unindexed item - fall back to session-only bookmark state
        }
        _bookmarks.value = (_bookmarks.value + page).distinct().sorted()
    }

    private suspend fun removeBookmarkFromRepository(itemId: Long, page: Int) {
        try {
            val cachedId = bookmarkIdsByPage.remove(page)
            if (cachedId != null) {
                bookmarkRepository.deleteBookmark(cachedId)
            } else {
                val matching = bookmarkRepository.getBookmarksForItem(itemId).filter { it.page == page }
                matching.forEach { bookmarkRepository.deleteBookmark(it.bookmarkId) }
            }
        } catch (_: Exception) {
            // Keep UI state consistent even if deletion fails
        }
        _bookmarks.value = _bookmarks.value.filter { it != page }
    }

    fun isCurrentPageBookmarked(): Boolean {
        return _uiState.value.currentPage in _bookmarks.value
    }

    fun setBrightness(brightness: Float) {
        _uiState.value = _uiState.value.copy(brightness = brightness.coerceIn(MIN_BRIGHTNESS, 1f))
    }

    fun setColorMode(mode: PdfColorMode) {
        _uiState.value = _uiState.value.copy(
            colorMode = mode,
            nightMode = mode == PdfColorMode.NIGHT
        )
        viewModelScope.launch {
            runCatching { readerSettingsRepository.setPdfColorMode(mode.storageKey) }
        }
    }

    fun toggleNightMode() {
        val nextMode = if (_uiState.value.colorMode == PdfColorMode.NIGHT) {
            PdfColorMode.DAY
        } else {
            PdfColorMode.NIGHT
        }
        setColorMode(nextMode)
    }

    fun setAutoMarginCrop(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(autoMarginCrop = enabled)
        runCatching { readerSettingsRepository.setPdfAutoMarginCrop(enabled) }
    }

    fun toggleContinuousScroll() {
        _uiState.value = _uiState.value.copy(continuousScroll = !_uiState.value.continuousScroll)
    }

    fun rotatePage() {
        val currentRotation = _uiState.value.pageRotation
        val newRotation = (currentRotation + ROTATION_STEP_DEGREES) % FULL_ROTATION_DEGREES
        _uiState.value = _uiState.value.copy(pageRotation = newRotation)
    }

    fun getAnnotationsForPage(page: Int): List<Annotation> {
        return _annotations.value.filter { it.pageNumber == page }
    }

    fun exportAnnotations(): String {
        val annotations = _annotations.value
        return buildString {
            appendLine("PDF Annotations Export")
            appendLine("Document: ${_uiState.value.documentTitle}")
            appendLine("Total Annotations: ${annotations.size}")
            appendLine("---")

            annotations.groupBy { it.pageNumber }.forEach { (page, pageAnnotations) ->
                appendLine("\nPage $page:")
                pageAnnotations.forEach { annotation ->
                    appendLine("  - ${annotation.type}: ${annotation.content}")
                }
            }
        }
    }

    private fun persistProgress() {
        val itemId = currentItemId ?: return
        val state = _uiState.value
        viewModelScope.launch {
            readingProgressRepository.updateProgress(
                itemId = itemId,
                currentPage = state.currentPage,
                percentage = if (state.totalPages > 0) {
                    (state.currentPage.toFloat() / state.totalPages.toFloat()) * PERCENTAGE_SCALE
                } else {
                    0f
                },
                currentChapter = state.currentPage,
                currentPosition = state.currentPage.toLong()
            )
        }
    }

    override fun onCleared() {
        searchJob?.cancel()
        pdfReaderEngine.closeSync()
        super.onCleared()
    }
}
