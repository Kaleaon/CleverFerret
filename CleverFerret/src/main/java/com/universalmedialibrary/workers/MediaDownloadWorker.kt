package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.services.cache.MediaCacheManager
import com.universalmedialibrary.services.cache.RemoteDownloadAuthHeaderResolver
import com.universalmedialibrary.services.plex.PlexUrlUtils
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Background worker that handles streaming and downloading media files into the media cache.
 */
@HiltWorker
class MediaDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val mediaCacheManager: MediaCacheManager,
    private val mediaItemDao: MediaItemDao,
    private val okHttpClient: OkHttpClient,
    private val authHeaderResolver: RemoteDownloadAuthHeaderResolver
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "MediaDownloadWorker"
        const val KEY_ITEM_ID = "item_id"
        const val KEY_REMOTE_URI = "remote_uri"
        const val KEY_DOWNLOAD_URL = "download_url"
        const val KEY_LOCAL_PATH = "local_path"
        const val KEY_ESTIMATED_BYTES = "estimated_bytes"
        private const val PREAMBLE_SAMPLE_SIZE = 512L
        private const val STREAM_BUFFER_SIZE = 8192
        private const val INSUFFICIENT_CAPACITY_ERROR =
            "Download cancelled: Insufficient cache quota or storage below 500 MB safety limit after eviction"

        internal fun isXmlOrHtmlContentType(contentType: String): Boolean {
            val lower = contentType.lowercase()
            val xmlHtmlTypes = listOf("text/xml", "application/xml", "text/html", "application/xhtml+xml")
            return xmlHtmlTypes.any { lower.contains(it) }
        }

        private fun readFilePrefix(file: File): ByteArray {
            val bytesToRead = file.length().coerceAtMost(PREAMBLE_SAMPLE_SIZE).toInt()
            val buffer = ByteArray(bytesToRead)
            file.inputStream().use { input ->
                input.read(buffer, 0, bytesToRead)
            }
            return buffer
        }

        internal fun isNonMediaPayload(file: File): Boolean {
            if (!file.exists() || file.length() == 0L) return false
            return try {
                val buffer = readFilePrefix(file)
                val preamble = String(buffer, java.nio.charset.StandardCharsets.UTF_8).trimStart().lowercase()
                val nonMediaPrefixes = listOf("<?xml", "<!doctype", "<html", "<mediacontainer", "<rss", "<error")
                nonMediaPrefixes.any { preamble.startsWith(it) }
            } catch (_: java.io.IOException) {
                false
            }
        }
    }

    override suspend fun doWork(): Result {
        val itemId = inputData.getLong(KEY_ITEM_ID, -1L)
        val remoteUri = inputData.getString(KEY_REMOTE_URI) ?: ""
        val downloadUrl = inputData.getString(KEY_DOWNLOAD_URL) ?: ""
        val localPath = inputData.getString(KEY_LOCAL_PATH) ?: ""
        val estimatedBytes = inputData.getLong(KEY_ESTIMATED_BYTES, 0L)

        if (itemId == -1L || downloadUrl.isBlank() || localPath.isBlank()) {
            Log.e(TAG, "Invalid work inputs for download item $itemId")
            return Result.failure()
        }

        val targetFile = File(localPath)
        val tempFile = File("${localPath}.tmp")

        // Proactive pre-download capacity and LRU eviction check
        if (!mediaCacheManager.ensureCapacityForDownload(estimatedBytes)) {
            Log.w(TAG, INSUFFICIENT_CAPACITY_ERROR)
            return failDownload(itemId, INSUFFICIENT_CAPACITY_ERROR, tempFile)
        }

        mediaCacheManager.updateDownloadState(itemId, DownloadState.DOWNLOADING)

        targetFile.parentFile?.mkdirs()

        return try {
            val cleanUrl = PlexUrlUtils.stripAuthQueryParams(downloadUrl)
            val authHeaders = authHeaderResolver.resolveHeadersForRemoteUri(remoteUri)
            val requestBuilder = Request.Builder().url(cleanUrl)
            authHeaders.forEach { (name, value) ->
                requestBuilder.header(name, value)
            }
            val request = requestBuilder.build()

            val streamFailure = okHttpClient.newCall(request).execute().use { response ->
                processDownloadResponse(itemId, cleanUrl, response, tempFile)
            }
            if (streamFailure != null) {
                return streamFailure
            }

            finalizeDownloadedFile(itemId, tempFile, targetFile)
        } catch (e: Exception) {
            val sanitizedMsg = PlexUrlUtils.sanitizeUrl(e.message ?: "Unknown download error")
            Log.e(TAG, "Error downloading media item $itemId: $sanitizedMsg", Exception(sanitizedMsg))
            failDownload(itemId, sanitizedMsg, tempFile)
        }
    }

    private suspend fun finalizeDownloadedFile(
        itemId: Long,
        tempFile: File,
        targetFile: File
    ): Result {
        val finalizationError = validateAndMoveTempFile(tempFile, targetFile)
        if (finalizationError != null) {
            Log.e(TAG, finalizationError)
            return failDownload(itemId, finalizationError, tempFile)
        }

        val finalLength = targetFile.length()
        mediaCacheManager.updateDownloadProgress(
            itemId = itemId,
            downloadedBytes = finalLength,
            fileSize = finalLength,
            state = DownloadState.CACHED
        )

        // Transition MediaItem to available status
        mediaItemDao.updateAvailableStatus(itemId, true)

        // Trigger post-download LRU cache eviction safety net
        mediaCacheManager.enforceStorageLimits()

        Log.i(TAG, "Successfully downloaded item $itemId to ${targetFile.absolutePath}")
        return Result.success(workDataOf("localPath" to targetFile.absolutePath))
    }

    private fun validateAndMoveTempFile(tempFile: File, targetFile: File): String? {
        return when {
            !tempFile.exists() ->
                "Download failed: temporary file missing before finalization (${tempFile.absolutePath})"
            isNonMediaPayload(tempFile) ->
                "Download rejected: payload contains non-media XML/HTML signature"
            targetFile.exists() && !targetFile.delete() ->
                "Download failed: unable to replace existing target file (${targetFile.absolutePath})"
            !tempFile.renameTo(targetFile) ->
                "Download failed: unable to move temporary file to ${targetFile.absolutePath}"
            else -> null
        }
    }

    private suspend fun processDownloadResponse(
        itemId: Long,
        downloadUrl: String,
        response: okhttp3.Response,
        tempFile: File
    ): Result? {
        val headerError = validateDownloadResponseHeaders(response)
        if (headerError != null) {
            Log.e(TAG, headerError)
            return failDownload(itemId, headerError, tempFile)
        }

        val sanitizedUrl = PlexUrlUtils.sanitizeUrl(downloadUrl)
        val body = response.body ?: throw IOException("Empty response body from $sanitizedUrl")
        val contentLength = body.contentLength()

        // Confirm capacity with exact Content-Length before writing any bytes to disk
        if (contentLength > 0L && !mediaCacheManager.ensureCapacityForDownload(contentLength)) {
            Log.w(TAG, INSUFFICIENT_CAPACITY_ERROR)
            return failDownload(itemId, INSUFFICIENT_CAPACITY_ERROR, tempFile)
        }

        return writeResponseToTempFile(itemId, body, contentLength, tempFile)
    }

    private fun validateDownloadResponseHeaders(response: okhttp3.Response): String? {
        if (!response.isSuccessful) {
            return "HTTP error during download: ${response.code}"
        }
        val contentType = response.header("Content-Type")?.lowercase() ?: ""
        return if (isXmlOrHtmlContentType(contentType)) {
            "Download rejected: non-media Content-Type ($contentType)"
        } else {
            null
        }
    }

    private suspend fun writeResponseToTempFile(
        itemId: Long,
        body: okhttp3.ResponseBody,
        contentLength: Long,
        tempFile: File
    ): Result? {
        val streamError = body.byteStream().use { input ->
            FileOutputStream(tempFile).use { output ->
                copyStreamToOutput(itemId, input, output, contentLength)
            }
        }
        return streamError?.let { errorMsg ->
            failDownload(itemId, errorMsg, tempFile)
        }
    }

    private suspend fun copyStreamToOutput(
        itemId: Long,
        input: java.io.InputStream,
        output: FileOutputStream,
        contentLength: Long
    ): String? {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var bytesRead: Int
        var totalRead = 0L

        while (input.read(buffer).also { bytesRead = it } != -1) {
            output.write(buffer, 0, bytesRead)
            totalRead += bytesRead

            if (!hasCapacityDuringStream(contentLength, totalRead)) {
                return "Download aborted: Disk space dropped below 500 MB safety limit"
            }

            mediaCacheManager.updateDownloadProgress(
                itemId = itemId,
                downloadedBytes = totalRead,
                fileSize = if (contentLength > 0) contentLength else totalRead,
                state = DownloadState.DOWNLOADING
            )
        }
        return null
    }

    private suspend fun hasCapacityDuringStream(contentLength: Long, totalRead: Long): Boolean {
        if (mediaCacheManager.isStorageSpaceAvailable()) {
            return true
        }
        val remainingBytes = if (contentLength > totalRead) contentLength - totalRead else 0L
        return mediaCacheManager.ensureCapacityForDownload(remainingBytes)
    }

    private fun cleanupTempFile(tempFile: File?) {
        if (tempFile != null && tempFile.exists()) {
            tempFile.delete()
        }
    }

    private suspend fun failDownload(itemId: Long, errorMsg: String, tempFile: File? = null): Result {
        cleanupTempFile(tempFile)
        mediaCacheManager.updateDownloadState(itemId, DownloadState.FAILED, errorMsg)
        return Result.failure(workDataOf("error" to errorMsg))
    }
}
