package com.universalmedialibrary.ui.components

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PendingDeletionCoordinatorTest {

    @Test
    fun `stage hides key and undo restores visibility without committing`() = runTest {
        val coordinator = PendingDeletionCoordinator<Long, String>(flushScope = backgroundScope)
        var committedCount = 0

        val pending = coordinator.stage(key = 42L, item = "Item 42") {
            committedCount++
        }

        assertEquals(setOf(42L), coordinator.hiddenKeys.value)
        assertEquals(pending, coordinator.pending.value)
        assertEquals(0, committedCount)

        assertTrue(coordinator.undo(pending.token))
        assertTrue(coordinator.hiddenKeys.value.isEmpty())
        assertNull(coordinator.pending.value)

        assertFalse(coordinator.commit(pending.token))
        assertEquals(0, committedCount)
    }

    @Test
    fun `commit runs action once and is idempotent`() = runTest {
        val coordinator = PendingDeletionCoordinator<Long, String>(flushScope = backgroundScope)
        var committedCount = 0

        val pending = coordinator.stage(key = 7L, item = "Item 7") {
            committedCount++
        }

        assertTrue(coordinator.commit(pending.token))
        assertEquals(1, committedCount)
        assertNull(coordinator.pending.value)
        assertTrue(coordinator.hiddenKeys.value.isEmpty())

        assertFalse(coordinator.commit(pending.token))
        assertEquals(1, committedCount)
    }

    @Test
    fun `staging second deletion commits first deletion before staging second`() = runTest {
        val coordinator = PendingDeletionCoordinator<Long, String>(flushScope = backgroundScope)
        val committed = mutableListOf<Long>()

        val first = coordinator.stage(key = 1L, item = "First") { committed += 1L }
        val second = coordinator.stage(key = 2L, item = "Second") { committed += 2L }

        assertEquals(listOf(1L), committed)
        assertEquals(setOf(2L), coordinator.hiddenKeys.value)
        assertNotNull(coordinator.pending.value)
        assertEquals(second.token, coordinator.pending.value?.token)
        assertFalse(coordinator.undo(first.token))
    }

    @Test
    fun `flushPending commits active deletion on flushScope`() = runTest {
        val coordinator = PendingDeletionCoordinator<Long, String>(flushScope = this)
        var committed = false

        coordinator.stage(key = 99L, item = "Pending") {
            committed = true
        }

        coordinator.flushPending()
        advanceUntilIdle()

        assertTrue(committed)
        assertNull(coordinator.pending.value)
        assertTrue(coordinator.hiddenKeys.value.isEmpty())
    }
}
