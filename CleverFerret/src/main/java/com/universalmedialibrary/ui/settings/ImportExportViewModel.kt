package com.universalmedialibrary.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.repository.BackupInfo
import com.universalmedialibrary.data.repository.ExportResult
import com.universalmedialibrary.data.repository.ImportExportRepository
import com.universalmedialibrary.data.repository.ImportResult
import com.universalmedialibrary.data.repository.PortableBackupOptions
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.jobs.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Unified ViewModel for the SAF Backup, Restore & Migration Hub.
 * Shared by both sidebar (`MediaRoutes.IMPORT_EXPORT`) and Settings (`settings/import_export`).
 */
@HiltViewModel
@Suppress("TooManyFunctions")
class ImportExportViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val importExportRepository: ImportExportRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportExportUiState())
    val uiState: StateFlow<ImportExportUiState> = _uiState.asStateFlow()

    init {
        observeScheduledBackupConfig()
        loadBackups()
    }

    private fun observeScheduledBackupConfig() {
        viewModelScope.launch {
            val coreFlow = combine(
                settingsRepository.scheduledBackupEnabledFlow,
                settingsRepository.scheduledBackupTreeUriFlow,
                settingsRepository.scheduledBackupIntervalHoursFlow,
                settingsRepository.scheduledBackupRetentionCountFlow,
                settingsRepository.scheduledBackupIncludeApiKeysFlow
            ) { enabled, uriString, intervalHours, retentionCount, includeApiKeys ->
                ScheduledBackupCoreConfig(
                    enabled = enabled,
                    treeUriString = uriString,
                    intervalHours = intervalHours,
                    retentionCount = retentionCount,
                    includeApiKeys = includeApiKeys
                )
            }

            combine(
                coreFlow,
                settingsRepository.scheduledBackupLastRunTimeFlow,
                settingsRepository.scheduledBackupLastStatusFlow
            ) { core, lastRunTime, lastStatus ->
                val uri = core.treeUriString?.takeIf { it.isNotBlank() }?.let(Uri::parse)
                val hasPermission = uri != null && importExportRepository.hasPersistedWritePermission(uri)
                val folderLabel = uri?.let { importExportRepository.resolveDisplayName(it) }
                ScheduledBackupUiState(
                    enabled = core.enabled,
                    treeUriString = core.treeUriString,
                    folderDisplayName = folderLabel,
                    permissionRevoked = core.treeUriString != null && !hasPermission,
                    intervalHours = core.intervalHours,
                    retentionCount = core.retentionCount,
                    includeApiKeys = core.includeApiKeys,
                    lastRunTime = lastRunTime,
                    lastStatus = lastStatus
                )
            }.collect { scheduledState ->
                _uiState.update { it.copy(scheduledBackup = scheduledState) }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun loadBackups() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoadingBackups = true) }
                val backups = importExportRepository.getAvailableBackups()
                _uiState.update {
                    it.copy(
                        isLoadingBackups = false,
                        availableBackups = backups
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingBackups = false,
                        error = "Failed to load local backups: ${e.message}"
                    )
                }
            }
        }
    }

    fun updateBackupOptions(transform: (PortableBackupOptions) -> PortableBackupOptions) {
        _uiState.update { state ->
            state.copy(backupOptions = transform(state.backupOptions))
        }
    }

    fun setOverwriteOnRestore(overwrite: Boolean) {
        _uiState.update { it.copy(overwriteOnRestore = overwrite) }
    }

    fun exportPortableBackupToUri(outputUri: Uri) {
        runExportOperation("Creating portable backup archive...") {
            val result = importExportRepository.exportPortableBackupToUri(
                outputUri = outputUri,
                options = _uiState.value.backupOptions
            )
            when (result) {
                is ExportResult.Success ->
                    ExportResult.Success(
                        filePath = result.filePath,
                        itemCount = result.itemCount,
                        fileSize = result.fileSize
                    )
                is ExportResult.Error -> result
            }
        }
    }

    fun importBackupFromUri(inputUri: Uri) {
        runImportOperation("Restoring backup archive...") {
            importExportRepository.importLibraryFromUri(
                inputUri = inputUri,
                overwriteExisting = _uiState.value.overwriteOnRestore
            )
        }
    }

    fun importLibrary(filePath: String, overwriteExisting: Boolean = _uiState.value.overwriteOnRestore) {
        runImportOperation("Restoring local backup...") {
            importExportRepository.importLibrary(filePath, overwriteExisting)
        }
    }

    fun exportLibraryCsvToUri(outputUri: Uri) {
        runExportOperation("Exporting library to CSV...") {
            importExportRepository.exportLibraryCsvToUri(outputUri)
        }
    }

    fun importGoodreadsCsvFromUri(inputUri: Uri) {
        runImportOperation("Importing Goodreads CSV...") {
            importExportRepository.importGoodreadsCsvFromUri(inputUri)
        }
    }

    fun exportGoodreadsCsvToUri(outputUri: Uri) {
        runExportOperation("Exporting Goodreads CSV...") {
            importExportRepository.exportGoodreadsCsvToUri(outputUri)
        }
    }

    fun importOpmlFromUri(inputUri: Uri) {
        runImportOperation("Importing podcast OPML...") {
            importExportRepository.importOpmlFromUri(inputUri)
        }
    }

    fun exportOpmlToUri(outputUri: Uri) {
        runExportOperation("Exporting podcast OPML...") {
            importExportRepository.exportOpmlToUri(outputUri)
        }
    }

    fun importCalibreFromTreeUri(treeUri: Uri) {
        runImportOperation("Importing Calibre library...") {
            importExportRepository.importCalibreFromTreeUri(
                treeUri = treeUri,
                onProgress = { imported, total ->
                    _uiState.update {
                        it.copy(activeOperation = "Importing Calibre library ($imported/$total)...")
                    }
                }
            )
        }
    }

    fun exportCalibreToTreeUri(treeUri: Uri) {
        runExportOperation("Exporting Calibre library...") {
            importExportRepository.exportCalibreToTreeUri(treeUri)
        }
    }

    fun exportSettingsToUri(outputUri: Uri) {
        runExportOperation("Exporting app settings...") {
            importExportRepository.exportSettingsToUri(
                outputUri = outputUri,
                includeEncryptedApiKeys = _uiState.value.backupOptions.includeEncryptedApiKeys
            )
        }
    }

    fun importSettingsFromUri(inputUri: Uri) {
        runImportOperation("Restoring app settings...") {
            importExportRepository.importSettingsFromUri(inputUri)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun setScheduledBackupFolder(treeUri: Uri) {
        viewModelScope.launch {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
                settingsRepository.setScheduledBackupTreeUri(treeUri.toString())
                val folderName = importExportRepository.resolveDisplayName(treeUri)
                if (_uiState.value.scheduledBackup.enabled) {
                    WorkScheduler.schedulePeriodicBackup(
                        context = appContext,
                        intervalHours = _uiState.value.scheduledBackup.intervalHours.toLong()
                    )
                }
                _uiState.update {
                    it.copy(
                        exportSuccess = "Scheduled backup folder set to $folderName",
                        error = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(error = "Could not persist folder permission: ${e.message}")
                }
            }
        }
    }

    fun setScheduledBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = _uiState.value.scheduledBackup
            if (enabled) {
                if (current.treeUriString.isNullOrBlank() || current.permissionRevoked) {
                    _uiState.update {
                        it.copy(error = "Please select a writable backup folder before enabling scheduled backups.")
                    }
                    return@launch
                }
                settingsRepository.setScheduledBackupEnabled(true)
                WorkScheduler.schedulePeriodicBackup(
                    context = appContext,
                    intervalHours = current.intervalHours.toLong()
                )
            } else {
                settingsRepository.setScheduledBackupEnabled(false)
                WorkScheduler.cancelPeriodicBackup(appContext)
            }
        }
    }

    fun setScheduledBackupIntervalHours(hours: Int) {
        viewModelScope.launch {
            settingsRepository.setScheduledBackupIntervalHours(hours)
            if (_uiState.value.scheduledBackup.enabled) {
                WorkScheduler.schedulePeriodicBackup(
                    context = appContext,
                    intervalHours = hours.toLong()
                )
            }
        }
    }

    fun setScheduledBackupRetentionCount(count: Int) {
        viewModelScope.launch {
            settingsRepository.setScheduledBackupRetentionCount(count)
        }
    }

    fun setScheduledBackupIncludeApiKeys(include: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScheduledBackupIncludeApiKeys(include)
        }
    }

    fun runScheduledBackupNow() {
        val scheduled = _uiState.value.scheduledBackup
        val uriString = scheduled.treeUriString
        if (uriString.isNullOrBlank() || scheduled.permissionRevoked) {
            _uiState.update {
                it.copy(error = "Backup folder permission is missing or revoked. Please re-select your backup folder.")
            }
            return
        }
        runExportOperation("Running scheduled backup now...") {
            val result = importExportRepository.exportScheduledBackupToDirectory(
                treeUri = Uri.parse(uriString),
                includeApiKeys = scheduled.includeApiKeys,
                retentionCount = scheduled.retentionCount
            )
            val statusMessage = when (result) {
                is ExportResult.Success -> "Backed up ${result.itemCount} items to ${result.filePath}"
                is ExportResult.Error -> "Failed: ${result.message}"
            }
            settingsRepository.recordScheduledBackupRun(System.currentTimeMillis(), statusMessage)
            result
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun deleteBackup(filePath: String) {
        viewModelScope.launch {
            try {
                val success = importExportRepository.deleteBackup(filePath)
                if (success) {
                    loadBackups()
                } else {
                    _uiState.update { it.copy(error = "Failed to delete local backup") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Delete failed: ${e.message}") }
            }
        }
    }

    fun clearStatus() {
        _uiState.update {
            it.copy(
                exportSuccess = null,
                importSuccess = null,
                error = null
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runExportOperation(
        operationLabel: String,
        block: suspend () -> ExportResult
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    activeOperation = operationLabel,
                    exportSuccess = null,
                    importSuccess = null,
                    error = null
                )
            }
            try {
                when (val result = block()) {
                    is ExportResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                activeOperation = null,
                                exportSuccess = "Exported ${result.itemCount} items to ${result.filePath}"
                            )
                        }
                    }
                    is ExportResult.Error -> {
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                activeOperation = null,
                                error = result.message
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        activeOperation = null,
                        error = "Export failed: ${e.message}"
                    )
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runImportOperation(
        operationLabel: String,
        block: suspend () -> ImportResult
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImporting = true,
                    activeOperation = operationLabel,
                    importSuccess = null,
                    exportSuccess = null,
                    error = null
                )
            }
            try {
                when (val result = block()) {
                    is ImportResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isImporting = false,
                                activeOperation = null,
                                importSuccess = "Imported ${result.importedItems} items " +
                                    "(${result.skippedItems} skipped, ${result.errors} errors)"
                            )
                        }
                    }
                    is ImportResult.Error -> {
                        _uiState.update {
                            it.copy(
                                isImporting = false,
                                activeOperation = null,
                                error = result.message
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        activeOperation = null,
                        error = "Import failed: ${e.message}"
                    )
                }
            }
        }
    }

    private data class ScheduledBackupCoreConfig(
        val enabled: Boolean,
        val treeUriString: String?,
        val intervalHours: Int,
        val retentionCount: Int,
        val includeApiKeys: Boolean
    )
}

data class ScheduledBackupUiState(
    val enabled: Boolean = false,
    val treeUriString: String? = null,
    val folderDisplayName: String? = null,
    val permissionRevoked: Boolean = false,
    val intervalHours: Int = SettingsRepository.DEFAULT_SCHEDULED_BACKUP_INTERVAL_HOURS,
    val retentionCount: Int = SettingsRepository.DEFAULT_SCHEDULED_BACKUP_RETENTION_COUNT,
    val includeApiKeys: Boolean = false,
    val lastRunTime: Long = 0L,
    val lastStatus: String? = null
)

data class ImportExportUiState(
    val isExporting: Boolean = false,
    val isImporting: Boolean = false,
    val isLoadingBackups: Boolean = false,
    val activeOperation: String? = null,
    val backupOptions: PortableBackupOptions = PortableBackupOptions(),
    val overwriteOnRestore: Boolean = false,
    val scheduledBackup: ScheduledBackupUiState = ScheduledBackupUiState(),
    val availableBackups: List<BackupInfo> = emptyList(),
    val exportSuccess: String? = null,
    val importSuccess: String? = null,
    val error: String? = null
) {
    val isBusy: Boolean get() = isExporting || isImporting
}
