package com.universalmedialibrary.ui.reader

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.Note
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditOff
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pages
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.ui.components.AppSpacing
import androidx.compose.ui.text.style.TextOverflow

private const val PDF_MIN_ZOOM = 0.5f
private const val PDF_MAX_ZOOM = 5f
private const val PDF_ZOOM_STEP = 0.25f
private const val PDF_DOUBLE_TAP_ZOOM = 2.5f
private const val PDF_DOUBLE_TAP_THRESHOLD = 1.5f
private const val PDF_RENDER_HEIGHT_MULTIPLIER = 1.5f
private const val PDF_MIN_RENDER_PX = 100
private const val PDF_BAR_ALPHA = 0.95f
private const val PDF_PERCENT_SCALE = 100
private const val NIGHT_BG_HEX = 0xFF121212
private const val SEPIA_BG_HEX = 0xFFE8DFC8

// Luminance-inverting matrix for Night mode: R' = 255 - R, G' = 255 - G, B' = 255 - B
private val NIGHT_COLOR_MATRIX_VALUES = floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f
)

// Warm sepia matrix for comfortable low-glare reading
private val SEPIA_COLOR_MATRIX_VALUES = floatArrayOf(
    0.393f, 0.769f, 0.189f, 0f, 0f,
    0.349f, 0.686f, 0.168f, 0f, 0f,
    0.272f, 0.534f, 0.131f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f
)

/**
 * Color rendering modes for PDF pages applied via Compose [ColorFilter.colorMatrix]
 * so toggling modes updates immediately without re-decoding the PDF bitmap.
 */
enum class PdfColorMode(val displayName: String, val storageKey: String) {
    DAY("Day", "Light"),
    NIGHT("Night", "Dark"),
    SEPIA("Sepia", "Sepia");

    companion object {
        fun fromStorageKey(key: String?): PdfColorMode {
            return when {
                key.equals("Dark", ignoreCase = true) || key.equals("Night", ignoreCase = true) -> NIGHT
                key.equals("Sepia", ignoreCase = true) -> SEPIA
                else -> DAY
            }
        }
    }
}

/**
 * Returns the Compose [ColorFilter] for the requested [PdfColorMode], or `null` for Day mode.
 */
internal fun pdfColorFilterFor(mode: PdfColorMode): ColorFilter? {
    return when (mode) {
        PdfColorMode.DAY -> null
        PdfColorMode.NIGHT -> ColorFilter.colorMatrix(ColorMatrix(NIGHT_COLOR_MATRIX_VALUES))
        PdfColorMode.SEPIA -> ColorFilter.colorMatrix(ColorMatrix(SEPIA_COLOR_MATRIX_VALUES))
    }
}

/**
 * Compute distinct scale factors for Fit Width vs Fit Page relative to a base [ContentScale.Fit]
 * layout inside the viewport.
 */
internal fun computePdfZoomScale(
    zoomMode: ZoomMode,
    viewportWidth: Int,
    viewportHeight: Int,
    pageWidth: Int,
    pageHeight: Int
): Float {
    val validViewport = viewportWidth > 0 && viewportHeight > 0
    val validPage = pageWidth > 0 && pageHeight > 0
    if (!validViewport || !validPage) {
        return 1f
    }
    return when (zoomMode) {
        ZoomMode.FIT_PAGE -> 1f
        ZoomMode.FIT_WIDTH -> {
            val viewportAspect = viewportWidth.toFloat() / viewportHeight.toFloat()
            val pageAspect = pageWidth.toFloat() / pageHeight.toFloat()
            if (pageAspect < viewportAspect) {
                (viewportAspect / pageAspect).coerceIn(1f, PDF_MAX_ZOOM)
            } else {
                1f
            }
        }
        ZoomMode.CUSTOM -> 1f
    }
}

/**
 * Enhanced PDF reader with comprehensive controls:
 * - Pinch-to-zoom with smooth animations
 * - Double-tap to zoom in/out
 * - Pan/scroll support
 * - Full-text and OCR search via PDFSearchEngine
 * - Persistent bookmarks and reading progress
 * - Day, Night (inverted), and Sepia color modes
 * - Automatic white-margin cropping
 * - Distinct Fit Width and Fit Page zoom modes
 * - External-viewer fallback when a PDF fails to open
 */
