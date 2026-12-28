package com.universalmedialibrary.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.local.entity.isPrivateOrLocalHost
import com.universalmedialibrary.data.local.entity.parseServerUrl
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.sync.ServerCredentialManager
import com.universalmedialibrary.ui.components.PendingDeletion
import com.universalmedialibrary.ui.components.PendingDeletionCoordinator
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
    private val settingsRepository: com.universalmedialibrary.data.repository.SettingsRepository,
    private val credentialManager: ServerCredentialManager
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
                if (state.plexServers.any { it.isConnected }) {
                    WorkScheduler.schedulePeriodicPlexSync(
                        context = context,
                        intervalMinutes = state.syncIntervalMinutes,
                        wifiOnly = state.syncWifiOnly
                    )
                }
            } else {
                WorkScheduler.cancelPeriodicRemoteSync(context)
                WorkScheduler.cancelPeriodicPlexSync(context)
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
                if (state.plexServers.any { it.isConnected }) {
                    WorkScheduler.schedulePeriodicPlexSync(
                        context = context,
                        intervalMinutes = clamped,
                        wifiOnly = state.syncWifiOnly
                    )
                }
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
                if (state.plexServers.any { it.isConnected }) {
                    WorkScheduler.schedulePeriodicPlexSync(
                        context = context,
                        intervalMinutes = state.syncIntervalMinutes,
                        wifiOnly = wifiOnly
                    )
                }
            }
        }
    }

    private fun loadServers() {
        observeServerList(
            source = mediaServerRepository.getAllJellyfinServers(),
            serverType = ServerType.JELLYFIN,
            idSelector = { it.id },
            mapper = { s, testing, err -> ServerInfo(s.id, s.name, s.url, s.isActive, testing, err, ServerType.JELLYFIN) },
            updater = { state, servers -> state.copy(jellyfinServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllPlexServers(),
            serverType = ServerType.PLEX,
            idSelector = { it.serverId },
            mapper = { s, testing, err -> ServerInfo(s.serverId, s.name, s.url, s.isActive, testing, err, ServerType.PLEX) },
            updater = { state, servers -> state.copy(plexServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllEmbyServers(),
            serverType = ServerType.EMBY,
            idSelector = { it.id },
            mapper = { s, testing, err -> ServerInfo(s.id, s.name, s.url, s.isActive, testing, err, ServerType.EMBY) },
            updater = { state, servers -> state.copy(embyServers = servers) }
        )
        observeServerList(
            source = mediaServerRepository.getAllYaaccServers(),
            serverType = ServerType.YAACC,
            idSelector = { it.id },
            mapper = { s, testing, err -> ServerInfo(s.id, s.name, s.url, s.isActive, testing, err, ServerType.YAACC) },
            updater = { state, servers -> state.copy(yaaccServers = servers) }
        )
    }

    private fun <T> observeServerList(
        source: kotlinx.coroutines.flow.Flow<List<T>>,
        serverType: ServerType,
        idSelector: (T) -> Long,
        mapper: (T, Boolean, String?) -> ServerInfo,
        updater: (MediaServerSettingsUiState, List<ServerInfo>) -> MediaServerSettingsUiState
    ) {
        viewModelScope.launch {
            combine(
                source,
                pendingDeletionCoordinator.hiddenKeys,
                testingServerKeys,
                serverErrors
            ) { servers, hiddenKeys, testing, errors ->
                servers
                    .filterNot { (serverType to idSelector(it)) in hiddenKeys }
                    .map { server ->
                        val key = serverKey(serverType, idSelector(server))
                        mapper(server, key in testing, errors[key])
                    }
            }.collect { visibleServers ->
                _uiState.update { state -> updater(state, visibleServers) }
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

    private fun validateRemoteTransport(scheme: String, host: String): String? {
        return if (scheme == "http" && !isPrivateOrLocalHost(host)) {
            "Cleartext HTTP is only allowed for private local network servers. Use https:// for remote servers."
        } else {
            null
        }
    }

    private suspend fun addJellyfinServer(
        name: String,
        url: String,
        username: String,
        password: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "https", defaultPort = DEFAULT_JELLYFIN_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }
        validateRemoteTransport(parsed.scheme, parsed.host)?.let { transportError ->
            _uiState.update { it.copy(isAddingServer = false, addServerError = transportError) }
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
        credentialManager.saveCredentials(
            serverType = ServerType.JELLYFIN.name,
            serverId = id,
            host = parsed.host,
            port = parsed.port,
            username = username.trim(),
            password = password,
            token = session.accessToken,
            scheme = parsed.scheme,
            basePath = parsed.basePath
        )
        clearServerError(ServerType.JELLYFIN, id)
        _uiState.update { it.copy(isAddingServer = false, addServerError = null, addServerSuccess = true) }
    }

    private suspend fun addEmbyServer(
        name: String,
        url: String,
        username: String,
        password: String
    ) {
        val parsed = parseServerUrl(url, defaultScheme = "https", defaultPort = DEFAULT_EMBY_PORT)
            .getOrElse { error ->
                _uiState.update { it.copy(isAddingServer = false, addServerError = error.message ?: "Invalid server URL") }
                return
            }
        validateRemoteTransport(parsed.scheme, parsed.host)?.let { transportError ->
            _uiState.update { it.copy(isAddingServer = false, addServerError = transportError) }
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
        credentialManager.saveCredentials(
            serverType = ServerType.EMBY.name,
            serverId = id,
            host = parsed.host,
            port = parsed.port,
            username = username.trim(),
            password = password,
            token = session.accessToken,
            scheme = parsed.scheme,
            basePath = parsed.basePath
        )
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
        validateRemoteTransport(parsed.scheme, parsed.host)?.let { transportError ->
            _uiState.update { it.copy(isAddingServer = false, addServerError = transportError) }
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
        credentialManager.saveCredentials(
            serverType = ServerType.PLEX.name,
            serverId = id,
            host = parsed.host,
            port = parsed.port,
            token = apiKey.trim(),
            scheme = parsed.scheme,
            basePath = parsed.basePath
        )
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
        clearServerError(server.type, server.id)
        when (server.type) {
            ServerType.JELLYFIN -> {
                mediaServerRepository.deleteJellyfinServerById(server.id)
                credentialManager.clearCredentials(ServerType.JELLYFIN.name, server.id)
            }
            ServerType.PLEX -> {
                mediaServerRepository.deletePlexServerById(server.id)
                credentialManager.clearCredentials(ServerType.PLEX.name, server.id)
            }
            ServerType.EMBY -> {
                mediaServerRepository.deleteEmbyServerById(server.id)
                credentialManager.clearCredentials(ServerType.EMBY.name, server.id)
            }
            ServerType.YAACC -> mediaServerRepository.deleteYaaccServerById(server.id)
        }
    }

    private fun serverKey(type: ServerType, id: Long): String = "${type.name}:$id"

    private fun setServerError(type: ServerType, id: Long, message: String) {
        serverErrors.update { it + (serverKey(type, id) to message) }
    }

    private fun clearServerError(type: ServerType, id: Long) {
        serverErrors.update { it - serverKey(type, id) }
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
