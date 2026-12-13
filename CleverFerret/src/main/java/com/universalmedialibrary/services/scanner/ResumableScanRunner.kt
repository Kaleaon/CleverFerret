package com.universalmedialibrary.services.scanner

import com.universalmedialibrary.data.local.dao.ScanCheckpointCommitBundle
import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import com.universalmedialibrary.data.local.entity.ScanMutationJournal
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.data.local.entity.ScanWorkItem
import com.universalmedialibrary.data.local.entity.ScanWorkItemState
import com.universalmedialibrary.utils.sha1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Configuration controlling checkpoint cadence, lease TTL, and partition sizing.
 */
data class ScanCheckpointConfig(
    val checkpointRecordInterval: Int = DEFAULT_CHECKPOINT_RECORD_INTERVAL,
    val checkpointTimeIntervalMs: Long = DEFAULT_CHECKPOINT_TIME_INTERVAL_MS,
    val leaseDurationMs: Long = DEFAULT_LEASE_DURATION_MS,
    val partitionSize: Int = DEFAULT_PARTITION_SIZE,
    val retryBackoffMs: Long = DEFAULT_RETRY_BACKOFF_MS
) {
    companion object {
        const val DEFAULT_CHECKPOINT_RECORD_INTERVAL = 25
        const val DEFAULT_CHECKPOINT_TIME_INTERVAL_MS = 10_000L
        const val DEFAULT_LEASE_DURATION_MS = 60_000L
        const val DEFAULT_PARTITION_SIZE = 50
        const val DEFAULT_RETRY_BACKOFF_MS = 5_000L
    }
}

/**
 * Parameters for executing or resuming a partitioned library scan.
 */
data class ResumableScanRequest(
    val scanRoot: String,
    val libraryId: Long?,
    val files: List<File>,
    val config: ScanCheckpointConfig = ScanCheckpointConfig(),
    val workerId: String = UUID.randomUUID().toString(),
    val clock: () -> Long = System::currentTimeMillis
)

/**
 * Summary metrics returned upon completion of a resumable scan run.
 */
data class ResumableScanResult(
    val sessionId: String,
    val resumed: Boolean,
    val processedCount: Int,
    val skippedAlreadyJournaledCount: Int,
    val checkpointCommits: Int,
    val completed: Boolean
)

/**
 * Executes partitioned library scans with atomic cursor/work-item/journal checkpointing
 * and idempotent replay safety.
 */
