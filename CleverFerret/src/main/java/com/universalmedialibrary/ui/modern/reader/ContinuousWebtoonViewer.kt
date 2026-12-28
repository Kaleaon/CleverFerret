@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderSlot
import com.universalmedialibrary.ui.reader.ComicSeriesIssue
import com.universalmedialibrary.ui.reader.ComicSeriesStreamController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val WEBTOON_SCRUBBER_ALPHA = 0.88f

/**
 * Display and zoom configuration for [ContinuousWebtoonViewer].
 */
data class WebtoonViewerConfig(
    val initialPage: Int,
    val totalPages: Int,
    val borderCropMode: ComicBorderCropMode = ComicBorderCropMode.OFF,
    val doubleTapZoomScale: Float = 2.5f,
    val maxZoomScale: Float = 8.0f,
    val externalZoomTrigger: Int = 0,
    val requestedZoomScale: Float? = null
)

/**
 * Callbacks emitted by [ContinuousWebtoonViewer].
 */
data class WebtoonViewerCallbacks(
    val onVisiblePageChanged: (Int) -> Unit,
    val onTap: () -> Unit = {},
    val onZoomChanged: (Float) -> Unit = {},
    val onAdvanceToNextIssue: (ComicSeriesIssue) -> Unit = {}
)

/**
 * Continuous vertical webtoon viewer with zero inter-page gaps, tiled subsampling zoom,
 * instant border cropping, and inline chapter transition pages between issues.
 */
@Suppress("LongMethod")
@Composable
fun ContinuousWebtoonViewer(
    slots: List<ComicReaderSlot>,
    analysisCache: ComicPageAnalysisCache,
    config: WebtoonViewerConfig,
    callbacks: WebtoonViewerCallbacks,
    modifier: Modifier = Modifier
) {
    if (slots.isEmpty()) return

    val scope = rememberCoroutineScope()
    val safeInitialSlot = ComicSeriesStreamController.findSlotIndexForPage(slots, config.initialPage)
        .coerceIn(0, slots.lastIndex)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitialSlot)
    var currentVisiblePage by remember { mutableIntStateOf(config.initialPage.coerceAtLeast(0)) }

    LaunchedEffect(listState, slots) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { visibleSlotIndex ->
                val slot = slots.getOrNull(visibleSlotIndex) ?: return@collect
                if (slot !is ComicReaderSlot.ChapterTransitionPage) {
                    val pageIdx = ComicSeriesStreamController.primaryPageIndexForSlot(slot, config.totalPages)
                    currentVisiblePage = pageIdx
                    callbacks.onVisiblePageChanged(pageIdx)
                }
            }
    }

    DisposableEffect(listState, slots.size) {
        onDispose {
            val slot = slots.getOrNull(listState.firstVisibleItemIndex)
            if (slot != null && slot !is ComicReaderSlot.ChapterTransitionPage) {
                val pageIdx = ComicSeriesStreamController.primaryPageIndexForSlot(slot, config.totalPages)
                callbacks.onVisiblePageChanged(pageIdx)
            }
        }
    }

    val viewportConfig = TiledViewportConfig(
        borderCropMode = config.borderCropMode,
        doubleTapZoomScale = config.doubleTapZoomScale,
        maxZoomScale = config.maxZoomScale,
        isVerticalParent = true,
        fitWidth = true,
        externalZoomTrigger = config.externalZoomTrigger,
        requestedZoomScale = config.requestedZoomScale
    )

    Box(modifier = modifier.fillMaxSize()) {
        WebtoonSlotStrip(
            slots = slots,
            listState = listState,
            analysisCache = analysisCache,
            viewportConfig = viewportConfig,
            callbacks = callbacks,
            onReturnToLastPage = {
                scope.launch {
                    val lastPageSlot = (slots.size - 2).coerceAtLeast(0)
                    listState.animateScrollToItem(lastPageSlot)
                }
            }
        )

        if (config.totalPages > 1) {
            WebtoonQuickScrubber(
                currentPage = currentVisiblePage,
                totalPages = config.totalPages,
                onSeekToPage = { targetPage ->
                    val slotIdx = ComicSeriesStreamController.findSlotIndexForPage(slots, targetPage)
                    scope.launch {
                        listState.scrollToItem(slotIdx.coerceIn(0, slots.lastIndex))
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun WebtoonSlotStrip(
    slots: List<ComicReaderSlot>,
    listState: LazyListState,
    analysisCache: ComicPageAnalysisCache,
    viewportConfig: TiledViewportConfig,
    callbacks: WebtoonViewerCallbacks,
    onReturnToLastPage: () -> Unit
) {
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(),
        verticalArrangement = Arrangement.Top,
        modifier = Modifier.fillMaxSize()
    ) {
        items(
            items = slots,
            key = { it.slotId }
        ) { slot ->
            when (slot) {
                is ComicReaderSlot.SinglePage -> {
                    TiledComicViewport(
                        file = slot.file,
                        pageNumber = slot.pageIndex + 1,
                        analysisCache = analysisCache,
                        config = viewportConfig,
                        onZoomChanged = callbacks.onZoomChanged,
                        onTap = { _, _ -> callbacks.onTap() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is ComicReaderSlot.DualPageSpread -> {
                    TiledComicViewport(
                        file = slot.leftFile,
                        pageNumber = slot.primaryPageIndex + 1,
                        analysisCache = analysisCache,
                        config = viewportConfig,
                        onZoomChanged = callbacks.onZoomChanged,
                        onTap = { _, _ -> callbacks.onTap() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is ComicReaderSlot.ChapterTransitionPage -> {
                    ChapterTransitionPageContent(
                        slot = slot,
                        onContinueToNextIssue = { callbacks.onAdvanceToNextIssue(slot.nextIssue) },
                        onReturnToPreviousPage = onReturnToLastPage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun WebtoonQuickScrubber(
    currentPage: Int,
    totalPages: Int,
    onSeekToPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = WEBTOON_SCRUBBER_ALPHA),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CFSpacing.md, vertical = CFSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm)
        ) {
            Text(
                text = "${currentPage + 1} / $totalPages",
                style = MaterialTheme.typography.labelMedium
            )
            Slider(
                value = currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0)).toFloat(),
                onValueChange = { value -> onSeekToPage(value.toInt()) },
                valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                modifier = Modifier.weight(1f)
            )
        }
    }
}
