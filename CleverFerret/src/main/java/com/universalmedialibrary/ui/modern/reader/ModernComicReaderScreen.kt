@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import android.content.res.Configuration
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.data.preferences.ComicSpreadMode
import com.universalmedialibrary.ui.media.components.MediaPosterCardSkeleton
import com.universalmedialibrary.ui.modern.components.CFEmptyState
import com.universalmedialibrary.ui.modern.components.CFMetalButton
import com.universalmedialibrary.ui.modern.components.CFTopBar
import com.universalmedialibrary.ui.modern.domain.ModernUiState
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderUiState
import com.universalmedialibrary.ui.reader.ComicReaderViewModel
import com.universalmedialibrary.ui.reader.ComicSeriesIssue
import com.universalmedialibrary.ui.reader.ComicSeriesStreamController
import com.universalmedialibrary.ui.reader.UnifiedReaderScaffold
import com.universalmedialibrary.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private const val COMIC_READER_TAG = "ModernComicReader"
private const val ZOOM_ACTIVE_DISPLAY_THRESHOLD = 1.05f
private const val DOCK_SURFACE_ALPHA = 0.95f

private data class ComicBodyDependencies(
    val analysisCache: ComicPageAnalysisCache,
    val pageAnalyses: Map<String, ComicPageAnalysis>,
    val isLandscape: Boolean,
    val externalZoomTrigger: Int,
    val requestedZoomScale: Float?
)

