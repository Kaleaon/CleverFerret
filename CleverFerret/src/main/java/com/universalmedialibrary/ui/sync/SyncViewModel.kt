package com.universalmedialibrary.ui.sync

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.cloud.WebDavService
import com.universalmedialibrary.services.sync.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SyncViewModel private constructor(
    private val cloudSyncEngine: CloudSyncEngine,
    private val context: Context,
    private val webDavService: WebDavService?
) : ViewModel() {

    @Inject
    constructor(
        cloudSyncEngine: CloudSyncEngine,
        webDavService: WebDavService,
        @ApplicationContext context: Context
    ) : this(cloudSyncEngine, context, webDavService)

    internal constructor(
        cloudSyncEngine: CloudSyncEngine,
        context: Context
    ) : this(cloudSyncEngine, context, null)

    private val _uiState = MutableStateFlow(SyncUiState())
    val uiState: StateFlow<SyncUiState> = _uiState.asStateFlow()

    val syncState: StateFlow<SyncState> = cloudSyncEngine.syncState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STATE_SUBSCRIPTION_TIMEOUT_MS), SyncState())

    private val _syncOptions = MutableStateFlow(SyncOptions())
    val syncOptions: StateFlow<SyncOptions> = _syncOptions.asStateFlow()

    init {
        loadLastSyncInfo()
        observeConflicts()
        loadWebDavStatus()
    }

    private fun observeConflicts() {
        viewModelScope.launch {
            cloudSyncEngine.conflicts.collect { conflicts ->
                _uiState.update { current ->
                    current.copy(
                        pendingConflicts = conflicts,
                        currentConflict = conflicts.firstOrNull()
                    )
                }
            }
        }
    }

    private fun loadWebDavStatus() {
        val service = webDavService ?: return
        viewModelScope.launch {
            val configured = service.isServerConfigured()
            val url = service.getConfiguredServerUrl()
            val username = service.getConfiguredUsername().orEmpty()
            _uiState.update { current ->
                current.copy(
                    isRemoteSyncConfigured = configured,
                    webDavConfigured = configured,
                    webDavServerUrl = url,
                    webDavUsername = username,
                    webDavConnectionState = if (configured) {
                        WebDavConnectionState.CONNECTED
                    } else {
                        WebDavConnectionState.NOT_CONFIGURED
                    }
                )
            }
        }
    }

    fun startSync(options: SyncOptions = _syncOptions.value) {
        if (_uiState.value.isSyncing) return
        viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(
                    isSyncing = true,
                    error = null,
                    errorType = null,
                    currentConflict = null
                )

                val result = cloudSyncEngine.sync(options)

                if (!result.success && result.error != null) {
                    val classified = classifySyncError(result.error)
                    _uiState.value = _uiState.value.copy(
                        isSyncing = false,
                        lastSyncResult = result,
                        error = result.error,
                        errorType = classified,
                        showSyncComplete = false
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        isSyncing = false,
                        lastSyncResult = result,
                        showSyncComplete = true
                    )
                }

                loadLastSyncInfo()
            } catch (e: Exception) {
                val errorMsg = e.message?.ifBlank { "Sync failed due to an unexpected error" }
                    ?: "Sync failed due to an unexpected error"
                _uiState.value = _uiState.value.copy(
                    isSyncing = false,
                    error = errorMsg,
                    errorType = classifySyncError(e)
                )
            }
        }
    }

    fun retrySync() {
        startSync()
    }

    fun configureWebDav(serverUrl: String, username: String, password: String) {
        val service = webDavService ?: return
        val trimmedUrl = serverUrl.trim()
        val trimmedUser = username.trim()
        if (trimmedUrl.isBlank() || trimmedUser.isBlank() || password.isBlank()) {
            _uiState.update {
                it.copy(
                    webDavConnectionState = WebDavConnectionState.ERROR,
                    webDavStatusMessage = "Server URL, username, and password are required."
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    webDavConnectionState = WebDavConnectionState.TESTING,
                    webDavStatusMessage = null
                )
            }
            val connected = service.connect(trimmedUrl, trimmedUser, password)
            if (connected) {
                _uiState.update {
                    it.copy(
                        isRemoteSyncConfigured = true,
                        webDavConfigured = true,
                        webDavServerUrl = trimmedUrl,
                        webDavUsername = trimmedUser,
                        webDavConnectionState = WebDavConnectionState.CONNECTED,
                        webDavStatusMessage = "WebDAV credentials saved"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        webDavConnectionState = WebDavConnectionState.ERROR,
                        webDavStatusMessage = "Failed to save WebDAV credentials"
                    )
                }
            }
        }
    }

    fun disconnectWebDav() {
        val service = webDavService ?: return
        service.disconnect()
        _uiState.update {
            it.copy(
                isRemoteSyncConfigured = false,
                webDavConfigured = false,
                webDavServerUrl = null,
                webDavUsername = "",
                webDavConnectionState = WebDavConnectionState.NOT_CONFIGURED,
                webDavStatusMessage = "WebDAV disconnected"
            )
        }
    }

    fun testWebDavConnection() {
        val service = webDavService ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    webDavConnectionState = WebDavConnectionState.TESTING,
                    webDavStatusMessage = "Testing WebDAV connection..."
                )
            }
            val result = service.testConnection()
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isRemoteSyncConfigured = true,
                        webDavConfigured = true,
                        webDavConnectionState = WebDavConnectionState.CONNECTED,
                        webDavStatusMessage = "Connection verified"
                    )
                }
            } else {
                val message = result.exceptionOrNull()?.message ?: "Unable to reach WebDAV server"
                _uiState.update {
                    it.copy(
                        webDavConnectionState = WebDavConnectionState.ERROR,
                        webDavStatusMessage = message
                    )
                }
            }
        }
    }

    fun handleConflict(conflict: SyncConflict, resolution: ConflictResolutionStrategy) {
        viewModelScope.launch {
            try {
                cloudSyncEngine.resolveConflict(conflict.itemId, resolution)
                val remaining = _uiState.value.pendingConflicts.filterNot { it.itemId == conflict.itemId }
                _uiState.value = _uiState.value.copy(
                    pendingConflicts = remaining,
                    currentConflict = remaining.firstOrNull()
                )
            } catch (e: Exception) {
                val errorMsg = e.message ?: "Failed to resolve conflict"
                _uiState.value = _uiState.value.copy(
                    error = errorMsg,
                    errorType = classifySyncError(e)
                )
            }
        }
    }

    fun updateSyncOptions(options: SyncOptions) {
        _syncOptions.value = options
        scheduleAutoSync(options.autoSync)
    }

    fun toggleAutoSync(enabled: Boolean) {
        _syncOptions.value = _syncOptions.value.copy(autoSync = enabled)
        if (_uiState.value.webDavConfigured) {
            scheduleAutoSync(enabled)
        }
    }

    fun toggleWifiOnly(enabled: Boolean) {
        _syncOptions.value = _syncOptions.value.copy(syncOnlyOnWifi = enabled)
        if (_syncOptions.value.autoSync && _uiState.value.webDavConfigured) {
            scheduleAutoSync(true)
        }
    }

    fun setConflictResolution(strategy: ConflictResolutionStrategy) {
        _syncOptions.value = _syncOptions.value.copy(conflictResolution = strategy)
    }

    fun dismissSyncComplete() {
        _uiState.value = _uiState.value.copy(showSyncComplete = false)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null, errorType = null)
    }

    private fun loadLastSyncInfo() {
        viewModelScope.launch {
            try {
                val lastSync = cloudSyncEngine.syncState.value.lastSyncTime
                _uiState.value = _uiState.value.copy(lastSyncTime = lastSync)
            } catch (_: Exception) {
                // Continue without last sync info
            }
        }
    }

    fun getConflicts() {
        viewModelScope.launch {
            try {
                val conflicts = cloudSyncEngine.conflicts.value
                _uiState.value = _uiState.value.copy(
                    pendingConflicts = conflicts,
                    currentConflict = conflicts.firstOrNull()
                )
            } catch (e: Exception) {
                val errorMsg = e.message ?: "Failed to load conflicts"
                _uiState.value = _uiState.value.copy(
                    error = errorMsg,
                    errorType = classifySyncError(e)
                )
            }
        }
    }

    fun skipConflict() {
        val current = _uiState.value.pendingConflicts
        if (current.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                pendingConflicts = current.drop(1),
                currentConflict = current.getOrNull(1)
            )
        }
    }
    /**
     * Schedule auto-sync using WorkScheduler
     */
    private fun scheduleAutoSync(enabled: Boolean) {
        try {
            if (enabled) {
                WorkScheduler.scheduleFeedCatalogSync(
                    context = context,
                    intervalMinutes = DEFAULT_AUTO_SYNC_INTERVAL_MINUTES,
                    wifiOnly = _syncOptions.value.syncOnlyOnWifi
                )
                android.util.Log.i(TAG, "Auto-sync scheduled via WorkScheduler")
            } else {
                WorkScheduler.cancelFeedCatalogSync(context)
                android.util.Log.i(TAG, "Auto-sync cancelled via WorkScheduler")
            }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to schedule auto-sync: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "SyncViewModel"
        const val STATE_SUBSCRIPTION_TIMEOUT_MS = 5000L
        const val DEFAULT_AUTO_SYNC_INTERVAL_MINUTES = 30L
    }
}

