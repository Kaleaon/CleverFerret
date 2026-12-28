package com.universalmedialibrary.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.junrar.Archive
import com.universalmedialibrary.data.local.dao.ComicPanelDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.ComicPanelData
import com.universalmedialibrary.data.local.entity.ComicReadingSession
import com.universalmedialibrary.data.local.entity.ComicTranslation
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.data.preferences.ComicDoubleTapZoomPreset
import com.universalmedialibrary.data.preferences.ComicPreferences
import com.universalmedialibrary.data.preferences.ComicSpreadMode
import com.universalmedialibrary.data.preferences.ReadiumPreferencesStore
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.ai.GeminiTTSService
import com.universalmedialibrary.services.comic.*
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
/* remove spurious code-fence line */
// Remove unused/invalid import
/**
 * Enhanced Comic Reader ViewModel
 * 
 * Features:
 * - Page-by-page and panel-by-panel reading modes
 * - Automatic panel detection using Gemini Vision
 * - Speech bubble OCR and translation via Gemini
 * - Gemini-powered TTS for comic narration
 * - Export/import panel data
 * 
 * All powered by a single Gemini API - no ML Kit, no OpenCV!
 */
@HiltViewModel
@Suppress("LongParameterList", "LargeClass")
class ComicReaderViewModel @Inject constructor(
    private val geminiComicService: GeminiComicService,
    private val comicDataService: ComicDataService,
    private val geminiTTSService: GeminiTTSService,
    private val comicPanelDao: ComicPanelDao,
    private val readingProgressRepository: ReadingProgressRepository,
    private val mediaItemDao: MediaItemDao,
    private val preferencesStore: ReadiumPreferencesStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(ComicReaderUiState())
    val uiState: StateFlow<ComicReaderUiState> = _uiState.asStateFlow()

    val defaultComicPreferences: StateFlow<ComicPreferences> = preferencesStore.comicPreferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(PREFS_SUBSCRIPTION_TIMEOUT_MS),
        initialValue = ComicPreferences()
    )
    
    private var comicPages = mutableListOf<String>()
    private var currentComicId = 0L
    private var currentItemId: Long? = null
    private val tempDirectories = mutableSetOf<File>()
    private val seriesStreamController = ComicSeriesStreamController(mediaItemDao)
    
    /**
     * Load comic file (CBZ, CBR, or directory of images)
     */
    fun loadComic(context: Context, comicPath: String, comicId: Long, geminiApiKey: String? = null) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            
            try {
                currentComicId = comicId
                currentItemId = try {
                    mediaItemDao.getMediaItemByFilePath(comicPath)?.itemId
                        ?: mediaItemDao.getItemByPath(comicPath)?.itemId
                } catch (_: Exception) {
                    null
                }
                
                // Initialize Gemini services
                if (!geminiApiKey.isNullOrBlank()) {
                    geminiTTSService.initialize(geminiApiKey)
                    geminiComicService.initialize(geminiApiKey)
                }
                
                // Extract pages
                comicPages = extractPages(comicPath)
                
                // Load or create reading session using stored preferences as defaults
                val defaultPrefs = preferencesStore.comicPreferences.first()
                var session = comicPanelDao.getReadingSession(comicId) ?: ComicReadingSession(
                    comicId = comicId,
                    comicFilePath = comicPath,
                    comicTitle = File(comicPath).nameWithoutExtension,
                    totalPages = comicPages.size,
                    readingMode = defaultPrefs.readingMode.name,
                    isRightToLeft = defaultPrefs.readingDirection == ReadingDirection.RIGHT_TO_LEFT,
                    readingDirection = defaultPrefs.readingDirection.name
                )
                
                // Update session totalPages when pages were extracted directly
                if (comicPages.isNotEmpty()) {
                    session = session.copy(totalPages = comicPages.size)
                }

                // Restore reading direction and mode from persisted session
                val loadedDirection = resolveDirectionFromSession(session)
                val loadedMode = resolveModeFromSession(session)

                // Guard against empty comicPages list (e.g. content:// URIs extracted by UI layer)
                if (comicPages.isEmpty()) {
                    Log.w("ComicReaderViewModel", "Comic has no directly extracted pages: $comicPath")

                    // Ensure session exists in database without discarding saved progress or preferences
                    comicPanelDao.insertReadingSession(session)

                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        comicTitle = session.comicTitle,
                        totalPages = session.totalPages,
                        currentPage = session.currentPage,
                        readingDirection = loadedDirection,
                        readingMode = loadedMode,
                        readingSession = session,
                        error = "Comic contains no readable pages"
                    )
                    return@launch
                }

                // Ensure session exists in database before updates
                comicPanelDao.insertReadingSession(session)

                // Try to import existing panel data
                comicDataService.importPanelDataFromFile(comicId, comicPath)
                
                // Load first page (now safe because comicPages is not empty)
                val currentPage = session.currentPage.coerceIn(0, comicPages.size - 1)
                loadPage(currentPage)
                
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    comicTitle = session.comicTitle,
                    totalPages = comicPages.size,
                    currentPage = currentPage,
                    readingDirection = loadedDirection,
                    readingMode = loadedMode,
                    readingSession = session,
                    isSessionRestored = true
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = "Failed to load comic: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Load a specific page
     */
    fun loadPage(pageNumber: Int) {
        viewModelScope.launch {
            if (pageNumber < 0 || pageNumber >= comicPages.size) return@launch
            
            _uiState.value = _uiState.value.copy(isLoading = true)
            
            try {
                val pagePath = comicPages[pageNumber]
                
                // Load existing panel data or detect new
                val panels = comicDataService.getPanelDataForPage(currentComicId, pageNumber)
                val translations = comicDataService.getTranslationsForPage(currentComicId, pageNumber)
                
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    currentPage = pageNumber,
                    currentPagePath = pagePath,
                    panels = panels,
                    translations = translations,
                    currentPanel = 0
                )
                
                // Update reading session
                updateReadingProgress(pageNumber, 0)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = "Failed to load page: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Detect panels in current page using Gemini Vision
     */
    fun detectPanelsInCurrentPage() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isDetectingPanels = true)
            
            try {
                val pagePath = _uiState.value.currentPagePath
                val pageNumber = _uiState.value.currentPage
                
                if (pagePath.isNullOrBlank()) {
                    _uiState.value = _uiState.value.copy(
                        isDetectingPanels = false,
                        error = "No page loaded"
                    )
                    return@launch
                }
                
                // Detect panels using Gemini Vision
                val detectionResult = geminiComicService.detectPanels(pagePath, pageNumber)
                
                // Save to database
                comicDataService.savePanelData(
                    currentComicId,
                    _uiState.value.readingSession?.comicFilePath ?: "",
                    detectionResult
                )
                
                // Load saved panels
                val panels = comicDataService.getPanelDataForPage(currentComicId, pageNumber)
                
                _uiState.value = _uiState.value.copy(
                    isDetectingPanels = false,
                    panels = panels,
                    detectionConfidence = detectionResult.confidence
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isDetectingPanels = false,
                    error = "Panel detection failed: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Analyze and translate current page using Gemini Vision (one-shot)
     */
    fun translateCurrentPage(targetLanguage: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isTranslating = true)
            
            try {
                val pagePath = _uiState.value.currentPagePath
                val pageNumber = _uiState.value.currentPage
                
                if (pagePath.isNullOrBlank()) {
                    _uiState.value = _uiState.value.copy(
                        isTranslating = false,
                        error = "No page loaded"
                    )
                    return@launch
                }
                
                // Use Gemini to analyze complete page (panels + OCR + translation all at once!)
                val analysis = geminiComicService.analyzeCompletePage(
                    pagePath,
                    pageNumber,
                    targetLanguage,
                    _uiState.value.comicTitle
                )
                
                // Save panels to database
                val panelEntities = analysis.panels.map { panel ->
                    ComicPanelData(
                        comicId = currentComicId,
                        comicFilePath = _uiState.value.readingSession?.comicFilePath ?: "",
                        pageNumber = pageNumber,
                        totalPages = _uiState.value.totalPages,
                        panelIndex = panel.panelIndex,
                        x = panel.bounds.x,
                        y = panel.bounds.y,
                        width = panel.bounds.width,
                        height = panel.bounds.height,
                        confidence = analysis.confidence,
                        readingOrder = panel.readingOrder
                    )
                }
                
                // Delete old and insert new
                comicPanelDao.deletePanelsForPage(currentComicId, pageNumber)
                comicPanelDao.insertPanels(panelEntities)
                
                // Save translations
                val translationEntities = mutableListOf<ComicTranslation>()
                val savedPanels = comicPanelDao.getPanelsForPage(currentComicId, pageNumber)
                
                for (panel in analysis.panels) {
                    val panelEntity = savedPanels.find { it.panelIndex == panel.panelIndex }
                    if (panelEntity != null) {
                        for (bubble in panel.bubbles) {
                            translationEntities.add(
                                ComicTranslation(
                                    panelId = panelEntity.id,
                                    comicId = currentComicId,
                                    pageNumber = pageNumber,
                                    bubbleX = bubble.bounds.x,
                                    bubbleY = bubble.bounds.y,
                                    bubbleWidth = bubble.bounds.width,
                                    bubbleHeight = bubble.bounds.height,
                                    originalText = bubble.originalText,
                                    detectedLanguage = bubble.detectedLanguage,
                                    ocrConfidence = 0.9f,
                                    translatedText = bubble.translatedText,
                                    targetLanguage = targetLanguage
                                )
                            )
                        }
                    }
                }
                
                if (translationEntities.isNotEmpty()) {
                    comicPanelDao.insertTranslations(translationEntities)
                }
                
                // Reload from database
                val panels = comicDataService.getPanelDataForPage(currentComicId, pageNumber)
                val translations = comicDataService.getTranslationsForPage(currentComicId, pageNumber)
                
                _uiState.value = _uiState.value.copy(
                    isTranslating = false,
                    panels = panels,
                    translations = translations,
                    translationLanguage = targetLanguage,
                    detectionConfidence = analysis.confidence
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isTranslating = false,
                    error = "Translation failed: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Read current panel/page with TTS
     */
    fun readWithTTS(speed: Float = 1.0f) {
        viewModelScope.launch {
            try {
                val translations = _uiState.value.translations
                
                if (translations.isEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        error = "No text to read. Please translate the page first."
                    )
                    return@launch
                }
                
                // Combine all text from current panel or page
                val textToRead = translations.joinToString(" ") { 
                    it.translatedText ?: it.originalText 
                }
                
                // Read with Gemini-enhanced TTS
                val success = geminiTTSService.speak(
                    text = textToRead,
                    context = "Comic: ${_uiState.value.comicTitle}, Page: ${_uiState.value.currentPage}",
                    speed = speed
                )
                
                if (!success) {
                    _uiState.value = _uiState.value.copy(
                        error = "TTS not available. Please initialize with Gemini API key."
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = "TTS failed: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Export panel data to file
     */
    fun exportPanelData() {
        viewModelScope.launch {
            try {
                val session = _uiState.value.readingSession ?: return@launch
                
                val exportFile = comicDataService.exportPanelDataToFile(
                    currentComicId,
                    session.comicFilePath,
                    session.comicTitle,
                    session.totalPages
                )
                
                if (exportFile != null) {
                    _uiState.value = _uiState.value.copy(
                        exportedFilePath = exportFile.absolutePath
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = "Export failed: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Navigate to next page
     */
    fun nextPage() {
        val isRtl = _uiState.value.readingDirection == ReadingDirection.RIGHT_TO_LEFT
        val targetPage = if (isRtl) _uiState.value.currentPage - 1 else _uiState.value.currentPage + 1
        if (targetPage in 0 until _uiState.value.totalPages) {
            loadPage(targetPage)
        }
    }
    
    /**
     * Navigate to previous page
     */
    fun previousPage() {
        val isRtl = _uiState.value.readingDirection == ReadingDirection.RIGHT_TO_LEFT
        val targetPage = if (isRtl) _uiState.value.currentPage + 1 else _uiState.value.currentPage - 1
        if (targetPage in 0 until _uiState.value.totalPages) {
            loadPage(targetPage)
        }
    }
    
    /**
     * Initialize reading session state for pages extracted by ModernComicReaderScreen.
     */
    fun initializeSessionForExtractedPages(
        comicId: Long,
        comicPath: String,
        comicTitle: String,
        pagePaths: List<String>
    ) {
        viewModelScope.launch {
            currentComicId = comicId
            comicPages = pagePaths.toMutableList()
            currentItemId = runCatching {
                mediaItemDao.getMediaItemByFilePath(comicPath)?.itemId
                    ?: mediaItemDao.getItemByPath(comicPath)?.itemId
            }.getOrNull()

            val defaultPrefs = preferencesStore.comicPreferences.first()
            val existingSession = comicPanelDao.getReadingSession(comicId)
            val session = (existingSession ?: ComicReadingSession(
                comicId = comicId,
                comicFilePath = comicPath,
                comicTitle = comicTitle,
                totalPages = pagePaths.size,
                readingMode = defaultPrefs.readingMode.name,
                isRightToLeft = defaultPrefs.readingDirection == ReadingDirection.RIGHT_TO_LEFT,
                readingDirection = defaultPrefs.readingDirection.name
            )).copy(totalPages = pagePaths.size)

            comicPanelDao.insertReadingSession(session)

            val loadedDirection = resolveDirectionFromSession(session)
            val loadedMode = resolveModeFromSession(session)
            val restoredPage = if (pagePaths.isNotEmpty()) {
                session.currentPage.coerceIn(0, pagePaths.size - 1)
            } else {
                0
            }

            _uiState.value = _uiState.value.copy(
                isLoading = false,
                comicTitle = comicTitle,
                totalPages = pagePaths.size,
                currentPage = restoredPage,
                currentPagePath = pagePaths.getOrNull(restoredPage),
                readingDirection = loadedDirection,
                readingMode = loadedMode,
                borderCropMode = defaultPrefs.borderCropMode,
                spreadMode = defaultPrefs.spreadMode,
                doubleTapZoomPreset = defaultPrefs.doubleTapZoomPreset,
                maxZoomScale = defaultPrefs.maxZoomScale,
                preExtractNextIssue = defaultPrefs.preExtractNextIssue,
                currentZoomScale = 1.0f,
                nextIssueReady = false,
                nextIssuePageCount = null,
                readingSession = session,
                isSessionRestored = true,
                error = null
            )

            refreshSeriesQueue(
                comicId = comicId,
                comicPath = comicPath,
                comicTitle = comicTitle
            )
        }
    }

    private suspend fun refreshSeriesQueue(
        comicId: Long,
        comicPath: String,
        comicTitle: String
    ) {
        val seriesQueue = runCatching {
            seriesStreamController.loadSeriesQueue(
                currentComicId = comicId,
                currentUri = comicPath,
                currentTitle = comicTitle
            )
        }.getOrDefault(emptyList())
        val currentIssueIdx = seriesQueue.indexOfFirst { it.issueId == comicId }
            .takeIf { it >= 0 } ?: 0
        _uiState.value = _uiState.value.copy(
            seriesQueue = seriesQueue,
            currentIssueIndex = currentIssueIdx
        )
    }

    /**
     * Set reading direction (LEFT_TO_RIGHT, RIGHT_TO_LEFT, VERTICAL)
     */
    fun setReadingDirection(direction: ReadingDirection) {
        val isRtl = direction == ReadingDirection.RIGHT_TO_LEFT
        val updatedSession = _uiState.value.readingSession?.copy(
            readingDirection = direction.name,
            isRightToLeft = isRtl
        )
        _uiState.value = _uiState.value.copy(
            readingDirection = direction,
            readingSession = updatedSession
        )
        viewModelScope.launch {
            if (currentComicId != 0L) {
                comicPanelDao.updateReadingDirection(currentComicId, direction.name, isRtl)
            }
        }
    }

    /**
     * Toggle reading mode
     */
    fun setReadingMode(mode: ReadingMode) {
        val updatedSession = _uiState.value.readingSession?.copy(readingMode = mode.name)
        _uiState.value = _uiState.value.copy(
            readingMode = mode,
            readingSession = updatedSession
        )
        viewModelScope.launch {
            if (currentComicId != 0L) {
                comicPanelDao.updateReadingMode(currentComicId, mode.name)
            }
        }
    }

    fun setReadingMode(mode: String) {
        val modeEnum = when (mode) {
            "WEBTOON", "CONTINUOUS_VERTICAL" -> ReadingMode.WEBTOON
            "CONTINUOUS_HORIZONTAL" -> ReadingMode.CONTINUOUS_HORIZONTAL
            else -> ReadingMode.PAGE_BY_PAGE
        }
        setReadingMode(modeEnum)
    }

    /**
     * Persist current mode and direction as global comic defaults.
     */
    fun saveComicPreferencesAsDefault(mode: ReadingMode, direction: ReadingDirection) {
        viewModelScope.launch {
            val state = _uiState.value
            val currentDefaults = defaultComicPreferences.value
            preferencesStore.saveComicPreferences(
                currentDefaults.copy(
                    readingMode = mode,
                    readingDirection = direction,
                    borderCropMode = state.borderCropMode,
                    spreadMode = state.spreadMode,
                    doubleTapZoomPreset = state.doubleTapZoomPreset,
                    maxZoomScale = state.maxZoomScale,
                    preExtractNextIssue = state.preExtractNextIssue
                )
            )
        }
    }

    fun setBorderCropMode(mode: ComicBorderCropMode) {
        _uiState.value = _uiState.value.copy(borderCropMode = mode)
        persistCurrentComicPreferences()
    }

    fun toggleBorderCrop() {
        val next = if (_uiState.value.borderCropMode == ComicBorderCropMode.OFF) {
            ComicBorderCropMode.AUTO
        } else {
            ComicBorderCropMode.OFF
        }
        setBorderCropMode(next)
    }

    fun setSpreadMode(mode: ComicSpreadMode) {
        _uiState.value = _uiState.value.copy(spreadMode = mode)
        persistCurrentComicPreferences()
    }

    fun cycleSpreadMode() {
        val entries = ComicSpreadMode.entries
        val nextIndex = (entries.indexOf(_uiState.value.spreadMode) + 1) % entries.size
        setSpreadMode(entries[nextIndex])
    }

    fun setDoubleTapZoomPreset(preset: ComicDoubleTapZoomPreset) {
        _uiState.value = _uiState.value.copy(doubleTapZoomPreset = preset)
        persistCurrentComicPreferences()
    }

    fun setCurrentZoomScale(scale: Float) {
        val clamped = scale.coerceIn(1.0f, _uiState.value.maxZoomScale)
        if (_uiState.value.currentZoomScale != clamped) {
            _uiState.value = _uiState.value.copy(currentZoomScale = clamped)
        }
    }

    fun setPreExtractNextIssue(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(preExtractNextIssue = enabled)
        persistCurrentComicPreferences()
    }

    fun updateNextIssuePreExtractStatus(isReady: Boolean, pageCount: Int?) {
        val nextIdx = _uiState.value.currentIssueIndex + 1
        val updatedQueue = _uiState.value.seriesQueue.mapIndexed { idx, issue ->
            if (idx == nextIdx) {
                issue.copy(isPreExtracted = isReady, pageCount = pageCount ?: issue.pageCount)
            } else {
                issue
            }
        }
        _uiState.value = _uiState.value.copy(
            seriesQueue = updatedQueue,
            nextIssueReady = isReady,
            nextIssuePageCount = pageCount
        )
    }

    /**
     * Record 100% completion on the current issue before advancing across a ChapterTransitionPage.
     */
    fun markCurrentIssueCompleted() {
        val total = _uiState.value.totalPages
        if (total <= 0) return
        val lastPageIndex = total - 1
        val comicIdSnapshot = currentComicId
        val itemIdSnapshot = currentItemId
        val updatedSession = _uiState.value.readingSession?.copy(
            currentPage = lastPageIndex,
            currentPanel = 0
        )
        _uiState.value = _uiState.value.copy(
            currentPage = lastPageIndex,
            currentPanel = 0,
            readingSession = updatedSession
        )
        viewModelScope.launch {
            if (comicIdSnapshot != 0L) {
                comicPanelDao.updateReadingProgress(comicIdSnapshot, lastPageIndex, 0)
            }
            if (itemIdSnapshot != null) {
                readingProgressRepository.updateProgress(
                    itemId = itemIdSnapshot,
                    currentPage = total,
                    percentage = FULL_COMPLETION_PERCENT,
                    currentChapter = total,
                    currentPosition = 0L
                )
            }
        }
    }

    private fun persistCurrentComicPreferences() {
        viewModelScope.launch {
            val state = _uiState.value
            val currentDefaults = defaultComicPreferences.value
            preferencesStore.saveComicPreferences(
                currentDefaults.copy(
                    readingMode = state.readingMode,
                    readingDirection = state.readingDirection,
                    borderCropMode = state.borderCropMode,
                    spreadMode = state.spreadMode,
                    doubleTapZoomPreset = state.doubleTapZoomPreset,
                    maxZoomScale = state.maxZoomScale,
                    preExtractNextIssue = state.preExtractNextIssue
                )
            )
        }
    }

    fun reportProgress(page: Int, panel: Int = 0) {
        val total = _uiState.value.totalPages
        val safePage = if (total > 0) page.coerceIn(0, total - 1) else 0
        val updatedSession = _uiState.value.readingSession?.copy(
            currentPage = safePage,
            currentPanel = panel
        )
        _uiState.value = _uiState.value.copy(
            currentPage = safePage,
            currentPagePath = comicPages.getOrNull(safePage) ?: _uiState.value.currentPagePath,
            currentPanel = panel,
            readingSession = updatedSession
        )
        updateReadingProgress(safePage, panel)
    }

    private fun resolveDirectionFromSession(session: ComicReadingSession): ReadingDirection = when {
        session.readingDirection == "RIGHT_TO_LEFT" || session.isRightToLeft -> ReadingDirection.RIGHT_TO_LEFT
        session.readingDirection == "VERTICAL" -> ReadingDirection.VERTICAL
        else -> ReadingDirection.LEFT_TO_RIGHT
    }

    private fun resolveModeFromSession(session: ComicReadingSession): ReadingMode = when (session.readingMode) {
        "WEBTOON", "CONTINUOUS_VERTICAL" -> ReadingMode.WEBTOON
        "CONTINUOUS_HORIZONTAL" -> ReadingMode.CONTINUOUS_HORIZONTAL
        else -> ReadingMode.PAGE_BY_PAGE
    }

    fun syncPageCount(totalPages: Int) {
        if (totalPages > 0 && _uiState.value.totalPages != totalPages) {
            _uiState.value = _uiState.value.copy(
                totalPages = totalPages,
                readingSession = _uiState.value.readingSession?.copy(totalPages = totalPages)
            )
        }
    }
    
    /**
     * Navigate to next panel
     */
    fun nextPanel() {
        val currentPanel = _uiState.value.currentPanel
        val totalPanels = _uiState.value.panels.size
        
        if (currentPanel < totalPanels - 1) {
            _uiState.value = _uiState.value.copy(currentPanel = currentPanel + 1)
            updateReadingProgress(_uiState.value.currentPage, currentPanel + 1)
        } else {
            // Move to next page
            nextPage()
        }
    }
    
    /**
     * Navigate to previous panel
     */
    fun previousPanel() {
        val currentPanel = _uiState.value.currentPanel
        
        if (currentPanel > 0) {
            _uiState.value = _uiState.value.copy(currentPanel = currentPanel - 1)
            updateReadingProgress(_uiState.value.currentPage, currentPanel - 1)
        } else {
            // Move to previous page
            previousPage()
        }
    }
    
    /**
     * Toggle translation overlay
     */
    fun toggleTranslation(enabled: Boolean) {
        viewModelScope.launch {
            comicPanelDao.updateTranslationEnabled(currentComicId, enabled)
            _uiState.value = _uiState.value.copy(
                readingSession = _uiState.value.readingSession?.copy(enableTranslation = enabled)
            )
        }
    }
    
    // Helper methods
    
    private fun resolveLocalComicPath(comicPath: String): String =
        if (comicPath.startsWith("file://")) Uri.parse(comicPath).path ?: comicPath else comicPath

    private fun extractDirectoryImages(file: File): List<String> {
        if (!file.isDirectory) return emptyList()
        val supportedExtensions = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp")
        return file.listFiles()
            ?.filter { it.extension.lowercase() in supportedExtensions }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            .orEmpty()
    }

    private suspend fun extractPages(comicPath: String): MutableList<String> {
        return withContext(Dispatchers.IO) {
            val file = File(resolveLocalComicPath(comicPath))
            val pages = mutableListOf<String>()
            if (!file.exists()) {
                return@withContext pages
            }

            when (file.extension.lowercase()) {
                "cbz", "zip" -> {
                    // Extract ZIP/CBZ
                    val zipFile = ZipFile(file)
                    val entries = zipFile.entries().toList()
                        .filter { it.name.matches(Regex(".*\\.(jpg|jpeg|png|gif|bmp|webp)", RegexOption.IGNORE_CASE)) }
                        .sortedBy { it.name }
                    
                    val tempDir = File(file.parent, ".temp_${file.nameWithoutExtension}")
                    tempDir.mkdirs()
                    tempDirectories.add(tempDir)
                    
                    entries.forEach { entry ->
                        val dest = File(tempDir, entry.name)
                        val destCanonical = dest.canonicalFile
                        val basePath = tempDir.canonicalPath + File.separator
                        if (!destCanonical.path.startsWith(basePath)) {
                            throw SecurityException("Zip entry path traversal: ${entry.name}")
                        }
                        destCanonical.parentFile?.mkdirs()
                        zipFile.getInputStream(entry).use { input ->
                            destCanonical.outputStream().use { output -> input.copyTo(output) }
                        }
                        pages.add(destCanonical.absolutePath)
                    }
                    zipFile.close()
                }
                "cbr", "rar" -> {
                    // Extract RAR/CBR
                    val archive = Archive(file)
                    val tempDir = File(file.parent, ".temp_${file.nameWithoutExtension}")
                    tempDir.mkdirs()
                    tempDirectories.add(tempDir)
                    
                    archive.fileHeaders
                        .filter { !it.isDirectory && it.fileName.matches(Regex(".*\\.(jpg|jpeg|png|gif|bmp|webp)", RegexOption.IGNORE_CASE)) }
                        .sortedBy { it.fileName }
                        .forEach { header ->
                            val dest = File(tempDir, header.fileName)
                            val destCanonical = dest.canonicalFile
                            val basePath = tempDir.canonicalPath + File.separator
                            if (!destCanonical.path.startsWith(basePath)) {
                                throw SecurityException("RAR entry path traversal: ${header.fileName}")
                            }
                            destCanonical.parentFile?.mkdirs()
                            val extractFile = File(destCanonical.parent, destCanonical.name)
                            extractFile.outputStream().use { output ->
                                archive.extractFile(header, output)
                            }
                            pages.add(destCanonical.absolutePath)
                        }
                    archive.close()
                }
                else -> pages.addAll(extractDirectoryImages(file))
            }
            
            pages
        }
    }
    
    private fun updateReadingProgress(page: Int, panel: Int) {
        viewModelScope.launch {
            comicPanelDao.updateReadingProgress(currentComicId, page, panel)
            val itemId = currentItemId ?: return@launch
            val total = _uiState.value.totalPages.coerceAtLeast(1)
            readingProgressRepository.updateProgress(
                itemId = itemId,
                currentPage = page + 1,
                percentage = ((page + 1).toFloat() / total.toFloat()) * 100f,
                currentChapter = page + 1,
                currentPosition = panel.toLong()
            )
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        geminiTTSService.shutdown()
        
        // Clean up temp directories to prevent storage accumulation
        viewModelScope.launch(Dispatchers.IO) {
            tempDirectories.forEach { dir ->
                try {
                    if (dir.exists()) {
                        dir.deleteRecursively()
                        Log.d("ComicReaderViewModel", "Cleaned up temp directory: ${dir.absolutePath}")
                    }
                } catch (e: Exception) {
                    Log.w("ComicReaderViewModel", "Failed to delete temp directory: ${dir.absolutePath}", e)
                }
            }
            tempDirectories.clear()
        }
    }

    companion object {
        private const val PREFS_SUBSCRIPTION_TIMEOUT_MS = 5000L
        private const val FULL_COMPLETION_PERCENT = 100f
    }
}

// UI State

data class ComicReaderUiState(
    val isLoading: Boolean = false,
    val comicTitle: String = "",
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val currentPagePath: String? = null,
    val currentPanel: Int = 0,
    val isSessionRestored: Boolean = false,
    
    // Direction & Mode settings
    val readingDirection: ReadingDirection = ReadingDirection.LEFT_TO_RIGHT,
    val readingMode: ReadingMode = ReadingMode.PAGE_BY_PAGE,
    val borderCropMode: ComicBorderCropMode = ComicBorderCropMode.OFF,
    val spreadMode: ComicSpreadMode = ComicSpreadMode.SINGLE_PAGE,
    val doubleTapZoomPreset: ComicDoubleTapZoomPreset = ComicDoubleTapZoomPreset.DETAIL_2_5X,
    val maxZoomScale: Float = 8.0f,
    val currentZoomScale: Float = 1.0f,
    val preExtractNextIssue: Boolean = true,

    // Series Queue
    val seriesQueue: List<ComicSeriesIssue> = emptyList(),
    val currentIssueIndex: Int = 0,
    val nextIssueReady: Boolean = false,
    val nextIssuePageCount: Int? = null,
    
    // Panel data
    val panels: List<ComicPanelData> = emptyList(),
    val isDetectingPanels: Boolean = false,
    val detectionConfidence: Float = 0.0f,
    
    // Translation data
    val translations: List<ComicTranslation> = emptyList(),
    val isTranslating: Boolean = false,
    val translationLanguage: String? = null,
    
    // Session
    val readingSession: ComicReadingSession? = null,
    
    // Export
    val exportedFilePath: String? = null,
    
    // Error
    val error: String? = null
)
