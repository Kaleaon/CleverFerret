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
import com.universalmedialibrary.ui.media.navigation.libraryTypeOptions
import com.universalmedialibrary.ui.media.screens.LibraryMediaTypeOption
fun NavGraphBuilder.legacyRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    // =====================================================================
    
    // Legacy player routes
    composable("video_player/{videoId}") { backStackEntry ->
        val videoId = backStackEntry.arguments?.getString("videoId") ?: ""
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
    
    composable("music_player") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.audioPlayerRoute("music")) {
                popUpTo("music_player") { inclusive = true }
            }
        }
    }
    
    composable("podcast_player/{episodeId}") { backStackEntry ->
        val viewModel: AudioPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        UiErrorBoundary(
            boundaryName = "AudioPlayerBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            MediaAudioPlayerScreen(
                state = state,
                onPlayPause = { viewModel.playPause() },
                onSeek = { viewModel.seek(it) },
                onSkipPrevious = { viewModel.skipPrevious() },
                onSkipNext = { viewModel.skipNext() },
                onRewind = { viewModel.rewind() },
                onFastForward = { viewModel.fastForward() },
                onSpeedChange = { viewModel.setPlaybackSpeed(it) },
                onShuffleToggle = { viewModel.toggleShuffle() },
                onRepeatToggle = { viewModel.toggleRepeat() },
                onSleepTimer = { viewModel.setSleepTimer(it) },
                onSkipSilenceToggle = { viewModel.toggleSkipSilence() },
                onQueueOpen = { /* Handled by sheet in screen */ },
                onChaptersOpen = { /* Handled by sheet in screen */ },
                onCastClick = { /* Start casting */ },
                onClose = { navController.popBackStack() }
            )
        }
    }
    
    composable("audio_player/{path}") { backStackEntry ->
        val viewModel: AudioPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        UiErrorBoundary(
            boundaryName = "AudioPlayerBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            MediaAudioPlayerScreen(
                state = state,
                onPlayPause = { viewModel.playPause() },
                onSeek = { viewModel.seek(it) },
                onSkipPrevious = { viewModel.skipPrevious() },
                onSkipNext = { viewModel.skipNext() },
                onRewind = { viewModel.rewind() },
                onFastForward = { viewModel.fastForward() },
                onSpeedChange = { viewModel.setPlaybackSpeed(it) },
                onShuffleToggle = { viewModel.toggleShuffle() },
                onRepeatToggle = { viewModel.toggleRepeat() },
                onSleepTimer = { viewModel.setSleepTimer(it) },
                onSkipSilenceToggle = { viewModel.toggleSkipSilence() },
                onQueueOpen = { /* Handled by sheet in screen */ },
                onChaptersOpen = { /* Handled by sheet in screen */ },
                onCastClick = { /* Start casting */ },
                onClose = { navController.popBackStack() }
            )
        }
    }
    
    // Legacy detail routes
    composable(
        route = "podcast_detail/{podcastId}",
        arguments = listOf(navArgument("podcastId") { type = NavType.StringType })
    ) { backStackEntry ->
        val podcastId = backStackEntry.arguments?.getString("podcastId").orEmpty()
        LaunchedEffect(podcastId) {
            if (podcastId.isNotBlank()) {
                navController.navigate(MediaRoutes.podcastDetailRoute(Uri.encode(podcastId))) {
                    popUpTo("podcast_detail/{podcastId}") { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.popBackStack()
            }
        }
    }
    
    composable(
        route = "book_details/{bookId}",
        arguments = listOf(navArgument("bookId") { type = NavType.StringType })
    ) { backStackEntry ->
        val bookId = backStackEntry.arguments?.getString("bookId").orEmpty()
        LaunchedEffect(bookId) {
            if (bookId.isNotBlank()) {
                navController.navigate(MediaRoutes.mediaDetailRoute("book", Uri.encode(bookId))) {
                    popUpTo("book_details/{bookId}") { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.popBackStack()
            }
        }
    }
    
    composable(
        route = "album/{albumId}",
        arguments = listOf(navArgument("albumId") { type = NavType.StringType })
    ) { backStackEntry ->
        val albumId = backStackEntry.arguments?.getString("albumId").orEmpty()
        LaunchedEffect(albumId) {
            if (albumId.isNotBlank()) {
                navController.navigate(MediaRoutes.mediaDetailRoute("album", Uri.encode(albumId))) {
                    popUpTo("album/{albumId}") { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.popBackStack()
            }
        }
    }
    
    composable(
        route = "artist/{artistId}",
        arguments = listOf(navArgument("artistId") { type = NavType.StringType })
    ) { backStackEntry ->
        val artistId = backStackEntry.arguments?.getString("artistId").orEmpty()
        LaunchedEffect(artistId) {
            if (artistId.isNotBlank()) {
                navController.navigate(MediaRoutes.mediaDetailRoute("artist", Uri.encode(artistId))) {
                    popUpTo("artist/{artistId}") { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.popBackStack()
            }
        }
    }
    
    composable("genre/{genreId}") { backStackEntry ->
        val genreId = backStackEntry.arguments?.getString("genreId") ?: ""
        val viewModel: MediaLibraryViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaLibraryScreen(
            state = state,
            onItemClick = { item ->
                navController.navigate(MediaRoutes.mediaDetailRoute("music", item.id))
            },
            onBackClick = { navController.popBackStack() },
            onSearchClick = { navController.navigate(MediaRoutes.SEARCH) },
            onFilterChange = { viewModel.setFilter(it) },
            onSortChange = { viewModel.setSort(it) },
            onViewModeChange = { viewModel.setViewMode(it) },
            onRefresh = { viewModel.refresh() },
            onItemLongClick = { viewModel.enterSelectionMode(it.id) },
            onToggleItemSelection = { viewModel.toggleItemSelection(it.id) },
            onSelectAll = { viewModel.selectAll() },
            onClearSelection = { viewModel.clearSelection() },
            onBulkFavorite = { viewModel.bulkFavorite() },
            onBulkMarkCompleted = { viewModel.bulkMarkCompleted() },
            onBulkAddToCollection = { viewModel.bulkAddToCollection(it) },
            onBulkRemove = { viewModel.bulkRemove() }
        )
    }
    
    // Legacy reader routes
    composable("reader/{mediaId}") { backStackEntry ->
        val mediaId = backStackEntry.arguments?.getString("mediaId") ?: ""
        val viewModel: ReaderViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaReaderScreen(
            state = state,
            onPageChange = { viewModel.goToPage(it) },
            onChapterChange = { viewModel.goToChapter(it) },
            onBookmarkToggle = { viewModel.toggleBookmark() },
            onTocOpen = { },
            onSettingsOpen = { },
            onSearch = { },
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
    
    composable("epub_reader/{path}") { backStackEntry ->
        val path = backStackEntry.arguments?.getString("path") ?: ""
        EPUBReaderScreen(
            navController = navController,
            bookUri = path
        )
    }
    
    composable("pdf_reader/{path}") { backStackEntry ->
        val path = backStackEntry.arguments?.getString("path") ?: ""
        val decodedPath = remember(path) { Uri.decode(path) }

        EnhancedPDFReaderScreen(
            pdfFilePath = decodedPath,
            onBack = { navController.popBackStack() }
        )
    }
    
    composable("ereader/{mediaId}") { backStackEntry ->
        val mediaId = backStackEntry.arguments?.getString("mediaId") ?: ""
        val viewModel: ReaderViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaReaderScreen(
            state = state,
            onPageChange = { viewModel.goToPage(it) },
            onChapterChange = { viewModel.goToChapter(it) },
            onBookmarkToggle = { viewModel.toggleBookmark() },
            onTocOpen = { },
            onSettingsOpen = { },
            onSearch = { },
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
    
    composable("audioplayer/{mediaId}") { backStackEntry ->
        val viewModel: AudioPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaAudioPlayerScreen(
            state = state,
            onPlayPause = { viewModel.playPause() },
            onSeek = { viewModel.seek(it) },
            onSkipPrevious = { viewModel.skipPrevious() },
            onSkipNext = { viewModel.skipNext() },
            onRewind = { viewModel.rewind() },
            onFastForward = { viewModel.fastForward() },
            onSpeedChange = { viewModel.setPlaybackSpeed(it) },
            onShuffleToggle = { viewModel.toggleShuffle() },
            onRepeatToggle = { viewModel.toggleRepeat() },
            onSleepTimer = { viewModel.setSleepTimer(it) },
            onSkipSilenceToggle = { viewModel.toggleSkipSilence() },
            onQueueOpen = { },
            onChaptersOpen = { },
            onCastClick = { },
            onClose = { navController.popBackStack() }
        )
    }
    
    composable("videoplayer/{mediaId}") { backStackEntry ->
        val viewModel: VideoPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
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
            onCastClick = { },
            onPipClick = { },
            onClose = { navController.popBackStack() }
        )
    }
    
    composable("musicplayer/{mediaId}") { backStackEntry ->
        val mediaId = backStackEntry.arguments?.getString("mediaId")
        LaunchedEffect(mediaId) {
            navController.navigate(MediaRoutes.audioPlayerRoute("music", mediaId)) {
                popUpTo("musicplayer/{mediaId}") { inclusive = true }
            }
        }
    }
    
    composable("podcastplayer/{mediaId}") { backStackEntry ->
        val viewModel: AudioPlayerViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaAudioPlayerScreen(
            state = state,
            onPlayPause = { viewModel.playPause() },
            onSeek = { viewModel.seek(it) },
            onSkipPrevious = { viewModel.skipPrevious() },
            onSkipNext = { viewModel.skipNext() },
            onRewind = { viewModel.rewind() },
            onFastForward = { viewModel.fastForward() },
            onSpeedChange = { viewModel.setPlaybackSpeed(it) },
            onShuffleToggle = { viewModel.toggleShuffle() },
            onRepeatToggle = { viewModel.toggleRepeat() },
            onSleepTimer = { viewModel.setSleepTimer(it) },
            onSkipSilenceToggle = { viewModel.toggleSkipSilence() },
            onQueueOpen = { },
            onChaptersOpen = { },
            onCastClick = { },
            onClose = { navController.popBackStack() }
        )
    }
    
    composable("magazinereader/{mediaId}") { backStackEntry ->
        val viewModel: ReaderViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaReaderScreen(
            state = state,
            onPageChange = { viewModel.goToPage(it) },
            onChapterChange = { viewModel.goToChapter(it) },
            onBookmarkToggle = { viewModel.toggleBookmark() },
            onTocOpen = { },
            onSettingsOpen = { },
            onSearch = { },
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
    
    composable("documentviewer/{mediaId}") { backStackEntry ->
        val viewModel: ReaderViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaReaderScreen(
            state = state,
            onPageChange = { viewModel.goToPage(it) },
            onChapterChange = { viewModel.goToChapter(it) },
            onBookmarkToggle = { viewModel.toggleBookmark() },
            onTocOpen = { },
            onSettingsOpen = { },
            onSearch = { },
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
    
    // Legacy browse/manager routes
}