enum class WebDavConnectionState {
    NOT_CONFIGURED,
    CONNECTED,
    TESTING,
    ERROR
}

data class SyncUiState(
    val isSyncing: Boolean = false,
    val isRemoteSyncConfigured: Boolean = false,
    val unconfiguredMessage: String = CloudSyncEngine.REMOTE_SYNC_UNCONFIGURED_MESSAGE,
    val lastSyncTime: Long? = null,
    val lastSyncResult: SyncResult? = null,
    val currentConflict: SyncConflict? = null,
    val pendingConflicts: List<SyncConflict> = emptyList(),
    val showSyncComplete: Boolean = false,
    val error: String? = null,
    val errorType: SyncErrorType? = null,
    val webDavConfigured: Boolean = false,
    val webDavServerUrl: String? = null,
    val webDavUsername: String = "",
    val webDavConnectionState: WebDavConnectionState = WebDavConnectionState.NOT_CONFIGURED,
    val webDavStatusMessage: String? = null
)

/**
 * Structured sync error classification distinguishing auth, network, and server errors.
 */
enum class SyncErrorType {
    AUTH_EXPIRED,
    NETWORK_OFFLINE,
    SERVER_ERROR,
    UNKNOWN
}

private val AUTH_KEYWORDS = listOf(
    "401", "403", "auth", "unauthorized", "forbidden", "token", "credential", "expired", "login"
)
private val NETWORK_KEYWORDS = listOf(
    "offline", "network", "connect", "timeout", "unreachable", "no internet", "unknownhost", "socket", "host"
)
private val SERVER_KEYWORDS = listOf(
    "500", "502", "503", "504", "server error", "internal server", "bad gateway", "service unavailable", "internal error"
)

