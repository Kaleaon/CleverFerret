package com.universalmedialibrary.ui.reader

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.reader.AnnotationExportFormat
import com.universalmedialibrary.services.reader.AnnotationService
import com.universalmedialibrary.services.reader.SearchResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jsoup.Jsoup
import java.io.File
import javax.inject.Inject
import kotlin.math.abs

private const val THIRTY_SECONDS_MS = 30_000L
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_DAY = 86_400_000L
private const val SEARCH_SNIPPET_PADDING = 50
private const val SETTINGS_STOP_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EPUBReaderViewModel @Inject constructor(
    private val epubReaderService: EpubReaderService,
    private val annotationService: AnnotationService,
    private val readerSettingsRepository: ReaderSettingsRepository
) : ViewModel() {

    internal var ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(EpubReaderUiState())
    val uiState: StateFlow<EpubReaderUiState> = _uiState.asStateFlow()

    private val _persistedMediaId = MutableStateFlow<Long?>(null)
    val canUseBookSpecificSettings: StateFlow<Boolean> = _persistedMediaId
        .map { it != null }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SETTINGS_STOP_TIMEOUT_MS),
            initialValue = false
        )

    private val _useBookSpecificSettings = MutableStateFlow(false)
    val useBookSpecificSettings: StateFlow<Boolean> = _useBookSpecificSettings.asStateFlow()

    val readerSettings: StateFlow<ReaderSettings> = _persistedMediaId
        .flatMapLatest { mediaId ->
            if (mediaId != null) {
                readerSettingsRepository.getReaderSettingsFlow(mediaId)
            } else {
                readerSettingsRepository.getGlobalSettingsFlow().map { global ->
                    ReaderSettings.fromEntity(global)
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SETTINGS_STOP_TIMEOUT_MS),
            initialValue = ReaderSettings.fromEntity(ReaderSettings.default())
        )

    val customFonts: StateFlow<List<CustomFontEntity>> = readerSettingsRepository
        .getCustomFontsFlow()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SETTINGS_STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    private var searchJob: Job? = null

    internal var currentItemId: Long = 0L
    internal var sessionStartTime: Long = 0L
    internal var sessionStartProgress: Float = 0f
    internal var pendingChaptersCompleted: Int = 0

    init {
        viewModelScope.launch {
            epubReaderService.readerState.collectLatest { state ->
                _uiState.update { current ->
                    current.copy(
                        bookTitle = state.bookTitle,
                        bookAuthor = state.bookAuthor,
                        isLoaded = state.isLoaded,
                        currentChapter = state.currentChapter,
                        totalChapters = state.totalChapters,
                        error = state.error,
                        chapters = state.chapters.map { it.title },
                        currentContent = state.currentContent.ifBlank { current.currentContent }
                    )
                }
            }
        }
    }

    fun loadBook(bookUri: String, itemId: Long = 0L) {
        val numericBookId = itemId.takeIf { it > 0L } ?: bookUri.toLongOrNull()?.takeIf { it > 0L }
        _persistedMediaId.value = numericBookId
        if (numericBookId == null) {
            _useBookSpecificSettings.value = false
        }
        viewModelScope.launch {
            closeReader()
            _uiState.update { it.copy(error = null, isLoaded = false) }
            val resolvedItemId = if (itemId != 0L) {
                itemId
            } else {
                val code = bookUri.hashCode().toLong()
                if (code == Long.MIN_VALUE) 0L else abs(code)
            }
            currentItemId = resolvedItemId
            val uri = parseUri(bookUri)
            val success = epubReaderService.loadEPUB(uri)
            if (success) {
                sessionStartTime = System.currentTimeMillis()
                sessionStartProgress = calculateCurrentProgress()
                pendingChaptersCompleted = 0
            } else {
                _uiState.update {
                    it.copy(error = "Failed to load EPUB content.")
                }
            }
        }
    }

    fun nextChapter() {
        if (epubReaderService.nextChapter()) {
            pendingChaptersCompleted++
            recordActiveSession()
            updateContent()
        }
    }

    fun previousChapter() {
        if (epubReaderService.previousChapter()) {
            recordActiveSession()
            updateContent()
        }
    }

    fun jumpToChapter(index: Int) {
        if (epubReaderService.jumpToChapter(index)) {
            recordActiveSession()
            updateContent()
        }
    }

    fun searchInBook(query: String) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            clearSearch()
            return
        }

        searchJob?.cancel()
        _uiState.update {
            it.copy(
                searchQuery = trimmedQuery,
                isSearching = true,
                hasSearched = false
            )
        }

        searchJob = viewModelScope.launch {
            try {
                val indexedResults = annotationService.searchInBook(currentItemId, trimmedQuery)
                val results = indexedResults.ifEmpty { searchLoadedChapters(trimmedQuery) }
                _uiState.update {
                    it.copy(
                        searchQuery = trimmedQuery,
                        searchResults = results,
                        isSearching = false,
                        hasSearched = true
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        searchResults = emptyList(),
                        isSearching = false,
                        hasSearched = true
                    )
                }
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        _uiState.update {
            it.copy(
                searchQuery = "",
                searchResults = emptyList(),
                isSearching = false,
                hasSearched = false
            )
        }
    }

    fun setBookSpecificScope(bookSpecific: Boolean) {
        _useBookSpecificSettings.value = bookSpecific && _persistedMediaId.value != null
    }

    fun updateFontSize(fontSize: Int) {
        viewModelScope.launch {
            readerSettingsRepository.updateFontSize(targetSettingsMediaId(), fontSize)
        }
    }

    fun updateLineHeight(lineHeight: Float) {
        viewModelScope.launch {
            readerSettingsRepository.updateLineHeight(targetSettingsMediaId(), lineHeight)
        }
    }

    fun updateTheme(theme: String) {
        viewModelScope.launch {
            readerSettingsRepository.updateTheme(targetSettingsMediaId(), theme)
        }
    }

    fun updateFontFamily(fontFamily: String) {
        viewModelScope.launch {
            readerSettingsRepository.updateFontFamily(targetSettingsMediaId(), fontFamily)
        }
    }

    fun importCustomFont(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val imported = readerSettingsRepository.importCustomFont(uri)
                readerSettingsRepository.updateFontFamily(targetSettingsMediaId(), imported.id)
            }
        }
    }

    private fun targetSettingsMediaId(): Long? {
        return if (_useBookSpecificSettings.value) _persistedMediaId.value else null
    }

    fun closeReader() {
        recordActiveSession()
        sessionStartTime = 0L
        pendingChaptersCompleted = 0
        clearSearch()
    }

    suspend fun exportAnnotations(format: AnnotationExportFormat): String {
        val state = _uiState.value
        val title = state.bookTitle.ifBlank { "Untitled Book" }
        val author = state.bookAuthor.ifBlank { null }
        return annotationService.exportAnnotations(
            itemId = currentItemId,
            bookTitle = title,
            bookAuthor = author,
            format = format
        )
    }

    override fun onCleared() {
        closeReader()
        super.onCleared()
    }

    internal fun recordActiveSession(
        currentTime: Long = System.currentTimeMillis()
    ) {
        val startTime = sessionStartTime
        if (startTime <= 0L) return
        val durationMs = currentTime - startTime

        if (durationMs < THIRTY_SECONDS_MS) {
            return
        }

        val currentProgress = calculateCurrentProgress()
        val startProg = sessionStartProgress
        val chapters = pendingChaptersCompleted
        val itemId = currentItemId

        val dayStart1 = (startTime / MILLIS_PER_DAY) * MILLIS_PER_DAY
        val dayStart2 = (currentTime / MILLIS_PER_DAY) * MILLIS_PER_DAY

        if (dayStart1 == dayStart2) {
            val minutes = maxOf(1, ((durationMs + THIRTY_SECONDS_MS) / MILLIS_PER_MINUTE).toInt())
            dispatchSessionRecording(minutes, chapters, startProg, currentProgress, dayStart1)
        } else {
            handleMidnightTransition(
                currentTime = currentTime,
                dayStart1 = dayStart1,
                dayStart2 = dayStart2,
                currentProgress = currentProgress
            )
        }

        sessionStartTime = currentTime
        sessionStartProgress = currentProgress
        pendingChaptersCompleted = 0
    }

    private fun handleMidnightTransition(
        currentTime: Long,
        dayStart1: Long,
        dayStart2: Long,
        currentProgress: Float
    ) {
        val startTime = sessionStartTime
        val chapters = pendingChaptersCompleted
        val startProg = sessionStartProgress
        val midnight = dayStart2
        val durationDay1 = midnight - startTime
        val durationDay2 = currentTime - midnight

        if (durationDay1 >= THIRTY_SECONDS_MS) {
            val minutes1 = maxOf(1, ((durationDay1 + THIRTY_SECONDS_MS) / MILLIS_PER_MINUTE).toInt())
            dispatchSessionRecording(minutes1, chapters, startProg, currentProgress, dayStart1)
        }

        if (durationDay2 >= THIRTY_SECONDS_MS) {
            val minutes2 = maxOf(1, ((durationDay2 + THIRTY_SECONDS_MS) / MILLIS_PER_MINUTE).toInt())
            dispatchSessionRecording(minutes2, 0, currentProgress, currentProgress, dayStart2)
        }
    }

    private fun dispatchSessionRecording(
        minutes: Int,
        chapters: Int,
        startProgress: Float,
        endProgress: Float,
        date: Long
    ) {
        val itemId = currentItemId
        ioScope.launch {
            annotationService.recordReadingSession(
                itemId = itemId,
                readingTimeMinutes = minutes,
                pagesRead = chapters,
                chaptersCompleted = chapters,
                wordsRead = 0,
                startProgress = startProgress,
                endProgress = endProgress,
                date = date
            )
        }
    }

    private fun calculateCurrentProgress(): Float {
        val total = epubReaderService.readerState.value.totalChapters
        val current = epubReaderService.readerState.value.currentChapter
        return if (total > 0) {
            (current.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    private fun searchLoadedChapters(query: String): List<SearchResult> {
        val state = epubReaderService.readerState.value
        if (!state.isLoaded) return emptyList()

        val results = mutableListOf<SearchResult>()
        if (state.chapters.isNotEmpty()) {
            state.chapters.forEach { chapter ->
                val plainText = Jsoup.parse(chapter.content).text()
                results.addAll(
                    findMatchesInText(
                        text = plainText,
                        query = query,
                        chapterIndex = chapter.index,
                        chapterTitle = chapter.title
                    )
                )
            }
        } else if (state.currentContent.isNotBlank()) {
            val plainText = Jsoup.parse(state.currentContent).text()
            results.addAll(
                findMatchesInText(
                    text = plainText,
                    query = query,
                    chapterIndex = state.currentChapter,
                    chapterTitle = "Chapter ${state.currentChapter + 1}"
                )
            )
        }
        return results
    }

    private fun findMatchesInText(
        text: String,
        query: String,
        chapterIndex: Int,
        chapterTitle: String?
    ): List<SearchResult> {
        val matches = mutableListOf<SearchResult>()
        var matchIndex = text.indexOf(query, startIndex = 0, ignoreCase = true)
        while (matchIndex >= 0) {
            val snippetStart = maxOf(0, matchIndex - SEARCH_SNIPPET_PADDING)
            val snippetEnd = minOf(text.length, matchIndex + query.length + SEARCH_SNIPPET_PADDING)
            val prefix = if (snippetStart > 0) "..." else ""
            val suffix = if (snippetEnd < text.length) "..." else ""
            val snippet = "$prefix${text.substring(snippetStart, snippetEnd).trim()}$suffix"

            matches.add(
                SearchResult(
                    itemId = currentItemId,
                    chapterIndex = chapterIndex,
                    chapterTitle = chapterTitle,
                    startOffset = matchIndex,
                    endOffset = matchIndex + query.length,
                    matchedText = snippet,
                    query = query
                )
            )
            matchIndex = text.indexOf(query, startIndex = matchIndex + query.length, ignoreCase = true)
        }
        return matches
    }

    private fun updateContent() {
        val content = epubReaderService.readerState.value.currentContent
        _uiState.update { it.copy(currentContent = content) }
    }

    private fun parseUri(bookUri: String): Uri {
        val decoded = Uri.decode(bookUri)
        val uri = Uri.parse(decoded)
        return if (uri.scheme.isNullOrBlank()) {
            Uri.fromFile(File(decoded))
        } else {
            uri
        }
    }
}
