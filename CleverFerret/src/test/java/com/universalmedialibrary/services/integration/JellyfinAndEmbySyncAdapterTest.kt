package com.universalmedialibrary.services.integration

import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import com.universalmedialibrary.data.local.entity.RemoteItemMapping
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor
import com.universalmedialibrary.services.integration.emby.EmbyApi
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncAdapter
import com.universalmedialibrary.services.integration.jellyfin.JellyfinApi
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncAdapter
import com.universalmedialibrary.services.sync.SyncCursorSupport
import io.mockk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class JellyfinAndEmbySyncAdapterTest {

    private val database = mockk<AppDatabase>(relaxed = true)
    private val progressJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
    private val remoteSyncCursorDao = mockk<RemoteSyncCursorDao>(relaxed = true)
    private val remoteItemMappingDao = mockk<RemoteItemMappingDao>(relaxed = true)
    private val remoteSyncMutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)

    private val jellyfinIntegration = mockk<JellyfinIntegrationService>(relaxed = true)
    private val jellyfinApi = mockk<JellyfinApi>(relaxed = true)

    private val embyIntegration = mockk<EmbyIntegrationService>(relaxed = true)
    private val embyApi = mockk<EmbyApi>(relaxed = true)

    private lateinit var jellyfinAdapter: JellyfinSyncAdapter
    private lateinit var embyAdapter: EmbySyncAdapter

    private val jellyfinServer = JellyfinServer(
        id = 1L,
        name = "HomeJellyfin",
        host = "jellyfin.local",
        port = 8096,
        apiKey = "jf-token-123"
    )

    private val embyServer = EmbyServer(
        id = 2L,
        name = "HomeEmby",
        host = "emby.local",
        port = 8096,
        apiKey = "emby-token-456"
    )

    @Before
    fun setUp() {
        every { database.progressSyncJournalDao() } returns progressJournalDao
        every { database.remoteSyncCursorDao() } returns remoteSyncCursorDao
        every { database.remoteItemMappingDao() } returns remoteItemMappingDao
        coEvery { remoteSyncCursorDao.getLastProcessedJournalId(any(), any()) } returns null
        coEvery { remoteItemMappingDao.getMapping(any(), any(), any()) } returns null
        coEvery { remoteItemMappingDao.getMappingByRemoteId(any(), any(), any()) } returns null
        coEvery { jellyfinIntegration.createApi(any()) } returns jellyfinApi
        coEvery { embyIntegration.createApi(any()) } returns embyApi

        jellyfinAdapter = JellyfinSyncAdapter(
            database = database,
            jellyfinIntegration = jellyfinIntegration,
            remoteSyncMutationDao = remoteSyncMutationDao,
            progressSyncJournalDao = progressJournalDao,
            remoteSyncCursorDao = remoteSyncCursorDao,
            remoteItemMappingDao = remoteItemMappingDao
        )

        embyAdapter = EmbySyncAdapter(
            database = database,
            embyIntegration = embyIntegration,
            remoteSyncMutationDao = remoteSyncMutationDao,
            progressSyncJournalDao = progressJournalDao,
            remoteSyncCursorDao = remoteSyncCursorDao,
            remoteItemMappingDao = remoteItemMappingDao
        )
    }

    @Test
    fun `JellyfinSyncAdapter reports progress to Sessions Playing Progress endpoint`() = runBlocking {
        coEvery {
            jellyfinApi.reportPlaybackProgress(
                token = "jf-token-123",
                itemId = "jf-item-42",
                positionTicks = 50000000L,
                isPaused = true
            )
        } returns Response.success(204, Unit)

        val result = jellyfinAdapter.reportPlaybackProgress(
            server = jellyfinServer,
            itemId = "jf-item-42",
            positionTicks = 50000000L,
            isPaused = true
        )

        assertTrue(result.isSuccess)
        coVerify(exactly = 0) { remoteSyncMutationDao.insert(any()) }
        coVerify(exactly = 1) {
            jellyfinApi.reportPlaybackProgress(
                token = "jf-token-123",
                itemId = "jf-item-42",
                positionTicks = 50000000L,
                isPaused = true
            )
        }
    }

    @Test
    fun `JellyfinSyncAdapter reports stopped to Sessions Playing Stopped endpoint and accepts HTTP 204`() = runBlocking {
        coEvery {
            jellyfinApi.reportPlaybackStopped(
                token = "jf-token-123",
                itemId = "jf-item-42",
                positionTicks = 60000000L
            )
        } returns Response.success(204, Unit)

        val result = jellyfinAdapter.reportPlaybackStopped(
            server = jellyfinServer,
            itemId = "jf-item-42",
            positionTicks = 60000000L
        )

        assertTrue(result.isSuccess)
        coVerify(exactly = 0) { remoteSyncMutationDao.insert(any()) }
        coVerify(exactly = 1) {
            jellyfinApi.reportPlaybackStopped(
                token = "jf-token-123",
                itemId = "jf-item-42",
                positionTicks = 60000000L
            )
        }
    }

    @Test
    fun `JellyfinSyncAdapter consumes pending progress journal sequentially, resolves remote ID, accepts HTTP 204, and advances cursor`() = runBlocking {
        val entry1 = ProgressSyncJournal(
            id = 10L,
            itemId = "1001",
            position = 1000L,
            actionType = "SEEK",
            sequenceNumber = 1L
        )
        val entry2 = ProgressSyncJournal(
            id = 11L,
            itemId = "1001",
            position = 2000L,
            actionType = "STOP",
            sequenceNumber = 2L
        )

        coEvery { progressJournalDao.getEventsAfterId(0L) } returns listOf(entry2, entry1) // out of order
        coEvery {
            remoteItemMappingDao.getMapping(1001L, SyncCursorSupport.SERVER_TYPE_JELLYFIN, jellyfinServer.id)
        } returns RemoteItemMapping(
            localMediaItemId = 1001L,
            serverType = SyncCursorSupport.SERVER_TYPE_JELLYFIN,
            serverId = jellyfinServer.id,
            remoteItemId = "jf-remote-1001"
        )
        coEvery { jellyfinApi.reportPlaybackProgress(any(), any(), any(), any()) } returns Response.success(204, Unit)
        coEvery { jellyfinApi.reportPlaybackStopped(any(), any(), any()) } returns Response.success(204, Unit)

        val cursorSlot = slot<RemoteSyncCursor>()
        coEvery { remoteSyncCursorDao.upsert(capture(cursorSlot)) } just runs

        val result = jellyfinAdapter.processPendingJournal(jellyfinServer)

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull())
        coVerify(exactly = 1) {
            jellyfinApi.reportPlaybackProgress("jf-token-123", "jf-remote-1001", 10_000_000L, false)
        }
        coVerify(exactly = 1) {
            jellyfinApi.reportPlaybackStopped("jf-token-123", "jf-remote-1001", 20_000_000L)
        }
        coVerify(exactly = 0) { progressJournalDao.markProcessed(any<Long>(), any()) }
        coVerify(exactly = 0) { remoteSyncMutationDao.insert(any()) }
        assertEquals(SyncCursorSupport.SERVER_TYPE_JELLYFIN, cursorSlot.captured.serverType)
        assertEquals(jellyfinServer.id, cursorSlot.captured.serverId)
        assertEquals(11L, cursorSlot.captured.lastProcessedJournalId)
    }

    @Test
    fun `EmbySyncAdapter reports progress and stopped to REST endpoints and accepts HTTP 204`() = runBlocking {
        coEvery {
            embyApi.reportPlaybackProgress(
                token = "emby-token-456",
                itemId = "emby-item-7",
                positionTicks = 120000000L,
                isPaused = false
            )
        } returns Response.success(204, Unit)

        coEvery {
            embyApi.reportPlaybackStopped(
                token = "emby-token-456",
                itemId = "emby-item-7",
                positionTicks = 150000000L
            )
        } returns Response.success(204, Unit)

        val progressRes = embyAdapter.reportPlaybackProgress(
            server = embyServer,
            itemId = "emby-item-7",
            positionTicks = 120000000L,
            isPaused = false
        )
        val stopRes = embyAdapter.reportPlaybackStopped(
            server = embyServer,
            itemId = "emby-item-7",
            positionTicks = 150000000L
        )

        assertTrue(progressRes.isSuccess)
        assertTrue(stopRes.isSuccess)
        coVerify(exactly = 0) { remoteSyncMutationDao.insert(any()) }
    }
}
