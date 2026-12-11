@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import com.universalmedialibrary.ui.modern.components.CFEmptyState
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val PAGED_BEYOND_VIEWPORT_COUNT = 1

/**
 * Dedicated paginated comic viewer supporting LTR, RTL, and vertical paging.
 * Reverses swipe layout and tap navigation when ReadingDirection is RIGHT_TO_LEFT.
 * Releases off-screen page bitmaps on disposal to stay within memory limits.
 */
@Suppress("LongParameterList")
@Composable
fun PagedComicViewer(
    pages: List<File>,
    currentPage: Int,
    readingDirection: ReadingDirection,
    onPageChanged: (Int) -> Unit,
    onCenterTap: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (pages.isEmpty()) return

    val safeInitialPage = currentPage.coerceIn(0, pages.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitialPage, pageCount = { pages.size })
    val scope = rememberCoroutineScope()

    LaunchedEffect(currentPage, pages.size) {
        val target = currentPage.coerceIn(0, pages.lastIndex)
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(target)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled -> onPageChanged(settled) }
    }

    val navigateToPage: (Int) -> Unit = { target ->
        scope.launch {
            pagerState.animateScrollToPage(target.coerceIn(0, pages.lastIndex))
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        PagedNavigationBar(
            currentPage = pagerState.currentPage,
            totalPages = pages.size,
            readingDirection = readingDirection,
            onNavigateToPage = navigateToPage
        )

        PagedComicSurface(
            pages = pages,
            pagerState = pagerState,
            readingDirection = readingDirection,
            callbacks = PagedTapCallbacks(
                onNavigateToPage = navigateToPage,
                onCenterTap = onCenterTap
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun PagedNavigationBar(
    currentPage: Int,
    totalPages: Int,
    readingDirection: ReadingDirection,
    onNavigateToPage: (Int) -> Unit
) {
    val isRtl = readingDirection == ReadingDirection.RIGHT_TO_LEFT
    val leftEnabled = ComicViewerNavigation.isLeftActionEnabled(currentPage, totalPages, readingDirection)
    val rightEnabled = ComicViewerNavigation.isRightActionEnabled(currentPage, totalPages, readingDirection)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(CFSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                val target = ComicViewerNavigation.computeLeftActionPage(
                    currentPage = currentPage,
                    totalPages = totalPages,
                    readingDirection = readingDirection
                )
                onNavigateToPage(target)
            },
            enabled = leftEnabled
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                contentDescription = if (isRtl) "Next Page" else "Previous Page"
            )
        }

        Text(
            text = "${currentPage + 1} / $totalPages",
            style = MaterialTheme.typography.titleSmall
        )

        IconButton(
            onClick = {
                val target = ComicViewerNavigation.computeRightActionPage(
                    currentPage = currentPage,
                    totalPages = totalPages,
                    readingDirection = readingDirection
                )
                onNavigateToPage(target)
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

private data class PagedTapCallbacks(
    val onNavigateToPage: (Int) -> Unit,
    val onCenterTap: () -> Unit
)

@Composable
private fun PagedComicSurface(
    pages: List<File>,
    pagerState: PagerState,
    readingDirection: ReadingDirection,
    callbacks: PagedTapCallbacks,
    modifier: Modifier = Modifier
) {
    val tapModifier = modifier.pointerInput(readingDirection, pages.size) {
        detectTapGestures { offset ->
            val zone = ComicViewerNavigation.resolveTapZone(
                tapX = offset.x,
                tapY = offset.y,
                width = size.width.toFloat(),
                height = size.height.toFloat(),
                readingDirection = readingDirection
            )
            when (zone) {
                TapZoneAction.LEFT_OR_PREV -> {
                    val target = ComicViewerNavigation.computeLeftActionPage(
                        currentPage = pagerState.currentPage,
                        totalPages = pages.size,
                        readingDirection = readingDirection
                    )
                    if (target != pagerState.currentPage) callbacks.onNavigateToPage(target)
                }
                TapZoneAction.RIGHT_OR_NEXT -> {
                    val target = ComicViewerNavigation.computeRightActionPage(
                        currentPage = pagerState.currentPage,
                        totalPages = pages.size,
                        readingDirection = readingDirection
                    )
                    if (target != pagerState.currentPage) callbacks.onNavigateToPage(target)
                }
                TapZoneAction.CENTER_TOGGLE -> callbacks.onCenterTap()
            }
        }
    }

    if (readingDirection == ReadingDirection.VERTICAL) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = PAGED_BEYOND_VIEWPORT_COUNT,
            modifier = tapModifier
        ) { page ->
            PagedComicPageItem(file = pages[page], pageNumber = page + 1)
        }
    } else {
        HorizontalPager(
            state = pagerState,
            reverseLayout = readingDirection == ReadingDirection.RIGHT_TO_LEFT,
            beyondViewportPageCount = PAGED_BEYOND_VIEWPORT_COUNT,
            modifier = tapModifier
        ) { page ->
            PagedComicPageItem(file = pages[page], pageNumber = page + 1)
        }
    }
}

@Composable
private fun PagedComicPageItem(
    file: File,
    pageNumber: Int
) {
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(file) { mutableStateOf(true) }
    var retryCounter by remember(file) { mutableIntStateOf(0) }

    LaunchedEffect(file, retryCounter) {
        isLoading = true
        val decoded = withContext(Dispatchers.IO) {
            ComicViewerNavigation.decodeSampledBitmap(file)
        }
        val previous = bitmap
        bitmap = decoded
        if (previous != null && previous !== decoded && !previous.isRecycled) {
            previous.recycle()
        }
        isLoading = false
    }

    DisposableEffect(file) {
        onDispose {
            bitmap?.let { current ->
                if (!current.isRecycled) {
                    current.recycle()
                }
            }
            bitmap = null
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val loadedBitmap = bitmap
        when {
            loadedBitmap != null && !loadedBitmap.isRecycled -> {
                Image(
                    bitmap = loadedBitmap.asImageBitmap(),
                    contentDescription = "Comic Page $pageNumber",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            isLoading -> {
                CircularProgressIndicator()
            }
            else -> {
                CFEmptyState(
                    icon = Icons.Default.Error,
                    title = "Failed to Load Page",
                    body = "Page $pageNumber could not be decoded.",
                    actionLabel = "Retry",
                    onAction = { retryCounter += 1 }
                )
            }
        }
    }
}
