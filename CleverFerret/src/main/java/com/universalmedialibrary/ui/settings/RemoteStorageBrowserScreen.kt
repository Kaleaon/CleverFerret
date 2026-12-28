package com.universalmedialibrary.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleverferret.core.designsystem.tokens.DesignTokensV1
import com.universalmedialibrary.ui.media.screens.MediaFileSystemBrowser

@Suppress("FunctionNaming")
@Composable
fun RemoteStorageBrowserScreen(
    onBack: () -> Unit,
    viewModel: RemoteStorageBrowserViewModel = hiltViewModel()
) {
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MediaFileSystemBrowser(
            state = browserState,
            onNavigateToPath = viewModel::navigateToPath,
            onSelectFolder = viewModel::selectFolderForImport,
            onSelectFile = {},
            onMultiSelect = {},
            onBack = onBack,
            onAddAsLibrary = viewModel::addFolderAsLibrary,
            onSearchQuery = viewModel::updateSearchQuery,
            onSortChange = viewModel::updateSortOption,
            onFilterChange = viewModel::updateTypeFilter
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = DesignTokensV1.spacing("space.16").dp)
        )
    }
}
