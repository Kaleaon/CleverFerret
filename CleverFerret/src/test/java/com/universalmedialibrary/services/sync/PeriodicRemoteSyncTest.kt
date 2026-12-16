package com.universalmedialibrary.services.sync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.PlexMediaItemDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.PlexSyncDao
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinApi
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.plex.PlexAuthService
import com.universalmedialibrary.services.plex.PlexSyncAdapter
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PeriodicRemoteSyncTest {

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
    fun `schedulePeriodicRemoteSync registers periodic work with constraints and contract tags`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<PeriodicWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.remoteServerSyncContract.uniqueName,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.schedulePeriodicRemoteSync(
            context = context,
            intervalMinutes = 30L,
            wifiOnly = true
        )

        val captured = requestSlot.captured
        assertEquals(TimeUnit.MINUTES.toMillis(30L), captured.workSpec.intervalDuration)
        assertEquals(NetworkType.UNMETERED, captured.workSpec.constraints.requiredNetworkType)
        assertTrue(captured.workSpec.constraints.requiresBatteryNotLow())
        assertTrue(captured.tags.contains(RemoteSyncWorker.TAG_REMOTE_SYNC))
        assertTrue(captured.tags.contains(RemoteSyncWorker.TAG_PERIODIC_REMOTE_SYNC))

        val latestEvent = JobStatusBus.latestByType.value[JobContractType.REMOTE_SERVER_SYNC]
        assertEquals(JobExecutionState.QUEUED, latestEvent?.state)
    }

    @Test
    fun `schedulePeriodicRemoteSync clamps interval to platform minimum of 15 minutes`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<PeriodicWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniquePeriodicWork(
                WorkScheduler.remoteServerSyncContract.uniqueName,
                any(),
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.schedulePeriodicRemoteSync(
            context = context,
            intervalMinutes = 5L,
            wifiOnly = false
        )

        val captured = requestSlot.captured
        assertEquals(
            TimeUnit.MINUTES.toMillis(RemoteSyncWorker.MIN_SYNC_INTERVAL_MINUTES),
            captured.workSpec.intervalDuration
        )
        assertEquals(NetworkType.CONNECTED, captured.workSpec.constraints.requiredNetworkType)
        assertTrue(captured.workSpec.constraints.requiresBatteryNotLow())
    }

    @Test
    fun `cancelPeriodicRemoteSync cancels unique periodic work and emits CANCELLED event`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        every { WorkManager.getInstance(context) } returns mockWorkManager

        WorkScheduler.cancelPeriodicRemoteSync(context)

        verify(exactly = 1) {
            mockWorkManager.cancelUniqueWork(WorkScheduler.remoteServerSyncContract.uniqueName)
        }
        val latestEvent = JobStatusBus.latestByType.value[JobContractType.REMOTE_SERVER_SYNC]
        assertEquals(JobExecutionState.CANCELLED, latestEvent?.state)
    }

    @Test
    fun `scheduleRemoteSyncWorker enqueues one-off request with battery and network constraints`() {
        mockkObject(WorkManager.Companion)
        val mockWorkManager = mockk<WorkManager>(relaxed = true)
        val requestSlot = slot<OneTimeWorkRequest>()
        every { WorkManager.getInstance(context) } returns mockWorkManager
        every {
            mockWorkManager.enqueueUniqueWork(
                RemoteSyncWorker.TAG_REMOTE_SYNC,
                ExistingWorkPolicy.REPLACE,
                capture(requestSlot)
            )
        } returns mockk<Operation>(relaxed = true)

        WorkScheduler.scheduleRemoteSyncWorker(context)

        val captured = requestSlot.captured
        assertEquals(NetworkType.CONNECTED, captured.workSpec.constraints.requiredNetworkType)
        assertTrue(captured.workSpec.constraints.requiresBatteryNotLow())
        assertTrue(captured.tags.contains(RemoteSyncWorker.TAG_REMOTE_SYNC))
    }

    @Test
    fun `doWork drains pending outbound mutations BEFORE running inbound server sync`() = runBlocking {
        val executionOrder = mutableListOf<String>()
        val database = mockk<AppDatabase>(relaxed = true)
        val jellyfinServerDao = mockk<com.universalmedialibrary.data.local.dao.JellyfinServerDao>(relaxed = true)
        every { database.jellyfinServerDao() } returns jellyfinServerDao
        coEvery { jellyfinServerDao.getById(10L) } returns null

        val mutation = RemoteSyncMutation(
            id = 1L,
            serverType = "JELLYFIN",
            serverId = 10L,
            targetItemId = "item-42",
            mutationType = "RATING",
            payloadJson = "{\"rating\":5.0}",
            status = "PENDING",
            createdAt = 1000L
        )
        val mutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)
        coEvery { mutationDao.getPendingMutations() } returns listOf(mutation)
        coEvery { mutationDao.deleteById(1L) } coAnswers { executionOrder.add("PHASE1_MUTATION_DRAINED") }

        val credentialManager = mockk<ServerCredentialManager>()
        every { credentialManager.getCredentials("JELLYFIN", 10L) } returns
            ServerCredentialManager.ServerCredentials("JELLYFIN", 10L, "jellyfin.local", 8096, token = "secret-token")

        val jellyfinApi = mockk<JellyfinApi>()
        coEvery { jellyfinApi.updateRating(any(), any(), any(), any(), any()) } coAnswers {
            executionOrder.add("PHASE1_MUTATION_SENT")
            Response.success(Unit)
        }
        val jellyfinIntegration = mockk<JellyfinIntegrationService>()
        every { jellyfinIntegration.createApi(any(), any()) } returns jellyfinApi

        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncAllServers() } coAnswers {
            executionOrder.add("PHASE2_INBOUND_SYNC")
            Result.success(Unit)
        }

        val worker = buildWorker(database, mutationDao, credentialManager, jellyfinIntegration, plexSyncService)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(
            listOf("PHASE1_MUTATION_SENT", "PHASE1_MUTATION_DRAINED", "PHASE2_INBOUND_SYNC"),
            executionOrder
        )
        assertEquals(
            JobExecutionState.SUCCEEDED,
            JobStatusBus.latestByType.value[JobContractType.REMOTE_SERVER_SYNC]?.state
        )
    }

    @Test
    fun `doWork still performs inbound sync when no pending mutations exist`() = runBlocking {
        val mutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)
        coEvery { mutationDao.getPendingMutations() } returns emptyList()
        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncAllServers() } returns Result.success(Unit)

        val worker = buildWorker(
            mutationDao = mutationDao,
            plexSyncService = plexSyncService
        )
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 1) { plexSyncService.syncAllServers() }
    }

    @Test
    fun `doWork skips redundant full Plex sync on periodic schedule because PlexSyncWorker handles it`() = runBlocking {
        val mutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)
        coEvery { mutationDao.getPendingMutations() } returns emptyList()
        val plexSyncService = mockk<PlexSyncService>()
        coEvery { plexSyncService.syncAllServers() } returns Result.success(Unit)
        val jellyfinSyncService = mockk<JellyfinSyncService>()
        coEvery { jellyfinSyncService.syncAllServers() } returns Result.success(Unit)
        val embySyncService = mockk<EmbySyncService>()
        coEvery { embySyncService.syncAllServers() } returns Result.success(Unit)

        val workerParams = mockk<WorkerParameters>(relaxed = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.runAttemptCount } returns 0
        every { workerParams.tags } returns setOf(
            RemoteSyncWorker.TAG_REMOTE_SYNC,
            RemoteSyncWorker.TAG_PERIODIC_REMOTE_SYNC
        )

        val worker = RemoteSyncWorker(
            appContext = context,
            params = workerParams,
            database = mockk(relaxed = true),
            remoteSyncMutationDao = mutationDao,
            credentialManager = mockk(relaxed = true),
            jellyfinIntegrationService = mockk(relaxed = true),
            embyIntegrationService = mockk(relaxed = true),
            calibreIntegrationService = mockk(relaxed = true),
            plexSyncService = plexSyncService,
            jellyfinSyncService = jellyfinSyncService,
            embySyncService = embySyncService
        )
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { plexSyncService.syncAllServers() }
        coVerify(exactly = 1) { jellyfinSyncService.syncAllServers() }
        coVerify(exactly = 1) { embySyncService.syncAllServers() }
    }

    @Test
    fun `syncAllServers emits sanitized warning for unreachable server while accessible server completes`() = runBlocking {
        val unreachableServer = PlexServer(
            serverId = 1L, name = "OfflinePlex", host = "offline.local",
            port = 32400, token = "super-secret-plex-token", machineIdentifier = "machine-offline", isActive = true
        )
        val reachableServer = PlexServer(
            serverId = 2L, name = "HomePlex", host = "home.local",
            port = 32400, token = "another-secret-token", machineIdentifier = "machine-home", isActive = true
        )

        val syncedServerNames = mutableListOf<String>()
        val adapter = buildPartialFailureAdapter(
            servers = listOf(unreachableServer, reachableServer),
            failingServerId = unreachableServer.serverId,
            syncedServerNames = syncedServerNames
        )

        val collectedEvents = mutableListOf<JobStatusEvent>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            JobStatusBus.events.collect { event ->
                if (event.contractType == JobContractType.REMOTE_SERVER_SYNC) {
                    collectedEvents.add(event)
                }
            }
        }

        val result = adapter.syncAllServers()
        kotlinx.coroutines.yield()
        collectorJob.cancel()

        assertTrue(result.isSuccess)
        assertEquals(listOf("HomePlex"), syncedServerNames)

        val finalStatus = adapter.syncStatus.first()
        assertTrue(finalStatus is PlexSyncStatus.Success)
        val successMessage = (finalStatus as PlexSyncStatus.Success).message
        assertTrue(successMessage.contains("OfflinePlex"))
        assertFalse(successMessage.contains("super-secret-plex-token"))
        assertTrue(successMessage.contains("[REDACTED]"))

        val warningEvent = collectedEvents.firstOrNull {
            it.message?.contains("Warning: server 'OfflinePlex' unreachable") == true
        }
        assertTrue("Expected warning event on JobStatusBus", warningEvent != null)
        assertFalse(warningEvent!!.message!!.contains("super-secret-plex-token"))
    }

    @Test
    fun `sanitizeForLogs redacts tokens passwords and authorization headers`() {
        val raw = "Failed GET http://host:32400/lib?X-Plex-Token=abc123&api_key=xyz789 " +
            "Authorization: Bearer secretJwt password=myPass123"
        val sanitized = RemoteSyncWorker.sanitizeForLogs(raw)

        assertFalse(sanitized.contains("abc123"))
        assertFalse(sanitized.contains("xyz789"))
        assertFalse(sanitized.contains("secretJwt"))
        assertFalse(sanitized.contains("myPass123"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Suppress("LongParameterList")
    private fun buildWorker(
        database: AppDatabase = mockk(relaxed = true),
        mutationDao: RemoteSyncMutationDao = mockk(relaxed = true),
        credentialManager: ServerCredentialManager = mockk(relaxed = true),
        jellyfinIntegration: JellyfinIntegrationService = mockk(relaxed = true),
        plexSyncService: PlexSyncService = mockk(relaxed = true),
        jellyfinSyncService: JellyfinSyncService = mockk(relaxed = true) {
            coEvery { syncAllServers() } returns Result.success(Unit)
        },
        embySyncService: EmbySyncService = mockk(relaxed = true) {
            coEvery { syncAllServers() } returns Result.success(Unit)
        }
    ): RemoteSyncWorker {
        val workerParams = mockk<WorkerParameters>(relaxed = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.runAttemptCount } returns 0
        return RemoteSyncWorker(
            appContext = context,
            params = workerParams,
            database = database,
            remoteSyncMutationDao = mutationDao,
            credentialManager = credentialManager,
            jellyfinIntegrationService = jellyfinIntegration,
            embyIntegrationService = mockk<EmbyIntegrationService>(relaxed = true),
            calibreIntegrationService = mockk<CalibreIntegrationService>(relaxed = true),
            plexSyncService = plexSyncService,
            jellyfinSyncService = jellyfinSyncService,
            embySyncService = embySyncService
        )
    }

    private fun buildPartialFailureAdapter(
        servers: List<PlexServer>,
        failingServerId: Long,
        syncedServerNames: MutableList<String>
    ): PlexSyncAdapter {
        val plexServerDao = mockk<PlexServerDao>(relaxed = true)
        every { plexServerDao.getActiveServers() } returns flowOf(servers)
        return object : PlexSyncAdapter(
            context = context,
            database = mockk<AppDatabase>(relaxed = true),
            plexServerDao = plexServerDao,
            plexMediaItemDao = mockk<PlexMediaItemDao>(relaxed = true),
            plexSyncDao = mockk<PlexSyncDao>(relaxed = true),
            mediaItemDao = mockk<MediaItemDao>(relaxed = true),
            libraryDao = mockk<LibraryDao>(relaxed = true),
            authService = mockk<PlexAuthService>(relaxed = true),
            ingestionPipeline = mockk<IngestionPipeline>(relaxed = true)
        ) {
            override suspend fun syncServer(server: PlexServer): Result<Unit> {
                return if (server.serverId == failingServerId) {
                    Result.failure(
                        Exception("Connect failed to http://offline.local:32400/?X-Plex-Token=super-secret-plex-token")
                    )
                } else {
                    syncedServerNames.add(server.name)
                    Result.success(Unit)
                }
            }
        }
    }
}
