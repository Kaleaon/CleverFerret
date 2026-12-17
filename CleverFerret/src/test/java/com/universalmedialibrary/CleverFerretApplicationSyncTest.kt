package com.universalmedialibrary

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.jobs.WorkScheduler
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test

class CleverFerretApplicationSyncTest {

    private lateinit var context: Context
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var plexServerDao: PlexServerDao
    private lateinit var mockWorkManager: WorkManager

    @Before
    fun setUp() {
        context = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        plexServerDao = mockk(relaxed = true)

        mockkObject(WorkManager.Companion)
        mockWorkManager = mockk(relaxed = true)
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniquePeriodicWork(any(), any(), any<PeriodicWorkRequest>())
        } returns mockk<Operation>(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkObject(WorkManager.Companion)
    }

    @Test
    fun `initializePeriodicRemoteSyncWork schedules PlexSyncWorker when active Plex servers exist`() = runBlocking {
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncIntervalMinutesFlow } returns flowOf(30L)
        every { settingsRepository.remoteSyncWifiOnlyFlow } returns flowOf(true)
        every { plexServerDao.getActiveServers() } returns flowOf(
            listOf(
                PlexServer(
                    serverId = 1L,
                    name = "HomePlex",
                    host = "192.168.1.50",
                    port = 32400,
                    token = "token",
                    machineIdentifier = "machine-1",
                    isActive = true
                )
            )
        )

        initializePeriodicRemoteSyncWork(context, settingsRepository, plexServerDao)

        verify(exactly = 1) {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.remoteServerSyncContract.uniqueName,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>()
            )
        }
        verify(exactly = 1) {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.plexLibrarySyncContract.uniqueName,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>()
            )
        }
    }

    @Test
    fun `initializePeriodicRemoteSyncWork cancels PlexSyncWorker when no active Plex servers exist`() = runBlocking {
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncIntervalMinutesFlow } returns flowOf(30L)
        every { settingsRepository.remoteSyncWifiOnlyFlow } returns flowOf(false)
        every { plexServerDao.getActiveServers() } returns flowOf(emptyList())

        initializePeriodicRemoteSyncWork(context, settingsRepository, plexServerDao)

        verify(exactly = 1) {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.remoteServerSyncContract.uniqueName,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>()
            )
        }
        verify(exactly = 1) {
            mockWorkManager.cancelUniqueWork(WorkScheduler.plexLibrarySyncContract.uniqueName)
        }
    }

    @Test
    fun `initializePeriodicRemoteSyncWork cancels PlexSyncWorker when remote sync is disabled`() = runBlocking {
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(false)

        initializePeriodicRemoteSyncWork(context, settingsRepository, plexServerDao)

        verify(exactly = 1) {
            mockWorkManager.cancelUniqueWork(WorkScheduler.remoteServerSyncContract.uniqueName)
        }
        verify(exactly = 1) {
            mockWorkManager.cancelUniqueWork(WorkScheduler.plexLibrarySyncContract.uniqueName)
        }
        verify(exactly = 0) {
            mockWorkManager.enqueueUniquePeriodicWork(any(), any(), any<PeriodicWorkRequest>())
        }
    }
}
