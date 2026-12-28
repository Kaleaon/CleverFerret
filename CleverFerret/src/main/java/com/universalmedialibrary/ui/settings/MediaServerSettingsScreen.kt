package com.universalmedialibrary.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleverferret.core.designsystem.tokens.DesignTokensV1
import com.universalmedialibrary.ui.theme.*
import com.universalmedialibrary.ui.components.AccessibleOutlinedTextField
import com.universalmedialibrary.ui.components.ConfirmationDialog
import com.universalmedialibrary.ui.components.UserFeedbackMessage
import com.universalmedialibrary.ui.components.UserFeedbackSeverity
import com.universalmedialibrary.ui.components.UserFeedbackSnackbarHost
import com.universalmedialibrary.ui.components.showUserFeedback

/**
 * Media Server Settings Screen
 * Configure Plex, Jellyfin, and Emby servers
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaServerSettingsScreen(
    onBack: () -> Unit,
    viewModel: MediaServerSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingDeletion by viewModel.pendingServerDeletion.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddServerDialog by remember { mutableStateOf(false) }
    var selectedServerType by remember { mutableStateOf(ServerType.JELLYFIN) }
    var serverPendingConfirmation by remember { mutableStateOf<ServerInfo?>(null) }

    LaunchedEffect(pendingDeletion?.token) {
        val current = pendingDeletion ?: return@LaunchedEffect
        val result = snackbarHostState.showUserFeedback(
            UserFeedbackMessage(
                title = "Removed server",
                body = "${current.item.name} (${current.item.url})",
                severity = UserFeedbackSeverity.INFO,
                actionLabel = "Undo"
            )
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoPendingServerDeletion(current.token)
        } else {
            viewModel.commitPendingServerDeletion(current.token)
        }
    }

    LaunchedEffect(uiState.addServerSuccess) {
        if (uiState.addServerSuccess) {
            showAddServerDialog = false
            viewModel.clearAddServerState()
        }
    }

    Scaffold(
        snackbarHost = {
            UserFeedbackSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            MetallicTopAppBar(
                title = {
                    Text(
                        "Media Servers",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            viewModel.flushPendingServerDeletion()
                            onBack()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddServerDialog = true },
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Add, "Add Server")
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Background Synchronization Settings
            item {
                MetallicText(
                    text = "Background Synchronization",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            item {
                PeriodicRemoteSyncSettingsCard(
                    uiState = uiState,
                    onEnabledChange = viewModel::setPeriodicSyncEnabled,
                    onIntervalChange = viewModel::setSyncIntervalMinutes,
                    onWifiOnlyChange = viewModel::setSyncWifiOnly
                )
            }

            // Jellyfin Servers
            item {
                MetallicText(
                    text = "Jellyfin Servers",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.jellyfinServers) { server ->
                ServerCard(
                    server = server,
                    onTest = { viewModel.testConnection(server) },
                    onDelete = { serverPendingConfirmation = server }
                )
            }

            if (uiState.jellyfinServers.isEmpty()) {
                item {
                    EmptyServerCard("No Jellyfin servers configured")
                }
            }

            // Plex Servers
            item {
                MetallicText(
                    text = "Plex Servers",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.plexServers) { server ->
                ServerCard(
                    server = server,
                    onTest = { viewModel.testConnection(server) },
                    onDelete = { serverPendingConfirmation = server }
                )
            }

            if (uiState.plexServers.isEmpty()) {
                item {
                    EmptyServerCard("No Plex servers configured")
                }
            }

            // Emby Servers
            item {
                MetallicText(
                    text = "Emby Servers",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.embyServers) { server ->
                ServerCard(
                    server = server,
                    onTest = { viewModel.testConnection(server) },
                    onDelete = { serverPendingConfirmation = server }
                )
            }

            if (uiState.embyServers.isEmpty()) {
                item {
                    EmptyServerCard("No Emby servers configured")
                }
            }

            // YAACC (DLNA/UPnP) Servers
            item {
                MetallicText(
                    text = "YAACC (DLNA/UPnP) Servers",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.yaaccServers) { server ->
                ServerCard(
                    server = server,
                    onTest = { viewModel.testConnection(server) },
                    onDelete = { serverPendingConfirmation = server }
                )
            }

            if (uiState.yaaccServers.isEmpty()) {
                item {
                    EmptyServerCard("No YAACC/DLNA servers configured")
                }
            }
        }
    }

    serverPendingConfirmation?.let { server ->
        ConfirmationDialog(
            title = "Delete ${server.type.displayName} server?",
            message = "Remove \"${server.name}\" (${server.url}) and its saved credentials?",
            confirmLabel = "Delete server",
            dismissLabel = "Cancel",
            impactDetails = listOf(
                "Server: ${server.name}",
                "URL: ${server.url}"
            ),
            onConfirm = {
                viewModel.stageDeleteServer(server)
                serverPendingConfirmation = null
            },
            onDismiss = { serverPendingConfirmation = null }
        )
    }

    if (showAddServerDialog) {
        AddServerDialog(
            serverType = selectedServerType,
            isSubmitting = uiState.isAddingServer,
            submitError = uiState.addServerError,
            onServerTypeChange = {
                selectedServerType = it
                viewModel.clearAddServerState()
            },
            onDismiss = {
                showAddServerDialog = false
                viewModel.clearAddServerState()
            },
            onAdd = { name, url, username, password, apiKey ->
                viewModel.addServer(selectedServerType, name, url, username, password, apiKey)
            }
        )
    }
}

private const val SYNC_INTERVAL_15_MIN = 15L
private const val SYNC_INTERVAL_30_MIN = 30L
private const val SYNC_INTERVAL_60_MIN = 60L
private const val SYNC_INTERVAL_180_MIN = 180L
private const val SYNC_INTERVAL_360_MIN = 360L
private const val SYNC_INTERVAL_720_MIN = 720L
private const val SYNC_INTERVAL_1440_MIN = 1440L
private const val DEFAULT_PLEX_DIALOG_PORT = 32400
private const val DEFAULT_EMBY_JELLYFIN_DIALOG_PORT = 8096

private data class SyncIntervalOption(
    val minutes: Long,
    val label: String
)

private val REMOTE_SYNC_INTERVAL_OPTIONS = listOf(
    SyncIntervalOption(minutes = SYNC_INTERVAL_15_MIN, label = "15 min"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_30_MIN, label = "30 min"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_60_MIN, label = "1 hr"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_180_MIN, label = "3 hrs"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_360_MIN, label = "6 hrs"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_720_MIN, label = "12 hrs"),
    SyncIntervalOption(minutes = SYNC_INTERVAL_1440_MIN, label = "24 hrs")
)

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun PeriodicRemoteSyncSettingsCard(
    uiState: MediaServerSettingsUiState,
    onEnabledChange: (Boolean) -> Unit,
    onIntervalChange: (Long) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit
) {
    val enabled = uiState.periodicSyncEnabled
    val intervalMinutes = uiState.syncIntervalMinutes
    val wifiOnly = uiState.syncWifiOnly
    MetallicCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Periodic background sync",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Automatically refresh libraries and playback progress when battery is not low",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange
                )
            }

            Text(
                text = "Sync interval (minimum 15 minutes)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(REMOTE_SYNC_INTERVAL_OPTIONS) { option ->
                    FilterChip(
                        selected = intervalMinutes == option.minutes,
                        onClick = { onIntervalChange(option.minutes) },
                        enabled = enabled,
                        label = { Text(option.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wi-Fi only",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Run periodic server sync only on unmetered networks",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wifiOnly,
                    onCheckedChange = onWifiOnlyChange,
                    enabled = enabled
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ServerCard(
    server: ServerInfo,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    MetallicCard {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = server.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                ConnectionStatusIndicator(
                    isConnected = server.isConnected,
                    isTesting = server.isTesting
                )
            }

            if (!server.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(DesignTokensV1.spacing("space.2").dp))
                InlineConnectionErrorBanner(message = server.errorMessage)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetallicButton(
                    text = if (server.isTesting) "Testing..." else "Test",
                    onClick = onTest,
                    enabled = !server.isTesting,
                    modifier = Modifier.weight(1f)
                )
                MetallicButton(
                    text = "Delete",
                    onClick = onDelete,
                    enabled = !server.isTesting,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
internal fun ConnectionStatusIndicator(
    isConnected: Boolean,
    isTesting: Boolean
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(DesignTokensV1.spacing("space.2").dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when {
            isTesting -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(DesignTokensV1.spacing("space.5").dp),
                    strokeWidth = DesignTokensV1.spacing("space.1").dp / 2
                )
            }
            isConnected -> {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Connected",
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Connected",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            else -> {
                Icon(
                    imageVector = Icons.Default.Error,
                    contentDescription = "Disconnected",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
internal fun InlineConnectionErrorBanner(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = DesignTokensV1.spacing("space.3").dp,
                vertical = DesignTokensV1.spacing("space.2").dp
            ),
            horizontalArrangement = Arrangement.spacedBy(DesignTokensV1.spacing("space.2").dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Connection error",
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(DesignTokensV1.spacing("space.5").dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun EmptyServerCard(message: String) {
    MetallicCard {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddServerDialog(
    serverType: ServerType,
    isSubmitting: Boolean,
    submitError: String?,
    onServerTypeChange: (ServerType) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (name: String, url: String, username: String, password: String, apiKey: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var hasSubmitted by remember { mutableStateOf(false) }
    var acknowledgedCleartextHttp by remember { mutableStateOf(false) }

    val parsedCandidate = remember(url, serverType) {
        if (url.isBlank()) {
            null
        } else {
            val defaultScheme = if (serverType == ServerType.YAACC) "http" else "https"
            com.universalmedialibrary.data.local.entity.parseServerUrl(
                rawUrl = url,
                defaultScheme = defaultScheme,
                defaultPort = if (serverType == ServerType.PLEX) {
                    DEFAULT_PLEX_DIALOG_PORT
                } else {
                    DEFAULT_EMBY_JELLYFIN_DIALOG_PORT
                }
            ).getOrNull()
        }
    }
    val isCleartextRemoteServer = serverType != ServerType.YAACC &&
        parsedCandidate?.scheme == "http" &&
        !com.universalmedialibrary.data.local.entity.isPrivateOrLocalHost(parsedCandidate.host)
    val isCleartextLocalServer = serverType != ServerType.YAACC &&
        parsedCandidate?.scheme == "http" &&
        com.universalmedialibrary.data.local.entity.isPrivateOrLocalHost(parsedCandidate.host)

    val nameError = if (hasSubmitted && name.isBlank()) "Server name cannot be empty" else null
    val urlError = when {
        url.isNotBlank() && !url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true) ->
            "Server URL must start with https:// or http://"
        isCleartextRemoteServer ->
            "Cleartext HTTP is only allowed for private local network servers. Use https:// for remote servers."
        hasSubmitted && url.isBlank() -> "Server URL cannot be empty"
        else -> null
    }
    val usernameError = if (hasSubmitted && (serverType == ServerType.JELLYFIN || serverType == ServerType.EMBY) && username.isBlank()) {
        "Username cannot be empty"
    } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Media Server") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Server Type Dropdown
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded }
                ) {
                    OutlinedTextField(
                        value = serverType.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Server Type") },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor()
                    )

                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        ServerType.values().forEach { type ->
                            DropdownMenuItem(
                                text = { Text(type.displayName) },
                                onClick = {
                                    onServerTypeChange(type)
                                    expanded = false
                                }
                            )
                        }
                    }
                }

                AccessibleOutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Server Name") },
                    errorMessage = nameError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                AccessibleOutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        acknowledgedCleartextHttp = false
                    },
                    label = { Text("Server URL") },
                    placeholder = { Text("https://media.example.com:8920") },
                    errorMessage = urlError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (isCleartextLocalServer) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = acknowledgedCleartextHttp,
                            onCheckedChange = { acknowledgedCleartextHttp = it }
                        )
                        Text(
                            text = "Unencrypted HTTP on local network: credentials and media will not use TLS.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                when (serverType) {
                    ServerType.JELLYFIN, ServerType.EMBY -> {
                        AccessibleOutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Username") },
                            errorMessage = usernameError,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        AccessibleOutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = if (showPassword) "Hide password" else "Show password"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    ServerType.PLEX -> {
                        AccessibleOutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("X-Plex-Token") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    ServerType.YAACC -> {
                        // YAACC/DLNA servers typically don't require authentication
                        // Just show a helpful message
                        Text(
                            text = "DLNA/UPnP servers typically don't require authentication. Enter the server address and port.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (!submitError.isNullOrBlank()) {
                    InlineConnectionErrorBanner(message = submitError)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSubmitting && (!isCleartextLocalServer || acknowledgedCleartextHttp),
                onClick = {
                    hasSubmitted = true
                    if (name.isNotBlank() && url.isNotBlank() && urlError == null && usernameError == null) {
                        onAdd(name, url, username, password, apiKey)
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(DesignTokensV1.spacing("space.4").dp),
                        strokeWidth = DesignTokensV1.spacing("space.1").dp / 2
                    )
                    Spacer(modifier = Modifier.width(DesignTokensV1.spacing("space.2").dp))
                    Text("Connecting...")
                } else {
                    Text("Add")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = onDismiss
            ) {
                Text("Cancel")
            }
        }
    )
}

enum class ServerType(val displayName: String) {
    JELLYFIN("Jellyfin"),
    PLEX("Plex"),
    EMBY("Emby"),
    YAACC("YAACC (DLNA/UPnP)")
}