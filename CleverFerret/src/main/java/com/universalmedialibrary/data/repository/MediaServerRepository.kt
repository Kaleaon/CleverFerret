package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.YaaccServerDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.services.integration.api.ApiManager
import com.universalmedialibrary.services.integration.api.EmbyAuthRequest
import com.universalmedialibrary.services.integration.jellyfin.JellyfinAuthResult
import com.universalmedialibrary.services.integration.jellyfin.JellyfinClient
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
class MediaServerRepository @Inject constructor(
    private val jellyfinServerDao: JellyfinServerDao,
    private val plexServerDao: PlexServerDao,
    private val embyServerDao: EmbyServerDao,
    private val yaaccServerDao: YaaccServerDao,
    private val jellyfinClient: JellyfinClient,
    private val apiManager: ApiManager
) {
    
    // Jellyfin Operations
    
    fun getAllJellyfinServers(): Flow<List<JellyfinServer>> {
        return jellyfinServerDao.getAll()
    }
    
    suspend fun getJellyfinServerById(id: Long): JellyfinServer? {
        return jellyfinServerDao.getById(id)
    }
    
    suspend fun insertJellyfinServer(server: JellyfinServer): Long {
        return jellyfinServerDao.insert(server)
    }
    
    suspend fun updateJellyfinServer(server: JellyfinServer) {
        jellyfinServerDao.update(server)
    }
    
    suspend fun deleteJellyfinServer(server: JellyfinServer) {
        jellyfinServerDao.delete(server)
    }
    
    suspend fun deleteJellyfinServerById(id: Long) {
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
            val token = server.apiKey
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
        return plexServerDao.insertServer(server)
    }
    
    suspend fun updatePlexServer(server: PlexServer) {
        plexServerDao.updateServer(server)
    }
    
    suspend fun deletePlexServer(server: PlexServer) {
        plexServerDao.deleteServer(server)
    }
    
    suspend fun deletePlexServerById(id: Long) {
        plexServerDao.deleteServerById(id)
    }
    
    @Suppress("TooGenericExceptionCaught")
    suspend fun testPlexConnection(server: PlexServer): Result<Unit> {
        return try {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                val api = apiManager.createPlexApi(server.url, server.token)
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
        return embyServerDao.insert(server)
    }
    
    suspend fun updateEmbyServer(server: EmbyServer) {
        embyServerDao.update(server)
    }
    
    suspend fun deleteEmbyServer(server: EmbyServer) {
        embyServerDao.delete(server)
    }
    
    suspend fun deleteEmbyServerById(id: Long) {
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
            val token = server.apiKey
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