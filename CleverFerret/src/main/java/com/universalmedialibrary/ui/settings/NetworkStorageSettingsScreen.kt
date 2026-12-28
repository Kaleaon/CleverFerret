package com.universalmedialibrary.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import com.universalmedialibrary.ui.components.ConfirmationDialog
import com.universalmedialibrary.ui.components.UserFeedbackMessage
import com.universalmedialibrary.ui.components.UserFeedbackSeverity
import com.universalmedialibrary.ui.components.UserFeedbackSnackbarHost
import com.universalmedialibrary.ui.components.showUserFeedback
import com.universalmedialibrary.ui.theme.*

/**
 * Network Storage Settings Screen
 * Configure SMB/CIFS and WebDAV connections
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkStorageSettingsScreen(
    onBack: () -> Unit,
    onBrowseStorage: (StorageType, Int) -> Unit = { _, _ -> },
    viewModel: NetworkStorageSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingDeletion by viewModel.pendingStorageDeletion.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddStorageDialog by remember { mutableStateOf(false) }
    var selectedStorageType by remember { mutableStateOf(StorageType.SMB) }
    var storagePendingConfirmation by remember { mutableStateOf<NetworkStorageInfo?>(null) }

    LaunchedEffect(pendingDeletion?.token) {
        val current = pendingDeletion ?: return@LaunchedEffect
        val result = snackbarHostState.showUserFeedback(
            UserFeedbackMessage(
                title = "Removed storage",
                body = "${current.item.name} (${current.item.url})",
                severity = UserFeedbackSeverity.INFO,
                actionLabel = "Undo"
            )
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoPendingStorageDeletion(current.token)
        } else {
            viewModel.commitPendingStorageDeletion(current.token)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.browseEvents.collect { event ->
            onBrowseStorage(event.type, event.index)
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
                        "Network Storage",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            viewModel.flushPendingStorageDeletion()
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
                onClick = { showAddStorageDialog = true },
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Add, "Add Storage")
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
            // SMB/CIFS Shares
            item {
                MetallicText(
                    text = "SMB/CIFS Network Shares",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.smbShares) { share ->
                NetworkStorageCard(
                    storage = share,
                    storageTypeLabel = "SMB/CIFS",
                    onTest = { viewModel.testConnection(share) },
                    onBrowse = { viewModel.browseStorage(share) },
                    onDelete = { storagePendingConfirmation = share }
                )
            }

            if (uiState.smbShares.isEmpty()) {
                item {
                    EmptyStorageCard("No SMB/CIFS shares configured")
                }
            }

            // WebDAV Storage
            item {
                MetallicText(
                    text = "WebDAV Storage",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            items(uiState.webdavStorage) { storage ->
                NetworkStorageCard(
                    storage = storage,
                    storageTypeLabel = "WebDAV",
                    onTest = { viewModel.testConnection(storage) },
                    onBrowse = { viewModel.browseStorage(storage) },
                    onDelete = { storagePendingConfirmation = storage }
                )
            }

            if (uiState.webdavStorage.isEmpty()) {
                item {
                    EmptyStorageCard("No WebDAV storage configured")
                }
            }
        }
    }

    storagePendingConfirmation?.let { storage ->
        ConfirmationDialog(
            title = "Delete ${storage.type.displayName} storage?",
            message = "Remove \"${storage.name}\" (${storage.url}) and its saved credentials?",
            confirmLabel = "Delete share",
            dismissLabel = "Cancel",
            impactDetails = listOf(
                "Share: ${storage.name}",
                "Location: ${storage.url}"
            ),
            onConfirm = {
                viewModel.stageDeleteStorage(storage)
                storagePendingConfirmation = null
            },
            onDismiss = { storagePendingConfirmation = null }
        )
    }

    if (showAddStorageDialog) {
        AddNetworkStorageDialog(
            storageType = selectedStorageType,
            onStorageTypeChange = { selectedStorageType = it },
            onDismiss = { showAddStorageDialog = false },
            onAdd = { name, server, share, domain, username, password, port ->
                viewModel.addStorage(selectedStorageType, name, server, share, domain, username, password, port)
                showAddStorageDialog = false
            }
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun NetworkStorageCard(
    storage: NetworkStorageInfo,
    storageTypeLabel: String,
    onTest: () -> Unit,
    onBrowse: () -> Unit,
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = storage.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = storageTypeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = storage.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                ConnectionStatusIndicator(
                    isConnected = storage.isConnected,
                    isTesting = storage.isTesting
                )
            }

            if (!storage.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(DesignTokensV1.spacing("space.2").dp))
                InlineConnectionErrorBanner(message = storage.errorMessage)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetallicButton(
                    text = if (storage.isTesting) "Testing..." else "Test",
                    onClick = onTest,
                    enabled = !storage.isTesting,
                    modifier = Modifier.weight(1f)
                )
                MetallicButton(
                    text = "Browse",
                    onClick = onBrowse,
                    enabled = storage.isConnected && !storage.isTesting,
                    modifier = Modifier.weight(1f)
                )
                MetallicButton(
                    text = "Delete",
                    onClick = onDelete,
                    enabled = !storage.isTesting,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun EmptyStorageCard(message: String) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddNetworkStorageDialog(
    storageType: StorageType,
    onStorageTypeChange: (StorageType) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (name: String, server: String, share: String, domain: String, username: String, password: String, port: Int) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var share by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(if (storageType == StorageType.SMB) "445" else "443") }
    var showPassword by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Network Storage") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Storage Type Dropdown
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded }
                ) {
                    OutlinedTextField(
                        value = storageType.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Storage Type") },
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
                        StorageType.values().forEach { type ->
                            DropdownMenuItem(
                                text = { Text(type.displayName) },
                                onClick = {
                                    onStorageTypeChange(type)
                                    port = if (type == StorageType.SMB) "445" else "443"
                                    expanded = false
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Storage Name") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text("Server Address") },
                    placeholder = { Text("192.168.1.100") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (storageType == StorageType.SMB) {
                    OutlinedTextField(
                        value = share,
                        onValueChange = { share = it },
                        label = { Text("Share Name") },
                        placeholder = { Text("media") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = domain,
                        onValueChange = { domain = it },
                        label = { Text("Domain (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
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

                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it },
                    label = { Text("Port") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank() && server.isNotBlank() && username.isNotBlank()) {
                        onAdd(name, server, share, domain, username, password, port.toIntOrNull() ?: 445)
                    }
                }
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

enum class StorageType(val displayName: String) {
    SMB("SMB/CIFS"),
    WEBDAV("WebDAV")
}