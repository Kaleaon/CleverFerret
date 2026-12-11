package com.universalmedialibrary.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import com.universalmedialibrary.ui.sync.SyncErrorType
import com.universalmedialibrary.ui.sync.classifySyncError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MediaSyncViewModel @Inject constructor(
    private val plexSyncService: PlexSyncService
) : ViewModel() {

    // UI State
    private val _uiState = MutableStateFlow(PlexSyncUiState())
    val uiState: StateFlow<PlexSyncUiState> = _uiState.asStateFlow()

    // Plex servers
    val servers: StateFlow<List<PlexServer>> = plexSyncService.getAllServers()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Sync status
    val syncStatus: StateFlow<PlexSyncStatus> = plexSyncService.syncStatus
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = PlexSyncStatus.Idle
        )

    init {
        // Auto-refresh sync status
        viewModelScope.launch {
            syncStatus.collect { status ->
                val errorMsg = if (status is PlexSyncStatus.Error) status.message else null
                val errType = if (errorMsg != null) classifySyncError(errorMsg) else null
                _uiState.value = _uiState.value.copy(
                    isLoading = status is PlexSyncStatus.Syncing,
                    errorMessage = errorMsg,
                    errorType = errType,
                    successMessage = if (status is PlexSyncStatus.Success) status.message else null
                )
            }
        }
    }

    /**
     * Add a new Plex server
     */
    fun addServer(name: String, host: String, port: Int, token: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, errorType = null)

            plexSyncService.addServer(name, host, port, token)
                .onSuccess {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        successMessage = "Server added successfully",
                        showAddServerDialog = false
                    )
                }
                .onFailure { error ->
                    val detail = error.message?.takeIf { it.isNotBlank() }
                        ?: "Unable to reach server. Check your connection and server details."
                    val errorMsg = "Failed to add server: $detail"
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = errorMsg,
                        errorType = classifySyncError(error)
                    )
                }
        }
    }

    /**
     * Sync all servers
     */
    fun syncAllServers() {
        viewModelScope.launch {
            plexSyncService.syncAllServers()
                .onFailure { error ->
                    if (_uiState.value.errorMessage == null) {
                        val detail = error.message?.takeIf { it.isNotBlank() }
                            ?: "Unable to sync servers while offline."
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = detail,
                            errorType = classifySyncError(error)
                        )
                    }
                }
        }
    }

    /**
     * Retry last sync operation
     */
    fun retrySync() {
        if (!_uiState.value.isLoading) {
            syncAllServers()
        }
    }

    /**
     * Sync specific server
     */
    fun syncServer(server: PlexServer) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, errorType = null)
            plexSyncService.syncServer(server)
                .onSuccess {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        successMessage = "Synced ${server.name}"
                    )
                }
                .onFailure { error ->
                    val detail = error.message?.takeIf { it.isNotBlank() }
                        ?: "Unable to reach ${server.name}. Check your network connection."
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = "Failed to sync ${server.name}: $detail",
                        errorType = classifySyncError(error)
                    )
                }
        }
    }

    /**
     * Show add server dialog
     */
    fun showAddServerDialog() {
        _uiState.value = _uiState.value.copy(showAddServerDialog = true)
    }

    /**
     * Hide add server dialog
     */
    fun hideAddServerDialog() {
        _uiState.value = _uiState.value.copy(showAddServerDialog = false)
    }

    /**
     * Clear messages
     */
    fun clearMessages() {
        _uiState.value = _uiState.value.copy(
            errorMessage = null,
            errorType = null,
            successMessage = null
        )
    }
}

/**
 * UI State for Plex sync screen
 */
data class PlexSyncUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val errorType: SyncErrorType? = null,
    val successMessage: String? = null,
    val showAddServerDialog: Boolean = false
)
