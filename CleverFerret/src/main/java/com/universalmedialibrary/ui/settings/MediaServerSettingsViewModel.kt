package com.universalmedialibrary.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.local.entity.parseServerUrl
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.jobs.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val DEFAULT_JELLYFIN_PORT = 8096
private const val DEFAULT_EMBY_PORT = 8096
private const val DEFAULT_PLEX_PORT = 32400
private const val DEFAULT_YAACC_PORT = 8200
private const val STATE_SHARING_TIMEOUT_MS = 5_000L

@HiltViewModel
class MediaServerSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaServerRepository: MediaServerRepository,
    private val settingsRepository: com.universalmedialibrary.data.repository.SettingsRepository
) : ViewModel() {

    val selectedTheme: StateFlow<com.universalmedialibrary.ui.theme.CleverFerretTheme> = settingsRepository.themeFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STATE_SHARING_TIMEOUT_MS),
            initialValue = com.universalmedialibrary.ui.theme.CleverFerretTheme.NAVY_GOLD
        )

    val darkMode: StateFlow<Boolean> = settingsRepository.darkModeFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STATE_SHARING_TIMEOUT_MS),
            initialValue = true
        )

    private val testingServerKeys = MutableStateFlow<Set<String>>(emptySet())
    private val serverErrors = MutableStateFlow<Map<String, String>>(emptyMap())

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
        viewModelScope.launch {
            combine(
                mediaServerRepository.getAllJellyfinServers(),
                testingServerKeys,
                serverErrors
            ) { servers, testing, errors ->
                servers.map { server ->
                    val key = serverKey(ServerType.JELLYFIN, server.id)
                    ServerInfo(
                        id = server.id,
                        name = server.name,
                        url = server.url,
                        isConnected = server.isActive,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = ServerType.JELLYFIN
                    )
                }
            }.collect { list ->
                _uiState.update { it.copy(jellyfinServers = list) }
            }
        }

        viewModelScope.launch {
            combine(
                mediaServerRepository.getAllPlexServers(),
                testingServerKeys,
                serverErrors
            ) { servers, testing, errors ->
                servers.map { server ->
                    val key = serverKey(ServerType.PLEX, server.serverId)
                    ServerInfo(
                        id = server.serverId,
                        name = server.name,
                        url = server.url,
                        isConnected = server.isActive,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = ServerType.PLEX
                    )
                }
            }.collect { list ->
                _uiState.update { it.copy(plexServers = list) }
            }
        }

        viewModelScope.launch {
            combine(
                mediaServerRepository.getAllEmbyServers(),
                testingServerKeys,
                serverErrors
            ) { servers, testing, errors ->
                servers.map { server ->
                    val key = serverKey(ServerType.EMBY, server.id)
                    ServerInfo(
                        id = server.id,
                        name = server.name,
                        url = server.url,
                        isConnected = server.isActive,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = ServerType.EMBY
                    )
                }
            }.collect { list ->
                _uiState.update { it.copy(embyServers = list) }
            }
        }

        viewModelScope.launch {
            combine(
                mediaServerRepository.getAllYaaccServers(),
                testingServerKeys,
                serverErrors
            ) { servers, testing, errors ->
                servers.map { server ->
                    val key = serverKey(ServerType.YAACC, server.id)
                    ServerInfo(
                        id = server.id,
                        name = server.name,
                        url = server.url,
                        isConnected = server.isActive,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = ServerType.YAACC
                    )
                }
            }.collect { list ->
                _uiState.update { it.copy(yaaccServers = list) }
            }
        }
    }

    fun clearAddServerState() {
        _uiState.update {
            it.copy(
                isAddingServer = false,
                addServerError = null,
                addServerSuccess = false
            )
        }
    }

    @Suppress("LongParameterList")
    fun addServer(
        type: ServerType,
        name: String,
        url: String,
        username: String,
        password: String,
        apiKey: String
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAddingServer = true, addServerError = null, addServerSuccess = false) }
            when (type) {
                ServerType.JELLYFIN -> addJellyfinServer(name, url, username, password)
                ServerType.PLEX -> addPlexServer(name, url, apiKey)
                ServerType.EMBY -> addEmbyServer(name, url, username, password)
                ServerType.YAACC -> addYaaccServer(name, url)
            }
        }
    }

    private suspend fun addJellyfinServer(
        name: String,
        url: String,
        username: String,
        password: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "http", defaultPort = DEFAULT_JELLYFIN_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }

        val authResult = mediaServerRepository.authenticateJellyfin(parsed.url, username.trim(), password)
        if (authResult.isFailure) {
            val formatted = ConnectionErrorFormatter.format(authResult.exceptionOrNull(), parsed.host, parsed.port)
            _uiState.update { it.copy(isAddingServer = false, addServerError = formatted) }
            return
        }

        val session = authResult.getOrThrow()
        val server = JellyfinServer(
            name = name.trim(),
            host = parsed.host,
            port = parsed.port,
            scheme = parsed.scheme,
            basePath = parsed.basePath,
            apiKey = session.accessToken,
            userId = session.userId,
            isActive = true
        )
        val id = mediaServerRepository.insertJellyfinServer(server)
        clearServerError(ServerType.JELLYFIN, id)
        _uiState.update { it.copy(isAddingServer = false, addServerError = null, addServerSuccess = true) }
    }

    private suspend fun addEmbyServer(
        name: String,
        url: String,
        username: String,
        password: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "http", defaultPort = DEFAULT_EMBY_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }

        val authResult = mediaServerRepository.authenticateEmby(parsed.url, username.trim(), password)
        if (authResult.isFailure) {
            val formatted = ConnectionErrorFormatter.format(authResult.exceptionOrNull(), parsed.host, parsed.port)
            _uiState.update { it.copy(isAddingServer = false, addServerError = formatted) }
            return
        }

        val session = authResult.getOrThrow()
        val server = EmbyServer(
            name = name.trim(),
            host = parsed.host,
            port = parsed.port,
            scheme = parsed.scheme,
            basePath = parsed.basePath,
            apiKey = session.accessToken,
            userId = session.userId,
            isActive = true
        )
        val id = mediaServerRepository.insertEmbyServer(server)
        clearServerError(ServerType.EMBY, id)
        _uiState.update { it.copy(isAddingServer = false, addServerError = null, addServerSuccess = true) }
    }

    private suspend fun addPlexServer(
        name: String,
        url: String,
        apiKey: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "https", defaultPort = DEFAULT_PLEX_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }

        val server = PlexServer(
            name = name.trim(),
            host = parsed.host,
            port = parsed.port,
            scheme = parsed.scheme,
            basePath = parsed.basePath,
            token = apiKey.trim(),
            isActive = false
        )
        val id = mediaServerRepository.insertPlexServer(server)
        val result = mediaServerRepository.testPlexConnection(server.copy(serverId = id))
        if (result.isSuccess) {
            mediaServerRepository.updatePlexServer(server.copy(serverId = id, isActive = true))
            clearServerError(ServerType.PLEX, id)
        } else {
            setServerError(
                ServerType.PLEX,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), parsed.host, parsed.port)
            )
        }
        _uiState.update { it.copy(isAddingServer = false, addServerError = null, addServerSuccess = true) }
    }

    private suspend fun addYaaccServer(
        name: String,
        url: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "http", defaultPort = DEFAULT_YAACC_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }

        val server = YaaccServer(
            name = name.trim(),
            host = parsed.host,
            port = parsed.port,
            scheme = parsed.scheme,
            basePath = parsed.basePath,
            isActive = false
        )
        val id = mediaServerRepository.insertYaaccServer(server)
        val result = mediaServerRepository.testYaaccConnection(server.copy(id = id))
        if (result.isSuccess) {
            mediaServerRepository.updateYaaccServer(server.copy(id = id, isActive = true))
            clearServerError(ServerType.YAACC, id)
        } else {
            setServerError(
                ServerType.YAACC,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), parsed.host, parsed.port)
            )
        }
        _uiState.update { it.copy(isAddingServer = false, addServerError = null, addServerSuccess = true) }
    }

    fun testConnection(server: ServerInfo) {
        val key = serverKey(server.type, server.id)
        viewModelScope.launch {
            testingServerKeys.update { it + key }
            clearServerError(server.type, server.id)
            try {
                when (server.type) {
                    ServerType.JELLYFIN -> testJellyfinServer(server.id)
                    ServerType.PLEX -> testPlexServer(server.id)
                    ServerType.EMBY -> testEmbyServer(server.id)
                    ServerType.YAACC -> testYaaccServer(server.id)
                }
            } finally {
                testingServerKeys.update { it - key }
            }
        }
    }

    private suspend fun testJellyfinServer(id: Long) {
        val jellyfinServer = mediaServerRepository.getJellyfinServerById(id) ?: return
        val result = mediaServerRepository.testJellyfinConnection(jellyfinServer)
        mediaServerRepository.updateJellyfinServer(
            jellyfinServer.copy(
                isActive = result.isSuccess,
                apiKey = result.getOrNull() ?: jellyfinServer.apiKey
            )
        )
        if (result.isFailure) {
            setServerError(
                ServerType.JELLYFIN,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), jellyfinServer.host, jellyfinServer.port)
            )
        }
    }

    private suspend fun testPlexServer(id: Long) {
        val plexServer = mediaServerRepository.getPlexServerById(id) ?: return
        val result = mediaServerRepository.testPlexConnection(plexServer)
        mediaServerRepository.updatePlexServer(plexServer.copy(isActive = result.isSuccess))
        if (result.isFailure) {
            setServerError(
                ServerType.PLEX,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), plexServer.host, plexServer.port)
            )
        }
    }

    private suspend fun testEmbyServer(id: Long) {
        val embyServer = mediaServerRepository.getEmbyServerById(id) ?: return
        val result = mediaServerRepository.testEmbyConnection(embyServer)
        mediaServerRepository.updateEmbyServer(embyServer.copy(isActive = result.isSuccess))
        if (result.isFailure) {
            setServerError(
                ServerType.EMBY,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), embyServer.host, embyServer.port)
            )
        }
    }

    private suspend fun testYaaccServer(id: Long) {
        val yaaccServer = mediaServerRepository.getYaaccServerById(id) ?: return
        val result = mediaServerRepository.testYaaccConnection(yaaccServer)
        mediaServerRepository.updateYaaccServer(yaaccServer.copy(isActive = result.isSuccess))
        if (result.isFailure) {
            setServerError(
                ServerType.YAACC,
                id,
                ConnectionErrorFormatter.format(result.exceptionOrNull(), yaaccServer.host, yaaccServer.port)
            )
        }
    }

    fun deleteServer(server: ServerInfo) {
        viewModelScope.launch {
            clearServerError(server.type, server.id)
            when (server.type) {
                ServerType.JELLYFIN -> mediaServerRepository.deleteJellyfinServerById(server.id)
                ServerType.PLEX -> mediaServerRepository.deletePlexServerById(server.id)
                ServerType.EMBY -> mediaServerRepository.deleteEmbyServerById(server.id)
                ServerType.YAACC -> mediaServerRepository.deleteYaaccServerById(server.id)
            }
        }
    }

    private fun serverKey(type: ServerType, id: Long): String = "${type.name}:$id"

    private fun setServerError(type: ServerType, id: Long, message: String) {
        serverErrors.update { it + (serverKey(type, id) to message) }
    }

    private fun clearServerError(type: ServerType, id: Long) {
        serverErrors.update { it - serverKey(type, id) }
    }
}

data class MediaServerSettingsUiState(
    val jellyfinServers: List<ServerInfo> = emptyList(),
    val plexServers: List<ServerInfo> = emptyList(),
    val embyServers: List<ServerInfo> = emptyList(),
    val yaaccServers: List<ServerInfo> = emptyList(),
    val periodicSyncEnabled: Boolean = true,
    val syncIntervalMinutes: Long = WorkScheduler.DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES,
    val syncWifiOnly: Boolean = false,
    val isAddingServer: Boolean = false,
    val addServerError: String? = null,
    val addServerSuccess: Boolean = false
)

data class ServerInfo(
    val id: Long,
    val name: String,
    val url: String,
    val isConnected: Boolean,
    val isTesting: Boolean = false,
    val errorMessage: String? = null,
    val type: ServerType
)
