package com.universalmedialibrary.jobs

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.universalmedialibrary.services.manga.updates.MangaUpdateWorker
import com.universalmedialibrary.services.sync.RemoteSyncWorker
import com.universalmedialibrary.services.sync.SyncWorker
import com.universalmedialibrary.workers.AutoScanWorker
import com.universalmedialibrary.workers.CalibreSyncWorker
import com.universalmedialibrary.workers.ImportPlanWorker
import com.universalmedialibrary.workers.OfflineBufferingWorker
import com.universalmedialibrary.workers.PlexSyncWorker
import com.universalmedialibrary.workers.PodcastAutoDownloadWorker
import com.universalmedialibrary.workers.ScheduledBackupWorker
import com.universalmedialibrary.workers.SmartCollectionRefreshWorker
import java.util.concurrent.TimeUnit

object WorkScheduler {
    private const val IMPORT_WORK_NAME = "import_sorter"
    private const val CLOUD_SYNC_WORK_NAME = "cloud_sync"
    private const val MANGA_UPDATE_WORK_NAME = "manga_update_check"
    private const val PODCAST_AUTO_DOWNLOAD_WORK_NAME = "podcast_auto_download"
    const val CALIBRE_SYNC_WORK_NAME = CalibreSyncWorker.UNIQUE_WORK_NAME
    const val SCHEDULED_BACKUP_WORK_NAME = ScheduledBackupWorker.UNIQUE_WORK_NAME
    const val PLEX_SYNC_WORK_NAME = PlexSyncWorker.UNIQUE_WORK_NAME
    const val SMART_COLLECTION_REFRESH_WORK_NAME = SmartCollectionRefreshWorker.UNIQUE_WORK_NAME
    private const val REMOTE_SYNC_ONE_OFF_WORK_NAME = "remote_sync_worker"
    private const val REMOTE_SYNC_PERIODIC_WORK_NAME = "remote_server_periodic_sync"
    private const val MIN_PERIODIC_INTERVAL_MINUTES = 15L
    private const val DEFAULT_CALIBRE_SYNC_INTERVAL_MINUTES = 60L

    const val MIN_REMOTE_SYNC_INTERVAL_MINUTES = RemoteSyncWorker.MIN_SYNC_INTERVAL_MINUTES
    const val DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES = RemoteSyncWorker.DEFAULT_SYNC_INTERVAL_MINUTES
    const val MIN_PLEX_SYNC_INTERVAL_MINUTES = PlexSyncWorker.MIN_SYNC_INTERVAL_MINUTES
    const val DEFAULT_PLEX_SYNC_INTERVAL_MINUTES = PlexSyncWorker.DEFAULT_SYNC_INTERVAL_MINUTES

    val remoteServerSyncContract = JobContract(
        type = JobContractType.REMOTE_SERVER_SYNC,
        uniqueName = REMOTE_SYNC_PERIODIC_WORK_NAME,
        trigger = JobTrigger.PERIODIC,
        tags = setOf(
            RemoteSyncWorker.TAG_REMOTE_SYNC,
            RemoteSyncWorker.TAG_PERIODIC_REMOTE_SYNC
        )
    )

    val calibreLibrarySyncContract = JobContract(
        type = JobContractType.CALIBRE_LIBRARY_SYNC,
        uniqueName = CALIBRE_SYNC_WORK_NAME,
        trigger = JobTrigger.PERIODIC,
        tags = setOf(CalibreSyncWorker.TAG_CALIBRE_SYNC)
    )

    val scheduledBackupContract = JobContract(
        type = JobContractType.SCHEDULED_LOCAL_BACKUP,
        uniqueName = SCHEDULED_BACKUP_WORK_NAME,
        trigger = JobTrigger.PERIODIC,
        tags = setOf(ScheduledBackupWorker.TAG_SCHEDULED_BACKUP)
    )

