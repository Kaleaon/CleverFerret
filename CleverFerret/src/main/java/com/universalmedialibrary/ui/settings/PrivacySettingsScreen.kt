package com.universalmedialibrary.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.ui.components.AppSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySettingsScreen(
    onBack: () -> Unit,
    viewModel: PrivacySettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(AppSpacing.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Medium)
        ) {
            MetadataPrivacyStatusCard(
                offlineOnlyMode = state.offlineOnlyMode,
                autoFetchMetadata = state.autoFetchMetadata
            )

            MetadataToggleRow(
                title = "Offline-only mode",
                subtitle = "Block all external metadata APIs and plugins",
                checked = state.offlineOnlyMode,
                onCheckedChange = viewModel::setOfflineOnlyMode
            )

            MetadataToggleRow(
                title = "Save history",
                subtitle = "Keep reading/listening history on-device",
                checked = state.saveHistory,
                onCheckedChange = viewModel::setSaveHistory
            )

            MetadataToggleRow(
                title = "Send analytics",
                subtitle = "Share anonymous usage analytics (disabled by default)",
                checked = state.sendAnalytics,
                onCheckedChange = viewModel::setSendAnalytics
            )
        }
    }
}
