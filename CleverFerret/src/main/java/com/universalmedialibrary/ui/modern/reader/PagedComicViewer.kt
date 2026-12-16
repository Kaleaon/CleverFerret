@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderSlot
import com.universalmedialibrary.ui.reader.ComicSeriesIssue
import com.universalmedialibrary.ui.reader.ComicSeriesStreamController
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val PAGED_BEYOND_VIEWPORT_COUNT = 1

/**
 * Display and zoom configuration for [PagedComicViewer].
 */
data class PagedComicViewerConfig(
    val currentPage: Int,
    val totalPages: Int,
    val readingDirection: ReadingDirection,
    val borderCropMode: ComicBorderCropMode = ComicBorderCropMode.OFF,
    val doubleTapZoomScale: Float = 2.5f,
    val maxZoomScale: Float = 8.0f,
    val externalZoomTrigger: Int = 0,
    val requestedZoomScale: Float? = null
)

/**
 * Callbacks emitted by [PagedComicViewer].
 */
data class PagedComicViewerCallbacks(
    val onPageChanged: (Int) -> Unit,
    val onCenterTap: () -> Unit = {},
    val onZoomChanged: (Float) -> Unit = {},
    val onAdvanceToNextIssue: (ComicSeriesIssue) -> Unit = {}
)

/**
 * Paginated comic viewer supporting LTR, RTL, and vertical paging across virtual slots
 * (single pages, dual-page spreads, and full-bleed chapter transition pages),
 * backed by [TiledComicViewport] for crisp deep zoom and instant border cropping.
 */
@Composable
fun PagedComicViewer(
    slots: List<ComicReaderSlot>,
    analysisCache: ComicPageAnalysisCache,
    config: PagedComicViewerConfig,
    callbacks: PagedComicViewerCallbacks,
    modifier: Modifier = Modifier
) {
    if (slots.isEmpty()) return

    val targetSlotIndex = ComicSeriesStreamController.findSlotIndexForPage(slots, config.currentPage)
        .coerceIn(0, slots.lastIndex)
    val pagerState = rememberPagerState(initialPage = targetSlotIndex, pageCount = { slots.size })
    val scope = rememberCoroutineScope()

    LaunchedEffect(config.currentPage, slots.size) {
        val target = ComicSeriesStreamController.findSlotIndexForPage(slots, config.currentPage)
            .coerceIn(0, slots.lastIndex)
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(target)
        }
    }

    LaunchedEffect(pagerState, slots) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settledSlotIndex ->
                val slot = slots.getOrNull(settledSlotIndex) ?: return@collect
                callbacks.onZoomChanged(1.0f)
                if (slot !is ComicReaderSlot.ChapterTransitionPage) {
                    val pageIdx = ComicSeriesStreamController.primaryPageIndexForSlot(slot, config.totalPages)
                    callbacks.onPageChanged(pageIdx)
                }
            }
    }

    val navigateToSlot: (Int) -> Unit = { target ->
        scope.launch {
            pagerState.animateScrollToPage(target.coerceIn(0, slots.lastIndex))
        }
    }

    val activeSlot = slots.getOrNull(pagerState.currentPage)
    val displayPageNumber = when (activeSlot) {
        is ComicReaderSlot.SinglePage -> "${activeSlot.pageIndex + 1} / ${config.totalPages}"
        is ComicReaderSlot.DualPageSpread ->
            "${activeSlot.primaryPageIndex + 1}-${activeSlot.secondaryPageIndex + 1} / ${config.totalPages}"
        is ComicReaderSlot.ChapterTransitionPage -> "${config.totalPages} / ${config.totalPages}"
        null -> "1 / ${config.totalPages.coerceAtLeast(1)}"
    }

    Column(modifier = modifier.fillMaxSize()) {
        PagedNavigationBar(
            currentSlotIndex = pagerState.currentPage,
            totalSlots = slots.size,
            pageLabel = displayPageNumber,
            readingDirection = config.readingDirection,
            onNavigateToSlot = navigateToSlot
        )

        PagedComicSurface(
            slots = slots,
            pagerState = pagerState,
            analysisCache = analysisCache,
            config = config,
            callbacks = callbacks,
            onNavigateToSlot = navigateToSlot,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun PagedNavigationBar(
    currentSlotIndex: Int,
    totalSlots: Int,
    pageLabel: String,
    readingDirection: ReadingDirection,
    onNavigateToSlot: (Int) -> Unit
) {
    val isRtl = readingDirection == ReadingDirection.RIGHT_TO_LEFT
    val leftEnabled = ComicViewerNavigation.isLeftActionEnabled(currentSlotIndex, totalSlots, readingDirection)
    val rightEnabled = ComicViewerNavigation.isRightActionEnabled(currentSlotIndex, totalSlots, readingDirection)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CFSpacing.sm, vertical = CFSpacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                val target = ComicViewerNavigation.computeLeftActionPage(
                    currentPage = currentSlotIndex,
                    totalPages = totalSlots,
                    readingDirection = readingDirection
                )
                onNavigateToSlot(target)
            },
            enabled = leftEnabled
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                contentDescription = if (isRtl) "Next Page" else "Previous Page"
            )
        }

        Text(
            text = pageLabel,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        IconButton(
            onClick = {
                val target = ComicViewerNavigation.computeRightActionPage(
                    currentPage = currentSlotIndex,
                    totalPages = totalSlots,
                    readingDirection = readingDirection
                )
                onNavigateToSlot(target)
            },
            enabled = rightEnabled
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                contentDescription = if (isRtl) "Previous Page" else "Next Page"
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun PagedComicSurface(
    slots: List<ComicReaderSlot>,
    pagerState: PagerState,
    analysisCache: ComicPageAnalysisCache,
    config: PagedComicViewerConfig,
    callbacks: PagedComicViewerCallbacks,
    onNavigateToSlot: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val handleTap: (Offset, IntSize) -> Unit = { offset, size ->
        handlePagedTapZone(
            offset = offset,
            size = size,
            pagerState = pagerState,
            slots = slots,
            readingDirection = config.readingDirection,
            onNavigateToSlot = onNavigateToSlot,
            callbacks = callbacks
        )
    }

    val viewportConfig = TiledViewportConfig(
        borderCropMode = config.borderCropMode,
        doubleTapZoomScale = config.doubleTapZoomScale,
        maxZoomScale = config.maxZoomScale,
        isVerticalParent = config.readingDirection == ReadingDirection.VERTICAL,
        fitWidth = false,
        externalZoomTrigger = config.externalZoomTrigger,
        requestedZoomScale = config.requestedZoomScale
    )

    if (config.readingDirection == ReadingDirection.VERTICAL) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = PAGED_BEYOND_VIEWPORT_COUNT,
            key = { index -> slots[index].slotId },
            modifier = modifier
        ) { slotIndex ->
            PagedComicSlotItem(
                slot = slots[slotIndex],
                analysisCache = analysisCache,
                viewportConfig = viewportConfig,
                onZoomChanged = callbacks.onZoomChanged,
                onTap = handleTap,
                onContinueNext = callbacks.onAdvanceToNextIssue,
                onReturnPrevious = { onNavigateToSlot((slotIndex - 1).coerceAtLeast(0)) }
            )
        }
    } else {
        HorizontalPager(
            state = pagerState,
            reverseLayout = config.readingDirection == ReadingDirection.RIGHT_TO_LEFT,
            beyondViewportPageCount = PAGED_BEYOND_VIEWPORT_COUNT,
            key = { index -> slots[index].slotId },
            modifier = modifier
        ) { slotIndex ->
            PagedComicSlotItem(
                slot = slots[slotIndex],
                analysisCache = analysisCache,
                viewportConfig = viewportConfig,
                onZoomChanged = callbacks.onZoomChanged,
                onTap = handleTap,
                onContinueNext = callbacks.onAdvanceToNextIssue,
                onReturnPrevious = { onNavigateToSlot((slotIndex - 1).coerceAtLeast(0)) }
            )
        }
    }
}

