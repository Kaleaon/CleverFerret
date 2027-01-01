package com.universalmedialibrary.ui.reader

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.universalmedialibrary.services.reader.AnnotationExportFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

private const val TEXT_PAGE_SCROLL_FRACTION = 0.85f
private const val DEFAULT_TEXT_PAGE_SCROLL_PX = 600

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentReaderScreen(
    uriString: String,
    fileName: String,
    onBack: () -> Unit,
    onExportAnnotations: (suspend (AnnotationExportFormat) -> String)? = null
) {
    val uri = remember(uriString) { Uri.parse(uriString) }
    val extension = remember(fileName) { fileName.substringAfterLast('.', "").lowercase() }
    val itemId = remember(uriString) { resolveDocumentItemId(uriString) }
    val documentTitle = remember(fileName) {
        fileName.substringBeforeLast('.').ifBlank { fileName.ifBlank { "Untitled Document" } }
    }
    var onNextPageAction by remember(uriString, extension) { mutableStateOf<() -> Unit>({}) }
    var onPreviousPageAction by remember(uriString, extension) { mutableStateOf<() -> Unit>({}) }
    val registerPageNavigation: (() -> Unit, () -> Unit) -> Unit = remember(uriString, extension) {
        { onNext, onPrevious ->
            onNextPageAction = onNext
            onPreviousPageAction = onPrevious
        }
    }

    UnifiedReaderScaffold(
        onNextPage = { onNextPageAction() },
        onPreviousPage = { onPreviousPageAction() },
        topBar = {
            DocumentReaderTopBar(
                fileName = fileName,
                documentTitle = documentTitle,
                itemId = itemId,
                onBack = onBack,
                onExportAnnotations = onExportAnnotations
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (extension) {
                "pdf" -> PdfReaderView(
                    uri = uri,
                    onRegisterPageNavigation = registerPageNavigation
                )
                "txt" -> TextReaderView(
                    uri = uri,
                    onRegisterPageNavigation = registerPageNavigation
                )
                "html", "htm" -> HtmlReaderView(
                    uri = uri,
                    onRegisterPageNavigation = registerPageNavigation
                )
                "docx" -> DocxReaderView(
                    uri = uri,
                    onRegisterPageNavigation = registerPageNavigation
                )
                else -> UnsupportedDocumentView(
                    extension = extension,
                    uri = uri,
                    fileName = fileName
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentReaderTopBar(
    fileName: String,
    documentTitle: String,
    itemId: Long,
    onBack: () -> Unit,
    onExportAnnotations: (suspend (AnnotationExportFormat) -> String)?
) {
    val context = LocalContext.current
    TopAppBar(
        title = { Text(fileName) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        actions = {
            AnnotationExportMenuButton(
                context = context,
                bookTitle = documentTitle,
                onExport = { format ->
                    if (onExportAnnotations != null) {
                        onExportAnnotations(format)
                    } else {
                        val annotationService = resolveAnnotationService(context)
                        annotationService?.exportAnnotations(
                            itemId = itemId,
                            bookTitle = documentTitle,
                            format = format
                        ).orEmpty()
                    }
                }
            )
        }
    )
}

internal fun calculateTextPageScrollStep(viewportSize: Int): Int {
    return if (viewportSize > 0) {
        (viewportSize * TEXT_PAGE_SCROLL_FRACTION).toInt().coerceAtLeast(1)
    } else {
        DEFAULT_TEXT_PAGE_SCROLL_PX
    }
}

@Suppress("FunctionNaming")
@Composable
private fun RegisterScrollPageNavigation(
    scrollState: ScrollState,
    coroutineScope: CoroutineScope,
    onRegisterPageNavigation: (onNextPage: () -> Unit, onPreviousPage: () -> Unit) -> Unit
) {
    val scrollNextPage: () -> Unit = {
        if (scrollState.value < scrollState.maxValue) {
            val step = calculateTextPageScrollStep(scrollState.viewportSize)
            val target = (scrollState.value + step).coerceAtMost(scrollState.maxValue)
            coroutineScope.launch { scrollState.animateScrollTo(target) }
        }
    }
    val scrollPreviousPage: () -> Unit = {
        if (scrollState.value > 0) {
            val step = calculateTextPageScrollStep(scrollState.viewportSize)
            val target = (scrollState.value - step).coerceAtLeast(0)
            coroutineScope.launch { scrollState.animateScrollTo(target) }
        }
    }
    val latestScrollNext by rememberUpdatedState(scrollNextPage)
    val latestScrollPrevious by rememberUpdatedState(scrollPreviousPage)

    DisposableEffect(onRegisterPageNavigation) {
        onRegisterPageNavigation(
            { latestScrollNext() },
            { latestScrollPrevious() }
        )
        onDispose {
            onRegisterPageNavigation({}, {})
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun TextReaderView(
    uri: Uri,
    onRegisterPageNavigation: (onNextPage: () -> Unit, onPreviousPage: () -> Unit) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    var text by remember(uri) { mutableStateOf("") }

    RegisterScrollPageNavigation(
        scrollState = scrollState,
        coroutineScope = coroutineScope,
        onRegisterPageNavigation = onRegisterPageNavigation
    )

    LaunchedEffect(uri) {
        text = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        } catch (e: Exception) { 
            android.util.Log.w("DocumentReader", "Failed to read text document", e)
            "" 
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        Text(text = text)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun HtmlReaderView(
    uri: Uri,
    onRegisterPageNavigation: (onNextPage: () -> Unit, onPreviousPage: () -> Unit) -> Unit = { _, _ -> }
) {
    var webView by remember { mutableStateOf<android.webkit.WebView?>(null) }

    val latestWebView by rememberUpdatedState(webView)
    DisposableEffect(onRegisterPageNavigation) {
        onRegisterPageNavigation(
            { latestWebView?.pageDown(false) },
            { latestWebView?.pageUp(false) }
        )
        onDispose {
            onRegisterPageNavigation({}, {})
        }
    }

    // Clean up WebView to prevent memory leaks
    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                loadUrl("about:blank")
                clearHistory()
                clearCache(true)
                removeAllViews()
                destroy()
            }
            webView = null
        }
    }
    
    AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                settings.javaScriptEnabled = false
                loadUrl(uri.toString())
                webView = this
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Suppress("FunctionNaming")
@Composable
private fun UnsupportedDocumentView(
    extension: String,
    uri: Uri,
    fileName: String
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Unsupported document type: .$extension\nTry converting to PDF/DOCX.",
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = {
                launchSystemViewer(context, uri, fileName)
            }
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Open with System Viewer")
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DocxReaderView(
    uri: Uri,
    onRegisterPageNavigation: (onNextPage: () -> Unit, onPreviousPage: () -> Unit) -> Unit = { _, _ -> }
) {
    // Minimal DOCX text extractor: unzip and parse word/document.xml, collecting <w:t> text nodes
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    var text by remember(uri) { mutableStateOf("Loading...") }

    RegisterScrollPageNavigation(
        scrollState = scrollState,
        coroutineScope = coroutineScope,
        onRegisterPageNavigation = onRegisterPageNavigation
    )

    LaunchedEffect(uri) {
        text = try {
            val tmp = copyToTempFile(context, uri, ".docx")
            val sb = StringBuilder()
            java.util.zip.ZipFile(tmp).use { zip ->
                val entry = zip.getEntry("word/document.xml")
                if (entry != null) {
                    zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { r ->
                        val xml = r.readText()
                        // Naive XML extraction: get text between <w:t>...</w:t>
                        val regex = "<w:t[^>]*>(.*?)</w:t>".toRegex(RegexOption.DOT_MATCHES_ALL)
                        regex.findAll(xml).forEach { m -> sb.append(m.groupValues[1]) }
                    }
                } else {
                    sb.append("(No document.xml found)")
                }
            }
            sb.toString()
        } catch (e: Exception) {
            "Failed to open DOCX: ${e.message}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        Text(text = text)
    }
}

private fun copyToTempFile(context: android.content.Context, uri: Uri, suffix: String): File {
    val input: InputStream = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("No stream")
    val tmp = File.createTempFile("cf_tmp_", suffix, context.cacheDir)
    FileOutputStream(tmp).use { out -> input.copyTo(out) }
    return tmp
}

internal fun createPdfSystemViewerIntent(uri: Uri): Intent {
    return Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
internal fun PdfErrorRecoveryCard(
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
    message: String = "Failed to render PDF page"
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Error,
                contentDescription = "Error",
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Text(
                text = "Unable to Display Page",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Retry",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Retry")
                }
                OutlinedButton(
                    onClick = onOpenExternal,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open with System Viewer",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open with System Viewer")
                }
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun PdfReaderView(
    uri: Uri,
    onRegisterPageNavigation: (onNextPage: () -> Unit, onPreviousPage: () -> Unit) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    var pfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var currentPageIndex by rememberSaveable { mutableStateOf(0) }
    var pageCount by remember { mutableStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    var renderFailed by remember { mutableStateOf(false) }
    
    // Zoom and pan state
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var showControls by remember { mutableStateOf(true) }
    
    // Render quality multiplier for zoom
    var renderScale by remember { mutableFloatStateOf(2f) }
    
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val screenHeight = configuration.screenHeightDp.dp
    
    // Transform state for pinch-to-zoom
    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(0.5f, 5f)
        offsetX += panChange.x
        offsetY += panChange.y
    }

    val renderPage: (Int, Float) -> Unit = { targetIndex, targetScale ->
        val currentRenderer = renderer
        if (currentRenderer != null) {
            isRendering = true
            renderFailed = false
            renderToBitmapHighQuality(currentRenderer, targetIndex, targetScale) { bmp ->
                bitmap = bmp
                isRendering = false
                renderFailed = (bmp == null)
            }
        } else {
            isRendering = false
            renderFailed = true
        }
    }

    val retryRender: () -> Unit = {
        if (renderer == null) {
            val descriptor: ParcelFileDescriptor? = tryOpenPfd(context, uri)
            pfd = descriptor
            if (descriptor != null) {
                try {
                    val newRenderer = PdfRenderer(descriptor)
                    renderer = newRenderer
                    pageCount = newRenderer.pageCount
                } catch (e: Exception) {
                    android.util.Log.w("PdfReader", "Failed to recreate PdfRenderer on retry", e)
                    renderer = null
                }
            }
        }
        renderPage(currentPageIndex, renderScale)
    }

    DisposableEffect(uri) {
        val descriptor: ParcelFileDescriptor? = tryOpenPfd(context, uri)
        pfd = descriptor
        if (descriptor != null) {
            try {
                val newRenderer = PdfRenderer(descriptor)
                renderer = newRenderer
                val count = newRenderer.pageCount
                pageCount = count
                isRendering = true
                renderFailed = false
                if (count > 0) {
                    val coercedIndex = currentPageIndex.coerceIn(0, count - 1)
                    if (coercedIndex != currentPageIndex) {
                        currentPageIndex = coercedIndex
                    }
                    renderToBitmapHighQuality(newRenderer, coercedIndex, renderScale) { bmp ->
                        bitmap = bmp
                        isRendering = false
                        renderFailed = (bmp == null)
                    }
                } else {
                    currentPageIndex = 0
                    isRendering = false
                    renderFailed = true
                }
            } catch (e: Exception) {
                android.util.Log.w("PdfReader", "Error opening PdfRenderer", e)
                renderer = null
                isRendering = false
                renderFailed = true
            }
        } else {
            isRendering = false
            renderFailed = true
        }
        onDispose {
            try { renderer?.close() } catch (e: Exception) { 
                android.util.Log.w("PdfReader", "Error closing PDF renderer", e)
            }
            try { pfd?.close() } catch (e: Exception) { 
                android.util.Log.w("PdfReader", "Error closing file descriptor", e)
            }
        }
    }
    
    // Re-render at higher quality when zoom increases
    LaunchedEffect(scale) {
        val newRenderScale = when {
            scale > 3f -> 4f
            scale > 2f -> 3f
            scale > 1f -> 2f
            else -> 2f
        }
        if (newRenderScale != renderScale) {
            renderScale = newRenderScale
            renderPage(currentPageIndex, newRenderScale)
        }
    }

    val goToNextPage: () -> Boolean = {
        if (currentPageIndex < pageCount - 1) {
            currentPageIndex += 1
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            renderPage(currentPageIndex, renderScale)
            true
        } else {
            false
        }
    }

    val goToPreviousPage: () -> Boolean = {
        if (currentPageIndex > 0) {
            currentPageIndex -= 1
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            renderPage(currentPageIndex, renderScale)
            true
        } else {
            false
        }
    }

    val latestGoToNextPage by rememberUpdatedState(goToNextPage)
    val latestGoToPreviousPage by rememberUpdatedState(goToPreviousPage)

    DisposableEffect(onRegisterPageNavigation) {
        onRegisterPageNavigation(
            { latestGoToNextPage() },
            { latestGoToPreviousPage() }
        )
        onDispose {
            onRegisterPageNavigation({}, {})
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top controls - always visible
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut() + slideOutVertically()
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Previous page
                    IconButton(
                        onClick = { goToPreviousPage() },
                        enabled = currentPageIndex > 0
                    ) { 
                        Icon(
                            Icons.AutoMirrored.Filled.NavigateBefore, 
                            contentDescription = "Previous page",
                            modifier = Modifier.size(28.dp)
                        ) 
                    }

                    // Page indicator
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Page ${currentPageIndex + 1} of $pageCount",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }

                    // Next page
                    IconButton(
                        onClick = { goToNextPage() },
                        enabled = currentPageIndex < pageCount - 1
                    ) { 
                        Icon(
                            Icons.AutoMirrored.Filled.NavigateNext, 
                            contentDescription = "Next page",
                            modifier = Modifier.size(28.dp)
                        ) 
                    }
                }
            }
        }

        // PDF content with zoom/pan
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .readerKeyController(
                    onNextPage = goToNextPage,
                    onPreviousPage = goToPreviousPage,
                    onToggleUI = {
                        showControls = !showControls
                        true
                    }
                )
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = { offset ->
                            // Double tap to zoom in/out
                            scale = if (scale > 1.5f) 1f else 2.5f
                            if (scale == 1f) {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    )
                }
                .transformable(state = transformableState),
            contentAlignment = Alignment.Center
        ) {
            val currentBitmap = bitmap
            if (currentBitmap != null) {
                Image(
                    bitmap = currentBitmap.asImageBitmap(), 
                    contentDescription = "PDF page ${currentPageIndex + 1}",
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY
                        ),
                    contentScale = ContentScale.Fit
                )
            } else if (isRendering) {
                CircularProgressIndicator()
            } else {
                PdfErrorRecoveryCard(
                    onRetry = retryRender,
                    onOpenExternal = {
                        val intent = createPdfSystemViewerIntent(uri)
                        try {
                            context.startActivity(intent)
                        } catch (e: ActivityNotFoundException) {
                            android.util.Log.w("PdfReader", "No external PDF application found", e)
                            Toast.makeText(
                                context,
                                "No external PDF application found",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }
        }
        
        // Bottom zoom controls - always visible
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it })
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(8.dp)
                ) {
                    // Page slider
                    if (pageCount > 1) {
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
                                value = (currentPageIndex + 1).toFloat(),
                                onValueChange = { value ->
                                    val newIndex = (value.toInt() - 1).coerceIn(0, pageCount - 1)
                                    if (newIndex != currentPageIndex) {
                                        currentPageIndex = newIndex
                                        scale = 1f
                                        offsetX = 0f
                                        offsetY = 0f
                                        renderPage(currentPageIndex, renderScale)
                                    }
                                },
                                valueRange = 1f..pageCount.coerceAtLeast(1).toFloat(),
                                steps = (pageCount - 2).coerceAtLeast(0),
                                modifier = Modifier.weight(1f)
                            )
                            
                            Text(
                                text = pageCount.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                    
                    // Zoom controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Zoom out
                        FilledTonalIconButton(
                            onClick = { scale = (scale - 0.25f).coerceAtLeast(0.5f) },
                            enabled = scale > 0.5f,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Default.ZoomOut, 
                                contentDescription = "Zoom Out",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        
                        Spacer(modifier = Modifier.width(8.dp))
                        
                        // Zoom level indicator
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "${(scale * 100).toInt()}%",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                        
                        Spacer(modifier = Modifier.width(8.dp))
                        
                        // Zoom in
                        FilledTonalIconButton(
                            onClick = { scale = (scale + 0.25f).coerceAtMost(5f) },
                            enabled = scale < 5f,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Default.ZoomIn, 
                                contentDescription = "Zoom In",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        
                        Spacer(modifier = Modifier.width(8.dp))
                        
                        // Reset zoom
                        FilledTonalIconButton(
                            onClick = { 
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Default.CenterFocusWeak, 
                                contentDescription = "Reset Zoom",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        
                        Spacer(modifier = Modifier.width(8.dp))
                        
                        // Fit width
                        FilledTonalIconButton(
                            onClick = { 
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Default.FitScreen, 
                                contentDescription = "Fit Width",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun tryOpenPfd(context: android.content.Context, uri: Uri): ParcelFileDescriptor? {
    return try {
        // Try open directly
        context.contentResolver.openFileDescriptor(uri, "r")
    } catch (e: Exception) {
        android.util.Log.d("PdfReader", "Direct open failed, trying cache fallback", e)
        // Fallback: copy to cache file
        try {
            val input: InputStream = context.contentResolver.openInputStream(uri) ?: return null
            val cache = File.createTempFile("cf_tmp_", ".pdf", context.cacheDir)
            FileOutputStream(cache).use { out -> input.copyTo(out) }
            ParcelFileDescriptor.open(cache, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e2: Exception) { 
            android.util.Log.w("PdfReader", "Cache fallback also failed", e2)
            null 
        }
    }
}

private fun renderToBitmap(renderer: PdfRenderer?, index: Int, onRendered: (Bitmap?) -> Unit) {
    try {
        val page = renderer?.openPage(index) ?: return onRendered(null)
        val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close()
        onRendered(bmp)
    } catch (e: Exception) { 
        android.util.Log.w("PdfReader", "Failed to render PDF page $index", e)
        onRendered(null) 
    }
}

/**
 * Render PDF page at higher quality for better zoom experience
 * @param scaleFactor Multiplier for render resolution (1.0 = native, 2.0 = 2x resolution)
 */
private fun renderToBitmapHighQuality(
    renderer: PdfRenderer?, 
    index: Int, 
    scaleFactor: Float = 2f,
    onRendered: (Bitmap?) -> Unit
) {
    try {
        val page = renderer?.openPage(index) ?: return onRendered(null)
        
        // Calculate scaled dimensions for higher quality rendering
        val width = (page.width * scaleFactor).toInt().coerceAtLeast(100)
        val height = (page.height * scaleFactor).toInt().coerceAtLeast(100)
        
        // Create bitmap with scaled dimensions
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        
        // Create transformation matrix to scale the render
        val matrix = android.graphics.Matrix()
        matrix.setScale(scaleFactor, scaleFactor)
        
        // Render at higher resolution
        page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close()
        
        onRendered(bmp)
    } catch (e: Exception) { 
        android.util.Log.w("PdfReader", "Failed to render PDF page $index at scale $scaleFactor", e)
        // Fallback to standard render
        renderToBitmap(renderer, index, onRendered)
    }
}
