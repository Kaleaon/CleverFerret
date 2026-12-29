package com.universalmedialibrary.services.sync

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.crdt.CrdtCompactionEngine
import com.universalmedialibrary.data.crdt.CrdtOperationRecord
import com.universalmedialibrary.data.crdt.DeltaJournalSyncEngine
import com.universalmedialibrary.data.crdt.VectorClock
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.utils.sha256
import kotlinx.serialization.encodeToString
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
@Suppress("TooManyFunctions", "LargeClass", "TooGenericExceptionCaught")
class CloudSyncEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AppDatabase,
    private val unifiedProgressRepository: UnifiedProgressRepository,
    private val cloudSyncTransport: CloudSyncTransport,
    private val deltaSyncEngine: DeltaJournalSyncEngine? = null,
    private val compactionEngine: CrdtCompactionEngine? = null
) {
    /**
     * Secondary constructor preserved for existing unit tests that supply only [context] and [database].
     */
    constructor(
        context: Context,
        database: AppDatabase,
        deltaSyncEngine: DeltaJournalSyncEngine? = null,
        compactionEngine: CrdtCompactionEngine? = null
    ) : this(
        context = context,
        database = database,
        unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = database.mediaProgressDao(),
            progressSyncJournalDao = database.progressSyncJournalDao()
        ),
        cloudSyncTransport = UnconfiguredCloudSyncTransport,
        deltaSyncEngine = deltaSyncEngine,
        compactionEngine = compactionEngine
    )

    private val mediaItemDao = database.mediaItemDao()
    private val readingProgressDao = database.readingProgressDao()
    private val bookmarkDao = database.bookmarkDao()
    private val json = cloudSyncJson

    val isRemoteSyncConfigured: Boolean
        get() = cloudSyncTransport !== UnconfiguredCloudSyncTransport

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
     * Initialize engine with settings. When no remote transport is configured,
     * background cloud sync jobs are not scheduled.
     */
    suspend fun initialize(settings: SyncSettings) = withContext(Dispatchers.IO) {
        if (!cloudSyncTransport.isConfigured()) {
            _settings.value = settings.copy(enabled = false, autoSync = false)
            updateState(
                isLoading = false,
                status = REMOTE_SYNC_UNCONFIGURED_STATUS,
                syncStatus = SyncStatus.IDLE
            )
            return@withContext
        }
        _settings.value = settings
        if (settings.enabled && settings.autoSync) {
            schedulePeriodicSync()
        }
    }

    /**
     * Primary sync routine executed on Dispatchers.IO.
     * Transports progress records and CRDT deltas over [cloudSyncTransport] (WebDAV)
     * and fails clearly on unconfigured, network, or authentication errors instead of
     * reporting local-only success.
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    suspend fun sync(options: SyncOptions = SyncOptions()): SyncResult = withContext(Dispatchers.IO) {
        if (!cloudSyncTransport.isConfigured()) {
            updateState(
                isLoading = false,
                status = REMOTE_SYNC_UNCONFIGURED_STATUS,
                syncStatus = SyncStatus.ERROR,
                error = REMOTE_SYNC_UNCONFIGURED_MESSAGE,
                errorMessage = REMOTE_SYNC_UNCONFIGURED_MESSAGE
            )
            return@withContext SyncResult(
                success = false,
                error = REMOTE_SYNC_UNCONFIGURED_MESSAGE,
                timestamp = System.currentTimeMillis()
            )
        }

        updateState(
            isLoading = true,
            status = "Starting sync...",
            syncStatus = SyncStatus.SYNCING,
            error = null,
            errorMessage = null
        )

        return@withContext try {
            // Step 0: Migrate any legacy file-based outgoing JSON files into Room DB
            migrateLegacyOutgoingFiles()

            val detectedConflicts = mutableListOf<SyncConflict>()
            val unresolvedConflicts = mutableListOf<SyncConflict>()
            val resolvedChangesToUpload = mutableListOf<SyncChange>()
            var itemsSynced = 0
            var conflictsResolved = 0

            // Step 1: Collect local changes from UnifiedProgressRepository and Room DAOs
            updateState(status = "Collecting local changes...")
            val localChanges = getLocalChanges(options.lastSyncTime)

            // Step 2: Fetch remote changes over CloudSyncTransport (propagates network/auth errors)
            updateState(status = "Fetching remote changes...")
            val remoteChanges = getRemoteChanges(options.lastSyncTime)

            // Step 3: Detect conflicts between local and remote changes
            updateState(status = "Detecting conflicts...")
            val conflictPairs = detectConflicts(localChanges, remoteChanges)
            val conflictKeys = conflictPairs.map { conflictKey(it.itemType, it.itemId) }.toSet()

            // Step 4: Resolve conflicts according to strategy
            for (conflict in conflictPairs) {
                updateState(status = "Resolving conflict: ${conflict.itemId}")
                val resolvedStrategy = applyConflictStrategy(
                    conflict = conflict,
                    strategy = options.conflictResolution,
                    resolvedUploads = resolvedChangesToUpload
                )
                val updatedConflict = conflict.copy(resolution = resolvedStrategy)
                detectedConflicts.add(updatedConflict)
                if (resolvedStrategy == ConflictResolutionStrategy.ASK_USER) {
                    unresolvedConflicts.add(updatedConflict)
                } else {
                    conflictsResolved++
                }
            }

            _conflicts.value = unresolvedConflicts

            // Step 5: Apply non-conflicting remote changes locally inside a Room database transaction
            updateState(status = "Applying remote changes locally...")
            val nonConflictingRemote = remoteChanges.filter {
                conflictKey(it.itemType, it.itemId) !in conflictKeys
            }
            if (nonConflictingRemote.isNotEmpty()) {
                database.withTransaction {
                    for (change in nonConflictingRemote) {
                        applyRemoteChange(change)
                        itemsSynced++
                    }
                }
            }

            // Step 6: Upload non-conflicting local changes + resolved conflict changes over transport
            updateState(status = "Uploading local changes...")
            val nonConflictingLocal = localChanges.filter {
                conflictKey(it.itemType, it.itemId) !in conflictKeys
            }
            val changesToUpload = nonConflictingLocal + resolvedChangesToUpload
            if (changesToUpload.isNotEmpty()) {
                uploadLocalChanges(changesToUpload)
                itemsSynced += changesToUpload.size
            }

            // Step 6b: CRDT Delta Journal Sync & Automated Log Compaction
            updateState(status = "Syncing CRDT operation deltas...")
            itemsSynced += syncCrdtDeltas()
            compactionEngine?.compactAllEntities()

            // Step 7: Save sync timestamp & update state
            val syncTime = System.currentTimeMillis()
            saveSyncTimestamp(syncTime)

            val totalItemsProcessed = localChanges.size + remoteChanges.size
            val finalStatus = if (unresolvedConflicts.isNotEmpty()) SyncStatus.CONFLICT else SyncStatus.SYNCED
            updateState(
                isLoading = false,
                status = if (unresolvedConflicts.isNotEmpty()) "Sync complete with conflicts" else "Sync complete",
                syncStatus = finalStatus,
                lastSyncTime = syncTime,
                progress = 1.0f,
                itemsSynced = itemsSynced,
                totalItems = totalItemsProcessed,
                conflictsCount = unresolvedConflicts.size
            )

            SyncResult(
                success = true,
                itemsSynced = itemsSynced,
                conflictCount = unresolvedConflicts.size,
                conflictsDetected = conflictPairs.size,
                conflictsResolved = conflictsResolved,
                conflicts = detectedConflicts,
                timestamp = syncTime
            )
        } catch (e: Exception) {
            Log.e(TAG, "Sync failed: ${e.message}", e)
            val errorMessage = e.message?.ifBlank { "Sync failed" } ?: "Sync failed"
            updateState(
                isLoading = false,
                status = "Sync failed: $errorMessage",
                syncStatus = SyncStatus.ERROR,
                error = errorMessage,
                errorMessage = errorMessage
            )

            SyncResult(
                success = false,
                error = errorMessage,
                timestamp = System.currentTimeMillis()
            )
        }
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
        if (_settings.value.enabled && _settings.value.autoSync &&
            _syncState.value.syncStatus != SyncStatus.SYNCING
        ) {
            syncNow()
        }
    }

    /**
     * Sync reading position specifically through [UnifiedProgressRepository].
     */
    suspend fun syncReadingPosition(bookId: Long, position: Int, progress: Float) = withContext(Dispatchers.IO) {
        if (!_settings.value.syncReadingPosition) return@withContext
        val now = System.currentTimeMillis()
        val mediaProgress = MediaProgress(
            mediaItemId = bookId.toString(),
            mediaType = UnifiedProgressRepository.DEFAULT_MEDIA_TYPE,
            positionMs = position.toLong(),
            percentage = UnifiedProgressRepository.normalizePercentage(progress),
            isCompleted = UnifiedProgressRepository.normalizePercentage(progress) >= 1f,
            lastUpdated = now
        )
        try {
            unifiedProgressRepository.upsertProgress(mediaProgress)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save local reading position for item $bookId: ${e.message}")
        }
        val item = SyncItem(
            id = "reading_position_$bookId",
            type = "reading_position",
            data = mapOf("bookId" to bookId, "position" to position, "progress" to progress),
            timestamp = now,
            deviceId = getDeviceId()
        )
        queueForSync(item)
    }

    /**
     * Sync annotation specifically.
     */
    suspend fun syncAnnotation(annotationId: Long, bookId: Long, annotationData: Map<String, Any>) =
        withContext(Dispatchers.IO) {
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
        for (file in legacyFiles) {
            try {
                val text = file.readText()
                if (text.isNotBlank()) {
                    migrateSingleLegacyFile(text)
                }
                file.delete()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to migrate legacy sync file ${file.name}: ${e.message}")
                file.delete()
            }
        }
    }

    private suspend fun migrateSingleLegacyFile(text: String) {
        val jsonObj = org.json.JSONObject(text)
        val type = jsonObj.optString("type")
        val dataObj = jsonObj.optJSONObject("data") ?: return
        val bookId = dataObj.optLong("bookId", dataObj.optLong("itemId", 0L))
        if (bookId == 0L) return

        when (type) {
            "reading_position", TYPE_READING_PROGRESS, TYPE_MEDIA_PROGRESS -> {
                val pos = dataObj.optLong("position", dataObj.optLong("currentPosition", 0L))
                val prog = dataObj.optDouble("progress", dataObj.optDouble("percentage", 0.0)).toFloat()
                val normalized = UnifiedProgressRepository.normalizePercentage(prog)
                unifiedProgressRepository.upsertProgress(
                    MediaProgress(
                        mediaItemId = bookId.toString(),
                        mediaType = UnifiedProgressRepository.DEFAULT_MEDIA_TYPE,
                        positionMs = pos,
                        percentage = normalized,
                        isCompleted = normalized >= 1f,
                        lastUpdated = System.currentTimeMillis()
                    )
                )
            }
            "bookmark", TYPE_BOOKMARK -> {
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

    /**
     * Exchanges CRDT operation deltas with remote peers over [cloudSyncTransport].
     * Incoming peer deltas are applied via [DeltaJournalSyncEngine.receiveRemoteDeltas].
     * Local pending deltas are marked synced ONLY after [CloudSyncTransport.uploadCrdtDeltas] succeeds (HTTP 2xx).
     */
    private suspend fun syncCrdtDeltas(): Int {
        val engine = deltaSyncEngine ?: return 0
        var syncedCount = 0

        val lastLamport = getLastRemoteLamportTimestamp()
        val remoteDeltas = cloudSyncTransport.fetchRemoteCrdtDeltas(lastLamport).getOrThrow()
        if (remoteDeltas.isNotEmpty()) {
            val deltaResult = engine.receiveRemoteDeltas(remoteDeltas)
            saveLastRemoteLamportTimestamp(deltaResult.latestLamportTimestamp)
            syncedCount += deltaResult.appliedCount
        }

        val pendingDeltas = engine.getPendingUnsyncedDeltas()
        if (pendingDeltas.isNotEmpty()) {
            cloudSyncTransport.uploadCrdtDeltas(pendingDeltas).getOrThrow()
            engine.markDeltasSynced(pendingDeltas.map { it.operationId })
            syncedCount += pendingDeltas.size
        }

        return syncedCount
    }

    private suspend fun detectConflicts(
        localChanges: List<SyncChange>,
        remoteChanges: List<SyncChange>
    ): List<SyncConflict> {
        val conflicts = mutableListOf<SyncConflict>()
        val localMap = localChanges.associateBy { conflictKey(it.itemType, it.itemId) }
        val remoteMap = remoteChanges.associateBy { conflictKey(it.itemType, it.itemId) }

        for ((key, localChange) in localMap) {
            val remoteChange = remoteMap[key]
            if (remoteChange != null && localChange.timestamp != remoteChange.timestamp) {
                val displayTitle = resolveDisplayTitle(localChange)
                conflicts.add(
                    SyncConflict(
                        itemId = localChange.itemId,
                        itemType = localChange.itemType,
                        localData = localChange,
                        remoteData = remoteChange,
                        localTimestamp = localChange.timestamp,
                        remoteTimestamp = remoteChange.timestamp,
                        conflictType = detectConflictType(localChange, remoteChange),
                        displayTitle = displayTitle
                    )
                )
            }
        }
        return conflicts
    }

    private suspend fun resolveDisplayTitle(change: SyncChange): String? {
        val numericId = change.itemId.toLongOrNull() ?: return null
        return runCatching {
            val item = mediaItemDao.getMediaItemById(numericId) ?: return@runCatching null
            val typeLabel = item.mediaType.lowercase().replaceFirstChar { it.uppercase() }
            val title = item.title.ifBlank { item.fileName }
            "$title ($typeLabel)"
        }.getOrNull()
    }

    private suspend fun applyConflictStrategy(
        conflict: SyncConflict,
        strategy: ConflictResolutionStrategy,
        resolvedUploads: MutableList<SyncChange>
    ): ConflictResolutionStrategy {
        val effectiveStrategy = when (strategy) {
            ConflictResolutionStrategy.USE_NEWER -> {
                if (conflict.localTimestamp >= conflict.remoteTimestamp) {
                    ConflictResolutionStrategy.USE_LOCAL
                } else {
                    ConflictResolutionStrategy.USE_REMOTE
                }
            }
            else -> strategy
        }

        when (effectiveStrategy) {
            ConflictResolutionStrategy.USE_LOCAL -> {
                (conflict.localData as? SyncChange)?.let { resolvedUploads.add(it) }
            }
            ConflictResolutionStrategy.USE_REMOTE -> {
                (conflict.remoteData as? SyncChange)?.let { applyRemoteChange(it) }
            }
            ConflictResolutionStrategy.MERGE -> {
                val mergedChange = tryMerge(conflict)
                if (mergedChange != null) {
                    resolvedUploads.add(mergedChange)
                }
            }
            ConflictResolutionStrategy.ASK_USER -> Unit
            ConflictResolutionStrategy.USE_NEWER -> Unit
        }
        return effectiveStrategy
    }

    private suspend fun tryMerge(conflict: SyncConflict): SyncChange? {
        return when (conflict.itemType) {
            TYPE_MEDIA_PROGRESS -> mergeMediaProgress(conflict)
            TYPE_READING_PROGRESS -> {
                mergeReadingProgress(conflict)
                null
            }
            TYPE_BOOKMARK -> {
                mergeBookmarks(conflict)
                null
            }
            TYPE_MEDIA_ITEM -> {
                mergeMediaItem(conflict)
                null
            }
            else -> null
        }
    }

    @Suppress("CyclomaticComplexMethod")
    internal suspend fun mergeMediaProgress(conflict: SyncConflict): SyncChange? {
        val localChange = conflict.localData as? SyncChange
        val remoteChange = conflict.remoteData as? SyncChange

        val localProgress = extractMediaProgress(localChange?.data ?: conflict.localData)
        val remoteProgress = extractMediaProgress(remoteChange?.data ?: conflict.remoteData)
        if (localProgress == null || remoteProgress == null) return null

        val localSeq = localChange?.sequenceNumber?.takeIf { it > 0 } ?: localProgress.sequenceNumber
        val remoteSeq = remoteChange?.sequenceNumber?.takeIf { it > 0 } ?: remoteProgress.sequenceNumber

        val localClockStr = localChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" }
            ?: localProgress.vectorClock
        val remoteClockStr = remoteChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" }
            ?: remoteProgress.vectorClock

        val localVectorClock = VectorClock.fromJson(localClockStr)
        val remoteVectorClock = VectorClock.fromJson(remoteClockStr)

        val localWins = when {
            localVectorClock.dominates(remoteVectorClock) -> true
            remoteVectorClock.dominates(localVectorClock) -> false
            localSeq > remoteSeq -> true
            remoteSeq > localSeq -> false
            else -> {
                val localTs = maxOf(conflict.localTimestamp, localProgress.lastUpdated)
                val remoteTs = maxOf(conflict.remoteTimestamp, remoteProgress.lastUpdated)
                localTs >= remoteTs
            }
        }

        val winner = if (localWins) localProgress else remoteProgress
        val mergedClock = localVectorClock.merge(remoteVectorClock).toJson()
        val now = maxOf(System.currentTimeMillis(), maxOf(localProgress.lastUpdated, remoteProgress.lastUpdated) + 1L)
        val merged = winner.copy(
            sequenceNumber = maxOf(localSeq, remoteSeq) + 1L,
            vectorClock = mergedClock,
            lastUpdated = now
        )

        unifiedProgressRepository.upsertProgress(merged, recordJournal = false)
        return SyncChange(
            itemId = merged.mediaItemId,
            itemType = TYPE_MEDIA_PROGRESS,
            operation = ChangeOperation.MODIFY,
            timestamp = merged.lastUpdated,
            data = merged,
            checksum = generateChecksum(merged),
            sequenceNumber = merged.sequenceNumber,
            vectorClock = merged.vectorClock
        )
    }

    @Suppress("CyclomaticComplexMethod")
    internal suspend fun mergeReadingProgress(conflict: SyncConflict) {
        val localChange = conflict.localData as? SyncChange
        val remoteChange = conflict.remoteData as? SyncChange

        val localProgress = (localChange?.data as? ReadingProgress) ?: (conflict.localData as? ReadingProgress)
        val remoteProgress = (remoteChange?.data as? ReadingProgress) ?: (conflict.remoteData as? ReadingProgress)

        if (localProgress != null && remoteProgress != null) {
            val localSeq = localChange?.sequenceNumber?.takeIf { it > 0 } ?: localProgress.sequenceNumber
            val remoteSeq = remoteChange?.sequenceNumber?.takeIf { it > 0 } ?: remoteProgress.sequenceNumber

            val localClockStr = localChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" }
                ?: localProgress.vectorClock
            val remoteClockStr = remoteChange?.vectorClock?.takeIf { it.isNotBlank() && it != "{}" }
                ?: remoteProgress.vectorClock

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
            } catch (_: SQLiteConstraintException) {
                Log.w(TAG, "Foreign key missing for merged progress ${merged.itemId}")
            }
        }
    }

    private suspend fun mergeBookmarks(conflict: SyncConflict) {
        val localChange = conflict.localData as? SyncChange
        val remoteChange = conflict.remoteData as? SyncChange

        val localBookmarks = when (val data = localChange?.data) {
            is Bookmark -> listOf(data)
            is List<*> -> data.filterIsInstance<Bookmark>()
            else -> emptyList()
        }
        val remoteBookmarks = when (val data = remoteChange?.data) {
            is Bookmark -> listOf(data)
            is List<*> -> data.filterIsInstance<Bookmark>()
            else -> emptyList()
        }

        val mergedMap = mutableMapOf<Long, Bookmark>()
        for (b in localBookmarks) {
            mergedMap[b.bookmarkId] = b
        }
        for (b in remoteBookmarks) {
            val existing = mergedMap[b.bookmarkId]
            if (existing == null || b.dateCreated > existing.dateCreated) {
                mergedMap[b.bookmarkId] = b
            }
        }

        for (bookmark in mergedMap.values) {
            try {
                bookmarkDao.insertBookmark(bookmark)
            } catch (_: SQLiteConstraintException) {
                Log.w(TAG, "Foreign key missing for merged bookmark ${bookmark.bookmarkId}")
            }
        }
    }

    private suspend fun mergeMediaItem(conflict: SyncConflict) {
        val localItem = (conflict.localData as? SyncChange)?.data as? MediaItem
        val remoteItem = (conflict.remoteData as? SyncChange)?.data as? MediaItem

        if (localItem != null && remoteItem != null) {
            val newer = if (localItem.lastModified >= remoteItem.lastModified) localItem else remoteItem
            val older = if (localItem.lastModified >= remoteItem.lastModified) remoteItem else localItem

            val merged = newer.copy(
                fileHash = newer.fileHash ?: older.fileHash,
                mimeType = newer.mimeType ?: older.mimeType,
                thumbnailPath = newer.thumbnailPath ?: older.thumbnailPath,
                hasMetadata = newer.hasMetadata || older.hasMetadata,
                hasThumbnail = newer.hasThumbnail || older.hasThumbnail,
                isFavorite = newer.isFavorite || older.isFavorite,
                playCount = maxOf(newer.playCount, older.playCount),
                lastPlayed = maxOf(newer.lastPlayed, older.lastPlayed),
                lastModified = maxOf(newer.lastModified, older.lastModified)
            )

            try {
                mediaItemDao.insertMediaItem(merged)
            } catch (_: SQLiteConstraintException) {
                Log.w(TAG, "Failed to save merged media item ${merged.itemId}")
            }
        }
    }

    private fun detectConflictType(local: SyncChange, remote: SyncChange): ConflictType {
        return when {
            local.operation == ChangeOperation.DELETE && remote.operation == ChangeOperation.MODIFY ->
                ConflictType.DELETE_MODIFY
            local.operation == ChangeOperation.MODIFY && remote.operation == ChangeOperation.DELETE ->
                ConflictType.MODIFY_DELETE
            local.operation == ChangeOperation.MODIFY && remote.operation == ChangeOperation.MODIFY ->
                ConflictType.MODIFY_MODIFY
            else -> ConflictType.OTHER
        }
    }

    private suspend fun getLocalChanges(since: Long): List<SyncChange> {
        val changes = mutableListOf<SyncChange>()
        val modifiedItems = mediaItemDao.getMediaItemsModifiedSince(since)
        for (item in modifiedItems) {
            changes.add(
                SyncChange(
                    itemId = item.itemId.toString(),
                    itemType = TYPE_MEDIA_ITEM,
                    operation = if (item.lastModified > since) ChangeOperation.MODIFY else ChangeOperation.CREATE,
                    timestamp = item.lastModified,
                    data = item,
                    checksum = generateChecksum(item)
                )
            )
        }

        val allProgress = unifiedProgressRepository.getAllProgressSnapshot()
        val progressChanges = allProgress.filter { it.lastUpdated > since }
        for (progress in progressChanges) {
            changes.add(
                SyncChange(
                    itemId = progress.mediaItemId,
                    itemType = TYPE_MEDIA_PROGRESS,
                    operation = ChangeOperation.MODIFY,
                    timestamp = progress.lastUpdated,
                    data = progress,
                    checksum = generateChecksum(progress),
                    sequenceNumber = progress.sequenceNumber,
                    vectorClock = progress.vectorClock
                )
            )
        }

        val allBookmarks = bookmarkDao.getAllBookmarks()
        val bookmarkChanges = allBookmarks.filter { it.dateCreated > since }
        for (bookmark in bookmarkChanges) {
            changes.add(
                SyncChange(
                    itemId = bookmark.itemId.toString(),
                    itemType = TYPE_BOOKMARK,
                    operation = ChangeOperation.MODIFY,
                    timestamp = bookmark.dateCreated,
                    data = bookmark,
                    checksum = generateChecksum(bookmark)
                )
            )
        }
        return changes.sortedBy { it.timestamp }
    }

    private suspend fun getRemoteChanges(since: Long): List<SyncChange> {
        val records = cloudSyncTransport.fetchRemoteChanges(since).getOrThrow()
        val changes = mutableListOf<SyncChange>()
        for (record in records) {
            if (record.timestamp > since) {
                val decoded = decodeRemoteRecord(record)
                if (decoded != null) {
                    changes.add(decoded)
                }
            }
        }
        return changes.sortedBy { it.timestamp }
    }

    private fun decodeRemoteRecord(record: SyncChangeRecord): SyncChange? {
        val normalizedType = if (record.itemType == TYPE_READING_PROGRESS) {
            TYPE_MEDIA_PROGRESS
        } else {
            record.itemType
        }
        val data: Any? = runCatching {
            when (record.itemType) {
                TYPE_MEDIA_ITEM -> record.dataJson?.let { json.decodeFromString<MediaItem>(it) }
                TYPE_MEDIA_PROGRESS -> record.dataJson?.let { json.decodeFromString<MediaProgress>(it) }
                TYPE_READING_PROGRESS -> record.dataJson?.let {
                    json.decodeFromString<ReadingProgress>(it).toMediaProgress()
                }
                TYPE_BOOKMARK -> record.dataJson?.let { json.decodeFromString<Bookmark>(it) }
                else -> null
            }
        }.getOrNull()

        return SyncChange(
            itemId = record.itemId,
            itemType = normalizedType,
            operation = record.operation,
            timestamp = record.timestamp,
            data = data,
            checksum = record.checksum,
            sequenceNumber = record.sequenceNumber,
            vectorClock = record.vectorClock
        )
    }

    private suspend fun applyRemoteChange(change: SyncChange) {
        when (change.itemType) {
            TYPE_MEDIA_ITEM -> {
                val mediaItem = change.data as? MediaItem ?: return
                when (change.operation) {
                    ChangeOperation.CREATE, ChangeOperation.MODIFY -> mediaItemDao.insertMediaItem(mediaItem)
                    ChangeOperation.DELETE -> mediaItemDao.deleteMediaItem(mediaItem)
                }
            }
            TYPE_MEDIA_PROGRESS, TYPE_READING_PROGRESS -> {
                val progress = extractMediaProgress(change.data) ?: return
                when (change.operation) {
                    ChangeOperation.CREATE, ChangeOperation.MODIFY -> {
                        unifiedProgressRepository.upsertProgress(progress, recordJournal = false)
                    }
                    ChangeOperation.DELETE -> {
                        unifiedProgressRepository.deleteProgress(progress.mediaItemId, progress.mediaType)
                    }
                }
            }
            TYPE_BOOKMARK -> {
                val bookmark = change.data as? Bookmark ?: return
                when (change.operation) {
                    ChangeOperation.CREATE, ChangeOperation.MODIFY -> {
                        try {
                            bookmarkDao.insertBookmark(bookmark)
                        } catch (_: SQLiteConstraintException) {
                            Log.w(TAG, "Skipping bookmark entry due to missing parent MediaItem: ${bookmark.itemId}")
                        }
                    }
                    ChangeOperation.DELETE -> bookmarkDao.deleteBookmark(bookmark.bookmarkId)
                }
            }
        }
    }

    private suspend fun uploadLocalChanges(changes: List<SyncChange>) {
        val records = changes.map { toChangeRecord(it) }
        cloudSyncTransport.uploadLocalChanges(records).getOrThrow()
    }

    private fun toChangeRecord(change: SyncChange): SyncChangeRecord {
        val dataJson: String? = when (val data = change.data) {
            is MediaItem -> json.encodeToString(data)
            is MediaProgress -> json.encodeToString(data)
            is ReadingProgress -> json.encodeToString(data.toMediaProgress())
            is Bookmark -> json.encodeToString(data)
            else -> null
        }
        return SyncChangeRecord(
            itemId = change.itemId,
            itemType = change.itemType,
            operation = change.operation,
            timestamp = change.timestamp,
            dataJson = dataJson,
            checksum = change.checksum,
            sequenceNumber = change.sequenceNumber,
            vectorClock = change.vectorClock
        )
    }

    private fun saveSyncTimestamp(timestamp: Long) {
        try {
            val syncPrefs = context.getSharedPreferences(PREFS_SYNC_STATE, Context.MODE_PRIVATE)
            syncPrefs.edit()
                .putLong("last_sync_timestamp", timestamp)
                .putLong("last_remote_sync", timestamp)
                .apply()
        } catch (e: Exception) {
            updateState(error = "Failed to save sync timestamp: ${e.message}")
        }
    }

    private fun getLastRemoteLamportTimestamp(): Long {
        return try {
            val syncPrefs = context.getSharedPreferences(PREFS_SYNC_STATE, Context.MODE_PRIVATE)
            syncPrefs.getLong(KEY_LAST_REMOTE_LAMPORT, 0L)
        } catch (_: Exception) {
            0L
        }
    }

    private fun saveLastRemoteLamportTimestamp(lamport: Long) {
        try {
            val syncPrefs = context.getSharedPreferences(PREFS_SYNC_STATE, Context.MODE_PRIVATE)
            syncPrefs.edit().putLong(KEY_LAST_REMOTE_LAMPORT, lamport).apply()
        } catch (_: Exception) {
            // Non-fatal preference write failure
        }
    }

    private fun schedulePeriodicSync() {
        WorkScheduler.scheduleFeedCatalogSync(
            context = context,
            intervalMinutes = _settings.value.syncInterval,
            wifiOnly = _settings.value.syncOnWifiOnly
        )
    }

    fun cancelScheduledSync() {
        runCatching { WorkScheduler.cancelFeedCatalogSync(context) }
        updateState(
            status = if (isRemoteSyncConfigured) "Auto-sync paused" else REMOTE_SYNC_UNCONFIGURED_STATUS,
            syncStatus = SyncStatus.IDLE
        )
    }

    fun updateSettings(newSettings: SyncSettings) {
        if (!isRemoteSyncConfigured) {
            _settings.value = newSettings.copy(enabled = false, autoSync = false)
            updateState(
                status = REMOTE_SYNC_UNCONFIGURED_STATUS,
                syncStatus = SyncStatus.IDLE
            )
            return
        }
        _settings.value = newSettings
        if (newSettings.enabled && newSettings.autoSync) {
            schedulePeriodicSync()
        } else {
            cancelScheduledSync()
        }
    }

    /**
     * Resolves a pending conflict by persisting the chosen local or remote state to
     * [UnifiedProgressRepository] (or corresponding DAO) and uploading the resolved record.
     */
    suspend fun resolveConflict(conflictId: String, useLocal: Boolean) {
        val strategy = if (useLocal) {
            ConflictResolutionStrategy.USE_LOCAL
        } else {
            ConflictResolutionStrategy.USE_REMOTE
        }
        resolveConflict(conflictId, strategy)
    }

    /**
     * Resolves a pending conflict using [resolution] (USE_LOCAL, USE_REMOTE, USE_NEWER, or MERGE),
     * persists the winning state locally, and uploads it to the remote transport when configured.
     */
    suspend fun resolveConflict(
        conflictId: String,
        resolution: ConflictResolutionStrategy
    ) = withContext(Dispatchers.IO) {
        val conflict = _conflicts.value.find { it.itemId == conflictId } ?: return@withContext

        val effectiveStrategy = when (resolution) {
            ConflictResolutionStrategy.USE_NEWER -> {
                if (conflict.localTimestamp >= conflict.remoteTimestamp) {
                    ConflictResolutionStrategy.USE_LOCAL
                } else {
                    ConflictResolutionStrategy.USE_REMOTE
                }
            }
            else -> resolution
        }

        val resolvedChange: SyncChange? = when (effectiveStrategy) {
            ConflictResolutionStrategy.USE_LOCAL -> persistChosenSide(conflict, useLocal = true)
            ConflictResolutionStrategy.USE_REMOTE -> persistChosenSide(conflict, useLocal = false)
            ConflictResolutionStrategy.MERGE -> tryMerge(conflict)
            else -> null
        }

        if (resolvedChange != null && cloudSyncTransport.isConfigured()) {
            cloudSyncTransport.uploadLocalChanges(listOf(toChangeRecord(resolvedChange)))
                .onFailure { err ->
                    Log.w(TAG, "Deferred upload of resolved conflict $conflictId until next sync: ${err.message}")
                }
        }

        val remaining = _conflicts.value.filterNot { it.itemId == conflictId }
        _conflicts.value = remaining
        updateState(
            conflictsCount = remaining.size,
            syncStatus = if (remaining.isEmpty() && _syncState.value.syncStatus == SyncStatus.CONFLICT) {
                SyncStatus.SYNCED
            } else {
                _syncState.value.syncStatus
            }
        )
    }

    @Suppress("ReturnCount")
    private suspend fun persistChosenSide(conflict: SyncConflict, useLocal: Boolean): SyncChange? {
        val chosenRaw = if (useLocal) conflict.localData else conflict.remoteData
        val chosenChange = chosenRaw as? SyncChange
        val chosenData = chosenChange?.data ?: chosenRaw
        val now = maxOf(System.currentTimeMillis(), maxOf(conflict.localTimestamp, conflict.remoteTimestamp) + 1L)

        return when (conflict.itemType) {
            TYPE_MEDIA_PROGRESS, TYPE_READING_PROGRESS -> {
                val progress = extractMediaProgress(chosenData) ?: return null
                val updated = progress.copy(
                    lastUpdated = now,
                    sequenceNumber = progress.sequenceNumber + 1L
                )
                unifiedProgressRepository.upsertProgress(updated, recordJournal = false)
                SyncChange(
                    itemId = updated.mediaItemId,
                    itemType = TYPE_MEDIA_PROGRESS,
                    operation = ChangeOperation.MODIFY,
                    timestamp = updated.lastUpdated,
                    data = updated,
                    checksum = generateChecksum(updated),
                    sequenceNumber = updated.sequenceNumber,
                    vectorClock = updated.vectorClock
                )
            }
            TYPE_BOOKMARK -> {
                val bookmark = chosenData as? Bookmark ?: return null
                runCatching { bookmarkDao.insertBookmark(bookmark) }
                chosenChange?.copy(timestamp = now)
            }
            TYPE_MEDIA_ITEM -> {
                val mediaItem = chosenData as? MediaItem ?: return null
                runCatching { mediaItemDao.insertMediaItem(mediaItem) }
                chosenChange?.copy(timestamp = now)
            }
            else -> chosenChange?.copy(timestamp = now)
        }
    }

    private fun extractMediaProgress(raw: Any?): MediaProgress? = when (raw) {
        is MediaProgress -> raw
        is ReadingProgress -> raw.toMediaProgress()
        else -> null
    }

    private fun ReadingProgress.toMediaProgress(): MediaProgress = MediaProgress(
        mediaItemId = itemId.toString(),
        mediaType = UnifiedProgressRepository.DEFAULT_MEDIA_TYPE,
        positionMs = currentPosition,
        currentPage = currentPage,
        currentChapter = currentChapter,
        percentage = UnifiedProgressRepository.normalizePercentage(percentage, isCompleted),
        isCompleted = isCompleted,
        lastUpdated = maxOf(lastUpdate, lastModified),
        sequenceNumber = sequenceNumber,
        vectorClock = vectorClock
    )

    private fun conflictKey(itemType: String, itemId: String): String = "$itemType:$itemId"

    private fun getDeviceId(): String {
        val prefs = context.getSharedPreferences("cloud_sync_prefs", Context.MODE_PRIVATE)
        val deviceId = prefs.getString("device_id", null)
        if (deviceId != null) return deviceId

        val newDeviceId = "device_${java.util.UUID.randomUUID()}"
        prefs.edit().putString("device_id", newDeviceId).apply()
        return newDeviceId
    }

    @Suppress("LongParameterList")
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

    private fun generateChecksum(data: Any): String {
        val dataString = when (data) {
            is MediaItem -> json.encodeToString(data)
            is MediaProgress -> json.encodeToString(data)
            is ReadingProgress -> json.encodeToString(data)
            is Bookmark -> json.encodeToString(data)
            else -> data.toString()
        }
        return dataString.sha256()
    }

    companion object {
        private const val TAG = "CloudSyncEngine"
        private const val PREFS_SYNC_STATE = "sync_state"
        private const val KEY_LAST_REMOTE_LAMPORT = "last_remote_lamport"
        const val TYPE_MEDIA_ITEM = "MEDIA_ITEM"
        const val TYPE_MEDIA_PROGRESS = "MEDIA_PROGRESS"
        const val TYPE_READING_PROGRESS = "READING_PROGRESS"
        const val TYPE_BOOKMARK = "BOOKMARK"
        const val REMOTE_SYNC_UNCONFIGURED_STATUS = "Remote cloud sync is not configured"
        const val REMOTE_SYNC_UNCONFIGURED_MESSAGE =
            "WebDAV credentials not configured. Please configure WebDAV in Sync Settings " +
                "or use Import & Export scheduled SAF backups to back up and restore your library offline."
    }
}

private object UnconfiguredCloudSyncTransport : CloudSyncTransport {
    private val error = IllegalStateException("WebDAV credentials not configured")
    override suspend fun isConfigured(): Boolean = false
    override suspend fun testConnection(): Result<Unit> = Result.failure(error)
    override suspend fun fetchRemoteChanges(since: Long): Result<List<SyncChangeRecord>> = Result.failure(error)
    override suspend fun uploadLocalChanges(records: List<SyncChangeRecord>): Result<Unit> = Result.failure(error)
    override suspend fun fetchRemoteCrdtDeltas(sinceLamport: Long): Result<List<CrdtOperationRecord>> =
        Result.failure(error)
    override suspend fun uploadCrdtDeltas(deltas: List<CrdtOperationRecord>): Result<Unit> = Result.failure(error)
}