@Suppress("LongParameterList")
private fun handlePagedTapZone(
    offset: Offset,
    size: IntSize,
    pagerState: PagerState,
    slots: List<ComicReaderSlot>,
    readingDirection: ReadingDirection,
    onNavigateToSlot: (Int) -> Unit,
    callbacks: PagedComicViewerCallbacks
) {
    val zone = ComicViewerNavigation.resolveTapZone(
        tapX = offset.x,
        tapY = offset.y,
        width = size.width.toFloat(),
        height = size.height.toFloat(),
        readingDirection = readingDirection
    )
    val currentSlot = slots.getOrNull(pagerState.currentPage)
    val isRtl = readingDirection == ReadingDirection.RIGHT_TO_LEFT
    val isAdvancingAction = (zone == TapZoneAction.RIGHT_OR_NEXT && !isRtl) ||
        (zone == TapZoneAction.LEFT_OR_PREV && isRtl)

    if (currentSlot is ComicReaderSlot.ChapterTransitionPage && isAdvancingAction) {
        callbacks.onAdvanceToNextIssue(currentSlot.nextIssue)
        return
    }

    when (zone) {
        TapZoneAction.LEFT_OR_PREV -> {
            val target = ComicViewerNavigation.computeLeftActionPage(
                currentPage = pagerState.currentPage,
                totalPages = slots.size,
                readingDirection = readingDirection
            )
            if (target != pagerState.currentPage) onNavigateToSlot(target)
        }
        TapZoneAction.RIGHT_OR_NEXT -> {
            val target = ComicViewerNavigation.computeRightActionPage(
                currentPage = pagerState.currentPage,
                totalPages = slots.size,
                readingDirection = readingDirection
            )
            if (target != pagerState.currentPage) onNavigateToSlot(target)
        }
        TapZoneAction.CENTER_TOGGLE -> callbacks.onCenterTap()
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun PagedComicSlotItem(
    slot: ComicReaderSlot,
    analysisCache: ComicPageAnalysisCache,
    viewportConfig: TiledViewportConfig,
    onZoomChanged: (Float) -> Unit,
    onTap: (Offset, IntSize) -> Unit,
    onContinueNext: (ComicSeriesIssue) -> Unit,
    onReturnPrevious: () -> Unit
) {
    when (slot) {
        is ComicReaderSlot.SinglePage -> {
            TiledComicViewport(
                file = slot.file,
                pageNumber = slot.pageIndex + 1,
                analysisCache = analysisCache,
                config = viewportConfig,
                onZoomChanged = onZoomChanged,
                onTap = onTap,
                modifier = Modifier.fillMaxSize()
            )
        }
        is ComicReaderSlot.DualPageSpread -> {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    TiledComicViewport(
                        file = slot.leftFile,
                        pageNumber = slot.primaryPageIndex + 1,
                        analysisCache = analysisCache,
                        config = viewportConfig,
                        onZoomChanged = onZoomChanged,
                        onTap = onTap,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    TiledComicViewport(
                        file = slot.rightFile,
                        pageNumber = slot.secondaryPageIndex + 1,
                        analysisCache = analysisCache,
                        config = viewportConfig,
                        onZoomChanged = onZoomChanged,
                        onTap = onTap,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        is ComicReaderSlot.ChapterTransitionPage -> {
            ChapterTransitionPageContent(
                slot = slot,
                onContinueToNextIssue = { onContinueNext(slot.nextIssue) },
                onReturnToPreviousPage = onReturnPrevious,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
