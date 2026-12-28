package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import com.universalmedialibrary.data.local.entity.ScanWorkItem
import com.universalmedialibrary.services.scanner.ResumableScanRunner
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Durable record of a cataloging pipeline stage failure persisted in
 * `scan_cursor_checkpoints` under [ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE].
 */
@Serializable
data class PipelineStageFailureRecord(
    val filePath: String,
    val mediaType: String,
    val stage: String,
    val errors: List<String>,
    val attempts: Int,
    val maxRetries: Int,
    val deadLetter: Boolean,
    val failedAt: Long
)

/**
 * [PipelineStageInterceptor] that durably persists stage failure reasons and bounded retry
 * state via [ScanCheckpointDao] without requiring any Room schema migration.
 */
class PipelineFailurePersistenceInterceptor(
    private val scanCheckpointDao: ScanCheckpointDao,
    private val maxRetries: Int = ScanWorkItem.DEFAULT_MAX_RETRIES,
    private val clock: () -> Long = System::currentTimeMillis
) : PipelineStageInterceptor {

    override val id: String = INTERCEPTOR_ID
    override val priority: Int = Int.MIN_VALUE

    override suspend fun onStageError(
        stage: PipelineStage,
        context: CatalogingPipelineContext,
        error: Throwable?
    ): CatalogingPipelineContext {
        val now = clock()
        val sessionId = sessionIdForFilePath(
            ResumableScanRunner.buildIdempotencyKey(context.file)
        )
        val reasons = buildList {
            addAll(context.errors)
            val errMsg = error?.message
            if (!errMsg.isNullOrBlank() && errMsg !in context.errors) {
                add(errMsg)
            }
            if (isEmpty()) {
                add("Stage ${stage.name} failed without detailed error message")
            }
        }

        runCatching {
            val existing = scanCheckpointDao.getCheckpoint(
                sessionId = sessionId,
                cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE
            )
            val safeMaxRetries = maxRetries.coerceAtLeast(1)
            val attempts = (existing?.highWatermark ?: 0L).toInt() + 1
            val record = PipelineStageFailureRecord(
                filePath = context.file.absolutePath,
                mediaType = context.mediaType,
                stage = stage.name,
                errors = reasons,
                attempts = attempts,
                maxRetries = safeMaxRetries,
                deadLetter = attempts >= safeMaxRetries,
                failedAt = now
            )
            scanCheckpointDao.upsertCheckpoint(
                ScanCursorCheckpoint(
                    id = existing?.id ?: 0L,
                    sessionId = sessionId,
                    cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE,
                    cursorValue = json.encodeToString(record),
                    highWatermark = attempts.toLong(),
                    updatedAt = now,
                    version = (existing?.version ?: 0) + 1
                )
            )
        }
        return context
    }

    companion object {
        const val INTERCEPTOR_ID = "pipeline-failure-persistence"
        private const val SESSION_PREFIX = "pipeline_failure:"
        private val json = Json { ignoreUnknownKeys = true }

        fun sessionIdForFilePath(idempotencyKey: String): String = "$SESSION_PREFIX$idempotencyKey"

        fun decodeRecord(raw: String): PipelineStageFailureRecord? =
            runCatching { json.decodeFromString<PipelineStageFailureRecord>(raw) }.getOrNull()
    }
}
