package com.universalmedialibrary.services.sync

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.crdt.CrdtOperationRecord
import com.universalmedialibrary.data.crdt.CrdtOperationType
import com.universalmedialibrary.data.crdt.DeltaJournalSyncEngine
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.ReadingProgressDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

class CloudSyncEngineWebDavSyncTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var mediaProgressDao: MediaProgressDao
    private lateinit var progressSyncJournalDao: ProgressSyncJournalDao
    private lateinit var unifiedProgressRepository: UnifiedProgressRepository
    private lateinit var transport: CloudSyncTransport
    private lateinit var deltaSyncEngine: DeltaJournalSyncEngine
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = createTempDir(prefix = "cloud_sync_webdav_test_")
        context = mockk(relaxed = true)
        every { context.filesDir } returns tempDir

        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val readingProgressDao = mockk<ReadingProgressDao>(relaxed = true)
        val bookmarkDao = mockk<BookmarkDao>(relaxed = true)
        mediaProgressDao = mockk(relaxed = true)
        progressSyncJournalDao = mockk(relaxed = true)

        coEvery { mediaProgressDao.getAllProgressSnapshot() } returns emptyList()
        coEvery { mediaProgressDao.getProgressSnapshot(any(), any()) } returns null
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(any()) } returns null
        coEvery { progressSyncJournalDao.getLatestSequenceNumber(any()) } returns null

        database = mockk(relaxed = true)
        every { database.mediaItemDao() } returns mediaItemDao
        every { database.readingProgressDao() } returns readingProgressDao
        every { database.bookmarkDao() } returns bookmarkDao
        every { database.mediaProgressDao() } returns mediaProgressDao
        every { database.progressSyncJournalDao() } returns progressSyncJournalDao

        unifiedProgressRepository = UnifiedProgressRepository(mediaProgressDao, progressSyncJournalDao)
        transport = mockk(relaxed = true)
        deltaSyncEngine = mockk(relaxed = true)
    }

    @Test
    fun `sync fails clearly when WebDAV transport is not configured`() = runTest {
        coEvery { transport.isConfigured() } returns false

        val engine = CloudSyncEngine(
            context = context,
            database = database,
            unifiedProgressRepository = unifiedProgressRepository,
            cloudSyncTransport = transport,
            deltaSyncEngine = deltaSyncEngine
        )

        val result = engine.sync()

        assertThat(result.success).isFalse()
        assertThat(result.error).contains("WebDAV")
        assertThat(engine.syncState.value.syncStatus).isEqualTo(SyncStatus.ERROR)
    }

    @Test
    fun `sync uploads pending CRDT deltas marks synced on 2xx and receives remote peer deltas`() = runTest {
        val localDelta = CrdtOperationRecord(
            operationId = "op-local-1",
            entityId = "42",
            entityType = "MEDIA_PROGRESS",
            fieldPath = "percentage",
            operationType = CrdtOperationType.LWW_SET,
            valueJson = "0.65",
            lamportTimestamp = 10L,
            deviceId = "device-a",
            isSynced = false
        )
        val remoteDelta = CrdtOperationRecord(
            operationId = "op-remote-2",
            entityId = "42",
            entityType = "MEDIA_PROGRESS",
            fieldPath = "percentage",
            operationType = CrdtOperationType.LWW_SET,
            valueJson = "0.75",
            lamportTimestamp = 12L,
            deviceId = "device-b",
            isSynced = true
        )

        coEvery { transport.isConfigured() } returns true
        coEvery { transport.fetchRemoteChanges(any()) } returns Result.success(emptyList())
        coEvery { transport.uploadLocalChanges(any()) } returns Result.success(Unit)
        coEvery { transport.fetchRemoteCrdtDeltas(any()) } returns Result.success(listOf(remoteDelta))
        coEvery { transport.uploadCrdtDeltas(listOf(localDelta)) } returns Result.success(Unit)
        coEvery { deltaSyncEngine.getPendingUnsyncedDeltas() } returns listOf(localDelta)

        val engine = CloudSyncEngine(
            context = context,
            database = database,
            unifiedProgressRepository = unifiedProgressRepository,
            cloudSyncTransport = transport,
            deltaSyncEngine = deltaSyncEngine
        )

        val result = engine.sync()

        assertThat(result.success).isTrue()
        coVerify(exactly = 1) { deltaSyncEngine.receiveRemoteDeltas(listOf(remoteDelta)) }
        coVerify(exactly = 1) { transport.uploadCrdtDeltas(listOf(localDelta)) }
        coVerify(exactly = 1) { deltaSyncEngine.markDeltasSynced(listOf("op-local-1")) }
    }

    @Test
    fun `sync does not mark CRDT deltas synced when remote upload fails`() = runTest {
        val localDelta = CrdtOperationRecord(
            operationId = "op-local-99",
            entityId = "99",
            entityType = "MEDIA_PROGRESS",
            fieldPath = "percentage",
            operationType = CrdtOperationType.LWW_SET,
            valueJson = "0.5",
            lamportTimestamp = 5L,
            deviceId = "device-a",
            isSynced = false
        )

        coEvery { transport.isConfigured() } returns true
        coEvery { transport.fetchRemoteChanges(any()) } returns Result.success(emptyList())
        coEvery { transport.uploadLocalChanges(any()) } returns Result.success(Unit)
        coEvery { transport.fetchRemoteCrdtDeltas(any()) } returns Result.success(emptyList())
        coEvery { transport.uploadCrdtDeltas(any()) } returns Result.failure(IOException("HTTP 503 Service Unavailable"))
        coEvery { deltaSyncEngine.getPendingUnsyncedDeltas() } returns listOf(localDelta)

        val engine = CloudSyncEngine(
            context = context,
            database = database,
            unifiedProgressRepository = unifiedProgressRepository,
            cloudSyncTransport = transport,
            deltaSyncEngine = deltaSyncEngine
        )

        val result = engine.sync()

        assertThat(result.success).isFalse()
        assertThat(result.error).contains("503")
        coVerify(exactly = 0) { deltaSyncEngine.markDeltasSynced(any()) }
    }

    @Test
    fun `resolveConflict persists chosen progress to UnifiedProgressRepository and uploads resolved record`() = runTest {
        val localProgress = MediaProgress(
            mediaItemId = "500",
            mediaType = "BOOK",
            currentPage = 120,
            totalPages = 300,
            percentage = 0.40f,
            lastUpdated = 2_000L
        )
        val remoteProgress = MediaProgress(
            mediaItemId = "500",
            mediaType = "BOOK",
            currentPage = 180,
            totalPages = 300,
            percentage = 0.60f,
            lastUpdated = 2_500L
        )
        coEvery { mediaProgressDao.getAllProgressSnapshot() } returns listOf(localProgress)
        coEvery { mediaProgressDao.getProgressSnapshot("500", "BOOK") } returns localProgress
        coEvery { transport.isConfigured() } returns true
        coEvery { transport.fetchRemoteChanges(any()) } returns Result.success(
            listOf(
                SyncChangeRecord(
                    itemId = "500",
                    itemType = "MEDIA_PROGRESS",
                    operation = ChangeOperation.MODIFY,
                    timestamp = 2_500L,
                    dataJson = Json.encodeToString(remoteProgress)
                )
            )
        )
        coEvery { transport.uploadLocalChanges(any()) } returns Result.success(Unit)
        coEvery { transport.fetchRemoteCrdtDeltas(any()) } returns Result.success(emptyList())
        coEvery { deltaSyncEngine.getPendingUnsyncedDeltas() } returns emptyList()

        val engine = CloudSyncEngine(
            context = context,
            database = database,
            unifiedProgressRepository = unifiedProgressRepository,
            cloudSyncTransport = transport,
            deltaSyncEngine = deltaSyncEngine
        )

        // Sync with ASK_USER so conflict stays in engine.conflicts
        val syncResult = engine.sync(SyncOptions(conflictResolution = ConflictResolution.ASK_USER))
        assertThat(syncResult.conflicts).isNotEmpty()
        val conflict = engine.conflicts.value.first()

        engine.resolveConflict(conflict.itemId, useLocal = false)

        assertThat(engine.conflicts.value).isEmpty()
        coVerify {
            mediaProgressDao.upsertProgress(
                match { it.mediaItemId == "500" && it.currentPage == 180 && it.percentage in 0.59f..0.61f }
            )
        }
        coVerify {
            transport.uploadLocalChanges(
                match { records -> records.any { it.itemId == "500" && it.dataJson?.contains("180") == true } }
            )
        }
    }
}
