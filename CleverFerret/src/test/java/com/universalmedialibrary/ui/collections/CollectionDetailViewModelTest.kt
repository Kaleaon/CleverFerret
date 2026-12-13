package com.universalmedialibrary.ui.collections

import com.universalmedialibrary.data.local.entity.CollectionType
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.CollectionRepository
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository: CollectionRepository = mockk(relaxed = true)
    private lateinit var viewModel: CollectionDetailViewModel

    private val sampleCollection = UnifiedCollection(
        collectionId = 10L,
        name = "Favorites",
        type = CollectionType.USER_DEFINED
    )

    private val sampleItems = listOf(
        MediaItem(
            itemId = 1L,
            libraryId = 1L,
            filePath = "/books/dune.epub",
            fileName = "Dune.epub",
            fileExtension = "epub",
            fileSize = 2048L,
            mediaType = "BOOK"
        ),
        MediaItem(
            itemId = 2L,
            libraryId = 1L,
            filePath = "/books/foundation.epub",
            fileName = "Foundation.epub",
            fileExtension = "epub",
            fileSize = 4096L,
            mediaType = "BOOK"
        )
    )

    @Before
    fun setUp() {
        every { repository.getCollection(10L) } returns MutableStateFlow(sampleCollection)
        every { repository.getItemsInCollection(10L) } returns MutableStateFlow(sampleItems)
        viewModel = CollectionDetailViewModel(repository)
    }

    @Test
    fun `stageRemoveItem hides item and undo restores item without repository delete`() = runTest {
        viewModel.loadCollection(10L)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.items.size)

        viewModel.stageRemoveItem(sampleItems.first())
        advanceUntilIdle()

        val pending = viewModel.pendingRemoval.value
        assertNotNull(pending)
        assertEquals(listOf(2L), viewModel.uiState.value.items.map { it.itemId })
        coVerify(exactly = 0) { repository.removeItem(any(), any()) }

        viewModel.undoRemoveItem(pending!!.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingRemoval.value)
        assertEquals(listOf(1L, 2L), viewModel.uiState.value.items.map { it.itemId })
        coVerify(exactly = 0) { repository.removeItem(any(), any()) }
    }

    @Test
    fun `commitRemoveItem invokes repository removeItem once`() = runTest {
        viewModel.loadCollection(10L)
        advanceUntilIdle()

        viewModel.stageRemoveItem(sampleItems.first())
        advanceUntilIdle()
        val pending = viewModel.pendingRemoval.value!!

        viewModel.commitRemoveItem(pending.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingRemoval.value)
        coVerify(exactly = 1) { repository.removeItem(10L, 1L) }
    }

    @Test
    fun `flushPendingRemoval commits staged removal when navigating away`() = runTest {
        viewModel.pendingDeletionCoordinator.flushScope = backgroundScope
        viewModel.loadCollection(10L)
        advanceUntilIdle()

        viewModel.stageRemoveItem(sampleItems.first())
        advanceUntilIdle()

        viewModel.flushPendingRemoval()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.removeItem(10L, 1L) }
    }

    @Test
    fun `deleteCollection cancels pending item removal and deletes collection`() = runTest {
        viewModel.loadCollection(10L)
        advanceUntilIdle()

        viewModel.stageRemoveItem(sampleItems.first())
        advanceUntilIdle()

        viewModel.deleteCollection()
        advanceUntilIdle()

        assertNull(viewModel.pendingRemoval.value)
        coVerify(exactly = 0) { repository.removeItem(any(), any()) }
        coVerify(exactly = 1) { repository.deleteCollection(10L) }
    }
}
