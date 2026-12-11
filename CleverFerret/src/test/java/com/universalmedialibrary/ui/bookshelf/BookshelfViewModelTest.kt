package com.universalmedialibrary.ui.bookshelf

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.ReadingProgressDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookshelfViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val mediaItemDao: MediaItemDao = mockk(relaxed = true)
    private val metadataDao: MetadataDao = mockk(relaxed = true)
    private val readingProgressDao: ReadingProgressDao = mockk(relaxed = true)

    private lateinit var viewModel: BookshelfViewModel

    @Before
    fun setUp() {
        every { readingProgressDao.getProgressForItems(any()) } returns flowOf(emptyList())
        viewModel = BookshelfViewModel(
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            readingProgressDao = readingProgressDao
        )
    }

    private fun bookItem(itemId: Long, fileName: String, hasMetadata: Boolean) = MediaItem(
        itemId = itemId,
        libraryId = 1L,
        filePath = "/books/$fileName",
        fileName = fileName,
        fileExtension = "epub",
        fileSize = 1024L,
        mediaType = "BOOK",
        hasMetadata = hasMetadata
    )

    @Test
    fun `loadBooks displays fallback fileName for pending items and verified title for approved items`() = runTest {
        val pendingItem = bookItem(10L, "pending_novel.epub", hasMetadata = false)
        val unverifiedLegacyItem = bookItem(11L, "legacy_unverified.epub", hasMetadata = false)
        val verifiedItem = bookItem(12L, "gatsby.epub", hasMetadata = true)

        every { mediaItemDao.getBookDetailsForLibrary(1L) } returns MutableStateFlow(
            listOf(pendingItem, unverifiedLegacyItem, verifiedItem)
        )
        coEvery { metadataDao.getMetadataCommonBatch(listOf(10L, 11L, 12L)) } returns listOf(
            MetadataCommon(itemId = 11L, title = "Unapproved Scraped Title", isVerified = false),
            MetadataCommon(itemId = 12L, title = "The Great Gatsby", isVerified = true)
        )
        coEvery { metadataDao.getMetadataBookBatch(listOf(12L)) } returns emptyList()
        coEvery { metadataDao.getAuthorsBatch(listOf(12L)) } returns listOf(
            MetadataDao.ItemAuthor(itemId = 12L, name = "F. Scott Fitzgerald")
        )
        coEvery { metadataDao.getSeriesBatch(listOf(12L)) } returns emptyList()

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.books.collect() }

        viewModel.loadBooks(1L)
        advanceUntilIdle()

        val loaded = viewModel.books.value.associateBy { it.mediaItem.itemId }
        assertEquals(3, loaded.size)
        assertEquals("pending_novel.epub", loaded[10L]?.metadata?.title)
        assertNull(loaded[10L]?.authorName)
        assertEquals("legacy_unverified.epub", loaded[11L]?.metadata?.title)
        assertNull(loaded[11L]?.authorName)
        assertEquals("The Great Gatsby", loaded[12L]?.metadata?.title)
        assertEquals("F. Scott Fitzgerald", loaded[12L]?.authorName)

        coVerify(exactly = 1) { metadataDao.getMetadataBookBatch(listOf(12L)) }
        coVerify(exactly = 1) { metadataDao.getAuthorsBatch(listOf(12L)) }
        coVerify(exactly = 1) { metadataDao.getSeriesBatch(listOf(12L)) }
    }
}
