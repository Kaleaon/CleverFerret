package com.universalmedialibrary.services.plex

import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating

/**
 * Pure timestamp-based conflict reconciliation engine for bidirectional Plex synchronization.
 *
 * Ensures that when local and remote playback state or ratings diverge independently,
 * the newest timestamp always wins so stale updates never overwrite newer progress.
 */
object PlexProgressReconciler {

    private const val EPOCH_MILLIS_THRESHOLD = 1_000_000_000_000L
    private const val MILLIS_PER_SECOND = 1_000L

    enum class ReconciliationDecision {
        APPLY_REMOTE,
        KEEP_LOCAL_FOR_PUSH,
        NO_CHANGE
    }

    data class RemoteProgressSnapshot(
        val viewOffset: Long? = null,
        val viewCount: Int? = null,
        val lastViewedAt: Long? = null
    )

    data class ProgressReconciliationResult(
        val decision: ReconciliationDecision,
        val progress: PlexProgress?
    )

    data class RatingReconciliationResult(
        val decision: ReconciliationDecision,
        val rating: PlexRating?
    )

    /**
     * Normalizes Plex API timestamps (typically Unix epoch seconds) to epoch milliseconds.
     * Returns null if [rawTimestamp] is null or non-positive.
     */
    fun normalizePlexTimestampMillis(rawTimestamp: Long?): Long? {
        if (rawTimestamp == null || rawTimestamp <= 0L) return null
        return if (rawTimestamp < EPOCH_MILLIS_THRESHOLD) {
            rawTimestamp * MILLIS_PER_SECOND
        } else {
            rawTimestamp
        }
    }

    /**
     * Reconciles local [PlexProgress] with remote Plex playback attributes (`viewOffset`,
     * `viewCount`, `lastViewedAt`) using timestamp comparison.
     */
    fun reconcileProgress(
        existing: PlexProgress?,
        remote: RemoteProgressSnapshot,
        plexMediaItemId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): ProgressReconciliationResult {
        val normalizedOffset = (remote.viewOffset ?: 0L).coerceAtLeast(0L)
        val normalizedViewCount = (remote.viewCount ?: 0).coerceAtLeast(0)
        val remoteTimestampMs = normalizePlexTimestampMillis(remote.lastViewedAt)
        val hasRemoteState = normalizedOffset > 0L || normalizedViewCount > 0 || remoteTimestampMs != null

        if (existing == null) {
            return if (!hasRemoteState) {
                ProgressReconciliationResult(ReconciliationDecision.NO_CHANGE, null)
            } else {
                ProgressReconciliationResult(
                    decision = ReconciliationDecision.APPLY_REMOTE,
                    progress = PlexProgress(
                        plexMediaItemId = plexMediaItemId,
                        viewOffset = normalizedOffset,
                        viewCount = normalizedViewCount,
                        lastViewedAt = remoteTimestampMs,
                        localProgress = normalizedOffset,
                        plexProgress = normalizedOffset,
                        needsSync = false,
                        lastSyncedAt = nowMs,
                        updatedAt = remoteTimestampMs ?: nowMs
                    )
                )
            }
        }

        val normalizedRemote = RemoteProgressSnapshot(
            viewOffset = normalizedOffset,
            viewCount = normalizedViewCount,
            lastViewedAt = remoteTimestampMs
        )
        return if (existing.needsSync) {
            reconcileConflictingProgress(existing, normalizedRemote, nowMs)
        } else {
            reconcileCleanLocalProgress(existing, normalizedRemote, nowMs)
        }
    }

    private fun reconcileConflictingProgress(
        existing: PlexProgress,
        remote: RemoteProgressSnapshot,
        nowMs: Long
    ): ProgressReconciliationResult {
        val remoteOffset = remote.viewOffset ?: 0L
        val remoteViewCount = remote.viewCount ?: 0
        val remoteLastViewedAtMs = remote.lastViewedAt
        val effectiveRemoteTs = remoteLastViewedAtMs ?: 0L

        return if (effectiveRemoteTs > existing.updatedAt) {
            ProgressReconciliationResult(
                decision = ReconciliationDecision.APPLY_REMOTE,
                progress = existing.copy(
                    viewOffset = remoteOffset,
                    viewCount = remoteViewCount,
                    lastViewedAt = remoteLastViewedAtMs,
                    localProgress = remoteOffset,
                    plexProgress = remoteOffset,
                    needsSync = false,
                    lastSyncedAt = nowMs,
                    updatedAt = effectiveRemoteTs
                )
            )
        } else {
            ProgressReconciliationResult(
                decision = ReconciliationDecision.KEEP_LOCAL_FOR_PUSH,
                progress = existing.copy(
                    plexProgress = remoteOffset,
                    viewCount = maxOf(existing.viewCount, remoteViewCount),
                    lastViewedAt = remoteLastViewedAtMs ?: existing.lastViewedAt
                )
            )
        }
    }

