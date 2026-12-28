package com.universalmedialibrary.ui.media

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.plex.PlexEventListener
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import com.universalmedialibrary.ui.sync.SyncErrorType
import com.universalmedialibrary.workers.PlexSyncWorker
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class MediaSyncViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @MockK
    lateinit var context: Context

    @MockK
    lateinit var plexSyncService: PlexSyncService

    @MockK
    lateinit var plexEventListener: PlexEventListener

    private val syncStatusFlow = MutableStateFlow<PlexSyncStatus>(PlexSyncStatus.Idle)
    private val serversFlow = MutableStateFlow<List<PlexServer>>(emptyList())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        MockKAnnotations.init(this, relaxUnitFun = true)
        mockkObject(WorkScheduler)

        every { plexSyncService.syncStatus } returns syncStatusFlow
        every { plexSyncService.getAllServers() } returns serversFlow
        every {
            WorkScheduler.scheduleOneOffPlexSync(
                context = any(),
                serverId = any(),
                ratingKey = any(),
                wifiOnly = any(),
                requiresBatteryNotLow = any()
            )
        } just runs
    }

    @After
    fun tearDown() {
        unmockkObject(WorkScheduler)
        Dispatchers.resetMain()
    }

    private fun createViewModel(): MediaSyncViewModel =
        MediaSyncViewModel(context, plexSyncService, plexEventListener)

    @Test
    fun testInitialUiStateHasNoError() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isLoading).isFalse()
        assertThat(state.errorMessage).isNull()
        assertThat(state.errorType).isNull()
    }

    @Test
    fun testPlexSyncStatusErrorSetsClassifiedErrorType() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        syncStatusFlow.value = PlexSyncStatus.Error("401 Unauthorized: token expired")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.errorMessage).isEqualTo("401 Unauthorized: token expired")
        assertThat(state.errorType).isEqualTo(SyncErrorType.AUTH_EXPIRED)

        syncStatusFlow.value = PlexSyncStatus.Error("Connection timeout to plex host")
        testDispatcher.scheduler.advanceUntilIdle()

        val networkState = viewModel.uiState.value
        assertThat(networkState.errorType).isEqualTo(SyncErrorType.NETWORK_OFFLINE)
    }

    @Test
    fun testClearMessagesResetsErrorAndType() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        syncStatusFlow.value = PlexSyncStatus.Error("500 Server error")
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.errorType).isEqualTo(SyncErrorType.SERVER_ERROR)

        viewModel.clearMessages()
        val cleared = viewModel.uiState.value
        assertThat(cleared.errorMessage).isNull()
        assertThat(cleared.errorType).isNull()
    }

    @Test
    fun testRetrySyncSchedulesOneOffPlexSync() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.retrySync()
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { WorkScheduler.scheduleOneOffPlexSync(context = context) }
    }

    @Test
    fun testSyncAllServersSchedulesOneOffPlexSyncAndCompletesAfterViewModelClears() = runTest {
        coEvery { plexSyncService.syncAllServers() } coAnswers {
            syncStatusFlow.value = PlexSyncStatus.Success("Sync completed successfully")
            Result.success(Unit)
        }

        val viewModel = createViewModel()
        val store = ViewModelStore()
        // Simulate ViewModel lifecycle clearing right after user taps Sync Now and navigates away
        viewModel.syncAllServers()
        assertThat(viewModel.uiState.value.isLoading).isTrue()
        verify(exactly = 1) { WorkScheduler.scheduleOneOffPlexSync(context = context) }
        store.clear()

        // Enqueued PlexSyncWorker runs independently of the cleared ViewModel and completes
        val workerParams = mockk<WorkerParameters>(relaxed = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.inputData } returns androidx.work.Data.EMPTY
        every { workerParams.runAttemptCount } returns 0
        val worker = PlexSyncWorker(context, workerParams, plexSyncService)

        val result = worker.doWork()
        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        coVerify(exactly = 1) { plexSyncService.syncAllServers() }
        assertThat(syncStatusFlow.value).isEqualTo(PlexSyncStatus.Success("Sync completed successfully"))
    }

    @Test
    fun testAddServerForwardsInputsAndConnectsEventListener() = runTest {
        val server = PlexServer(
            serverId = 1L,
            name = "Home Plex",
            host = "192.168.1.50",
            port = 32400,
            token = "test-token",
            machineIdentifier = "machine-1",
            version = "1.40.0"
        )
        coEvery {
            plexSyncService.addServer("Home Plex", "192.168.1.50", 32400, "test-token")
        } returns Result.success(server)

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.showAddServerDialog()
        assertThat(viewModel.uiState.value.showAddServerDialog).isTrue()

        viewModel.addServer("Home Plex", "192.168.1.50", 32400, "test-token")
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) {
            plexSyncService.addServer("Home Plex", "192.168.1.50", 32400, "test-token")
        }
        verify(exactly = 1) { plexEventListener.connectServer(server) }
        val state = viewModel.uiState.value
        assertThat(state.isLoading).isFalse()
        assertThat(state.showAddServerDialog).isFalse()
        assertThat(state.successMessage).isEqualTo("Server added successfully")
        assertThat(state.errorMessage).isNull()
    }

    @Test
    fun testAddServerOfflineFailureSetsInformativeError() = runTest {
        coEvery { plexSyncService.addServer(any(), any(), any(), any()) } returns Result.failure(
            java.net.UnknownHostException("Unable to resolve host: offline")
        )

        val viewModel = createViewModel()
        viewModel.addServer("Home Plex", "plex.local", 32400, "token-123")
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isLoading).isFalse()
        assertThat(state.errorMessage).contains("Failed to add server")
        assertThat(state.errorType).isEqualTo(SyncErrorType.NETWORK_OFFLINE)
        verify(exactly = 0) { plexEventListener.connectServer(any()) }
    }

    @Test
    fun testSyncServerSchedulesTargetedOneOffPlexSync() = runTest {
        val server = PlexServer(
            serverId = 2L,
            name = "Media Box",
            host = "10.0.0.12",
            port = 32400,
            token = "tok",
            machineIdentifier = "m-2"
        )

        val viewModel = createViewModel()
        viewModel.syncServer(server)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) {
            WorkScheduler.scheduleOneOffPlexSync(context = context, serverId = 2L)
        }
        assertThat(viewModel.uiState.value.isLoading).isTrue()
    }

    @Test
    fun testSyncServerSchedulingFailureSetsErrorMessage() = runTest {
        val server = PlexServer(
            serverId = 2L,
            name = "Media Box",
            host = "10.0.0.12",
            port = 32400,
            token = "tok",
            machineIdentifier = "m-2"
        )
        every {
            WorkScheduler.scheduleOneOffPlexSync(context = context, serverId = 2L)
        } throws java.io.IOException("Connection timeout")

        val viewModel = createViewModel()
        viewModel.syncServer(server)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isLoading).isFalse()
        assertThat(state.errorMessage).contains("Failed to sync Media Box")
        assertThat(state.errorType).isEqualTo(SyncErrorType.NETWORK_OFFLINE)
    }
}
