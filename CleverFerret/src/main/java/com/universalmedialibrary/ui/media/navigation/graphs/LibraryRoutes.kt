package com.universalmedialibrary.ui.media.navigation.graphs

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.universalmedialibrary.services.MediaScannerService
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
import com.universalmedialibrary.ui.media.navigation.HomeSectionRouteContract
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import com.universalmedialibrary.ui.theme.toCleverFerretTheme
import com.universalmedialibrary.ui.reader.DocumentReaderScreen
import com.universalmedialibrary.ui.reader.EPUBReaderScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import com.universalmedialibrary.ui.media.navigation.libraryTypeOptions
import com.universalmedialibrary.ui.media.screens.LibraryMediaTypeOption

fun NavGraphBuilder.libraryRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    composable(MediaRoutes.LIBRARY_ROOT) {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.BOOKS) {
                launchSingleTop = true
            }
        }
    }

    composable(
        route = MediaRoutes.SEE_ALL,
        arguments = listOf(navArgument("section") { type = NavType.StringType })
    ) { backStackEntry ->
        val encodedSection = backStackEntry.arguments?.getString("section").orEmpty()
        val sectionContract = HomeSectionRouteContract.fromSection(encodedSection)
        val targetRoute = sectionContract?.let { MediaRoutes.libraryRoute(it.mediaTypeRoute) }
            ?: MediaRoutes.notFoundRoute("home/see-all/${Uri.encode(encodedSection)}")

        LaunchedEffect(targetRoute) {
            navController.navigate(targetRoute) {
                popUpTo(backStackEntry.destination.route ?: MediaRoutes.HOME) { inclusive = true }
                launchSingleTop = true
            }
        }
    }


    composable(
        route = MediaRoutes.LIBRARY,
        arguments = listOf(navArgument("mediaType") { type = NavType.StringType })
    ) { backStackEntry ->
        val mediaType = backStackEntry.arguments?.getString("mediaType") ?: "book"
        val viewModel: MediaLibraryViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        
        UiErrorBoundary(
            boundaryName = "Route:${MediaRoutes.LIBRARY}",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            MediaLibraryScreen(
                state = state,
                mediaTypeOptions = libraryTypeOptions,
                currentMediaTypeRoute = mediaType,
                onMediaTypeSelected = { selectedType ->
                    navController.navigate(MediaRoutes.libraryRoute(selectedType)) {
                        launchSingleTop = true
                    }
                },
                onItemClick = { item ->
                    navController.navigate(MediaRoutes.mediaDetailRoute(mediaType, item.id))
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
                onBulkRemove = { viewModel.bulkRemove() },
                onImportFolder = { navController.navigate(MediaRoutes.FOLDER_IMPORT) },
                onConnectServer = { navController.navigate(MediaRoutes.SETTINGS_MEDIA_SERVERS) },
                onRestoreBackup = { navController.navigate(MediaRoutes.IMPORT_EXPORT) },
                onScanStorage = {
                    triggerStorageScan(context, onShowSnackbar)
                    viewModel.refresh()
                }
            )
        }
    }
    
    // Music library with special tabbed view
    composable(MediaRoutes.MUSIC) {
        val viewModel: MusicViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        
        MusicLibraryScreen(
            state = state,
            onArtistClick = { artist ->
                navController.navigate(MediaRoutes.mediaDetailRoute("artist", artist.id))
            },
            onAlbumClick = { album ->
                navController.navigate(MediaRoutes.mediaDetailRoute("album", album.id))
            },
            onTrackClick = { track -> viewModel.playTrack(track) },
            onPlaylistClick = { playlist -> viewModel.playPlaylist(playlist) },
            onCreatePlaylist = { name -> viewModel.createPlaylist(name) },
            onShuffleAll = { viewModel.shuffleAll() },
            onBackClick = { navController.popBackStack() },
            onSearchClick = { navController.navigate(MediaRoutes.SEARCH) },
            onImportFolder = { navController.navigate(MediaRoutes.FOLDER_IMPORT) },
            onScanStorage = { triggerStorageScan(context, onShowSnackbar) }
        )
    }
    
    // Podcasts with special tabbed view
    composable(MediaRoutes.PODCASTS) {
        val viewModel: PodcastViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val coroutineScope = rememberCoroutineScope()

        val importLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri: Uri? ->
            uri?.let {
                coroutineScope.launch {
                    try {
                        val content = withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(it)?.use { inputStream ->
                                inputStream.bufferedReader().readText()
                            }
                        }
                        if (content != null) {
                            viewModel.importOpml(content)
                            onShowSnackbar("OPML imported successfully")
                        } else {
                            onShowSnackbar("Failed to import OPML: File could not be read")
                        }
                    } catch (e: Exception) {
                        onShowSnackbar("Failed to import OPML: ${e.message}")
                    }
                }
            }
        }

        val exportLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/x-opml+xml")
        ) { uri: Uri? ->
            uri?.let {
                coroutineScope.launch {
                    try {
                        val opmlContent = viewModel.exportOpml()
                        if (opmlContent.isNotBlank()) {
                            withContext(Dispatchers.IO) {
                                context.contentResolver.openOutputStream(it)?.use { outputStream ->
                                    outputStream.write(opmlContent.toByteArray())
                                }
                            }
                            onShowSnackbar("OPML exported successfully")
                        } else {
                            onShowSnackbar("No subscriptions to export or export failed")
                        }
                    } catch (e: Exception) {
                        onShowSnackbar("Failed to export OPML: ${e.message}")
                    }
                }
            }
        }

        PodcastScreen(
            state = state,
            onShowClick = { show ->
                navController.navigate(MediaRoutes.podcastDetailRoute(show.id))
            },
            onEpisodeClick = { episode ->
                navController.navigate(MediaRoutes.podcastPlayerRoute(episode.id))
            },
            onPlayEpisode = { episode -> viewModel.playEpisode(episode) },
            onDownloadEpisode = { episode -> viewModel.downloadEpisode(episode) },
            onDiscoverClick = { navController.navigate(MediaRoutes.PODCAST_DISCOVER) },
            onImportOPML = { importLauncher.launch("*/*") },
            onExportOPML = { exportLauncher.launch("podcasts.opml") },
            onBackClick = { navController.popBackStack() },
            onSearchClick = { navController.navigate(MediaRoutes.SEARCH) },
            onOpenNowPlaying = {
                state.nowPlaying?.id?.let { episodeId ->
                    navController.navigate(MediaRoutes.podcastPlayerRoute(episodeId))
                }
            },
            onPlayPause = { viewModel.togglePlayPause() },
            onSeekForward = { viewModel.seekForward() },
            onSeekBackward = { viewModel.seekBackward() },
            onReorderQueue = { from, to -> viewModel.reorderQueue(from, to) },
            onPlayNextEpisode = { episode -> viewModel.playNext(episode) },
            onAddToQueue = { episode -> viewModel.addToQueue(episode) },
            onRemoveFromQueue = { episode -> viewModel.removeFromQueue(episode) }
        )
    }
    
    // Web Fiction with special tabbed view
    composable(MediaRoutes.WEB_FICTION) {
        com.universalmedialibrary.ui.webfiction.UnifiedFanfictionHubScreen(
            navController = navController
        )
    }
    
    // Radio screen
    composable(MediaRoutes.RADIO) {
        com.universalmedialibrary.ui.radio.EnhancedRadioScreen(
            onNavigateBack = { navController.popBackStack() }
        )
    }
    
    // =====================================================================
}

private fun triggerStorageScan(
    context: Context,
    onShowSnackbar: (String) -> Unit
) {
    val intent = Intent(context, MediaScannerService::class.java).apply {
        action = MediaScannerService.ACTION_SCAN_ALL
    }
    runCatching {
        ContextCompat.startForegroundService(context, intent)
    }.onFailure {
        runCatching {
            context.startService(intent)
        }
    }
    onShowSnackbar("Scanning device storage...")
}
