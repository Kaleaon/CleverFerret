package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Hilt EntryPoint for resolving [CalibreIntegrationService] inside [CalibreSyncWorker].
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CalibreSyncWorkerEntryPoint {
    fun calibreIntegrationService(): CalibreIntegrationService
}

/**
 * Periodic WorkManager worker that reconciles external modifications in local Calibre SQLite
 * `metadata.db` files with the local CleverFerret catalog and staging repository.
 */
class CalibreSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result {
        Log.d(TAG, "CalibreSyncWorker executing periodic Calibre reconciliation")
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                state = JobExecutionState.RUNNING,
                jobId = id.toString(),
                message = "Calibre library reconciliation started"
            )
        )

        return try {
            val entryPoint = EntryPointAccessors.fromApplication(
                applicationContext,
                CalibreSyncWorkerEntryPoint::class.java
            )
            val calibreService = entryPoint.calibreIntegrationService()
            val syncResult = calibreService.reconcileLocalLibraries()

            if (syncResult.successful) {
                JobStatusBus.publish(
                    JobStatusEvent(
                        contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                        state = JobExecutionState.SUCCEEDED,
                        jobId = id.toString(),
                        message = "Calibre library reconciliation completed (${syncResult.itemsProcessed} books)"
                    )
                )
                Result.success()
            } else {
                JobStatusBus.publish(
                    JobStatusEvent(
                        contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                        state = JobExecutionState.FAILED,
                        jobId = id.toString(),
                        message = "Calibre library reconciliation failed"
                    )
                )
                Result.retry()
            }
        } catch (e: Exception) {
            Log.e(TAG, "CalibreSyncWorker failed with exception: ${e.message}", e)
            JobStatusBus.publish(
                JobStatusEvent(
                    contractType = JobContractType.CALIBRE_LIBRARY_SYNC,
                    state = JobExecutionState.FAILED,
                    jobId = id.toString(),
                    message = e.message ?: "Calibre library reconciliation threw an exception"
                )
            )
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "CalibreSyncWorker"
        const val UNIQUE_WORK_NAME = "calibre_library_sync"
        const val TAG_CALIBRE_SYNC = "calibre_library_sync"
        const val DEFAULT_INTERVAL_HOURS = 6L
    }
}
