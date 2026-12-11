@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import com.universalmedialibrary.ui.media.components.MediaPosterCardSkeleton
import com.universalmedialibrary.ui.modern.components.CFEmptyState
import com.universalmedialibrary.ui.modern.components.CFMetalButton
import com.universalmedialibrary.ui.modern.components.CFTopBar
import com.universalmedialibrary.ui.modern.domain.ModernUiState
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderUiState
import com.universalmedialibrary.ui.reader.ComicReaderViewModel
import com.universalmedialibrary.ui.reader.UnifiedReaderScaffold
import com.universalmedialibrary.ui.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlin.math.abs

private const val COMIC_READER_TAG = "ModernComicReader"
private const val SKELETON_CARD_WIDTH_DP = 160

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
    val comicId = remember(uriString) { deriveStableComicId(uriString) }

    val readerState by comicReaderViewModel.uiState.collectAsStateWithLifecycle()
    val defaultPrefs by comicReaderViewModel.defaultComicPreferences.collectAsStateWithLifecycle()
    val apiSettings by settingsViewModel.apiSettings.collectAsStateWithLifecycle()

    var extractedComic by remember { mutableStateOf(ExtractedComic()) }
    var savedPageIndex by rememberSaveable(uriString) { mutableIntStateOf(0) }
    var extractionState by remember { mutableStateOf<ModernUiState<List<File>>>(ModernUiState.Loading) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            extractedComic.cleanupDir?.deleteRecursively()
        }
    }

    LaunchedEffect(uri) {
        extractionState = ModernUiState.Loading
        val result = extractComicArchive(context, uri, extension)
        val previousDir = extractedComic.cleanupDir
        extractedComic = result.extracted
        if (previousDir != null && previousDir != result.extracted.cleanupDir) {
            previousDir.deleteRecursively()
        }
        extractionState = result.state
        if (result.extracted.imageFiles.isNotEmpty()) {
            comicReaderViewModel.initializeSessionForExtractedPages(
                comicId = comicId,
                comicPath = uriString,
                comicTitle = fileName,
                pagePaths = result.extracted.imageFiles.map { it.absolutePath }
            )
        }
    }

    LaunchedEffect(readerState.isSessionRestored, readerState.currentPage) {
        if (readerState.isSessionRestored) {
            savedPageIndex = readerState.currentPage
        }
    }

    UnifiedReaderScaffold(
        isModalOrSearchActive = showSettingsSheet,
        onNextPage = { comicReaderViewModel.nextPage() },
        onPreviousPage = { comicReaderViewModel.previousPage() },
        topBar = {
            CFTopBar(
                title = fileName,
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Reader Settings"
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
            ModernComicReaderBody(
                extractionState = extractionState,
                readerState = readerState,
                activePageIndex = if (readerState.isSessionRestored) readerState.currentPage else savedPageIndex,
                fileName = fileName,
                onPageProgress = { page ->
                    savedPageIndex = page
                    if (readerState.isSessionRestored) {
                        comicReaderViewModel.reportProgress(page)
                    }
                },
                onFallbackAction = { onPickFile?.invoke() ?: onBack() },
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
    }

    if (showSettingsSheet) {
        ModernComicSettingsSheet(
            state = ComicSettingsSheetState(
                readingMode = readerState.readingMode,
                readingDirection = readerState.readingDirection,
                defaultPreferences = defaultPrefs
            ),
            onSelectModeAndDirection = { mode, direction ->
                comicReaderViewModel.setReadingMode(mode)
                comicReaderViewModel.setReadingDirection(direction)
            },
            onSaveAsDefault = { mode, direction ->
                comicReaderViewModel.saveComicPreferencesAsDefault(mode, direction)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun ModernComicReaderBody(
    extractionState: ModernUiState<List<File>>,
    readerState: ComicReaderUiState,
    activePageIndex: Int,
    fileName: String,
    onPageProgress: (Int) -> Unit,
    onFallbackAction: () -> Unit,
    hasPickFile: Boolean,
    modifier: Modifier = Modifier
) {
    when (extractionState) {
        is ModernUiState.Loading -> ComicLoadingState(modifier)
        is ModernUiState.Empty -> ComicEmptyOrErrorState(
            title = "Unable to Read Comic",
            body = "No supported image pages found in '$fileName'.",
            hasPickFile = hasPickFile,
            onAction = onFallbackAction,
            modifier = modifier
        )
        is ModernUiState.Error -> ComicEmptyOrErrorState(
            title = "Failed to Read Comic",
            body = extractionState.message,
            hasPickFile = hasPickFile,
            onAction = onFallbackAction,
            modifier = modifier
        )
        is ModernUiState.Success -> {
            val pages = extractionState.data
            when (ComicViewerNavigation.resolveViewerStrategy(readerState.readingMode)) {
                ComicViewerStrategy.WEBTOON -> {
                    ContinuousWebtoonViewer(
                        pages = pages,
                        initialPage = activePageIndex,
                        onVisiblePageChanged = onPageProgress,
                        modifier = modifier
                    )
                }
                ComicViewerStrategy.PAGED -> {
                    PagedComicViewer(
                        pages = pages,
                        currentPage = activePageIndex,
                        readingDirection = readerState.readingDirection,
                        onPageChanged = onPageProgress,
                        modifier = modifier
                    )
                }
            }
        }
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
            MediaPosterCardSkeleton(width = SKELETON_CARD_WIDTH_DP.dp)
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

private data class ExtractionOutcome(
    val extracted: ExtractedComic,
    val state: ModernUiState<List<File>>
)

private suspend fun extractComicArchive(
    context: Context,
    uri: Uri,
    extension: String
): ExtractionOutcome = withContext(Dispatchers.IO) {
    runCatching {
        val extracted = when (extension) {
            "cbz", "zip" -> extractCbzImages(context, uri)
            "cbr", "rar" -> extractCbrImages(context, uri)
            else -> ExtractedComic()
        }
        val state = if (extracted.imageFiles.isEmpty()) {
            ModernUiState.Empty
        } else {
            ModernUiState.Success(extracted.imageFiles)
        }
        ExtractionOutcome(extracted, state)
    }.getOrElse { error ->
        Log.w(COMIC_READER_TAG, "Failed to extract comic images", error)
        ExtractionOutcome(
            extracted = ExtractedComic(),
            state = ModernUiState.Error(error.message ?: "Failed to extract comic archive")
        )
    }
}

private fun deriveStableComicId(uriString: String): Long {
    val rawHash = uriString.hashCode().toLong()
    val positive = abs(rawHash)
    return if (positive == 0L) 1L else positive
}

private fun extractCbzImages(context: Context, uri: Uri): ExtractedComic {
    val tmp = copyToTempFile(context, uri, ".cbz")
    val outDir = File(context.cacheDir, "cbz_${tmp.nameWithoutExtension}").apply { mkdirs() }
    val outFiles = mutableListOf<File>()
    ZipFile(tmp).use { zip ->
        val entries = zip.entries().toList().filter {
            !it.isDirectory && it.name.matches(Regex(".*\\.(png|jpe?g|webp|bmp)", RegexOption.IGNORE_CASE))
        }
        entries.sortedBy { it.name }.forEach { entry ->
            val out = File(outDir, File(entry.name).name)
            zip.getInputStream(entry).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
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
            .forEach { header ->
                val out = File(outDir, File(header.fileNameString).name)
                FileOutputStream(out).use { fos -> archive.extractFile(header, fos) }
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
