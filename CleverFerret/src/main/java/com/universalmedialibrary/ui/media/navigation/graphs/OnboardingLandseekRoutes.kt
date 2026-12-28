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

fun NavGraphBuilder.onboardingLandseekRoutes(
    navController: NavHostController,
    onShowSnackbar: (String) -> Unit
) {
    composable(MediaRoutes.ONBOARDING) {
        val mainViewModel: MainViewModel = hiltViewModel()
        OnboardingScreen(
            onComplete = {
                mainViewModel.completeOnboarding()
                navController.navigate(MediaRoutes.HOME) {
                    popUpTo(MediaRoutes.ONBOARDING) { inclusive = true }
                }
            },
            onImportFolder = { navController.navigate(MediaRoutes.FOLDER_IMPORT) },
            onRestoreBackup = { navController.navigate(MediaRoutes.IMPORT_EXPORT) },
            onConnectServer = { navController.navigate(MediaRoutes.SETTINGS_MEDIA_SERVERS) }
        )
    }
    
    // =====================================================================
    // WORK WITH LANDSEEK
    // =====================================================================

    composable(MediaRoutes.LANDSEEK) {
        val context = LocalContext.current
        LaunchedEffect(Unit) {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://GitHub.com/Kaleaon/Landseek"))
                context.startActivity(intent)
            } catch (e: Exception) {
                onShowSnackbar("Could not open link")
            }
            navController.popBackStack()
        }
    }
    
    composable(MediaRoutes.ENHANCED_FILE_BROWSER) {
        com.universalmedialibrary.ui.filepicker.EnhancedStorageBrowserScreen(
            onNavigateBack = { navController.popBackStack() },
            onFilesSelected = { files -> 
                // Handle file selection/import
                navController.popBackStack()
            },
            onFoldersSelected = { folders ->
                // Handle folder selection/import  
                navController.popBackStack()
            }
        )
    }
    
    // =====================================================================
}
