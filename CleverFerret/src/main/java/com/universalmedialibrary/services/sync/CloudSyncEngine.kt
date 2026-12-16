package com.universalmedialibrary.services.sync

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.data.crdt.DeltaJournalSyncEngine
import com.universalmedialibrary.data.crdt.CrdtCompactionEngine
import com.universalmedialibrary.data.crdt.VectorClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified Room-backed Cloud Sync Engine.
 * Single source of truth for cloud sync across background workers and foreground UI.
 */
@Singleton
class CloudSyncEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AppDatabase,
    @Suppress("UnusedPrivateProperty")
    private val deltaSyncEngine: DeltaJournalSyncEngine? = null,
    @Suppress("UnusedPrivateProperty")
    private val compactionEngine: CrdtCompactionEngine? = null
) {
    private val readingProgressDao = database.readingProgressDao()
    private val bookmarkDao = database.bookmarkDao()

    val isRemoteSyncConfigured: Boolean = false

    private val _settings = MutableStateFlow(SyncSettings())
    val settings: StateFlow<SyncSettings> = _settings.asStateFlow()

    private val _syncState = MutableStateFlow(
        SyncState(
            status = REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE
        )
    )
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _conflicts = MutableStateFlow<List<SyncConflict>>(emptyList())
    val conflicts: StateFlow<List<SyncConflict>> = _conflicts.asStateFlow()

    private val pendingSyncItems = mutableListOf<SyncItem>()

    /**
     * Initialize engine with settings. Remote cloud sync is not configured in offline-first mode,
     * so background cloud sync jobs are never scheduled.
     */
    suspend fun initialize(settings: SyncSettings) = withContext(Dispatchers.IO) {
        _settings.value = settings.copy(enabled = false, autoSync = false)
        updateState(
            isLoading = false,
            status = REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE
        )
    }

    /**
     * Returns an explicit unconfigured status without reading or writing local sync_journal.json
     * or scheduling feed catalog sync jobs.
     */
    @Suppress("UnusedParameter")
    suspend fun sync(options: SyncOptions = SyncOptions()): SyncResult = withContext(Dispatchers.IO) {
        updateState(
            isLoading = false,
            status = REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE,
            error = REMOTE_SYNC_UNCONFIGURED_MESSAGE,
            errorMessage = REMOTE_SYNC_UNCONFIGURED_MESSAGE
        )

        SyncResult(
            success = false,
            error = REMOTE_SYNC_UNCONFIGURED_MESSAGE,
            timestamp = System.currentTimeMillis()
        )
    }

    /**
     * Backward-compatible helper method returning Result<Unit>.
     */
    suspend fun syncNow(): Result<Unit> {
        val result = sync()
        return if (result.success) {
            Result.success(Unit)
        } else {
            Result.failure(Exception(result.error ?: "Sync failed"))
        }
    }

    /**
     * Queue an item for sync when a remote backend is configured.
     */
    suspend fun queueForSync(item: SyncItem) = withContext(Dispatchers.IO) {
        if (!isRemoteSyncConfigured) return@withContext
        pendingSyncItems.add(item)
    }

    /**
     * Sync reading position specifically.
     */
    suspend fun syncReadingPosition(bookId: Long, position: Int, progress: Float) = withContext(Dispatchers.IO) {
        if (!_settings.value.syncReadingPosition) return@withContext
        val readingProgress = ReadingProgress(
            itemId = bookId,
            currentPosition = position.toLong(),
            percentage = progress,
            lastUpdate = System.currentTimeMillis()
        )
        try {
            database.withTransaction {
                readingProgressDao.insertProgress(readingProgress)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save local reading position for item $bookId: ${e.message}")
        }
        val item = SyncItem(
            id = "reading_position_$bookId",
            type = "reading_position",
            data = mapOf("bookId" to bookId, "position" to position, "progress" to progress),
            timestamp = System.currentTimeMillis(),
            deviceId = getDeviceId()
        )
        queueForSync(item)
    }

    /**
     * Sync annotation specifically.
     */
    suspend fun syncAnnotation(annotationId: Long, bookId: Long, annotationData: Map<String, Any>) = withContext(Dispatchers.IO) {
        if (!_settings.value.syncAnnotations) return@withContext
        val item = SyncItem(
            id = "annotation_$annotationId",
            type = "annotation",
            data = annotationData + mapOf("annotationId" to annotationId, "bookId" to bookId),
            timestamp = System.currentTimeMillis(),
            deviceId = getDeviceId()
        )
        queueForSync(item)
    }

    /**
     * Sync app settings specifically.
     */
    suspend fun syncAppSettings(settingsData: Map<String, Any>) = withContext(Dispatchers.IO) {
        if (!_settings.value.syncSettings) return@withContext
        val item = SyncItem(
            id = "app_settings",
            type = "settings",
            data = settingsData,
            timestamp = System.currentTimeMillis(),
            deviceId = getDeviceId()
        )
        queueForSync(item)
    }

    /**
     * Safely migrate legacy file-based sync outgoing JSON files into Room DB.
     */
    suspend fun migrateLegacyOutgoingFiles() = withContext(Dispatchers.IO) {
        val syncDir = File(context.filesDir, "sync_data")
        val outgoingDir = File(syncDir, "outgoing")
        if (!outgoingDir.exists() || !outgoingDir.isDirectory) return@withContext

        val legacyFiles = outgoingDir.listFiles { _, name -> name.endsWith(".json") } ?: return@withContext
        if (legacyFiles.isEmpty()) return@withContext

        Log.i(TAG, "Migrating ${legacyFiles.size} legacy outgoing file-based sync items into Room DB...")
        database.withTransaction {
            for (file in legacyFiles) {
                try {
                    val text = file.readText()
                    if (text.isNotBlank()) {
                        val jsonObj = org.json.JSONObject(text)
                        val type = jsonObj.optString("type")
                        val dataObj = jsonObj.optJSONObject("data")
                        if (dataObj != null) {
                            when (type) {
                                "reading_position", "READING_PROGRESS" -> {
                                    val bookId = dataObj.optLong("bookId", dataObj.optLong("itemId", 0L))
                                    if (bookId != 0L) {
                                        val pos = dataObj.optLong("position", dataObj.optLong("currentPosition", 0L))
                                        val prog = dataObj.optDouble("progress", dataObj.optDouble("percentage", 0.0)).toFloat()
                                        readingProgressDao.insertProgress(
                                            ReadingProgress(
                                                itemId = bookId,
                                                currentPosition = pos,
                                                percentage = prog,
                                                lastUpdate = System.currentTimeMillis()
                                            )
                                        )
                                    }
                                }
                                "bookmark", "BOOKMARK" -> {
                                    val bookId = dataObj.optLong("bookId", dataObj.optLong("itemId", 0L))
                                    if (bookId != 0L) {
                                        bookmarkDao.insertBookmark(
                                            Bookmark(
                                                itemId = bookId,
                                                title = dataObj.optString("title", "Migrated Bookmark"),
                                                position = dataObj.optLong("position", 0L),
                                                dateCreated = jsonObj.optLong("timestamp", System.currentTimeMillis())
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    file.delete()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to migrate legacy sync file ${file.name}: ${e.message}")
                    file.delete()
                }
            }
        }
    }

    internal suspend fun mergeReadingProgress(conflict: SyncConflict) {
        val localChange = conflict.localData as? SyncChange
        val remoteChange = conflict.remoteData as? SyncChange

        val localProgress = (localChange?.data as? ReadingProgress) ?: (conflict.localData as? ReadingProgress)
        val remoteProgress = (remoteChange?.data as? ReadingProgress) ?: (conflict.remoteData as? ReadingProgress)

        if (localProgress != null && remoteProgress != null) {
            val localSeq = localChange?.sequenceNumber?.takeIf { it > 0 } ?: localProgress.sequenceNumber
            val remoteSeq = remoteChange?.sequenceNumber?.takeIf { it > 0 } ?: remoteProgress.sequenceNumber

            val localClockStr = localChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" } ?: localProgress.vectorClock
            val remoteClockStr = remoteChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" } ?: remoteProgress.vectorClock

            val localVectorClock = VectorClock.fromJson(localClockStr)
            val remoteVectorClock = VectorClock.fromJson(remoteClockStr)

            val localWins = when {
                localVectorClock.dominates(remoteVectorClock) -> true
                remoteVectorClock.dominates(localVectorClock) -> false
                localSeq > remoteSeq -> true
                remoteSeq > localSeq -> false
                else -> {
                    val localTs = maxOf(conflict.localTimestamp, localProgress.lastUpdate)
                    val remoteTs = maxOf(conflict.remoteTimestamp, remoteProgress.lastUpdate)
                    localTs >= remoteTs
                }
            }

            val merged = if (localWins) localProgress else remoteProgress
            try {
                readingProgressDao.insertProgress(merged)
            } catch (e: SQLiteConstraintException) {
                Log.w(TAG, "Foreign key missing for merged progress ${merged.itemId}")
            }
        }
    }

    fun cancelScheduledSync() {
        updateState(
            status = REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE
        )
    }

    fun updateSettings(newSettings: SyncSettings) {
        _settings.value = newSettings.copy(enabled = false, autoSync = false)
        updateState(
            status = REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE
        )
    }

    fun resolveConflict(conflictId: String, useLocal: Boolean) {
        val conflict = _conflicts.value.find { it.itemId == conflictId }
        if (conflict != null) {
            _conflicts.value = _conflicts.value.filter { it.itemId != conflictId }
            updateState(conflictsCount = _conflicts.value.size)
        }
    }

    private fun getDeviceId(): String {
        val prefs = context.getSharedPreferences("cloud_sync_prefs", Context.MODE_PRIVATE)
        val deviceId = prefs.getString("device_id", null)
        if (deviceId != null) return deviceId

        val newDeviceId = "device_${java.util.UUID.randomUUID()}"
        prefs.edit().putString("device_id", newDeviceId).apply()
        return newDeviceId
    }

    private fun updateState(
        isLoading: Boolean? = null,
        status: String? = null,
        error: String? = null,
        syncStatus: SyncStatus? = null,
        lastSyncTime: Long? = null,
        progress: Float? = null,
        itemsSynced: Int? = null,
        totalItems: Int? = null,
        conflictsCount: Int? = null,
        errorMessage: String? = null
    ) {
        _syncState.value = _syncState.value.copy(
            isLoading = isLoading ?: _syncState.value.isLoading,
            status = status ?: _syncState.value.status,
            error = error ?: _syncState.value.error,
            syncStatus = syncStatus ?: _syncState.value.syncStatus,
            lastSyncTime = lastSyncTime ?: _syncState.value.lastSyncTime,
            progress = progress ?: _syncState.value.progress,
            itemsSynced = itemsSynced ?: _syncState.value.itemsSynced,
            totalItems = totalItems ?: _syncState.value.totalItems,
            conflictsCount = conflictsCount ?: _syncState.value.conflictsCount,
            errorMessage = errorMessage ?: _syncState.value.errorMessage
        )
    }

    companion object {
        private const val TAG = "CloudSyncEngine"
        const val REMOTE_SYNC_UNCONFIGURED_STATUS = "Remote cloud sync is not configured"
        const val REMOTE_SYNC_UNCONFIGURED_MESSAGE =
            "Remote cloud sync is not configured. Use Import & Export scheduled SAF backups " +
                "to back up and restore your library offline."
    }
}
