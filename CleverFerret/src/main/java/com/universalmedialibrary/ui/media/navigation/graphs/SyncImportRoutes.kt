package com.universalmedialibrary.ui.media.navigation.graphs

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.universalmedialibrary.ui.filepicker.EnhancedFileBrowser
import com.universalmedialibrary.ui.folderimport.FolderImportScreen
import com.universalmedialibrary.ui.media.MediaSyncScreen
import com.universalmedialibrary.ui.media.MediaSyncViewModel
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import com.universalmedialibrary.ui.metadata.review.MetadataReviewQueueScreen
import com.universalmedialibrary.ui.metadata.review.MetadataReviewQueueViewModel
import com.universalmedialibrary.ui.settings.ImportExportScreen
import java.net.URLEncoder
import kotlinx.coroutines.launch

fun NavGraphBuilder.syncImportRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit,
    onShowSnackbarWithAction: (String, String, () -> Unit) -> Unit = { message, _, _ ->
        onShowSnackbar(message)
    }
) {
    composable(MediaRoutes.SYNC) {
        val viewModel: MediaSyncViewModel = hiltViewModel()

        MediaSyncScreen(
            onBackClick = { navController.popBackStack() },
            viewModel = viewModel
        )
    }
    
    composable(MediaRoutes.IMPORT_EXPORT) {
        ImportExportScreen(
            onNavigateBack = { navController.popBackStack() }
        )
    }
    
    // Enhanced Folder Import Screen with metadata fetching
    composable(MediaRoutes.FOLDER_IMPORT) {
        FolderImportScreen(
            onBack = { navController.popBackStack() },
            onImportComplete = {
                navController.popBackStack()
                onShowSnackbarWithAction(
                    "Import complete! Review staged metadata.",
                    "Review"
                ) {
                    navController.navigate(MediaRoutes.METADATA_REVIEW_QUEUE)
                }
            }
        )
    }

    // Interactive Metadata Review Queue
    composable(MediaRoutes.METADATA_REVIEW_QUEUE) {
        val viewModel: MetadataReviewQueueViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()

        MetadataReviewQueueScreen(
            state = state,
            onBackClick = { navController.popBackStack() },
            onFilterChange = { filter -> viewModel.setFilter(filter) },
            onMediaKindFilterChange = { kind -> viewModel.setMediaKindFilter(kind) },
            onApproveCandidate = { id -> viewModel.approveCandidate(id) },
            onApproveAll = { viewModel.approveAllVisible() },
            onDiscardCandidate = { id -> viewModel.discardCandidate(id) },
            onDiscardAll = { viewModel.discardAllVisible() },
            onSelectCandidateForEdit = { candidate -> viewModel.selectCandidateForEdit(candidate) },
            onSaveAndApproveEdited = { candidate -> viewModel.saveAndApproveEditedCandidate(candidate) },
            onSelectAlternative = { candidateId, field, alt ->
                viewModel.selectAlternative(candidateId, field, alt)
            },
            onToggleFieldLock = { candidateId, field ->
                viewModel.toggleFieldLock(candidateId, field)
            },
            onSaveAndApproveEditedWithLock = { candidate, lockEditedFields ->
                viewModel.saveAndApproveEditedCandidate(candidate, lockEditedFields)
            }
        )
    }

    composable(MediaRoutes.FILE_BROWSER) {
        val scope = rememberCoroutineScope()
        
        EnhancedFileBrowser(
            onFileSelected = { file ->
                // Import the selected file to library
                scope.launch {
                    try {
                        val uri = Uri.fromFile(file)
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
                            "BOOK" -> {
                                // Open book reader directly
                                val encodedUri = URLEncoder.encode(uri.toString(), "UTF-8")
                                val encodedName = URLEncoder.encode(file.name, "UTF-8")
                                navController.navigate("document-reader/$encodedUri/$encodedName")
                            }
                            "COMIC" -> {
                                val encodedUri = URLEncoder.encode(uri.toString(), "UTF-8")
                                val encodedName = URLEncoder.encode(file.name, "UTF-8")
                                navController.navigate("document-reader/$encodedUri/$encodedName")
                            }
                            "MUSIC", "VIDEO" -> {
                                onShowSnackbar("Added ${file.name} to library")
                            }
                            else -> {
                                val encodedUri = URLEncoder.encode(uri.toString(), "UTF-8")
                                val encodedName = URLEncoder.encode(file.name, "UTF-8")
                                navController.navigate("document-reader/$encodedUri/$encodedName")
                            }
                        }
                    } catch (e: Exception) {
                        onShowSnackbar("Error importing file: ${e.message}")
                    }
                }
            },
            onFolderSelected = { folder ->
                // Navigate to enhanced folder import for bulk import
                navController.navigate(MediaRoutes.FOLDER_IMPORT)
            }
        )
    }
    
    // =====================================================================
}
