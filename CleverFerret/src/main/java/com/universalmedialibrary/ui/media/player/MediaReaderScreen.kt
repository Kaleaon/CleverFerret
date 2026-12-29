package com.universalmedialibrary.ui.media.player

import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.ui.media.theme.*
import com.universalmedialibrary.ui.reader.typography.CustomFontWebViewClient
import com.universalmedialibrary.ui.reader.typography.ReaderFontConstants
import com.universalmedialibrary.ui.reader.typography.ReaderHtmlBuilder
import com.universalmedialibrary.ui.reader.typography.ReaderHtmlStyle
import com.universalmedialibrary.ui.reader.typography.WebViewScrollPositionHelper
import com.cleverferret.core.designsystem.minScalableHeight

/**
 * Clean Media-Centric Reader Screen
 * 
 * Unified reader interface supporting:
 * - EPUB, PDF, FB2, MOBI, CBZ/CBR (comics)
 * - Customizable themes (light, dark, sepia, custom)
 * - Typography controls (font, size, spacing, margins)
 * - Navigation (TOC, bookmarks, page slider)
 * - TTS integration
 * - Dictionary lookup
 * - Highlights & annotations
 * - Gesture controls
 * 
 * Features a clean, distraction-free reading experience
 * with elegant controls that fade away during reading.
 */

data class ReaderSettingsCallbacks(
    val onThemeChange: (ReaderTheme) -> Unit = {},
    val onTypographyChange: (ReaderTypography) -> Unit = {},
    val onFontFamilyChange: (String) -> Unit = {},
    val onImportFont: (Uri) -> Unit = {},
    val onScopeChange: (Boolean) -> Unit = {}
)

data class ReaderScrollCallbacks(
    val onScrollRatioChanged: (Float) -> Unit = {},
    val onFlushProgress: () -> Unit = {}
)

@Suppress("FunctionNaming", "LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaReaderScreen(
    state: ReaderState,
    onPageChange: (Int) -> Unit,
    onChapterChange: (Int) -> Unit,
    onBookmarkToggle: () -> Unit,
    onTocOpen: () -> Unit,
    onSettingsOpen: () -> Unit,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    onTextSelect: (String, Int, Int) -> Unit,
    onTtsToggle: () -> Unit,
    modifier: Modifier = Modifier,
    settingsCallbacks: ReaderSettingsCallbacks = ReaderSettingsCallbacks(),
    scrollCallbacks: ReaderScrollCallbacks = ReaderScrollCallbacks()
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestFlushProgress by rememberUpdatedState(scrollCallbacks.onFlushProgress)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                latestFlushProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            latestFlushProgress()
        }
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { settingsCallbacks.onImportFont(it) }
    }
    
    // Auto-hide controls after 3 seconds
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            kotlinx.coroutines.delay(3000)
            controlsVisible = false
        }
    }
    
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(state.theme.backgroundColor)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { offset ->
                        val screenWidth = size.width
                        when {
                            // Left 1/3 - previous page
                            offset.x < screenWidth / 3 -> {
                                if (state.currentPage > 1) {
                                    onPageChange(state.currentPage - 1)
                                }
                            }
                            // Right 1/3 - next page
                            offset.x > screenWidth * 2 / 3 -> {
                                if (state.currentPage < state.totalPages) {
                                    onPageChange(state.currentPage + 1)
                                }
                            }
                            // Center - toggle controls
                            else -> {
                                controlsVisible = !controlsVisible
                            }
                        }
                    }
                )
            }
    ) {
        // Main reading content
        ReaderContent(
            content = state.currentContent,
            theme = state.theme,
            typography = state.typography,
            customFonts = state.customFonts,
            isComic = state.isComic,
            currentPage = state.currentPage,
            degradedWarning = state.degradedParseWarning,
            pendingScrollRatio = state.pendingScrollRatio,
            scrollRestoreVersion = state.scrollRestoreVersion,
            onScrollRatioChanged = scrollCallbacks.onScrollRatioChanged
        )
        
        // Animated top bar
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut() + slideOutVertically(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            ReaderTopBar(
                title = state.title,
                chapter = state.currentChapter?.title,
                isBookmarked = state.isCurrentPageBookmarked,
                isTtsActive = state.isTtsActive,
                onClose = onClose,
                onBookmark = onBookmarkToggle,
                onToc = { showTocSheet = true },
                onSearch = onSearch,
                onTts = onTtsToggle,
                onSettings = { showSettingsSheet = true }
            )
        }
        
        // Animated bottom bar
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ReaderBottomBar(
                currentPage = state.currentPage,
                totalPages = state.totalPages,
                chapterProgress = state.chapterProgress,
                currentChapterIndex = state.currentChapterIndex,
                totalChapters = state.chapters.size,
                onPageChange = onPageChange,
                onPreviousChapter = {
                    if (state.currentChapterIndex > 0) {
                        onChapterChange(state.currentChapterIndex - 1)
                    }
                },
                onNextChapter = {
                    if (state.currentChapterIndex < state.chapters.size - 1) {
                        onChapterChange(state.currentChapterIndex + 1)
                    }
                },
                theme = state.theme
            )
        }
        
        // Reading progress indicator (always visible)
        LinearProgressIndicator(
            progress = { state.overallProgress },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.TopCenter),
            color = MediaColors.AccentPrimary,
            trackColor = Color.Transparent
        )
    }
    
    // Table of Contents Sheet
    if (showTocSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            containerColor = MediaColors.BackgroundElevated
        ) {
            TocSheet(
                chapters = state.chapters,
                currentChapterIndex = state.currentChapterIndex,
                onChapterSelect = { index ->
                    onChapterChange(index)
                    showTocSheet = false
                }
            )
        }
    }
    
    // Settings Sheet
    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            containerColor = MediaColors.BackgroundElevated
        ) {
            ReaderSettingsSheet(
                theme = state.theme,
                typography = state.typography,
                customFonts = state.customFonts,
                canUseBookSpecificScope = state.canUseBookSpecificSettings,
                useBookSpecificScope = state.useBookSpecificSettings,
                onThemeChange = settingsCallbacks.onThemeChange,
                onTypographyChange = settingsCallbacks.onTypographyChange,
                onFontSelected = settingsCallbacks.onFontFamilyChange,
                onImportFontClick = { fontPickerLauncher.launch(arrayOf("*/*")) },
                onScopeChange = settingsCallbacks.onScopeChange
            )
        }
    }
}