private data class ComicBodyCallbacks(
    val onPageProgress: (Int) -> Unit,
    val onZoomChanged: (Float) -> Unit,
    val onAdvanceToNextIssue: (ComicSeriesIssue) -> Unit,
    val onFallbackAction: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
fun ModernComicReaderScreen(
    uriString: String,
    fileName: String,
    onBack: () -> Unit,
    onPickFile: (() -> Unit)? = null,
    settingsViewModel: SettingsViewModel = hiltViewModel(),
    comicReaderViewModel: ComicReaderViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val archiveCacheManager = remember(context) { ComicArchiveCacheManager.forContext(context) }
    val analysisCache = remember { ComicPageAnalysisCache() }

    val readerState by comicReaderViewModel.uiState.collectAsStateWithLifecycle()
    val defaultPrefs by comicReaderViewModel.defaultComicPreferences.collectAsStateWithLifecycle()
    val apiSettings by settingsViewModel.apiSettings.collectAsStateWithLifecycle()

    var activeIssue by remember(uriString, fileName) {
        mutableStateOf(
            ComicSeriesIssue(
                issueId = ComicSeriesStreamController.deriveStableIssueId(uriString),
                mediaItemId = null,
                uriString = uriString,
                title = ComicSeriesStreamController.formatIssueTitle(fileName),
                fileName = fileName,
                orderIndex = 0
            )
        )
    }

    var savedPageIndex by rememberSaveable(activeIssue.uriString) { mutableIntStateOf(0) }
    var extractionState by remember { mutableStateOf<ModernUiState<List<File>>>(ModernUiState.Loading) }
    var pageAnalyses by remember { mutableStateOf<Map<String, ComicPageAnalysis>>(emptyMap()) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf(ComicSettingsTab.LAYOUT) }
    var zoomTriggerCounter by remember { mutableIntStateOf(0) }
    var requestedZoomScale by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            archiveCacheManager.clearAll()
            analysisCache.clear()
        }
    }

    LaunchedEffect(activeIssue.uriString) {
        extractionState = ModernUiState.Loading
        val outcome = archiveCacheManager.extractOrGet(context, activeIssue)
        extractionState = outcome.state
        if (outcome.extracted.imageFiles.isNotEmpty()) {
            comicReaderViewModel.initializeSessionForExtractedPages(
                comicId = activeIssue.issueId,
                comicPath = activeIssue.uriString,
                comicTitle = activeIssue.title,
                pagePaths = outcome.extracted.imageFiles.map { it.absolutePath }
            )
            analysisCache.prefetch(outcome.extracted.imageFiles, readerState.borderCropMode, scope)
            pageAnalyses = analysisCache.snapshotForMode(readerState.borderCropMode)
        }
    }

    LaunchedEffect(readerState.borderCropMode, extractionState) {
        val pages = (extractionState as? ModernUiState.Success)?.data ?: return@LaunchedEffect
        analysisCache.prefetch(pages, readerState.borderCropMode, scope)
        pageAnalyses = analysisCache.snapshotForMode(readerState.borderCropMode)
    }

    LaunchedEffect(readerState.isSessionRestored, readerState.currentPage) {
        if (readerState.isSessionRestored) {
            savedPageIndex = readerState.currentPage
        }
    }

    // Evict out-of-window directories whenever the active issue or series queue updates.
    LaunchedEffect(readerState.seriesQueue, readerState.currentIssueIndex) {
        val activeWindow = ComicSeriesStreamController.activeWindowIssueIds(
            queue = readerState.seriesQueue,
            currentIndex = readerState.currentIssueIndex
        )
        if (activeWindow.isNotEmpty()) {
            archiveCacheManager.retainActiveWindow(activeWindow)
        }
    }

    // Background pre-extraction of next issue when within 3 pages of the end.
    val activePageIndex = if (readerState.isSessionRestored) readerState.currentPage else savedPageIndex
    val nextIssue = readerState.seriesQueue.getOrNull(readerState.currentIssueIndex + 1)
    LaunchedEffect(
        activePageIndex,
        readerState.totalPages,
        nextIssue?.issueId,
        readerState.preExtractNextIssue
    ) {
        val candidate = nextIssue ?: return@LaunchedEffect
        val shouldPreExtract = ComicSeriesStreamController.shouldPreExtractNextIssue(
            currentPageIndex = activePageIndex,
            totalPages = readerState.totalPages,
            preExtractEnabled = readerState.preExtractNextIssue
        )
        if (shouldPreExtract && !archiveCacheManager.isExtracted(candidate.issueId)) {
            val preOutcome = archiveCacheManager.extractOrGet(context, candidate)
            if (preOutcome.extracted.imageFiles.isNotEmpty()) {
                comicReaderViewModel.updateNextIssuePreExtractStatus(
                    isReady = true,
                    pageCount = preOutcome.extracted.imageFiles.size
                )
                analysisCache.prefetch(preOutcome.extracted.imageFiles, readerState.borderCropMode, scope)
            }
        } else if (archiveCacheManager.isExtracted(candidate.issueId) && !readerState.nextIssueReady) {
            val cached = archiveCacheManager.getExtracted(candidate.issueId)
            comicReaderViewModel.updateNextIssuePreExtractStatus(
                isReady = true,
                pageCount = cached?.imageFiles?.size
            )
        }
    }

    val switchToIssue: (ComicSeriesIssue, Boolean) -> Unit = { target, markCurrentComplete ->
        if (markCurrentComplete) {
            comicReaderViewModel.markCurrentIssueCompleted()
        }
        savedPageIndex = 0
        requestedZoomScale = null
        activeIssue = target
    }

    UnifiedReaderScaffold(
        isModalOrSearchActive = showSettingsSheet,
        onNextPage = { comicReaderViewModel.nextPage() },
        onPreviousPage = { comicReaderViewModel.previousPage() },
        topBar = {
            CFTopBar(
                title = activeIssue.title,
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = {
                            settingsInitialTab = ComicSettingsTab.LAYOUT
                            showSettingsSheet = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Reader Settings"
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                ModernComicReaderBody(
                    extractionState = extractionState,
                    readerState = readerState,
                    activeIssue = activeIssue,
                    activePageIndex = activePageIndex,
                    deps = ComicBodyDependencies(
                        analysisCache = analysisCache,
                        pageAnalyses = pageAnalyses,
                        isLandscape = isLandscape,
                        externalZoomTrigger = zoomTriggerCounter,
                        requestedZoomScale = requestedZoomScale
                    ),
                    callbacks = ComicBodyCallbacks(
                        onPageProgress = { page ->
                            savedPageIndex = page
                            if (readerState.isSessionRestored) {
                                comicReaderViewModel.reportProgress(page)
                            }
                        },
                        onZoomChanged = { scale -> comicReaderViewModel.setCurrentZoomScale(scale) },
                        onAdvanceToNextIssue = { target -> switchToIssue(target, true) },
                        onFallbackAction = { onPickFile?.invoke() ?: onBack() }
                    ),
                    hasPickFile = onPickFile != null,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )

                if (extractionState is ModernUiState.Success && apiSettings.comicApis.geminiBubbleTranslationEnabled) {
                    TranslationActionRow(
                        onTranslateClick = {
                            scope.launch {
                                Log.d(COMIC_READER_TAG, "Translation feature requested")
                            }
                        }
                    )
                }
            }

            if (extractionState is ModernUiState.Success) {
                ComicQuickActionDock(
                    readerState = readerState,
                    onToggleCrop = { comicReaderViewModel.toggleBorderCrop() },
                    onCycleSpread = { comicReaderViewModel.cycleSpreadMode() },
                    onToggleZoom = {
                        requestedZoomScale = if (readerState.currentZoomScale > ZOOM_ACTIVE_DISPLAY_THRESHOLD) {
                            1.0f
                        } else {
                            readerState.doubleTapZoomPreset.scale
                        }
                        zoomTriggerCounter += 1
                    },
                    onOpenQueue = {
                        settingsInitialTab = ComicSettingsTab.SERIES_QUEUE
                        showSettingsSheet = true
                    },
                    onOpenControls = {
                        settingsInitialTab = ComicSettingsTab.LAYOUT
                        showSettingsSheet = true
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = CFSpacing.lg, vertical = CFSpacing.md)
                )
            }
        }
    }

    if (showSettingsSheet) {
        ModernComicSettingsSheet(
            state = ComicSettingsSheetState(
                readingMode = readerState.readingMode,
                readingDirection = readerState.readingDirection,
                defaultPreferences = defaultPrefs,
                borderCropMode = readerState.borderCropMode,
                spreadMode = readerState.spreadMode,
                doubleTapZoomPreset = readerState.doubleTapZoomPreset,
                preExtractNextIssue = readerState.preExtractNextIssue,
                seriesQueue = readerState.seriesQueue,
                currentIssueIndex = readerState.currentIssueIndex
            ),
            callbacks = ComicSettingsSheetCallbacks(
                onSelectModeAndDirection = { mode, direction ->
                    comicReaderViewModel.setReadingMode(mode)
                    comicReaderViewModel.setReadingDirection(direction)
                },
                onSelectBorderCropMode = { mode -> comicReaderViewModel.setBorderCropMode(mode) },
                onSelectSpreadMode = { mode -> comicReaderViewModel.setSpreadMode(mode) },
                onSelectDoubleTapZoomPreset = { preset -> comicReaderViewModel.setDoubleTapZoomPreset(preset) },
                onTogglePreExtractNextIssue = { enabled -> comicReaderViewModel.setPreExtractNextIssue(enabled) },
                onSelectIssue = { target -> switchToIssue(target, false) },
                onSaveAsDefault = { mode, direction ->
                    comicReaderViewModel.saveComicPreferencesAsDefault(mode, direction)
                },
                onDismiss = { showSettingsSheet = false }
            ),
            initialTab = settingsInitialTab
        )
    }
}

