package com.universalmedialibrary.services.integration.emby

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.RemoteItemMapping
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.data.local.entity.parseServerUrl
import com.universalmedialibrary.services.sync.SyncCursorSupport
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.sync.RemoteSyncWorker
import com.universalmedialibrary.services.sync.ServerCredentialManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Complete Emby Integration Service
 *
 * Features:
 * - Server authentication and connection
 * - Library synchronization
 * - Media item fetching
 * - Metadata synchronization
 * - Progress tracking
 *
 * Note: Emby API is very similar to Jellyfin (both use X-Emby-Token header)
 */
@Singleton
class EmbySyncService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AppDatabase,
    private val embyIntegration: EmbyIntegrationService,
    private val downloadScheduler: com.universalmedialibrary.services.cache.MediaDownloadScheduler? = null,
    private val remoteSyncMutationDao: com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao? = null,
    private val credentialManager: ServerCredentialManager? = null
) {
    companion object {
        private const val TAG = "EmbySyncService"
        private const val DEFAULT_PORT = 8096
    }

    private val embyServerDao = database.embyServerDao()
    private val libraryDao = database.libraryDao()
    private val mediaItemDao = database.mediaItemDao()
    private val metadataDao = database.metadataDao()
    private val remoteItemMappingDao = database.remoteItemMappingDao()

    val syncAdapter: EmbySyncAdapter = EmbySyncAdapter(database, embyIntegration, remoteSyncMutationDao)

    /**
     * Reports playback progress to Emby using /Sessions/Playing/Progress
     */
    suspend fun reportPlaybackProgress(
        server: EmbyServer,
        itemId: String,
        positionTicks: Long,
        isPaused: Boolean = false
    ): Result<Unit> = syncAdapter.reportPlaybackProgress(server, itemId, positionTicks, isPaused)

    /**
     * Reports playback stopped to Emby using /Sessions/Playing/Stopped
     */
    suspend fun reportPlaybackStopped(
        server: EmbyServer,
        itemId: String,
        positionTicks: Long? = null
    ): Result<Unit> = syncAdapter.reportPlaybackStopped(server, itemId, positionTicks)

    /**
     * Processes pending journal events sequentially per media item
     */
    suspend fun syncProgressJournal(server: EmbyServer): Result<Int> =
        syncAdapter.processPendingJournal(server)

    /**
     * Synchronizes all active Emby servers with per-server error isolation.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun syncAllServers(): Result<Unit> {
        return try {
            val activeServers = embyServerDao.getAll().first().filter { it.isActive }
            if (activeServers.isEmpty()) {
                return Result.success(Unit)
            }

            var failureCount = 0
            val errorMessages = mutableListOf<String>()

            for (server in activeServers) {
                val result = syncServer(server)
                if (result.isFailure) {
                    failureCount++
                    val rawMsg = result.exceptionOrNull()?.message ?: "Server unreachable"
                    val sanitizedMsg = RemoteSyncWorker.sanitizeForLogs(rawMsg)
                    val warningMessage = "Warning: Emby server '${server.name}' unreachable: $sanitizedMsg"
                    Log.w(TAG, warningMessage)
                    JobStatusBus.publish(
                        JobStatusEvent(
                            contractType = JobContractType.REMOTE_SERVER_SYNC,
                            state = JobExecutionState.PROGRESS,
                            jobId = "emby-server-${server.id}",
                            message = warningMessage
                        )
                    )
                    errorMessages.add("${server.name}: $sanitizedMsg")
                }
            }

            if (failureCount == activeServers.size) {
                val summary = "Emby sync failed for all servers: ${errorMessages.joinToString("; ")}"
                _syncState.value = _syncState.value.copy(isSyncing = false, error = summary)
                Result.failure(Exception(summary))
            } else {
                _syncState.value = _syncState.value.copy(
                    isSyncing = false,
                    lastSyncTime = System.currentTimeMillis(),
                    error = if (errorMessages.isNotEmpty()) errorMessages.joinToString("; ") else null
                )
                Result.success(Unit)
            }
        } catch (e: Exception) {
            val sanitizedError = RemoteSyncWorker.sanitizeForLogs(e.message)
            Log.e(TAG, "Error during Emby sync: $sanitizedError", e)
            _syncState.value = _syncState.value.copy(isSyncing = false, error = "Sync failed: $sanitizedError")
            Result.failure(Exception(sanitizedError, e))
        }
    }

    /**
     * Synchronizes libraries, items, and progress journal for a single Emby server.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun syncServer(server: EmbyServer): Result<Unit> {
        return try {
            val libraries = syncLibraries(server).getOrThrow()
            for (library in libraries) {
                val remoteLibraryId = library.path.substringAfterLast('/')
                syncMediaItems(
                    server = server,
                    embyLibraryId = remoteLibraryId,
                    localLibraryId = library.libraryId
                ).getOrThrow()
            }
            syncProgressJournal(server).getOrThrow()
            embyServerDao.update(server.copy(lastSynced = System.currentTimeMillis()))
            Result.success(Unit)
        } catch (e: Exception) {
            val sanitizedError = RemoteSyncWorker.sanitizeForLogs(e.message)
            Log.e(TAG, "Failed to sync Emby server '${server.name}': $sanitizedError", e)
            Result.failure(Exception(sanitizedError, e))
        }
    }

    private val _syncState = MutableStateFlow(EmbySyncState())
    val syncState: StateFlow<EmbySyncState> = _syncState.asStateFlow()

    /**
     * Authenticate with Emby server
     */
    suspend fun authenticateServer(
        serverUrl: String,
        username: String,
        password: String
    ): Result<EmbyServer> {
        return try {
            _syncState.value = _syncState.value.copy(isConnecting = true, error = null)

            val api = embyIntegration.createApi(serverUrl)

            // Authenticate and get token
            val authResponse = api.authenticate(
                mapOf(
                    "Username" to username,
                    "Password" to password
                )
            )

            if (authResponse.isSuccessful && authResponse.body() != null) {
                val authData = authResponse.body() ?: run {
                    val error = "Empty authentication response"
                    _syncState.value = _syncState.value.copy(isConnecting = false, error = error)
                    return Result.failure(Exception(error))
                }

                val accessToken = authData["AccessToken"] as? String
                val userId = authData["User"]?.let { (it as? Map<*, *>)?.get("Id") as? String }

                if (accessToken != null && userId != null) {
                    // Get server info
                    val userResponse = api.getCurrentUser(accessToken)
                    val serverName = userResponse.body()?.get("ServerName") as? String ?: "Emby Server"

                    val parsedUrl = parseServerUrl(
                        rawUrl = serverUrl,
                        defaultScheme = "http",
                        defaultPort = DEFAULT_PORT
                    ).getOrThrow()

                    val server = EmbyServer(
                        name = serverName,
                        host = parsedUrl.host,
                        port = parsedUrl.port,
                        scheme = parsedUrl.scheme,
                        basePath = parsedUrl.basePath,
                        apiKey = accessToken, // Map accessToken to apiKey
                        userId = userId,
                        isActive = true
                    )

                    // Save to database
                    val serverId = embyServerDao.insert(server)
                    val savedServer = server.copy(id = serverId)
                    credentialManager?.saveCredentials(
                        serverType = "EMBY",
                        serverId = serverId,
                        host = parsedUrl.host,
                        port = parsedUrl.port,
                        username = username,
                        password = password,
                        token = accessToken,
                        scheme = parsedUrl.scheme,
                        basePath = parsedUrl.basePath
                    )

                    _syncState.value = _syncState.value.copy(
                        isConnecting = false,
                        isConnected = true,
                        currentServer = savedServer
                    )

                    Result.success(savedServer)
                } else {
                    val error = "Invalid authentication response"
                    _syncState.value = _syncState.value.copy(isConnecting = false, error = error)
                    Result.failure(Exception(error))
                }
            } else {
                val error = "Authentication failed: ${authResponse.message()}"
                _syncState.value = _syncState.value.copy(isConnecting = false, error = error)
                Result.failure(Exception(error))
            }
        } catch (e: Exception) {
            val error = "Connection error: ${e.message}"
            _syncState.value = _syncState.value.copy(isConnecting = false, error = error)
            Result.failure(e)
        }
    }

    /**
     * Sync libraries from Emby server
     */
    suspend fun syncLibraries(server: EmbyServer): Result<List<Library>> {
        return try {
            _syncState.value = _syncState.value.copy(isSyncing = true, error = null)

            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.getLibraries(server.apiKey ?: "")

            if (response.isSuccessful && response.body() != null) {
                val responseBody = response.body() ?: run {
                    val error = "Empty response from server"
                    _syncState.value = _syncState.value.copy(isSyncing = false, error = error)
                    return Result.failure(Exception(error))
                }

                val items = responseBody["Items"] as? List<Map<String, Any>> ?: emptyList()
                val libraries = mutableListOf<Library>()

                items.forEach { item ->
                    val libraryId = item["Id"] as? String ?: return@forEach
                    val name = item["Name"] as? String ?: "Unknown Library"
                    val collectionType = item["CollectionType"] as? String

                    // Map Emby types to CleverFerret types
                    val type = when (collectionType) {
                        "movies" -> "MOVIE"
                        "tvshows" -> "TV_SHOW"
                        "music" -> "MUSIC"
                        "books" -> "BOOK"
                        else -> "DOCUMENT"
                    }

                    val libraryPath = "emby://${server.id}/$libraryId"
                    val library = Library(
                        name = "$name (Emby)",
                        type = type,
                        path = libraryPath,
                        source = "EMBY"
                    )

                    val existingLibrary = libraryDao.getLibraryByPath(libraryPath)?.takeIf { it.libraryId > 0L }
                    val localLibraryId = existingLibrary?.libraryId ?: libraryDao.insertLibrary(library)
                    libraries.add(library.copy(libraryId = localLibraryId))
                }

                _syncState.value = _syncState.value.copy(
                    isSyncing = false,
                    syncedLibraries = libraries.size,
                    lastSyncTime = System.currentTimeMillis()
                )

                Result.success(libraries)
            } else {
                val error = "Failed to fetch libraries: ${response.message()}"
                _syncState.value = _syncState.value.copy(isSyncing = false, error = error)
                Result.failure(Exception(error))
            }
        } catch (e: Exception) {
            val error = "Sync error: ${e.message}"
            _syncState.value = _syncState.value.copy(isSyncing = false, error = error)
            Result.failure(e)
        }
    }

    /**
     * Sync media items from a specific library
     */
    suspend fun syncMediaItems(
        server: EmbyServer,
        embyLibraryId: String,
        localLibraryId: Long,
        chunkSize: Int = 250,
        onProgress: (syncedCount: Int, totalCount: Int) -> Unit = { _, _ -> }
    ): Result<Int> {
        return try {
            _syncState.value = _syncState.value.copy(isSyncing = true)

            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.getLibraryItems(
                userId = server.userId ?: "",
                token = server.apiKey ?: "",
                parentId = embyLibraryId.takeIf { it.isNotBlank() }
            )

            if (response.isSuccessful && response.body() != null) {
                val responseBody = response.body() ?: run {
                    val error = "Empty response from server"
                    _syncState.value = _syncState.value.copy(isSyncing = false, error = error)
                    return Result.failure(Exception(error))
                }

                val items = responseBody["Items"] as? List<Map<String, Any>> ?: emptyList()
                var syncedCount = 0
                var cacheCapacityExhausted = false

                for (chunk in items.chunked(chunkSize.coerceAtLeast(1))) {
                    val candidatePaths = chunk.mapNotNull { item ->
                        val itemId = item["Id"] as? String ?: return@mapNotNull null
                        item["Path"] as? String
                            ?: (item["MediaSources"] as? List<Map<String, Any>>)
                                ?.firstOrNull()
                                ?.get("Path") as? String
                            ?: "emby://${server.id}/$itemId"
                    }
                    val existingPathsSet = mediaItemDao.getExistingFilePaths(candidatePaths).toSet()

                    database.withTransaction {
                        for (item in chunk) {
                            val itemId = item["Id"] as? String ?: continue
                            val path = item["Path"] as? String
                                ?: (item["MediaSources"] as? List<Map<String, Any>>)
                                    ?.firstOrNull()
                                    ?.get("Path") as? String
                                ?: "emby://${server.id}/$itemId"

                            if (existingPathsSet.contains(path)) {
                                mediaItemDao.getItemByPath(path)?.let { existingItem ->
                                    remoteItemMappingDao.upsert(
                                        RemoteItemMapping(
                                            localMediaItemId = existingItem.itemId,
                                            serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                                            serverId = server.id,
                                            remoteItemId = itemId,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                                continue
                            }

                            val name = item["Name"] as? String ?: "Unknown"
                            val type = item["Type"] as? String
                            val size = (item["Size"] as? Number)?.toLong()
                                ?: (
                                    (item["MediaSources"] as? List<Map<String, Any>>)
                                        ?.firstOrNull()
                                        ?.get("Size") as? Number
                                    )?.toLong()
                                ?: 0L
                            val fileExtension = path.substringAfterLast('.', "").lowercase()
                            val fileName = path.substringAfterLast('/')?.ifBlank { name } ?: name

                            val mediaItem = MediaItem(
                                libraryId = localLibraryId,
                                filePath = path,
                                fileName = fileName,
                                fileExtension = fileExtension,
                                fileSize = size,
                                mediaType = getMediaTypeFromEmbyType(type),
                                isAvailable = item["Path"] != null,
                                hasMetadata = true
                            )

                            val localItemId = mediaItemDao.insertMediaItem(mediaItem)
                            remoteItemMappingDao.upsert(
                                RemoteItemMapping(
                                    localMediaItemId = localItemId,
                                    serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                                    serverId = server.id,
                                    remoteItemId = itemId,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )

                            // Create metadata
                            val thumbnailUrl = getEmbyImageUrl(serverUrl, itemId)
                            val metadata = MetadataCommon(
                                itemId = localItemId,
                                title = name,
                                summary = item["Overview"] as? String,
                                coverImagePath = thumbnailUrl
                            )

                            metadataDao.insertMetadataCommon(metadata)
                            val streamDownloadUrl = "$serverUrl/Items/$itemId/Download"
                            if (!cacheCapacityExhausted && downloadScheduler != null) {
                                val scheduled = downloadScheduler.scheduleDownload(
                                    com.universalmedialibrary.services.cache.MediaDownloadRequest(
                                        itemId = localItemId,
                                        remoteUri = path,
                                        downloadUrl = streamDownloadUrl,
                                        fileName = fileName,
                                        fileExtension = fileExtension,
                                        estimatedBytes = size
                                    )
                                )
                                if (!scheduled) {
                                    cacheCapacityExhausted = true
                                    Log.w(
                                        TAG,
                                        "Cache capacity exhausted during Emby sync; deferring remaining downloads"
                                    )
                                }
                            }
                            syncedCount++
                        }
                    }
                    onProgress(syncedCount, items.size)
                }

                _syncState.value = _syncState.value.copy(
                    isSyncing = false,
                    syncedItems = syncedCount,
                    lastSyncTime = System.currentTimeMillis()
                )

                Result.success(syncedCount)
            } else {
                val error = "Failed to fetch items: ${response.message()}"
                _syncState.value = _syncState.value.copy(isSyncing = false, error = error)
                Result.failure(Exception(error))
            }
        } catch (e: Exception) {
            _syncState.value = _syncState.value.copy(isSyncing = false, error = e.message)
            Result.failure(e)
        }
    }

    private fun getMimeTypeFromEmbyType(type: String?): String {
        return when (type) {
            "Movie" -> "video/mp4"
            "Episode" -> "video/mp4"
            "Audio" -> "audio/mp3"
            "Book" -> "application/epub+zip"
            else -> "application/octet-stream"
        }
    }

    private fun getMediaTypeFromEmbyType(type: String?): String {
        return when (type) {
            "Movie" -> "MOVIE"
            "Episode" -> "TV_SHOW"
            "Audio" -> "MUSIC"
            "Book" -> "BOOK"
            else -> "DOCUMENT"
        }
    }

    private fun getEmbyImageUrl(serverUrl: String, itemId: String): String {
        return "$serverUrl/Items/$itemId/Images/Primary"
    }

    fun disconnectServer() {
        _syncState.value = EmbySyncState()
    }

    /**
     * Update playback progress on Emby server with validation and fallback queueing
     */
    suspend fun updateProgress(
        server: EmbyServer,
        itemId: String,
        positionTicks: Long
    ): Result<Unit> {
        return try {
            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.updateProgress(
                userId = server.userId ?: "",
                itemId = itemId,
                token = server.apiKey ?: "",
                positionTicks = positionTicks
            )

            if (response.isSuccessful) {
                Result.success(Unit)
            } else {
                enqueueMutation(
                    serverType = "EMBY",
                    serverId = server.id,
                    targetItemId = itemId,
                    mutationType = "PROGRESS",
                    payloadJson = "{\"positionTicks\":$positionTicks}"
                )
                Result.failure(Exception("Emby progress update failed with HTTP ${response.code()}"))
            }
        } catch (e: Exception) {
            enqueueMutation(
                serverType = "EMBY",
                serverId = server.id,
                targetItemId = itemId,
                mutationType = "PROGRESS",
                payloadJson = "{\"positionTicks\":$positionTicks}"
            )
            Result.failure(e)
        }
    }

    /**
     * Update rating on Emby server with validation and fallback queueing
     */
    suspend fun updateRating(
        server: EmbyServer,
        itemId: String,
        rating: Double
    ): Result<Unit> {
        return try {
            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.updateRating(
                userId = server.userId ?: "",
                itemId = itemId,
                token = server.apiKey ?: "",
                rating = rating
            )

            if (response.isSuccessful) {
                Result.success(Unit)
            } else {
                enqueueMutation(
                    serverType = "EMBY",
                    serverId = server.id,
                    targetItemId = itemId,
                    mutationType = "RATING",
                    payloadJson = "{\"rating\":$rating}"
                )
                Result.failure(Exception("Emby rating update failed with HTTP ${response.code()}"))
            }
        } catch (e: Exception) {
            enqueueMutation(
                serverType = "EMBY",
                serverId = server.id,
                targetItemId = itemId,
                mutationType = "RATING",
                payloadJson = "{\"rating\":$rating}"
            )
            Result.failure(e)
        }
    }

    private suspend fun enqueueMutation(
        serverType: String,
        serverId: Long,
        targetItemId: String,
        mutationType: String,
        payloadJson: String
    ) {
        try {
            remoteSyncMutationDao?.insert(
                RemoteSyncMutation(
                    serverType = serverType,
                    serverId = serverId,
                    targetItemId = targetItemId,
                    mutationType = mutationType,
                    payloadJson = payloadJson,
                    status = "PENDING",
                    createdAt = System.currentTimeMillis()
                )
            )
            WorkScheduler.scheduleRemoteSyncWorker(context)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enqueue remote sync mutation", e)
        }
    }
}

data class EmbySyncState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val isSyncing: Boolean = false,
    val currentServer: EmbyServer? = null,
    val syncedLibraries: Int = 0,
    val syncedItems: Int = 0,
    val lastSyncTime: Long? = null,
    val error: String? = null
)
