package com.universalmedialibrary.ui.media.navigation.graphs

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.*
import androidx.navigation.compose.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.BuildConfig
import com.universalmedialibrary.R
import com.universalmedialibrary.ui.media.components.MediaType
import com.universalmedialibrary.ui.media.player.*
import com.universalmedialibrary.ui.media.screens.*
import com.universalmedialibrary.ui.media.viewmodels.*
import com.universalmedialibrary.debug.ui.DebugMenuScreen
import com.universalmedialibrary.ui.components.NavigationItems
import com.universalmedialibrary.ui.components.UiErrorBoundary
import com.universalmedialibrary.ui.main.MainViewModel
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import com.universalmedialibrary.ui.theme.toCleverFerretTheme
import com.universalmedialibrary.ui.reader.DocumentReaderScreen
import com.universalmedialibrary.ui.reader.EPUBReaderScreen
import com.universalmedialibrary.ui.reader.EnhancedPDFReaderScreen
import kotlinx.coroutines.launch
import java.io.File
import com.universalmedialibrary.ui.media.navigation.MediaRoutes

fun NavGraphBuilder.playerRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    composable(
        route = "${MediaRoutes.READER}?chapter={chapter}",
        arguments = listOf(
            navArgument("mediaType") { type = NavType.StringType },
            navArgument("mediaId") { type = NavType.StringType },
            navArgument("chapter") { 
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) { backStackEntry ->
        val viewModel: ReaderViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        // Handle chapter parameter if provided (expects chapter index as string)
        val chapterParam = backStackEntry.arguments?.getString("chapter")
        LaunchedEffect(chapterParam) {
            chapterParam?.toIntOrNull()?.let { chapterIndex ->
                viewModel.goToChapter(chapterIndex)
            }
        }
        
        UiErrorBoundary(
            boundaryName = "ReaderBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            val pdfPath = resolvePdfRoutePath(state)
            if (pdfPath != null) {
                EnhancedPDFReaderScreen(
                    pdfFilePath = pdfPath,
                    onBack = { navController.popBackStack() }
                )
            } else {
                MediaReaderScreen(
                    state = state,
                    onPageChange = { viewModel.goToPage(it) },
                    onChapterChange = { viewModel.goToChapter(it) },
                    onBookmarkToggle = { viewModel.toggleBookmark() },
                    onTocOpen = { /* Handled by sheet in screen */ },
                    onSettingsOpen = { /* Handled by sheet in screen */ },
                    onSearch = { /* Show search dialog */ },
                    onClose = { navController.popBackStack() },
                    onTextSelect = { text, start, end -> viewModel.selectText(text, start, end) },
                    onTtsToggle = { viewModel.toggleTts() },
                    settingsCallbacks = ReaderSettingsCallbacks(
                        onThemeChange = { viewModel.updateTheme(it) },
                        onTypographyChange = { viewModel.updateTypography(it) },
                        onFontFamilyChange = { viewModel.updateFontFamily(it) },
                        onImportFont = { viewModel.importCustomFont(it) },
                        onScopeChange = { viewModel.setBookSpecificScope(it) }
                    ),
                    scrollCallbacks = ReaderScrollCallbacks(
                        onScrollRatioChanged = { viewModel.onScrollRatioChanged(it) },
                        onFlushProgress = { viewModel.flushReadingProgress() }
                    )
                )
            }
        }
    }
    
    composable(
        route = MediaRoutes.PODCAST_PLAYER,
        arguments = listOf(navArgument("episodeId") { type = NavType.StringType })
    ) { backStackEntry ->
        val episodeId = backStackEntry.arguments?.getString("episodeId")?.toLongOrNull() ?: -1L
        UiErrorBoundary(
            boundaryName = "PodcastPlayerBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            com.universalmedialibrary.ui.podcast.PodcastPlayerScreen(
                episodeId = episodeId,
                onBack = { navController.popBackStack() },
                onNavigateToVisualizer = { navController.navigate(MediaRoutes.VISUALIZER) }
            )
        }
    }

    composable(
        route = "${MediaRoutes.AUDIO_PLAYER}?mediaId={mediaId}",
        arguments = listOf(
            navArgument("playerType") { type = NavType.StringType },
            navArgument("mediaId") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) { backStackEntry ->
        val playerType = backStackEntry.arguments?.getString("playerType") ?: "music"
        val mediaId = backStackEntry.arguments?.getString("mediaId")
        UiErrorBoundary(
            boundaryName = "AudioPlayerBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            com.universalmedialibrary.ui.music.UnifiedMusicPlayerScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToQueue = { navController.navigate(MediaRoutes.AUDIO_QUEUE) },
                onNavigateToAlbum = { albumId -> navController.navigate(MediaRoutes.mediaDetailRoute("album", albumId)) },
                onNavigateToVisualizer = { navController.navigate(MediaRoutes.VISUALIZER) },
                playerType = playerType,
                mediaId = mediaId
            )
        }
    }

    composable(route = MediaRoutes.AUDIO_QUEUE) {
        val viewModel: com.universalmedialibrary.ui.music.MusicPlayerViewModel = hiltViewModel()
        val queue by viewModel.queue.collectAsStateWithLifecycle()
        val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
        val currentIndex = queue.indexOfFirst { it.id == currentTrack?.id }

        UiErrorBoundary(
            boundaryName = "AudioQueueBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            com.universalmedialibrary.ui.music.EnhancedQueueScreen(
                queue = queue,
                currentTrackId = currentTrack?.id,
                currentIndex = currentIndex,
                onTrackClick = viewModel::skipToQueuePosition,
                onRemoveTrack = viewModel::removeFromQueueByIndex,
                onMoveTrack = viewModel::moveQueueItem,
                onClearQueue = viewModel::clearQueue,
                onShuffleQueue = viewModel::shuffleQueue,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
    
    composable(
        route = MediaRoutes.VIDEO_PLAYER,
        arguments = listOf(navArgument("videoId") { type = NavType.StringType })
    ) { backStackEntry ->
        val viewModel: VideoPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        UiErrorBoundary(
            boundaryName = "VideoPlayerBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            MediaVideoPlayerScreen(
                state = state,
                onPlayPause = { viewModel.playPause() },
                onSeek = { viewModel.seek(it) },
                onSeekRelative = { viewModel.seekRelative(it) },
                onSkipPrevious = { viewModel.skipPrevious() },
                onSkipNext = { viewModel.skipNext() },
                onSkipIntro = { viewModel.skipIntro() },
                onSubtitleChange = { viewModel.setSubtitle(it) },
                onAudioTrackChange = { viewModel.setAudioTrack(it) },
                onQualityChange = { viewModel.setQuality(it) },
                onCastClick = { /* Start casting */ },
                onPipClick = { /* Enter PiP */ },
                onClose = { navController.popBackStack() }
            )
        }
    }
    
    composable(
        route = MediaRoutes.DOCUMENT_READER,
        arguments = listOf(
            navArgument("uri") { type = NavType.StringType },
            navArgument("name") { type = NavType.StringType }
        )
    ) { backStackEntry ->
        val uriString = Uri.decode(backStackEntry.arguments?.getString("uri") ?: "")
        val fileName = Uri.decode(backStackEntry.arguments?.getString("name") ?: "")
        if (isPdfDocumentRoute(uriString = uriString, fileName = fileName)) {
            EnhancedPDFReaderScreen(
                pdfFilePath = uriString,
                onBack = { navController.popBackStack() }
            )
        } else {
            DocumentReaderScreen(
                uriString = uriString,
                fileName = fileName,
                onBack = { navController.popBackStack() }
            )
        }
    }

    composable(
        route = MediaRoutes.EPUB_READER,
        arguments = listOf(navArgument("path") { type = NavType.StringType })
    ) { backStackEntry ->
        val path = backStackEntry.arguments?.getString("path") ?: ""
        EPUBReaderScreen(
            navController = navController,
            bookUri = path
        )
    }

    composable(
        route = MediaRoutes.PDF_READER,
        arguments = listOf(navArgument("path") { type = NavType.StringType })
    ) { backStackEntry ->
        val path = backStackEntry.arguments?.getString("path") ?: ""
        val decodedPath = remember(path) { Uri.decode(path) }

        EnhancedPDFReaderScreen(
            pdfFilePath = decodedPath,
            onBack = { navController.popBackStack() }
        )
    }

    // =====================================================================
}

internal fun resolvePdfRoutePath(state: ReaderState): String? {
    return state.pdfFilePath?.trim()?.takeIf { it.isNotEmpty() }
}

internal fun isPdfDocumentRoute(uriString: String, fileName: String): Boolean {
    val cleanFileName = fileName.trim()
    val cleanUri = uriString.substringBefore('?').substringBefore('#').trim()
    return cleanFileName.endsWith(".pdf", ignoreCase = true) ||
        cleanUri.endsWith(".pdf", ignoreCase = true)
}
