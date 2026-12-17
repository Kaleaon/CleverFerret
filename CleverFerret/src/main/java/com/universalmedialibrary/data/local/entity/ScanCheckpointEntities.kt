package com.universalmedialibrary.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Canonical lifecycle states for a [ScanWorkItem] as specified in
 * docs/architecture/scan-resumability-design.md.
 */
enum class ScanWorkItemState {
    PENDING,
    CLAIMED,
    RUNNING,
    CHECKPOINTING,
    RETRYABLE_FAILED,
    BLOCKED,
    COMPLETED,
    FATAL_FAILED,
    CANCELLED,
    ORPHANED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FATAL_FAILED || this == CANCELLED

    fun canTransitionTo(target: ScanWorkItemState): Boolean {
        if (isTerminal) return false
        if (target == CANCELLED) return true
        return when (this) {
            PENDING -> target == CLAIMED
            CLAIMED -> target == RUNNING || target == ORPHANED
            RUNNING -> target in RUNNING_TARGETS
            CHECKPOINTING -> target in CHECKPOINTING_TARGETS
            RETRYABLE_FAILED -> target == PENDING || target == FATAL_FAILED
            BLOCKED -> target == PENDING
            ORPHANED -> target == PENDING
            COMPLETED, FATAL_FAILED, CANCELLED -> false
        }
    }

    companion object {
        private val RUNNING_TARGETS = setOf(
            CHECKPOINTING,
            COMPLETED,
            RETRYABLE_FAILED,
            FATAL_FAILED,
            BLOCKED,
            ORPHANED
        )

        private val CHECKPOINTING_TARGETS = setOf(
            RUNNING,
            COMPLETED,
            RETRYABLE_FAILED,
            ORPHANED
        )

        val ACTIVE_LEASE_STATES: List<String> = listOf(
            CLAIMED.name,
            RUNNING.name,
            CHECKPOINTING.name
        )

        val TERMINAL_STATES: List<String> = listOf(
            COMPLETED.name,
            FATAL_FAILED.name,
            CANCELLED.name
        )

        fun fromNameOrNull(value: String): ScanWorkItemState? =
            entries.firstOrNull { it.name == value }
    }
}

/**
 * Lifecycle status values for a persisted [ScanSession].
 */
enum class ScanSessionStatus {
    ACTIVE,
    RESUMING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    companion object {
        val NON_TERMINAL_STATUSES: List<String> = listOf(
            ACTIVE.name,
            RESUMING.name
        )
    }
}

/**
 * Persistent record of a media/library scan session.
 */
@Entity(
    tableName = "scan_sessions",
    indices = [
        Index(value = ["status"]),
        Index(value = ["updatedAt"]),
        Index(value = ["scanRoot"])
    ]
)
data class ScanSession(
    @PrimaryKey
    val sessionId: String,
    val scanRoot: String,
    val libraryId: Long? = null,
    val scanType: String = SCAN_TYPE_LIBRARY,
    val startedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = startedAt,
    val completedAt: Long? = null,
    val status: String = ScanSessionStatus.ACTIVE.name,
    val totalEstimatedItems: Int = 0,
    val processedItems: Int = 0,
    val configVersion: Int = CURRENT_CONFIG_VERSION,
    val targetModelVersion: Int = CURRENT_TARGET_MODEL_VERSION
) {
    companion object {
        const val SCAN_TYPE_LIBRARY = "LIBRARY"
        const val SCAN_TYPE_ALL_MEDIA = "ALL_MEDIA"
        const val CURRENT_CONFIG_VERSION = 1
        const val CURRENT_TARGET_MODEL_VERSION = 1
    }
}

/**
 * Persistent unit of scan work (e.g., a folder segment or deterministic file partition)
 * with exclusive lease ownership and retry metadata.
 */
@Entity(
    tableName = "scan_work_items",
    indices = [
        Index(value = ["sessionId", "status"]),
        Index(value = ["status", "leaseExpiresAt"]),
        Index(value = ["sessionId", "partitionKey"], unique = true)
    ]
)
data class ScanWorkItem(
    @PrimaryKey
    val workItemId: String,
    val sessionId: String,
    val partitionKey: String,
    val contentRangeStart: String? = null,
    val contentRangeEnd: String? = null,
    val status: String = ScanWorkItemState.PENDING.name,
    val workerId: String? = null,
    val leaseExpiresAt: Long? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val nextAttemptAt: Long? = null,
    val processedCount: Int = 0,
    val totalCount: Int = 0,
    val lastEntryKey: String? = null,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
) {
    fun stateEnum(): ScanWorkItemState =
        ScanWorkItemState.fromNameOrNull(status) ?: ScanWorkItemState.PENDING

    companion object {
        const val DEFAULT_MAX_RETRIES = 3
    }
}

/**
 * Durable cursor checkpoint for a scan session or incremental sync source.
 */
@Entity(
    tableName = "scan_cursor_checkpoints",
    indices = [
        Index(value = ["sessionId", "cursorType"], unique = true),
        Index(value = ["sessionId"]),
        Index(value = ["updatedAt"])
    ]
)
data class ScanCursorCheckpoint(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sessionId: String,
    val cursorType: String,
    val cursorValue: String,
    val highWatermark: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
    val version: Int = 1
) {
    companion object {
        const val CURSOR_TYPE_FILE_PATH = "FILE_PATH"
        const val CURSOR_TYPE_INCREMENTAL_TOKEN = "INCREMENTAL_TOKEN"
        const val CURSOR_TYPE_SOURCE_HEALTH = "SOURCE_HEALTH"
        const val CURSOR_TYPE_PIPELINE_FAILURE = "PIPELINE_FAILURE"
    }
}

/**
 * Append-only mutation receipt log keyed by deterministic idempotency keys for replay safety.
 */
@Entity(
    tableName = "scan_mutation_journals",
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["sessionId", "sequenceNumber"]),
        Index(value = ["workItemId"])
    ]
)
data class ScanMutationJournal(
    @PrimaryKey(autoGenerate = true)
    val sequenceNumber: Long = 0,
    val sessionId: String,
    val workItemId: String,
    val idempotencyKey: String,
    val entityPath: String,
    val contentHash: String? = null,
    val mutationType: String = MUTATION_UPSERT_MEDIA_ITEM,
    val mediaItemId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val MUTATION_UPSERT_MEDIA_ITEM = "UPSERT_MEDIA_ITEM"
        const val MUTATION_SKIP_EXISTING = "SKIP_EXISTING"
        const val MUTATION_CATALOG_RETRYABLE_FAILURE = "CATALOG_RETRYABLE_FAILURE"
        const val MUTATION_CATALOG_DEAD_LETTER = "CATALOG_DEAD_LETTER"
    }
}
