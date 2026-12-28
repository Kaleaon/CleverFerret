package com.universalmedialibrary.services.plex

import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating
import com.universalmedialibrary.services.plex.PlexProgressReconciler.ReconciliationDecision
import com.universalmedialibrary.services.plex.PlexProgressReconciler.RemoteProgressSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexProgressReconcilerTest {

    @Test
    fun `normalizePlexTimestampMillis converts epoch seconds to milliseconds`() {
        val seconds = 1_700_000_000L
        assertEquals(1_700_000_000_000L, PlexProgressReconciler.normalizePlexTimestampMillis(seconds))
    }

    @Test
    fun `normalizePlexTimestampMillis preserves millisecond timestamps and handles null or non-positive`() {
        val millis = 1_700_000_000_500L
        assertEquals(millis, PlexProgressReconciler.normalizePlexTimestampMillis(millis))
        assertNull(PlexProgressReconciler.normalizePlexTimestampMillis(null))
        assertNull(PlexProgressReconciler.normalizePlexTimestampMillis(0L))
        assertNull(PlexProgressReconciler.normalizePlexTimestampMillis(-5L))
    }

    @Test
    fun `reconcileProgress ingests remote state when no local progress exists`() {
        val result = PlexProgressReconciler.reconcileProgress(
            existing = null,
            remote = RemoteProgressSnapshot(
                viewOffset = 45_000L,
                viewCount = 1,
                lastViewedAt = 1_700_000_000L
            ),
            plexMediaItemId = 10L,
            nowMs = 1_700_000_500_000L
        )

        assertEquals(ReconciliationDecision.APPLY_REMOTE, result.decision)
        val progress = result.progress
        assertNotNull(progress)
        assertEquals(45_000L, progress!!.viewOffset)
        assertEquals(45_000L, progress.localProgress)
        assertEquals(45_000L, progress.plexProgress)
        assertEquals(1, progress.viewCount)
        assertEquals(1_700_000_000_000L, progress.lastViewedAt)
        assertFalse(progress.needsSync)
    }

    @Test
    fun `reconcileProgress applies remote progress when remote timestamp is newer than unsynced local`() {
        val existing = PlexProgress(
            id = 1L,
            plexMediaItemId = 10L,
            viewOffset = 30_000L,
            viewCount = 0,
            lastViewedAt = 1_700_000_000_000L,
            localProgress = 30_000L,
            plexProgress = 10_000L,
            needsSync = true,
            updatedAt = 1_700_000_100_000L
        )

        // Remote timestamp is 1_700_000_200 seconds = 1_700_000_200_000 ms (newer than local)
        val result = PlexProgressReconciler.reconcileProgress(
            existing = existing,
            remote = RemoteProgressSnapshot(
                viewOffset = 90_000L,
                viewCount = 1,
                lastViewedAt = 1_700_000_200L
            ),
            plexMediaItemId = 10L,
            nowMs = 1_700_000_300_000L
        )

        assertEquals(ReconciliationDecision.APPLY_REMOTE, result.decision)
        val resolved = result.progress!!
        assertEquals(90_000L, resolved.localProgress)
        assertEquals(90_000L, resolved.plexProgress)
        assertEquals(90_000L, resolved.viewOffset)
        assertEquals(1, resolved.viewCount)
        assertFalse(resolved.needsSync)
        assertEquals(1_700_000_200_000L, resolved.updatedAt)
    }

    @Test
    fun `reconcileProgress keeps local progress for push when local timestamp is newer than remote`() {
        val existing = PlexProgress(
            id = 1L,
            plexMediaItemId = 10L,
            viewOffset = 120_000L,
            viewCount = 1,
            lastViewedAt = 1_700_000_000_000L,
            localProgress = 120_000L,
            plexProgress = 10_000L,
            needsSync = true,
            updatedAt = 1_700_000_500_000L
        )

        val result = PlexProgressReconciler.reconcileProgress(
            existing = existing,
            remote = RemoteProgressSnapshot(
                viewOffset = 60_000L,
                viewCount = 2,
                lastViewedAt = 1_700_000_200L
            ),
            plexMediaItemId = 10L,
            nowMs = 1_700_000_600_000L
        )

        assertEquals(ReconciliationDecision.KEEP_LOCAL_FOR_PUSH, result.decision)
        val resolved = result.progress!!
        assertEquals(120_000L, resolved.localProgress)
        assertEquals(60_000L, resolved.plexProgress)
        assertEquals(2, resolved.viewCount)
        assertTrue(resolved.needsSync)
    }

    @Test
    fun `reconcileRating ingests remote rating when no local rating exists`() {
        val result = PlexProgressReconciler.reconcileRating(
            existing = null,
            remoteUserRating = 8.5f,
            remoteUpdatedAt = 1_700_000_000L,
            plexMediaItemId = 10L,
            nowMs = 1_700_000_100_000L
        )

        assertEquals(ReconciliationDecision.APPLY_REMOTE, result.decision)
        assertEquals(8.5f, result.rating?.localRating)
        assertEquals(8.5f, result.rating?.plexRating)
        assertFalse(result.rating!!.needsSync)
    }

    @Test
    fun `reconcileRating applies newer remote rating over unsynced local rating`() {
        val existing = PlexRating(
            id = 2L,
            plexMediaItemId = 10L,
            localRating = 7.0f,
            plexRating = 6.0f,
            needsSync = true,
            updatedAt = 1_700_000_100_000L
        )

        val result = PlexProgressReconciler.reconcileRating(
            existing = existing,
            remoteUserRating = 9.0f,
            remoteUpdatedAt = 1_700_000_200L,
            plexMediaItemId = 10L,
            nowMs = 1_700_000_300_000L
        )

        assertEquals(ReconciliationDecision.APPLY_REMOTE, result.decision)
        assertEquals(9.0f, result.rating?.localRating)
        assertEquals(9.0f, result.rating?.plexRating)
        assertFalse(result.rating!!.needsSync)
    }
}
