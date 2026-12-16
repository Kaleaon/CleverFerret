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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import com.universalmedialibrary.ui.media.navigation.libraryTypeOptions
import com.universalmedialibrary.ui.media.screens.LibraryMediaTypeOption
import com.universalmedialibrary.ui.modern.books.ModernBookshelfScreen
import com.universalmedialibrary.ui.modern.radio.ModernOldTimeRadioSeriesDetailScreen
import com.universalmedialibrary.ui.modern.reader.ModernComicReaderScreen
import com.universalmedialibrary.ui.modern.stats.ModernReadingStatsScreen
import com.universalmedialibrary.ui.reader.ReadingStatisticsViewModel
import com.universalmedialibrary.ui.reader.toModernReadingStatsUiState

fun NavGraphBuilder.legacyContentRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    composable("bookshelf") {
        ModernBookshelfScreen(
            navController = navController,
            libraryId = 1L
        )
    }

    composable("otr_series_detail/{seriesTitle}") { backStackEntry ->
        val seriesTitle = Uri.decode(backStackEntry.arguments?.getString("seriesTitle") ?: "")
        ModernOldTimeRadioSeriesDetailScreen(
            seriesTitle = seriesTitle,
            onNavigateBack = { navController.popBackStack() },
            onNavigateToPlayer = { episodeId ->
                navController.navigate("player/audio/otr?episodeId=$episodeId")
            }
        )
    }

    composable("comic_reader/{uriString}/{fileName}") { backStackEntry ->
        val uriString = Uri.decode(backStackEntry.arguments?.getString("uriString") ?: "")
        val fileName = Uri.decode(backStackEntry.arguments?.getString("fileName") ?: "")
        ModernComicReaderScreen(
            uriString = uriString,
            fileName = fileName,
            onBack = { navController.popBackStack() }
        )
    }

    composable("webfiction_manager") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.WEB_FICTION) {
                popUpTo("webfiction_manager") { inclusive = true }
            }
        }
    }
    
    composable("story_manager") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.WEB_FICTION) {
                popUpTo("story_manager") { inclusive = true }
            }
        }
    }
    
    composable(
        route = "webfiction_story/{mediaId}",
        arguments = listOf(
            navArgument("mediaId") { type = NavType.StringType },
            navArgument("mediaType") {
                type = NavType.StringType
                defaultValue = "webfiction"
            }
        )
    ) { backStackEntry ->
        val mediaId = backStackEntry.arguments?.getString("mediaId").orEmpty()
        LaunchedEffect(mediaId) {
            if (mediaId.isNotBlank()) {
                navController.navigate(MediaRoutes.readerRoute("webfiction", Uri.encode(mediaId))) {
                    popUpTo("webfiction_story/{mediaId}") { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.popBackStack()
            }
        }
    }
    
    composable("web_comic_downloader") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.WEB_FICTION) {
                popUpTo("web_comic_downloader") { inclusive = true }
            }
        }
    }
    
    composable("metabods_tag_browser") {
        com.universalmedialibrary.ui.webfiction.UniversalTagBrowserScreen(
            initialSiteType = com.universalmedialibrary.services.webfiction.WebFictionSiteType.METABODS,
            navController = navController
        )
    }
    
    composable("universal_tag_browser") {
        com.universalmedialibrary.ui.webfiction.UniversalTagBrowserScreen(
            navController = navController
        )
    }
    
    composable("hivefy_music") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.MUSIC) {
                popUpTo("hivefy_music") { inclusive = true }
            }
        }
    }
    
    composable("opds_catalog") {
        val viewModel: OPDSViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        OPDSBrowserScreen(
            state = state,
            onCatalogClick = { catalog -> viewModel.openCatalog(catalog) },
            onEntryClick = { entry ->
                if (entry.isDownloadable) {
                    viewModel.download(entry)
                } else {
                    navController.navigate(MediaRoutes.mediaDetailRoute("opds", entry.id))
                }
            },
            onSearch = { query -> viewModel.search(query) },
            onAddCatalog = { url -> viewModel.addCatalog(url) },
            onBackClick = { 
                if (!viewModel.navigateBack()) {
                    navController.popBackStack()
                }
            }
        )
    }
    
    composable("storage_browser") {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        
        com.universalmedialibrary.ui.filepicker.EnhancedFileBrowser(
            onFileSelected = { file ->
                // Import the selected file to library
                scope.launch {
                    try {
                        val uri = android.net.Uri.fromFile(file)
                        val mediaType = when {
                            file.extension.lowercase() in listOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "rtf", "doc", "docx") -> "BOOK"
                            file.extension.lowercase() in listOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav", "wma") -> "MUSIC"
                            file.extension.lowercase() in listOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v") -> "VIDEO"
                            file.extension.lowercase() in listOf("cbz", "cbr", "cb7", "cbt") -> "COMIC"
                            else -> "DOCUMENT"
                        }
                        onShowSnackbar("Importing ${file.name}...")
                        
                        // Navigate to appropriate detail/reader based on type
                        when (mediaType) {
                            "BOOK", "COMIC", "DOCUMENT" -> {
                                val encodedUri = java.net.URLEncoder.encode(uri.toString(), "UTF-8")
                                val encodedName = java.net.URLEncoder.encode(file.name, "UTF-8")
                                navController.navigate("document-reader/$encodedUri/$encodedName")
                            }
                            else -> {
                                onShowSnackbar("Added ${file.name} to library")
                            }
                        }
                    } catch (e: Exception) {
                        onShowSnackbar("Error importing file: ${e.message}")
                    }
                }
            },
            onFolderSelected = { folder ->
                onShowSnackbar("Folder: ${folder.name}")
            }
        )
    }
    
    composable("reading_statistics") {
        val viewModel: ReadingStatisticsViewModel = hiltViewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        LaunchedEffect(Unit) {
            viewModel.loadStatistics()
        }

        val modernState = remember(uiState) {
            uiState.toModernReadingStatsUiState()
        }

        ModernReadingStatsScreen(
            state = modernState,
            onBack = { navController.popBackStack() },
            onShare = {
                onShowSnackbar("Reading statistics shared")
            }
        )
    }
    
    composable("free_audiobooks") {
        val badgeViewModel: com.universalmedialibrary.ui.metadata.review.PendingMetadataBadgeViewModel = hiltViewModel()
        val pendingCount by badgeViewModel.pendingCount.collectAsStateWithLifecycle()
        MediaDiscoverScreen(
            onNavigate = navController::navigate,
            onBackClick = { navController.popBackStack() },
            pendingMetadataReviewCount = pendingCount
        )
    }
    
    composable("free_music") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.MUSIC) {
                popUpTo("free_music") { inclusive = true }
            }
        }
    }
    
    composable("free_media") {
        com.universalmedialibrary.ui.media.FreeMediaScreen(
            onBack = { navController.popBackStack() }
        )
    }
    
    composable("podcasts") {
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
                navController.navigate(MediaRoutes.mediaDetailRoute("podcast", show.id))
            },
            onEpisodeClick = { episode ->
                navController.navigate(MediaRoutes.mediaDetailRoute("episode", episode.id))
            },
            onPlayEpisode = { episode -> viewModel.playEpisode(episode) },
            onDownloadEpisode = { episode -> viewModel.downloadEpisode(episode) },
            onDiscoverClick = { navController.navigate(MediaRoutes.PODCAST_DISCOVER) },
            onImportOPML = { importLauncher.launch("*/*") },
            onExportOPML = { exportLauncher.launch("podcasts.opml") },
            onBackClick = { navController.popBackStack() },
            onSearchClick = { navController.navigate(MediaRoutes.SEARCH) }
        )
    }
    
    composable("radio") {
        com.universalmedialibrary.ui.radio.EnhancedRadioScreen(
            onNavigateBack = { navController.popBackStack() }
        )
    }
    
    composable("visualizer") {
        com.universalmedialibrary.ui.visualizer.VisualizerScreen(
            onBack = { navController.popBackStack() }
        )
    }
    
    composable("ambient") {
        val viewModel: AmbientViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaAmbientScreen(
            state = state,
            onSoundToggle = { sound -> viewModel.toggleSound(sound) },
            onVolumeChange = { sound, volume -> viewModel.setVolume(sound, volume) },
            onPresetSelect = { preset -> viewModel.applyPreset(preset) },
            onSavePreset = { name -> viewModel.savePreset(name) },
            onBackClick = { navController.popBackStack() }
        )
    }
    
    composable("music") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.MUSIC) {
                popUpTo("music") { inclusive = true }
            }
        }
    }
    
    composable("collections") {
        val viewModel: CollectionsViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
        MediaCollectionsScreen(
            state = state,
            onCollectionClick = { collection ->
                navController.navigate(MediaRoutes.collectionDetailRoute(collection.id))
            },
            onCreateCollection = { name -> viewModel.createCollection(name) },
            onBackClick = { navController.popBackStack() }
        )
    }
    
    // Legacy library detail routes (library_details/{typeId} pattern)
    composable("library_details/{typeId}") { backStackEntry ->
        val typeId = backStackEntry.arguments?.getString("typeId") ?: "1"
        val mediaType = when (typeId) {
            "1" -> "book"
            "2" -> "audiobook"
            "3" -> "comic"
            "4" -> "movie"
            "5" -> "tv_show"
            "7" -> "document"
            else -> "book"
        }
        val viewModel: MediaLibraryViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        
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
                onBulkRemove = { viewModel.bulkRemove() }
            )
        }
    }
    
    // Legacy detail route
    composable("detail/{itemId}") { backStackEntry ->
        val itemId = backStackEntry.arguments?.getString("itemId") ?: ""
        val viewModel: MediaDetailViewModel = hiltViewModel()
        val vmState by viewModel.uiState.collectAsStateWithLifecycle()
        
        val screenState = MediaDetailState(
            item = MediaDetailItem(
                id = itemId,
                title = vmState.title,
                description = vmState.description,
                imageUrl = vmState.imageUrl,
                mediaType = MediaType.UNKNOWN
            ),
            isLoading = vmState.isLoading
        )
        
        MediaDetailScreen(
            state = screenState,
            onBackClick = { navController.popBackStack() },
            onPlayClick = { },
            onChapterClick = { },
            onRelatedItemClick = { item ->
                navController.navigate(MediaRoutes.mediaDetailRoute(item.mediaType.routeName, item.id))
            },
            onAddToCollectionClick = { },
            onShareClick = { },
            onDownloadClick = { viewModel.download() }
        )
    }
    
    // Metadata editor route
    composable("metadata_editor/{itemId}") { backStackEntry ->
        val itemId = backStackEntry.arguments?.getString("itemId") ?: ""
        com.universalmedialibrary.ui.metadata.MetadataEditorScreen(
            itemId = itemId.toLongOrNull() ?: 0L,
            onSave = { navController.popBackStack() },
            onCancel = { navController.popBackStack() }
        )
    }
    
    composable("fanfiction_download") {
        LaunchedEffect(Unit) {
            navController.navigate(MediaRoutes.WEB_FICTION) {
                popUpTo("fanfiction_download") { inclusive = true }
            }
        }
    }
    
    // =====================================================================
}
