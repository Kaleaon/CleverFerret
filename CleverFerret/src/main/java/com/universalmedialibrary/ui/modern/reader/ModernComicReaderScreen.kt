package com.universalmedialibrary.ui.modern.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import com.universalmedialibrary.ui.media.components.MediaPosterCardSkeleton
import com.universalmedialibrary.ui.modern.components.CFEmptyState
import com.universalmedialibrary.ui.modern.components.CFMetalButton
import com.universalmedialibrary.ui.modern.components.CFTopBar
import com.universalmedialibrary.ui.modern.domain.ModernUiState
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderViewModel
import com.universalmedialibrary.ui.reader.UnifiedReaderScaffold
import com.universalmedialibrary.ui.settings.SettingsViewModel
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

private const val DEFAULT_MAX_BITMAP_DIMENSION = 2048
private const val TRANSLATION_OVERLAY_ALPHA = 0.85f
private const val TRANSLATION_OVERLAY_PADDING_DP = 6
private const val LOADING_SKELETON_WIDTH_DP = 160

internal enum class TapZone {
    LEFT,
    CENTER,
    RIGHT
}

internal enum class HorizontalSwipeDirection {
    LEFT,
    RIGHT
}

internal object ComicReaderNavigation {
    const val LEFT_TAP_ZONE_FRACTION = 0.35f
    const val RIGHT_TAP_ZONE_FRACTION = 0.65f
    const val SWIPE_THRESHOLD_PX = 60f

    fun isRtl(direction: ReadingDirection): Boolean =
        direction == ReadingDirection.RIGHT_TO_LEFT

    fun isWebtoonMode(mode: ReadingMode, direction: ReadingDirection): Boolean =
        mode == ReadingMode.WEBTOON || direction == ReadingDirection.VERTICAL

    fun nextPageIndex(currentIndex: Int, totalPages: Int, isRtl: Boolean): Int {
        if (totalPages <= 0) return 0
        val clamped = currentIndex.coerceIn(0, totalPages - 1)
        return if (isRtl) {
            (clamped - 1).coerceAtLeast(0)
        } else {
            (clamped + 1).coerceAtMost(totalPages - 1)
        }
    }

    fun previousPageIndex(currentIndex: Int, totalPages: Int, isRtl: Boolean): Int {
        if (totalPages <= 0) return 0
        val clamped = currentIndex.coerceIn(0, totalPages - 1)
        return if (isRtl) {
            (clamped + 1).coerceAtMost(totalPages - 1)
        } else {
            (clamped - 1).coerceAtLeast(0)
        }
    }

    fun canGoNext(currentIndex: Int, totalPages: Int, isRtl: Boolean): Boolean {
        if (totalPages <= 0) return false
        return if (isRtl) currentIndex > 0 else currentIndex < totalPages - 1
    }

    fun canGoPrevious(currentIndex: Int, totalPages: Int, isRtl: Boolean): Boolean {
        if (totalPages <= 0) return false
        return if (isRtl) currentIndex < totalPages - 1 else currentIndex > 0
    }

    fun resolveTapZone(tapX: Float, viewportWidth: Float): TapZone {
        if (viewportWidth <= 0f) return TapZone.CENTER
        return when {
            tapX < viewportWidth * LEFT_TAP_ZONE_FRACTION -> TapZone.LEFT
            tapX > viewportWidth * RIGHT_TAP_ZONE_FRACTION -> TapZone.RIGHT
            else -> TapZone.CENTER
        }
    }

    fun pageIndexAfterTap(
        currentIndex: Int,
        totalPages: Int,
        tapZone: TapZone,
        isRtl: Boolean
    ): Int = when (tapZone) {
        TapZone.LEFT -> if (isRtl) {
            nextPageIndex(currentIndex, totalPages, isRtl = true)
        } else {
            previousPageIndex(currentIndex, totalPages, isRtl = false)
        }
        TapZone.RIGHT -> if (isRtl) {
            previousPageIndex(currentIndex, totalPages, isRtl = true)
        } else {
            nextPageIndex(currentIndex, totalPages, isRtl = false)
        }
        TapZone.CENTER -> currentIndex
    }

    fun pageIndexAfterSwipe(
        currentIndex: Int,
        totalPages: Int,
        swipeDirection: HorizontalSwipeDirection,
        isRtl: Boolean
    ): Int = when (swipeDirection) {
        HorizontalSwipeDirection.LEFT -> if (isRtl) {
            previousPageIndex(currentIndex, totalPages, isRtl = true)
        } else {
            nextPageIndex(currentIndex, totalPages, isRtl = false)
        }
        HorizontalSwipeDirection.RIGHT -> if (isRtl) {
            nextPageIndex(currentIndex, totalPages, isRtl = true)
        } else {
            previousPageIndex(currentIndex, totalPages, isRtl = false)
        }
    }
}