    val plexLibrarySyncContract = JobContract(
        type = JobContractType.PLEX_LIBRARY_SYNC,
        uniqueName = PLEX_SYNC_WORK_NAME,
        trigger = JobTrigger.PERIODIC,
        tags = setOf(
            PlexSyncWorker.TAG_PLEX_SYNC,
            PlexSyncWorker.TAG_PERIODIC_PLEX_SYNC
        )
    )

    val podcastAutoDownloadContract = JobContract(
        type = JobContractType.PODCAST_AUTO_DOWNLOAD,
        uniqueName = PODCAST_AUTO_DOWNLOAD_WORK_NAME,
        trigger = JobTrigger.PERIODIC,
        tags = setOf("podcast_auto_download")
    )

    val importContract = JobContract(
        type = JobContractType.ONE_OFF_IMPORT,
        uniqueName = IMPORT_WORK_NAME,
        trigger = JobTrigger.ONE_OFF,
        tags = setOf("import_sorter")
    )

    fun scheduleOneOffImport(context: Context, inputData: Data) {
        val request = OneTimeWorkRequestBuilder<ImportPlanWorker>()
            .addTag("import_sorter")
            .setInputData(inputData)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            importContract.uniqueName,
            ExistingWorkPolicy.REPLACE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.ONE_OFF_IMPORT,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "One-off import scheduled"
            )
        )
    }

    fun cancelOneOffImport(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(importContract.uniqueName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.ONE_OFF_IMPORT,
                state = JobExecutionState.CANCELLED,
                jobId = importContract.uniqueName,
                message = "One-off import cancelled"
            )
        )
    }

    fun schedulePeriodicMetadataRefresh(context: Context, intervalHours: Long, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<AutoScanWorker>(intervalHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            AutoScanWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PERIODIC_METADATA_REFRESH,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Periodic metadata refresh scheduled"
            )
        )
    }

    fun cancelPeriodicMetadataRefresh(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(AutoScanWorker.UNIQUE_WORK_NAME)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PERIODIC_METADATA_REFRESH,
                state = JobExecutionState.CANCELLED,
                jobId = AutoScanWorker.UNIQUE_WORK_NAME,
                message = "Periodic metadata refresh cancelled"
            )
        )
    }

    fun scheduleFeedCatalogSync(context: Context, intervalMinutes: Long, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            CLOUD_SYNC_WORK_NAME,
            ExistingPeriodicWorkPolicy.REPLACE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.FEED_CATALOG_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Feed/catalog sync scheduled"
            )
        )
    }

    fun cancelFeedCatalogSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(CLOUD_SYNC_WORK_NAME)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.FEED_CATALOG_SYNC,
                state = JobExecutionState.CANCELLED,
                jobId = CLOUD_SYNC_WORK_NAME,
                message = "Feed/catalog sync cancelled"
            )
        )
    }

    fun scheduleWebFictionUpdateScan(context: Context, intervalHours: Long) {
        val request = PeriodicWorkRequestBuilder<MangaUpdateWorker>(intervalHours, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            MANGA_UPDATE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.WEB_FICTION_UPDATE_SCAN,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Web fiction update scan scheduled"
            )
        )
    }

    fun cancelWebFictionUpdateScan(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(MANGA_UPDATE_WORK_NAME)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.WEB_FICTION_UPDATE_SCAN,
                state = JobExecutionState.CANCELLED,
                jobId = MANGA_UPDATE_WORK_NAME,
                message = "Web fiction update scan cancelled"
            )
        )
    }

    fun schedulePodcastAutoDownload(context: Context, intervalHours: Long = 24L, wifiOnly: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<PodcastAutoDownloadWorker>(intervalHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .addTag("podcast_auto_download")
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PODCAST_AUTO_DOWNLOAD_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PODCAST_AUTO_DOWNLOAD,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Podcast auto-download scheduled"
            )
        )
    }

    fun cancelPodcastAutoDownload(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PODCAST_AUTO_DOWNLOAD_WORK_NAME)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PODCAST_AUTO_DOWNLOAD,
                state = JobExecutionState.CANCELLED,
                jobId = PODCAST_AUTO_DOWNLOAD_WORK_NAME,
                message = "Podcast auto-download cancelled"
            )
        )
    }

    fun queueThumbnailPreviewGeneration(jobId: String, message: String = "Queued thumbnail/preview generation") {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.THUMBNAIL_PREVIEW_GENERATION,
                state = JobExecutionState.QUEUED,
                jobId = jobId,
                message = message
            )
        )
    }

    fun scheduleOfflineBuffering(context: Context, itemId: Long, wifiOnly: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val inputData = Data.Builder()
            .putLong(OfflineBufferingWorker.KEY_ITEM_ID, itemId)
            .build()

        val workName = "offline_buffer_$itemId"

        val request = OneTimeWorkRequestBuilder<OfflineBufferingWorker>()
            .setConstraints(constraints)
            .setInputData(inputData)
            .addTag(OfflineBufferingWorker.TAG_OFFLINE_BUFFERING)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            workName,
            ExistingWorkPolicy.REPLACE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.OFFLINE_MEDIA_BUFFERING,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Offline buffering scheduled for item $itemId"
            )
        )
    }

    fun cancelOfflineBuffering(context: Context, itemId: Long) {
        val workName = "offline_buffer_$itemId"
        WorkManager.getInstance(context).cancelUniqueWork(workName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.OFFLINE_MEDIA_BUFFERING,
                state = JobExecutionState.CANCELLED,
                jobId = workName,
                message = "Offline buffering cancelled for item $itemId"
            )
        )
    }

    fun scheduleRemoteSyncWorker(context: Context, wifiOnly: Boolean = false) {
        val request = RemoteSyncWorker.buildOneTimeWorkRequest(wifiOnly = wifiOnly)

        WorkManager.getInstance(context).enqueueUniqueWork(
            REMOTE_SYNC_ONE_OFF_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.REMOTE_SERVER_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "One-off remote server sync scheduled"
            )
        )
    }

    fun schedulePeriodicRemoteSync(
        context: Context,
        intervalMinutes: Long = DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES,
        wifiOnly: Boolean = false,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE
    ) {
        val effectiveIntervalMinutes = intervalMinutes.coerceAtLeast(MIN_REMOTE_SYNC_INTERVAL_MINUTES)
        val request = RemoteSyncWorker.buildPeriodicWorkRequest(
            intervalMinutes = effectiveIntervalMinutes,
            wifiOnly = wifiOnly
        )

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            remoteServerSyncContract.uniqueName,
            policy,
            request
        )

        val networkLabel = if (wifiOnly) "Wi-Fi only" else "any network"
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.REMOTE_SERVER_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Periodic remote server sync scheduled every $effectiveIntervalMinutes min ($networkLabel)"
            )
        )
    }

    fun cancelPeriodicRemoteSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(remoteServerSyncContract.uniqueName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.REMOTE_SERVER_SYNC,
                state = JobExecutionState.CANCELLED,
                jobId = remoteServerSyncContract.uniqueName,
                message = "Periodic remote server sync cancelled"
            )
        )
    }

    fun schedulePeriodicCalibreSync(
        context: Context,
        intervalMinutes: Long = DEFAULT_CALIBRE_SYNC_INTERVAL_MINUTES,
        wifiOnly: Boolean = false,
        requiresBatteryNotLow: Boolean = true
    ) {
        val effectiveIntervalMinutes = intervalMinutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(requiresBatteryNotLow)
            .build()

        val request = PeriodicWorkRequestBuilder<CalibreSyncWorker>(
            effectiveIntervalMinutes,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .addTag(CalibreSyncWorker.TAG_CALIBRE_SYNC)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            calibreLibrarySyncContract.uniqueName,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Periodic Calibre library sync scheduled"
            )
        )
    }

    fun cancelPeriodicCalibreSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(calibreLibrarySyncContract.uniqueName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                state = JobExecutionState.CANCELLED,
                jobId = calibreLibrarySyncContract.uniqueName,
                message = "Periodic Calibre library sync cancelled"
            )
        )
    }

    fun schedulePeriodicBackup(
        context: Context,
        intervalHours: Long = ScheduledBackupWorker.DEFAULT_INTERVAL_HOURS,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE
    ) {
        val effectiveIntervalHours = intervalHours.coerceAtLeast(ScheduledBackupWorker.MIN_INTERVAL_HOURS)
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(
            effectiveIntervalHours,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .addTag(ScheduledBackupWorker.TAG_SCHEDULED_BACKUP)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            scheduledBackupContract.uniqueName,
            policy,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.SCHEDULED_LOCAL_BACKUP,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Scheduled local backup every ${effectiveIntervalHours}h"
            )
        )
    }

    fun cancelPeriodicBackup(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(scheduledBackupContract.uniqueName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.SCHEDULED_LOCAL_BACKUP,
                state = JobExecutionState.CANCELLED,
                jobId = scheduledBackupContract.uniqueName,
                message = "Scheduled local backup cancelled"
            )
        )
    }

    fun schedulePeriodicPlexSync(
        context: Context,
        intervalMinutes: Long = DEFAULT_PLEX_SYNC_INTERVAL_MINUTES,
        wifiOnly: Boolean = false,
        requiresBatteryNotLow: Boolean = true,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE
    ) {
        val effectiveIntervalMinutes = intervalMinutes.coerceAtLeast(MIN_PLEX_SYNC_INTERVAL_MINUTES)
        val request = PlexSyncWorker.buildPeriodicWorkRequest(
            intervalMinutes = effectiveIntervalMinutes,
            wifiOnly = wifiOnly,
            requiresBatteryNotLow = requiresBatteryNotLow
        )

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            plexLibrarySyncContract.uniqueName,
            policy,
            request
        )

        val networkLabel = if (wifiOnly) "Wi-Fi only" else "any network"
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PLEX_LIBRARY_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "Periodic Plex library sync scheduled every $effectiveIntervalMinutes min ($networkLabel)"
            )
        )
    }

    fun cancelPeriodicPlexSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(plexLibrarySyncContract.uniqueName)
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PLEX_LIBRARY_SYNC,
                state = JobExecutionState.CANCELLED,
                jobId = plexLibrarySyncContract.uniqueName,
                message = "Periodic Plex library sync cancelled"
            )
        )
    }

    fun scheduleOneOffPlexSync(
        context: Context,
        serverId: Long? = null,
        ratingKey: String? = null,
        wifiOnly: Boolean = false,
        requiresBatteryNotLow: Boolean = false
    ) {
        val request = PlexSyncWorker.buildOneTimeWorkRequest(
            serverId = serverId,
            ratingKey = ratingKey,
            wifiOnly = wifiOnly,
            requiresBatteryNotLow = requiresBatteryNotLow
        )

        WorkManager.getInstance(context).enqueueUniqueWork(
            PlexSyncWorker.ONE_OFF_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )

        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PLEX_LIBRARY_SYNC,
                state = JobExecutionState.QUEUED,
                jobId = request.id.toString(),
                message = "One-off Plex library sync scheduled"
            )
        )
    }

    fun scheduleSmartCollectionRefresh(
        context: Context,
        intervalMinutes: Long = SmartCollectionRefreshWorker.DEFAULT_INTERVAL_MINUTES,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP
    ) {
        val effectiveIntervalMinutes = intervalMinutes.coerceAtLeast(SmartCollectionRefreshWorker.MIN_INTERVAL_MINUTES)
        val request = PeriodicWorkRequestBuilder<SmartCollectionRefreshWorker>(
            effectiveIntervalMinutes,
            TimeUnit.MINUTES
        )
            .addTag(SmartCollectionRefreshWorker.TAG_SMART_COLLECTION_REFRESH)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SMART_COLLECTION_REFRESH_WORK_NAME,
            policy,
            request
        )
    }

    fun cancelSmartCollectionRefresh(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(SMART_COLLECTION_REFRESH_WORK_NAME)
    }
}
