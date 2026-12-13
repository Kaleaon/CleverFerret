package com.universalmedialibrary.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.RestorePage
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.data.repository.BackupInfo
import com.universalmedialibrary.data.repository.PortableBackupOptions
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.utils.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val CADENCE_OPTIONS_HOURS = listOf(12 to "12h", 24 to "Daily", 168 to "Weekly")
private val RETENTION_OPTIONS = listOf(3, 5, 10)
private const val MIME_ZIP = "application/zip"
private const val MIME_JSON = "application/json"
private const val MIME_CSV = "text/csv"
private const val MIME_OPML = "text/x-opml+xml"

/**
 * Unified SAF Backup, Restore & Library Migration Hub.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("FunctionNaming", "LongMethod")
fun ImportExportScreen(
    onNavigateBack: () -> Unit,
    viewModel: ImportExportViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val createPortableBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(MIME_ZIP)
    ) { uri: Uri? -> uri?.let(viewModel::exportPortableBackupToUri) }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let(viewModel::importBackupFromUri) }

    val scheduledFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let(viewModel::setScheduledBackupFolder) }

    val goodreadsImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let(viewModel::importGoodreadsCsvFromUri) }

    val goodreadsExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(MIME_CSV)
    ) { uri: Uri? -> uri?.let(viewModel::exportGoodreadsCsvToUri) }

    val opmlImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let(viewModel::importOpmlFromUri) }

    val opmlExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(MIME_OPML)
    ) { uri: Uri? -> uri?.let(viewModel::exportOpmlToUri) }

    val calibreImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let(viewModel::importCalibreFromTreeUri) }

    val calibreExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let(viewModel::exportCalibreToTreeUri) }

    val settingsImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let(viewModel::importSettingsFromUri) }

    val settingsExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(MIME_JSON)
    ) { uri: Uri? -> uri?.let(viewModel::exportSettingsToUri) }

    val libraryCsvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(MIME_CSV)
    ) { uri: Uri? -> uri?.let(viewModel::exportLibraryCsvToUri) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup & Migration Hub") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.lg)
        ) {
            if (uiState.isBusy) {
                item(key = "progress") {
                    ActiveOperationBanner(
                        message = uiState.activeOperation ?: "Working..."
                    )
                }
            }

            if (uiState.exportSuccess != null || uiState.importSuccess != null || uiState.error != null) {
                item(key = "status") {
                    StatusBannersSection(
                        exportSuccess = uiState.exportSuccess,
                        importSuccess = uiState.importSuccess,
                        error = uiState.error,
                        onDismiss = viewModel::clearStatus
                    )
                }
            }

            item(key = "portable_backup") {
                PortableBackupSection(
                    options = uiState.backupOptions,
                    overwriteOnRestore = uiState.overwriteOnRestore,
                    isBusy = uiState.isBusy,
                    onUpdateOptions = viewModel::updateBackupOptions,
                    onOverwriteChange = viewModel::setOverwriteOnRestore,
                    onCreateBackup = {
                        createPortableBackupLauncher.launch(defaultTimestampedFileName("cleverferret_backup", "zip"))
                    },
                    onRestoreBackup = {
                        restoreBackupLauncher.launch(arrayOf(MIME_ZIP, MIME_JSON, "*/*"))
                    }
                )
            }

            item(key = "scheduled_backup") {
                ScheduledBackupSection(
                    state = uiState.scheduledBackup,
                    isBusy = uiState.isBusy,
                    onToggleEnabled = { enable ->
                        if (enable && (uiState.scheduledBackup.treeUriString.isNullOrBlank() ||
                                uiState.scheduledBackup.permissionRevoked)
                        ) {
                            scheduledFolderLauncher.launch(null)
                        } else {
                            viewModel.setScheduledBackupEnabled(enable)
                        }
                    },
                    onSelectFolder = { scheduledFolderLauncher.launch(null) },
                    onIntervalSelected = viewModel::setScheduledBackupIntervalHours,
                    onRetentionSelected = viewModel::setScheduledBackupRetentionCount,
                    onIncludeApiKeysChanged = viewModel::setScheduledBackupIncludeApiKeys,
                    onRunNow = viewModel::runScheduledBackupNow
                )
            }

            item(key = "migrations") {
                MigrationToolsSection(
                    isBusy = uiState.isBusy,
                    onImportGoodreads = { goodreadsImportLauncher.launch(arrayOf(MIME_CSV, "text/*", "*/*")) },
                    onExportGoodreads = {
                        goodreadsExportLauncher.launch(defaultTimestampedFileName("goodreads_export", "csv"))
                    },
                    onImportOpml = { opmlImportLauncher.launch(arrayOf(MIME_OPML, "text/xml", "application/xml", "*/*")) },
                    onExportOpml = { opmlExportLauncher.launch("cleverferret_podcasts.opml") },
                    onImportCalibre = { calibreImportLauncher.launch(null) },
                    onExportCalibre = { calibreExportLauncher.launch(null) },
                    onImportSettings = { settingsImportLauncher.launch(arrayOf(MIME_JSON, "*/*")) },
                    onExportSettings = {
                        settingsExportLauncher.launch(defaultTimestampedFileName("cleverferret_settings", "json"))
                    },
                    onExportLibraryCsv = {
                        libraryCsvExportLauncher.launch(defaultTimestampedFileName("cleverferret_library", "csv"))
                    }
                )
            }

            if (uiState.isLoadingBackups || uiState.availableBackups.isNotEmpty()) {
                item(key = "legacy_backups") {
                    LegacyLocalBackupsSection(
                        isLoading = uiState.isLoadingBackups,
                        isBusy = uiState.isBusy,
                        backups = uiState.availableBackups,
                        onRestore = { path -> viewModel.importLibrary(path) },
                        onDelete = viewModel::deleteBackup
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun ActiveOperationBanner(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.sm)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CFSpacing.md)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(CFSpacing.xl),
                    strokeWidth = CFSpacing.xs / 2
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun StatusBannersSection(
    exportSuccess: String?,
    importSuccess: String?,
    error: String?,
    onDismiss: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.sm)) {
        exportSuccess?.let { message ->
            StatusBannerCard(
                message = message,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                isError = false,
                onDismiss = onDismiss
            )
        }
        importSuccess?.let { message ->
            StatusBannerCard(
                message = message,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                isError = false,
                onDismiss = onDismiss
            )
        }
        error?.let { message ->
            StatusBannerCard(
                message = message,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                isError = true,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun StatusBannerCard(
    message: String,
    containerColor: Color,
    contentColor: Color,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CFSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Error else Icons.Default.CheckCircle,
                contentDescription = if (isError) "Error" else "Success",
                tint = contentColor
            )
            Text(
                text = message,
                color = contentColor,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = contentColor)
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
private fun PortableBackupSection(
    options: PortableBackupOptions,
    overwriteOnRestore: Boolean,
    isBusy: Boolean,
    onUpdateOptions: ((PortableBackupOptions) -> PortableBackupOptions) -> Unit,
    onOverwriteChange: (Boolean) -> Unit,
    onCreateBackup: () -> Unit,
    onRestoreBackup: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(
                text = "Portable Backup & Restore",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Save a versioned portable archive to any folder or cloud drive, or restore a backup (supports legacy JSON files).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OptionSwitchRow("Include Metadata", options.includeMetadata) { checked ->
                onUpdateOptions { it.copy(includeMetadata = checked) }
            }
            OptionSwitchRow("Include Reading Progress", options.includeProgress) { checked ->
                onUpdateOptions { it.copy(includeProgress = checked) }
            }
            OptionSwitchRow("Include Bookmarks", options.includeBookmarks) { checked ->
                onUpdateOptions { it.copy(includeBookmarks = checked) }
            }
            OptionSwitchRow("Include Collections", options.includeCollections) { checked ->
                onUpdateOptions { it.copy(includeCollections = checked) }
            }
            OptionSwitchRow("Include App Settings", options.includeSettings) { checked ->
                onUpdateOptions { it.copy(includeSettings = checked) }
            }
            OptionSwitchRow(
                label = "Include Encrypted API Keys (optional)",
                checked = options.includeEncryptedApiKeys,
                enabled = options.includeSettings
            ) { checked ->
                onUpdateOptions { it.copy(includeEncryptedApiKeys = checked) }
            }
            OptionSwitchRow("Overwrite Existing Items on Restore", overwriteOnRestore) { checked ->
                onOverwriteChange(checked)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CFSpacing.md)
            ) {
                Button(
                    onClick = onCreateBackup,
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.Backup, contentDescription = null)
                    Spacer(modifier = Modifier.width(CFSpacing.sm))
                    Text("Create Backup")
                }
                OutlinedButton(
                    onClick = onRestoreBackup,
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.RestorePage, contentDescription = null)
                    Spacer(modifier = Modifier.width(CFSpacing.sm))
                    Text("Restore")
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
private fun ScheduledBackupSection(
    state: ScheduledBackupUiState,
    isBusy: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectFolder: () -> Unit,
    onIntervalSelected: (Int) -> Unit,
    onRetentionSelected: (Int) -> Unit,
    onIncludeApiKeysChanged: (Boolean) -> Unit,
    onRunNow: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm)
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null)
                    Text(
                        text = "Scheduled Automatic Backups",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Switch(
                    checked = state.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !isBusy
                )
            }

            if (state.permissionRevoked) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(CFSpacing.md),
                        horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = "Permission revoked",
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Folder permission was revoked. Re-select your backup folder to resume automatic backups.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            Text(
                text = "Folder: ${state.folderDisplayName ?: "Not selected"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CFSpacing.md)
            ) {
                OutlinedButton(
                    onClick = onSelectFolder,
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(CFSpacing.sm))
                    Text(if (state.folderDisplayName == null) "Choose Folder" else "Change Folder")
                }
                Button(
                    onClick = onRunNow,
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy && state.treeUriString != null && !state.permissionRevoked
                ) {
                    Text("Back Up Now")
                }
            }

            Text(text = "Backup Cadence", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm)) {
                CADENCE_OPTIONS_HOURS.forEach { (hours, label) ->
                    FilterChip(
                        selected = state.intervalHours == hours,
                        onClick = { onIntervalSelected(hours) },
                        label = { Text(label) }
                    )
                }
            }

            Text(text = "Keep Recent Backups", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm)) {
                RETENTION_OPTIONS.forEach { count ->
                    FilterChip(
                        selected = state.retentionCount == count,
                        onClick = { onRetentionSelected(count) },
                        label = { Text("Keep $count") }
                    )
                }
            }

            OptionSwitchRow(
                label = "Include Encrypted API Keys in Auto Backups",
                checked = state.includeApiKeys,
                onCheckedChange = onIncludeApiKeysChanged
            )

            state.lastStatus?.let { status ->
                val timestampLabel = if (state.lastRunTime > 0L) {
                    SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()).format(Date(state.lastRunTime))
                } else {
                    ""
                }
                Text(
                    text = if (timestampLabel.isNotBlank()) "Last run ($timestampLabel): $status" else status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
private fun MigrationToolsSection(
    isBusy: Boolean,
    onImportGoodreads: () -> Unit,
    onExportGoodreads: () -> Unit,
    onImportOpml: () -> Unit,
    onExportOpml: () -> Unit,
    onImportCalibre: () -> Unit,
    onExportCalibre: () -> Unit,
    onImportSettings: () -> Unit,
    onExportSettings: () -> Unit,
    onExportLibraryCsv: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(
                text = "Library Migration",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Import or export data with Goodreads, podcast apps (OPML), Calibre, or standalone settings files.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            MigrationRow(
                title = "Goodreads CSV",
                subtitle = "Import reading shelves, ratings & ISBNs, or export your book library",
                isBusy = isBusy,
                onImport = onImportGoodreads,
                onExport = onExportGoodreads
            )
            HorizontalDivider()
            MigrationRow(
                title = "Podcast OPML",
                subtitle = "Transfer podcast subscriptions to and from other podcast apps",
                isBusy = isBusy,
                onImport = onImportOpml,
                onExport = onExportOpml
            )
            HorizontalDivider()
            MigrationRow(
                title = "Calibre Library",
                subtitle = "Select a Calibre library folder (with metadata.db) to import or export",
                isBusy = isBusy,
                onImport = onImportCalibre,
                onExport = onExportCalibre
            )
            HorizontalDivider()
            MigrationRow(
                title = "App Settings JSON",
                subtitle = "Export or restore standalone CleverFerret settings",
                isBusy = isBusy,
                onImport = onImportSettings,
                onExport = onExportSettings
            )
            HorizontalDivider()
            OutlinedButton(
                onClick = onExportLibraryCsv,
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null)
                Spacer(modifier = Modifier.width(CFSpacing.sm))
                Text("Export Full Library Catalog (CSV)")
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun MigrationRow(
    title: String,
    subtitle: String,
    isBusy: Boolean,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.sm)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            OutlinedButton(
                onClick = onImport,
                modifier = Modifier.weight(1f),
                enabled = !isBusy
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(modifier = Modifier.width(CFSpacing.sm))
                Text("Import")
            }
            OutlinedButton(
                onClick = onExport,
                modifier = Modifier.weight(1f),
                enabled = !isBusy
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null)
                Spacer(modifier = Modifier.width(CFSpacing.sm))
                Text("Export")
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun LegacyLocalBackupsSection(
    isLoading: Boolean,
    isBusy: Boolean,
    backups: List<BackupInfo>,
    onRestore: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CFSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(
                text = "Legacy Local Backups",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = CFSpacing.xl),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                backups.forEach { backup ->
                    LegacyBackupCard(
                        backup = backup,
                        isBusy = isBusy,
                        onRestore = { onRestore(backup.filePath) },
                        onDelete = { onDelete(backup.filePath) }
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun LegacyBackupCard(
    backup: BackupInfo,
    isBusy: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CFSpacing.md),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
            ) {
                Text(
                    text = backup.fileName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
                        .format(Date(backup.dateCreated)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatFileSize(backup.fileSize),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row {
                IconButton(onClick = onRestore, enabled = !isBusy) {
                    Icon(
                        Icons.Default.RestorePage,
                        contentDescription = "Restore backup",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = onDelete, enabled = !isBusy) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete backup",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun OptionSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

private fun defaultTimestampedFileName(prefix: String, extension: String): String {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return "${prefix}_$stamp.$extension"
}
