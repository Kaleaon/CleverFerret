package com.universalmedialibrary.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.ui.components.PendingDeletion
import com.universalmedialibrary.ui.components.PendingDeletionCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MediaServerSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaServerRepository: MediaServerRepository,
    private val settingsRepository: com.universalmedialibrary.data.repository.SettingsRepository
) : ViewModel() {

    val selectedTheme: StateFlow<com.universalmedialibrary.ui.theme.CleverFerretTheme> = settingsRepository.themeFlow
        .stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000),
            initialValue = com.universalmedialibrary.ui.theme.CleverFerretTheme.NAVY_GOLD
        )

    val darkMode: StateFlow<Boolean> = settingsRepository.darkModeFlow
        .stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    internal val pendingDeletionCoordinator = PendingDeletionCoordinator<Pair<ServerType, Long>, ServerInfo>()
    val pendingServerDeletion: StateFlow<PendingDeletion<Pair<ServerType, Long>, ServerInfo>?> =
        pendingDeletionCoordinator.pending

    private val _uiState = MutableStateFlow(MediaServerSettingsUiState())
    val uiState: StateFlow<MediaServerSettingsUiState> = _uiState.asStateFlow()

    init {
        loadServers()
        loadRemoteSyncSettings()
    }

    private fun loadRemoteSyncSettings() {
        viewModelScope.launch {
            combine(
                settingsRepository.remoteSyncEnabledFlow,
                settingsRepository.remoteSyncIntervalMinutesFlow,
                settingsRepository.remoteSyncWifiOnlyFlow
            ) { enabled, intervalMinutes, wifiOnly ->
                Triple(enabled, intervalMinutes, wifiOnly)
            }.collect { (enabled, intervalMinutes, wifiOnly) ->
                _uiState.update {
                    it.copy(
                        periodicSyncEnabled = enabled,
                        syncIntervalMinutes = intervalMinutes,
                        syncWifiOnly = wifiOnly
                    )
                }
            }
        }
    }

    fun setPeriodicSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setRemoteSyncEnabled(enabled)
            val state = _uiState.value
            if (enabled) {
                WorkScheduler.schedulePeriodicRemoteSync(
                    context = context,
                    intervalMinutes = state.syncIntervalMinutes,
                    wifiOnly = state.syncWifiOnly
                )
            } else {
                WorkScheduler.cancelPeriodicRemoteSync(context)
            }
        }
    }

    fun setSyncIntervalMinutes(intervalMinutes: Long) {
        val clamped = intervalMinutes.coerceAtLeast(WorkScheduler.MIN_REMOTE_SYNC_INTERVAL_MINUTES)
        viewModelScope.launch {
            settingsRepository.setRemoteSyncIntervalMinutes(clamped)
            val state = _uiState.value
            if (state.periodicSyncEnabled) {
                WorkScheduler.schedulePeriodicRemoteSync(
                    context = context,
                    intervalMinutes = clamped,
                    wifiOnly = state.syncWifiOnly
                )
            }
        }
    }

    fun setSyncWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            settingsRepository.setRemoteSyncWifiOnly(wifiOnly)
            val state = _uiState.value
            if (state.periodicSyncEnabled) {
                WorkScheduler.schedulePeriodicRemoteSync(
                    context = context,
                    intervalMinutes = state.syncIntervalMinutes,
                    wifiOnly = wifiOnly
                )
            }
        }
    }

    private fun loadServers() {
        observeServerList(
            source = mediaServerRepository.getAllJellyfinServers(),
            serverType = ServerType.JELLYFIN,
            idSelector = { it.id },
            mapper = { server ->
                ServerInfo(server.id, server.name, server.url, server.isActive, ServerType.JELLYFIN)
            },
            updater = { state, servers -> state.copy(jellyfinServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllPlexServers(),
            serverType = ServerType.PLEX,
            idSelector = { it.serverId },
            mapper = { server ->
                ServerInfo(server.serverId, server.name, server.url, server.isActive, ServerType.PLEX)
            },
            updater = { state, servers -> state.copy(plexServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllEmbyServers(),
            serverType = ServerType.EMBY,
            idSelector = { it.id },
            mapper = { server ->
                ServerInfo(server.id, server.name, server.url, server.isActive, ServerType.EMBY)
            },
            updater = { state, servers -> state.copy(embyServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllYaaccServers(),
            serverType = ServerType.YAACC,
            idSelector = { it.id },
            mapper = { server ->
                ServerInfo(server.id, server.name, server.url, server.isActive, ServerType.YAACC)
            },
            updater = { state, servers -> state.copy(yaaccServers = servers) }
        )
    }

    private fun <T> observeServerList(
        source: kotlinx.coroutines.flow.Flow<List<T>>,
        serverType: ServerType,
        idSelector: (T) -> Long,
        mapper: (T) -> ServerInfo,
        updater: (MediaServerSettingsUiState, List<ServerInfo>) -> MediaServerSettingsUiState
    ) {
        viewModelScope.launch {
            combine(source, pendingDeletionCoordinator.hiddenKeys) { servers, hiddenKeys ->
                servers
                    .filterNot { (serverType to idSelector(it)) in hiddenKeys }
                    .map(mapper)
            }.collect { visibleServers ->
                _uiState.update { state -> updater(state, visibleServers) }
            }
        }
    }

    fun addServer(
        type: ServerType,
        name: String,
        url: String,
        username: String,
        password: String,
        apiKey: String
    ) {
        viewModelScope.launch {
            when (type) {
                ServerType.JELLYFIN -> {
                    val parts = url.trimEnd('/').split("://").last().split(":")
                    val host = parts[0]
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 8096
                    val server = JellyfinServer(
                        name = name,
                        host = host,
                        port = port,
                        apiKey = null,
                        userId = null,
                        isActive = false
                    )
                    val id = mediaServerRepository.insertJellyfinServer(server)
                    
                    // Test connection
                    val result = mediaServerRepository.testJellyfinConnection(server)
                    if (result.isSuccess) {
                        mediaServerRepository.updateJellyfinServer(server.copy(
                            id = id,
                            isActive = true,
                            apiKey = result.getOrNull()
                        ))
                    }
                }
                ServerType.PLEX -> {
                    val parts = url.trimEnd('/').split("://").last().split(":")
                    val host = parts[0]
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 32400
                    val server = PlexServer(
                        name = name,
                        host = host,
                        port = port,
                        token = apiKey,
                        isActive = false
                    )
                    val id = mediaServerRepository.insertPlexServer(server)
                    
                    // Test connection
                    val result = mediaServerRepository.testPlexConnection(server)
                    if (result.isSuccess) {
                        mediaServerRepository.updatePlexServer(server.copy(
                            serverId = id,
                            isActive = true
                        ))
                    }
                }
                ServerType.EMBY -> {
                    val parts = url.trimEnd('/').split("://").last().split(":")
                    val host = parts[0]
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 8096
                    val server = EmbyServer(
                        name = name,
                        host = host,
                        port = port,
                        apiKey = null,
                        userId = null,
                        isActive = false
                    )
                    val id = mediaServerRepository.insertEmbyServer(server)
                    
                    // Test connection
                    val result = mediaServerRepository.testEmbyConnection(server)
                    if (result.isSuccess) {
                        mediaServerRepository.updateEmbyServer(server.copy(
                            id = id,
                            isActive = true
                        ))
                    }
                }
                ServerType.YAACC -> {
                    val parts = url.trimEnd('/').split("://").last().split(":")
                    val host = parts[0]
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 8200
                    val server = YaaccServer(
                        name = name,
                        host = host,
                        port = port,
                        isActive = false
                    )
                    val id = mediaServerRepository.insertYaaccServer(server)
                    
                    // Test connection
                    val result = mediaServerRepository.testYaaccConnection(server)
                    if (result.isSuccess) {
                        mediaServerRepository.updateYaaccServer(server.copy(
                            id = id,
                            isActive = true
                        ))
                    }
                }
            }
        }
    }

    fun testConnection(server: ServerInfo) {
        viewModelScope.launch {
            when (server.type) {
                ServerType.JELLYFIN -> {
                    val jellyfinServer = mediaServerRepository.getJellyfinServerById(server.id)
                    jellyfinServer?.let {
                        val result = mediaServerRepository.testJellyfinConnection(it)
                        mediaServerRepository.updateJellyfinServer(it.copy(
                            isActive = result.isSuccess,
                            apiKey = result.getOrNull()
                        ))
                    }
                }
                ServerType.PLEX -> {
                    val plexServer = mediaServerRepository.getPlexServerById(server.id)
                    plexServer?.let {
                        val result = mediaServerRepository.testPlexConnection(it)
                        mediaServerRepository.updatePlexServer(it.copy(
                            isActive = result.isSuccess
                        ))
                    }
                }
                ServerType.EMBY -> {
                    val embyServer = mediaServerRepository.getEmbyServerById(server.id)
                    embyServer?.let {
                        val result = mediaServerRepository.testEmbyConnection(it)
                        mediaServerRepository.updateEmbyServer(it.copy(
                            isActive = result.isSuccess
                        ))
                    }
                }
                ServerType.YAACC -> {
                    val yaaccServer = mediaServerRepository.getYaaccServerById(server.id)
                    yaaccServer?.let {
                        val result = mediaServerRepository.testYaaccConnection(it)
                        mediaServerRepository.updateYaaccServer(it.copy(
                            isActive = result.isSuccess
                        ))
                    }
                }
            }
        }
    }

    fun stageDeleteServer(server: ServerInfo) {
        viewModelScope.launch {
            pendingDeletionCoordinator.stage(
                key = server.type to server.id,
                item = server,
                onCommit = { deleteServerNow(server) }
            )
        }
    }

    fun undoPendingServerDeletion(token: Long) {
        pendingDeletionCoordinator.undo(token)
    }

    fun commitPendingServerDeletion(token: Long) {
        viewModelScope.launch {
            pendingDeletionCoordinator.commit(token)
        }
    }

    fun flushPendingServerDeletion() {
        pendingDeletionCoordinator.flushPending()
    }

    fun deleteServer(server: ServerInfo) {
        viewModelScope.launch {
            deleteServerNow(server)
        }
    }

    private suspend fun deleteServerNow(server: ServerInfo) {
        when (server.type) {
            ServerType.JELLYFIN -> mediaServerRepository.deleteJellyfinServerById(server.id)
            ServerType.PLEX -> mediaServerRepository.deletePlexServerById(server.id)
            ServerType.EMBY -> mediaServerRepository.deleteEmbyServerById(server.id)
            ServerType.YAACC -> mediaServerRepository.deleteYaaccServerById(server.id)
        }
    }

    override fun onCleared() {
        flushPendingServerDeletion()
        super.onCleared()
    }
}

data class MediaServerSettingsUiState(
    val jellyfinServers: List<ServerInfo> = emptyList(),
    val plexServers: List<ServerInfo> = emptyList(),
    val embyServers: List<ServerInfo> = emptyList(),
    val yaaccServers: List<ServerInfo> = emptyList(),
    val periodicSyncEnabled: Boolean = true,
    val syncIntervalMinutes: Long = WorkScheduler.DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES,
    val syncWifiOnly: Boolean = false
)

data class ServerInfo(
    val id: Long,
    val name: String,
    val url: String,
    val isConnected: Boolean,
    val type: ServerType
)