/**
 * Classifies a throwable into a structured SyncErrorType.
 */
fun classifySyncError(throwable: Throwable?): SyncErrorType {
    if (throwable == null) return SyncErrorType.UNKNOWN
    return classifySyncError(throwable.message)
}

/**
 * Classifies an error message into a structured SyncErrorType.
 */
fun classifySyncError(message: String?): SyncErrorType {
    if (message.isNullOrBlank()) return SyncErrorType.UNKNOWN
    val lower = message.lowercase()
    return when {
        AUTH_KEYWORDS.any { lower.contains(it) } -> SyncErrorType.AUTH_EXPIRED
        SERVER_KEYWORDS.any { lower.contains(it) } -> SyncErrorType.SERVER_ERROR
        NETWORK_KEYWORDS.any { lower.contains(it) } -> SyncErrorType.NETWORK_OFFLINE
        else -> SyncErrorType.UNKNOWN
    }
}

/**
 * Returns contextual diagnostic advice based on the classified error type.
 */
fun getSyncErrorDiagnosticTip(errorType: SyncErrorType, error: String? = null): String {
    return when (errorType) {
        SyncErrorType.AUTH_EXPIRED ->
            "Your session or credentials have expired. Please re-authenticate to continue syncing."
        SyncErrorType.NETWORK_OFFLINE ->
            "Unable to connect to the network. Please check your internet connection and try again."
        SyncErrorType.SERVER_ERROR ->
            "The remote server is temporarily unavailable or returned an error. Please try again later."
        SyncErrorType.UNKNOWN ->
            if (error.isNullOrBlank()) {
                "An unexpected synchronization error occurred. Please check your settings or try again."
            } else {
                "An unexpected error occurred: $error"
            }
    }
}