// =============================================================================
// READER CONTENT
// =============================================================================


@Suppress("FunctionNaming", "LongParameterList")
@Composable
internal fun HtmlReaderContent(
    htmlContent: String,
    theme: ReaderTheme,
    typography: ReaderTypography,
    customFonts: List<CustomFontEntity> = emptyList(),
    pendingScrollRatio: Float = 0f,
    scrollRestoreVersion: Long = 0L,
    onScrollRatioChanged: (Float) -> Unit = {}
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    val latestCustomFonts by rememberUpdatedState(customFonts)
    val latestOnScrollRatioChanged by rememberUpdatedState(onScrollRatioChanged)
    var isRestoringScroll by remember { mutableStateOf(false) }
    var targetScrollRatio by remember { mutableFloatStateOf(pendingScrollRatio) }

    LaunchedEffect(scrollRestoreVersion) {
        targetScrollRatio = pendingScrollRatio
        webView?.let { view ->
            WebViewScrollPositionHelper.restoreScrollRatio(
                webView = view,
                targetRatio = targetScrollRatio,
                onRestoreStarted = { isRestoringScroll = true },
                onRestoreFinished = { isRestoringScroll = false }
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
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

    AndroidView(
        factory = { context ->
            createHardenedReaderWebView(
                context = context,
                fontsProvider = { latestCustomFonts },
                isRestoringProvider = { isRestoringScroll },
                onPageFinished = { finishedView ->
                    WebViewScrollPositionHelper.restoreScrollRatio(
                        webView = finishedView,
                        targetRatio = targetScrollRatio,
                        onRestoreStarted = { isRestoringScroll = true },
                        onRestoreFinished = { isRestoringScroll = false }
                    )
                },
                onScrollRatioChanged = { ratio ->
                    targetScrollRatio = ratio
                    latestOnScrollRatioChanged(ratio)
                }
            ).also { webView = it }
        },
        update = { view ->
            val renderedHtml = buildHtmlForReader(
                content = htmlContent,
                theme = theme,
                typography = typography,
                customFonts = customFonts
            )
            if (view.tag != renderedHtml) {
                isRestoringScroll = true
                view.tag = renderedHtml
                view.loadDataWithBaseURL(
                    ReaderHtmlBuilder.BASE_URL,
                    renderedHtml,
                    "text/html",
                    "UTF-8",
                    null
                )
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun createHardenedReaderWebView(
    context: android.content.Context,
    fontsProvider: () -> List<CustomFontEntity>,
    isRestoringProvider: () -> Boolean,
    onPageFinished: (WebView) -> Unit,
    onScrollRatioChanged: (Float) -> Unit
): WebView {
    return WebView(context).apply {
        webViewClient = CustomFontWebViewClient(
            context = context,
            fontsProvider = fontsProvider,
            onPageFinishedCallback = { finishedView, _ ->
                finishedView?.let(onPageFinished)
            }
        )
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            allowContentAccess = false
            domStorageEnabled = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        WebViewScrollPositionHelper.attachScrollListener(
            webView = this,
            isRestoring = isRestoringProvider,
            onScrollRatioChanged = onScrollRatioChanged
        )
    }
}

internal fun buildHtmlForReader(
    content: String,
    theme: ReaderTheme,
    typography: ReaderTypography,
    customFonts: List<CustomFontEntity> = emptyList()
): String {
    val style = ReaderHtmlStyle(
        fontKey = typography.fontFamilyKey,
        fontSizePx = typography.fontSize,
        lineHeight = typography.lineHeight,
        backgroundColorHex = theme.backgroundColor.toHexColor(),
        textColorHex = theme.textColor.toHexColor(),
        linkColorHex = theme.linkColor.toHexColor(),
        marginVerticalPx = typography.marginVertical,
        marginHorizontalPx = typography.marginHorizontal,
        textAlignCss = typography.textAlign.name.lowercase(),
        defaultFontKey = ReaderFontConstants.FONT_SERIF
    )
    return ReaderHtmlBuilder.buildHtml(
        content = content,
        style = style,
        customFonts = customFonts
    )
}

private fun Color.toHexColor(): String {
    val intColor = (alpha * 255).toInt() shl 24 or
        ((red * 255).toInt() shl 16) or
        ((green * 255).toInt() shl 8) or
        (blue * 255).toInt()
    return String.format("#%06X", 0xFFFFFF and intColor)
}

@Composable
internal fun ComicPageView(
    imageUrl: String?,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (imageUrl != null) {
            coil.compose.AsyncImage(
                    
                model = imageUrl,
                contentDescription = "Media image",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit
            )
        } else {
            CircularProgressIndicator(color = MediaColors.AccentPrimary)
        }
    }
}

// =============================================================================
// TOP BAR
// =============================================================================


// =============================================================================
// BOTTOM BAR
// =============================================================================


// =============================================================================
// TABLE OF CONTENTS SHEET
// =============================================================================


// =============================================================================
// SETTINGS SHEET
// =============================================================================


@Composable
internal fun ThemeButton(
    theme: ReaderTheme,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .minScalableHeight(56.dp)
            .clip(RoundedCornerShape(MediaCorners.MD))
            .clickable(onClick = onClick)
            .border(
                width = if (isSelected) 2.dp else 0.dp,
                color = if (isSelected) MediaColors.AccentPrimary else Color.Transparent,
                shape = RoundedCornerShape(MediaCorners.MD)
            ),
        color = theme.backgroundColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "Aa",
                color = theme.textColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// =============================================================================
// DATA MODELS
// =============================================================================

data class ReaderState(
    val title: String,
    val author: String?,
    val currentContent: ReaderContent,
    val currentPage: Int,
    val totalPages: Int,
    val chapters: List<ChapterInfo>,
    val currentChapterIndex: Int,
    val currentChapter: ChapterInfo? = chapters.getOrNull(currentChapterIndex),
    val chapterProgress: Float = 0f,
    val overallProgress: Float = 0f,
    val theme: ReaderTheme = ReaderTheme.Dark,
    val typography: ReaderTypography = ReaderTypography(),
    val bookmarks: List<BookmarkInfo> = emptyList(),
    val isCurrentPageBookmarked: Boolean = false,
    val isTtsActive: Boolean = false,
    val isComic: Boolean = false,
    val pdfFilePath: String? = null,
    val degradedParseWarning: String? = null,
    val customFonts: List<CustomFontEntity> = emptyList(),
    val canUseBookSpecificSettings: Boolean = false,
    val useBookSpecificSettings: Boolean = false,
    val pendingScrollRatio: Float = 0f,
    val scrollRestoreVersion: Long = 0L
)

data class ReaderContent(
    val text: String = "",
    val imageUrl: String? = null,
    val htmlContent: String? = null,
    val imageUrls: List<String> = emptyList() // For comics - list of page image paths
)

data class ChapterInfo(
    val id: String,
    val title: String,
    val startPage: Int,
    val endPage: Int,
    val progress: Float = 0f
)

data class BookmarkInfo(
    val id: String,
    val page: Int,
    val chapter: String,
    val excerpt: String,
    val timestamp: Long
)

data class ReaderTheme(
    val name: String,
    val backgroundColor: Color,
    val textColor: Color,
    val linkColor: Color = MediaColors.AccentPrimary
) {
    companion object {
        val Dark = ReaderTheme(
            name = "Dark",
            backgroundColor = MediaColors.Background,
            textColor = MediaColors.TextPrimary
        )
        
        val Light = ReaderTheme(
            name = "Light",
            backgroundColor = Color(0xFFFAFAFA),
            textColor = Color(0xFF1A1A1A)
        )
        
        val Sepia = ReaderTheme(
            name = "Sepia",
            backgroundColor = Color(0xFFF5E6D3),
            textColor = Color(0xFF5B4636)
        )
        
        val Black = ReaderTheme(
            name = "Black",
            backgroundColor = Color.Black,
            textColor = Color(0xFFCCCCCC)
        )
        
        val presets = listOf(Light, Sepia, Dark, Black)
    }
}

data class ReaderTypography(
    val fontSize: Int = 16,
    val lineHeight: Float = 1.6f,
    val letterSpacing: Float = 0f,
    val marginHorizontal: Int = 16,
    val marginVertical: Int = 24,
    val textAlign: TextAlignment = TextAlignment.LEFT,
    val fontFamilyKey: String = ReaderFontConstants.FONT_SERIF,
    val fontFamily: FontFamily = FontFamily.Serif
)

enum class TextAlignment {
    LEFT, CENTER, RIGHT, JUSTIFY
}