private data class ExtractedComic(
    val imageFiles: List<File> = emptyList(),
    val cleanupDir: File? = null
)

@OptIn(ExperimentalMaterial3Api::class)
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
    val uri = remember(uriString) { Uri.parse(uriString) }
    val extension = remember(fileName) { fileName.substringAfterLast('.', "").lowercase() }

    val readerUiState by comicReaderViewModel.uiState.collectAsStateWithLifecycle()
    val apiSettings by settingsViewModel.apiSettings.collectAsStateWithLifecycle()
    val isRtl = ComicReaderNavigation.isRtl(readerUiState.readingDirection)
    val isWebtoon = ComicReaderNavigation.isWebtoonMode(
        mode = readerUiState.readingMode,
        direction = readerUiState.readingDirection
    )

    var extractedComic by remember { mutableStateOf(ExtractedComic()) }
    var pageIndex by rememberSaveable(uriString) { mutableIntStateOf(0) }
    var isSessionRestored by rememberSaveable(uriString) { mutableStateOf(false) }
    var currentBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var translationsJson by remember { mutableStateOf<String?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var retryCounter by remember { mutableIntStateOf(0) }

    var uiState by remember { mutableStateOf<ModernUiState<List<File>>>(ModernUiState.Loading) }

    DisposableEffect(Unit) {
        onDispose {
            currentBitmap?.recycle()
            currentBitmap = null
            extractedComic.cleanupDir?.deleteRecursively()
        }
    }

    LaunchedEffect(uriString) {
        uiState = ModernUiState.Loading
        val comicId = uriString.hashCode().toLong()
        comicReaderViewModel.loadComic(context, uriString, comicId)

        withContext(Dispatchers.IO) {
            try {
                val extracted = when (extension) {
                    "cbz", "zip" -> extractCbzImages(context, uri)
                    "cbr", "rar" -> extractCbrImages(context, uri)
                    else -> ExtractedComic()
                }
                val previousDir = extractedComic.cleanupDir
                extractedComic = extracted
                if (previousDir != null && previousDir != extracted.cleanupDir) {
                    previousDir.deleteRecursively()
                }
                if (extracted.imageFiles.isEmpty()) {
                    uiState = ModernUiState.Empty
                } else {
                    comicReaderViewModel.syncPageCount(extracted.imageFiles.size)
                    pageIndex = pageIndex.coerceIn(0, extracted.imageFiles.lastIndex)
                    uiState = ModernUiState.Success(extracted.imageFiles)
                }
            } catch (e: Exception) {
                Log.w("ModernComicReader", "Failed to extract comic images", e)
                uiState = ModernUiState.Error(e.message ?: "Failed to extract comic archive")
            }
        }
    }

    LaunchedEffect(readerUiState.readingSession, extractedComic) {
        val session = readerUiState.readingSession
        if (!isSessionRestored && session != null && extractedComic.imageFiles.isNotEmpty()) {
            pageIndex = session.currentPage.coerceIn(0, extractedComic.imageFiles.lastIndex)
            isSessionRestored = true
        }
    }

    LaunchedEffect(pageIndex, extractedComic, isWebtoon, isSessionRestored, retryCounter) {
        val pages = extractedComic.imageFiles
        if (pages.isEmpty()) return@LaunchedEffect

        val validIndex = pageIndex.coerceIn(0, pages.lastIndex)
        if (validIndex != pageIndex) {
            pageIndex = validIndex
        }

        if (isWebtoon) {
            val previousBitmap = currentBitmap
            currentBitmap = null
            previousBitmap?.recycle()
        } else {
            val newBitmap = withContext(Dispatchers.IO) {
                loadBitmap(pages.getOrNull(validIndex))
            }
            val previousBitmap = currentBitmap
            currentBitmap = newBitmap
            if (previousBitmap != null && previousBitmap !== newBitmap) {
                previousBitmap.recycle()
            }
            if (isSessionRestored) {
                comicReaderViewModel.reportProgress(validIndex)
            }
        }
    }

    val files = (uiState as? ModernUiState.Success<List<File>>)?.data ?: emptyList()
    val goToNextPage = {
        if (files.isNotEmpty()) {
            pageIndex = ComicReaderNavigation.nextPageIndex(pageIndex, files.size, isRtl)
        }
    }
    val goToPreviousPage = {
        if (files.isNotEmpty()) {
            pageIndex = ComicReaderNavigation.previousPageIndex(pageIndex, files.size, isRtl)
        }
    }

    UnifiedReaderScaffold(
        isModalOrSearchActive = showSettingsSheet,
        onNextPage = goToNextPage,
        onPreviousPage = goToPreviousPage,
        topBar = {
            CFTopBar(
                title = fileName,
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Reading Settings"
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (val state = uiState) {
                is ModernUiState.Loading -> ComicLoadingState()
                is ModernUiState.Empty -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CFEmptyState(
                            icon = Icons.Default.Warning,
                            title = "Unable to Read Comic",
                            body = "No supported image pages found in '$fileName'.",
                            actionLabel = if (onPickFile != null) "Select File" else "Go Back",
                            onAction = { onPickFile?.invoke() ?: onBack() }
                        )
                    }
                }
                is ModernUiState.Error -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CFEmptyState(
                            icon = Icons.Default.Warning,
                            title = "Failed to Read Comic",
                            body = state.message,
                            actionLabel = if (onPickFile != null) "Select File" else "Go Back",
                            onAction = { onPickFile?.invoke() ?: onBack() }
                        )
                    }
                }
                is ModernUiState.Success -> {
                    if (isWebtoon) {
                        ComicWebtoonContent(
                            files = state.data,
                            currentPageIndex = pageIndex,
                            isSessionRestored = isSessionRestored,
                            onPageVisible = { visibleIndex ->
                                pageIndex = visibleIndex
                                comicReaderViewModel.reportProgress(visibleIndex)
                            }
                        )
                    } else {
                        ComicPageByPageContent(
                            state = ComicPageViewState(
                                totalPages = state.data.size,
                                pageIndex = pageIndex,
                                isRtl = isRtl,
                                currentBitmap = currentBitmap,
                                translationEnabled = apiSettings.comicApis.geminiBubbleTranslationEnabled,
                                hasTranslations = translationsJson != null
                            ),
                            onPageSelected = { pageIndex = it },
                            onRetryDecode = { retryCounter += 1 },
                            onTranslatePage = {
                                currentBitmap?.let {
                                    scope.launch {
                                        Log.d("ModernComicReader", "Translation feature requested")
                                        translationsJson = null
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        ComicReaderSettingsSheet(
            readingDirection = readerUiState.readingDirection,
            readingMode = readerUiState.readingMode,
            onDirectionSelected = { direction ->
                comicReaderViewModel.setReadingDirection(direction)
            },
            onModeSelected = { mode ->
                if (mode == ReadingMode.PAGE_BY_PAGE &&
                    readerUiState.readingDirection == ReadingDirection.VERTICAL
                ) {
                    comicReaderViewModel.setReadingDirection(ReadingDirection.LEFT_TO_RIGHT)
                }
                comicReaderViewModel.setReadingMode(mode)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

private data class ComicPageViewState(
    val totalPages: Int,
    val pageIndex: Int,
    val isRtl: Boolean,
    val currentBitmap: Bitmap?,
    val translationEnabled: Boolean,
    val hasTranslations: Boolean
)

@Suppress("FunctionNaming")
@Composable
private fun ComicLoadingState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            MediaPosterCardSkeleton(width = LOADING_SKELETON_WIDTH_DP.dp)
            Text(
                text = "Extracting comic pages...",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CircularProgressIndicator()
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun ColumnScope.ComicPageByPageContent(
    state: ComicPageViewState,
    onPageSelected: (Int) -> Unit,
    onRetryDecode: () -> Unit,
    onTranslatePage: () -> Unit
) {
    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    val canGoPrev = ComicReaderNavigation.canGoPrevious(state.pageIndex, state.totalPages, state.isRtl)
    val canGoNext = ComicReaderNavigation.canGoNext(state.pageIndex, state.totalPages, state.isRtl)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(CFSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                onPageSelected(
                    ComicReaderNavigation.previousPageIndex(state.pageIndex, state.totalPages, state.isRtl)
                )
            },
            enabled = canGoPrev
        ) {
            Icon(
                Icons.AutoMirrored.Filled.NavigateBefore,
                contentDescription = "Previous Page"
            )
        }

        Text(
            text = "${state.pageIndex + 1} / ${state.totalPages}",
            style = MaterialTheme.typography.titleSmall
        )

        IconButton(
            onClick = {
                onPageSelected(
                    ComicReaderNavigation.nextPageIndex(state.pageIndex, state.totalPages, state.isRtl)
                )
            },
            enabled = canGoNext
        ) {
            Icon(
                Icons.AutoMirrored.Filled.NavigateNext,
                contentDescription = "Next Page"
            )
        }
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .pointerInput(state.isRtl, state.pageIndex, state.totalPages) {
                detectTapGestures { offset ->
                    val zone = ComicReaderNavigation.resolveTapZone(offset.x, size.width.toFloat())
                    val nextIndex = ComicReaderNavigation.pageIndexAfterTap(
                        currentIndex = state.pageIndex,
                        totalPages = state.totalPages,
                        tapZone = zone,
                        isRtl = state.isRtl
                    )
                    if (nextIndex != state.pageIndex) {
                        onPageSelected(nextIndex)
                    }
                }
            }
            .pointerInput(state.isRtl, state.pageIndex, state.totalPages) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val swipeDirection = when {
                            dragAccumulator < -ComicReaderNavigation.SWIPE_THRESHOLD_PX ->
                                HorizontalSwipeDirection.LEFT
                            dragAccumulator > ComicReaderNavigation.SWIPE_THRESHOLD_PX ->
                                HorizontalSwipeDirection.RIGHT
                            else -> null
                        }
                        dragAccumulator = 0f
                        if (swipeDirection != null) {
                            val nextIndex = ComicReaderNavigation.pageIndexAfterSwipe(
                                currentIndex = state.pageIndex,
                                totalPages = state.totalPages,
                                swipeDirection = swipeDirection,
                                isRtl = state.isRtl
                            )
                            if (nextIndex != state.pageIndex) {
                                onPageSelected(nextIndex)
                            }
                        }
                    },
                    onDragCancel = { dragAccumulator = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        dragAccumulator += dragAmount
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val bitmap = state.currentBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Comic Page ${state.pageIndex + 1}"
            )
            if (state.translationEnabled && state.hasTranslations) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = TRANSLATION_OVERLAY_ALPHA)
                ) {
                    Text(
                        text = "Translations Available",
                        modifier = Modifier.padding(TRANSLATION_OVERLAY_PADDING_DP.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            CFEmptyState(
                icon = Icons.Default.Error,
                title = "Failed to Load Page",
                body = "Page ${state.pageIndex + 1} could not be decoded.",
                actionLabel = "Retry",
                onAction = onRetryDecode
            )
        }
    }

    if (state.translationEnabled) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CFSpacing.md),
            horizontalArrangement = Arrangement.End
        ) {
            CFMetalButton(
                text = "Translate Page",
                onClick = onTranslatePage
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ComicWebtoonContent(
    files: List<File>,
    currentPageIndex: Int,
    isSessionRestored: Boolean,
    onPageVisible: (Int) -> Unit
) {
    val context = LocalContext.current
    val initialIndex = currentPageIndex.coerceIn(0, (files.size - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)

    LaunchedEffect(listState, isSessionRestored, files.size) {
        if (!isSessionRestored || files.isEmpty()) return@LaunchedEffect
        val targetIndex = currentPageIndex.coerceIn(0, files.lastIndex)
        if (listState.firstVisibleItemIndex != targetIndex) {
            listState.scrollToItem(targetIndex)
        }
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { visibleIndex ->
                if (visibleIndex in files.indices) {
                    onPageVisible(visibleIndex)
                }
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(
            items = files,
            key = { index, file -> "${index}_${file.name}" }
        ) { pageIdx, file ->
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(file)
                    .crossfade(true)
                    .build(),
                contentDescription = "Comic page ${pageIdx + 1}",
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(),
                contentScale = ContentScale.FillWidth
            )
        }
    }
}

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComicReaderSettingsSheet(
    readingDirection: ReadingDirection,
    readingMode: ReadingMode,
    onDirectionSelected: (ReadingDirection) -> Unit,
    onModeSelected: (ReadingMode) -> Unit,
    onDismiss: () -> Unit
) {
    val isWebtoonSelected = ComicReaderNavigation.isWebtoonMode(readingMode, readingDirection)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(text = "Reading Settings", style = MaterialTheme.typography.titleLarge)
            Text(text = "Reading Direction", style = MaterialTheme.typography.titleMedium)
            ReadingDirectionChipRow(readingDirection, onDirectionSelected)
            Text(text = "Reading Mode", style = MaterialTheme.typography.titleMedium)
            ReadingModeChipRow(isWebtoonSelected, onModeSelected)
            Spacer(modifier = Modifier.height(CFSpacing.sm))
            CFMetalButton(
                text = "Done",
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ReadingDirectionChipRow(
    readingDirection: ReadingDirection,
    onDirectionSelected: (ReadingDirection) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
        modifier = Modifier.fillMaxWidth()
    ) {
        FilterChip(
            selected = readingDirection == ReadingDirection.LEFT_TO_RIGHT,
            onClick = { onDirectionSelected(ReadingDirection.LEFT_TO_RIGHT) },
            label = { Text("Left to Right") }
        )
        FilterChip(
            selected = readingDirection == ReadingDirection.RIGHT_TO_LEFT,
            onClick = { onDirectionSelected(ReadingDirection.RIGHT_TO_LEFT) },
            label = { Text("Right to Left") }
        )
        FilterChip(
            selected = readingDirection == ReadingDirection.VERTICAL,
            onClick = { onDirectionSelected(ReadingDirection.VERTICAL) },
            label = { Text("Vertical") }
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ReadingModeChipRow(
    isWebtoonSelected: Boolean,
    onModeSelected: (ReadingMode) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
        modifier = Modifier.fillMaxWidth()
    ) {
        FilterChip(
            selected = !isWebtoonSelected,
            onClick = { onModeSelected(ReadingMode.PAGE_BY_PAGE) },
            label = { Text("Page by Page") }
        )
        FilterChip(
            selected = isWebtoonSelected,
            onClick = { onModeSelected(ReadingMode.WEBTOON) },
            label = { Text("Webtoon") }
        )
    }
}

private fun extractCbzImages(context: Context, uri: Uri): ExtractedComic {
    val tmp = copyToTempFile(context, uri, ".cbz")
    val outDir = File(context.cacheDir, "cbz_${tmp.nameWithoutExtension}").apply { mkdirs() }
    val outFiles = mutableListOf<File>()
    ZipFile(tmp).use { zip ->
        val entries = zip.entries().toList().filter {
            !it.isDirectory && it.name.matches(Regex(".*\\.(png|jpe?g|webp|bmp)", RegexOption.IGNORE_CASE))
        }
        entries.sortedBy { it.name }.forEach { e ->
            val out = File(outDir, File(e.name).name)
            zip.getInputStream(e).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
            outFiles.add(out)
        }
    }
    return ExtractedComic(outFiles, outDir)
}

private fun extractCbrImages(context: Context, uri: Uri): ExtractedComic {
    val tmp = copyToTempFile(context, uri, ".cbr")
    val outDir = File(context.cacheDir, "cbr_${tmp.nameWithoutExtension}").apply { mkdirs() }
    val outFiles = mutableListOf<File>()
    Archive(tmp).use { archive ->
        val headers: List<FileHeader> = archive.fileHeaders
        headers.filter {
            !it.isDirectory && it.fileNameString.matches(Regex(".*\\.(png|jpe?g|webp|bmp)", RegexOption.IGNORE_CASE))
        }
            .sortedBy { it.fileNameString }
            .forEach { h ->
                val out = File(outDir, File(h.fileNameString).name)
                FileOutputStream(out).use { fos -> archive.extractFile(h, fos) }
                outFiles.add(out)
            }
    }
    return ExtractedComic(outFiles, outDir)
}

private fun copyToTempFile(context: Context, uri: Uri, suffix: String): File {
    val input = if (uri.scheme.isNullOrBlank()) {
        File(uri.path ?: uri.toString()).inputStream()
    } else {
        context.contentResolver.openInputStream(uri)
    } ?: throw IllegalArgumentException("No stream")
    val tmp = File.createTempFile("cf_tmp_", suffix, context.cacheDir)
    input.use { stream ->
        FileOutputStream(tmp).use { out -> stream.copyTo(out) }
    }
    return tmp
}

private fun loadBitmap(
    file: File?,
    maxWidth: Int = DEFAULT_MAX_BITMAP_DIMENSION,
    maxHeight: Int = DEFAULT_MAX_BITMAP_DIMENSION
): Bitmap? {
    return try {
        file?.let {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(it.absolutePath, options)
            options.inSampleSize = calculateInSampleSize(options, maxWidth, maxHeight)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(it.absolutePath, options)
        }
    } catch (e: Exception) {
        Log.w("ModernComicReader", "Failed to load bitmap", e)
        null
    }
}

private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
    val height = options.outHeight
    val width = options.outWidth
    var inSampleSize = 1

    if (height > reqHeight || width > reqWidth) {
        val halfHeight = height / 2
        val halfWidth = width / 2

        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
    }
    return inSampleSize
}
