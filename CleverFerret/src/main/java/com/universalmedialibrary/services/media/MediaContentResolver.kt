package com.universalmedialibrary.services.media

import android.content.Context
import android.net.Uri
import android.util.Log
import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.cache.CacheManager
import com.universalmedialibrary.services.cache.MediaCacheManager
import com.universalmedialibrary.services.network.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

sealed class ResolvedContent {
    data class LocalFile(val file: File, val mimeType: String? = null) : ResolvedContent()
    data class StreamUrl(val url: String, val headers: Map<String, String> = emptyMap(), val mimeType: String? = null) : ResolvedContent()
    data class OfflineUnbuffered(val virtualUri: String, val message: String) : ResolvedContent()
    data class Error(val message: String) : ResolvedContent()
}

interface MediaContentResolver {
    suspend fun resolve(mediaItem: MediaItem): ResolvedContent
    suspend fun resolvePath(filePath: String): ResolvedContent
    suspend fun isLocallyAvailable(mediaItem: MediaItem): Boolean
    suspend fun isLocallyAvailable(filePath: String): Boolean
    fun isVirtualUri(path: String): Boolean
    suspend fun downloadToTempFile(mediaItem: MediaItem, streamUrl: String): File?
}

@Singleton
class MediaContentResolverImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaItemDao: MediaItemDao,
    private val jellyfinServerDao: JellyfinServerDao,
    private val embyServerDao: EmbyServerDao,
    private val plexServerDao: PlexServerDao,
    private val cacheManager: CacheManager,
    private val networkMonitor: NetworkMonitor,
    private val mediaCacheManager: MediaCacheManager
) : MediaContentResolver {

    companion object {
        private const val TAG = "MediaContentResolver"
        private const val CONNECT_TIMEOUT_MS = 15000
        private const val READ_TIMEOUT_MS = 30000
        private const val HTTP_OK_START = 200
        private const val HTTP_OK_END = 299
        private const val STREAM_BUFFER_SIZE = 8192
    }

    override fun isVirtualUri(path: String): Boolean {
        return path.startsWith("jellyfin://") ||
                path.startsWith("emby://") ||
                path.startsWith("plex://")
    }

    override suspend fun isLocallyAvailable(mediaItem: MediaItem): Boolean {
        return resolve(mediaItem) is ResolvedContent.LocalFile
    }

    override suspend fun isLocallyAvailable(filePath: String): Boolean {
        return resolvePath(filePath) is ResolvedContent.LocalFile
    }

    override suspend fun resolve(mediaItem: MediaItem): ResolvedContent = withContext(Dispatchers.IO) {
        // 1. Check if localCachePath is set and file exists
        mediaItem.localCachePath?.let { cachePath ->
            val cacheFile = File(cachePath)
            if (cacheFile.exists() && cacheFile.length() > 0) {
                return@withContext ResolvedContent.LocalFile(cacheFile, mediaItem.mimeType)
            }
        }

        // 2. Check MediaCacheManager for mediaItem.itemId
        mediaCacheManager.getCachedFile(mediaItem.itemId)?.let { cachedFile ->
            if (cachedFile.exists() && cachedFile.length() > 0) {
                if (mediaItem.localCachePath != cachedFile.absolutePath) {
                    mediaItemDao.updateDownloadInfo(
                        itemId = mediaItem.itemId,
                        cachePath = cachedFile.absolutePath,
                        status = "COMPLETED",
                        progress = 1.0f
                    )
                }
                return@withContext ResolvedContent.LocalFile(cachedFile, mediaItem.mimeType)
            }
        }

        // 3. Resolve by path
        resolvePathInternal(mediaItem.filePath, mediaItem)
    }

    override suspend fun resolvePath(filePath: String): ResolvedContent = withContext(Dispatchers.IO) {
        val mediaItem = mediaItemDao.getItemByPathOrCachePath(filePath)
        if (mediaItem != null) {
            resolve(mediaItem)
        } else {
            resolvePathInternal(filePath, null)
        }
    }

    private suspend fun resolvePathInternal(path: String, mediaItem: MediaItem?): ResolvedContent {
        // Check if path is virtual scheme
        if (isVirtualUri(path)) {
            // Check MediaCacheManager by remoteUri or itemId
            val cachedFromManager = mediaCacheManager.getCachedFileForUri(path)
                ?: mediaItem?.itemId?.let { mediaCacheManager.getCachedFile(it) }

            if (cachedFromManager != null && cachedFromManager.exists() && cachedFromManager.length() > 0) {
                if (mediaItem != null && mediaItem.localCachePath != cachedFromManager.absolutePath) {
                    mediaItemDao.updateDownloadInfo(
                        itemId = mediaItem.itemId,
                        cachePath = cachedFromManager.absolutePath,
                        status = "COMPLETED",
                        progress = 1.0f
                    )
                }
                return ResolvedContent.LocalFile(cachedFromManager, mediaItem?.mimeType)
            }

            // Check legacy buffer directory in CacheManager
            val bufferedFile = getBufferedFileForUri(path)
            if (bufferedFile != null && bufferedFile.exists() && bufferedFile.length() > 0) {
                if (mediaItem != null && mediaItem.localCachePath != bufferedFile.absolutePath) {
                    mediaItemDao.updateDownloadInfo(
                        itemId = mediaItem.itemId,
                        cachePath = bufferedFile.absolutePath,
                        status = "COMPLETED",
                        progress = 1.0f
                    )
                }
                return ResolvedContent.LocalFile(bufferedFile, mediaItem?.mimeType)
            }

            // Remote virtual item is unbuffered. Check network connectivity.
            if (!networkMonitor.isOnline()) {
                val name = mediaItem?.fileName ?: path.substringAfterLast('/')
                return ResolvedContent.OfflineUnbuffered(
                    virtualUri = path,
                    message = "Item '$name' is not cached locally and the device is offline. Connect to an unmetered network to buffer or stream this item."
                )
            }

            // Online: Resolve stream URL and headers from remote server configuration
            val (streamUrl, headers) = buildStreamUrlAndHeadersForVirtualUri(path)
                ?: return ResolvedContent.Error("Unable to resolve server configuration or credentials for virtual URI '$path'")

            mediaCacheManager.ensureCapacityForDownload(0L)
            return ResolvedContent.StreamUrl(streamUrl, headers = headers, mimeType = mediaItem?.mimeType)
        }

        // Standard HTTP / HTTPS URL
        if (path.startsWith("http://") || path.startsWith("https://")) {
            val cachedFromManager = mediaCacheManager.getCachedFileForUri(path)
                ?: mediaItem?.itemId?.let { mediaCacheManager.getCachedFile(it) }

            if (cachedFromManager != null && cachedFromManager.exists() && cachedFromManager.length() > 0) {
                if (mediaItem != null && mediaItem.localCachePath != cachedFromManager.absolutePath) {
                    mediaItemDao.updateDownloadInfo(
                        itemId = mediaItem.itemId,
                        cachePath = cachedFromManager.absolutePath,
                        status = "COMPLETED",
                        progress = 1.0f
                    )
                }
                return ResolvedContent.LocalFile(cachedFromManager, mediaItem?.mimeType)
            }

            if (!networkMonitor.isOnline()) {
                val name = mediaItem?.fileName ?: path.substringAfterLast('/')
                return ResolvedContent.OfflineUnbuffered(
                    virtualUri = path,
                    message = "Item '$name' is not cached locally and the device is offline. Connect to a network to stream this item."
                )
            }

            mediaCacheManager.ensureCapacityForDownload(0L)
            return ResolvedContent.StreamUrl(path, mimeType = mediaItem?.mimeType)
        }

        // Local filesystem path
        val localFile = File(path)
        if (localFile.exists()) {
            return ResolvedContent.LocalFile(localFile, mediaItem?.mimeType)
        }

        return ResolvedContent.Error("File not found at path: $path")
    }

    private suspend fun getBufferedFileForUri(virtualUri: String): File? {
        val cacheDir = cacheManager.getCacheDirectory()
        val bufferDir = File(cacheDir, "buffered").apply { if (!exists()) mkdirs() }
        val uriHash = virtualUri.hashCode().toString()

        // Check if any file starting with uriHash exists in buffered directory
        val matches = bufferDir.listFiles { _, name -> name.startsWith("buffer_$uriHash") }
        return matches?.firstOrNull()
    }

    private suspend fun buildStreamUrlAndHeadersForVirtualUri(virtualUri: String): Pair<String, Map<String, String>>? {
        val uri = Uri.parse(virtualUri) ?: return null
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        val pathSegments = uri.pathSegments ?: emptyList()

        return when (scheme) {
            "jellyfin" -> {
                val serverId = host.toLongOrNull() ?: return null
                val itemId = pathSegments.firstOrNull() ?: return null
                val server = jellyfinServerDao.getById(serverId) ?: return null
                val apiKey = server.apiKey ?: ""
                val url = "${server.url}/Items/$itemId/Download"
                val headers = mapOf(
                    "X-Emby-Token" to apiKey,
                    "X-MediaBrowser-Token" to apiKey
                )
                Pair(url, headers)
            }
            "emby" -> {
                val serverId = host.toLongOrNull() ?: return null
                val itemId = pathSegments.firstOrNull() ?: return null
                val server = embyServerDao.getById(serverId) ?: return null
                val apiKey = server.apiKey ?: ""
                val url = "${server.url}/Items/$itemId/Download"
                val headers = mapOf(
                    "X-Emby-Token" to apiKey,
                    "X-MediaBrowser-Token" to apiKey
                )
                Pair(url, headers)
            }
            "plex" -> {
                val machineId = host
                val ratingKey = pathSegments.firstOrNull() ?: return null
                val server = plexServerDao.getServerByMachineId(machineId)
                    ?: plexServerDao.getFirstActiveServer()
                    ?: return null
                val token = server.token ?: ""
                val url = "${server.url}/library/parts/$ratingKey/file"
                val headers = mapOf(
                    "X-Plex-Token" to token
                )
                Pair(url, headers)
            }
            else -> null
        }
    }

    override suspend fun downloadToTempFile(mediaItem: MediaItem, streamUrl: String): File? = withContext(Dispatchers.IO) {
        mediaCacheManager.getCachedFile(mediaItem.itemId)?.let { cachedFile ->
            return@withContext cachedFile
        }

        val cleanStreamUrl = com.universalmedialibrary.services.plex.PlexUrlUtils.stripAuthQueryParams(streamUrl)
        val authHeaders = buildStreamUrlAndHeadersForVirtualUri(mediaItem.filePath)?.second.orEmpty()
        val cacheItem = mediaCacheManager.registerDownloadRequest(
            itemId = mediaItem.itemId,
            remoteUri = mediaItem.filePath,
            downloadUrl = cleanStreamUrl,
            fileName = mediaItem.fileName.ifBlank { "stream_${mediaItem.itemId}" },
            fileExtension = mediaItem.fileExtension.ifBlank { "tmp" }
        )

        if (!mediaCacheManager.ensureCapacityForDownload(mediaItem.fileSize)) {
            mediaCacheManager.updateDownloadState(
                mediaItem.itemId,
                DownloadState.FAILED,
                "Insufficient cache capacity for temporary stream download"
            )
            return@withContext null
        }

        val targetFile = File(cacheItem.localPath)
        targetFile.parentFile?.mkdirs()
        val tempFile = File("${targetFile.absolutePath}.tmp")
        mediaCacheManager.updateDownloadState(mediaItem.itemId, DownloadState.DOWNLOADING)

        downloadStreamToManagedFile(mediaItem, cleanStreamUrl, authHeaders, targetFile, tempFile)
    }

    private suspend fun downloadStreamToManagedFile(
        mediaItem: MediaItem,
        streamUrl: String,
        headers: Map<String, String>,
        targetFile: File,
        tempFile: File
    ): File? {
        return try {
            val connection = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                headers.forEach { (name, value) ->
                    setRequestProperty(name, value)
                }
                connect()
            }

            val validationError = validateStreamConnectionAndCapacity(connection)
            if (validationError != null) {
                mediaCacheManager.updateDownloadState(mediaItem.itemId, DownloadState.FAILED, validationError)
                return null
            }

            val copied = copyStreamRespectingStorage(connection, tempFile, connection.contentLengthLong)
            if (!copied) {
                tempFile.delete()
                mediaCacheManager.updateDownloadState(
                    mediaItem.itemId,
                    DownloadState.FAILED,
                    "Stream caching aborted: disk space dropped below 500 MB safety limit"
                )
                return null
            }

            finalizeCachedStreamFile(mediaItem.itemId, tempFile, targetFile)
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading stream to managed cache for item ${mediaItem.itemId}", e)
            if (tempFile.exists()) {
                tempFile.delete()
            }
            mediaCacheManager.updateDownloadState(
                mediaItem.itemId,
                DownloadState.FAILED,
                e.message ?: "Stream caching failed"
            )
            null
        }
    }

    private suspend fun validateStreamConnectionAndCapacity(connection: HttpURLConnection): String? {
        if (connection.responseCode !in HTTP_OK_START..HTTP_OK_END) {
            return "HTTP error during stream caching: ${connection.responseCode}"
        }
        val contentLength = connection.contentLengthLong
        return if (contentLength > 0L && !mediaCacheManager.ensureCapacityForDownload(contentLength)) {
            "Insufficient cache capacity for stream ($contentLength bytes)"
        } else {
            null
        }
    }

    private suspend fun copyStreamRespectingStorage(
        connection: HttpURLConnection,
        tempFile: File,
        contentLength: Long
    ): Boolean {
        return connection.inputStream.use { input ->
            FileOutputStream(tempFile).use { output ->
                copyBytesRespectingStorage(input, output, contentLength)
            }
        }
    }

    private suspend fun copyBytesRespectingStorage(
        input: java.io.InputStream,
        output: FileOutputStream,
        contentLength: Long
    ): Boolean {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var bytesRead: Int
        var totalRead = 0L

        while (input.read(buffer).also { bytesRead = it } != -1) {
            output.write(buffer, 0, bytesRead)
            totalRead += bytesRead
            if (!hasCapacityDuringStream(contentLength, totalRead)) {
                return false
            }
        }
        return true
    }

    private suspend fun hasCapacityDuringStream(contentLength: Long, totalRead: Long): Boolean {
        if (mediaCacheManager.isStorageSpaceAvailable()) {
            return true
        }
        val remaining = if (contentLength > totalRead) contentLength - totalRead else 0L
        return mediaCacheManager.ensureCapacityForDownload(remaining)
    }

    private suspend fun finalizeCachedStreamFile(
        itemId: Long,
        tempFile: File,
        targetFile: File
    ): File {
        if (targetFile.exists()) {
            targetFile.delete()
        }
        tempFile.renameTo(targetFile)
        val finalSize = targetFile.length()
        mediaCacheManager.updateDownloadProgress(
            itemId = itemId,
            downloadedBytes = finalSize,
            fileSize = finalSize,
            state = DownloadState.CACHED
        )
        mediaCacheManager.enforceStorageLimits()
        return targetFile
    }
}
