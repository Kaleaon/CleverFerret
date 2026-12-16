@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.universalmedialibrary.ui.components.AppSpacing

private const val DISABLED_ROW_ALPHA = 0.5f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataSettingsScreen(
    onBack: () -> Unit,
    navController: NavController,
    viewModel: MetadataSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Metadata") },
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
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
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
                title = "Auto-fetch metadata",
                subtitle = "Fetch covers and metadata after scanning/import",
                checked = if (state.offlineOnlyMode) false else state.autoFetchMetadata,
                onCheckedChange = viewModel::setAutoFetchMetadata,
                enabled = !state.offlineOnlyMode
            )

            MetadataToggleRow(
                title = "Prefer embedded metadata",
                subtitle = "Use tags/embedded covers when available",
                checked = state.preferEmbeddedMetadata,
                onCheckedChange = viewModel::setPreferEmbeddedMetadata
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = AppSpacing.ExtraSmall))

            ListItem(
                headlineContent = { Text("API Providers") },
                supportingContent = { Text("Configure keys and providers") },
                leadingContent = { Icon(Icons.Default.Api, contentDescription = "API Providers") },
                trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = "Open API settings") },
                modifier = Modifier.clickable { navController.navigate("settings/api") }
            )
        }
    }
}

@Composable
internal fun MetadataPrivacyStatusCard(
    offlineOnlyMode: Boolean,
    autoFetchMetadata: Boolean,
    modifier: Modifier = Modifier
) {
    val (title, description) = when {
        offlineOnlyMode -> Pair(
            "Local privacy active",
            "Offline-only mode blocks all external metadata requests across imports, scans, and plugins."
        )
        !autoFetchMetadata -> Pair(
            "Manual metadata lookups only",
            "Automatic metadata fetching is off during scans and imports. Enable Offline-only mode to block manual lookups too."
        )
        else -> Pair(
            "Automatic metadata lookup active",
            "Configured external metadata providers may be queried during folder scans and imports."
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = title,
                tint = if (offlineOnlyMode || !autoFetchMetadata) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondary
                }
            )
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun MetadataToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = AppSpacing.Small)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}
