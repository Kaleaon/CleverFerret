package com.universalmedialibrary.services.scanner

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.data.local.entity.ScanWorkItem
import com.universalmedialibrary.data.local.entity.ScanWorkItemState
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import com.universalmedialibrary.services.ingestion.RoomIncrementalStateStore
import com.universalmedialibrary.services.ingestion.SourceHealthMonitor
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ScanCheckpointResumabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var scanCheckpointDao: ScanCheckpointDao
    private lateinit var coordinator: ScanResumeCoordinator
    private lateinit var runner: ResumableScanRunner

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scanCheckpointDao = database.scanCheckpointDao()
        coordinator = ScanResumeCoordinator(scanCheckpointDao)
        runner = ResumableScanRunner(scanCheckpointDao, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `canonical ScanWorkItemState transitions enforce lifecycle invariants`() {
        assertThat(ScanWorkItemState.PENDING.canTransitionTo(ScanWorkItemState.CLAIMED)).isTrue()
        assertThat(ScanWorkItemState.PENDING.canTransitionTo(ScanWorkItemState.RUNNING)).isFalse()
        assertThat(ScanWorkItemState.CLAIMED.canTransitionTo(ScanWorkItemState.RUNNING)).isTrue()
        assertThat(ScanWorkItemState.CLAIMED.canTransitionTo(ScanWorkItemState.ORPHANED)).isTrue()
        assertThat(ScanWorkItemState.RUNNING.canTransitionTo(ScanWorkItemState.CHECKPOINTING)).isTrue()
        assertThat(ScanWorkItemState.CHECKPOINTING.canTransitionTo(ScanWorkItemState.RUNNING)).isTrue()
        assertThat(ScanWorkItemState.RUNNING.canTransitionTo(ScanWorkItemState.COMPLETED)).isTrue()
        assertThat(ScanWorkItemState.RUNNING.canTransitionTo(ScanWorkItemState.RETRYABLE_FAILED)).isTrue()
        assertThat(ScanWorkItemState.RUNNING.canTransitionTo(ScanWorkItemState.FATAL_FAILED)).isTrue()
        assertThat(ScanWorkItemState.ORPHANED.canTransitionTo(ScanWorkItemState.PENDING)).isTrue()
        assertThat(ScanWorkItemState.RETRYABLE_FAILED.canTransitionTo(ScanWorkItemState.PENDING)).isTrue()

        // Any non-terminal can transition to CANCELLED; terminal states cannot transition anywhere
        assertThat(ScanWorkItemState.RUNNING.canTransitionTo(ScanWorkItemState.CANCELLED)).isTrue()
        assertThat(ScanWorkItemState.COMPLETED.canTransitionTo(ScanWorkItemState.PENDING)).isFalse()
        assertThat(ScanWorkItemState.FATAL_FAILED.canTransitionTo(ScanWorkItemState.PENDING)).isFalse()
        assertThat(ScanWorkItemState.CANCELLED.canTransitionTo(ScanWorkItemState.PENDING)).isFalse()
    }

    @Test
    fun `RoomIncrementalStateStore persists tokens in SQLite and resumes IngestionPipeline`() = runBlocking {
        val storeA = RoomIncrementalStateStore(scanCheckpointDao)
        assertThat(storeA.getToken("plex-library-1")).isNull()

        val pipelineA = IngestionPipeline(
            sourceHealthMonitor = SourceHealthMonitor(),
            incrementalStateStore = storeA,
            metadataStagingRepository = mockk(relaxed = true)
        )
        val receivedTokens = mutableListOf<String?>()

        pipelineA.execute(
            sourceId = "plex-library-1",
            authenticate = { "auth" },
            fetchPage = { _, token ->
                receivedTokens.add(token)
                "page-1"
            },
            parse = { it },
            deduplicate = { it },
            enrichMetadata = { it },
            persist = { it },
            nextIncrementalToken = { "cursor-page-2" }
        )

        // Simulate restart with a fresh store + pipeline instance backed by the same SQLite database
        val storeB = RoomIncrementalStateStore(scanCheckpointDao)
        assertThat(storeB.getToken("plex-library-1")).isEqualTo("cursor-page-2")

        val pipelineB = IngestionPipeline(
            sourceHealthMonitor = SourceHealthMonitor(),
            incrementalStateStore = storeB,
            metadataStagingRepository = mockk(relaxed = true)
        )
        pipelineB.execute(
            sourceId = "plex-library-1",
            authenticate = { "auth" },
            fetchPage = { _, token ->
                receivedTokens.add(token)
                "page-2"
            },
            parse = { it },
            deduplicate = { it },
            enrichMetadata = { it },
            persist = { it },
            nextIncrementalToken = { "cursor-page-3" }
        )

        assertThat(receivedTokens).containsExactly(null, "cursor-page-2").inOrder()
        assertThat(storeB.getToken("plex-library-1")).isEqualTo("cursor-page-3")
    }

    @Test
    fun `ScanResumeCoordinator marks expired leases ORPHANED and requeues them to PENDING`() = runBlocking {
        val startTime = TEST_BASE_EPOCH_MS
        val session = ScanSession(
            sessionId = "session-orphan-test",
            scanRoot = "/storage/books",
            libraryId = 1L,
            startedAt = startTime,
            updatedAt = startTime,
            status = ScanSessionStatus.ACTIVE.name,
            totalEstimatedItems = 100
        )
        scanCheckpointDao.upsertSession(session)

        val expiredItem = ScanWorkItem(
            workItemId = "session-orphan-test:p0",
            sessionId = session.sessionId,
            partitionKey = "partition-0000",
            status = ScanWorkItemState.RUNNING.name,
            workerId = "dead-worker-1",
            leaseExpiresAt = startTime + LEASE_TTL_MS,
            createdAt = startTime,
            updatedAt = startTime
        )
        val retryableItem = ScanWorkItem(
            workItemId = "session-orphan-test:p1",
            sessionId = session.sessionId,
            partitionKey = "partition-0001",
            status = ScanWorkItemState.RETRYABLE_FAILED.name,
            retryCount = 1,
            maxRetries = 3,
            nextAttemptAt = startTime + RETRY_BACKOFF_MS,
            createdAt = startTime,
            updatedAt = startTime
        )
        scanCheckpointDao.insertWorkItems(listOf(expiredItem, retryableItem))

        // Advance time past both lease expiry and retry backoff
        val recoveryTime = startTime + LEASE_TTL_MS + RECOVERY_EXTRA_MS
        val plan = coordinator.inspectAndReconcileOnStartup(nowEpochMs = recoveryTime)

        assertThat(plan).isNotNull()
        assertThat(plan!!.orphanedRequeuedCount).isEqualTo(1)
        assertThat(plan.retryableRequeuedCount).isEqualTo(1)
        assertThat(plan.pendingWorkItems).hasSize(2)
        assertThat(plan.pendingWorkItems.all { it.status == ScanWorkItemState.PENDING.name }).isTrue()
        assertThat(plan.pendingWorkItems.all { it.workerId == null && it.leaseExpiresAt == null }).isTrue()
    }

    @Test
    fun `interrupted scan resumes from checkpoint with bounded replay and zero duplicates`() = runBlocking {
        val (libraryRoot, libraryId, files) = createTestLibrary()
        val config = testCheckpointConfig()
        var simulatedClock = TEST_BASE_EPOCH_MS

        // Pass 1: Simulate unclean process death mid-partition
        val processedPathsPass1 = runInterruptedFirstPass(libraryRoot, libraryId, files, config) {
            simulatedClock += PER_FILE_SIMULATED_MS
            simulatedClock
        }

        // Advance clock past lease expiry and measure startup resume latency (< 2.0s target)
        simulatedClock += LEASE_TTL_MS + RECOVERY_EXTRA_MS
        val resumeStartNanos = System.nanoTime()
        val resumePlan = coordinator.inspectAndReconcileOnStartup(nowEpochMs = simulatedClock)
        val resumeLatencyMs = (System.nanoTime() - resumeStartNanos) / NANOS_PER_MILLI

        assertThat(resumePlan).isNotNull()
        assertThat(resumePlan!!.orphanedRequeuedCount).isEqualTo(1)
        assertThat(resumeLatencyMs).isLessThan(MAX_RESUME_LATENCY_MS)

        // Pass 2: Resume scan to completion
        val processedPathsPass2 = mutableListOf<String>()
        val resumedResult = runner.executeLibraryScan(
            request = ResumableScanRequest(
                scanRoot = libraryRoot.absolutePath,
                libraryId = libraryId,
                files = files,
                config = config,
                workerId = "worker-pass-2",
                clock = {
                    simulatedClock += PER_FILE_SIMULATED_MS
                    simulatedClock
                }
            )
        ) { file ->
            processedPathsPass2.add(file.absolutePath)
            upsertMediaItem(libraryId, file)
        }

        assertResumedCompletionInvariants(resumedResult, processedPathsPass1, processedPathsPass2)
    }

    private suspend fun createTestLibrary(): Triple<File, Long, List<File>> {
        val libraryRoot = tempFolder.newFolder("large_library")
        val files = (1..TOTAL_TEST_FILES).map { index ->
            File(libraryRoot, "book_${index.toString().padStart(FILE_PAD_WIDTH, '0')}.epub").apply {
                writeText("content-$index")
            }
        }
        val libraryId = database.libraryDao().insertLibrary(
            Library(
                name = "Test Books",
                type = "BOOK",
                path = libraryRoot.absolutePath,
                dateModified = TEST_BASE_EPOCH_MS
            )
        )
        return Triple(libraryRoot, libraryId, files)
    }

    private fun testCheckpointConfig() = ScanCheckpointConfig(
        checkpointRecordInterval = TEST_CHECKPOINT_INTERVAL,
        checkpointTimeIntervalMs = TEST_CHECKPOINT_TIME_MS,
        leaseDurationMs = LEASE_TTL_MS,
        partitionSize = TEST_PARTITION_SIZE
    )

    private suspend fun runInterruptedFirstPass(
        libraryRoot: File,
        libraryId: Long,
        files: List<File>,
        config: ScanCheckpointConfig,
        clock: () -> Long
    ): List<String> {
        var processedBeforeCrash = 0
        val processedPaths = mutableListOf<String>()
        val crashResult = runCatching {
            runner.executeLibraryScan(
                request = ResumableScanRequest(
                    scanRoot = libraryRoot.absolutePath,
                    libraryId = libraryId,
                    files = files,
                    config = config,
                    workerId = "worker-pass-1",
                    clock = clock
                )
            ) { file ->
                if (processedBeforeCrash == CRASH_AFTER_FILES) {
                    throw SimulatedProcessDeathException("Simulated process kill mid-partition")
                }
                processedBeforeCrash++
                processedPaths.add(file.absolutePath)
                upsertMediaItem(libraryId, file)
            }
        }
        assertThat(crashResult.exceptionOrNull()).isInstanceOf(SimulatedProcessDeathException::class.java)
        return processedPaths
    }

    private suspend fun assertResumedCompletionInvariants(
        resumedResult: ResumableScanResult,
        processedPathsPass1: List<String>,
        processedPathsPass2: List<String>
    ) {
        assertThat(resumedResult.resumed).isTrue()
        assertThat(resumedResult.completed).isTrue()

        val replayedCount = processedPathsPass2.count { it in processedPathsPass1 }
        val simulatedReplayWindowMs = replayedCount * PER_FILE_SIMULATED_MS
        assertThat(replayedCount).isAtMost(TEST_CHECKPOINT_INTERVAL)
        assertThat(simulatedReplayWindowMs).isLessThan(MAX_REPLAY_WINDOW_MS)

        val persistedItems = database.mediaItemDao().getAllMediaItems()
        assertThat(persistedItems).hasSize(TOTAL_TEST_FILES)
        assertThat(persistedItems.map { it.filePath }.distinct()).hasSize(TOTAL_TEST_FILES)

        val finalSession = scanCheckpointDao.getSessionById(resumedResult.sessionId)
        assertThat(finalSession?.status).isEqualTo(ScanSessionStatus.COMPLETED.name)
        val finalWorkItems = scanCheckpointDao.getWorkItemsForSession(resumedResult.sessionId)
        assertThat(finalWorkItems).hasSize(EXPECTED_PARTITION_COUNT)
        assertThat(finalWorkItems.all { it.status == ScanWorkItemState.COMPLETED.name }).isTrue()
    }

    private suspend fun upsertMediaItem(libraryId: Long, file: File): Long {
        val existing = database.mediaItemDao().getItemByPath(file.absolutePath)
        if (existing != null) return existing.itemId
        return database.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = file.absolutePath,
                fileName = file.name,
                fileExtension = file.extension,
                fileSize = file.length(),
                lastModified = file.lastModified(),
                mediaType = "BOOK"
            )
        )
    }

    private class SimulatedProcessDeathException(message: String) : RuntimeException(message)

    companion object {
        private const val TEST_BASE_EPOCH_MS = 1_700_000_000_000L
        private const val LEASE_TTL_MS = 60_000L
        private const val RETRY_BACKOFF_MS = 5_000L
        private const val RECOVERY_EXTRA_MS = 1_000L
        private const val TOTAL_TEST_FILES = 120
        private const val FILE_PAD_WIDTH = 4
        private const val TEST_CHECKPOINT_INTERVAL = 15
        private const val TEST_CHECKPOINT_TIME_MS = 10_000L
        private const val TEST_PARTITION_SIZE = 40
        private const val EXPECTED_PARTITION_COUNT = 3
        private const val CRASH_AFTER_FILES = 52
        private const val PER_FILE_SIMULATED_MS = 50L
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val MAX_RESUME_LATENCY_MS = 2_000L
        private const val MAX_REPLAY_WINDOW_MS = 30_000L
    }
}
