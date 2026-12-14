package com.universalmedialibrary.workers

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.repository.ExportResult
import com.universalmedialibrary.data.repository.ImportExportRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Periodic WorkManager worker that writes timestamped portable backup archives
 * to a user-selected SAF directory and enforces the configured retention limit.
 */
@HiltWorker
class ScheduledBackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val importExportRepository: ImportExportRepository,
    private val settingsRepository: SettingsRepository
) : CoroutineWorker(context, params) {

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result {
        if (!settingsRepository.scheduledBackupEnabledFlow.first()) {
            return Result.success()
        }

        val treeUri = resolveWritableTreeUri() ?: return Result.failure()
        publishStatus(JobExecutionState.RUNNING, "Scheduled local backup started")

        return try {
            executeBackup(treeUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Scheduled backup failed", e)
            recordFailure(e.message ?: "Scheduled backup failed")
            retryOrFail()
        }
    }

    private suspend fun resolveWritableTreeUri(): Uri? {
        val treeUriString = settingsRepository.scheduledBackupTreeUriFlow.first()
        if (treeUriString.isNullOrBlank()) {
            recordFailure("No backup folder selected. Open Import & Export to choose a folder.")
            return null
        }
        val treeUri = Uri.parse(treeUriString)
        if (!importExportRepository.hasPersistedWritePermission(treeUri)) {
            recordFailure("Backup folder permission was revoked. Please re-select your backup folder.")
            return null
        }
        return treeUri
    }

    private suspend fun executeBackup(treeUri: Uri): Result {
        val retentionCount = settingsRepository.scheduledBackupRetentionCountFlow.first()
        val includeApiKeys = settingsRepository.scheduledBackupIncludeApiKeysFlow.first()
        return when (
            val exportResult = importExportRepository.exportScheduledBackupToDirectory(
                treeUri = treeUri,
                includeApiKeys = includeApiKeys,
                retentionCount = retentionCount
            )
        ) {
            is ExportResult.Success -> {
                val message = "Backed up ${exportResult.itemCount} items to ${exportResult.filePath}"
                settingsRepository.recordScheduledBackupRun(System.currentTimeMillis(), message)
                publishStatus(JobExecutionState.SUCCEEDED, message, progress = exportResult.itemCount)
                Result.success()
            }
            is ExportResult.Error -> {
                recordFailure(exportResult.message)
                if (exportResult.message.contains("permission", ignoreCase = true)) {
                    Result.failure()
                } else {
                    retryOrFail()
                }
            }
        }
    }

    private suspend fun recordFailure(message: String) {
        settingsRepository.recordScheduledBackupRun(System.currentTimeMillis(), "Failed: $message")
        publishStatus(JobExecutionState.FAILED, message)
    }

    private fun publishStatus(state: JobExecutionState, message: String, progress: Int? = null) {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.SCHEDULED_LOCAL_BACKUP,
                state = state,
                jobId = id.toString(),
                message = message,
                progress = progress
            )
        )
    }

    private fun retryOrFail(): Result {
        return if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
            Result.retry()
        } else {
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "ScheduledBackupWorker"
        const val UNIQUE_WORK_NAME = "scheduled_local_backup"
        const val TAG_SCHEDULED_BACKUP = "scheduled_local_backup"
        const val DEFAULT_INTERVAL_HOURS = 24L
        const val MIN_INTERVAL_HOURS = 1L
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
