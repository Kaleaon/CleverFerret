package com.universalmedialibrary.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.WebDavConfig
import com.universalmedialibrary.ui.components.PendingDeletion
import com.universalmedialibrary.ui.components.PendingDeletionCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI
import javax.inject.Inject

private const val DEFAULT_SMB_PORT = 445
private const val DEFAULT_HTTPS_PORT = 443
private const val DEFAULT_HTTP_PORT = 80
private const val STATE_SHARING_TIMEOUT_MS = 5_000L

data class BrowseStorageEvent(
    val type: StorageType,
    val index: Int
)

@HiltViewModel
class NetworkStorageSettingsViewModel @Inject constructor(
    private val networkStorageRepository: NetworkStorageRepository,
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

    private val connectionStatus = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val testingKeys = MutableStateFlow<Set<String>>(emptySet())
    private val errorMessages = MutableStateFlow<Map<String, String>>(emptyMap())

    internal val pendingDeletionCoordinator =
        PendingDeletionCoordinator<Pair<StorageType, Long>, NetworkStorageInfo>()
    val pendingStorageDeletion: StateFlow<PendingDeletion<Pair<StorageType, Long>, NetworkStorageInfo>?> =
        pendingDeletionCoordinator.pending

    private val _uiState = MutableStateFlow(NetworkStorageSettingsUiState())
    val uiState: StateFlow<NetworkStorageSettingsUiState> = _uiState.asStateFlow()

    private val _browseEvents = MutableSharedFlow<BrowseStorageEvent>(extraBufferCapacity = 1)
    val browseEvents: SharedFlow<BrowseStorageEvent> = _browseEvents.asSharedFlow()

    init {
        loadStorageConfigs()
    }

    private fun loadStorageConfigs() {
        viewModelScope.launch {
            combine(
                networkStorageRepository.getSmbConfigs(),
                connectionStatus,
                testingKeys,
                errorMessages,
                pendingDeletionCoordinator.hiddenKeys
            ) { configs, connectedMap, testing, errors, hiddenKeys ->
                configs.mapIndexed { index, config ->
                    val key = storageKey(StorageType.SMB, index)
                    NetworkStorageInfo(
                        id = index.toLong(),
                        name = config.name,
                        url = config.toSmbUrl().trimEnd('/'),
                        isConnected = connectedMap[key] == true,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = StorageType.SMB
                    )
                }.filterNot { (StorageType.SMB to it.id) in hiddenKeys }
            }.collect { visibleShares ->
                _uiState.update { state -> state.copy(smbShares = visibleShares) }
            }
        }

        viewModelScope.launch {
            combine(
                networkStorageRepository.getWebDavConfigs(),
                connectionStatus,
                testingKeys,
                errorMessages,
                pendingDeletionCoordinator.hiddenKeys
            ) { configs, connectedMap, testing, errors, hiddenKeys ->
                configs.mapIndexed { index, config ->
                    val key = storageKey(StorageType.WEBDAV, index)
                    NetworkStorageInfo(
                        id = index.toLong(),
                        name = config.name,
                        url = config.serverUrl,
                        isConnected = connectedMap[key] == true,
                        isTesting = key in testing,
                        errorMessage = errors[key],
                        type = StorageType.WEBDAV
                    )
                }.filterNot { (StorageType.WEBDAV to it.id) in hiddenKeys }
            }.collect { visibleStorage ->
                _uiState.update { state -> state.copy(webdavStorage = visibleStorage) }
            }
        }
    }

    @Suppress("LongParameterList")
    fun addStorage(
        type: StorageType,
        name: String,
        server: String,
        share: String,
        domain: String,
        username: String,
        password: String,
        port: Int
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAddingStorage = true, addStorageError = null) }
            try {
                when (type) {
                    StorageType.SMB -> addAndTestSmb(
                        NetworkStorageConfig(
                            name = name.trim(),
                            serverAddress = server.trim(),
                            shareName = share.trim().trim('/'),
                            domain = domain.trim(),
                            username = username.trim(),
                            password = password,
                            port = if (port > 0) port else DEFAULT_SMB_PORT
                        )
                    )
                    StorageType.WEBDAV -> addAndTestWebDav(
                        name = name.trim(),
                        server = server.trim(),
                        username = username.trim(),
                        password = password,
                        port = port
                    )
                }
            } finally {
                _uiState.update { it.copy(isAddingStorage = false) }
            }
        }
    }

    private suspend fun addAndTestSmb(config: NetworkStorageConfig) {
        val existingCount = networkStorageRepository.getSmbConfigs().first().size
        networkStorageRepository.addSmbConfig(config)
        runSmbConnectionTest(index = existingCount, config = config)
    }

    private suspend fun addAndTestWebDav(
        name: String,
        server: String,
        username: String,
        password: String,
        port: Int
    ) {
        val serverUrl = normalizeWebDavUrl(server, port)
        val config = WebDavConfig(
            name = name,
            serverUrl = serverUrl,
            username = username,
            password = password
        )
        val existingCount = networkStorageRepository.getWebDavConfigs().first().size
        networkStorageRepository.addWebDavConfig(config)
        runWebDavConnectionTest(index = existingCount, config = config)
    }

    fun testConnection(storage: NetworkStorageInfo) {
        val index = storage.id.toInt()
        viewModelScope.launch {
            when (storage.type) {
                StorageType.SMB -> {
                    val config = networkStorageRepository.getSmbConfigs().first().getOrNull(index)
                        ?: return@launch
                    runSmbConnectionTest(index = index, config = config)
                }
                StorageType.WEBDAV -> {
                    val config = networkStorageRepository.getWebDavConfigs().first().getOrNull(index)
                        ?: return@launch
                    runWebDavConnectionTest(index = index, config = config)
                }
            }
        }
    }

    private suspend fun runSmbConnectionTest(index: Int, config: NetworkStorageConfig) {
        val key = storageKey(StorageType.SMB, index)
        testingKeys.update { it + key }
        errorMessages.update { it - key }
        try {
            val result = networkStorageRepository.testSmbConnection(config)
            val exists = result.getOrNull() == true
            if (result.isSuccess && exists) {
                connectionStatus.update { it + (key to true) }
                errorMessages.update { it - key }
            } else {
                connectionStatus.update { it + (key to false) }
                val message = if (result.isFailure) {
                    ConnectionErrorFormatter.format(result.exceptionOrNull(), config.serverAddress, config.port)
                } else {
                    "Share '${config.shareName}' was not found on ${config.serverAddress}"
                }
                errorMessages.update { it + (key to message) }
            }
        } finally {
            testingKeys.update { it - key }
        }
    }

    private suspend fun runWebDavConnectionTest(index: Int, config: WebDavConfig) {
        val key = storageKey(StorageType.WEBDAV, index)
        testingKeys.update { it + key }
        errorMessages.update { it - key }
        try {
            val result = networkStorageRepository.testWebDavConnection(config)
            val connected = result.getOrNull() == true
            if (result.isSuccess && connected) {
                connectionStatus.update { it + (key to true) }
                errorMessages.update { it - key }
            } else {
                connectionStatus.update { it + (key to false) }
                val parsedUri = runCatching { URI(config.serverUrl) }.getOrNull()
                val host = parsedUri?.host ?: config.serverUrl
                val port = parsedUri?.port?.takeIf { it > 0 }
                val message = ConnectionErrorFormatter.format(result.exceptionOrNull(), host, port)
                errorMessages.update { it + (key to message) }
            }
        } finally {
            testingKeys.update { it - key }
        }
    }

    fun browseStorage(storage: NetworkStorageInfo) {
        _browseEvents.tryEmit(BrowseStorageEvent(type = storage.type, index = storage.id.toInt()))
    }

    fun stageDeleteStorage(storage: NetworkStorageInfo) {
        viewModelScope.launch {
            pendingDeletionCoordinator.stage(
                key = storage.type to storage.id,
                item = storage,
                onCommit = { deleteStorageNow(storage) }
            )
        }
    }

    fun undoPendingStorageDeletion(token: Long) {
        pendingDeletionCoordinator.undo(token)
    }

    fun commitPendingStorageDeletion(token: Long) {
        viewModelScope.launch {
            pendingDeletionCoordinator.commit(token)
        }
    }

    fun flushPendingStorageDeletion() {
        pendingDeletionCoordinator.flushPending()
    }

    fun deleteStorage(storage: NetworkStorageInfo) {
        viewModelScope.launch {
            deleteStorageNow(storage)
        }
    }

    private suspend fun deleteStorageNow(storage: NetworkStorageInfo) {
        val index = storage.id.toInt()
        when (storage.type) {
            StorageType.SMB -> networkStorageRepository.deleteSmbConfig(index)
            StorageType.WEBDAV -> networkStorageRepository.deleteWebDavConfig(index)
        }
        reindexStateAfterDeletion(storage.type, index)
    }

    private fun reindexStateAfterDeletion(type: StorageType, deletedIndex: Int) {
        val prefix = "${type.name}:"
        connectionStatus.update { map -> shiftIndexedMap(map, prefix, deletedIndex) }
        errorMessages.update { map -> shiftIndexedMap(map, prefix, deletedIndex) }
    }

    private fun <T> shiftIndexedMap(map: Map<String, T>, prefix: String, deletedIndex: Int): Map<String, T> {
        val updated = LinkedHashMap<String, T>(map.size)
        map.forEach { (key, value) ->
            if (!key.startsWith(prefix)) {
                updated[key] = value
            } else {
                val currentIndex = key.removePrefix(prefix).toIntOrNull()
                if (currentIndex != null && currentIndex < deletedIndex) {
                    updated[key] = value
                } else if (currentIndex != null && currentIndex > deletedIndex) {
                    updated["$prefix${currentIndex - 1}"] = value
                }
            }
        }
        return updated
    }

    private fun normalizeWebDavUrl(server: String, port: Int): String {
        val trimmed = server.trim().trimEnd('/')
        val withScheme = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return withScheme
        val isStandardPort = (uri.scheme.equals("https", ignoreCase = true) && port == DEFAULT_HTTPS_PORT) ||
            (uri.scheme.equals("http", ignoreCase = true) && port == DEFAULT_HTTP_PORT)
        val shouldAppendPort = uri.port == -1 && port > 0 && !isStandardPort
        return if (shouldAppendPort && !uri.host.isNullOrBlank()) {
            val path = uri.rawPath.orEmpty()
            "${uri.scheme}://${uri.host}:$port$path"
        } else {
            withScheme
        }
    }

    private fun storageKey(type: StorageType, index: Int): String = "${type.name}:$index"

    override fun onCleared() {
        flushPendingStorageDeletion()
        super.onCleared()
    }
}

data class NetworkStorageSettingsUiState(
    val smbShares: List<NetworkStorageInfo> = emptyList(),
    val webdavStorage: List<NetworkStorageInfo> = emptyList(),
    val isAddingStorage: Boolean = false,
    val addStorageError: String? = null
)

data class NetworkStorageInfo(
    val id: Long,
    val name: String,
    val url: String,
    val isConnected: Boolean,
    val isTesting: Boolean = false,
    val errorMessage: String? = null,
    val type: StorageType
)
