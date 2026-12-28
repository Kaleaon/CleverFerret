package com.universalmedialibrary.workers

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.repository.ExportResult
import com.universalmedialibrary.data.repository.ImportExportRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.jobs.WorkScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ScheduledBackupWorkTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        runCatching { unmockkObject(WorkManager.Companion) }
    }

    @Test
    fun `WorkScheduler schedulePeriodicBackup enqueues unique periodic work`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(any()) } returns workManager

        WorkScheduler.schedulePeriodicBackup(context, intervalHours = 24L)

        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                WorkScheduler.SCHEDULED_BACKUP_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                any<PeriodicWorkRequest>()
            )
        }
    }

    @Test
    fun `WorkScheduler cancelPeriodicBackup cancels unique work`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(any()) } returns workManager

        WorkScheduler.cancelPeriodicBackup(context)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(WorkScheduler.SCHEDULED_BACKUP_WORK_NAME)
        }
    }

    @Test
    fun `ScheduledBackupWorker fails gracefully when SAF permission is revoked`() = runTest {
        val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ABackups"
        val repo = mockk<ImportExportRepository>()
        every { repo.hasPersistedWritePermission(Uri.parse(treeUri)) } returns false

        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.scheduledBackupEnabledFlow } returns flowOf(true)
        every { settings.scheduledBackupTreeUriFlow } returns flowOf(treeUri)

        val params = mockk<WorkerParameters>(relaxed = true) {
            every { id } returns UUID.randomUUID()
            every { runAttemptCount } returns 0
        }

        val worker = ScheduledBackupWorker(context, params, repo, settings)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
        coVerify {
            settings.recordScheduledBackupRun(
                any(),
                match { it.contains("revoked", ignoreCase = true) }
            )
        }
    }

    @Test
    fun `ScheduledBackupWorker writes backup and records status when permission is valid`() = runTest {
        val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ABackups"
        val parsedUri = Uri.parse(treeUri)
        val repo = mockk<ImportExportRepository>()
        every { repo.hasPersistedWritePermission(parsedUri) } returns true
        coEvery {
            repo.exportScheduledBackupToDirectory(
                treeUri = parsedUri,
                includeApiKeys = false,
                retentionCount = 5
            )
        } returns ExportResult.Success(
            filePath = "cleverferret_auto_backup_20261213_140000.zip",
            itemCount = 12,
            fileSize = 4096L
        )

        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.scheduledBackupEnabledFlow } returns flowOf(true)
        every { settings.scheduledBackupTreeUriFlow } returns flowOf(treeUri)
        every { settings.scheduledBackupRetentionCountFlow } returns flowOf(5)
        every { settings.scheduledBackupIncludeApiKeysFlow } returns flowOf(false)

        val params = mockk<WorkerParameters>(relaxed = true) {
            every { id } returns UUID.randomUUID()
            every { runAttemptCount } returns 0
        }

        val worker = ScheduledBackupWorker(context, params, repo, settings)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify {
            settings.recordScheduledBackupRun(
                any(),
                match { it.contains("Backed up 12 items") }
            )
        }
    }
}
