package com.universalmedialibrary.workers

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.cache.MediaCacheManager
import com.universalmedialibrary.services.plex.PlexUrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Background WorkManager worker responsible for offline buffering of remote media items
 * (e.g., Jellyfin, Emby, Plex virtual URIs).
 */
class OfflineBufferingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "OfflineBufferingWorker"
        const val KEY_ITEM_ID = "ITEM_ID"
        const val TAG_OFFLINE_BUFFERING = "offline_buffering"
        private const val CONNECT_TIMEOUT_MS = 15000
        private const val READ_TIMEOUT_MS = 30000
        private const val STREAM_BUFFER_SIZE = 8192
        private const val HTTP_OK_START = 200
        private const val HTTP_OK_END = 299
        private const val INSUFFICIENT_CAPACITY_ERROR =
            "Offline buffering cancelled: Insufficient cache quota or storage below 500 MB safety limit after eviction"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val itemId = inputData.getLong(KEY_ITEM_ID, -1L)
        if (itemId == -1L) {
            return@withContext Result.failure()
        }

        val db = AppDatabase.getDatabase(applicationContext)
        val mediaItemDao = db.mediaItemDao()
        val mediaItem = mediaItemDao.getMediaItemById(itemId) ?: return@withContext Result.failure()
        val settingsRepository = SettingsRepository(applicationContext)
        val mediaCacheManager = MediaCacheManager(applicationContext, db.mediaCacheDao(), settingsRepository)
        val credentialVault = EncryptedCredentialVault(applicationContext)

        executeBuffering(
            mediaItem = mediaItem,
            mediaItemDao = mediaItemDao,
            mediaCacheManager = mediaCacheManager,
            streamRequestProvider = { buildStreamRequest(db, credentialVault, mediaItem.filePath) }
        )
    }

    internal data class ResolvedStreamRequest(
        val url: String,
        val headers: Map<String, String> = emptyMap()
    )

    private data class BufferingContext(
        val mediaItem: MediaItem,
        val mediaItemDao: MediaItemDao,
        val mediaCacheManager: MediaCacheManager
    )

    internal suspend fun executeBuffering(
        mediaItem: MediaItem,
        mediaItemDao: MediaItemDao,
        mediaCacheManager: MediaCacheManager,
        streamRequestProvider: suspend () -> ResolvedStreamRequest?
    ): Result {
        val ctx = BufferingContext(mediaItem, mediaItemDao, mediaCacheManager)
        val existingCachedFile = resolveExistingCachedFile(mediaItem, mediaCacheManager)
        if (existingCachedFile != null) {
            mediaItemDao.updateDownloadInfo(
                itemId = mediaItem.itemId,
                cachePath = existingCachedFile.absolutePath,
                status = "COMPLETED",
                progress = 1.0f
            )
            publishJobEvent(JobExecutionState.SUCCEEDED, "Media item already buffered: ${mediaItem.fileName}")
            return Result.success()
        }

        publishJobEvent(JobExecutionState.RUNNING, "Buffering ${mediaItem.fileName}...")
        mediaItemDao.updateDownloadStatus(mediaItem.itemId, "DOWNLOADING", 0.0f)

        val streamRequest = streamRequestProvider()
        return if (streamRequest == null) {
            mediaItemDao.updateDownloadStatus(mediaItem.itemId, "FAILED", 0.0f)
            publishJobEvent(JobExecutionState.FAILED, "Failed to resolve stream URL for ${mediaItem.fileName}")
            Result.failure()
        } else {
            prepareAndDownload(ctx, streamRequest)
        }
    }

    private enum class StreamAbortReason {
        CANCELLED,
        INSUFFICIENT_CAPACITY
    }

    private suspend fun prepareAndDownload(
        ctx: BufferingContext,
        streamRequest: ResolvedStreamRequest
    ): Result {
        val mediaItem = ctx.mediaItem
        val cleanUrl = PlexUrlUtils.stripAuthQueryParams(streamRequest.url)
        val cacheItem = ctx.mediaCacheManager.registerDownloadRequest(
            itemId = mediaItem.itemId,
            remoteUri = mediaItem.filePath,
            downloadUrl = cleanUrl,
            fileName = mediaItem.fileName.ifBlank { "buffer_${mediaItem.itemId}" },
            fileExtension = mediaItem.fileExtension.ifBlank { "tmp" }
        )

        val targetFile = File(cacheItem.localPath)
        val tempFile = File("${targetFile.absolutePath}.tmp")
        if (!ctx.mediaCacheManager.ensureCapacityForDownload(mediaItem.fileSize)) {
            return failBuffering(ctx, INSUFFICIENT_CAPACITY_ERROR, tempFile)
        }

        targetFile.parentFile?.mkdirs()
        return downloadToManagedCache(
            ctx = ctx,
            streamRequest = streamRequest.copy(url = cleanUrl),
            targetFile = targetFile,
            tempFile = tempFile
        )
    }

    private suspend fun resolveExistingCachedFile(
        mediaItem: MediaItem,
        mediaCacheManager: MediaCacheManager
    ): File? {
        mediaCacheManager.getCachedFile(mediaItem.itemId)?.let { return it }
        val legacyPath = mediaItem.localCachePath ?: return null
        val existing = File(legacyPath)
        return if (existing.exists() && existing.length() > 0) existing else null
    }

    private suspend fun downloadToManagedCache(
        ctx: BufferingContext,
        streamRequest: ResolvedStreamRequest,
        targetFile: File,
        tempFile: File
    ): Result {
        val mediaItem = ctx.mediaItem
        ctx.mediaCacheManager.updateDownloadState(mediaItem.itemId, DownloadState.DOWNLOADING)

        return try {
            val connection = openStreamConnection(streamRequest.url, streamRequest.headers)
            try {
                val preWriteFailure = validateConnectionAndCapacity(ctx, connection, tempFile)
                if (preWriteFailure != null) {
                    return preWriteFailure
                }

                val streamFailure = streamToTempFile(ctx, connection, tempFile, connection.contentLengthLong)
                if (streamFailure != null) {
                    return streamFailure
                }
            } finally {
                connection.disconnect()
            }

            finalizeBufferedFile(ctx, tempFile, targetFile)
        } catch (e: Exception) {
            Log.e(TAG, "Buffering error for ${mediaItem.fileName}", e)
            failBuffering(ctx, "Buffering error for ${mediaItem.fileName}: ${e.message}", tempFile)
        }
    }

    private fun openStreamConnection(
        streamUrl: String,
        headers: Map<String, String>
    ): HttpURLConnection {
        return (URL(streamUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            headers.forEach { (name, value) ->
                setRequestProperty(name, value)
            }
            connect()
        }
    }

    private suspend fun validateConnectionAndCapacity(
        ctx: BufferingContext,
        connection: HttpURLConnection,
        tempFile: File
    ): Result? {
        if (connection.responseCode !in HTTP_OK_START..HTTP_OK_END) {
            return failBuffering(ctx, "HTTP error during buffering: ${connection.responseCode}", tempFile)
        }
        val totalBytes = connection.contentLengthLong
        return if (totalBytes > 0L && !ctx.mediaCacheManager.ensureCapacityForDownload(totalBytes)) {
            failBuffering(ctx, INSUFFICIENT_CAPACITY_ERROR, tempFile)
        } else {
            null
        }
    }

    private fun validateAndMoveTempFile(tempFile: File, targetFile: File): String? {
        return when {
            !tempFile.exists() ->
                "Buffering failed: temporary file missing before finalization (${tempFile.absolutePath})"
            targetFile.exists() && !targetFile.delete() ->
                "Buffering failed: unable to replace existing target file (${targetFile.absolutePath})"
            !tempFile.renameTo(targetFile) ->
                "Buffering failed: unable to move temporary file to ${targetFile.absolutePath}"
            else -> null
        }
    }

    private suspend fun finalizeBufferedFile(
        ctx: BufferingContext,
        tempFile: File,
        targetFile: File
    ): Result {
        val finalizationError = validateAndMoveTempFile(tempFile, targetFile)
        if (finalizationError != null) {
            Log.e(TAG, finalizationError)
            return failBuffering(ctx, finalizationError, tempFile)
        }

        val finalLength = targetFile.length()
        val itemId = ctx.mediaItem.itemId
        ctx.mediaCacheManager.updateDownloadProgress(
            itemId = itemId,
            downloadedBytes = finalLength,
            fileSize = finalLength,
            state = DownloadState.CACHED
        )
        ctx.mediaItemDao.updateDownloadInfo(
            itemId = itemId,
            cachePath = targetFile.absolutePath,
            status = "COMPLETED",
            progress = 1.0f
        )
        ctx.mediaCacheManager.enforceStorageLimits()
        publishJobEvent(JobExecutionState.SUCCEEDED, "Successfully buffered ${ctx.mediaItem.fileName}")
        return Result.success()
    }

    private suspend fun streamToTempFile(
        ctx: BufferingContext,
        connection: HttpURLConnection,
        tempFile: File,
        totalBytes: Long
    ): Result? {
        val abortReason = connection.inputStream.use { input ->
            FileOutputStream(tempFile).use { output ->
                copyStreamToOutput(ctx, input, output, totalBytes)
            }
        }
        return when (abortReason) {
            StreamAbortReason.CANCELLED -> {
                cleanupTempFile(tempFile)
                val itemId = ctx.mediaItem.itemId
                ctx.mediaCacheManager.updateDownloadState(itemId, DownloadState.CANCELLED)
                ctx.mediaItemDao.updateDownloadStatus(itemId, "CANCELLED", 0.0f)
                Result.failure()
            }
            StreamAbortReason.INSUFFICIENT_CAPACITY -> {
                failBuffering(ctx, INSUFFICIENT_CAPACITY_ERROR, tempFile)
            }
            null -> null
        }
    }

    private suspend fun copyStreamToOutput(
        ctx: BufferingContext,
        input: java.io.InputStream,
        output: FileOutputStream,
        totalBytes: Long
    ): StreamAbortReason? {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var bytesRead: Int
        var totalRead = 0L

        while (input.read(buffer).also { bytesRead = it } != -1) {
            if (isStopped) {
                return StreamAbortReason.CANCELLED
            }
            output.write(buffer, 0, bytesRead)
            totalRead += bytesRead

            if (!hasCapacityDuringStream(ctx.mediaCacheManager, totalBytes, totalRead)) {
                return StreamAbortReason.INSUFFICIENT_CAPACITY
            }

            reportBufferingProgress(ctx, totalRead, totalBytes)
        }
        return null
    }

    private suspend fun hasCapacityDuringStream(
        mediaCacheManager: MediaCacheManager,
        totalBytes: Long,
        totalRead: Long
    ): Boolean {
        if (mediaCacheManager.isStorageSpaceAvailable()) {
            return true
        }
        val remainingBytes = if (totalBytes > totalRead) totalBytes - totalRead else 0L
        return mediaCacheManager.ensureCapacityForDownload(remainingBytes)
    }

    private suspend fun reportBufferingProgress(
        ctx: BufferingContext,
        totalRead: Long,
        totalBytes: Long
    ) {
        val itemId = ctx.mediaItem.itemId
        ctx.mediaCacheManager.updateDownloadProgress(
            itemId = itemId,
            downloadedBytes = totalRead,
            fileSize = if (totalBytes > 0L) totalBytes else totalRead,
            state = DownloadState.DOWNLOADING
        )
        if (totalBytes > 0L) {
            val progress = (totalRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            ctx.mediaItemDao.updateDownloadStatus(itemId, "DOWNLOADING", progress)
            JobStatusBus.publish(
                JobStatusEvent(
                    contractType = JobContractType.OFFLINE_MEDIA_BUFFERING,
                    state = JobExecutionState.PROGRESS,
                    jobId = id.toString(),
                    progress = (progress * 100).toInt(),
                    total = 100,
                    message = "Buffering ${ctx.mediaItem.fileName} (${(progress * 100).toInt()}%)"
                )
            )
        }
    }

    private fun cleanupTempFile(tempFile: File?) {
        if (tempFile != null && tempFile.exists()) {
            tempFile.delete()
        }
    }

    private suspend fun failBuffering(
        ctx: BufferingContext,
        message: String,
        tempFile: File? = null
    ): Result {
        cleanupTempFile(tempFile)
        ctx.mediaCacheManager.updateDownloadState(ctx.mediaItem.itemId, DownloadState.FAILED, message)
        ctx.mediaItemDao.updateDownloadStatus(ctx.mediaItem.itemId, "FAILED", 0.0f)
        publishJobEvent(JobExecutionState.FAILED, message)
        return Result.failure()
    }

    private fun publishJobEvent(state: JobExecutionState, message: String) {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.OFFLINE_MEDIA_BUFFERING,
                state = state,
                jobId = id.toString(),
                message = message
            )
        )
    }

    internal suspend fun buildStreamRequest(
        db: AppDatabase,
        credentialVault: EncryptedCredentialVault,
        filePath: String
    ): ResolvedStreamRequest? {
        val uri = Uri.parse(filePath) ?: return null
        val scheme = uri.scheme
        val host = uri.host
        val firstSegment = uri.pathSegments?.firstOrNull()
        return when {
            scheme == null || host == null -> null
            scheme == "jellyfin" -> buildJellyfinStreamRequest(db, credentialVault, host, firstSegment)
            scheme == "emby" -> buildEmbyStreamRequest(db, credentialVault, host, firstSegment)
            scheme == "plex" -> buildPlexStreamRequest(db, credentialVault, host, firstSegment)
            scheme == "http" || scheme == "https" -> ResolvedStreamRequest(
                url = PlexUrlUtils.stripAuthQueryParams(filePath)
            )
            else -> null
        }
    }

    private suspend fun buildJellyfinStreamRequest(
        db: AppDatabase,
        credentialVault: EncryptedCredentialVault,
        host: String,
        itemId: String?
    ): ResolvedStreamRequest? {
        val serverId = host.toLongOrNull() ?: return null
        val server = if (itemId != null) db.jellyfinServerDao().getById(serverId) else null
        return server?.let {
            val token = credentialVault.getJellyfinApiKey(serverId)?.takeIf { t -> t.isNotBlank() }
                ?: it.apiKey.orEmpty()
            ResolvedStreamRequest(
                url = "${it.url}/Items/$itemId/Download",
                headers = embyStyleHeaders(token)
            )
        }
    }

    private suspend fun buildEmbyStreamRequest(
        db: AppDatabase,
        credentialVault: EncryptedCredentialVault,
        host: String,
        itemId: String?
    ): ResolvedStreamRequest? {
        val serverId = host.toLongOrNull() ?: return null
        val server = if (itemId != null) db.embyServerDao().getById(serverId) else null
        return server?.let {
            val token = credentialVault.getEmbyApiKey(serverId)?.takeIf { t -> t.isNotBlank() }
                ?: it.apiKey.orEmpty()
            ResolvedStreamRequest(
                url = "${it.url}/Items/$itemId/Download",
                headers = embyStyleHeaders(token)
            )
        }
    }

    private suspend fun buildPlexStreamRequest(
        db: AppDatabase,
        credentialVault: EncryptedCredentialVault,
        machineId: String,
        ratingKey: String?
    ): ResolvedStreamRequest? {
        val server = if (ratingKey != null) {
            db.plexServerDao().getServerByMachineId(machineId) ?: db.plexServerDao().getFirstActiveServer()
        } else {
            null
        }
        return server?.let {
            val token = credentialVault.getPlexToken(it.serverId)?.takeIf { t -> t.isNotBlank() }
                ?: it.token
            val headers = if (token.isNotBlank()) mapOf("X-Plex-Token" to token) else emptyMap()
            ResolvedStreamRequest(
                url = PlexUrlUtils.buildMediaStreamPartUrl(it, ratingKey!!),
                headers = headers
            )
        }
    }

    private fun embyStyleHeaders(token: String): Map<String, String> {
        return if (token.isNotBlank()) {
            mapOf("X-Emby-Token" to token, "X-MediaBrowser-Token" to token)
        } else {
            emptyMap()
        }
    }
}
