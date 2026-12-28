package com.universalmedialibrary.ui.reader

import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.services.reader.SearchResult
import com.universalmedialibrary.ui.reader.typography.CustomFontWebViewClient
import com.universalmedialibrary.ui.reader.typography.ReaderFontPicker
import com.universalmedialibrary.ui.reader.typography.ReaderFontPickerCallbacks
import com.universalmedialibrary.ui.reader.typography.ReaderFontPickerState
import com.universalmedialibrary.ui.reader.typography.ReaderHtmlBuilder
import com.universalmedialibrary.ui.reader.typography.WebViewScrollPositionHelper
import java.util.Locale
import com.cleverferret.core.designsystem.minScalableHeight

private val SEARCH_RESULTS_MAX_HEIGHT = 280.dp
private val SEARCH_CONTENT_SPACING = 12.dp
private val SEARCH_LOADING_PADDING = 16.dp
private val SEARCH_PROGRESS_SIZE = 20.dp
private const val SEARCH_SNIPPET_MAX_LINES = 2

/**
 * EPUB Reader Screen with full WebView rendering
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EPUBReaderScreen(
    navController: NavController,
    bookUri: String,
    viewModel: EPUBReaderViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val readerState by viewModel.uiState.collectAsStateWithLifecycle()
    val uiSettings by viewModel.readerSettings.collectAsStateWithLifecycle()
    val customFonts by viewModel.customFonts.collectAsStateWithLifecycle()
    val canUseBookSpecificSettings by viewModel.canUseBookSpecificSettings.collectAsStateWithLifecycle()
    val useBookSpecificSettings by viewModel.useBookSpecificSettings.collectAsStateWithLifecycle()
    val latestCustomFonts by rememberUpdatedState(customFonts)

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importCustomFont(it) }
    }

    var showToc by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isRestoringScroll by remember { mutableStateOf(false) }
    var targetScrollRatio by remember { mutableFloatStateOf(readerState.pendingScrollRatio) }

    // WebView reference for lifecycle cleanup and native scroll restoration
    var webView by remember { mutableStateOf<WebView?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(readerState.scrollRestoreVersion) {
        targetScrollRatio = readerState.pendingScrollRatio
        webView?.let { view ->
            WebViewScrollPositionHelper.restoreScrollRatio(
                webView = view,
                targetRatio = targetScrollRatio,
                onRestoreStarted = { isRestoringScroll = true },
                onRestoreFinished = { isRestoringScroll = false }
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.flushReadingProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Clean up WebView to prevent memory leaks and flush reading progress
    DisposableEffect(Unit) {
        onDispose {
            viewModel.closeReader()
            webView?.apply {
                setOnScrollChangeListener(null)
                loadUrl("about:blank")
                clearHistory()
                clearCache(true)
                removeAllViews()
                destroy()
            }
            webView = null
        }
    }

    LaunchedEffect(bookUri) {
        viewModel.loadBook(bookUri)
    }

    UnifiedReaderScaffold(
        onNextPage = { viewModel.nextChapter() },
        onPreviousPage = { viewModel.previousChapter() },
        isModalOrSearchActive = showToc || showSettings || showSearch,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = readerState.bookTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (readerState.bookAuthor.isNotEmpty()) {
                            Text(
                                text = readerState.bookAuthor,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showSearch = true }) {
                        Icon(Icons.Default.Search, contentDescription = "Search")
                    }
                    IconButton(onClick = { showToc = true }) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Table of Contents")
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    IconButton(onClick = {
                        viewModel.toggleBookmark()
                    }) {
                        Icon(
                            if (readerState.isCurrentChapterBookmarked) Icons.Default.Bookmark
                            else Icons.Default.BookmarkBorder,
                            contentDescription = "Bookmark"
                        )
                    }
                    AnnotationExportMenuButton(
                        context = context,
                        bookTitle = readerState.bookTitle.ifBlank { "Untitled Book" },
                        onExport = { format -> viewModel.exportAnnotations(format) }
                    )
                }
            )
        },
        bottomBar = {
            if (readerState.isLoaded) {
                BottomAppBar(
                    modifier = Modifier.minScalableHeight(64.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                viewModel.previousChapter()
                            },
                            enabled = readerState.currentChapter > 0
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Previous Chapter")
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Chapter ${readerState.currentChapter + 1} of ${readerState.totalChapters}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            LinearProgressIndicator(
                                progress = {
                                    if (readerState.totalChapters > 0) {
                                        (readerState.currentChapter + 1).toFloat() / readerState.totalChapters
                                    } else 0f
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                viewModel.nextChapter()
                            },
                            enabled = readerState.currentChapter < readerState.totalChapters - 1
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next Chapter")
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when {
                readerState.error != null -> {
                    ErrorContent(
                        error = readerState.error ?: "Unknown error",
                        onRetry = {
                            viewModel.loadBook(bookUri)
                        }
                    )
                }
                !readerState.isLoaded -> {
                    LoadingContent()
                }
                else -> {
                    // WebView for EPUB content
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewClient = CustomFontWebViewClient(
                                    context = ctx,
                                    fontsProvider = { latestCustomFonts },
                                    onPageFinishedCallback = { finishedView, _ ->
                                        finishedView?.let { view ->
                                            WebViewScrollPositionHelper.restoreScrollRatio(
                                                webView = view,
                                                targetRatio = targetScrollRatio,
                                                onRestoreStarted = { isRestoringScroll = true },
                                                onRestoreFinished = { isRestoringScroll = false }
                                            )
                                        }
                                    }
                                )
                                settings.apply {
                                    // Security hardening - disable JS and file access
                                    javaScriptEnabled = false
                                    allowFileAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    allowContentAccess = false

                                    // Display settings
                                    domStorageEnabled = false
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    loadWithOverviewMode = true
                                    useWideViewPort = true

                                    // Additional security
                                    mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    safeBrowsingEnabled = true
                                }
                                WebViewScrollPositionHelper.attachScrollListener(
                                    webView = this,
                                    isRestoring = { isRestoringScroll },
                                    onScrollRatioChanged = { ratio ->
                                        targetScrollRatio = ratio
                                        viewModel.onScrollRatioChanged(ratio)
                                    }
                                )
                                webView = this
                            }
                        },
                        update = { view ->
                            // Load current chapter content with styling
                            val htmlContent = ReaderHtmlBuilder.buildFromReaderSettings(
                                content = readerState.currentContent,
                                settings = uiSettings,
                                customFonts = customFonts
                            )
                            if (view.tag != htmlContent) {
                                isRestoringScroll = true
                                view.tag = htmlContent
                                view.loadDataWithBaseURL(
                                    ReaderHtmlBuilder.BASE_URL,
                                    htmlContent,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    // Table of Contents Dialog
    if (showToc) {
        TableOfContentsDialog(
            chapters = readerState.chapters,
            currentChapter = readerState.currentChapter,
            onChapterSelected = { index ->
                viewModel.jumpToChapter(index)
                showToc = false
            },
            onDismiss = { showToc = false }
        )
    }

    // Settings Dialog
    if (showSettings) {
        ReaderSettingsDialog(
            settings = uiSettings,
            fontPickerState = ReaderFontPickerState(
                selectedFontKey = uiSettings.fontFamily,
                customFonts = customFonts,
                canUseBookSpecificScope = canUseBookSpecificSettings,
                useBookSpecificScope = useBookSpecificSettings
            ),
            callbacks = EpubSettingsDialogCallbacks(
                onFontSizeChanged = { viewModel.updateFontSize(it) },
                onLineHeightChanged = { viewModel.updateLineHeight(it) },
                onThemeChanged = { viewModel.updateTheme(it) },
                onFontSelected = { viewModel.updateFontFamily(it) },
                onImportFontClick = { fontPickerLauncher.launch(arrayOf("*/*")) },
                onScopeChange = { viewModel.setBookSpecificScope(it) },
                onDismiss = { showSettings = false }
            )
        )
    }

    // Search Dialog
    if (showSearch) {
        SearchDialog(
            query = searchQuery,
            readerState = readerState,
            callbacks = SearchDialogCallbacks(
                onQueryChange = { updatedQuery ->
                    searchQuery = updatedQuery
                    if (updatedQuery.isBlank()) {
                        viewModel.clearSearch()
                    }
                },
                onSearch = {
                    viewModel.searchInBook(searchQuery)
                },
                onClear = {
                    searchQuery = ""
                    viewModel.clearSearch()
                },
                onResultSelected = { result ->
                    viewModel.jumpToChapter(result.chapterIndex)
                    showSearch = false
                },
                onDismiss = { showSearch = false }
            )
        )
    }
}

