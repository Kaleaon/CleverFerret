package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker.Result
import androidx.work.NetworkType
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.calibre.CalibreSyncResult
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class CalibreSyncWorkerTest {

    @MockK
    lateinit var context: Context

    @MockK
    lateinit var workerParams: WorkerParameters

    @MockK
    lateinit var calibreIntegrationService: CalibreIntegrationService

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.runAttemptCount } returns 0

        mockkStatic(Log::class)
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
        unmockkObject(WorkManager.Companion)
    }

    @Test
    fun `doWork invokes CalibreIntegrationService and publishes RUNNING and SUCCEEDED events`() = runTest {
        coEvery { calibreIntegrationService.syncLibraries() } returns CalibreSyncResult(
            successful = true,
            itemsProcessed = EXPECTED_SYNCED_ITEMS
        )

        val collectedEvents = mutableListOf<JobStatusEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            JobStatusBus.events.collect { event ->
                if (event.contractType == JobContractType.CALIBRE_LIBRARY_SYNC) {
                    collectedEvents.add(event)
                }
            }
        }

        val worker = CalibreSyncWorker(context, workerParams, calibreIntegrationService)
        val result = worker.doWork()

        collectJob.cancel()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 1) { calibreIntegrationService.syncLibraries() }
        assertThat(collectedEvents.map { it.state }).containsExactly(
            JobExecutionState.RUNNING,
            JobExecutionState.SUCCEEDED
        ).inOrder()
        assertThat(collectedEvents.last().progress).isEqualTo(EXPECTED_SYNCED_ITEMS)
    }

    @Test
    fun `doWork publishes FAILED event and returns retry when sync reports failure under max attempts`() = runTest {
        coEvery { calibreIntegrationService.syncLibraries() } returns CalibreSyncResult(
            successful = false,
            itemsProcessed = 0
        )
        every { workerParams.runAttemptCount } returns 1

        val collectedEvents = mutableListOf<JobStatusEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            JobStatusBus.events.collect { event ->
                if (event.contractType == JobContractType.CALIBRE_LIBRARY_SYNC) {
                    collectedEvents.add(event)
                }
            }
        }

        val worker = CalibreSyncWorker(context, workerParams, calibreIntegrationService)
        val result = worker.doWork()

        collectJob.cancel()

        assertThat(result).isEqualTo(Result.retry())
        assertThat(collectedEvents.map { it.state }).containsExactly(
            JobExecutionState.RUNNING,
            JobExecutionState.FAILED
        ).inOrder()
    }

    @Test
    fun `doWork publishes FAILED event and returns failure when exception occurs at max attempts`() = runTest {
        coEvery { calibreIntegrationService.syncLibraries() } throws IllegalStateException("Calibre DB locked")
        every { workerParams.runAttemptCount } returns MAX_RETRY_ATTEMPTS

        val collectedEvents = mutableListOf<JobStatusEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            JobStatusBus.events.collect { event ->
                if (event.contractType == JobContractType.CALIBRE_LIBRARY_SYNC) {
                    collectedEvents.add(event)
                }
            }
        }

        val worker = CalibreSyncWorker(context, workerParams, calibreIntegrationService)
        val result = worker.doWork()

        collectJob.cancel()

        assertThat(result).isEqualTo(Result.failure())
        assertThat(collectedEvents.map { it.state }).containsExactly(
            JobExecutionState.RUNNING,
            JobExecutionState.FAILED
        ).inOrder()
        assertThat(collectedEvents.last().message).contains("Calibre DB locked")
    }

    @Test
    fun `schedulePeriodicCalibreSync enqueues CalibreSyncWorker with UPDATE policy and minimum interval`() {
        mockkObject(WorkManager.Companion)
        val workManager = mockk<WorkManager>(relaxed = true)
        val operation = mockk<Operation>(relaxed = true)
        every { WorkManager.getInstance(context) } returns workManager
        val requestSlot = slot<PeriodicWorkRequest>()
        every {
            workManager.enqueueUniquePeriodicWork(
                CalibreSyncWorker.UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(requestSlot)
            )
        } returns operation

        WorkScheduler.schedulePeriodicCalibreSync(
            context = context,
            intervalMinutes = BELOW_MIN_INTERVAL_MINUTES,
            wifiOnly = true,
            requiresBatteryNotLow = true
        )

        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                CalibreSyncWorker.UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                any()
            )
        }

        val workSpec = requestSlot.captured.workSpec
        assertThat(workSpec.workerClassName).isEqualTo(CalibreSyncWorker::class.java.name)
        assertThat(workSpec.intervalDuration).isEqualTo(TimeUnit.MINUTES.toMillis(MIN_INTERVAL_MINUTES))
        assertThat(workSpec.constraints.requiredNetworkType).isEqualTo(NetworkType.UNMETERED)
        assertThat(workSpec.constraints.requiresBatteryNotLow()).isTrue()
        assertThat(requestSlot.captured.tags).contains(CalibreSyncWorker.TAG_CALIBRE_SYNC)
        assertThat(JobStatusBus.latestByType.value[JobContractType.CALIBRE_LIBRARY_SYNC]?.state)
            .isEqualTo(JobExecutionState.QUEUED)
    }

    @Test
    fun `cancelPeriodicCalibreSync cancels unique work and publishes CANCELLED event`() {
        mockkObject(WorkManager.Companion)
        val workManager = mockk<WorkManager>(relaxed = true)
        every { WorkManager.getInstance(context) } returns workManager

        WorkScheduler.cancelPeriodicCalibreSync(context)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(CalibreSyncWorker.UNIQUE_WORK_NAME)
        }
        assertThat(JobStatusBus.latestByType.value[JobContractType.CALIBRE_LIBRARY_SYNC]?.state)
            .isEqualTo(JobExecutionState.CANCELLED)
    }

    companion object {
        private const val EXPECTED_SYNCED_ITEMS = 42
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val BELOW_MIN_INTERVAL_MINUTES = 5L
        private const val MIN_INTERVAL_MINUTES = 15L
    }
}
