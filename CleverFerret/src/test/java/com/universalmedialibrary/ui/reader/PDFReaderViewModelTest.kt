package com.universalmedialibrary.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.data.models.SearchResult as EngineSearchResult
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.reader.PDFSearchEngine
import com.universalmedialibrary.services.reader.PdfProgress
import com.universalmedialibrary.services.reader.PdfReaderEngine
import com.universalmedialibrary.services.reader.core.BookSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [33])
class PDFReaderViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var pdfReaderEngine: PdfReaderEngine
    private lateinit var pdfSearchEngine: PDFSearchEngine
    private lateinit var readingProgressRepository: ReadingProgressRepository
    private lateinit var bookmarkRepository: BookmarkRepository
    private lateinit var readerSettingsRepository: ReaderSettingsRepository
    private lateinit var mediaItemDao: MediaItemDao

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        pdfReaderEngine = mockk(relaxed = true)
        pdfSearchEngine = mockk(relaxed = true)
        readingProgressRepository = mockk(relaxed = true)
        bookmarkRepository = mockk(relaxed = true)
        readerSettingsRepository = mockk(relaxed = true)
        mediaItemDao = mockk(relaxed = true)

        coEvery { readerSettingsRepository.getPdfColorMode() } returns "Light"
        every { readerSettingsRepository.getPdfAutoMarginCrop() } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): PDFReaderViewModel {
        return PDFReaderViewModel(
            context = context,
            pdfReaderEngine = pdfReaderEngine,
            pdfSearchEngine = pdfSearchEngine,
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            readerSettingsRepository = readerSettingsRepository,
            mediaItemDao = mediaItemDao
        )
    }

    @Test
    fun resolvePdfUri_supportsRawPathFileUriAndContentUri() {
        val contentUri = resolvePdfUri("content://com.android.providers.downloads/document/42")
        assertEquals("content", contentUri.scheme)

        val fileUri = resolvePdfUri("file:///storage/emulated/0/book.pdf")
        assertEquals("file", fileUri.scheme)
        assertEquals("/storage/emulated/0/book.pdf", fileUri.path)

        val rawPathUri = resolvePdfUri("/storage/emulated/0/manual.pdf")
        assertEquals("file", rawPathUri.scheme)
        assertEquals("/storage/emulated/0/manual.pdf", rawPathUri.path)
    }

    @Test
    fun loadPDF_restoresSavedPageBookmarksAndSettings() = runTest {
        val pdfPath = "/storage/emulated/0/manual.pdf"
        val item = mockk<MediaItem>(relaxed = true)
        every { item.itemId } returns 99L

        coEvery { pdfReaderEngine.open(any(), any()) } returns Result.success(Unit)
        every { pdfReaderEngine.getProgress() } returns PdfProgress(currentPage = 1, totalPages = 50, progressPercentage = 2f)
        every { pdfReaderEngine.bookId } returns pdfPath
        coEvery { mediaItemDao.getMediaItemByFilePath(pdfPath) } returns item
        every { readingProgressRepository.getProgress(99L) } returns flowOf(
            ReadingProgress(itemId = 99L, currentPage = 17, percentage = 34f)
        )
        coEvery { bookmarkRepository.getBookmarksForItem(99L) } returns listOf(
            Bookmark(bookmarkId = 1L, itemId = 99L, page = 5),
            Bookmark(bookmarkId = 2L, itemId = 99L, page = 22)
        )
        coEvery { readerSettingsRepository.getPdfColorMode() } returns "Sepia"
        every { readerSettingsRepository.getPdfAutoMarginCrop() } returns true

        val viewModel = createViewModel()
        viewModel.loadPDF(pdfPath)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isLoaded)
        assertEquals(17, state.currentPage)
        assertEquals(50, state.totalPages)
        assertEquals(PdfColorMode.SEPIA, state.colorMode)
        assertTrue(state.autoMarginCrop)
        assertEquals(listOf(5, 22), viewModel.bookmarks.value)
        coVerify { pdfReaderEngine.goToPage(16) }
    }

    @Test
    fun navigationEvents_persistProgressToRepository() = runTest {
        val pdfPath = "/storage/emulated/0/manual.pdf"
        val item = mockk<MediaItem>(relaxed = true)
        every { item.itemId } returns 42L

        coEvery { pdfReaderEngine.open(any(), any()) } returns Result.success(Unit)
        every { pdfReaderEngine.getProgress() } returns PdfProgress(currentPage = 1, totalPages = 10, progressPercentage = 10f)
        coEvery { mediaItemDao.getMediaItemByFilePath(pdfPath) } returns item
        every { readingProgressRepository.getProgress(42L) } returns flowOf(null)
        coEvery { bookmarkRepository.getBookmarksForItem(42L) } returns emptyList()

        val viewModel = createViewModel()
        viewModel.loadPDF(pdfPath)
        advanceUntilIdle()

        viewModel.nextPage()
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.currentPage)
        coVerify {
            readingProgressRepository.updateProgress(
                itemId = 42L,
                currentPage = 2,
                percentage = 20f,
                currentPosition = 2L,
                currentChapter = 2
            )
        }

        viewModel.goToPage(8)
        advanceUntilIdle()
        assertEquals(8, viewModel.uiState.value.currentPage)
        coVerify {
            readingProgressRepository.updateProgress(
                itemId = 42L,
                currentPage = 8,
                percentage = 80f,
                currentPosition = 8L,
                currentChapter = 8
            )
        }

        viewModel.previousPage()
        advanceUntilIdle()
        assertEquals(7, viewModel.uiState.value.currentPage)
        coVerify {
            readingProgressRepository.updateProgress(
                itemId = 42L,
                currentPage = 7,
                percentage = 70f,
                currentPosition = 7L,
                currentChapter = 7
            )
        }
    }

    @Test
    fun toggleBookmark_persistsInsertAndDeleteViaBookmarkRepository() = runTest {
        val pdfPath = "/storage/emulated/0/book.pdf"
        val item = mockk<MediaItem>(relaxed = true)
        every { item.itemId } returns 7L

        coEvery { pdfReaderEngine.open(any(), any()) } returns Result.success(Unit)
        every { pdfReaderEngine.getProgress() } returns PdfProgress(currentPage = 1, totalPages = 20, progressPercentage = 5f)
        coEvery { mediaItemDao.getMediaItemByFilePath(pdfPath) } returns item
        every { readingProgressRepository.getProgress(7L) } returns flowOf(null)
        coEvery { bookmarkRepository.getBookmarksForItem(7L) } returns emptyList()
        coEvery { bookmarkRepository.insertBookmark(any()) } returns 501L

        val viewModel = createViewModel()
        viewModel.loadPDF(pdfPath)
        advanceUntilIdle()

        viewModel.goToPage(4)
        advanceUntilIdle()

        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertEquals(listOf(4), viewModel.bookmarks.value)
        coVerify(exactly = 1) { bookmarkRepository.insertBookmark(match { it.itemId == 7L && it.page == 4 }) }

        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertTrue(viewModel.bookmarks.value.isEmpty())
        coVerify(exactly = 1) { bookmarkRepository.deleteBookmark(501L) }
    }

    @Test
    fun unindexedExternalPdf_handlesNullMediaItemGracefully() = runTest {
        val contentUri = "content://com.android.externalstorage/document/external.pdf"
        val sourceSlot = slot<BookSource>()

        coEvery { pdfReaderEngine.open(any(), capture(sourceSlot)) } returns Result.success(Unit)
        every { pdfReaderEngine.getProgress() } returns PdfProgress(currentPage = 1, totalPages = 5, progressPercentage = 20f)
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.loadPDF(contentUri)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isLoaded)
        assertNull(viewModel.uiState.value.error)
        assertTrue(sourceSlot.captured is BookSource.File)
        assertEquals("content", (sourceSlot.captured as BookSource.File).uri.scheme)

        viewModel.nextPage()
        viewModel.toggleBookmark()
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.currentPage)
        assertEquals(listOf(2), viewModel.bookmarks.value)
        coVerify(exactly = 0) { readingProgressRepository.updateProgress(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { bookmarkRepository.insertBookmark(any()) }
    }

    @Test
    fun performSearch_delegatesToPdfSearchEngineAndMapsResults() = runTest {
        val localTempPath = "/cache/temp_pdf_123.pdf"
        coEvery { pdfReaderEngine.open(any(), any()) } returns Result.success(Unit)
        every { pdfReaderEngine.getProgress() } returns PdfProgress(currentPage = 1, totalPages = 30, progressPercentage = 3.3f)
        every { pdfReaderEngine.bookId } returns localTempPath
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null
        coEvery { pdfSearchEngine.searchInPDF(filePath = localTempPath, query = "architecture") } returns listOf(
            EngineSearchResult(pageNumber = 12, context = "...system architecture overview...", matchPosition = 42),
            EngineSearchResult(pageNumber = 27, context = "...clean architecture layers...", matchPosition = 18)
        )

        val viewModel = createViewModel()
        viewModel.loadPDF("content://provider/doc.pdf")
        advanceUntilIdle()

        viewModel.setSearchQuery("architecture")
        advanceUntilIdle()

        val results = viewModel.uiState.value.searchResults
        assertFalse(viewModel.uiState.value.isSearching)
        assertEquals(2, results.size)
        assertEquals(12, results[0].pageNumber)
        assertTrue(results[0].context.contains("architecture"))
        assertEquals(27, results[1].pageNumber)
        coVerify(exactly = 1) { pdfSearchEngine.searchInPDF(filePath = localTempPath, query = "architecture") }
    }

    @Test
    fun setColorModeAndAutoMarginCrop_persistViaReaderSettingsRepository() = runTest {
        val viewModel = createViewModel()

        viewModel.setColorMode(PdfColorMode.NIGHT)
        viewModel.setAutoMarginCrop(true)
        advanceUntilIdle()

        assertEquals(PdfColorMode.NIGHT, viewModel.uiState.value.colorMode)
        assertTrue(viewModel.uiState.value.nightMode)
        assertTrue(viewModel.uiState.value.autoMarginCrop)
        coVerify(exactly = 1) { readerSettingsRepository.setPdfColorMode("Dark") }
        verify(exactly = 1) { readerSettingsRepository.setPdfAutoMarginCrop(true) }
    }
}
