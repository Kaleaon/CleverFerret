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
import kotlinx.coroutines.launch
import java.io.File
import com.universalmedialibrary.ui.media.navigation.MediaRoutes

fun NavGraphBuilder.detailRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    composable(
        route = MediaRoutes.PODCAST_DETAIL,
        arguments = listOf(navArgument("podcastId") { type = NavType.StringType })
    ) {
        UiErrorBoundary(
            boundaryName = "PodcastDetailBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            com.universalmedialibrary.ui.podcast.PodcastDetailScreen(
                navController = navController
            )
        }
    }

    composable(
        route = MediaRoutes.MEDIA_DETAIL,
        arguments = listOf(
            navArgument("mediaType") { type = NavType.StringType },
            navArgument("mediaId") { type = NavType.StringType }
        )
    ) { backStackEntry ->
        val routeMediaType = backStackEntry.arguments?.getString("mediaType") ?: "book"
        val mediaIdParam = backStackEntry.arguments?.getString("mediaId").orEmpty()
        val parsedItemId = mediaIdParam.toLongOrNull() ?: -1L
        val viewModel: com.universalmedialibrary.ui.detail.MediaItemDetailViewModel = hiltViewModel()

        UiErrorBoundary(
            boundaryName = "MediaDetailBoundary",
            onGoHome = { navController.navigate(MediaRoutes.HOME) },
        ) {
            com.universalmedialibrary.ui.detail.MediaItemDetailScreen(
                itemId = parsedItemId,
                onNavigateBack = { navController.popBackStack() },
                onOpenMedia = { openedItemId ->
                    val openedIdStr = openedItemId.toString()
                    val resolvedType = viewModel.uiState.value.mediaItem?.mediaType
                        ?.takeIf { it.isNotBlank() }
                        ?.let(MediaRoutes::routeNameForMediaType)
                        ?: routeMediaType.lowercase()
                    when (resolvedType) {
                        "book", "comic", "document", "webfiction", "fanfiction" -> {
                            navController.navigate(MediaRoutes.readerRoute(resolvedType, openedIdStr))
                        }
                        "audiobook" -> {
                            navController.navigate(MediaRoutes.audioPlayerRoute("audiobook", openedIdStr))
                        }
                        "music", "album", "artist" -> {
                            navController.navigate(MediaRoutes.audioPlayerRoute("music", openedIdStr))
                        }
                        "podcast", "episode" -> {
                            navController.navigate(MediaRoutes.audioPlayerRoute("podcast", openedIdStr))
                        }
                        "movie", "tv_show", "video" -> {
                            navController.navigate(MediaRoutes.videoPlayerRoute(openedIdStr))
                        }
                        else -> {
                            navController.navigate(MediaRoutes.readerRoute(resolvedType, openedIdStr))
                        }
                    }
                },
                onEditMetadata = { editItemId ->
                    navController.navigate(MediaRoutes.metadataEditorRoute(editItemId.toString()))
                },
                viewModel = viewModel
            )
        }
    }
    
    composable(
        route = MediaRoutes.METADATA_EDITOR,
        arguments = listOf(navArgument("itemId") { type = NavType.StringType })
    ) { backStackEntry ->
        val itemId = backStackEntry.arguments?.getString("itemId") ?: ""
        com.universalmedialibrary.ui.metadata.MetadataEditorScreen(
            itemId = itemId.toLongOrNull() ?: 0L,
            onSave = { navController.popBackStack() },
            onCancel = { navController.popBackStack() }
        )
    }

    // =====================================================================
}
