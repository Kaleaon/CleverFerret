package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Dedicated periodic WorkManager worker for synchronizing local and remote Calibre libraries
 * in the background without intrusive foreground notifications.
 */
@HiltWorker
class CalibreSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val calibreIntegrationService: CalibreIntegrationService
) : CoroutineWorker(context, params) {

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                state = JobExecutionState.RUNNING,
                jobId = id.toString(),
                message = "Calibre library sync started"
            )
        )

        return try {
            val syncResult = calibreIntegrationService.syncLibraries()
            if (syncResult.successful) {
                JobStatusBus.publish(
                    JobStatusEvent(
                        contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                        state = JobExecutionState.SUCCEEDED,
                        jobId = id.toString(),
                        message = "Calibre library sync completed",
                        progress = syncResult.itemsProcessed
                    )
                )
                Result.success()
            } else {
                JobStatusBus.publish(
                    JobStatusEvent(
                        contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                        state = JobExecutionState.FAILED,
                        jobId = id.toString(),
                        message = "Calibre library sync failed"
                    )
                )
                retryOrFail()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Calibre library sync failed", e)
            JobStatusBus.publish(
                JobStatusEvent(
                    contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                    state = JobExecutionState.FAILED,
                    jobId = id.toString(),
                    message = e.message ?: "Calibre library sync failed"
                )
            )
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

    companion object {
        private const val TAG = "CalibreSyncWorker"
        const val UNIQUE_WORK_NAME = "calibre_library_sync"
        const val TAG_CALIBRE_SYNC = "calibre_library_sync"
        const val DEFAULT_INTERVAL_HOURS = 6L
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
