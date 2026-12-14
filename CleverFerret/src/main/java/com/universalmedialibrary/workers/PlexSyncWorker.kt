package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.sync.RemoteSyncWorker
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Dedicated WorkManager worker for periodic and event-triggered bidirectional
 * Plex library synchronization with network and battery guardrails.
 */
@HiltWorker
class PlexSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val plexSyncService: PlexSyncService
) : CoroutineWorker(context, params) {

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result {
        val jobId = id.toString()
        publishStatus(jobId, JobExecutionState.RUNNING, "Plex library sync started")

        return try {
            val serverId = inputData.getLong(KEY_SERVER_ID, INVALID_SERVER_ID)
            val ratingKey = inputData.getString(KEY_RATING_KEY)

            val syncResult = when {
                serverId > 0L && !ratingKey.isNullOrBlank() ->
                    plexSyncService.syncItemByRatingKey(serverId, ratingKey)
                serverId > 0L ->
                    plexSyncService.syncServerById(serverId)
                else ->
                    plexSyncService.syncAllServers()
            }

            if (syncResult.isSuccess) {
                publishStatus(jobId, JobExecutionState.SUCCEEDED, "Plex library sync completed")
                Result.success()
            } else {
                val sanitized = RemoteSyncWorker.sanitizeForLogs(syncResult.exceptionOrNull()?.message)
                publishStatus(jobId, JobExecutionState.FAILED, "Plex library sync failed: $sanitized")
                retryOrFail()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val sanitized = RemoteSyncWorker.sanitizeForLogs(e.message)
            Log.e(TAG, "Plex library sync failed: $sanitized", e)
            publishStatus(jobId, JobExecutionState.FAILED, "Plex library sync failed: $sanitized")
            retryOrFail()
        }
    }

    private fun retryOrFail(): Result {
        return if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
            Result.retry()
        } else {
            Result.failure()
        }
    }

    private fun publishStatus(jobId: String, state: JobExecutionState, message: String) {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PLEX_LIBRARY_SYNC,
                state = state,
                jobId = jobId,
                message = message
            )
        )
    }

    companion object {
        private const val TAG = "PlexSyncWorker"
        const val UNIQUE_WORK_NAME = "plex_library_sync"
        const val ONE_OFF_WORK_NAME = "plex_library_sync_one_off"
        const val TAG_PLEX_SYNC = "plex_library_sync"
        const val TAG_PERIODIC_PLEX_SYNC = "periodic_plex_library_sync"
        const val MIN_SYNC_INTERVAL_MINUTES = 15L
        const val DEFAULT_SYNC_INTERVAL_MINUTES = 60L
        const val KEY_SERVER_ID = "plex_server_id"
        const val KEY_RATING_KEY = "plex_rating_key"
        private const val INVALID_SERVER_ID = -1L
        private const val MAX_RETRY_ATTEMPTS = 3

        fun buildConstraints(
            wifiOnly: Boolean = false,
            requiresBatteryNotLow: Boolean = true
        ): Constraints {
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            return Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .setRequiresBatteryNotLow(requiresBatteryNotLow)
                .build()
        }

        fun buildPeriodicWorkRequest(
            intervalMinutes: Long = DEFAULT_SYNC_INTERVAL_MINUTES,
            wifiOnly: Boolean = false,
            requiresBatteryNotLow: Boolean = true
        ): PeriodicWorkRequest {
            val effectiveInterval = intervalMinutes.coerceAtLeast(MIN_SYNC_INTERVAL_MINUTES)
            return PeriodicWorkRequestBuilder<PlexSyncWorker>(
                effectiveInterval,
                TimeUnit.MINUTES
            )
                .setConstraints(buildConstraints(wifiOnly, requiresBatteryNotLow))
                .addTag(TAG_PLEX_SYNC)
                .addTag(TAG_PERIODIC_PLEX_SYNC)
                .build()
        }

        fun buildOneTimeWorkRequest(
            serverId: Long? = null,
            ratingKey: String? = null,
            wifiOnly: Boolean = false,
            requiresBatteryNotLow: Boolean = false
        ): OneTimeWorkRequest {
            val dataBuilder = Data.Builder()
            if (serverId != null && serverId > 0L) {
                dataBuilder.putLong(KEY_SERVER_ID, serverId)
            }
            if (!ratingKey.isNullOrBlank()) {
                dataBuilder.putString(KEY_RATING_KEY, ratingKey)
            }
            return OneTimeWorkRequestBuilder<PlexSyncWorker>()
                .setConstraints(buildConstraints(wifiOnly, requiresBatteryNotLow))
                .setInputData(dataBuilder.build())
                .addTag(TAG_PLEX_SYNC)
                .build()
        }
    }
}
