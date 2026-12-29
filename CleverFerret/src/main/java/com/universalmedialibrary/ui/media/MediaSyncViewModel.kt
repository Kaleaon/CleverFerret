package com.universalmedialibrary.ui.media

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.plex.PlexEventListener
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import com.universalmedialibrary.ui.sync.SyncErrorType
import com.universalmedialibrary.ui.sync.classifySyncError
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MediaSyncViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val plexSyncService: PlexSyncService,
    private val plexEventListener: PlexEventListener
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
        // Auto-refresh sync status without clobbering locally triggered loading/error states with initial Idle
        viewModelScope.launch {
            var hasObservedNonIdle = false
            syncStatus.collect { status ->
                when (status) {
                    is PlexSyncStatus.Idle -> {
                        if (hasObservedNonIdle) {
                            _uiState.value = _uiState.value.copy(isLoading = false)
                        }
                    }
                    is PlexSyncStatus.Syncing -> {
                        hasObservedNonIdle = true
                        _uiState.value = _uiState.value.copy(
                            isLoading = true,
                            errorMessage = null,
                            errorType = null,
                            successMessage = null
                        )
                    }
                    is PlexSyncStatus.Success -> {
                        hasObservedNonIdle = true
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = null,
                            errorType = null,
                            successMessage = status.message
                        )
                    }
                    is PlexSyncStatus.Error -> {
                        hasObservedNonIdle = true
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = status.message,
                            errorType = classifySyncError(status.message),
                            successMessage = null
                        )
                    }
                }
            }
        }
    }

    /**
     * Add a new Plex server and connect its real-time event listener.
     */
    fun addServer(name: String, host: String, port: Int, token: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, errorType = null)

            plexSyncService.addServer(name, host, port, token)
                .onSuccess { server ->
                    plexEventListener.connectServer(server)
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
     * Enqueue a durable one-off WorkManager sync for all active Plex servers.
     */
    fun syncAllServers() {
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            errorMessage = null,
            errorType = null,
            successMessage = null
        )
        runCatching {
            WorkScheduler.scheduleOneOffPlexSync(context = context)
        }.onFailure { error ->
            val detail = error.message?.takeIf { it.isNotBlank() }
                ?: "Unable to sync servers while offline."
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = detail,
                errorType = classifySyncError(error)
            )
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
     * Enqueue a durable one-off WorkManager sync for a specific Plex server.
     */
    fun syncServer(server: PlexServer) {
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            errorMessage = null,
            errorType = null,
            successMessage = null
        )
        runCatching {
            WorkScheduler.scheduleOneOffPlexSync(
                context = context,
                serverId = server.serverId
            )
        }.onFailure { error ->
            val detail = error.message?.takeIf { it.isNotBlank() }
                ?: "Unable to reach ${server.name}. Check your network connection."
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = "Failed to sync ${server.name}: $detail",
                errorType = classifySyncError(error)
            )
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
