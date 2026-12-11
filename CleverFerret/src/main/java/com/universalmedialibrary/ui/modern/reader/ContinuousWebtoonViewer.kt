@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File

private const val WEBTOON_PRELOAD_AHEAD_COUNT = 3
private const val WEBTOON_SCRUBBER_ALPHA = 0.88f

/**
 * Dedicated continuous vertical webtoon viewer with zero inter-page gaps.
 * Uses Coil for full-width image rendering and adjacent page preloading.
 * Reports visible page progress during scrolling and on disposal.
 */
@Composable
fun ContinuousWebtoonViewer(
    pages: List<File>,
    initialPage: Int,
    onVisiblePageChanged: (Int) -> Unit,
    onTap: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (pages.isEmpty()) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safeInitialPage = initialPage.coerceIn(0, pages.lastIndex)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitialPage)
    var currentVisiblePage by remember { mutableIntStateOf(safeInitialPage) }

    LaunchedEffect(listState, pages) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { visibleIndex ->
                val clamped = visibleIndex.coerceIn(0, pages.lastIndex)
                currentVisiblePage = clamped
                onVisiblePageChanged(clamped)
                preloadAdjacentWebtoonPages(context, pages, clamped)
            }
    }

    DisposableEffect(listState, pages.size) {
        onDispose {
            val lastVisible = listState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex)
            onVisiblePageChanged(lastVisible)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        WebtoonPageStrip(
            pages = pages,
            listState = listState,
            context = context,
            onTap = onTap
        )

        if (pages.size > 1) {
            WebtoonQuickScrubber(
                currentPage = currentVisiblePage,
                totalPages = pages.size,
                onSeekToPage = { target ->
                    scope.launch {
                        listState.scrollToItem(target.coerceIn(0, pages.lastIndex))
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            )
        }
    }
}

@Composable
private fun WebtoonPageStrip(
    pages: List<File>,
    listState: LazyListState,
    context: Context,
    onTap: () -> Unit
) {
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(0.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTap() })
            }
    ) {
        itemsIndexed(
            items = pages,
            key = { index, file -> "${index}_${file.absolutePath}" }
        ) { index, pageFile ->
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(pageFile)
                    .crossfade(false)
                    .build(),
                contentDescription = "Webtoon Page ${index + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
            )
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
                value = currentPage.toFloat(),
                onValueChange = { value -> onSeekToPage(value.toInt()) },
                valueRange = 0f..(totalPages - 1).toFloat(),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun preloadAdjacentWebtoonPages(
    context: android.content.Context,
    pages: List<File>,
    visibleIndex: Int
) {
    val endIndex = (visibleIndex + WEBTOON_PRELOAD_AHEAD_COUNT).coerceAtMost(pages.lastIndex)
    for (index in (visibleIndex + 1)..endIndex) {
        val request = ImageRequest.Builder(context)
            .data(pages[index])
            .build()
        context.imageLoader.enqueue(request)
    }
}
