package com.universalmedialibrary.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.universalmedialibrary.ui.media.theme.MediaCorners
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.services.sync.*
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

private const val PERCENT_MULTIPLIER = 100
private const val MS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val MS_PER_MINUTE = 60_000L
private const val MS_PER_HOUR = 3_600_000L
private const val MS_PER_DAY = 86_400_000L
private const val CONFLICT_SUBCARD_ALPHA = 0.75f
private const val ERROR_TIP_ALPHA = 0.85f

@Suppress("LongMethod", "FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    navController: NavController,
    viewModel: SyncViewModel = hiltViewModel(),
    onNavigateToAuth: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val syncOptions by viewModel.syncOptions.collectAsStateWithLifecycle()

    var showOptions by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }

    val handleReauthenticate: () -> Unit = onNavigateToAuth ?: {
        try {
            navController.navigate(MediaRoutes.SETTINGS_ACCOUNTS)
        } catch (_: Exception) {
            navController.navigate(MediaRoutes.SETTINGS)
        }
    }

    val handleOpenImportExport: () -> Unit = {
        navController.navigate(MediaRoutes.IMPORT_EXPORT)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sync") },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showOptions = true }) {
                        Icon(Icons.Default.Settings, "Sync Settings")
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(MediaSpacing.LG),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.LG)
            ) {
                // 1. Sync Status Card
                item {
                    SyncStatusCard(
                        syncState = syncState,
                        uiState = uiState,
                        onStartSync = { viewModel.startSync() },
                        onRetry = { viewModel.startSync() },
                        onReauthenticate = handleReauthenticate
                    )
                }

                // 2. WebDAV Cloud Provider Card
                item {
                    WebDavProviderCard(
                        uiState = uiState,
                        onTestConnection = viewModel::testWebDavConnection,
                        onConfigure = { showWebDavDialog = true }
                    )
                }

                // Error Card
                if (uiState.error != null) {
                    item {
                        ErrorCard(
                            error = uiState.error!!,
                            errorType = uiState.errorType ?: classifySyncError(uiState.error),
                            isSyncing = uiState.isSyncing,
                            onRetry = { viewModel.startSync() },
                            onReauthenticate = handleReauthenticate,
                            onDismiss = viewModel::clearError
                        )
                    }
                }

                // 3. Conflict Resolution Card (side-by-side local vs cloud comparison)
                if (uiState.currentConflict != null) {
                    item {
                        ConflictCard(
                            conflict = uiState.currentConflict!!,
                            remainingConflicts = (uiState.pendingConflicts.size - 1).coerceAtLeast(0),
                            onResolve = { resolution ->
                                viewModel.handleConflict(uiState.currentConflict!!, resolution)
                            },
                            onSkip = viewModel::skipConflict
                        )
                    }
                }

                // 4. Sync Settings Card
                item {
                    SyncOptionsCard(
                        syncOptions = syncOptions,
                        onToggleAutoSync = viewModel::toggleAutoSync,
                        onToggleWifiOnly = viewModel::toggleWifiOnly,
                        onShowFullOptions = { showOptions = true }
                    )
                }

                // Offline SAF Backup Shortcut when WebDAV is not configured
                if (!uiState.webDavConfigured) {
                    item {
                        UnconfiguredCloudSyncCard(
                            message = uiState.unconfiguredMessage,
                            onOpenImportExport = handleOpenImportExport
                        )
                    }
                }

                // Last Sync Details
                if (uiState.lastSyncResult != null) {
                    item {
                        LastSyncDetailsCard(result = uiState.lastSyncResult!!)
                    }
                }
            }

            // Sync Complete Snackbar
            if (uiState.showSyncComplete) {
                Snackbar(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(MediaSpacing.LG),
                    action = {
                        TextButton(onClick = viewModel::dismissSyncComplete) {
                            Text("OK")
                        }
                    }
                ) {
                    Text("Sync completed successfully")
                }
            }

            // Options Bottom Sheet
            if (showOptions) {
                SyncOptionsBottomSheet(
                    options = syncOptions,
                    onDismiss = { showOptions = false },
                    onOptionsChange = viewModel::updateSyncOptions
                )
            }

            // WebDAV Configuration Dialog
            if (showWebDavDialog) {
                WebDavConfigDialog(
                    initialUrl = uiState.webDavServerUrl.orEmpty(),
                    initialUsername = uiState.webDavUsername,
                    isConfigured = uiState.webDavConfigured,
                    onDismiss = { showWebDavDialog = false },
                    onSave = { url, user, pass ->
                        viewModel.configureWebDav(url, user, pass)
                        showWebDavDialog = false
                    },
                    onDisconnect = {
                        viewModel.disconnectWebDav()
                        showWebDavDialog = false
                    }
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun UnconfiguredCloudSyncCard(
    message: String,
    onOpenImportExport: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Medium),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = "Cloud sync unavailable",
                modifier = Modifier.size(AppSizes.IconHuge),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(AppSpacing.Medium))
            Text(
                text = CloudSyncEngine.REMOTE_SYNC_UNCONFIGURED_STATUS,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(AppSpacing.Small))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(AppSpacing.Medium))
            Button(
                onClick = onOpenImportExport,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Backup,
                    contentDescription = null,
                    modifier = Modifier.size(AppSizes.IconSmall)
                )
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text("Open Import & Export")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SyncStatusCard(
    syncState: EnhancedSyncState,
    uiState: SyncUiState,
    onStartSync: () -> Unit,
    onRetry: () -> Unit = onStartSync,
    onReauthenticate: () -> Unit = {}
) {
    val hasError = syncState.error != null || syncState.syncStatus == SyncStatus.ERROR || uiState.error != null
    val effectiveError = uiState.error ?: syncState.error ?: syncState.errorMessage
    val effectiveErrorType = uiState.errorType ?: classifySyncError(effectiveError)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MediaCorners.LG)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.LG),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SyncStatusIcon(hasError = hasError, isLoading = syncState.isLoading)
            Spacer(modifier = Modifier.height(MediaSpacing.MD))
            SyncStatusHeadline(hasError = hasError, syncState = syncState)
            SyncStatusBody(
                hasError = hasError,
                effectiveError = effectiveError,
                effectiveErrorType = effectiveErrorType,
                syncState = syncState,
                uiState = uiState
            )
            Spacer(modifier = Modifier.height(MediaSpacing.LG))
            if (hasError) {
                SyncErrorActionButtons(
                    errorType = effectiveErrorType,
                    isSyncing = uiState.isSyncing,
                    onRetry = onRetry,
                    onReauthenticate = onReauthenticate
                )
            } else {
                NormalSyncButton(isSyncing = uiState.isSyncing, onStartSync = onStartSync)
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SyncStatusIcon(hasError: Boolean, isLoading: Boolean) {
    val icon = when {
        hasError -> Icons.Default.SyncProblem
        isLoading -> Icons.Default.Sync
        else -> Icons.Default.CloudDone
    }
    val containerColor = if (hasError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val tint = if (hasError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Box(
        modifier = Modifier
            .size(MediaSizes.IconXL)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = "Sync status",
            modifier = Modifier.size(MediaSizes.IconMD),
            tint = tint
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SyncStatusHeadline(hasError: Boolean, syncState: EnhancedSyncState) {
    val headline = when {
        syncState.isLoading -> syncState.status.ifEmpty { "Syncing..." }
        hasError -> "Sync Failed"
        syncState.lastSyncTime > 0L -> "Up to Date"
        else -> "Ready to Sync"
    }
    Text(
        text = headline,
        style = MaterialTheme.typography.titleLarge
    )
}

@Suppress("FunctionNaming")
@Composable
private fun SyncStatusBody(
    hasError: Boolean,
    effectiveError: String?,
    effectiveErrorType: SyncErrorType,
    syncState: EnhancedSyncState,
    uiState: SyncUiState
) {
    if (hasError) {
        Spacer(modifier = Modifier.height(MediaSpacing.SM))
        Text(
            text = effectiveError?.ifBlank { "Synchronization failed due to an error." }
                ?: "Synchronization failed due to an error.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(MediaSpacing.XS))
        Text(
            text = getSyncErrorDiagnosticTip(effectiveErrorType, effectiveError),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    } else {
        val lastSync = uiState.lastSyncTime?.takeIf { it > 0L } ?: syncState.lastSyncTime.takeIf { it > 0L }
        if (lastSync != null) {
            Spacer(modifier = Modifier.height(MediaSpacing.XS))
            Text(
                text = "Last sync: ${formatSyncTime(lastSync)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val syncedCount = uiState.lastSyncResult?.itemsSynced ?: syncState.itemsSynced
        val conflictsCount = uiState.pendingConflicts.size.takeIf { it > 0 }
            ?: uiState.lastSyncResult?.conflictsDetected
            ?: syncState.conflictsCount
        val hasSyncStats = uiState.lastSyncResult != null || syncedCount > 0 || conflictsCount > 0
        if (hasSyncStats && !uiState.isSyncing) {
            Spacer(modifier = Modifier.height(MediaSpacing.MD))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(MediaSpacing.MD))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$syncedCount Synced",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (conflictsCount == 1) "1 Conflict" else "$conflictsCount Conflicts",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (conflictsCount > 0) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun WebDavProviderCard(
    uiState: SyncUiState,
    onTestConnection: () -> Unit,
    onConfigure: () -> Unit
) {
    val (badgeLabel, badgeContainerColor, badgeTextColor) = when (uiState.webDavConnectionState) {
        WebDavConnectionState.CONNECTED -> Triple(
            "Connected",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        WebDavConnectionState.TESTING -> Triple(
            "Testing...",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        WebDavConnectionState.ERROR -> Triple(
            "Error",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        WebDavConnectionState.NOT_CONFIGURED -> Triple(
            "Not Configured",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MediaCorners.LG)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.LG),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cloud Provider",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "WebDAV · Nextcloud / OwnCloud",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(MediaCorners.SM),
                    color = badgeContainerColor
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = MediaSpacing.SM, vertical = MediaSpacing.XS)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MediaCorners.SM),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = uiState.webDavServerUrl?.ifBlank { null }
                        ?: "No WebDAV server configured",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = MediaSpacing.MD, vertical = MediaSpacing.SM)
                )
            }

            if (!uiState.webDavStatusMessage.isNullOrBlank()) {
                Text(
                    text = uiState.webDavStatusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (uiState.webDavConnectionState == WebDavConnectionState.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
            ) {
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = uiState.webDavConfigured &&
                        uiState.webDavConnectionState != WebDavConnectionState.TESTING,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test Connection")
                }
                OutlinedButton(
                    onClick = onConfigure,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Configure")
                }
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
@Composable
private fun WebDavConfigDialog(
    initialUrl: String,
    initialUsername: String,
    isConfigured: Boolean,
    onDismiss: () -> Unit,
    onSave: (url: String, username: String, password: String) -> Unit,
    onDisconnect: () -> Unit
) {
    var serverUrl by remember { mutableStateOf(initialUrl) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure WebDAV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)) {
                Text(
                    text = "Credentials are stored in Android Keystore via EncryptedCredentialVault.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("https://nextcloud.example.com/remote.php/dav/files/user") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password or App Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(serverUrl, username, password) },
                enabled = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)) {
                if (isConfigured) {
                    TextButton(onClick = onDisconnect) {
                        Text("Disconnect", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun NormalSyncButton(isSyncing: Boolean, onStartSync: () -> Unit) {
    Button(
        onClick = onStartSync,
        enabled = !isSyncing,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isSyncing) {
            CircularProgressIndicator(
                modifier = Modifier.size(MediaSizes.IconSM),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = MediaSpacing.XXS
            )
            Spacer(modifier = Modifier.width(MediaSpacing.SM))
        } else {
            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(MediaSizes.IconSM))
            Spacer(modifier = Modifier.width(MediaSpacing.SM))
        }
        Text(if (isSyncing) "Syncing..." else "Start Sync")
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SyncErrorActionButtons(
    errorType: SyncErrorType,
    isSyncing: Boolean,
    onRetry: () -> Unit,
    onReauthenticate: () -> Unit
) {
    if (errorType == SyncErrorType.AUTH_EXPIRED) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
        ) {
            Button(
                onClick = onReauthenticate,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(MediaSizes.IconSM))
                Spacer(modifier = Modifier.width(MediaSpacing.XS))
                Text("Re-authenticate")
            }
            OutlinedButton(
                onClick = onRetry,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(MediaSizes.IconSM), strokeWidth = MediaSpacing.XXS)
                    Spacer(modifier = Modifier.width(MediaSpacing.XS))
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(MediaSizes.IconSM))
                    Spacer(modifier = Modifier.width(MediaSpacing.XS))
                }
                Text(if (isSyncing) "Syncing..." else "Retry")
            }
        }
    } else {
        Button(
            onClick = onRetry,
            enabled = !isSyncing,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(MediaSizes.IconMD),
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(MediaSpacing.SM))
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(MediaSizes.IconSM))
                Spacer(modifier = Modifier.width(MediaSpacing.XS))
            }
            Text(if (isSyncing) "Syncing..." else "Retry")
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun ErrorCard(
    error: String,
    errorType: SyncErrorType = SyncErrorType.UNKNOWN,
    isSyncing: Boolean = false,
    onRetry: () -> Unit = {},
    onReauthenticate: () -> Unit = {},
    onDismiss: () -> Unit = {}
) {
    val displayError = error.ifBlank { "Synchronization failed due to an error." }
    val diagnosticTip = getSyncErrorDiagnosticTip(errorType, displayError)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.LG)
        ) {
            ErrorCardHeader(onDismiss = onDismiss)

            Spacer(modifier = Modifier.height(MediaSpacing.SM))

            Text(
                text = displayError,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            Spacer(modifier = Modifier.height(MediaSpacing.XS))

            Text(
                text = diagnosticTip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = ERROR_TIP_ALPHA)
            )

            Spacer(modifier = Modifier.height(MediaSpacing.MD))

            ErrorCardActions(
                errorType = errorType,
                isSyncing = isSyncing,
                onRetry = onRetry,
                onReauthenticate = onReauthenticate
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ErrorCardHeader(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.ErrorOutline,
                contentDescription = "Sync error",
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = "Sync Error",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(
                Icons.Default.Close,
                contentDescription = "Dismiss",
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ErrorCardActions(
    errorType: SyncErrorType,
    isSyncing: Boolean,
    onRetry: () -> Unit,
    onReauthenticate: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        Button(
            onClick = onRetry,
            enabled = !isSyncing,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            ),
            modifier = if (errorType == SyncErrorType.AUTH_EXPIRED) Modifier.weight(1f) else Modifier.fillMaxWidth()
        ) {
            if (isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(MediaSizes.IconXS),
                    color = MaterialTheme.colorScheme.onError,
                    strokeWidth = MediaSpacing.XXS
                )
                Spacer(modifier = Modifier.width(MediaSpacing.XS))
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(MediaSizes.IconXS))
                Spacer(modifier = Modifier.width(MediaSpacing.XS))
            }
            Text(if (isSyncing) "Syncing..." else "Retry")
        }

        if (errorType == SyncErrorType.AUTH_EXPIRED) {
            FilledTonalButton(
                onClick = onReauthenticate,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(MediaSizes.IconXS))
                Spacer(modifier = Modifier.width(MediaSpacing.XS))
                Text("Re-authenticate")
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
internal fun ConflictCard(
    conflict: EnhancedSyncConflict,
    remainingConflicts: Int,
    onResolve: (EnhancedConflictResolution) -> Unit,
    onSkip: () -> Unit
) {
    val localSummary = formatConflictProgressValue(conflict.localData)
    val remoteSummary = formatConflictProgressValue(conflict.remoteData)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MediaCorners.LG),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.LG),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sync Conflict",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                if (remainingConflicts > 0) {
                    Text(
                        text = "+$remainingConflicts more",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Text(
                text = conflict.displayTitle ?: formatConflictDescription(conflict.itemType),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
            ) {
                ConflictSidePanel(
                    label = "This Device",
                    progressValue = localSummary,
                    timestamp = formatConflictTimestamp(conflict.localTimestamp),
                    modifier = Modifier.weight(1f)
                )
                ConflictSidePanel(
                    label = "Cloud",
                    progressValue = remoteSummary,
                    timestamp = formatConflictTimestamp(conflict.remoteTimestamp),
                    modifier = Modifier.weight(1f)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)) {
                Button(
                    onClick = { onResolve(EnhancedConflictResolution.USE_REMOTE) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Use Cloud Version")
                }
                OutlinedButton(
                    onClick = { onResolve(EnhancedConflictResolution.USE_LOCAL) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Use Local Version")
                }
                if (conflict.conflictType == ConflictType.MODIFY_MODIFY) {
                    TextButton(
                        onClick = { onResolve(EnhancedConflictResolution.MERGE) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Merge Changes")
                    }
                }
                TextButton(
                    onClick = onSkip,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Skip for Now")
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ConflictSidePanel(
    label: String,
    progressValue: String,
    timestamp: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(MediaCorners.MD),
        color = MaterialTheme.colorScheme.surface.copy(alpha = CONFLICT_SUBCARD_ALPHA)
    ) {
        Column(
            modifier = Modifier.padding(MediaSpacing.MD),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.XS)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = progressValue,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = timestamp,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SyncOptionsCard(
    syncOptions: SyncOptions,
    onToggleAutoSync: (Boolean) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onShowFullOptions: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MediaCorners.LG)
    ) {
        Column(modifier = Modifier.padding(MediaSpacing.LG)) {
            Text(
                text = "Sync Settings",
                style = MaterialTheme.typography.titleMedium
            )

            Spacer(modifier = Modifier.height(MediaSpacing.MD))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto Sync", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Sync automatically in background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = syncOptions.autoSync,
                    onCheckedChange = onToggleAutoSync
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = MediaSpacing.SM))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WiFi Only",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = syncOptions.syncOnlyOnWifi,
                    onCheckedChange = onToggleWifiOnly
                )
            }

            Spacer(modifier = Modifier.height(MediaSpacing.SM))

            TextButton(
                onClick = onShowFullOptions,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("More Options")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun LastSyncDetailsCard(result: SyncResult) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MediaCorners.LG)
    ) {
        Column(modifier = Modifier.padding(MediaSpacing.LG)) {
            Text(
                text = "Last Sync Details",
                style = MaterialTheme.typography.titleMedium
            )

            Spacer(modifier = Modifier.height(MediaSpacing.MD))

            DetailRow("Synced", "${result.itemsSynced} items")
            DetailRow("Conflicts Detected", "${result.conflictsDetected} items")
            DetailRow("Conflicts Resolved", "${result.conflictsResolved} items")
            if (!result.success) {
                DetailRow("Error", result.error ?: "Unknown error")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MediaSpacing.XS),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value)
    }
}

@Suppress("FunctionNaming", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SyncOptionsBottomSheet(
    options: SyncOptions,
    onDismiss: () -> Unit,
    onOptionsChange: (SyncOptions) -> Unit
) {
    var tempOptions by remember { mutableStateOf(options) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.LG)
        ) {
            item {
                Text(
                    text = "Sync Options",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(MediaSpacing.LG))
            }

            item {
                Text("Conflict Resolution", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(MediaSpacing.SM))
            }

            items(EnhancedConflictResolution.values().toList()) { resolution ->
                ListItem(
                    headlineContent = { Text(resolution.name.replace("_", " ")) },
                    leadingContent = {
                        RadioButton(
                            selected = tempOptions.conflictResolution == resolution,
                            onClick = {
                                tempOptions = tempOptions.copy(conflictResolution = resolution)
                            }
                        )
                    }
                )
            }

            item {
                Spacer(modifier = Modifier.height(MediaSpacing.LG))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto Sync")
                    Switch(
                        checked = tempOptions.autoSync,
                        onCheckedChange = { tempOptions = tempOptions.copy(autoSync = it) }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("WiFi Only")
                    Switch(
                        checked = tempOptions.syncOnlyOnWifi,
                        onCheckedChange = { tempOptions = tempOptions.copy(syncOnlyOnWifi = it) }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Sync Media Files")
                    Switch(
                        checked = tempOptions.syncMediaFiles,
                        onCheckedChange = { tempOptions = tempOptions.copy(syncMediaFiles = it) }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(MediaSpacing.XL))
                Button(
                    onClick = {
                        onOptionsChange(tempOptions)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Options")
                }
                Spacer(modifier = Modifier.height(MediaSpacing.XXL))
            }
        }
    }
}

internal fun formatConflictProgressValue(raw: Any?): String {
    val payload = (raw as? SyncChange)?.data ?: raw
    return when (payload) {
        is MediaProgress -> {
            val pct = (payload.normalizedPercentage() * PERCENT_MULTIPLIER).roundToInt()
            when {
                payload.positionMs > 0L -> "$pct% · ${formatPlaybackPosition(payload.positionMs)}"
                payload.currentPage > 0 -> "$pct% · Page ${payload.currentPage}"
                else -> "$pct%"
            }
        }
        is ReadingProgress -> {
            val normalized = if (payload.percentage > 1f) {
                payload.percentage.roundToInt()
            } else {
                (payload.percentage * PERCENT_MULTIPLIER).roundToInt()
            }
            when {
                payload.currentPosition > 0L -> "$normalized% · ${formatPlaybackPosition(payload.currentPosition)}"
                payload.currentPage > 0 -> "$normalized% · Page ${payload.currentPage}"
                else -> "$normalized%"
            }
        }
        else -> "Updated"
    }
}

private fun formatPlaybackPosition(positionMs: Long): String {
    val totalSeconds = (positionMs / MS_PER_SECOND).coerceAtLeast(0L)
    val hours = totalSeconds / SECONDS_PER_HOUR
    val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
}

private fun formatConflictTimestamp(timestamp: Long): String {
    if (timestamp <= 0L) return "Unknown time"
    val sdf = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    return sdf.format(Date(timestamp))
}

private fun formatSyncTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp

    return when {
        diff < MS_PER_MINUTE -> "Just now"
        diff < MS_PER_HOUR -> "${diff / MS_PER_MINUTE}m ago"
        diff < MS_PER_DAY -> "${diff / MS_PER_HOUR}h ago"
        else -> {
            val sdf = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
            sdf.format(Date(timestamp))
        }
    }
}

/**
 * Format conflict type for user-friendly display
 */
private fun formatConflictDescription(itemType: String): String {
    return when (itemType.uppercase()) {
        "MEDIA_PROGRESS", "READING_PROGRESS" -> "Playback & reading progress conflict"
        "BOOKMARK", "BOOKMARKS" -> "Bookmark sync conflict"
        "MEDIA_ITEM" -> "Media item metadata conflict"
        "ANNOTATION" -> "Annotation sync conflict"
        "SETTINGS" -> "Settings sync conflict"
        else -> "Sync conflict in $itemType"
    }
}
