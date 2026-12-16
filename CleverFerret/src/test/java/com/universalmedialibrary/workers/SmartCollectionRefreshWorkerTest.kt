package com.universalmedialibrary.workers

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.collections.SmartCollectionEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

class SmartCollectionRefreshWorkerTest {

    @After
    fun tearDown() {
        unmockkObject(WorkManager.Companion)
    }

    @Test
    fun doWork_refreshesStaleCollectionsAndReturnsSuccess() = runTest {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        val engine = mockk<SmartCollectionEngine>()
        coEvery { engine.refreshStaleCollections() } returns Unit

        val worker = SmartCollectionRefreshWorker(context, params, engine)
        val result = worker.doWork()

        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        coVerify(exactly = 1) { engine.refreshStaleCollections() }
    }

    @Test
    fun scheduleSmartCollectionRefresh_enqueuesUniquePeriodicWork() {
        val context = mockk<Context>(relaxed = true)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(context) } returns mockWorkManager

        WorkScheduler.scheduleSmartCollectionRefresh(
            context = context,
            intervalMinutes = 30L,
            policy = ExistingPeriodicWorkPolicy.KEEP
        )

        verify(exactly = 1) {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.SMART_COLLECTION_REFRESH_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>()
            )
        }
    }
}
