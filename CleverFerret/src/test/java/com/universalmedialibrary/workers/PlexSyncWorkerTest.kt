package com.universalmedialibrary.workers

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.plex.PlexSyncService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PlexSyncWorkerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        unmockkObject(WorkManager.Companion)
    }

    @Test
    fun `schedulePeriodicPlexSync registers periodic work with network and battery constraints`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<PeriodicWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.plexLibrarySyncContract.uniqueName,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.schedulePeriodicPlexSync(
            context = context,
            intervalMinutes = 45L,
            wifiOnly = true,
            requiresBatteryNotLow = true
        )

        val captured = requestSlot.captured
        assertEquals(TimeUnit.MINUTES.toMillis(45L), captured.workSpec.intervalDuration)
        assertEquals(NetworkType.UNMETERED, captured.workSpec.constraints.requiredNetworkType)
        assertTrue(captured.workSpec.constraints.requiresBatteryNotLow())
        assertTrue(captured.tags.contains(PlexSyncWorker.TAG_PLEX_SYNC))
        assertTrue(captured.tags.contains(PlexSyncWorker.TAG_PERIODIC_PLEX_SYNC))
        assertEquals(
            JobExecutionState.QUEUED,
            JobStatusBus.latestByType.value[JobContractType.PLEX_LIBRARY_SYNC]?.state
        )
    }

    @Test
    fun `schedulePeriodicPlexSync clamps interval to minimum 15 minutes`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<PeriodicWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.plexLibrarySyncContract.uniqueName,
                any(),
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.schedulePeriodicPlexSync(
            context = context,
            intervalMinutes = 5L,
            wifiOnly = false
        )

        val captured = requestSlot.captured
        assertEquals(
            TimeUnit.MINUTES.toMillis(PlexSyncWorker.MIN_SYNC_INTERVAL_MINUTES),
            captured.workSpec.intervalDuration
        )
        assertEquals(NetworkType.CONNECTED, captured.workSpec.constraints.requiredNetworkType)
        assertTrue(captured.workSpec.constraints.requiresBatteryNotLow())
    }

    @Test
    fun `cancelPeriodicPlexSync cancels work and emits CANCELLED status`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        every { WorkManager.getInstance(context) } returns mockWorkManager

        WorkScheduler.cancelPeriodicPlexSync(context)

        verify(exactly = 1) {
            mockWorkManager.cancelUniqueWork(WorkScheduler.plexLibrarySyncContract.uniqueName)
        }
        assertEquals(
            JobExecutionState.CANCELLED,
            JobStatusBus.latestByType.value[JobContractType.PLEX_LIBRARY_SYNC]?.state
        )
    }

    @Test
    fun `scheduleOneOffPlexSync enqueues targeted item sync input data`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<OneTimeWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniqueWork(
                PlexSyncWorker.ONE_OFF_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.scheduleOneOffPlexSync(context = context, serverId = 3L, ratingKey = "999")

        val input = requestSlot.captured.workSpec.input
        assertEquals(3L, input.getLong(PlexSyncWorker.KEY_SERVER_ID, -1L))
        assertEquals("999", input.getString(PlexSyncWorker.KEY_RATING_KEY))
    }

    @Test
    fun `doWork executes syncAllServers when no target server is provided`() = runBlocking {
        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncAllServers() } returns Result.success(Unit)

        val worker = buildWorker(plexSyncService = plexSyncService)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 1) { plexSyncService.syncAllServers() }
    }

    @Test
    fun `doWork executes targeted syncItemByRatingKey when serverId and ratingKey are provided`() = runBlocking {
        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncItemByRatingKey(2L, "555") } returns Result.success(Unit)

        val inputData = Data.Builder()
            .putLong(PlexSyncWorker.KEY_SERVER_ID, 2L)
            .putString(PlexSyncWorker.KEY_RATING_KEY, "555")
            .build()

        val worker = buildWorker(plexSyncService = plexSyncService, inputData = inputData)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 1) { plexSyncService.syncItemByRatingKey(2L, "555") }
    }

    @Test
    fun `doWork retries on failure when below max attempts`() = runBlocking {
        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncAllServers() } returns Result.failure(Exception("Network error"))

        val worker = buildWorker(plexSyncService = plexSyncService, runAttemptCount = 1)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.retry(), result)
    }

    private fun buildWorker(
        plexSyncService: PlexSyncService,
        inputData: Data = Data.EMPTY,
        runAttemptCount: Int = 0
    ): PlexSyncWorker {
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns UUID.randomUUID()
        every { params.inputData } returns inputData
        every { params.runAttemptCount } returns runAttemptCount
        return PlexSyncWorker(context, params, plexSyncService)
    }
}
