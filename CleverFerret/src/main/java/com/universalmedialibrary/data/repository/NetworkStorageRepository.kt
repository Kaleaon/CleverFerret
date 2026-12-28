package com.universalmedialibrary.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.NetworkStorageService
import com.universalmedialibrary.services.network.StorageNetworkFile
import com.universalmedialibrary.services.network.WebDavClient
import com.universalmedialibrary.services.network.WebDavConfig
import com.universalmedialibrary.services.network.WebDavFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.networkStorageDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "network_storage_settings"
)

/**
 * Repository for managing network storage configurations.
 * Stores non-secret metadata and stable config IDs in DataStore while keeping
 * SMB and WebDAV passwords exclusively in [EncryptedCredentialVault].
 */
@Singleton
class NetworkStorageRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val networkStorageService: NetworkStorageService,
    private val webDavClient: WebDavClient,
    private val credentialVault: EncryptedCredentialVault
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        networkStorageService: NetworkStorageService,
        webDavClient: WebDavClient,
        credentialVault: EncryptedCredentialVault
    ) : this(
        dataStore = context.networkStorageDataStore,
        networkStorageService = networkStorageService,
        webDavClient = webDavClient,
        credentialVault = credentialVault
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    companion object {
        internal val SMB_CONFIGS_KEY = stringPreferencesKey("smb_configs")
        internal val WEBDAV_CONFIGS_KEY = stringPreferencesKey("webdav_configs")
    }

    /**
     * Migrates any legacy plaintext SMB or WebDAV passwords from DataStore into
     * [EncryptedCredentialVault] and scrubs the plaintext values from DataStore.
     */
    suspend fun migrateLegacyCredentialsIfNeeded() {
        dataStore.edit { preferences ->
            migrateSmbEntriesIfNeeded(preferences)
            migrateWebDavEntriesIfNeeded(preferences)
        }
    }

    private fun migrateSmbEntriesIfNeeded(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        val raw = preferences[SMB_CONFIGS_KEY] ?: return
        val decoded = decodeSmbEntries(raw)
        if (decoded.none { it.requiresMigration() }) return

        val scrubbed = decoded.map { entry ->
            val stableId = entry.id.ifBlank { UUID.randomUUID().toString() }
            if (!entry.legacyPassword.isNullOrEmpty()) {
                credentialVault.saveSmbPassword(stableId, entry.legacyPassword)
            }
            entry.copy(id = stableId, legacyPassword = null)
        }
        preferences[SMB_CONFIGS_KEY] = json.encodeToString(scrubbed)
    }

    private fun migrateWebDavEntriesIfNeeded(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        val raw = preferences[WEBDAV_CONFIGS_KEY] ?: return
        val decoded = decodeWebDavEntries(raw)
        if (decoded.none { it.requiresMigration() }) return

        val scrubbed = decoded.map { entry ->
            val stableId = entry.id.ifBlank { UUID.randomUUID().toString() }
            if (!entry.legacyPassword.isNullOrEmpty()) {
                credentialVault.saveWebDavConfigPassword(stableId, entry.legacyPassword)
            }
            entry.copy(id = stableId, legacyPassword = null)
        }
        preferences[WEBDAV_CONFIGS_KEY] = json.encodeToString(scrubbed)
    }

    private fun decodeSmbEntries(rawJson: String?): List<SerializableNetworkStorageConfig> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return json.decodeFromString(rawJson)
    }

    private fun decodeWebDavEntries(rawJson: String?): List<SerializableWebDavConfig> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return json.decodeFromString(rawJson)
    }

    // SMB/CIFS Operations

    fun getSmbConfigs(): Flow<List<NetworkStorageConfig>> {
        return dataStore.data.map { preferences ->
            val entries = decodeSmbEntries(preferences[SMB_CONFIGS_KEY])
            if (entries.any { it.requiresMigration() }) {
                migrateLegacyCredentialsIfNeeded()
            }
            entries.map { entry ->
                val password = entry.legacyPassword?.takeIf { it.isNotEmpty() }
                    ?: credentialVault.getSmbPassword(entry.id).orEmpty()
                entry.toNetworkStorageConfig(password)
            }
        }
    }

    suspend fun addSmbConfig(config: NetworkStorageConfig) {
        val configId = UUID.randomUUID().toString()
        if (config.password.isNotEmpty()) {
            credentialVault.saveSmbPassword(configId, config.password)
        }
        dataStore.edit { preferences ->
            migrateSmbEntriesIfNeeded(preferences)
            val currentConfigs = decodeSmbEntries(preferences[SMB_CONFIGS_KEY])
            val updatedConfigs = currentConfigs + SerializableNetworkStorageConfig.from(configId, config)
            preferences[SMB_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
        }
    }

    suspend fun updateSmbConfig(index: Int, config: NetworkStorageConfig) {
        dataStore.edit { preferences ->
            migrateSmbEntriesIfNeeded(preferences)
            val currentConfigs = decodeSmbEntries(preferences[SMB_CONFIGS_KEY])
            if (index in currentConfigs.indices) {
                val stableId = currentConfigs[index].id.ifBlank { UUID.randomUUID().toString() }
                if (config.password.isNotEmpty()) {
                    credentialVault.saveSmbPassword(stableId, config.password)
                } else {
                    credentialVault.clearSmbPassword(stableId)
                }
                val updatedConfigs = currentConfigs.toMutableList()
                updatedConfigs[index] = SerializableNetworkStorageConfig.from(stableId, config)
                preferences[SMB_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
            }
        }
    }

    suspend fun deleteSmbConfig(index: Int) {
        dataStore.edit { preferences ->
            migrateSmbEntriesIfNeeded(preferences)
            val currentConfigs = decodeSmbEntries(preferences[SMB_CONFIGS_KEY])
            if (index in currentConfigs.indices) {
                val removed = currentConfigs[index]
                credentialVault.clearSmbPassword(removed.id)
                val updatedConfigs = currentConfigs.toMutableList()
                updatedConfigs.removeAt(index)
                preferences[SMB_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun testSmbConnection(config: NetworkStorageConfig): Result<Boolean> {
        return try {
            networkStorageService.initialize(config.domain, config.username, config.password)
            networkStorageService.exists(config.toSmbUrl())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun listSmbFiles(
        config: NetworkStorageConfig,
        relativePath: String = ""
    ): Result<List<StorageNetworkFile>> {
        return try {
            networkStorageService.initialize(config.domain, config.username, config.password)
            val targetUrl = if (relativePath.startsWith("smb://", ignoreCase = true)) {
                relativePath
            } else {
                config.toSmbUrl(relativePath)
            }
            networkStorageService.listFiles(targetUrl)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // WebDAV Operations

    fun getWebDavConfigs(): Flow<List<WebDavConfig>> {
        return dataStore.data.map { preferences ->
            val entries = decodeWebDavEntries(preferences[WEBDAV_CONFIGS_KEY])
            if (entries.any { it.requiresMigration() }) {
                migrateLegacyCredentialsIfNeeded()
            }
            entries.map { entry ->
                val password = entry.legacyPassword?.takeIf { it.isNotEmpty() }
                    ?: credentialVault.getWebDavConfigPassword(entry.id).orEmpty()
                entry.toWebDavConfig(password)
            }
        }
    }

    suspend fun addWebDavConfig(config: WebDavConfig) {
        val configId = UUID.randomUUID().toString()
        if (config.password.isNotEmpty()) {
            credentialVault.saveWebDavConfigPassword(configId, config.password)
        }
        dataStore.edit { preferences ->
            migrateWebDavEntriesIfNeeded(preferences)
            val currentConfigs = decodeWebDavEntries(preferences[WEBDAV_CONFIGS_KEY])
            val updatedConfigs = currentConfigs + SerializableWebDavConfig.from(configId, config)
            preferences[WEBDAV_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
        }
    }

    suspend fun updateWebDavConfig(index: Int, config: WebDavConfig) {
        dataStore.edit { preferences ->
            migrateWebDavEntriesIfNeeded(preferences)
            val currentConfigs = decodeWebDavEntries(preferences[WEBDAV_CONFIGS_KEY])
            if (index in currentConfigs.indices) {
                val stableId = currentConfigs[index].id.ifBlank { UUID.randomUUID().toString() }
                if (config.password.isNotEmpty()) {
                    credentialVault.saveWebDavConfigPassword(stableId, config.password)
                } else {
                    credentialVault.clearWebDavConfigPassword(stableId)
                }
                val updatedConfigs = currentConfigs.toMutableList()
                updatedConfigs[index] = SerializableWebDavConfig.from(stableId, config)
                preferences[WEBDAV_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
            }
        }
    }

    suspend fun deleteWebDavConfig(index: Int) {
        dataStore.edit { preferences ->
            migrateWebDavEntriesIfNeeded(preferences)
            val currentConfigs = decodeWebDavEntries(preferences[WEBDAV_CONFIGS_KEY])
            if (index in currentConfigs.indices) {
                val removed = currentConfigs[index]
                credentialVault.clearWebDavConfigPassword(removed.id)
                val updatedConfigs = currentConfigs.toMutableList()
                updatedConfigs.removeAt(index)
                preferences[WEBDAV_CONFIGS_KEY] = json.encodeToString(updatedConfigs)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun testWebDavConnection(config: WebDavConfig): Result<Boolean> {
        return try {
            webDavClient.initialize(config.serverUrl, config.username, config.password)
            webDavClient.listFiles(config.basePath).map { true }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun listWebDavFiles(
        config: WebDavConfig,
        path: String = config.basePath
    ): Result<List<WebDavFile>> {
        return try {
            webDavClient.initialize(config.serverUrl, config.username, config.password)
            webDavClient.listFiles(path)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

// Serializable versions for DataStore (non-secret metadata + stable config ID only)
@Serializable
private data class SerializableNetworkStorageConfig(
    val id: String = "",
    val name: String,
    val serverAddress: String,
    val shareName: String,
    val domain: String = "",
    val username: String = "",
    @SerialName("password")
    val legacyPassword: String? = null,
    val port: Int = 445
) {
    fun requiresMigration(): Boolean = id.isBlank() || legacyPassword != null

    fun toNetworkStorageConfig(resolvedPassword: String) = NetworkStorageConfig(
        name = name,
        serverAddress = serverAddress,
        shareName = shareName,
        domain = domain,
        username = username,
        password = resolvedPassword,
        port = port
    )

    companion object {
        fun from(id: String, config: NetworkStorageConfig) = SerializableNetworkStorageConfig(
            id = id,
            name = config.name,
            serverAddress = config.serverAddress,
            shareName = config.shareName,
            domain = config.domain,
            username = config.username,
            legacyPassword = null,
            port = config.port
        )
    }
}

@Serializable
private data class SerializableWebDavConfig(
    val id: String = "",
    val name: String,
    val serverUrl: String,
    val username: String = "",
    @SerialName("password")
    val legacyPassword: String? = null,
    val basePath: String = "/"
) {
    fun requiresMigration(): Boolean = id.isBlank() || legacyPassword != null

    fun toWebDavConfig(resolvedPassword: String) = WebDavConfig(
        name = name,
        serverUrl = serverUrl,
        username = username,
        password = resolvedPassword,
        basePath = basePath
    )

    companion object {
        fun from(id: String, config: WebDavConfig) = SerializableWebDavConfig(
            id = id,
            name = config.name,
            serverUrl = config.serverUrl,
            username = config.username,
            legacyPassword = null,
            basePath = config.basePath
        )
    }
}