@Composable
@Suppress("LongParameterList", "LongMethod")
private fun ModernComicReaderBody(
    extractionState: ModernUiState<List<File>>,
    readerState: ComicReaderUiState,
    activeIssue: ComicSeriesIssue,
    activePageIndex: Int,
    deps: ComicBodyDependencies,
    callbacks: ComicBodyCallbacks,
    hasPickFile: Boolean,
    modifier: Modifier = Modifier
) {
    when (extractionState) {
        is ModernUiState.Loading -> ComicLoadingState(modifier)
        is ModernUiState.Empty -> ComicEmptyOrErrorState(
            title = "Unable to Read Comic",
            body = "No supported image pages found in '${activeIssue.fileName}'.",
            hasPickFile = hasPickFile,
            onAction = callbacks.onFallbackAction,
            modifier = modifier
        )
        is ModernUiState.Error -> ComicEmptyOrErrorState(
            title = "Failed to Read Comic",
            body = extractionState.message,
            hasPickFile = hasPickFile,
            onAction = callbacks.onFallbackAction,
            modifier = modifier
        )
        is ModernUiState.Success -> {
            val pages = extractionState.data
            val strategy = ComicViewerNavigation.resolveViewerStrategy(readerState.readingMode)
            val nextIssue = readerState.seriesQueue.getOrNull(readerState.currentIssueIndex + 1)
            val slots = remember(
                activeIssue.issueId,
                pages,
                deps.pageAnalyses,
                readerState.spreadMode,
                deps.isLandscape,
                readerState.readingDirection,
                strategy,
                nextIssue?.issueId,
                readerState.nextIssuePageCount,
                readerState.nextIssueReady
            ) {
                ComicSeriesStreamController.buildVirtualSlots(
                    issue = activeIssue,
                    pages = pages,
                    pageAnalyses = deps.pageAnalyses,
                    spreadMode = readerState.spreadMode,
                    isViewportLandscape = deps.isLandscape,
                    readingDirection = readerState.readingDirection,
                    isWebtoon = strategy == ComicViewerStrategy.WEBTOON,
                    nextIssue = nextIssue,
                    nextIssuePageCount = readerState.nextIssuePageCount,
                    isNextIssueReady = readerState.nextIssueReady
                )
            }

            when (strategy) {
                ComicViewerStrategy.WEBTOON -> {
                    ContinuousWebtoonViewer(
                        slots = slots,
                        analysisCache = deps.analysisCache,
                        config = WebtoonViewerConfig(
                            initialPage = activePageIndex,
                            totalPages = pages.size,
                            borderCropMode = readerState.borderCropMode,
                            doubleTapZoomScale = readerState.doubleTapZoomPreset.scale,
                            maxZoomScale = readerState.maxZoomScale,
                            externalZoomTrigger = deps.externalZoomTrigger,
                            requestedZoomScale = deps.requestedZoomScale
                        ),
                        callbacks = WebtoonViewerCallbacks(
                            onVisiblePageChanged = callbacks.onPageProgress,
                            onZoomChanged = callbacks.onZoomChanged,
                            onAdvanceToNextIssue = callbacks.onAdvanceToNextIssue
                        ),
                        modifier = modifier
                    )
                }
                ComicViewerStrategy.PAGED -> {
                    PagedComicViewer(
                        slots = slots,
                        analysisCache = deps.analysisCache,
                        config = PagedComicViewerConfig(
                            currentPage = activePageIndex,
                            totalPages = pages.size,
                            readingDirection = readerState.readingDirection,
                            borderCropMode = readerState.borderCropMode,
                            doubleTapZoomScale = readerState.doubleTapZoomPreset.scale,
                            maxZoomScale = readerState.maxZoomScale,
                            externalZoomTrigger = deps.externalZoomTrigger,
                            requestedZoomScale = deps.requestedZoomScale
                        ),
                        callbacks = PagedComicViewerCallbacks(
                            onPageChanged = callbacks.onPageProgress,
                            onZoomChanged = callbacks.onZoomChanged,
                            onAdvanceToNextIssue = callbacks.onAdvanceToNextIssue
                        ),
                        modifier = modifier
                    )
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ComicQuickActionDock(
    readerState: ComicReaderUiState,
    onToggleCrop: () -> Unit,
    onCycleSpread: () -> Unit,
    onToggleZoom: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenControls: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isCropActive = readerState.borderCropMode != ComicBorderCropMode.OFF
    val isSpreadActive = readerState.spreadMode != ComicSpreadMode.SINGLE_PAGE
    val isZoomActive = readerState.currentZoomScale > ZOOM_ACTIVE_DISPLAY_THRESHOLD
    val zoomLabel = String.format(Locale.US, "%.1fx", readerState.currentZoomScale)

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = DOCK_SURFACE_ALPHA),
        tonalElevation = CFSpacing.sm,
        shadowElevation = CFSpacing.sm,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CFSpacing.sm, vertical = CFSpacing.xs),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuickDockActionItem(
                icon = Icons.Default.Crop,
                label = "Crop",
                active = isCropActive,
                onClick = onToggleCrop,
                modifier = Modifier.weight(1f)
            )
            QuickDockActionItem(
                icon = Icons.AutoMirrored.Filled.MenuBook,
                label = "Spread",
                active = isSpreadActive,
                onClick = onCycleSpread,
                modifier = Modifier.weight(1f)
            )
            QuickDockActionItem(
                icon = Icons.Default.ZoomIn,
                label = zoomLabel,
                active = isZoomActive,
                onClick = onToggleZoom,
                modifier = Modifier.weight(1f)
            )
            QuickDockActionItem(
                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                label = "Queue",
                active = readerState.seriesQueue.size > 1,
                onClick = onOpenQueue,
                modifier = Modifier.weight(1f)
            )
            QuickDockActionItem(
                icon = Icons.Default.Tune,
                label = "Controls",
                active = false,
                onClick = onOpenControls,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickDockActionItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CFSpacing.xs),
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(vertical = CFSpacing.xs)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint
        )
    }
}

@Composable
private fun ComicLoadingState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            MediaPosterCardSkeleton(width = CFSpacing.posterMinWidth)
            Text(
                text = "Extracting comic pages...",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun ComicEmptyOrErrorState(
    title: String,
    body: String,
    hasPickFile: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CFEmptyState(
            icon = Icons.Default.Warning,
            title = title,
            body = body,
            actionLabel = if (hasPickFile) "Select File" else "Go Back",
            onAction = onAction
        )
    }
}

@Composable
private fun TranslationActionRow(onTranslateClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(CFSpacing.md),
        horizontalArrangement = Arrangement.End
    ) {
        CFMetalButton(
            text = "Translate Page",
            onClick = onTranslateClick
        )
    }
}
