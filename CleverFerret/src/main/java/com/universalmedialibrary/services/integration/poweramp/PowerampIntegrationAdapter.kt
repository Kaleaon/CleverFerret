package com.universalmedialibrary.services.integration.poweramp

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import com.universalmedialibrary.data.local.dao.ExternalMediaEntityDao
import com.universalmedialibrary.data.local.entity.ExternalMediaEntity
import com.universalmedialibrary.services.integration.IntegrationProvider
import com.universalmedialibrary.services.integration.ProviderStatus
import com.universalmedialibrary.services.integration.ProviderSyncResult
import com.universalmedialibrary.services.integration.ProviderType
import com.universalmedialibrary.utils.getPackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * External Poweramp Audio Connector Adapter
 *
 * Interfaces directly with external Poweramp application intents, IPC bindings, and read-only
 * ContentProvider endpoints for playback control and full library/playlist catalog synchronization.
 * Handles missing application package and restricted data permissions gracefully.
 */
@Singleton
class PowerampIntegrationAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val externalMediaEntityDao: ExternalMediaEntityDao
) : IntegrationProvider {

    companion object {
        const val POWERAMP_PACKAGE = "com.maxmpz.audioplayer"
        const val POWERAMP_DATA_AUTHORITY = "com.maxmpz.audioplayer.data"
        const val FILES_URI_STRING = "content://$POWERAMP_DATA_AUTHORITY/files"
        const val PLAYLISTS_URI_STRING = "content://$POWERAMP_DATA_AUTHORITY/playlists"

        const val ACTION_API_COMMAND = "com.maxmpz.audioplayer.API_COMMAND"
        const val ACTION_TRACK_CHANGED = "com.maxmpz.audioplayer.TRACK_CHANGED"
        const val ACTION_STATUS_CHANGED = "com.maxmpz.audioplayer.STATUS_CHANGED"
        const val ACTION_ASK_FOR_DATA_PERMISSION = "com.maxmpz.audioplayer.ACTION_ASK_FOR_DATA_PERMISSION"

        const val EXTRA_CMD = "cmd"
        const val EXTRA_PACKAGE = "package"
        const val CMD_TOGGLE_PLAY_PAUSE = 1
        const val CMD_PAUSE = 2
        const val CMD_RESUME = 3
        const val CMD_NEXT = 4
        const val CMD_PREVIOUS = 5
        const val CMD_SEEK = 8

        const val SYNC_BATCH_SIZE = 250
        const val MEDIA_TYPE_MUSIC = "MUSIC"
        const val MEDIA_TYPE_PLAYLIST = "PLAYLIST"

        private const val COL_ID = "_id"
        private const val COL_TITLE_TAG = "title_tag"
        private const val COL_TITLE = "title"
        private const val COL_NAME = "name"
        private const val COL_ARTIST = "artist"
        private const val COL_ALBUM = "album"
        private const val COL_DURATION = "duration"
        private const val COL_URI = "uri"
        private const val COL_PATH = "path"
        private const val COL_FOLDER_PATH = "folder_path"
        private const val COL_PLAYLIST = "playlist"
        private const val COL_NUM_FILES = "num_files"
        private const val COL_TRACK_COUNT = "track_count"

        private const val DEFAULT_TRACK_TITLE = "Unknown Track"
        private const val DEFAULT_PLAYLIST_TITLE = "Untitled Playlist"
        private const val NOT_INSTALLED_MESSAGE =
            "Poweramp application not installed; using internal playback"
        private const val PERMISSION_REQUIRED_MESSAGE =
            "Poweramp data permission required. Please grant library access in Poweramp."
        private const val PROVIDER_UNAVAILABLE_MESSAGE =
            "Poweramp data provider is unavailable or access is restricted."

        fun playlistEntriesUriString(playlistId: String): String =
            "$PLAYLISTS_URI_STRING/$playlistId/files"
    }

    override val providerId: String = "poweramp"
    override val providerName: String = "Poweramp Audio Engine"
    override val providerType: ProviderType = ProviderType.POWERAMP

    private val _providerStatus = MutableStateFlow(
        ProviderStatus(
            providerId = providerId,
            name = providerName,
            providerType = providerType,
            isConnected = false
        )
    )
    override val status: StateFlow<ProviderStatus> = _providerStatus.asStateFlow()

    private val _currentTrack = MutableStateFlow<PowerampTrackInfo?>(null)
    val currentTrack: StateFlow<PowerampTrackInfo?> = _currentTrack.asStateFlow()

    private var isReceiverRegistered = false

    private val powerampReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent ?: return
            when (intent.action) {
                ACTION_TRACK_CHANGED, ACTION_STATUS_CHANGED -> {
                    val track = intent.getBundleExtra("track")
                    val title = track?.getString("title") ?: intent.getStringExtra("title") ?: DEFAULT_TRACK_TITLE
                    val artist = track?.getString("artist") ?: intent.getStringExtra("artist") ?: "Unknown Artist"
                    val album = track?.getString("album") ?: intent.getStringExtra("album")
                    val duration = track?.getLong("duration") ?: intent.getLongExtra("duration", 0L)

                    val info = PowerampTrackInfo(
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = duration
                    )
                    _currentTrack.value = info
                }
            }
        }
    }

    /**
     * Check if Poweramp is installed on device
     */
    fun isPowerampInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfoCompat(POWERAMP_PACKAGE)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * Build the intent used to request Poweramp ContentProvider data access permission.
     */
    fun createDataPermissionIntent(): Intent {
        return Intent(ACTION_ASK_FOR_DATA_PERMISSION).apply {
            setPackage(POWERAMP_PACKAGE)
            putExtra(EXTRA_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Prompt the user with Poweramp's data permission intent if Poweramp is installed.
     * Returns true if the permission activity was launched, false otherwise.
     */
    fun requestDataPermission(): Boolean {
        if (!isPowerampInstalled()) {
            return false
        }
        return try {
            context.startActivity(createDataPermissionIntent())
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Verify whether CleverFerret currently has read access to Poweramp's ContentProvider.
     */
    suspend fun hasDataPermission(): Boolean = withContext(Dispatchers.IO) {
        if (!isPowerampInstalled()) {
            return@withContext false
        }
        try {
            val cursor = context.contentResolver.query(
                Uri.parse(FILES_URI_STRING),
                arrayOf(COL_ID),
                null,
                null,
                null
            )
            cursor?.use { true } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: SQLiteException) {
            false
        }
    }

    /**
     * Send playback command intent to external Poweramp installation
     */
    fun sendPowerampCommand(cmdCode: Int): Boolean {
        if (!isPowerampInstalled()) {
            // Fallback to internal playback
            return false
        }
        return try {
            val intent = Intent(ACTION_API_COMMAND).apply {
                setPackage(POWERAMP_PACKAGE)
                putExtra(EXTRA_CMD, cmdCode)
            }
            context.sendBroadcast(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun playPause(): Boolean = sendPowerampCommand(CMD_TOGGLE_PLAY_PAUSE)
    fun play(): Boolean = sendPowerampCommand(CMD_RESUME)
    fun pause(): Boolean = sendPowerampCommand(CMD_PAUSE)
    fun next(): Boolean = sendPowerampCommand(CMD_NEXT)
    fun previous(): Boolean = sendPowerampCommand(CMD_PREVIOUS)

    fun registerBroadcastReceiver() {
        if (!isReceiverRegistered && isPowerampInstalled()) {
            try {
                val filter = IntentFilter().apply {
                    addAction(ACTION_TRACK_CHANGED)
                    addAction(ACTION_STATUS_CHANGED)
                }
                context.registerReceiver(powerampReceiver, filter)
                isReceiverRegistered = true
            } catch (e: Exception) {
                // Ignore receiver registration failure
            }
        }
    }

    fun unregisterBroadcastReceiver() {
        if (isReceiverRegistered) {
            try {
                context.unregisterReceiver(powerampReceiver)
            } catch (e: Exception) {
                // Ignore
            }
            isReceiverRegistered = false
        }
    }

    // IntegrationProvider implementation

    override suspend fun connect(config: Map<String, String>): Boolean {
        val installed = isPowerampInstalled()
        if (installed) {
            registerBroadcastReceiver()
        }
        _providerStatus.value = _providerStatus.value.copy(
            isConnected = installed,
            errorMessage = if (installed) null else NOT_INSTALLED_MESSAGE
        )
        return installed
    }

    override suspend fun disconnect() {
        unregisterBroadcastReceiver()
        _providerStatus.value = _providerStatus.value.copy(
            isConnected = false,
            isSyncing = false
        )
    }

    override suspend fun testConnection(): Boolean {
        return isPowerampInstalled()
    }

    override suspend fun sync(): ProviderSyncResult = withContext(Dispatchers.IO) {
        if (!isPowerampInstalled()) {
            _providerStatus.value = _providerStatus.value.copy(
                isConnected = false,
                isSyncing = false,
                errorMessage = NOT_INSTALLED_MESSAGE
            )
            return@withContext ProviderSyncResult(false, 0, NOT_INSTALLED_MESSAGE)
        }

        _providerStatus.value = _providerStatus.value.copy(
            isConnected = true,
            isSyncing = true,
            errorMessage = null
        )

        executeCatalogSync()
    }

    override suspend fun searchRemote(query: String, limit: Int): List<ExternalMediaEntity> =
        withContext(Dispatchers.IO) {
            externalMediaEntityDao.searchEntities(query, limit).filter { it.providerId == providerId }
        }

    override suspend fun fetchEntities(): List<ExternalMediaEntity> =
        withContext(Dispatchers.IO) {
            externalMediaEntityDao.getEntitiesByProvider(providerId)
        }

    private suspend fun executeCatalogSync(): ProviderSyncResult {
        return try {
            val syncTimestamp = System.currentTimeMillis()
            val existingByExternalId = externalMediaEntityDao
                .getEntitiesByProvider(providerId)
                .associateBy { it.externalId }
            val accumulator = SyncAccumulator(
                syncTimestamp = syncTimestamp,
                existingByExternalId = existingByExternalId
            )

            val tracksQueried = syncTracksFromProvider(accumulator)
            val playlistsQueried = syncPlaylistsFromProvider(accumulator)
            flushPendingBatch(accumulator.pendingBatch)

            if (!tracksQueried && !playlistsQueried) {
                requestDataPermission()
                return recordSyncFailure(PROVIDER_UNAVAILABLE_MESSAGE)
            }

            removeStaleEntities(existingByExternalId.keys, accumulator.syncedExternalIds)

            val totalProcessed = accumulator.trackCount + accumulator.playlistCount
            val completedAt = System.currentTimeMillis()
            val summaryMessage =
                "Synced ${accumulator.trackCount} tracks and ${accumulator.playlistCount} playlists from Poweramp"
            _providerStatus.value = _providerStatus.value.copy(
                isConnected = true,
                isSyncing = false,
                itemCount = totalProcessed,
                lastSyncTime = completedAt,
                errorMessage = null
            )
            ProviderSyncResult(
                success = true,
                itemsProcessed = totalProcessed,
                message = summaryMessage
            )
        } catch (_: SecurityException) {
            requestDataPermission()
            recordSyncFailure(PERMISSION_REQUIRED_MESSAGE)
        } catch (e: SQLiteException) {
            recordSyncFailure("Poweramp catalog query failed: ${e.message ?: "database error"}")
        } catch (e: IllegalStateException) {
            recordSyncFailure("Poweramp catalog sync failed: ${e.message ?: "illegal state"}")
        } catch (e: IllegalArgumentException) {
            recordSyncFailure("Poweramp catalog sync failed: ${e.message ?: "invalid argument"}")
        }
    }

    private fun recordSyncFailure(message: String): ProviderSyncResult {
        _providerStatus.value = _providerStatus.value.copy(
            isSyncing = false,
            errorMessage = message
        )
        return ProviderSyncResult(
            success = false,
            itemsProcessed = 0,
            message = message
        )
    }

    private suspend fun syncTracksFromProvider(accumulator: SyncAccumulator): Boolean {
        val cursor = context.contentResolver.query(
            Uri.parse(FILES_URI_STRING),
            null,
            null,
            null,
            null
        ) ?: return false

        cursor.use { trackCursor ->
            val columns = TrackColumns(trackCursor)
            var rowIndex = 0
            while (trackCursor.moveToNext()) {
                val entity = mapTrackRow(trackCursor, columns, rowIndex, accumulator)
                accumulator.syncedExternalIds.add(entity.externalId)
                accumulator.pendingBatch.add(entity)
                accumulator.trackCount++
                rowIndex++
                if (accumulator.pendingBatch.size >= SYNC_BATCH_SIZE) {
                    flushPendingBatch(accumulator.pendingBatch)
                }
            }
        }
        return true
    }

    private suspend fun syncPlaylistsFromProvider(accumulator: SyncAccumulator): Boolean {
        val cursor = context.contentResolver.query(
            Uri.parse(PLAYLISTS_URI_STRING),
            null,
            null,
            null,
            null
        ) ?: return false

        cursor.use { playlistCursor ->
            val columns = PlaylistColumns(playlistCursor)
            var rowIndex = 0
            while (playlistCursor.moveToNext()) {
                val entity = mapPlaylistRow(playlistCursor, columns, rowIndex, accumulator)
                accumulator.syncedExternalIds.add(entity.externalId)
                accumulator.pendingBatch.add(entity)
                accumulator.playlistCount++
                rowIndex++
                if (accumulator.pendingBatch.size >= SYNC_BATCH_SIZE) {
                    flushPendingBatch(accumulator.pendingBatch)
                }
            }
        }
        return true
    }

    private fun mapTrackRow(
        cursor: Cursor,
        columns: TrackColumns,
        rowIndex: Int,
        accumulator: SyncAccumulator
    ): ExternalMediaEntity {
        val rawId = cursor.getLongOrNull(columns.idIdx)
        val fileName = cursor.getStringOrNull(columns.nameIdx)
        val title = firstNonBlank(
            cursor.getStringOrNull(columns.titleTagIdx),
            cursor.getStringOrNull(columns.titleIdx),
            fileName
        ) ?: DEFAULT_TRACK_TITLE
        val artist = cursor.getStringOrNull(columns.artistIdx)?.trim()?.takeIf { it.isNotBlank() }
        val album = cursor.getStringOrNull(columns.albumIdx)?.trim()?.takeIf { it.isNotBlank() }
        val durationMs = (cursor.getLongOrNull(columns.durationIdx) ?: 0L).coerceAtLeast(0L)
        val trackIdStr = rawId?.toString() ?: "row_$rowIndex"
        val trackUri = resolveTrackUri(cursor, columns, fileName, trackIdStr)
        val externalId = if (rawId != null) "track_$rawId" else "track_${trackUri.hashCode()}"
        val existing = accumulator.existingByExternalId[externalId]

        return ExternalMediaEntity(
            id = existing?.id ?: 0L,
            providerId = providerId,
            externalId = externalId,
            mediaItemId = existing?.mediaItemId,
            title = title,
            creator = artist,
            series = album,
            mediaType = MEDIA_TYPE_MUSIC,
            uri = trackUri,
            progress = existing?.progress ?: 0f,
            lastSyncedAt = accumulator.syncTimestamp,
            extraMetadata = """{"trackId":"$trackIdStr","durationMs":$durationMs}"""
        )
    }

    private fun resolveTrackUri(
        cursor: Cursor,
        columns: TrackColumns,
        fileName: String?,
        trackIdStr: String
    ): String {
        val explicitUri = firstNonBlank(
            cursor.getStringOrNull(columns.uriIdx),
            cursor.getStringOrNull(columns.pathIdx)
        )
        if (explicitUri != null) {
            return explicitUri
        }
        val folderPath = cursor.getStringOrNull(columns.folderPathIdx)?.trim()?.takeIf { it.isNotBlank() }
        val cleanName = fileName?.trim()?.takeIf { it.isNotBlank() }
        if (folderPath != null && cleanName != null) {
            return if (folderPath.endsWith("/")) "$folderPath$cleanName" else "$folderPath/$cleanName"
        }
        return "$FILES_URI_STRING/$trackIdStr"
    }

    private fun mapPlaylistRow(
        cursor: Cursor,
        columns: PlaylistColumns,
        rowIndex: Int,
        accumulator: SyncAccumulator
    ): ExternalMediaEntity {
        val rawId = cursor.getLongOrNull(columns.idIdx)
        val playlistIdStr = rawId?.toString() ?: "row_$rowIndex"
        val title = firstNonBlank(
            cursor.getStringOrNull(columns.playlistIdx),
            cursor.getStringOrNull(columns.nameIdx),
            cursor.getStringOrNull(columns.titleIdx)
        ) ?: DEFAULT_PLAYLIST_TITLE
        val fallbackCount = cursor.getIntOrNull(columns.numFilesIdx)
            ?: cursor.getIntOrNull(columns.trackCountIdx)
            ?: 0
        val memberTrackCount = countPlaylistEntries(playlistIdStr, fallbackCount)
        val externalId = "playlist_$playlistIdStr"
        val existing = accumulator.existingByExternalId[externalId]
        val trackWord = if (memberTrackCount == 1) "track" else "tracks"

        return ExternalMediaEntity(
            id = existing?.id ?: 0L,
            providerId = providerId,
            externalId = externalId,
            mediaItemId = existing?.mediaItemId,
            title = title,
            creator = null,
            series = null,
            mediaType = MEDIA_TYPE_PLAYLIST,
            uri = "$PLAYLISTS_URI_STRING/$playlistIdStr",
            summary = "$memberTrackCount $trackWord",
            progress = existing?.progress ?: 0f,
            lastSyncedAt = accumulator.syncTimestamp,
            extraMetadata = """{"playlistId":"$playlistIdStr","trackCount":$memberTrackCount}"""
        )
    }

    private fun countPlaylistEntries(playlistId: String, fallbackCount: Int): Int {
        return try {
            val entriesUri = Uri.parse(playlistEntriesUriString(playlistId))
            val entryCursor = context.contentResolver.query(entriesUri, null, null, null, null)
            entryCursor?.use { countCursorRows(it) } ?: fallbackCount.coerceAtLeast(0)
        } catch (_: SQLiteException) {
            fallbackCount.coerceAtLeast(0)
        } catch (_: IllegalArgumentException) {
            fallbackCount.coerceAtLeast(0)
        }
    }

    private fun countCursorRows(cursor: Cursor): Int {
        val reportedCount = cursor.count
        if (reportedCount >= 0) {
            return reportedCount
        }
        var counted = 0
        while (cursor.moveToNext()) {
            counted++
        }
        return counted
    }

    private suspend fun flushPendingBatch(pendingBatch: MutableList<ExternalMediaEntity>) {
        if (pendingBatch.isEmpty()) {
            return
        }
        externalMediaEntityDao.insertEntities(pendingBatch.toList())
        pendingBatch.clear()
    }

    private suspend fun removeStaleEntities(
        existingExternalIds: Set<String>,
        syncedExternalIds: Set<String>
    ) {
        val staleIds = existingExternalIds - syncedExternalIds
        for (staleId in staleIds) {
            externalMediaEntityDao.deleteByProviderAndExternalId(providerId, staleId)
        }
    }

    private fun Cursor.getStringOrNull(columnIndex: Int): String? {
        return if (columnIndex >= 0 && !isNull(columnIndex)) getString(columnIndex) else null
    }

    private fun Cursor.getLongOrNull(columnIndex: Int): Long? {
        return if (columnIndex >= 0 && !isNull(columnIndex)) getLong(columnIndex) else null
    }

    private fun Cursor.getIntOrNull(columnIndex: Int): Int? {
        return if (columnIndex >= 0 && !isNull(columnIndex)) getInt(columnIndex) else null
    }

    private fun firstNonBlank(vararg values: String?): String? {
        return values.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    private class TrackColumns(cursor: Cursor) {
        val idIdx: Int = cursor.getColumnIndex(COL_ID)
        val titleTagIdx: Int = cursor.getColumnIndex(COL_TITLE_TAG)
        val titleIdx: Int = cursor.getColumnIndex(COL_TITLE)
        val nameIdx: Int = cursor.getColumnIndex(COL_NAME)
        val artistIdx: Int = cursor.getColumnIndex(COL_ARTIST)
        val albumIdx: Int = cursor.getColumnIndex(COL_ALBUM)
        val durationIdx: Int = cursor.getColumnIndex(COL_DURATION)
        val uriIdx: Int = cursor.getColumnIndex(COL_URI)
        val pathIdx: Int = cursor.getColumnIndex(COL_PATH)
        val folderPathIdx: Int = cursor.getColumnIndex(COL_FOLDER_PATH)
    }

    private class PlaylistColumns(cursor: Cursor) {
        val idIdx: Int = cursor.getColumnIndex(COL_ID)
        val playlistIdx: Int = cursor.getColumnIndex(COL_PLAYLIST)
        val nameIdx: Int = cursor.getColumnIndex(COL_NAME)
        val titleIdx: Int = cursor.getColumnIndex(COL_TITLE)
        val numFilesIdx: Int = cursor.getColumnIndex(COL_NUM_FILES)
        val trackCountIdx: Int = cursor.getColumnIndex(COL_TRACK_COUNT)
    }

    private class SyncAccumulator(
        val syncTimestamp: Long,
        val existingByExternalId: Map<String, ExternalMediaEntity>,
        val pendingBatch: MutableList<ExternalMediaEntity> = ArrayList(SYNC_BATCH_SIZE),
        val syncedExternalIds: MutableSet<String> = HashSet(),
        var trackCount: Int = 0,
        var playlistCount: Int = 0
    )
}

data class PowerampTrackInfo(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L
)
