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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Configuration controlling checkpoint cadence, lease TTL, partition sizing, and retry bounds.
 */
data class ScanCheckpointConfig(
    val checkpointRecordInterval: Int = DEFAULT_CHECKPOINT_RECORD_INTERVAL,
    val checkpointTimeIntervalMs: Long = DEFAULT_CHECKPOINT_TIME_INTERVAL_MS,
    val leaseDurationMs: Long = DEFAULT_LEASE_DURATION_MS,
    val partitionSize: Int = DEFAULT_PARTITION_SIZE,
    val retryBackoffMs: Long = DEFAULT_RETRY_BACKOFF_MS,
    val maxItemRetries: Int = ScanWorkItem.DEFAULT_MAX_RETRIES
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
 * Outcome returned by a scan item processor so [ResumableScanRunner] can journal
 * successful mutations, skips, or durable cataloging failures / dead letters.
 */
sealed class ScanItemOutcome {
    data class Upserted(val mediaItemId: Long) : ScanItemOutcome()
    data object Skipped : ScanItemOutcome()
    data class Failed(
        val errorMessage: String,
        val retryable: Boolean = true
    ) : ScanItemOutcome()
}

/**
 * Generic deterministic entry processed by [ResumableScanRunner].
 */
data class ResumableScanEntry<T>(
    val entryKey: String,
    val idempotencyKey: String,
    val partitionGroup: String? = null,
    val payload: T
)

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
 * Parameters for executing or resuming a device-wide (`SCAN_TYPE_ALL_MEDIA`) scan.
 */
data class ResumableAllMediaScanRequest<T>(
    val entries: List<ResumableScanEntry<T>>,
    val scanRoot: String = ResumableScanRunner.ALL_MEDIA_SCAN_ROOT,
    val config: ScanCheckpointConfig = ScanCheckpointConfig(),
    val workerId: String = UUID.randomUUID().toString(),
    val clock: () -> Long = System::currentTimeMillis
)

/**
 * Durable failure record stored in `scan_cursor_checkpoints` under
 * [ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE].
 */
@Serializable
data class ScanFailureRecord(
    val entityPath: String,
    val attempts: Int,
    val maxRetries: Int,
    val deadLetter: Boolean,
    val lastError: String,
    val lastFailedAt: Long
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
    val completed: Boolean,
    val failedCount: Int = 0,
    val deadLetterCount: Int = 0
)

/**
 * Executes partitioned library and device-wide scans with atomic cursor/work-item/journal
 * checkpointing, idempotent replay safety, and bounded failure/dead-letter recording.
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
        return executeLibraryScanWithOutcome(request) { file ->
            val mediaItemId = processFile(file)
            if (mediaItemId != null) {
                ScanItemOutcome.Upserted(mediaItemId)
            } else {
                ScanItemOutcome.Skipped
            }
        }
    }

    suspend fun executeLibraryScanWithOutcome(
        request: ResumableScanRequest,
        processFile: suspend (File) -> ScanItemOutcome
    ): ResumableScanResult {
        val entries = request.files.map { file ->
            ResumableScanEntry(
                entryKey = file.absolutePath,
                idempotencyKey = buildIdempotencyKey(file),
                partitionGroup = null,
                payload = file
            )
        }
        return executePartitionedScan(
            params = PartitionedScanParams(
                scanRoot = request.scanRoot,
                libraryId = request.libraryId,
                scanType = ScanSession.SCAN_TYPE_LIBRARY,
                entries = entries,
                config = request.config,
                workerId = request.workerId,
                clock = request.clock
            )
        ) { entry ->
            processFile(entry.payload)
        }
    }

    suspend fun <T> executeAllMediaScan(
        request: ResumableAllMediaScanRequest<T>,
        processEntry: suspend (ResumableScanEntry<T>) -> ScanItemOutcome
    ): ResumableScanResult {
        return executePartitionedScan(
            params = PartitionedScanParams(
                scanRoot = request.scanRoot,
                libraryId = null,
                scanType = ScanSession.SCAN_TYPE_ALL_MEDIA,
                entries = request.entries,
                config = request.config,
                workerId = request.workerId,
                clock = request.clock
            ),
            processEntry = processEntry
        )
    }

    private suspend fun <T> executePartitionedScan(
        params: PartitionedScanParams<T>,
        processEntry: suspend (ResumableScanEntry<T>) -> ScanItemOutcome
    ): ResumableScanResult {
        val sortedEntries = params.entries.sortedWith(
            compareBy<ResumableScanEntry<T>> { it.partitionGroup.orEmpty() }
                .thenBy { it.entryKey }
        )
        val context = prepareExecutionContext(params, sortedEntries)
        val tracker = RunTracker(sessionProcessed = context.session.processedItems)
        val workCtx = WorkExecutionContext(params, context.session, tracker, processEntry)

        for (workItem in context.pendingWorkItems) {
            currentCoroutineContext().ensureActive()
            val partitionEntries = selectEntriesForPartition(sortedEntries, workItem)
            executeWorkItem(workCtx, workItem, partitionEntries)
        }

        val completed = finalizeSessionIfDrained(context.session.sessionId, params.clock())
        return ResumableScanResult(
            sessionId = context.session.sessionId,
            resumed = context.resumed,
            processedCount = tracker.newlyProcessed,
            skippedAlreadyJournaledCount = tracker.skippedJournaled,
            checkpointCommits = tracker.checkpointCommits,
            completed = completed,
            failedCount = tracker.failedCount,
            deadLetterCount = tracker.deadLetterCount
        )
    }

    private suspend fun <T> prepareExecutionContext(
        params: PartitionedScanParams<T>,
        sortedEntries: List<ResumableScanEntry<T>>
    ): ExecutionContext {
        val now = params.clock()
        val resumePlan = scanResumeCoordinator.reconcileSessionByRoot(params.scanRoot, now)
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
            scanRoot = params.scanRoot,
            libraryId = params.libraryId,
            scanType = params.scanType,
            startedAt = now,
            updatedAt = now,
            status = ScanSessionStatus.ACTIVE.name,
            totalEstimatedItems = sortedEntries.size,
            processedItems = 0
        )
        scanCheckpointDao.upsertSession(session)

        val workItems = buildWorkItems(sessionId, sortedEntries, params.config.partitionSize, now)
        if (workItems.isNotEmpty()) {
            scanCheckpointDao.insertWorkItems(workItems)
        }
        return ExecutionContext(session = session, pendingWorkItems = workItems, resumed = false)
    }

    private fun <T> buildWorkItems(
        sessionId: String,
        sortedEntries: List<ResumableScanEntry<T>>,
        partitionSize: Int,
        nowEpochMs: Long
    ): List<ScanWorkItem> {
        if (sortedEntries.isEmpty()) return emptyList()
        val safeChunkSize = partitionSize.coerceAtLeast(1)
        val hasGroups = sortedEntries.any { !it.partitionGroup.isNullOrBlank() }
        if (!hasGroups) {
            return chunkEntriesToWorkItems(sessionId, DEFAULT_PARTITION_PREFIX, sortedEntries, safeChunkSize, nowEpochMs)
        }
        val grouped = sortedEntries.groupBy { it.partitionGroup.orEmpty().ifBlank { DEFAULT_PARTITION_PREFIX } }
        return grouped.entries.sortedBy { it.key }.flatMap { (group, groupEntries) ->
            chunkEntriesToWorkItems(sessionId, group, groupEntries, safeChunkSize, nowEpochMs)
        }
    }

    private fun <T> chunkEntriesToWorkItems(
        sessionId: String,
        prefix: String,
        entries: List<ResumableScanEntry<T>>,
        chunkSize: Int,
        nowEpochMs: Long
    ): List<ScanWorkItem> {
        return entries.chunked(chunkSize).mapIndexed { index, chunk ->
            val partitionKey = "$prefix-${index.toString().padStart(PARTITION_PAD_WIDTH, '0')}"
            ScanWorkItem(
                workItemId = "$sessionId:$partitionKey",
                sessionId = sessionId,
                partitionKey = partitionKey,
                contentRangeStart = chunk.first().entryKey,
                contentRangeEnd = chunk.last().entryKey,
                status = ScanWorkItemState.PENDING.name,
                totalCount = chunk.size,
                createdAt = nowEpochMs,
                updatedAt = nowEpochMs
            )
        }
    }

    private fun <T> selectEntriesForPartition(
        sortedEntries: List<ResumableScanEntry<T>>,
        workItem: ScanWorkItem
    ): List<ResumableScanEntry<T>> {
        val start = workItem.contentRangeStart ?: return emptyList()
        val end = workItem.contentRangeEnd ?: return emptyList()
        val groupPrefix = workItem.partitionKey.substringBeforeLast('-', "")
        val filterByGroup = groupPrefix.isNotBlank() && groupPrefix != DEFAULT_PARTITION_PREFIX
        return sortedEntries.filter { entry ->
            val matchesGroup = !filterByGroup || entry.partitionGroup == groupPrefix
            matchesGroup && entry.entryKey >= start && entry.entryKey <= end
        }
    }

    private suspend fun <T> executeWorkItem(
        ctx: WorkExecutionContext<T>,
        workItem: ScanWorkItem,
        partitionEntries: List<ResumableScanEntry<T>>
    ) {
        val startNow = ctx.params.clock()
        val leaseExpiry = startNow + ctx.params.config.leaseDurationMs
        val claimed = scanCheckpointDao.claimWorkItem(workItem.workItemId, ctx.params.workerId, leaseExpiry, startNow)
        if (claimed == 0) return

        val started = scanCheckpointDao.markWorkItemRunning(workItem.workItemId, ctx.params.workerId, leaseExpiry, startNow)
        if (started == 0) return

        val state = PartitionProgress(
            workItem = workItem,
            processedCount = workItem.processedCount,
            lastEntryKey = workItem.lastEntryKey,
            lastCheckpointAt = startNow
        )

        try {
            processPartitionEntries(ctx, workItem, partitionEntries, state)
            flushPendingCheckpoint(ctx, workItem, state)
            scanCheckpointDao.markWorkItemCompleted(
                workItemId = workItem.workItemId,
                processedCount = state.processedCount,
                lastEntryKey = state.lastEntryKey,
                updatedAt = ctx.params.clock()
            )
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                flushPendingCheckpoint(ctx, workItem, state)
            }
            throw ce
        } catch (ioe: IOException) {
            val failNow = ctx.params.clock()
            val backoff = ctx.params.config.retryBackoffMs * (workItem.retryCount + 1)
            scanCheckpointDao.markWorkItemRetryableFailed(
                workItemId = workItem.workItemId,
                nextAttemptAt = failNow + backoff,
                errorMessage = ioe.message,
                updatedAt = failNow
            )
        }
    }

    private suspend fun <T> processPartitionEntries(
        ctx: WorkExecutionContext<T>,
        workItem: ScanWorkItem,
        partitionEntries: List<ResumableScanEntry<T>>,
        state: PartitionProgress
    ) {
        for (entry in partitionEntries) {
            currentCoroutineContext().ensureActive()
            processSingleEntry(ctx, workItem, entry, state)
        }
    }

    private suspend fun <T> processSingleEntry(
        ctx: WorkExecutionContext<T>,
        workItem: ScanWorkItem,
        entry: ResumableScanEntry<T>,
        state: PartitionProgress
    ) {
        if (state.lastEntryKey != null && entry.entryKey <= state.lastEntryKey!!) {
            return
        }

        val existingJournal = scanCheckpointDao.getJournalByIdempotencyKey(entry.idempotencyKey)
        if (existingJournal != null &&
            existingJournal.mutationType != ScanMutationJournal.MUTATION_CATALOG_RETRYABLE_FAILURE
        ) {
            ctx.tracker.skippedJournaled++
            state.lastEntryKey = entry.entryKey
            return
        }

        val outcome = ctx.processEntry(entry)
        val now = ctx.params.clock()
        applyEntryOutcome(ctx, entry, outcome, state, now)

        if (shouldCommitCheckpoint(state, ctx.params.config, now)) {
            flushPendingCheckpoint(ctx, workItem, state)
        }
    }

    private suspend fun <T> applyEntryOutcome(
        ctx: WorkExecutionContext<T>,
        entry: ResumableScanEntry<T>,
        outcome: ScanItemOutcome,
        state: PartitionProgress,
        now: Long
    ) {
        when (outcome) {
            is ScanItemOutcome.Upserted -> {
                state.pendingJournal.add(
                    ScanMutationJournal(
                        sessionId = ctx.session.sessionId,
                        workItemId = state.workItem.workItemId,
                        idempotencyKey = entry.idempotencyKey,
                        entityPath = entry.entryKey,
                        mutationType = ScanMutationJournal.MUTATION_UPSERT_MEDIA_ITEM,
                        mediaItemId = outcome.mediaItemId,
                        createdAt = now
                    )
                )
                advanceProgress(ctx, state, entry.entryKey)
            }
            ScanItemOutcome.Skipped -> {
                state.pendingJournal.add(
                    ScanMutationJournal(
                        sessionId = ctx.session.sessionId,
                        workItemId = state.workItem.workItemId,
                        idempotencyKey = entry.idempotencyKey,
                        entityPath = entry.entryKey,
                        mutationType = ScanMutationJournal.MUTATION_SKIP_EXISTING,
                        mediaItemId = null,
                        createdAt = now
                    )
                )
                advanceProgress(ctx, state, entry.entryKey)
            }
            is ScanItemOutcome.Failed -> {
                recordCatalogFailure(ctx, entry, outcome, state, now)
            }
        }
    }

    private fun <T> advanceProgress(
        ctx: WorkExecutionContext<T>,
        state: PartitionProgress,
        entryKey: String
    ) {
        state.processedCount++
        state.sinceLastCommit++
        state.lastEntryKey = entryKey
        ctx.tracker.newlyProcessed++
        ctx.tracker.sessionProcessed++
    }

    private suspend fun <T> recordCatalogFailure(
        ctx: WorkExecutionContext<T>,
        entry: ResumableScanEntry<T>,
        failure: ScanItemOutcome.Failed,
        state: PartitionProgress,
        now: Long
    ) {
        val failureSessionId = failureSessionIdForKey(entry.idempotencyKey)
        val existingCheckpoint = scanCheckpointDao.getCheckpoint(
            sessionId = failureSessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE
        )
        val maxRetries = ctx.params.config.maxItemRetries.coerceAtLeast(1)
        val attempts = (existingCheckpoint?.highWatermark ?: 0L).toInt() + 1
        val isDeadLetter = !failure.retryable || attempts >= maxRetries

        val record = ScanFailureRecord(
            entityPath = entry.entryKey,
            attempts = attempts,
            maxRetries = maxRetries,
            deadLetter = isDeadLetter,
            lastError = failure.errorMessage,
            lastFailedAt = now
        )
        scanCheckpointDao.upsertCheckpoint(
            ScanCursorCheckpoint(
                id = existingCheckpoint?.id ?: 0L,
                sessionId = failureSessionId,
                cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE,
                cursorValue = failureJson.encodeToString(record),
                highWatermark = attempts.toLong(),
                updatedAt = now,
                version = (existingCheckpoint?.version ?: 0) + 1
            )
        )

        val journalKey = if (isDeadLetter) {
            entry.idempotencyKey
        } else {
            "${entry.idempotencyKey}:retry:$attempts"
        }
        val mutationType = if (isDeadLetter) {
            ScanMutationJournal.MUTATION_CATALOG_DEAD_LETTER
        } else {
            ScanMutationJournal.MUTATION_CATALOG_RETRYABLE_FAILURE
        }
        state.pendingJournal.add(
            ScanMutationJournal(
                sessionId = ctx.session.sessionId,
                workItemId = state.workItem.workItemId,
                idempotencyKey = journalKey,
                entityPath = entry.entryKey,
                mutationType = mutationType,
                mediaItemId = null,
                createdAt = now
            )
        )
        state.sinceLastCommit++
        state.lastEntryKey = entry.entryKey
        ctx.tracker.failedCount++
        if (isDeadLetter) {
            ctx.tracker.deadLetterCount++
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

    private suspend fun <T> flushPendingCheckpoint(
        ctx: WorkExecutionContext<T>,
        workItem: ScanWorkItem,
        state: PartitionProgress
    ) {
        if (state.pendingJournal.isEmpty() && state.sinceLastCommit == 0) return
        val now = ctx.params.clock()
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
            leaseExpiresAt = now + ctx.params.config.leaseDurationMs,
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

    private data class PartitionedScanParams<T>(
        val scanRoot: String,
        val libraryId: Long?,
        val scanType: String,
        val entries: List<ResumableScanEntry<T>>,
        val config: ScanCheckpointConfig,
        val workerId: String,
        val clock: () -> Long
    )

    private data class ExecutionContext(
        val session: ScanSession,
        val pendingWorkItems: List<ScanWorkItem>,
        val resumed: Boolean
    )

    private class WorkExecutionContext<T>(
        val params: PartitionedScanParams<T>,
        val session: ScanSession,
        val tracker: RunTracker,
        val processEntry: suspend (ResumableScanEntry<T>) -> ScanItemOutcome
    )

    private class RunTracker(
        var sessionProcessed: Int = 0,
        var newlyProcessed: Int = 0,
        var skippedJournaled: Int = 0,
        var checkpointCommits: Int = 0,
        var failedCount: Int = 0,
        var deadLetterCount: Int = 0
    )

    private class PartitionProgress(
        val workItem: ScanWorkItem,
        var processedCount: Int,
        var lastEntryKey: String?,
        var lastCheckpointAt: Long,
        var sinceLastCommit: Int = 0,
        val pendingJournal: MutableList<ScanMutationJournal> = mutableListOf()
    )

    companion object {
        const val ALL_MEDIA_SCAN_ROOT = "device://all_media"
        private const val DEFAULT_PARTITION_PREFIX = "partition"
        private const val FAILURE_SESSION_PREFIX = "failure:"
        private const val PARTITION_PAD_WIDTH = 4

        private val failureJson = Json { ignoreUnknownKeys = true }

        fun buildIdempotencyKey(file: File): String =
            "${file.absolutePath}|${file.length()}|${file.lastModified()}".sha1()

        fun buildEntryIdempotencyKey(entryKey: String, size: Long, lastModified: Long): String =
            "$entryKey|$size|$lastModified".sha1()

        fun failureSessionIdForKey(idempotencyKey: String): String =
            "$FAILURE_SESSION_PREFIX$idempotencyKey"
    }
}
