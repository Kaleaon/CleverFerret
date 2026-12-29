package com.universalmedialibrary.workers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.universalmedialibrary.R
import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.MediaScannerService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Periodic background worker that triggers a full device-wide media scan and awaits
 * terminal completion of the persisted [ScanSession.SCAN_TYPE_ALL_MEDIA] session.
 *
 * This worker is scheduled from the Auto-Scan settings screen.
 */
internal data class AutoScanConfig(
    val pollIntervalMs: Long = AutoScanWorker.DEFAULT_POLL_INTERVAL_MS,
    val timeoutMs: Long = AutoScanWorker.DEFAULT_TIMEOUT_MS,
    val clock: () -> Long = System::currentTimeMillis
)

class AutoScanWorker internal constructor(
    appContext: Context,
    params: WorkerParameters,
    private val scanCheckpointDaoOverride: ScanCheckpointDao?,
    private val dispatchScanOverride: (() -> Unit)?,
    private val config: AutoScanConfig = AutoScanConfig()
) : CoroutineWorker(appContext, params) {

    constructor(
        appContext: Context,
        params: WorkerParameters
    ) : this(
        appContext = appContext,
        params = params,
        scanCheckpointDaoOverride = null,
        dispatchScanOverride = null,
        config = AutoScanConfig()
    )

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface AutoScanWorkerEntryPoint {
        fun scanCheckpointDao(): ScanCheckpointDao
    }

    companion object {
        const val UNIQUE_WORK_NAME = "cleverferret_auto_scan"
        private const val CHANNEL_ID = "auto_scan_channel"
        private const val NOTIFICATION_ID = 902
        internal const val DEFAULT_POLL_INTERVAL_MS = 1_000L
        internal const val DEFAULT_TIMEOUT_MS = 30 * 60_000L
    }

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result {
        publishStatus(JobExecutionState.RUNNING, "Metadata refresh scan started")
        runCatching { setForeground(createForegroundInfo("Scanning for media…")) }

        val dispatchStartedAt = config.clock()
        val scanCheckpointDao = resolveScanCheckpointDao()

        return try {
            dispatchAllMediaScan()
            if (scanCheckpointDao == null) {
                publishStatus(JobExecutionState.FAILED, "Scan checkpoint store unavailable")
                return Result.retry()
            }
            val finalStatus = awaitTerminalSessionStatus(scanCheckpointDao, dispatchStartedAt)
            handleTerminalStatus(finalStatus)
        } catch (ce: CancellationException) {
            publishStatus(JobExecutionState.CANCELLED, "Metadata refresh scan cancelled")
            throw ce
        } catch (e: Exception) {
            publishStatus(JobExecutionState.FAILED, "Metadata refresh scan failed: ${e.message}")
            Result.retry()
        }
    }

    private fun dispatchAllMediaScan() {
        val customDispatch = dispatchScanOverride
        if (customDispatch != null) {
            customDispatch()
            return
        }
        val intent = Intent(applicationContext, MediaScannerService::class.java).apply {
            action = MediaScannerService.ACTION_SCAN_ALL
        }
        // Android 8.0+ requires foreground service start from background.
        ContextCompat.startForegroundService(applicationContext, intent)
    }

    private suspend fun awaitTerminalSessionStatus(
        dao: ScanCheckpointDao,
        dispatchStartedAt: Long
    ): ScanSessionStatus? {
        val deadline = dispatchStartedAt + config.timeoutMs
        while (config.clock() <= deadline) {
            val session = dao.getLatestSessionByType(ScanSession.SCAN_TYPE_ALL_MEDIA)
            val status = session?.let { parseSessionStatus(it.status) }
            val isRelevant = session != null &&
                (session.updatedAt >= dispatchStartedAt || status == ScanSessionStatus.ACTIVE || status == ScanSessionStatus.RESUMING)
            if (isRelevant && status != null && status.isTerminal) {
                return status
            }
            delay(config.pollIntervalMs)
        }
        return null
    }

    private fun handleTerminalStatus(status: ScanSessionStatus?): Result {
        return when (status) {
            ScanSessionStatus.COMPLETED -> {
                publishStatus(JobExecutionState.SUCCEEDED, "Metadata refresh scan completed")
                Result.success()
            }
            ScanSessionStatus.CANCELLED -> {
                publishStatus(JobExecutionState.CANCELLED, "Metadata refresh scan cancelled unexpectedly")
                Result.retry()
            }
            ScanSessionStatus.FAILED, null -> {
                publishStatus(JobExecutionState.FAILED, "Metadata refresh scan did not complete cleanly")
                Result.retry()
            }
            else -> Result.retry()
        }
    }

    private fun parseSessionStatus(value: String): ScanSessionStatus? =
        ScanSessionStatus.entries.firstOrNull { it.name == value }

    private fun resolveScanCheckpointDao(): ScanCheckpointDao? {
        if (scanCheckpointDaoOverride != null) return scanCheckpointDaoOverride
        return runCatching {
            EntryPointAccessors.fromApplication(
                applicationContext,
                AutoScanWorkerEntryPoint::class.java
            ).scanCheckpointDao()
        }.getOrNull()
    }

    private fun publishStatus(state: JobExecutionState, message: String) {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PERIODIC_METADATA_REFRESH,
                state = state,
                jobId = id.toString(),
                message = message
            )
        )
    }

    private fun createForegroundInfo(text: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Auto Scan",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("CleverFerret")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return ForegroundInfo(NOTIFICATION_ID, notification)
    }
}
