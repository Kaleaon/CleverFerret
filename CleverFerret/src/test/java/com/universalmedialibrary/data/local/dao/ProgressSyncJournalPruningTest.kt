package com.universalmedialibrary.data.local.dao

import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import io.mockk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressSyncJournalPruningTest {

    @Test
    fun `pruneSyncedEntries deletes records up to lowest active server cursor older than 30 days`() = runBlocking {
        val dao = mockk<ProgressSyncJournalDao>(relaxed = true)
        val maxIdSlot = slot<Long>()
        val cutoffSlot = slot<Long>()

        coEvery { dao.pruneSyncedEntries(any()) } coAnswers {
            callOriginal()
        }
        coEvery { dao.getLowestActiveServerCursor() } returns 42L
        coEvery { dao.deleteEntriesUpToIdOlderThan(capture(maxIdSlot), capture(cutoffSlot)) } returns 5

        val retentionPeriod = 30L * 24 * 60 * 60 * 1000L
        val beforeCall = System.currentTimeMillis() - retentionPeriod
        val deletedCount = dao.pruneSyncedEntries(retentionPeriod)
        val afterCall = System.currentTimeMillis() - retentionPeriod

        assertEquals(5, deletedCount)
        assertEquals(42L, maxIdSlot.captured)
        val captured = cutoffSlot.captured
        assert(captured in beforeCall..afterCall) { "Captured threshold $captured should be around $beforeCall" }
    }

    @Test
    fun `pruneSyncedEntries falls back to age-only pruning when no active servers exist`() = runBlocking {
        val dao = mockk<ProgressSyncJournalDao>(relaxed = true)
        val cutoffSlot = slot<Long>()

        coEvery { dao.pruneSyncedEntries(any()) } coAnswers {
            callOriginal()
        }
        coEvery { dao.getLowestActiveServerCursor() } returns null
        coEvery { dao.deleteOlderThan(capture(cutoffSlot)) } returns 3

        val retentionPeriod = 30L * 24 * 60 * 60 * 1000L
        val beforeCall = System.currentTimeMillis() - retentionPeriod
        val deletedCount = dao.pruneSyncedEntries(retentionPeriod)
        val afterCall = System.currentTimeMillis() - retentionPeriod

        assertEquals(3, deletedCount)
        val captured = cutoffSlot.captured
        assert(captured in beforeCall..afterCall) { "Captured threshold $captured should be around $beforeCall" }
    }
}