@Suppress("LongMethod", "CyclomaticComplexMethod", "FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhancedPDFReaderScreen(
    pdfFilePath: String,
    onBack: () -> Unit,
    viewModel: PDFReaderViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val annotationMode by viewModel.annotationMode.collectAsStateWithLifecycle()
    val selectedAnnotationTool by viewModel.selectedAnnotationTool.collectAsStateWithLifecycle()
    val annotations by viewModel.annotations.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current

    // Zoom and pan state
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    // Viewport dimensions measured from PDF content container
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    // UI visibility state
    var showControls by remember { mutableStateOf(true) }
    var showAnnotationMenu by remember { mutableStateOf(false) }
    var showPageMenu by remember { mutableStateOf(false) }
    var showZoomControls by remember { mutableStateOf(false) }
    var showPageThumbnails by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTextSelectionMode by remember { mutableStateOf(false) }
    var selectedText by remember { mutableStateOf("") }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var editingAnnotation by remember { mutableStateOf<Annotation?>(null) }

    // Screen dimensions for rendering fallback
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx().toInt() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx().toInt() }

    // Current page bitmap
    var currentPageBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val applyZoomMode: (ZoomMode) -> Unit = { mode ->
        viewModel.setZoomMode(mode)
        val effViewportW = if (viewportWidthPx > 0) viewportWidthPx else screenWidthPx
        val effViewportH = if (viewportHeightPx > 0) viewportHeightPx else screenHeightPx
        val bmp = currentPageBitmap
        scale = computePdfZoomScale(
            zoomMode = mode,
            viewportWidth = effViewportW,
            viewportHeight = effViewportH,
            pageWidth = bmp?.width ?: effViewportW,
            pageHeight = bmp?.height ?: effViewportH
        )
        offsetX = 0f
        offsetY = 0f
    }

    LaunchedEffect(pdfFilePath) {
        viewModel.loadPDF(pdfFilePath)
    }

    // Re-render when page, zoom, or auto-margin-crop changes (colorMode uses ColorFilter without re-decoding)
    LaunchedEffect(uiState.isLoaded, uiState.currentPage, scale, uiState.autoMarginCrop, screenWidthPx, screenHeightPx) {
        if (uiState.isLoaded) {
            val renderWidth = (screenWidthPx * scale).toInt().coerceAtLeast(PDF_MIN_RENDER_PX)
            val renderHeight = (screenHeightPx * scale * PDF_RENDER_HEIGHT_MULTIPLIER)
                .toInt()
                .coerceAtLeast(PDF_MIN_RENDER_PX)
            val rendered = viewModel.renderCurrentPage(renderWidth, renderHeight)
            currentPageBitmap = rendered
        }
    }

    // Transform state for pinch-to-zoom
    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
        if (zoomChange != 1f) {
            viewModel.setZoomMode(ZoomMode.CUSTOM)
        }
        offsetX += panChange.x
        offsetY += panChange.y
    }

    val isCurrentPageBookmarked = uiState.currentPage in bookmarks
    val pageColorFilter = remember(uiState.colorMode) { pdfColorFilterFor(uiState.colorMode) }
    val readerBackgroundColor = when (uiState.colorMode) {
        PdfColorMode.NIGHT -> Color(NIGHT_BG_HEX)
        PdfColorMode.SEPIA -> Color(SEPIA_BG_HEX)
        PdfColorMode.DAY -> MaterialTheme.colorScheme.surfaceVariant
    }

    UnifiedReaderScaffold(
        onNextPage = { viewModel.nextPage() },
        onPreviousPage = { viewModel.previousPage() },
        isModalOrSearchActive = showSettingsSheet || showGoToPageDialog ||
            showAnnotationMenu || showPageMenu || uiState.showSearch ||
            uiState.showBookmarks || uiState.showOutline || editingAnnotation != null,
        topBar = {
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn() + slideInVertically(),
                exit = fadeOut() + slideOutVertically()
            ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = uiState.documentTitle.ifEmpty { "PDF Document" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Page ${uiState.currentPage} of ${uiState.totalPages}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        // Bookmark toggle for current page
                        IconButton(onClick = { viewModel.toggleBookmark() }) {
                            Icon(
                                imageVector = if (isCurrentPageBookmarked) {
                                    Icons.Default.Bookmark
                                } else {
                                    Icons.Default.BookmarkBorder
                                },
                                contentDescription = if (isCurrentPageBookmarked) {
                                    "Remove Bookmark"
                                } else {
                                    "Add Bookmark"
                                },
                                tint = if (isCurrentPageBookmarked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }

                        // Text selection mode toggle
                        IconButton(onClick = { showTextSelectionMode = !showTextSelectionMode }) {
                            Icon(
                                Icons.Default.SelectAll,
                                contentDescription = "Select Text",
                                tint = if (showTextSelectionMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }

                        // Annotation mode toggle
                        IconButton(onClick = { viewModel.toggleAnnotationMode() }) {
                            Icon(
                                if (annotationMode) Icons.Default.EditOff else Icons.Default.Edit,
                                contentDescription = if (annotationMode) {
                                    "Exit Annotation Mode"
                                } else {
                                    "Enter Annotation Mode"
                                },
                                tint = if (annotationMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }

                        // Annotation tools dropdown
                        if (annotationMode) {
                            Box {
                                IconButton(onClick = { showAnnotationMenu = true }) {
                                    Icon(
                                        when (selectedAnnotationTool) {
                                            AnnotationTool.HIGHLIGHT -> Icons.Default.FormatColorFill
                                            AnnotationTool.NOTE -> Icons.AutoMirrored.Filled.Note
                                            AnnotationTool.DRAW -> Icons.Default.Draw
                                            AnnotationTool.STRIKETHROUGH -> Icons.Default.FormatStrikethrough
                                        },
                                        contentDescription = "Annotation Tools"
                                    )
                                }

                                DropdownMenu(
                                    expanded = showAnnotationMenu,
                                    onDismissRequest = { showAnnotationMenu = false }
                                ) {
                                    AnnotationTool.entries.forEach { tool ->
                                        DropdownMenuItem(
                                            text = { Text(tool.displayName) },
                                            onClick = {
                                                viewModel.setAnnotationTool(tool)
                                                showAnnotationMenu = false
                                            },
                                            leadingIcon = {
                                                Icon(tool.icon, contentDescription = null)
                                            },
                                            trailingIcon = {
                                                if (selectedAnnotationTool == tool) {
                                                    Icon(Icons.Default.Check, contentDescription = "Selected")
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // Search
                        IconButton(onClick = { viewModel.toggleSearch() }) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }

                        // More options
                        Box {
                            IconButton(onClick = { showPageMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More Options")
                            }

                            DropdownMenu(
                                expanded = showPageMenu,
                                onDismissRequest = { showPageMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Go to Page...") },
                                    onClick = {
                                        showGoToPageDialog = true
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.Pages, contentDescription = null) }
                                )

                                DropdownMenuItem(
                                    text = { Text("Page Thumbnails") },
                                    onClick = {
                                        showPageThumbnails = !showPageThumbnails
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.GridView, contentDescription = null) }
                                )

                                DropdownMenuItem(
                                    text = { Text("Table of Contents") },
                                    onClick = {
                                        viewModel.showOutline()
                                        showPageMenu = false
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.FormatListBulleted,
                                            contentDescription = null
                                        )
                                    }
                                )

                                DropdownMenuItem(
                                    text = { Text("Bookmarks (${bookmarks.size})") },
                                    onClick = {
                                        viewModel.showBookmarks()
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.Bookmark, contentDescription = null) }
                                )

                                HorizontalDivider()

                                DropdownMenuItem(
                                    text = { Text("Fit Width") },
                                    onClick = {
                                        applyZoomMode(ZoomMode.FIT_WIDTH)
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.FitScreen, contentDescription = null) }
                                )

                                DropdownMenuItem(
                                    text = { Text("Fit Page") },
                                    onClick = {
                                        applyZoomMode(ZoomMode.FIT_PAGE)
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.Fullscreen, contentDescription = null) }
                                )

                                HorizontalDivider()

                                DropdownMenuItem(
                                    text = { Text("Reader Settings") },
                                    onClick = {
                                        showSettingsSheet = true
                                        showPageMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) }
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = PDF_BAR_ALPHA)
                    )
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { it })
            ) {
                Column {
                    // Search bar
                    AnimatedVisibility(visible = uiState.showSearch) {
                        PDFSearchBar(
                            query = uiState.searchQuery,
                            onQueryChange = viewModel::setSearchQuery,
                            onSearch = viewModel::performSearch,
                            onDismiss = { viewModel.toggleSearch() },
                            searchResults = uiState.searchResults,
                            onResultClick = { result ->
                                viewModel.goToPage(result.pageNumber)
                            }
                        )
                    }

                    // Bottom navigation and controls
                    if (uiState.isLoaded && !uiState.isLoading) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = PDF_BAR_ALPHA),
                            tonalElevation = 3.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp)
                            ) {
                                // Page slider
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "1",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )

                                    Slider(
                                        value = uiState.currentPage.toFloat(),
                                        onValueChange = { viewModel.goToPage(it.toInt()) },
                                        valueRange = 1f..uiState.totalPages.coerceAtLeast(1).toFloat(),
                                        steps = (uiState.totalPages - 2).coerceAtLeast(0),
                                        modifier = Modifier.weight(1f)
                                    )

                                    Text(
                                        text = uiState.totalPages.toString(),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }

                                // Navigation buttons and zoom controls
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Previous page
                                    IconButton(
                                        onClick = { viewModel.previousPage() },
                                        enabled = uiState.currentPage > 1
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.NavigateBefore,
                                            contentDescription = "Previous Page",
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }

                                    // Zoom controls
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        // Zoom out
                                        FilledTonalIconButton(
                                            onClick = {
                                                scale = (scale - PDF_ZOOM_STEP).coerceAtLeast(PDF_MIN_ZOOM)
                                                viewModel.setZoomMode(ZoomMode.CUSTOM)
                                            },
                                            enabled = scale > PDF_MIN_ZOOM,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(Icons.Default.ZoomOut, contentDescription = "Zoom Out")
                                        }

                                        // Zoom level indicator
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            modifier = Modifier.clickable { showZoomControls = !showZoomControls }
                                        ) {
                                            Text(
                                                text = "${(scale * PDF_PERCENT_SCALE).toInt()}%",
                                                style = MaterialTheme.typography.labelLarge,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }

                                        // Zoom in
                                        FilledTonalIconButton(
                                            onClick = {
                                                scale = (scale + PDF_ZOOM_STEP).coerceAtMost(PDF_MAX_ZOOM)
                                                viewModel.setZoomMode(ZoomMode.CUSTOM)
                                            },
                                            enabled = scale < PDF_MAX_ZOOM,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(Icons.Default.ZoomIn, contentDescription = "Zoom In")
                                        }

                                        // Reset zoom (Fit Page)
                                        FilledTonalIconButton(
                                            onClick = { applyZoomMode(ZoomMode.FIT_PAGE) },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(Icons.Default.CenterFocusWeak, contentDescription = "Reset Zoom")
                                        }
                                    }

                                    // Next page
                                    IconButton(
                                        onClick = { viewModel.nextPage() },
                                        enabled = uiState.currentPage < uiState.totalPages
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.NavigateNext,
                                            contentDescription = "Next Page",
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                }
                            }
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
                .background(readerBackgroundColor)
                .onSizeChanged { size ->
                    viewportWidthPx = size.width
                    viewportHeightPx = size.height
                }
        ) {
            when {
                uiState.isLoading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Loading PDF...",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }

                uiState.error != null -> {
                    PdfErrorRecoveryCard(
                        message = uiState.error ?: "Failed to load PDF",
                        onRetry = { viewModel.loadPDF(pdfFilePath) },
                        onOpenExternal = {
                            val intent = createPdfSystemViewerIntent(resolvePdfUri(pdfFilePath))
                            try {
                                context.startActivity(intent)
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(
                                    context,
                                    "No external PDF application found",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                uiState.isLoaded -> {
                    // PDF content view with gestures
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = { showControls = !showControls },
                                    onDoubleTap = {
                                        scale = if (scale > PDF_DOUBLE_TAP_THRESHOLD) 1f else PDF_DOUBLE_TAP_ZOOM
                                        if (scale == 1f) {
                                            offsetX = 0f
                                            offsetY = 0f
                                            viewModel.setZoomMode(ZoomMode.FIT_PAGE)
                                        } else {
                                            viewModel.setZoomMode(ZoomMode.CUSTOM)
                                        }
                                    }
                                )
                            }
                            .transformable(state = transformableState, enabled = !annotationMode)
                    ) {
                        // PDF Page rendering
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            val pageBitmap = currentPageBitmap
                            if (pageBitmap != null && !pageBitmap.isRecycled) {
                                Image(
                                    bitmap = pageBitmap.asImageBitmap(),
                                    contentDescription = "PDF Page ${uiState.currentPage}",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Fit,
                                    colorFilter = pageColorFilter
                                )
                            } else {
                                // Fallback: Show text content representation
                                PDFTextContent(
                                    pageContent = uiState.currentPageContent,
                                    pageNumber = uiState.currentPage,
                                    totalPages = uiState.totalPages,
                                    showTextSelectionMode = showTextSelectionMode,
                                    onTextSelected = { text ->
                                        selectedText = text
                                    }
                                )
                            }

                            // Annotation overlay (visible read-only even when annotationMode is off)
                            val pageAnnotations = remember(annotations, uiState.currentPage) {
                                annotations.filter { it.pageNumber == uiState.currentPage }
                            }
                            if (annotationMode || pageAnnotations.isNotEmpty()) {
                                PDFAnnotationOverlay(
                                    annotations = pageAnnotations,
                                    annotationTool = selectedAnnotationTool,
                                    onAnnotationCreated = viewModel::createAnnotation,
                                    currentPage = uiState.currentPage,
                                    isInteractive = annotationMode,
                                    onAnnotationSelected = { editingAnnotation = it }
                                )
                            }
                        }
                    }

                    // Page thumbnails panel
                    AnimatedVisibility(
                        visible = showPageThumbnails,
                        enter = slideInVertically(initialOffsetY = { it }),
                        exit = slideOutVertically(targetOffsetY = { it }),
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        PageThumbnailStrip(
                            totalPages = uiState.totalPages,
                            currentPage = uiState.currentPage,
                            onPageSelect = { page ->
                                viewModel.goToPage(page)
                                showPageThumbnails = false
                            },
                            onDismiss = { showPageThumbnails = false }
                        )
                    }

                    // Floating annotation panel
                    if (annotationMode && annotations.isNotEmpty()) {
                        FloatingAnnotationPanel(
                            annotations = annotations.filter { it.pageNumber == uiState.currentPage },
                            onAnnotationClick = { editingAnnotation = it },
                            onAnnotationDelete = viewModel::deleteAnnotation,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(16.dp)
                        )
                    }

                    // Text selection action bar
                    if (showTextSelectionMode && selectedText.isNotEmpty()) {
                        TextSelectionActionBar(
                            selectedText = selectedText,
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(selectedText))
                                selectedText = ""
                            },
                            onHighlight = {
                                viewModel.createAnnotation(
                                    Annotation(
                                        id = System.currentTimeMillis(),
                                        type = AnnotationType.HIGHLIGHT,
                                        pageNumber = uiState.currentPage,
                                        content = selectedText,
                                        position = Offset.Zero
                                    )
                                )
                                selectedText = ""
                            },
                            onDismiss = { selectedText = "" },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 100.dp)
                        )
                    }
                }

                else -> {
                    Text(
                        text = "No PDF loaded",
                        modifier = Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
    }

    // Go to Page Dialog
    if (showGoToPageDialog) {
        GoToPageDialog(
            currentPage = uiState.currentPage,
            totalPages = uiState.totalPages,
            onGoToPage = { page ->
                viewModel.goToPage(page)
                showGoToPageDialog = false
            },
            onDismiss = { showGoToPageDialog = false }
        )
    }

    // Bookmarks Bottom Sheet
    if (uiState.showBookmarks) {
        PDFBookmarksBottomSheet(
            bookmarks = bookmarks,
            currentPage = uiState.currentPage,
            onBookmarkClick = { page ->
                viewModel.goToPage(page)
                viewModel.hideBookmarks()
            },
            onBookmarkRemove = { page ->
                viewModel.toggleBookmarkForPage(page)
            },
            onDismiss = { viewModel.hideBookmarks() }
        )
    }

    // Table of Contents Bottom Sheet
    if (uiState.showOutline) {
        PDFOutlineBottomSheet(
            outline = uiState.outline,
            currentPage = uiState.currentPage,
            onItemClick = { item ->
                viewModel.goToPage(item.pageNumber)
                viewModel.hideOutline()
            },
            onDismiss = { viewModel.hideOutline() }
        )
    }

    // Annotation Edit / Delete Sheet
    editingAnnotation?.let { selected ->
        PdfAnnotationEditSheet(
            annotation = selected,
            onSave = viewModel::updateAnnotation,
            onDelete = viewModel::deleteAnnotation,
            onDismiss = { editingAnnotation = null }
        )
    }

    // Settings Bottom Sheet
    if (showSettingsSheet) {
        PDFReaderSettingsSheet(
            currentZoom = scale,
            zoomMode = uiState.zoomMode,
            colorMode = uiState.colorMode,
            autoMarginCrop = uiState.autoMarginCrop,
            onZoomChange = {
                scale = it
                viewModel.setZoomMode(ZoomMode.CUSTOM)
            },
            onZoomModeChange = { mode ->
                if (mode == ZoomMode.CUSTOM) {
                    viewModel.setZoomMode(mode)
                } else {
                    applyZoomMode(mode)
                }
            },
            onColorModeChange = viewModel::setColorMode,
            onAutoMarginCropChange = viewModel::setAutoMarginCrop,
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PDFBookmarksBottomSheet(
    bookmarks: List<Int>,
    currentPage: Int,
    onBookmarkClick: (Int) -> Unit,
    onBookmarkRemove: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.Large, vertical = AppSpacing.Medium)
        ) {
            Text(
                text = "Bookmarks",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(AppSpacing.ListItemVerticalPadding))
            if (bookmarks.isEmpty()) {
                Text(
                    text = "No bookmarks yet. Tap the bookmark icon in the toolbar to save a page.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = AppSpacing.Medium)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(bookmarks) { page ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = if (page == currentPage) "Page $page (Current)" else "Page $page",
                                    fontWeight = if (page == currentPage) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            leadingContent = {
                                Icon(Icons.Default.Bookmark, contentDescription = null)
                            },
                            trailingContent = {
                                IconButton(onClick = { onBookmarkRemove(page) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove Bookmark")
                                }
                            },
                            modifier = Modifier.clickable { onBookmarkClick(page) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(AppSpacing.Large))
        }
    }
}

@Suppress("FunctionNaming")
@Composable
fun SelectionContainer(
    enabled: Boolean,
    content: @Composable () -> Unit
) {
    if (enabled) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            content()
        }
    } else {
        content()
    }
}

@Suppress("FunctionNaming")
@Composable
fun TextSelectionActionBar(
    selectedText: String,
    onCopy: () -> Unit,
    onHighlight: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilledTonalIconButton(onClick = onCopy) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
            }
            FilledTonalIconButton(onClick = onHighlight) {
                Icon(Icons.Default.Highlight, contentDescription = "Highlight")
            }
            FilledTonalIconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Cancel")
            }
        }
    }
}

// Data classes and enums for PDF reader
enum class AnnotationTool(val displayName: String, val icon: ImageVector) {
    HIGHLIGHT("Highlight", Icons.Default.FormatColorFill),
    NOTE("Note", Icons.AutoMirrored.Filled.Note),
    DRAW("Draw", Icons.Default.Draw),
    STRIKETHROUGH("Strikethrough", Icons.Default.FormatStrikethrough)
}

enum class AnnotationType {
    HIGHLIGHT, NOTE, DRAWING, STRIKETHROUGH
}

enum class ZoomMode {
    FIT_WIDTH, FIT_PAGE, CUSTOM
}

data class Annotation(
    val id: Long,
    val type: AnnotationType,
    val pageNumber: Int,
    val content: String,
    val position: Offset,
    val size: Size? = null,
    val path: Path? = null,
    val color: Color = Color.Yellow,
    val timestamp: Long = System.currentTimeMillis(),
    val normalizedPoints: List<Offset> = emptyList()
)

data class SearchResult(
    val pageNumber: Int,
    val context: String,
    val position: Offset
)
