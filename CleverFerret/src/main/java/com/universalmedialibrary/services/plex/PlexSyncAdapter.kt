package com.universalmedialibrary.services.plex

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.PlexMediaItemDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.PlexSyncDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.PlexCollection
import com.universalmedialibrary.data.local.entity.PlexCollectionItem
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor
import com.universalmedialibrary.services.plex.PlexLibrary
import com.universalmedialibrary.services.plex.PlexMetadata
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import com.universalmedialibrary.services.sync.SyncCursorSupport
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Service for syncing progress, ratings, collections and tags with Plex Media Server
 * Also handles mapping Plex items to the unified MediaItem model
 */
@Singleton
open class PlexSyncAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AppDatabase,
    private val plexServerDao: PlexServerDao,
    private val plexMediaItemDao: PlexMediaItemDao,
    private val plexSyncDao: PlexSyncDao,
    private val mediaItemDao: MediaItemDao,
    private val libraryDao: LibraryDao,
    private val authService: PlexAuthService,
    private val ingestionPipeline: IngestionPipeline,
    private val plexVirtualUriResolver: PlexVirtualUriResolver? = null,
    private val downloadScheduler: com.universalmedialibrary.services.cache.MediaDownloadScheduler? = null,
    private val remoteSyncMutationDao: com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao? = null,
    private val credentialManager: com.universalmedialibrary.services.sync.ServerCredentialManager? = null,
    private val progressSyncJournalDao: com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao = database.progressSyncJournalDao(),
    private val remoteSyncCursorDao: RemoteSyncCursorDao = database.remoteSyncCursorDao(),
    private val remoteItemMappingDao: RemoteItemMappingDao = database.remoteItemMappingDao()
) {

    companion object {
        private const val TAG = "PlexSyncAdapter"
        private const val HTTP_OK = 200
        private const val COMPLETION_THRESHOLD = 0.95f
    }

    private val _syncStatus = MutableStateFlow<PlexSyncStatus>(PlexSyncStatus.Idle)
    val syncStatus: Flow<PlexSyncStatus> = _syncStatus.asStateFlow()

    private val retrofitInstances = mutableMapOf<String, PlexApi>()

    private val metadataIngestor: PlexMetadataIngestor by lazy {
        PlexMetadataIngestor(
            database = database,
            plexMediaItemDao = plexMediaItemDao,
            plexSyncDao = plexSyncDao,
            mediaItemDao = mediaItemDao,
            plexVirtualUriResolver = plexVirtualUriResolver,
            downloadScheduler = downloadScheduler,
            progressSyncJournalDao = progressSyncJournalDao,
            remoteSyncCursorDao = remoteSyncCursorDao,
            remoteItemMappingDao = remoteItemMappingDao
        )
    }

    /**
     * Add a new Plex server
     */
    suspend fun addServer(
        name: String,
        host: String,
        port: Int = 32400,
        token: String
    ): Result<PlexServer> {
        return try {
            val api = getPlexApi(host, port)
            val serverInfo = api.getServerInfo(token)

            if (serverInfo.isSuccessful && serverInfo.body() != null) {
                val info = serverInfo.body()!!
                val server = PlexServer(
                    name = name,
                    host = host,
                    port = port,
                    token = token,
                    machineIdentifier = info.machineIdentifier,
                    version = info.version,
                    lastConnected = System.currentTimeMillis()
                )

                val serverId = plexServerDao.insertServer(server)
                credentialManager?.saveCredentials("PLEX", serverId, host, port, token = token)
                Result.success(server.copy(serverId = serverId))
            } else {
                Result.failure(Exception("Failed to connect to Plex server: ${serverInfo.message()}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error adding server", e)
            Result.failure(e)
        }
    }

    /**
     * Sync all active servers
     */
    suspend fun syncAllServers(): Result<Unit> {
        return try {
            _syncStatus.value = PlexSyncStatus.Syncing("Starting sync...")

            val servers = plexServerDao.getActiveServers().first()
            var failureCount = 0
            val errorMessages = mutableListOf<String>()

            for (server in servers) {
                val result = syncServer(server)
                if (result.isFailure) {
                    failureCount++
                    val rawMsg = result.exceptionOrNull()?.message ?: "Server unreachable"
                    val sanitizedMsg = com.universalmedialibrary.services.sync.RemoteSyncWorker.sanitizeForLogs(rawMsg)
                    val warningMessage = "Warning: server '${server.name}' unreachable: $sanitizedMsg"
                    Log.w(TAG, warningMessage)
                    com.universalmedialibrary.jobs.JobStatusBus.publish(
                        com.universalmedialibrary.jobs.JobStatusEvent(
                            contractType = com.universalmedialibrary.jobs.JobContractType.REMOTE_SERVER_SYNC,
                            state = com.universalmedialibrary.jobs.JobExecutionState.PROGRESS,
                            jobId = "plex-server-${server.serverId}",
                            message = warningMessage
                        )
                    )
                    errorMessages.add("${server.name}: $sanitizedMsg")
                }
            }

            if (servers.isNotEmpty() && failureCount == servers.size) {
                val summary = "Sync failed for all servers: ${errorMessages.joinToString("; ")}"
                _syncStatus.value = PlexSyncStatus.Error(summary)
                Result.failure(Exception(summary))
            } else if (errorMessages.isNotEmpty()) {
                val summary = "Sync completed with server warnings: ${errorMessages.joinToString("; ")}"
                _syncStatus.value = PlexSyncStatus.Success(summary)
                Result.success(Unit)
            } else {
                _syncStatus.value = PlexSyncStatus.Success("Sync completed successfully")
                Result.success(Unit)
            }
        } catch (e: Exception) {
            val sanitizedError = com.universalmedialibrary.services.sync.RemoteSyncWorker.sanitizeForLogs(e.message)
            Log.e(TAG, "Error during sync: $sanitizedError", e)
            _syncStatus.value = PlexSyncStatus.Error("Sync failed: $sanitizedError")
            Result.failure(e)
        }
    }

    /**
     * Sync a specific server
     */
    open suspend fun syncServer(server: PlexServer): Result<Unit> {
        return try {
            _syncStatus.value = PlexSyncStatus.Syncing("Syncing ${server.name}...")

            ingestionPipeline.execute(
                sourceId = "plex:${server.machineIdentifier}",
                authenticate = {
                    val api = getPlexApi(server.host, server.port)
                    val serverInfo = api.getServerInfo(server.token)
                    if (!serverInfo.isSuccessful) {
                        throw Exception("Cannot connect to ${server.name}")
                    }
                    plexServerDao.updateLastConnected(server.serverId, System.currentTimeMillis())
                    api
                },
                fetchPage = { api, _ ->
                    syncProgress(server, api)
                    api
                },
                parse = { api ->
                    syncRatings(server, api)
                    api
                },
                deduplicate = { api ->
                    syncMediaItems(server, api)
                    normalizeExistingPlexThumbnails(server)
                    api
                },
                enrichMetadata = { api ->
                    syncCollections(server, api)
                    api
                },
                persist = {
                    plexServerDao.updateLastSynced(server.serverId, System.currentTimeMillis())
                },
                nextIncrementalToken = { System.currentTimeMillis().toString() }
            )

            _syncStatus.value = PlexSyncStatus.Success("Synced ${server.name}")
            Result.success(Unit)
        } catch (e: Exception) {
            val sanitized = com.universalmedialibrary.services.sync.RemoteSyncWorker.sanitizeForLogs(e.message)
            Log.e(TAG, "Error syncing server ${server.name}: $sanitized", e)
            _syncStatus.value = PlexSyncStatus.Error("Failed to sync ${server.name}: $sanitized")
            Result.failure(e)
        }
    }

    /**
     * Sync media items from Plex and ingest remote progress, ratings, and metadata transactionally.
     */
    internal suspend fun syncMediaItems(server: PlexServer, api: PlexApi) {
        val libraries = api.getLibraries(server.token)
        val librariesBody = libraries.body()
        if (!libraries.isSuccessful || librariesBody?.mediaContainer?.directories == null) return

        for (library in librariesBody.mediaContainer.directories) {
            val unifiedLibrary = getOrCreateUnifiedLibrary(server, library)
            val items = api.getLibraryItems(library.key, server.token)
            val itemsBody = items.body()
            val remoteMetadata = itemsBody?.mediaContainer?.metadata
            if (items.isSuccessful && !remoteMetadata.isNullOrEmpty()) {
                metadataIngestor.ingestLibrarySectionItems(
                    server = server,
                    section = PlexMetadataIngestor.SectionContext(
                        libraryId = unifiedLibrary.libraryId,
                        libraryName = library.title,
                        librarySectionId = library.key
                    ),
                    metadataList = remoteMetadata
                )
            }
        }
    }

    /**
     * Sync a specific server by its local database ID.
     */
    open suspend fun syncServerById(serverId: Long): Result<Unit> {
        val server = plexServerDao.getServerById(serverId)
            ?: return Result.failure(IllegalArgumentException("Plex server $serverId not found"))
        return syncServer(server)
    }

    /**
     * Fetches and ingests the latest remote metadata, progress, and rating for a single Plex item.
     * Used by real-time event listeners and targeted WorkManager jobs.
     */
    open suspend fun syncItemByRatingKey(serverId: Long, ratingKey: String): Result<Unit> {
        return try {
            val server = plexServerDao.getServerById(serverId)
                ?: return Result.failure(IllegalArgumentException("Plex server $serverId not found"))
            val api = getPlexApi(server.host, server.port)
            val response = api.getMediaItem(ratingKey, server.token)
            val remoteMetadata = response.body()?.mediaContainer?.metadata?.firstOrNull()
            if (response.isSuccessful && remoteMetadata != null) {
                metadataIngestor.ingestSingleRemoteItem(server = server, metadata = remoteMetadata)
                Result.success(Unit)
            } else {
                Result.failure(Exception("Failed to fetch Plex item $ratingKey: HTTP ${response.code()}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error syncing single Plex item $ratingKey on server $serverId", e)
            Result.failure(e)
        }
    }

    /**
     * Processes a real-time playback push notification (e.g. WebSocket play/pause/stop/scrobble)
     * immediately, updating local progress transactionally and refreshing full metadata when needed.
     */
    open suspend fun handleRealtimePlaybackEvent(
        serverId: Long,
        ratingKey: String,
        viewOffset: Long?,
        state: String,
        eventTimestampMs: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return try {
            val plexItem = plexMediaItemDao.getMediaItemByRatingKey(ratingKey)
            if (plexItem != null && viewOffset != null) {
                metadataIngestor.applyRealtimePlaybackState(
                    plexItem = plexItem,
                    viewOffset = viewOffset,
                    state = state,
                    eventTimestampMs = eventTimestampMs
                )
            }
            val shouldRefreshFullMetadata = plexItem == null ||
                viewOffset == null ||
                state.equals("stopped", ignoreCase = true) ||
                state.equals("scrobble", ignoreCase = true)
            if (shouldRefreshFullMetadata) {
                syncItemByRatingKey(serverId, ratingKey)
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling realtime playback event for $ratingKey", e)
            Result.failure(e)
        }
    }

    /**
     * Get or create a unified library for a Plex library section
     */
    private suspend fun getOrCreateUnifiedLibrary(server: PlexServer, plexLibrary: PlexLibrary): Library {
        val libraryName = "${server.name} - ${plexLibrary.title}"
        val existingLibrary = libraryDao.getLibraryByName(libraryName)

        return if (existingLibrary != null) {
            existingLibrary
        } else {
            val mediaType = mapPlexTypeToMediaType(plexLibrary.type)
            val library = Library(
                name = libraryName,
                path = "plex://${server.machineIdentifier}/${plexLibrary.key}",
                type = mediaType
            )
            val libraryId = libraryDao.insertLibrary(library)
            library.copy(libraryId = libraryId)
        }
    }

    /**
     * Resolve and build authenticated thumbnail URL for a Plex server
     */
    fun buildAuthenticatedThumbnailUrl(server: PlexServer, thumb: String?): String? =
        PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, thumb)

    /**
     * Normalize existing Plex thumbnail paths to fully-qualified authenticated URLs
     */
    suspend fun normalizeExistingPlexThumbnails(server: PlexServer) {
        val machineId = server.machineIdentifier ?: return
        val items = mediaItemDao.getPlexMediaItemsByServer(machineId)
        for (item in items) {
            val currentThumb = item.thumbnailPath
            if (!currentThumb.isNullOrBlank() && (currentThumb.startsWith("/") || !currentThumb.contains("X-Plex-Token="))) {
                val normalizedThumb = PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, currentThumb)
                if (normalizedThumb != currentThumb) {
                    mediaItemDao.updateThumbnail(
                        itemId = item.itemId,
                        thumbnailPath = normalizedThumb,
                        hasThumbnail = !normalizedThumb.isNullOrEmpty()
                    )
                }
            }
        }
    }

    /**
     * Map Plex media type to unified media type
     */
    private fun mapPlexTypeToMediaType(plexType: String): String {
        return when (plexType.lowercase()) {
            "movie" -> "MOVIE"
            "show", "season", "episode" -> "TV_SHOW"
            "artist", "album", "track" -> "MUSIC_TRACK"
            else -> "OTHER"
        }
    }

    /**
     * Sync playback progress using both progress journal events and legacy sync queue.
     * Guaranteed to process rewinds and execute sequentially per media item.
     */
    suspend fun syncProgress(server: PlexServer, api: PlexApi) {
        // 1. Process pending progress journal entries
        processPendingJournal(server, api)

        // 2. Process legacy progress queue with timestamp-based conflict resolution
        val progressItems = plexSyncDao.getProgressNeedingSync()

        for (progressItem in progressItems) {
            reconcileAndPushLocalProgress(server, api, progressItem)
        }
    }

    private suspend fun resolvePlexItem(plexMediaItemId: Long): PlexMediaItem? {
        return plexMediaItemDao.getMediaItemById(plexMediaItemId)
            ?: plexMediaItemDao.getMediaItemByRatingKey(plexMediaItemId.toString())
    }

    private suspend fun reconcileAndPushLocalProgress(
        server: PlexServer,
        api: PlexApi,
        progressItem: PlexProgress
    ) {
        val plexItem = resolvePlexItem(progressItem.plexMediaItemId) ?: return
        if (plexItem.serverId != server.serverId) return
        try {
            val remoteMetadata = fetchRemoteMetadataOrNull(server, api, plexItem.plexRatingKey)
            if (remoteMetadata != null) {
                val decision = PlexProgressReconciler.reconcileProgress(
                    existing = progressItem,
                    remote = PlexProgressReconciler.RemoteProgressSnapshot(
                        viewOffset = remoteMetadata.viewOffset,
                        viewCount = remoteMetadata.viewCount,
                        lastViewedAt = remoteMetadata.lastViewedAt
                    ),
                    plexMediaItemId = plexItem.id
                ).decision
                if (decision == PlexProgressReconciler.ReconciliationDecision.APPLY_REMOTE) {
                    metadataIngestor.ingestSingleRemoteItem(server = server, metadata = remoteMetadata)
                    return
                }
            }

            // Local progress is newer (or remote timestamp unavailable): push to Plex
            val response = api.updateProgress(
                token = server.token,
                time = progressItem.localProgress,
                state = "paused",
                ratingKey = plexItem.plexRatingKey,
                key = "/library/metadata/${plexItem.plexRatingKey}"
            )

            if (response.isSuccessful && response.code() == HTTP_OK) {
                val now = System.currentTimeMillis()
                plexSyncDao.updateProgress(
                    progressItem.copy(
                        viewOffset = progressItem.localProgress,
                        plexProgress = progressItem.localProgress,
                        needsSync = false,
                        lastSyncedAt = now,
                        updatedAt = maxOf(progressItem.updatedAt, now)
                    )
                )
                plexSyncDao.markProgressSynced(progressItem.id, now)
                syncUnifiedProgressAfterPush(
                    plexItem = plexItem,
                    positionMs = progressItem.localProgress,
                    viewCount = progressItem.viewCount,
                    syncedAt = now
                )
            } else {
                enqueueProgressMutation(server.serverId, plexItem.plexRatingKey, progressItem.localProgress)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error syncing progress for item ${progressItem.id}", e)
            enqueueProgressMutation(server.serverId, plexItem.plexRatingKey, progressItem.localProgress)
        }
    }

    private suspend fun fetchRemoteMetadataOrNull(
        server: PlexServer,
        api: PlexApi,
        ratingKey: String
    ): PlexMetadata? {
        return try {
            val response = api.getMediaItem(ratingKey, server.token)
            if (response.isSuccessful) {
                response.body()?.mediaContainer?.metadata?.firstOrNull()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun enqueueProgressMutation(serverId: Long, ratingKey: String, progressMs: Long) {
        enqueueMutation(
            serverType = "PLEX",
            serverId = serverId,
            targetItemId = ratingKey,
            mutationType = "PROGRESS",
            payloadJson = "{\"time\":$progressMs,\"state\":\"paused\",\"ratingKey\":\"$ratingKey\"}"
        )
    }

    /**
     * Consumes pending progress journal entries after this Plex server's cursor sequentially per media item.
     * Reconciles against remote timestamps, persists HTTP 200 pushed offsets to both PlexProgress
     * and MediaProgress, and advances only this server's cursor without mutating shared journal rows.
     */
    suspend fun processPendingJournal(server: PlexServer, api: PlexApi): Result<Int> {
        val currentCursor = remoteSyncCursorDao.getLastProcessedJournalId(
            SyncCursorSupport.SERVER_TYPE_PLEX,
            server.serverId
        ) ?: 0L
        val pendingEvents = progressSyncJournalDao.getEventsAfterId(currentCursor)
        if (pendingEvents.isEmpty()) return Result.success(0)

        var processedCount = 0
        val failedEntryIds = mutableSetOf<Long>()

        // Guardrail 3: Execute sequentially per media item to guarantee strict ordered replay
        val groupedByItem = pendingEvents.groupBy { it.itemId }

        for ((itemId, events) in groupedByItem) {
            val sortedEvents = events.sortedWith(compareBy<ProgressSyncJournal> { it.sequenceNumber }.thenBy { it.id })
            processedCount += processPendingJournalForItem(server, api, itemId, sortedEvents, failedEntryIds)
        }

        val nextCursor = SyncCursorSupport.computeNextCursorWatermark(
            currentCursor = currentCursor,
            eventsAfterCursor = pendingEvents,
            failedEntryIds = failedEntryIds
        )
        if (nextCursor > currentCursor) {
            remoteSyncCursorDao.upsert(
                RemoteSyncCursor(
                    serverType = SyncCursorSupport.SERVER_TYPE_PLEX,
                    serverId = server.serverId,
                    lastProcessedJournalId = nextCursor,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        return Result.success(processedCount)
    }

    private suspend fun processPendingJournalForItem(
        server: PlexServer,
        api: PlexApi,
        itemId: String,
        sortedEvents: List<ProgressSyncJournal>,
        failedEntryIds: MutableSet<Long>
    ): Int {
        val plexItem = resolveJournalPlexItem(server.serverId, itemId)
        return when {
            plexItem == null || plexItem.serverId != server.serverId -> {
                // Non-Plex item or belongs to another server; skip without mutating shared journal rows
                0
            }
            applyNewerRemoteIfSupersedesJournal(server, api, plexItem, sortedEvents) -> 0
            else -> replayJournalEventsForItem(server, api, plexItem, sortedEvents, failedEntryIds)
        }
    }

    private suspend fun resolveJournalPlexItem(serverId: Long, itemId: String): PlexMediaItem? {
        val localId = itemId.toLongOrNull()
        if (localId != null) {
            val mapping = remoteItemMappingDao.getMapping(
                localMediaItemId = localId,
                serverType = SyncCursorSupport.SERVER_TYPE_PLEX,
                serverId = serverId
            )
            if (mapping != null) {
                plexMediaItemDao.getMediaItemByRatingKey(mapping.remoteItemId)?.let { return it }
            }
        }
        return plexMediaItemDao.getMediaItemByRatingKey(itemId)
            ?: if (localId != null) plexMediaItemDao.getMediaItemByLocalId(localId) else null
    }

    private suspend fun applyNewerRemoteIfSupersedesJournal(
        server: PlexServer,
        api: PlexApi,
        plexItem: PlexMediaItem,
        sortedEvents: List<ProgressSyncJournal>
    ): Boolean {
        val remoteMetadata = fetchRemoteMetadataOrNull(server, api, plexItem.plexRatingKey) ?: return false
        val latestEntry = sortedEvents.last()
        val existingProgress = plexSyncDao.getProgressByItemId(plexItem.id)
        val candidateLocal = (existingProgress ?: PlexProgress(
            plexMediaItemId = plexItem.id,
            viewOffset = latestEntry.position,
            localProgress = latestEntry.position,
            needsSync = true,
            updatedAt = latestEntry.createdAt
        )).copy(
            localProgress = latestEntry.position,
            needsSync = true,
            updatedAt = maxOf(existingProgress?.updatedAt ?: 0L, latestEntry.createdAt)
        )
        val decision = PlexProgressReconciler.reconcileProgress(
            existing = candidateLocal,
            remote = PlexProgressReconciler.RemoteProgressSnapshot(
                viewOffset = remoteMetadata.viewOffset,
                viewCount = remoteMetadata.viewCount,
                lastViewedAt = remoteMetadata.lastViewedAt
            ),
            plexMediaItemId = plexItem.id
        ).decision
        if (decision != PlexProgressReconciler.ReconciliationDecision.APPLY_REMOTE) {
            return false
        }
        metadataIngestor.ingestSingleRemoteItem(server = server, metadata = remoteMetadata)
        return true
    }

    private suspend fun replayJournalEventsForItem(
        server: PlexServer,
        api: PlexApi,
        plexItem: PlexMediaItem,
        sortedEvents: List<ProgressSyncJournal>,
        failedEntryIds: MutableSet<Long>
    ): Int {
        var processedForItem = 0
        for ((index, entry) in sortedEvents.withIndex()) {
            val state = mapJournalActionToPlexState(entry.actionType)
            val pushed = try {
                // Post update to Plex regardless of position direction (supports offline rewinds)
                val response = api.updateProgress(
                    token = server.token,
                    time = entry.position,
                    state = state,
                    ratingKey = plexItem.plexRatingKey,
                    key = "/library/metadata/${plexItem.plexRatingKey}"
                )
                // Advance only upon HTTP 200 response
                if (response.isSuccessful && response.code() == HTTP_OK) {
                    val now = System.currentTimeMillis()
                    persistPushedProgress(plexItem, entry.position, now)
                    true
                } else {
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing journal progress for item ${entry.itemId}", e)
                false
            }
            if (pushed) {
                processedForItem++
            } else {
                enqueueJournalMutation(server.serverId, plexItem.plexRatingKey, entry.position, state)
                for (remainingIndex in index until sortedEvents.size) {
                    failedEntryIds.add(sortedEvents[remainingIndex].id)
                }
                // Stop sequential processing for this item on non-200/error to guarantee strict order
                return processedForItem
            }
        }
        return processedForItem
    }

    private fun mapJournalActionToPlexState(actionType: String): String = when (actionType.uppercase()) {
        "STOP" -> "stopped"
        "PLAY" -> "playing"
        else -> "paused"
    }

    private suspend fun enqueueJournalMutation(
        serverId: Long,
        ratingKey: String,
        positionMs: Long,
        state: String
    ) {
        enqueueMutation(
            serverType = "PLEX",
            serverId = serverId,
            targetItemId = ratingKey,
            mutationType = "PROGRESS",
            payloadJson = "{\"time\":$positionMs,\"state\":\"$state\",\"ratingKey\":\"$ratingKey\"}"
        )
    }

    private suspend fun persistPushedProgress(
        plexItem: PlexMediaItem,
        positionMs: Long,
        syncedAt: Long
    ) {
        val existing = plexSyncDao.getProgressByItemId(plexItem.id)
        val updated = if (existing != null) {
            existing.copy(
                viewOffset = positionMs,
                localProgress = positionMs,
                plexProgress = positionMs,
                needsSync = false,
                lastSyncedAt = syncedAt,
                updatedAt = maxOf(existing.updatedAt, syncedAt)
            )
        } else {
            PlexProgress(
                plexMediaItemId = plexItem.id,
                viewOffset = positionMs,
                localProgress = positionMs,
                plexProgress = positionMs,
                needsSync = false,
                lastSyncedAt = syncedAt,
                updatedAt = syncedAt
            )
        }
        if (existing != null) {
            plexSyncDao.updateProgress(updated)
        } else {
            plexSyncDao.insertProgress(updated)
        }
        syncUnifiedProgressAfterPush(
            plexItem = plexItem,
            positionMs = positionMs,
            viewCount = updated.viewCount,
            syncedAt = syncedAt
        )
    }

    private suspend fun syncUnifiedProgressAfterPush(
        plexItem: PlexMediaItem,
        positionMs: Long,
        viewCount: Int,
        syncedAt: Long
    ) {
        val localMediaItemId = plexItem.localMediaItemId ?: return
        val durationMs = plexItem.duration ?: 0L
        val percentage = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val isCompleted = viewCount > 0 || percentage >= COMPLETION_THRESHOLD
        database.mediaProgressDao().upsertProgress(
            MediaProgress(
                mediaItemId = localMediaItemId.toString(),
                mediaType = mapPlexTypeToMediaType(plexItem.type),
                positionMs = positionMs,
                durationMs = durationMs,
                percentage = if (isCompleted) 1f else percentage,
                isCompleted = isCompleted,
                lastUpdated = syncedAt
            )
        )
    }

    /**
     * Sync ratings
     */
    internal suspend fun syncRatings(server: PlexServer, api: PlexApi) {
        val ratingItems = plexSyncDao.getRatingsNeedingSync()

        for (ratingItem in ratingItems) {
            val plexItem = resolvePlexItem(ratingItem.plexMediaItemId) ?: continue
            if (plexItem.serverId != server.serverId || ratingItem.localRating == null) continue
            try {
                val response = api.updateMediaItem(
                    ratingKey = plexItem.plexRatingKey,
                    token = server.token,
                    rating = ratingItem.localRating
                )

                if (response.isSuccessful) {
                    val now = System.currentTimeMillis()
                    plexSyncDao.updateRating(
                        ratingItem.copy(
                            plexRating = ratingItem.localRating,
                            needsSync = false,
                            lastSyncedAt = now
                        )
                    )
                    plexSyncDao.markRatingSynced(ratingItem.id, now)
                } else {
                    enqueueMutation(
                        serverType = "PLEX",
                        serverId = server.serverId,
                        targetItemId = plexItem.plexRatingKey,
                        mutationType = "RATING",
                        payloadJson = "{\"rating\":${ratingItem.localRating}}"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing rating for item ${ratingItem.id}", e)
                enqueueMutation(
                    serverType = "PLEX",
                    serverId = server.serverId,
                    targetItemId = plexItem.plexRatingKey,
                    mutationType = "RATING",
                    payloadJson = "{\"rating\":${ratingItem.localRating}}"
                )
            }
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
                com.universalmedialibrary.data.local.entity.RemoteSyncMutation(
                    serverType = serverType,
                    serverId = serverId,
                    targetItemId = targetItemId,
                    mutationType = mutationType,
                    payloadJson = payloadJson,
                    status = "PENDING",
                    createdAt = System.currentTimeMillis()
                )
            )
            com.universalmedialibrary.jobs.WorkScheduler.scheduleRemoteSyncWorker(context)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enqueue remote sync mutation", e)
        }
    }

    /**
     * Sync collections
     */
    private suspend fun syncCollections(server: PlexServer, api: PlexApi) {
        val collections = api.getCollections(server.token)
        val collectionsBody = collections.body()
        if (collections.isSuccessful && collectionsBody?.mediaContainer?.metadata != null) {
            for (collectionData in collectionsBody.mediaContainer.metadata) {
                val collection = PlexCollection(
                    serverId = server.serverId,
                    plexRatingKey = collectionData.ratingKey,
                    title = collectionData.title,
                    type = collectionData.type,
                    summary = collectionData.summary,
                    itemCount = collectionData.childCount
                )

                val collectionId = plexSyncDao.insertCollection(collection)

                // Get collection items
                val collectionItems = api.getCollectionItems(collectionData.ratingKey, server.token)
                val collectionItemsBody = collectionItems.body()
                if (collectionItems.isSuccessful && collectionItemsBody?.mediaContainer?.metadata != null) {
                    // Clear existing items
                    plexSyncDao.deleteCollectionItems(collectionId)

                    // Add new items
                    val items = collectionItemsBody.mediaContainer.metadata.mapIndexedNotNull { index, metadata ->
                        val plexItem = plexMediaItemDao.getMediaItemByRatingKey(metadata.ratingKey)
                        plexItem?.let {
                            PlexCollectionItem(
                                collectionId = collectionId,
                                plexMediaItemId = it.id,
                                sortOrder = index
                            )
                        }
                    }
                    plexSyncDao.insertCollectionItems(items)
                }
            }
        }
    }

    /**
     * Update local progress and mark for sync
     */
    suspend fun updateLocalProgress(plexMediaItemId: Long, progress: Long): Result<Unit> {
        return try {
            val existingProgress = plexSyncDao.getProgressByItemId(plexMediaItemId)
            if (existingProgress != null) {
                val updated = existingProgress.copy(
                    localProgress = progress,
                    needsSync = true,
                    updatedAt = System.currentTimeMillis()
                )
                plexSyncDao.updateProgress(updated)
            } else {
                val newProgress = PlexProgress(
                    plexMediaItemId = plexMediaItemId,
                    localProgress = progress,
                    needsSync = true
                )
                plexSyncDao.insertProgress(newProgress)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating local progress", e)
            Result.failure(e)
        }
    }

    /**
     * Update local rating and mark for sync
     */
    suspend fun updateLocalRating(plexMediaItemId: Long, rating: Float): Result<Unit> {
        return try {
            val existingRating = plexSyncDao.getRatingByItemId(plexMediaItemId)
            if (existingRating != null) {
                val updated = existingRating.copy(
                    localRating = rating,
                    needsSync = true,
                    updatedAt = System.currentTimeMillis()
                )
                plexSyncDao.updateRating(updated)
            } else {
                val newRating = PlexRating(
                    plexMediaItemId = plexMediaItemId,
                    localRating = rating,
                    needsSync = true
                )
                plexSyncDao.insertRating(newRating)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating local rating", e)
            Result.failure(e)
        }
    }

    /**
     * Get all active servers
     */
    fun getAllServers(): Flow<List<PlexServer>> {
        return plexServerDao.getAllServers()
    }

    /**
     * Get Plex API instance for server
     */
    protected open fun getPlexApi(host: String, port: Int): PlexApi {
        val baseUrl = "http://$host:$port"
        val key = "$host:$port"

        return retrofitInstances.getOrPut(key) {
            val okHttpClient = okhttp3.OkHttpClient.Builder()
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .build()

            Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(okHttpClient)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(PlexApi::class.java)
        }
    }
}

/**
 * Sync status sealed class
 */
sealed class PlexSyncStatus {
    object Idle : PlexSyncStatus()
    data class Syncing(val message: String) : PlexSyncStatus()
    data class Success(val message: String) : PlexSyncStatus()
    data class Error(val message: String) : PlexSyncStatus()
}
