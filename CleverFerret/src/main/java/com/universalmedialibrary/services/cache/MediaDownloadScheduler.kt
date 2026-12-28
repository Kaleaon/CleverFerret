package com.universalmedialibrary.services.cache

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.universalmedialibrary.data.local.entity.DownloadPriority
import com.universalmedialibrary.services.plex.PlexUrlUtils
import com.universalmedialibrary.workers.MediaDownloadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Request parameters for scheduling a managed background media download.
 */
data class MediaDownloadRequest(
    val itemId: Long,
    val remoteUri: String,
    val downloadUrl: String,
    val fileName: String = "media",
    val fileExtension: String = "",
    val priority: String = DownloadPriority.NORMAL,
    val requiresWifi: Boolean = true,
    val estimatedBytes: Long = 0L
)

/**
 * Schedules background media download jobs with network (unmetered Wi-Fi) and battery constraints.
 */
@Singleton
class MediaDownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaCacheManager: MediaCacheManager
) {
    internal var workManagerProvider: () -> WorkManager = { WorkManager.getInstance(context) }
    companion object {
        private const val TAG = "MediaDownloadScheduler"
    }

    /**
     * Enqueues a background media download task with WorkManager after verifying cache capacity.
     * Returns true if scheduled, or false if deferred due to insufficient cache quota / disk space.
     */
    suspend fun scheduleDownload(
        itemId: Long,
        remoteUri: String,
        downloadUrl: String,
        fileName: String = "media",
        fileExtension: String = "",
        priority: String = DownloadPriority.NORMAL,
        requiresWifi: Boolean = true
    ): Boolean = scheduleDownload(
        MediaDownloadRequest(
            itemId = itemId,
            remoteUri = remoteUri,
            downloadUrl = downloadUrl,
            fileName = fileName,
            fileExtension = fileExtension,
            priority = priority,
            requiresWifi = requiresWifi
        )
    )

    /**
     * Enqueues a background media download task with WorkManager after verifying cache capacity.
     * Returns true if scheduled, or false if deferred due to insufficient cache quota / disk space.
     */
    suspend fun scheduleDownload(request: MediaDownloadRequest): Boolean {
        if (!mediaCacheManager.ensureCapacityForDownload(request.estimatedBytes)) {
            Log.w(
                TAG,
                "Deferring download for item ${request.itemId} (${request.fileName}): " +
                    "insufficient cache capacity after eviction"
            )
            return false
        }

        val tokenFreeDownloadUrl = PlexUrlUtils.stripAuthQueryParams(request.downloadUrl)
        val cacheItem = mediaCacheManager.registerDownloadRequest(
            itemId = request.itemId,
            remoteUri = request.remoteUri,
            downloadUrl = tokenFreeDownloadUrl,
            fileName = request.fileName,
            fileExtension = request.fileExtension,
            priority = request.priority
        )

        val constraintsBuilder = Constraints.Builder()
            .setRequiresStorageNotLow(true)

        if (request.requiresWifi) {
            constraintsBuilder.setRequiredNetworkType(NetworkType.UNMETERED)
        } else {
            constraintsBuilder.setRequiredNetworkType(NetworkType.CONNECTED)
        }

        val inputData = Data.Builder()
            .putLong(MediaDownloadWorker.KEY_ITEM_ID, cacheItem.itemId)
            .putString(MediaDownloadWorker.KEY_REMOTE_URI, cacheItem.remoteUri)
            .putString(MediaDownloadWorker.KEY_DOWNLOAD_URL, cacheItem.downloadUrl)
            .putString(MediaDownloadWorker.KEY_LOCAL_PATH, cacheItem.localPath)
            .putLong(MediaDownloadWorker.KEY_ESTIMATED_BYTES, request.estimatedBytes)
            .build()

        val workName = "media_download_${request.itemId}"
        val workRequest = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
            .setConstraints(constraintsBuilder.build())
            .setInputData(inputData)
            .build()

        workManagerProvider().enqueueUniqueWork(
            workName,
            ExistingWorkPolicy.REPLACE,
            workRequest
        )
        return true
    }

    /**
     * Cancels an enqueued or active media download task.
     */
    suspend fun cancelDownload(itemId: Long) {
        val workName = "media_download_${itemId}"
        WorkManager.getInstance(context).cancelUniqueWork(workName)
        mediaCacheManager.removeCache(itemId)
    }
}