    private fun reconcileCleanLocalProgress(
        existing: PlexProgress,
        remote: RemoteProgressSnapshot,
        nowMs: Long
    ): ProgressReconciliationResult {
        val remoteOffset = remote.viewOffset ?: 0L
        val remoteViewCount = remote.viewCount ?: 0
        val remoteLastViewedAtMs = remote.lastViewedAt

        if (remoteLastViewedAtMs != null && remoteLastViewedAtMs < existing.updatedAt) {
            return ProgressReconciliationResult(ReconciliationDecision.NO_CHANGE, existing)
        }

        val remoteChanged = remoteOffset != existing.plexProgress ||
            remoteOffset != existing.localProgress ||
            remoteViewCount != existing.viewCount ||
            (remoteLastViewedAtMs != null && remoteLastViewedAtMs != existing.lastViewedAt)

        return if (!remoteChanged) {
            ProgressReconciliationResult(ReconciliationDecision.NO_CHANGE, existing)
        } else {
            val resolvedTimestamp = remoteLastViewedAtMs ?: existing.lastViewedAt
            ProgressReconciliationResult(
                decision = ReconciliationDecision.APPLY_REMOTE,
                progress = existing.copy(
                    viewOffset = remoteOffset,
                    viewCount = remoteViewCount,
                    lastViewedAt = resolvedTimestamp,
                    localProgress = remoteOffset,
                    plexProgress = remoteOffset,
                    needsSync = false,
                    lastSyncedAt = nowMs,
                    updatedAt = resolvedTimestamp ?: nowMs
                )
            )
        }
    }

    /**
     * Reconciles local [PlexRating] with a remote Plex `userRating` value.
     */
    fun reconcileRating(
        existing: PlexRating?,
        remoteUserRating: Float?,
        remoteUpdatedAt: Long?,
        plexMediaItemId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): RatingReconciliationResult {
        if (remoteUserRating == null) {
            val decision = if (existing?.needsSync == true) {
                ReconciliationDecision.KEEP_LOCAL_FOR_PUSH
            } else {
                ReconciliationDecision.NO_CHANGE
            }
            return RatingReconciliationResult(decision, existing)
        }

        val remoteTimestampMs = normalizePlexTimestampMillis(remoteUpdatedAt) ?: 0L
        if (existing == null) {
            return RatingReconciliationResult(
                decision = ReconciliationDecision.APPLY_REMOTE,
                rating = PlexRating(
                    plexMediaItemId = plexMediaItemId,
                    localRating = remoteUserRating,
                    plexRating = remoteUserRating,
                    needsSync = false,
                    lastSyncedAt = nowMs,
                    updatedAt = if (remoteTimestampMs > 0L) remoteTimestampMs else nowMs
                )
            )
        }

        return if (existing.needsSync) {
            val remoteDiffers = remoteUserRating != existing.plexRating
            if (remoteDiffers && remoteTimestampMs > existing.updatedAt) {
                RatingReconciliationResult(
                    decision = ReconciliationDecision.APPLY_REMOTE,
                    rating = existing.copy(
                        localRating = remoteUserRating,
                        plexRating = remoteUserRating,
                        needsSync = false,
                        lastSyncedAt = nowMs,
                        updatedAt = remoteTimestampMs
                    )
                )
            } else {
                RatingReconciliationResult(
                    decision = ReconciliationDecision.KEEP_LOCAL_FOR_PUSH,
                    rating = existing.copy(plexRating = remoteUserRating)
                )
            }
        } else {
            if (existing.localRating == remoteUserRating && existing.plexRating == remoteUserRating) {
                RatingReconciliationResult(ReconciliationDecision.NO_CHANGE, existing)
            } else {
                RatingReconciliationResult(
                    decision = ReconciliationDecision.APPLY_REMOTE,
                    rating = existing.copy(
                        localRating = remoteUserRating,
                        plexRating = remoteUserRating,
                        needsSync = false,
                        lastSyncedAt = nowMs,
                        updatedAt = if (remoteTimestampMs > 0L) remoteTimestampMs else nowMs
                    )
                )
            }
        }
    }
}
