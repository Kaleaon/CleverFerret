package com.universalmedialibrary.ui.organization

import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.duplicates.DuplicateDetectionService
import com.universalmedialibrary.services.duplicates.DuplicateGroup
import com.universalmedialibrary.services.duplicates.DuplicateScanResult
import com.universalmedialibrary.services.organization.SeriesManagementService
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val mediaItemDao: MediaItemDao = mockk(relaxed = true)
    private val libraryDao: LibraryDao = mockk(relaxed = true)
    private val duplicateDetectionService: DuplicateDetectionService = mockk(relaxed = true)
    private val seriesManagementService: SeriesManagementService = mockk(relaxed = true)

    private lateinit var viewModel: OrganizationViewModel

    private val duplicateA = MediaItem(
        itemId = 101L,
        libraryId = 1L,
        filePath = "/books/copy1.epub",
        fileName = "copy1.epub",
        fileExtension = "epub",
        fileSize = 1000L,
        mediaType = "BOOK"
    )

    private val duplicateB = MediaItem(
        itemId = 102L,
        libraryId = 1L,
        filePath = "/books/copy2.epub",
        fileName = "copy2.epub",
        fileExtension = "epub",
        fileSize = 1000L,
        mediaType = "BOOK"
    )

    private val duplicateGroup = DuplicateGroup(
        fingerprint = "hash-1",
        items = listOf(duplicateA, duplicateB),
        wastedSpace = 1000L
    )

    @Before
    fun setUp() {
        val library = Library(libraryId = 1L, name = "Books", type = "BOOK", path = "/books")
        every { libraryDao.getAllLibraries() } returns flowOf(listOf(library))
        every { duplicateDetectionService.scanLibraryForDuplicates(1L) } returns flowOf(
            DuplicateScanResult.Complete(listOf(duplicateGroup))
        )
        coEvery { mediaItemDao.getMediaItemById(101L) } returns duplicateA
        coEvery { mediaItemDao.getMediaItemById(102L) } returns duplicateB

        viewModel = OrganizationViewModel(
            mediaItemDao = mediaItemDao,
            libraryDao = libraryDao,
            duplicateDetectionService = duplicateDetectionService,
            seriesManagementService = seriesManagementService
        )
    }

    @Test
    fun `stageDeleteMediaItem hides duplicate and undo restores it without DAO deletion`() = runTest {
        viewModel.scanForDuplicates()
        advanceUntilIdle()
        assertEquals(1, viewModel.duplicateGroups.value.size)

        viewModel.stageDeleteMediaItem(duplicateB)
        advanceUntilIdle()

        val pending = viewModel.pendingDuplicateDeletion.value
        assertNotNull(pending)
        assertTrue(viewModel.duplicateGroups.value.isEmpty())
        coVerify(exactly = 0) { mediaItemDao.deleteMediaItem(any()) }

        viewModel.undoPendingDuplicateDeletion(pending!!.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingDuplicateDeletion.value)
        assertEquals(1, viewModel.duplicateGroups.value.size)
        assertEquals(2, viewModel.duplicateGroups.value.first().items.size)
        coVerify(exactly = 0) { mediaItemDao.deleteMediaItem(any()) }
    }

    @Test
    fun `commitPendingDuplicateDeletion deletes item from DAO`() = runTest {
        viewModel.scanForDuplicates()
        advanceUntilIdle()

        viewModel.stageDeleteMediaItem(duplicateB)
        advanceUntilIdle()
        val pending = viewModel.pendingDuplicateDeletion.value!!

        viewModel.commitPendingDuplicateDeletion(pending.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingDuplicateDeletion.value)
        coVerify(exactly = 1) { mediaItemDao.deleteMediaItem(duplicateB) }
    }

    @Test
    fun `flushPendingDuplicateDeletion commits staged delete on exit`() = runTest {
        viewModel.pendingDeletionCoordinator.flushScope = backgroundScope
        viewModel.scanForDuplicates()
        advanceUntilIdle()

        viewModel.stageDeleteMediaItem(duplicateA)
        advanceUntilIdle()

        viewModel.flushPendingDuplicateDeletion()
        advanceUntilIdle()

        coVerify(exactly = 1) { mediaItemDao.deleteMediaItem(duplicateA) }
    }
}
