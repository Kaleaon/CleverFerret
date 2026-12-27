package com.universalmedialibrary.services.integration.emby

import android.util.Log
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.services.sync.SyncCursorSupport
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sync adapter for Emby media servers consuming progress journal events
 * and reporting playback session progress via REST endpoints.
 */
@Singleton
class EmbySyncAdapter @Inject constructor(
    private val database: AppDatabase,
    private val embyIntegration: EmbyIntegrationService,
    private val remoteSyncMutationDao: RemoteSyncMutationDao? = null,
    private val progressSyncJournalDao: ProgressSyncJournalDao = database.progressSyncJournalDao(),
    private val remoteSyncCursorDao: RemoteSyncCursorDao = database.remoteSyncCursorDao(),
    private val remoteItemMappingDao: RemoteItemMappingDao = database.remoteItemMappingDao()
) {

    companion object {
        private const val TAG = "EmbySyncAdapter"
        private const val TICKS_PER_MILLISECOND = 10000L
    }

    /**
     * Reports playback progress to Emby REST endpoint /Sessions/Playing/Progress
     */
    suspend fun reportPlaybackProgress(
        server: EmbyServer,
        itemId: String,
        positionTicks: Long,
        isPaused: Boolean = false
    ): Result<Unit> {
        return try {
            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.reportPlaybackProgress(
                token = server.apiKey ?: "",
                itemId = itemId,
                positionTicks = positionTicks,
                isPaused = isPaused
            )

            if (response.isSuccessful) {
                Result.success(Unit)
            } else {
                enqueueMutation(
                    serverId = server.id,
                    targetItemId = itemId,
                    mutationType = "PROGRESS",
                    payloadJson = "{\"positionTicks\":$positionTicks,\"isPaused\":$isPaused}"
                )
                Result.failure(Exception("Emby progress reporting failed with HTTP ${response.code()}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reporting playback progress to Emby for item $itemId", e)
            enqueueMutation(
                serverId = server.id,
                targetItemId = itemId,
                mutationType = "PROGRESS",
                payloadJson = "{\"positionTicks\":$positionTicks,\"isPaused\":$isPaused}"
            )
            Result.failure(e)
        }
    }

    /**
     * Reports playback stopped to Emby REST endpoint /Sessions/Playing/Stopped
     */
    suspend fun reportPlaybackStopped(
        server: EmbyServer,
        itemId: String,
        positionTicks: Long? = null
    ): Result<Unit> {
        return try {
            val serverUrl = server.url
            val api = embyIntegration.createApi(serverUrl)
            val response = api.reportPlaybackStopped(
                token = server.apiKey ?: "",
                itemId = itemId,
                positionTicks = positionTicks
            )

            if (response.isSuccessful) {
                Result.success(Unit)
            } else {
                enqueueMutation(
                    serverId = server.id,
                    targetItemId = itemId,
                    mutationType = "STOPPED",
                    payloadJson = "{\"positionTicks\":$positionTicks}"
                )
                Result.failure(Exception("Emby stop reporting failed with HTTP ${response.code()}"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reporting playback stopped to Emby for item $itemId", e)
            enqueueMutation(
                serverId = server.id,
                targetItemId = itemId,
                mutationType = "STOPPED",
                payloadJson = "{\"positionTicks\":$positionTicks}"
            )
            Result.failure(e)
        }
    }

    /**
     * Consumes pending journal entries after this server's cursor sequentially per mapped media item
     * and reports them to Emby using the resolved remote item ID.
     * Enforces Guardrail 3 (sequential per media item replay).
     */
    suspend fun processPendingJournal(server: EmbyServer): Result<Int> {
        val currentCursor = remoteSyncCursorDao.getLastProcessedJournalId(
            SyncCursorSupport.SERVER_TYPE_EMBY,
            server.id
        ) ?: 0L
        val pendingEvents = progressSyncJournalDao.getEventsAfterId(currentCursor)
        if (pendingEvents.isEmpty()) return Result.success(0)

        var processedCount = 0
        val failedEntryIds = mutableSetOf<Long>()

        // Guardrail 3: Sync adapters must execute sequentially per media item to guarantee strict ordered replay
        val groupedByItem = pendingEvents.groupBy { it.itemId }

        for ((itemId, events) in groupedByItem) {
            val remoteItemId = resolveRemoteItemId(server.id, itemId) ?: continue
            val sortedEvents = events.sortedWith(compareBy<ProgressSyncJournal> { it.sequenceNumber }.thenBy { it.id })
            processedCount += replayItemEvents(server, remoteItemId, sortedEvents, failedEntryIds)
        }

        val nextCursor = SyncCursorSupport.computeNextCursorWatermark(
            currentCursor = currentCursor,
            eventsAfterCursor = pendingEvents,
            failedEntryIds = failedEntryIds
        )
        if (nextCursor > currentCursor) {
            remoteSyncCursorDao.upsert(
                RemoteSyncCursor(
                    serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                    serverId = server.id,
                    lastProcessedJournalId = nextCursor,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        return Result.success(processedCount)
    }

    private suspend fun resolveRemoteItemId(serverId: Long, journalItemId: String): String? {
        val localId = journalItemId.toLongOrNull()
        if (localId != null) {
            remoteItemMappingDao.getMapping(
                localMediaItemId = localId,
                serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                serverId = serverId
            )?.let { return it.remoteItemId }
        }
        return remoteItemMappingDao.getMappingByRemoteId(
            serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
            serverId = serverId,
            remoteItemId = journalItemId
        )?.remoteItemId
    }

    private suspend fun replayItemEvents(
        server: EmbyServer,
        remoteItemId: String,
        sortedEvents: List<ProgressSyncJournal>,
        failedEntryIds: MutableSet<Long>
    ): Int {
        var processedForItem = 0
        for ((index, entry) in sortedEvents.withIndex()) {
            val positionTicks = entry.position * TICKS_PER_MILLISECOND
            val result = if (entry.actionType.equals("STOP", ignoreCase = true)) {
                reportPlaybackStopped(server, remoteItemId, positionTicks)
            } else {
                val isPaused = entry.actionType.equals("PAUSE", ignoreCase = true)
                reportPlaybackProgress(server, remoteItemId, positionTicks, isPaused = isPaused)
            }

            if (result.isSuccess) {
                processedForItem++
            } else {
                // Record failed entry and all subsequent events for this item so cursor stops before it
                for (remainingIndex in index until sortedEvents.size) {
                    failedEntryIds.add(sortedEvents[remainingIndex].id)
                }
                break
            }
        }
        return processedForItem
    }

    private suspend fun enqueueMutation(
        serverId: Long,
        targetItemId: String,
        mutationType: String,
        payloadJson: String
    ) {
        try {
            remoteSyncMutationDao?.insert(
                RemoteSyncMutation(
                    serverType = "EMBY",
                    serverId = serverId,
                    targetItemId = targetItemId,
                    mutationType = mutationType,
                    payloadJson = payloadJson,
                    retryCount = 0,
                    status = "PENDING",
                    createdAt = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enqueue fallback mutation for $targetItemId", e)
        }
    }
}
