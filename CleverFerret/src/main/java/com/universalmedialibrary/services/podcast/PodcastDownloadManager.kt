package com.universalmedialibrary.services.podcast

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import com.universalmedialibrary.utils.FileNameSanitizer
import com.universalmedialibrary.utils.computeSha256
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Podcast Download Manager using Android DownloadManager
 * Handles episode downloads with progress tracking
 */
@Singleton
class PodcastDownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: PodcastEpisodeDao,
    private val fileNameSanitizer: FileNameSanitizer,
    private val telemetry: PodcastDownloadTelemetry
) {
    private data class QueuedDownload(
        val episodeId: Long,
        val audioUrl: String,
        val episodeTitle: String,
        val podcastTitle: String,
        val wifiOnly: Boolean = true,
        val attempt: Int = 0
    )

    private val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val pendingDownloads = ArrayDeque<QueuedDownload>()
    private val retryCounts = mutableMapOf<Long, Int>()

    // Map of download ID to episode ID
    private val activeDownloads = mutableMapOf<Long, Long>()
    private val activeEpisodes = mutableSetOf<Long>()
    private val downloadRequestMap = mutableMapOf<Long, QueuedDownload>()

    private val _downloadProgress = MutableStateFlow<Map<Long, DownloadStatus>>(emptyMap())
    val downloadProgress: StateFlow<Map<Long, DownloadStatus>> = _downloadProgress.asStateFlow()

    private val maxConcurrentDownloads = 2
    private val maxRetriesPerEpisode = 2
    private val maxDownloadedEpisodesToKeep = 250

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
            if (downloadId != -1L) {
                handleDownloadComplete(downloadId)
            }
        }
    }

    init {
        // Register receiver for download completion using ContextCompat for all API levels
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            downloadCompleteReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        scope.launch {
            reconcileDownloadedEpisodesOnStartup()
        }
    }

    /**
     * Download a podcast episode (Wi-Fi only by default)
     */
    fun downloadEpisode(
        episodeId: Long,
        audioUrl: String,
        episodeTitle: String,
        podcastTitle: String
    ): Long = downloadEpisode(
        episodeId = episodeId,
        audioUrl = audioUrl,
        episodeTitle = episodeTitle,
        podcastTitle = podcastTitle,
        wifiOnly = true
    )

    /**
     * Download a podcast episode with explicit Wi-Fi-only preference
     */
    fun downloadEpisode(
        episodeId: Long,
        audioUrl: String,
        episodeTitle: String,
        podcastTitle: String,
        wifiOnly: Boolean
    ): Long {
        val queuedDownload = QueuedDownload(
            episodeId = episodeId,
            audioUrl = audioUrl,
            episodeTitle = episodeTitle,
            podcastTitle = podcastTitle,
            wifiOnly = wifiOnly
        )
        scope.launch {
            queueMutex.withLock {
                val alreadyQueued = pendingDownloads.any { it.episodeId == episodeId }
                if (activeEpisodes.contains(episodeId) || alreadyQueued) {
                    return@withLock
                }
                pendingDownloads.addLast(queuedDownload)
                _downloadProgress.value = _downloadProgress.value +
                    (episodeId to DownloadStatus.Queued(pendingDownloads.size))
            }
            processQueue()
        }
        return -1L
    }

    private suspend fun processQueue() {
        queueMutex.withLock {
            while (activeDownloads.size < maxConcurrentDownloads && pendingDownloads.isNotEmpty()) {
                val next = pendingDownloads.removeFirst()
                startDownload(next)
            }
        }
    }

    private fun startDownload(download: QueuedDownload): Long {
        // Create download directory
        val downloadDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_PODCASTS),
            sanitizeFileName(download.podcastTitle)
        )
        downloadDir.mkdirs()

        // Generate filename
        val fileName = "${sanitizeFileName(download.episodeTitle)}.${getFileExtension(download.audioUrl)}"

        // Create download request
        val request = DownloadManager.Request(Uri.parse(download.audioUrl))
            .setTitle(download.episodeTitle)
            .setDescription("Downloading from ${download.podcastTitle}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(
                context,
                Environment.DIRECTORY_PODCASTS,
                "${sanitizeFileName(download.podcastTitle)}/$fileName"
            )
            .setAllowedOverMetered(!download.wifiOnly)
            .setAllowedOverRoaming(false)

        // Enqueue download
        val downloadId = downloadManager.enqueue(request)

        // Track download
        activeDownloads[downloadId] = download.episodeId
        activeEpisodes.add(download.episodeId)
        downloadRequestMap[downloadId] = download
        _downloadProgress.value = _downloadProgress.value + (download.episodeId to DownloadStatus.Downloading(0f))

        // Start progress monitoring
        monitorDownload(downloadId, download.episodeId)

        return downloadId
    }

    /**
     * Cancel a download
     */
    fun cancelDownload(episodeId: Long) {
        val iterator = pendingDownloads.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().episodeId == episodeId) {
                iterator.remove()
            }
        }
        activeDownloads.entries.find { it.value == episodeId }?.key?.let { downloadId ->
            downloadManager.remove(downloadId)
            activeDownloads.remove(downloadId)
            activeEpisodes.remove(episodeId)
            downloadRequestMap.remove(downloadId)
            _downloadProgress.value = _downloadProgress.value - episodeId
        }
    }

    fun retryDownload(
        episodeId: Long,
        audioUrl: String,
        episodeTitle: String,
        podcastTitle: String
    ) {
        cancelDownload(episodeId)
        retryCounts.remove(episodeId)
        downloadEpisode(
            episodeId = episodeId,
            audioUrl = audioUrl,
            episodeTitle = episodeTitle,
            podcastTitle = podcastTitle
        )
    }

    /**
     * Get download status
     */
    fun getDownloadStatus(episodeId: Long): DownloadStatus {
        return _downloadProgress.value[episodeId] ?: DownloadStatus.NotDownloaded
    }

    private fun monitorDownload(downloadId: Long, episodeId: Long) {
        scope.launch {
            var isComplete = false

            while (!isComplete && activeDownloads.containsKey(downloadId)) {
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor = downloadManager.query(query)
                
                try {
                    if (cursor.moveToFirst()) {
                        val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        val bytesDownloadedIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        val bytesTotalIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)

                        val status = cursor.getInt(statusIndex)
                        val bytesDownloaded = cursor.getLong(bytesDownloadedIndex)
                        val bytesTotal = cursor.getLong(bytesTotalIndex)

                        val progress = if (bytesTotal > 0) {
                            bytesDownloaded.toFloat() / bytesTotal.toFloat()
                        } else {
                            0f
                        }

                        when (status) {
                            DownloadManager.STATUS_RUNNING -> {
                                _downloadProgress.value = _downloadProgress.value +
                                    (episodeId to DownloadStatus.Downloading(progress))
                            }
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                isComplete = true
                                _downloadProgress.value = _downloadProgress.value +
                                    (episodeId to DownloadStatus.Completed)
                                retryCounts.remove(episodeId)
                            }
                            DownloadManager.STATUS_FAILED -> {
                                isComplete = true
                                val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                                val localUri = if (uriIndex >= 0) cursor.getString(uriIndex) else null
                                scheduleRetryOrFail(downloadId, episodeId, localUri)
                            }
                        }
                    }
                } finally {
                    cursor.close()
                }

                if (!isComplete) {
                    kotlinx.coroutines.delay(1000) // Update every second
                }
            }
            queueMutex.withLock {
                activeDownloads.remove(downloadId)
                activeEpisodes.remove(episodeId)
                downloadRequestMap.remove(downloadId)
            }
            processQueue()
        }
    }

    internal suspend fun registerActiveDownloadForTest(
        downloadId: Long,
        episodeId: Long,
        episodeTitle: String,
        podcastTitle: String,
        initialRetryCount: Int = 0
    ) {
        queueMutex.withLock {
            activeDownloads[downloadId] = episodeId
            activeEpisodes.add(episodeId)
            downloadRequestMap[downloadId] = QueuedDownload(
                episodeId = episodeId,
                audioUrl = "https://example.com/episode.mp3",
                episodeTitle = episodeTitle,
                podcastTitle = podcastTitle,
                attempt = initialRetryCount
            )
            if (initialRetryCount > 0) {
                retryCounts[episodeId] = initialRetryCount
            }
        }
    }

    internal suspend fun scheduleRetryOrFail(
        downloadId: Long,
        episodeId: Long,
        localUri: String? = null
    ) {
        val download = queueMutex.withLock {
            downloadRequestMap[downloadId]
        }
        removeDownloadTask(downloadId)

        if (download == null) {
            deletePartialFiles(downloadId, localUri, download = null)
            _downloadProgress.value = _downloadProgress.value +
                (episodeId to DownloadStatus.Failed("Download failed"))
            return
        }

        val nextAttempt = (retryCounts[episodeId] ?: 0) + 1
        if (nextAttempt <= maxRetriesPerEpisode) {
            deletePartialFiles(downloadId, localUri, download)
            retryCounts[episodeId] = nextAttempt
            queueMutex.withLock {
                pendingDownloads.addFirst(download.copy(attempt = nextAttempt))
                _downloadProgress.value = _downloadProgress.value +
                    (episodeId to DownloadStatus.Retrying(nextAttempt, maxRetriesPerEpisode))
            }
        } else {
            deletePartialFiles(downloadId, localUri, download)
            retryCounts.remove(episodeId)
            _downloadProgress.value = _downloadProgress.value +
                (episodeId to DownloadStatus.Failed("Download failed after $maxRetriesPerEpisode retries"))
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun removeDownloadTask(downloadId: Long) {
        try {
            downloadManager.remove(downloadId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove failed podcast download $downloadId from DownloadManager", e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deletePartialFiles(downloadId: Long, localUri: String?, download: QueuedDownload?) {
        val candidates = buildList {
            resolveLocalFilePath(localUri)?.let { add(File(it)) }
            download?.let { buildDestinationFile(it) }?.let { add(it) }
        }.distinctBy { it.absolutePath }

        candidates.forEach { file ->
            try {
                if (file.exists() && !file.delete()) {
                    Log.w(TAG, "Unable to delete partial podcast file for download $downloadId: ${file.absolutePath}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error deleting partial podcast file for download $downloadId: ${file.absolutePath}", e)
            }
        }
    }

    private fun buildDestinationFile(download: QueuedDownload): File? {
        val podcastsDir = context.getExternalFilesDir(Environment.DIRECTORY_PODCASTS) ?: return null
        val downloadDir = File(podcastsDir, sanitizeFileName(download.podcastTitle))
        val fileName = "${sanitizeFileName(download.episodeTitle)}.${getFileExtension(download.audioUrl)}"
        return File(downloadDir, fileName)
    }

    private fun handleDownloadComplete(downloadId: Long) {
        scope.launch {
            processDownloadComplete(downloadId)
        }
    }

    internal suspend fun processDownloadComplete(downloadId: Long) {
        val episodeId = queueMutex.withLock { activeDownloads[downloadId] } ?: return

        val query = DownloadManager.Query().setFilterById(downloadId)
        val cursor = downloadManager.query(query)

        try {
            if (cursor == null || !cursor.moveToFirst()) {
                scheduleRetryOrFail(downloadId, episodeId, localUri = null)
            } else {
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val status = if (statusIndex >= 0) cursor.getInt(statusIndex) else DownloadManager.STATUS_FAILED
                val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                val localUri = if (uriIndex >= 0) cursor.getString(uriIndex) else null

                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    persistEpisodeCompletion(episodeId, localUri)
                    cleanupStorageIfNeeded()
                } else {
                    scheduleRetryOrFail(downloadId, episodeId, localUri)
                }
            }
        } finally {
            cursor?.close()
            queueMutex.withLock {
                activeDownloads.remove(downloadId)
                activeEpisodes.remove(episodeId)
                downloadRequestMap.remove(downloadId)
            }
            processQueue()
        }
    }

    internal suspend fun persistEpisodeCompletion(episodeId: Long, localUri: String?) {
        val resolvedFilePath = resolveLocalFilePath(localUri)
        if (resolvedFilePath.isNullOrBlank()) {
            _downloadProgress.value = _downloadProgress.value +
                (episodeId to DownloadStatus.Failed("Download completed but file path was unavailable"))
            return
        }
        val file = File(resolvedFilePath)
        if (!file.exists()) {
            _downloadProgress.value = _downloadProgress.value +
                (episodeId to DownloadStatus.Failed("Download completed but file is missing"))
            telemetry.recordMissingFileMismatch(episodeId, resolvedFilePath)
            return
        }
        val checksum = computeSha256(file)
        val fileSize = file.length()
        episodeDao.markDownloadCompletedAtomically(
            episodeId = episodeId,
            filePath = resolvedFilePath,
            checksum = checksum,
            fileSize = fileSize,
            timestamp = System.currentTimeMillis()
        )
    }

    internal suspend fun reconcileDownloadedEpisodesOnStartup() {
        episodeDao.getDownloadedEpisodesOnce().forEach { episode ->
            val localPath = resolveLocalFilePath(episode.localFilePath)
            val file = localPath?.let(::File)
            val fileExists = file?.exists() == true
            if (!fileExists) {
                telemetry.recordMissingFileMismatch(episode.id, episode.localFilePath)
                episodeDao.clearDownloadedState(episode.id)
                return@forEach
            }

            val existingFile = file ?: return@forEach
            val actualSize = existingFile.length()
            if (episode.fileSize > 0L && actualSize != episode.fileSize) {
                telemetry.recordSizeMismatch(episode.id, episode.fileSize, actualSize)
                episodeDao.clearDownloadedState(episode.id)
                return@forEach
            } else if (actualSize == 0L) {
                telemetry.recordSizeMismatch(episode.id, episode.fileSize, 0L)
                episodeDao.clearDownloadedState(episode.id)
                return@forEach
            }
        }
    }

    /**
     * Performs lazy checksum and file validity verification for an episode on demand
     * (e.g. prior to initiating playback or during background integrity checks).
     *
     * @return true if the local file exists, matches expected size, and matches SHA-256 checksum (or has no checksum);
     *         false if verification fails, in which case downloaded state is cleared and telemetry recorded.
     */
    suspend fun verifyEpisodeChecksum(episodeId: Long): Boolean {
        val episode = episodeDao.getEpisodeByIdOnce(episodeId) ?: return false
        if (!episode.downloaded) return false

        val localPath = resolveLocalFilePath(episode.localFilePath)
        val file = localPath?.let(::File)
        if (file?.exists() != true) {
            telemetry.recordMissingFileMismatch(episode.id, episode.localFilePath)
            episodeDao.clearDownloadedState(episode.id)
            return false
        }

        val actualSize = file.length()
        if (episode.fileSize > 0L && actualSize != episode.fileSize) {
            telemetry.recordSizeMismatch(episode.id, episode.fileSize, actualSize)
            episodeDao.clearDownloadedState(episode.id)
            return false
        } else if (actualSize == 0L) {
            telemetry.recordSizeMismatch(episode.id, episode.fileSize, 0L)
            episodeDao.clearDownloadedState(episode.id)
            return false
        }

        val storedChecksum = episode.localFileChecksum
        if (!storedChecksum.isNullOrBlank()) {
            val calculatedChecksum = computeSha256(file)
            if (calculatedChecksum != storedChecksum) {
                telemetry.recordChecksumMismatch(episode.id, storedChecksum, calculatedChecksum)
                episodeDao.clearDownloadedState(episode.id)
                return false
            }
        }

        return true
    }

    private fun resolveLocalFilePath(localPathOrUri: String?): String? {
        if (localPathOrUri.isNullOrBlank()) return null
        return if (localPathOrUri.startsWith("file://")) {
            Uri.parse(localPathOrUri)?.path ?: localPathOrUri.removePrefix("file://")
        } else {
            localPathOrUri
        }
    }

    private suspend fun cleanupStorageIfNeeded() {
        val episodes = episodeDao.getDownloadedEpisodes().firstOrNull().orEmpty()
        if (episodes.size <= maxDownloadedEpisodesToKeep) return

        val staleEpisodes = episodes
            .sortedBy { it.downloadedAt ?: 0L }
            .take(episodes.size - maxDownloadedEpisodesToKeep)

        staleEpisodes.forEach { episode ->
            val localPath = episode.localFilePath ?: return@forEach
            runCatching {
                val file = if (localPath.startsWith("file://")) {
                    File(Uri.parse(localPath).path.orEmpty())
                } else {
                    File(localPath)
                }
                if (file.exists()) {
                    file.delete()
                }
            }
            episodeDao.updateDownloadStatus(
                id = episode.id,
                downloaded = false,
                filePath = null,
                checksum = null,
                timestamp = null
            )
        }
    }

    private fun computeSha256(file: File): String {
        return file.computeSha256()
    }

    private fun sanitizeFileName(name: String): String {
        return fileNameSanitizer.sanitizeFileName(name)
    }

    private fun getFileExtension(url: String): String {
        return try {
            val uri = Uri.parse(url)
            val path = uri.path ?: ""
            val lastDot = path.lastIndexOf('.')
            if (lastDot > 0 && lastDot < path.length - 1) {
                path.substring(lastDot + 1).lowercase()
            } else {
                "mp3"
            }
        } catch (e: Exception) {
            "mp3"
        }
    }

    fun onDestroy() {
        try {
            context.unregisterReceiver(downloadCompleteReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
        // Cancel coroutine scope to prevent memory leaks
        scope.cancel()
    }

    companion object {
        private const val TAG = "PodcastDownloadManager"
    }
}

sealed class DownloadStatus {
    object NotDownloaded : DownloadStatus()
    data class Queued(val position: Int) : DownloadStatus()
    data class Downloading(val progress: Float) : DownloadStatus()
    data class Retrying(val attempt: Int, val maxRetries: Int) : DownloadStatus()
    object Completed : DownloadStatus()
    data class Failed(val reason: String) : DownloadStatus()
    object Paused : DownloadStatus()
}