@Composable
private fun LoadingContent() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text("Loading EPUB...")
        }
    }
}

@Composable
private fun ErrorContent(
    error: String,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.ErrorOutline,
                contentDescription = "Error",
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onRetry) {
                Text("Retry")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TableOfContentsDialog(
    chapters: List<String>,
    currentChapter: Int,
    onChapterSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Table of Contents") },
        text = {
            LazyColumn {
                itemsIndexed(chapters) { index, chapter ->
                    ListItem(
                        headlineContent = {
                            Text(
                                chapter,
                                color = if (index == currentChapter)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurface
                            )
                        },
                        modifier = Modifier.clickable { onChapterSelected(index) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

private data class EpubSettingsDialogCallbacks(
    val onFontSizeChanged: (Int) -> Unit,
    val onLineHeightChanged: (Float) -> Unit,
    val onThemeChanged: (String) -> Unit,
    val onFontSelected: (String) -> Unit,
    val onImportFontClick: () -> Unit,
    val onScopeChange: (Boolean) -> Unit,
    val onDismiss: () -> Unit
)

@Suppress("FunctionNaming")
@Composable
private fun ReaderSettingsDialog(
    settings: ReaderSettings,
    fontPickerState: ReaderFontPickerState,
    callbacks: EpubSettingsDialogCallbacks
) {
    val normalizedTheme = settings.theme.trim().lowercase(Locale.ROOT)
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = { Text("Reader Settings") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ReaderFontPicker(
                    state = fontPickerState,
                    callbacks = ReaderFontPickerCallbacks(
                        onFontSelected = callbacks.onFontSelected,
                        onImportFontClick = callbacks.onImportFontClick,
                        onScopeChange = callbacks.onScopeChange
                    )
                )

                // Font Size
                Text("Font Size (${settings.fontSize}px)")
                Slider(
                    value = settings.fontSize.toFloat(),
                    onValueChange = { callbacks.onFontSizeChanged(it.toInt()) },
                    valueRange = 12f..32f,
                    steps = 19
                )

                // Line Height
                Text("Line Height (${String.format(Locale.getDefault(), "%.1f", settings.lineHeight)})")
                Slider(
                    value = settings.lineHeight,
                    onValueChange = { callbacks.onLineHeightChanged(it) },
                    valueRange = 1.0f..2.0f,
                    steps = 9
                )

                // Theme
                Text("Theme")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = normalizedTheme == "light" || normalizedTheme == "auto",
                        onClick = { callbacks.onThemeChanged("Light") },
                        label = { Text("Light") }
                    )
                    FilterChip(
                        selected = normalizedTheme == "dark",
                        onClick = { callbacks.onThemeChanged("Dark") },
                        label = { Text("Dark") }
                    )
                    FilterChip(
                        selected = normalizedTheme == "sepia",
                        onClick = { callbacks.onThemeChanged("Sepia") },
                        label = { Text("Sepia") }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Done")
            }
        }
    )
}

private data class SearchDialogCallbacks(
    val onQueryChange: (String) -> Unit,
    val onSearch: () -> Unit,
    val onClear: () -> Unit,
    val onResultSelected: (SearchResult) -> Unit,
    val onDismiss: () -> Unit
)

@Suppress("FunctionNaming")
@Composable
private fun SearchDialog(
    query: String,
    readerState: EpubReaderUiState,
    callbacks: SearchDialogCallbacks
) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = { Text("Search in Book") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SEARCH_CONTENT_SPACING)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = callbacks.onQueryChange,
                    label = { Text("Search text") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { callbacks.onSearch() }),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = callbacks.onClear) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    }
                )
                SearchResultsContent(
                    readerState = readerState,
                    onResultSelected = callbacks.onResultSelected
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = callbacks.onSearch,
                enabled = query.isNotBlank() && !readerState.isSearching
            ) {
                Text("Search")
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Close")
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun SearchResultsContent(
    readerState: EpubReaderUiState,
    onResultSelected: (SearchResult) -> Unit
) {
    when {
        readerState.isSearching -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = SEARCH_LOADING_PADDING),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(SEARCH_PROGRESS_SIZE))
                Spacer(modifier = Modifier.width(SEARCH_CONTENT_SPACING))
                Text("Searching...", style = MaterialTheme.typography.bodyMedium)
            }
        }
        readerState.searchResults.isNotEmpty() -> {
            SearchResultsList(
                results = readerState.searchResults,
                onResultSelected = onResultSelected
            )
        }
        readerState.hasSearched -> {
            Text(
                text = "No matches found for \"${readerState.searchQuery}\"",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchResultsList(
    results: List<SearchResult>,
    onResultSelected: (SearchResult) -> Unit
) {
    val chapterMatchCounts = remember(results) {
        results.groupingBy { it.chapterIndex }.eachCount()
    }
    val totalMatches = results.size
    val matchLabel = if (totalMatches == 1) "match" else "matches"
    val chapterLabel = if (chapterMatchCounts.size == 1) "chapter" else "chapters"

    Text(
        text = "$totalMatches $matchLabel in ${chapterMatchCounts.size} $chapterLabel",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = SEARCH_RESULTS_MAX_HEIGHT)
    ) {
        items(results) { result ->
            val chapterTitle = result.chapterTitle?.takeIf { it.isNotBlank() }
                ?: "Chapter ${result.chapterIndex + 1}"
            val chapterCount = chapterMatchCounts[result.chapterIndex] ?: 1
            val chapterCountLabel = if (chapterCount == 1) "1 match" else "$chapterCount matches"

            ListItem(
                headlineContent = {
                    Text(
                        text = "$chapterTitle ($chapterCountLabel)",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingContent = {
                    Text(
                        text = result.matchedText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = SEARCH_SNIPPET_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier.clickable { onResultSelected(result) }
            )
            HorizontalDivider()
        }
    }
}

data class EpubReaderUiState(
    val bookTitle: String = "",
    val bookAuthor: String = "",
    val isLoaded: Boolean = false,
    val currentChapter: Int = 0,
    val totalChapters: Int = 0,
    val error: String? = null,
    val currentContent: String = "",
    val chapters: List<String> = emptyList(),
    val isCurrentChapterBookmarked: Boolean = false,
    val pendingScrollRatio: Float = 0f,
    val scrollRestoreVersion: Long = 0L,
    val searchQuery: String = "",
    val searchResults: List<SearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false
)
