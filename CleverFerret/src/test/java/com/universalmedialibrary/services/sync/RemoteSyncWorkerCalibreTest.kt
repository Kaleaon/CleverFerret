package com.universalmedialibrary.services.sync

import android.content.Context
import android.util.Log
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.plex.PlexSyncService
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSyncWorkerCalibreTest {

    @MockK
    lateinit var context: Context

    @MockK
    lateinit var workerParams: WorkerParameters

    @MockK
    lateinit var database: AppDatabase

    @MockK
    lateinit var remoteSyncMutationDao: RemoteSyncMutationDao

    @MockK
    lateinit var credentialManager: ServerCredentialManager

    @MockK
    lateinit var jellyfinIntegrationService: JellyfinIntegrationService

    @MockK
    lateinit var embyIntegrationService: EmbyIntegrationService

    @MockK
    lateinit var calibreIntegrationService: CalibreIntegrationService

    @MockK
    lateinit var plexSyncService: PlexSyncService

    @MockK
    lateinit var jellyfinSyncService: JellyfinSyncService

    @MockK
    lateinit var embySyncService: EmbySyncService

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.runAttemptCount } returns 0
        coEvery { plexSyncService.syncAllServers() } returns kotlin.Result.success(Unit)
        coEvery { jellyfinSyncService.syncAllServers() } returns kotlin.Result.success(Unit)
        coEvery { embySyncService.syncAllServers() } returns kotlin.Result.success(Unit)

        mockkStatic(Log::class)
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun createWorker(): RemoteSyncWorker = RemoteSyncWorker(
        appContext = context,
        params = workerParams,
        database = database,
        remoteSyncMutationDao = remoteSyncMutationDao,
        credentialManager = credentialManager,
        jellyfinIntegrationService = jellyfinIntegrationService,
        embyIntegrationService = embyIntegrationService,
        calibreIntegrationService = calibreIntegrationService,
        plexSyncService = plexSyncService,
        jellyfinSyncService = jellyfinSyncService,
        embySyncService = embySyncService
    )

    @Test
    fun `doWork dispatches CALIBRE PROGRESS mutation and marks it completed`() = runTest {
        val mutation = RemoteSyncMutation(
            id = 101L,
            serverType = "CALIBRE",
            serverId = 1L,
            targetItemId = "calibre_book_42",
            mutationType = "PROGRESS",
            payloadJson = "{\"progress\":0.65}",
            retryCount = 0,
            status = "PENDING"
        )
        coEvery { remoteSyncMutationDao.getPendingMutations() } returns listOf(mutation)
        coEvery {
            calibreIntegrationService.syncReadingProgressToCalibre("calibre_book_42", EXPECTED_PROGRESS)
        } returns true

        val result = createWorker().doWork()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 1) {
            calibreIntegrationService.syncReadingProgressToCalibre("calibre_book_42", EXPECTED_PROGRESS)
        }
        coVerify(exactly = 1) {
            remoteSyncMutationDao.updateStatus(
                id = 101L,
                status = "COMPLETED",
                retryCount = 0,
                lastAttemptAt = any()
            )
        }
        coVerify(exactly = 1) { remoteSyncMutationDao.deleteById(101L) }
    }

    @Test
    fun `doWork dispatches CALIBRE RATING mutation and marks it completed`() = runTest {
        val mutation = RemoteSyncMutation(
            id = 102L,
            serverType = "CALIBRE",
            serverId = 1L,
            targetItemId = "calibre_book_99",
            mutationType = "RATING",
            payloadJson = "{\"rating\":4.5}",
            retryCount = 0,
            status = "PENDING"
        )
        coEvery { remoteSyncMutationDao.getPendingMutations() } returns listOf(mutation)
        coEvery {
            calibreIntegrationService.syncRatingToCalibre("calibre_book_99", EXPECTED_RATING)
        } returns true

        val result = createWorker().doWork()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 1) {
            calibreIntegrationService.syncRatingToCalibre("calibre_book_99", EXPECTED_RATING)
        }
        coVerify(exactly = 1) {
            remoteSyncMutationDao.updateStatus(
                id = 102L,
                status = "COMPLETED",
                retryCount = 0,
                lastAttemptAt = any()
            )
        }
        coVerify(exactly = 1) { remoteSyncMutationDao.deleteById(102L) }
    }

    @Test
    fun `doWork catches CALIBRE exceptions without crashing and schedules retry`() = runTest {
        val mutation = RemoteSyncMutation(
            id = 103L,
            serverType = "CALIBRE",
            serverId = 1L,
            targetItemId = "calibre_book_7",
            mutationType = "PROGRESS",
            payloadJson = "{\"percentage\":0.4}",
            retryCount = 0,
            status = "PENDING"
        )
        coEvery { remoteSyncMutationDao.getPendingMutations() } returns listOf(mutation)
        coEvery {
            calibreIntegrationService.syncReadingProgressToCalibre("calibre_book_7", FALLBACK_PROGRESS)
        } throws RuntimeException("Calibre server unavailable")

        val result = createWorker().doWork()

        assertThat(result).isEqualTo(Result.retry())
        coVerify(exactly = 1) {
            remoteSyncMutationDao.updateStatus(
                id = 103L,
                status = "PENDING",
                retryCount = 1,
                lastAttemptAt = any()
            )
        }
        coVerify(exactly = 0) { remoteSyncMutationDao.deleteById(any()) }
    }

    @Test
    fun `doWork marks unsupported CALIBRE mutation as failed on final retry without throwing`() = runTest {
        val mutation = RemoteSyncMutation(
            id = 104L,
            serverType = "CALIBRE",
            serverId = 1L,
            targetItemId = "calibre_book_8",
            mutationType = "UNKNOWN_ACTION",
            payloadJson = "{}",
            retryCount = 2,
            status = "PENDING"
        )
        coEvery { remoteSyncMutationDao.getPendingMutations() } returns listOf(mutation)

        val result = createWorker().doWork()

        assertThat(result).isEqualTo(Result.retry())
        coVerify(exactly = 1) {
            remoteSyncMutationDao.updateStatus(
                id = 104L,
                status = "FAILED",
                retryCount = 3,
                lastAttemptAt = any()
            )
        }
        coVerify(exactly = 0) { remoteSyncMutationDao.deleteById(any()) }
    }

    companion object {
        private const val EXPECTED_PROGRESS = 0.65f
        private const val FALLBACK_PROGRESS = 0.4f
        private const val EXPECTED_RATING = 4.5f
    }
}