@Singleton
class ResumableScanRunner @Inject constructor(
    private val scanCheckpointDao: ScanCheckpointDao,
    private val scanResumeCoordinator: ScanResumeCoordinator
) {

    suspend fun executeLibraryScan(
        request: ResumableScanRequest,
        processFile: suspend (File) -> Long?
    ): ResumableScanResult {
        val sortedFiles = request.files.sortedBy { it.absolutePath }
        val context = prepareExecutionContext(request, sortedFiles)
        val tracker = RunTracker(sessionProcessed = context.session.processedItems)
        val workCtx = WorkExecutionContext(request, context.session, tracker, processFile)

        for (workItem in context.pendingWorkItems) {
            currentCoroutineContext().ensureActive()
            val partitionFiles = selectFilesForPartition(sortedFiles, workItem)
            executeWorkItem(workCtx, workItem, partitionFiles)
        }

        val completed = finalizeSessionIfDrained(context.session.sessionId, request.clock())
        return ResumableScanResult(
            sessionId = context.session.sessionId,
            resumed = context.resumed,
            processedCount = tracker.newlyProcessed,
            skippedAlreadyJournaledCount = tracker.skippedJournaled,
            checkpointCommits = tracker.checkpointCommits,
            completed = completed
        )
    }

    private suspend fun prepareExecutionContext(
        request: ResumableScanRequest,
        sortedFiles: List<File>
    ): ExecutionContext {
        val now = request.clock()
        val resumePlan = scanResumeCoordinator.reconcileSessionByRoot(request.scanRoot, now)
        if (resumePlan != null) {
            return ExecutionContext(
                session = resumePlan.session,
                pendingWorkItems = resumePlan.pendingWorkItems,
                resumed = true
            )
        }

        val sessionId = UUID.randomUUID().toString()
        val session = ScanSession(
            sessionId = sessionId,
            scanRoot = request.scanRoot,
            libraryId = request.libraryId,
            scanType = ScanSession.SCAN_TYPE_LIBRARY,
            startedAt = now,
            updatedAt = now,
            status = ScanSessionStatus.ACTIVE.name,
            totalEstimatedItems = sortedFiles.size,
            processedItems = 0
        )
        scanCheckpointDao.upsertSession(session)

        val workItems = buildWorkItems(sessionId, sortedFiles, request.config.partitionSize, now)
        if (workItems.isNotEmpty()) {
            scanCheckpointDao.insertWorkItems(workItems)
        }
        return ExecutionContext(session = session, pendingWorkItems = workItems, resumed = false)
    }

    private fun buildWorkItems(
        sessionId: String,
        sortedFiles: List<File>,
        partitionSize: Int,
        nowEpochMs: Long
    ): List<ScanWorkItem> {
        if (sortedFiles.isEmpty()) return emptyList()
        val safeChunkSize = partitionSize.coerceAtLeast(1)
        return sortedFiles.chunked(safeChunkSize).mapIndexed { index, chunk ->
            val partitionKey = "partition-${index.toString().padStart(PARTITION_PAD_WIDTH, '0')}"
            ScanWorkItem(
                workItemId = "$sessionId:$partitionKey",
                sessionId = sessionId,
                partitionKey = partitionKey,
                contentRangeStart = chunk.first().absolutePath,
                contentRangeEnd = chunk.last().absolutePath,
                status = ScanWorkItemState.PENDING.name,
                totalCount = chunk.size,
                createdAt = nowEpochMs,
                updatedAt = nowEpochMs
            )
        }
    }

    private fun selectFilesForPartition(sortedFiles: List<File>, workItem: ScanWorkItem): List<File> {
        val start = workItem.contentRangeStart ?: return emptyList()
        val end = workItem.contentRangeEnd ?: return emptyList()
        return sortedFiles.filter { file ->
            val path = file.absolutePath
            path >= start && path <= end
        }
    }

    private suspend fun executeWorkItem(
        ctx: WorkExecutionContext,
        workItem: ScanWorkItem,
        partitionFiles: List<File>
    ) {
        val startNow = ctx.request.clock()
        val leaseExpiry = startNow + ctx.request.config.leaseDurationMs
        val claimed = scanCheckpointDao.claimWorkItem(workItem.workItemId, ctx.request.workerId, leaseExpiry, startNow)
        if (claimed == 0) return

        val started = scanCheckpointDao.markWorkItemRunning(workItem.workItemId, ctx.request.workerId, leaseExpiry, startNow)
        if (started == 0) return

        val state = PartitionProgress(
            processedCount = workItem.processedCount,
            lastEntryKey = workItem.lastEntryKey,
            lastCheckpointAt = startNow
        )

        try {
            processPartitionFiles(ctx, workItem, partitionFiles, state)
            flushPendingCheckpoint(ctx, workItem, state)
            scanCheckpointDao.markWorkItemCompleted(
                workItemId = workItem.workItemId,
                processedCount = state.processedCount,
                lastEntryKey = state.lastEntryKey,
                updatedAt = ctx.request.clock()
            )
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                flushPendingCheckpoint(ctx, workItem, state)
            }
            throw ce
        } catch (ioe: IOException) {
            val failNow = ctx.request.clock()
            val backoff = ctx.request.config.retryBackoffMs * (workItem.retryCount + 1)
            scanCheckpointDao.markWorkItemRetryableFailed(
                workItemId = workItem.workItemId,
                nextAttemptAt = failNow + backoff,
                errorMessage = ioe.message,
                updatedAt = failNow
            )
        }
    }

    private suspend fun processPartitionFiles(
        ctx: WorkExecutionContext,
        workItem: ScanWorkItem,
        partitionFiles: List<File>,
        state: PartitionProgress
    ) {
        for (file in partitionFiles) {
            currentCoroutineContext().ensureActive()
            processSingleFile(ctx, workItem, file, state)
        }
    }

    private suspend fun processSingleFile(
        ctx: WorkExecutionContext,
        workItem: ScanWorkItem,
        file: File,
        state: PartitionProgress
    ) {
        val entryKey = file.absolutePath
        if (state.lastEntryKey != null && entryKey <= state.lastEntryKey!!) {
            return
        }

        val idempotencyKey = buildIdempotencyKey(file)
        if (scanCheckpointDao.getJournalByIdempotencyKey(idempotencyKey) != null) {
            ctx.tracker.skippedJournaled++
            state.lastEntryKey = entryKey
            return
        }

        val mediaItemId = ctx.processFile(file)
        val now = ctx.request.clock()
        state.pendingJournal.add(
            ScanMutationJournal(
                sessionId = ctx.session.sessionId,
                workItemId = workItem.workItemId,
                idempotencyKey = idempotencyKey,
                entityPath = entryKey,
                mutationType = if (mediaItemId != null) {
                    ScanMutationJournal.MUTATION_UPSERT_MEDIA_ITEM
                } else {
                    ScanMutationJournal.MUTATION_SKIP_EXISTING
                },
                mediaItemId = mediaItemId,
                createdAt = now
            )
        )
        state.processedCount++
        state.sinceLastCommit++
        state.lastEntryKey = entryKey
        ctx.tracker.newlyProcessed++
        ctx.tracker.sessionProcessed++

        if (shouldCommitCheckpoint(state, ctx.request.config, now)) {
            flushPendingCheckpoint(ctx, workItem, state)
        }
    }

    private fun shouldCommitCheckpoint(
        state: PartitionProgress,
        config: ScanCheckpointConfig,
        nowEpochMs: Long
    ): Boolean {
        val countReached = state.sinceLastCommit >= config.checkpointRecordInterval
        val timeReached = state.sinceLastCommit > 0 &&
            (nowEpochMs - state.lastCheckpointAt) >= config.checkpointTimeIntervalMs
        return countReached || timeReached
    }

    private suspend fun flushPendingCheckpoint(
        ctx: WorkExecutionContext,
        workItem: ScanWorkItem,
        state: PartitionProgress
    ) {
        if (state.pendingJournal.isEmpty() && state.sinceLastCommit == 0) return
        val now = ctx.request.clock()
        val cursorValue = state.lastEntryKey ?: workItem.contentRangeEnd ?: ctx.session.scanRoot
        val existingCheckpoint = scanCheckpointDao.getCheckpoint(
            sessionId = ctx.session.sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_FILE_PATH
        )
        val checkpoint = ScanCursorCheckpoint(
            id = existingCheckpoint?.id ?: 0L,
            sessionId = ctx.session.sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_FILE_PATH,
            cursorValue = cursorValue,
            highWatermark = ctx.tracker.sessionProcessed.toLong(),
            updatedAt = now,
            version = (existingCheckpoint?.version ?: 0) + 1
        )
        val bundle = ScanCheckpointCommitBundle(
            sessionId = ctx.session.sessionId,
            workItemId = workItem.workItemId,
            checkpoint = checkpoint,
            workItemProcessedCount = state.processedCount,
            sessionProcessedItems = ctx.tracker.sessionProcessed,
            lastEntryKey = state.lastEntryKey,
            leaseExpiresAt = now + ctx.request.config.leaseDurationMs,
            updatedAt = now,
            journalEntries = state.pendingJournal.toList()
        )
        scanCheckpointDao.commitCheckpointBundle(bundle)
        state.pendingJournal.clear()
        state.sinceLastCommit = 0
        state.lastCheckpointAt = now
        ctx.tracker.checkpointCommits++
    }

    private suspend fun finalizeSessionIfDrained(sessionId: String, nowEpochMs: Long): Boolean {
        val items = scanCheckpointDao.getWorkItemsForSession(sessionId)
        val allTerminal = items.all { it.stateEnum().isTerminal }
        if (allTerminal) {
            scanCheckpointDao.updateSessionStatus(
                sessionId = sessionId,
                status = ScanSessionStatus.COMPLETED.name,
                updatedAt = nowEpochMs,
                completedAt = nowEpochMs
            )
        }
        return allTerminal
    }

    private data class ExecutionContext(
        val session: ScanSession,
        val pendingWorkItems: List<ScanWorkItem>,
        val resumed: Boolean
    )

    private class WorkExecutionContext(
        val request: ResumableScanRequest,
        val session: ScanSession,
        val tracker: RunTracker,
        val processFile: suspend (File) -> Long?
    )

    private class RunTracker(
        var sessionProcessed: Int = 0,
        var newlyProcessed: Int = 0,
        var skippedJournaled: Int = 0,
        var checkpointCommits: Int = 0
    )

    private class PartitionProgress(
        var processedCount: Int,
        var lastEntryKey: String?,
        var lastCheckpointAt: Long,
        var sinceLastCommit: Int = 0,
        val pendingJournal: MutableList<ScanMutationJournal> = mutableListOf()
    )

    companion object {
        private const val PARTITION_PAD_WIDTH = 4

        fun buildIdempotencyKey(file: File): String =
            "${file.absolutePath}|${file.length()}|${file.lastModified()}".sha1()
    }
}
