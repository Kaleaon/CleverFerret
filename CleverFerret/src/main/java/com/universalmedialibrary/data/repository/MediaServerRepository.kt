package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.dao.YaaccServerDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.services.integration.api.ApiManager
import com.universalmedialibrary.services.integration.api.EmbyAuthRequest
import com.universalmedialibrary.services.integration.jellyfin.JellyfinAuthResult
import com.universalmedialibrary.services.integration.jellyfin.JellyfinClient
import com.universalmedialibrary.services.sync.SyncCursorSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.net.Socket
import javax.inject.Inject
import javax.inject.Singleton

data class EmbyAuthResult(
    val accessToken: String,
    val userId: String,
    val serverId: String
)

/**
 * Repository for managing media server configurations and operations
 * Provides unified access to Jellyfin, Plex, Emby, and YAACC (DLNA/UPnP) servers
 */
@Singleton
@Suppress("LongParameterList")
class MediaServerRepository @Inject constructor(
    private val jellyfinServerDao: JellyfinServerDao,
    private val plexServerDao: PlexServerDao,
    private val embyServerDao: EmbyServerDao,
    private val yaaccServerDao: YaaccServerDao,
    private val jellyfinClient: JellyfinClient,
    private val apiManager: ApiManager,
    private val credentialVault: EncryptedCredentialVault,
    private val remoteSyncCursorDao: RemoteSyncCursorDao? = null,
    private val remoteItemMappingDao: RemoteItemMappingDao? = null
) {

    // Jellyfin Operations

    fun getAllJellyfinServers(): Flow<List<JellyfinServer>> {
        return jellyfinServerDao.getAll()
    }

    suspend fun getJellyfinServerById(id: Long): JellyfinServer? {
        return jellyfinServerDao.getById(id)
    }

    suspend fun insertJellyfinServer(server: JellyfinServer): Long {
        val rawApiKey = server.apiKey
        val entityToStore = if (credentialVault != null) server.copy(apiKey = null) else server
        val id = jellyfinServerDao.insert(entityToStore)
        if (credentialVault != null && !rawApiKey.isNullOrBlank()) {
            credentialVault.saveJellyfinApiKey(id, rawApiKey)
        }
        return id
    }

    suspend fun updateJellyfinServer(server: JellyfinServer) {
        val rawApiKey = server.apiKey
        if (credentialVault != null && !rawApiKey.isNullOrBlank()) {
            credentialVault.saveJellyfinApiKey(server.id, rawApiKey)
        }
        val entityToStore = if (credentialVault != null) server.copy(apiKey = null) else server
        jellyfinServerDao.update(entityToStore)
        if (!server.isActive) {
            remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_JELLYFIN, server.id)
        }
    }

    suspend fun deleteJellyfinServer(server: JellyfinServer) {
        credentialVault?.clearJellyfinApiKey(server.id)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_JELLYFIN, server.id)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_JELLYFIN, server.id)
        jellyfinServerDao.delete(server)
    }

    suspend fun deleteJellyfinServerById(id: Long) {
        credentialVault?.clearJellyfinApiKey(id)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_JELLYFIN, id)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_JELLYFIN, id)
        jellyfinServerDao.deleteById(id)
    }

    suspend fun authenticateJellyfin(
        serverUrl: String,
        username: String,
        password: String
    ): Result<JellyfinAuthResult> {
        return jellyfinClient.authenticateByName(serverUrl, username, password)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun testJellyfinConnection(server: JellyfinServer): Result<String> {
        return try {
            val token = resolveJellyfinToken(server)
            if (!token.isNullOrBlank()) {
                withTimeout(CONNECTION_TIMEOUT_MS) {
                    jellyfinClient.authenticate(server.url, token)
                }
            } else {
                Result.failure(IllegalStateException("Missing Jellyfin credentials. Remove and re-add the server to sign in."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Plex Operations

    fun getAllPlexServers(): Flow<List<PlexServer>> {
        return plexServerDao.getAllServers()
    }

    suspend fun getPlexServerById(id: Long): PlexServer? {
        return plexServerDao.getServerById(id)
    }

    suspend fun insertPlexServer(server: PlexServer): Long {
        val rawToken = server.token
        val entityToStore = if (credentialVault != null) server.copy(token = "") else server
        val id = plexServerDao.insertServer(entityToStore)
        if (credentialVault != null && rawToken.isNotBlank()) {
            credentialVault.savePlexToken(id, rawToken)
        }
        return id
    }

    suspend fun updatePlexServer(server: PlexServer) {
        val rawToken = server.token
        if (credentialVault != null && rawToken.isNotBlank()) {
            credentialVault.savePlexToken(server.serverId, rawToken)
        }
        val entityToStore = if (credentialVault != null) server.copy(token = "") else server
        plexServerDao.updateServer(entityToStore)
        if (!server.isActive) {
            remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_PLEX, server.serverId)
        }
    }

    suspend fun deletePlexServer(server: PlexServer) {
        credentialVault?.clearPlexToken(server.serverId)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_PLEX, server.serverId)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_PLEX, server.serverId)
        plexServerDao.deleteServer(server)
    }

    suspend fun deletePlexServerById(id: Long) {
        credentialVault?.clearPlexToken(id)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_PLEX, id)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_PLEX, id)
        plexServerDao.deleteServerById(id)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun testPlexConnection(server: PlexServer): Result<Unit> {
        return try {
            val token = resolvePlexToken(server)
            if (token.isBlank()) {
                return Result.failure(IllegalStateException("Missing Plex credentials. Remove and re-add the server to sign in."))
            }
            withTimeout(CONNECTION_TIMEOUT_MS) {
                val api = apiManager.createPlexApi(server.url, token)
                api.getServerInfo()
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Emby Operations

    fun getAllEmbyServers(): Flow<List<EmbyServer>> {
        return embyServerDao.getAll()
    }

    suspend fun getEmbyServerById(id: Long): EmbyServer? {
        return embyServerDao.getById(id)
    }

    suspend fun insertEmbyServer(server: EmbyServer): Long {
        val rawApiKey = server.apiKey
        val entityToStore = if (credentialVault != null) server.copy(apiKey = null) else server
        val id = embyServerDao.insert(entityToStore)
        if (credentialVault != null && !rawApiKey.isNullOrBlank()) {
            credentialVault.saveEmbyApiKey(id, rawApiKey)
        }
        return id
    }

    suspend fun updateEmbyServer(server: EmbyServer) {
        val rawApiKey = server.apiKey
        if (credentialVault != null && !rawApiKey.isNullOrBlank()) {
            credentialVault.saveEmbyApiKey(server.id, rawApiKey)
        }
        val entityToStore = if (credentialVault != null) server.copy(apiKey = null) else server
        embyServerDao.update(entityToStore)
        if (!server.isActive) {
            remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_EMBY, server.id)
        }
    }

    suspend fun deleteEmbyServer(server: EmbyServer) {
        credentialVault?.clearEmbyApiKey(server.id)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_EMBY, server.id)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_EMBY, server.id)
        embyServerDao.delete(server)
    }

    suspend fun deleteEmbyServerById(id: Long) {
        credentialVault?.clearEmbyApiKey(id)
        remoteSyncCursorDao?.deleteCursor(SyncCursorSupport.SERVER_TYPE_EMBY, id)
        remoteItemMappingDao?.deleteMappingsForServer(SyncCursorSupport.SERVER_TYPE_EMBY, id)
        embyServerDao.deleteById(id)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun authenticateEmby(
        serverUrl: String,
        username: String,
        password: String
    ): Result<EmbyAuthResult> {
        return try {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                val api = apiManager.createEmbyApi(serverUrl, "")
                val response = api.authenticate(
                    EmbyAuthRequest(
                        username = username,
                        password = password
                    )
                )
                if (response.accessToken.isBlank() || response.user.id.isBlank()) {
                    return@withTimeout Result.failure(
                        IllegalStateException("Emby server did not return a valid session token")
                    )
                }
                Result.success(
                    EmbyAuthResult(
                        accessToken = response.accessToken,
                        userId = response.user.id,
                        serverId = response.serverId
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun testEmbyConnection(server: EmbyServer): Result<Unit> {
        return try {
            val token = resolveEmbyToken(server)
            if (token.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Missing Emby credentials. Remove and re-add the server to sign in."))
            }
            withTimeout(CONNECTION_TIMEOUT_MS) {
                val api = apiManager.createEmbyApi(server.url, token)
                api.getServerInfo()
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveJellyfinToken(server: JellyfinServer): String? {
        return credentialVault?.getJellyfinApiKey(server.id)?.takeIf { it.isNotBlank() }
            ?: server.apiKey?.takeIf { it.isNotBlank() }
    }

    private fun resolveEmbyToken(server: EmbyServer): String? {
        return credentialVault?.getEmbyApiKey(server.id)?.takeIf { it.isNotBlank() }
            ?: server.apiKey?.takeIf { it.isNotBlank() }
    }

    private fun resolvePlexToken(server: PlexServer): String {
        return credentialVault?.getPlexToken(server.serverId)?.takeIf { it.isNotBlank() }
            ?: server.token
    }
    
    // YAACC (DLNA/UPnP) Operations
    
    fun getAllYaaccServers(): Flow<List<YaaccServer>> {
        return yaaccServerDao.getAll()
    }
    
    suspend fun getYaaccServerById(id: Long): YaaccServer? {
        return yaaccServerDao.getById(id)
    }
    
    suspend fun insertYaaccServer(server: YaaccServer): Long {
        return yaaccServerDao.insert(server)
    }
    
    suspend fun updateYaaccServer(server: YaaccServer) {
        yaaccServerDao.update(server)
    }
    
    suspend fun deleteYaaccServer(server: YaaccServer) {
        yaaccServerDao.delete(server)
    }
    
    suspend fun deleteYaaccServerById(id: Long) {
        yaaccServerDao.deleteById(id)
    }
    
    @Suppress("TooGenericExceptionCaught")
    suspend fun testYaaccConnection(server: YaaccServer): Result<Unit> = withContext(Dispatchers.IO) {
        if (server.host.isBlank() || server.port !in MIN_PORT..MAX_PORT) {
            return@withContext Result.failure(IllegalArgumentException("Invalid YAACC host or port"))
        }
        try {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(server.host, server.port), YAACC_CONNECT_TIMEOUT_MS)
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    // Unified Operations
    
    suspend fun getServerCount(): Int {
        return jellyfinServerDao.getServerCount() +
               plexServerDao.getServerCount() +
               embyServerDao.getServerCount() +
               yaaccServerDao.getServerCount()
    }

    companion object {
        private const val CONNECTION_TIMEOUT_MS = 10_000L
        private const val YAACC_CONNECT_TIMEOUT_MS = 5_000
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535
    }
}