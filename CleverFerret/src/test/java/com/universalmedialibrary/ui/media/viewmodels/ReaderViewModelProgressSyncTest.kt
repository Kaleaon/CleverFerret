package com.universalmedialibrary.ui.media.viewmodels

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.local.entity.ReaderSettingsEntity
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.services.epub.EpubChapter
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.epub.EpubReaderState
import com.universalmedialibrary.services.epub.SavedEpubPosition
import com.universalmedialibrary.services.reader.ComicReaderEngine
import com.universalmedialibrary.services.reader.ReaderType
import com.universalmedialibrary.services.reader.UnifiedReaderService
import com.universalmedialibrary.services.webfiction.WebFictionService
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private const val BOOK_ID = 55L
private const val SAVED_CHAPTER_INDEX = 3
private const val SAVED_PAGE = 4
private const val SAVED_SCROLL_RATIO = 0.58f
private const val UPDATED_SCROLL_RATIO = 0.74f
private const val DEBOUNCE_DELAY_MS = 500L
private const val SHORT_DELAY_MS = 200L
private const val FLOAT_TOLERANCE = 0.001f

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReaderViewModelProgressSyncTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var bookRepository: BookRepository
    private lateinit var bookmarkRepository: BookmarkRepository
    private lateinit var unifiedReaderService: UnifiedReaderService
    private lateinit var epubReaderService: EpubReaderService
    private lateinit var readerSettingsRepository: ReaderSettingsRepository
    private lateinit var epubPositionCoordinator: EpubPositionCoordinator

    private val chapters = listOf(
        EpubChapter(0, "Chapter 1", "<p>Chapter one text</p>", "ch1"),
        EpubChapter(1, "Chapter 2", "<p>Chapter two text</p>", "ch2"),
        EpubChapter(2, "Chapter 3", "<p>Chapter three text</p>", "ch3"),
        EpubChapter(3, "Chapter 4", "<p>Chapter four target text</p>", "ch4"),
        EpubChapter(4, "Chapter 5", "<p>Chapter five text</p>", "ch5")
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        bookRepository = mockk(relaxed = true)
        bookmarkRepository = mockk(relaxed = true)
        unifiedReaderService = mockk(relaxed = true)
        epubReaderService = mockk(relaxed = true)
        readerSettingsRepository = mockk(relaxed = true)
        epubPositionCoordinator = mockk(relaxed = true)

        every { readerSettingsRepository.getGlobalSettingsFlow() } returns MutableStateFlow(ReaderSettingsEntity())
        every { readerSettingsRepository.getReaderSettingsFlow(any()) } returns MutableStateFlow(
            ReaderSettings.fromEntity(ReaderSettingsEntity())
        )
        every { readerSettingsRepository.getCustomFontsFlow() } returns MutableStateFlow(emptyList())

        coEvery { bookRepository.getBookById(BOOK_ID) } returns MediaItem(
            itemId = BOOK_ID,
            filePath = "/tmp/test-novel.epub",
            fileName = "test-novel.epub"
        )
        val epubService = mockk<com.universalmedialibrary.services.epub.ReadiumEpubService>(relaxed = true)
        coEvery { unifiedReaderService.openPublication("/tmp/test-novel.epub") } returns ReaderType.Epub(
            filePath = "/tmp/test-novel.epub",
            metadata = mockk(relaxed = true),
            service = epubService
        )
        coEvery { epubReaderService.loadEPUB(any<File>(), any()) } returns true
        every { epubReaderService.readerState } returns MutableStateFlow(
            EpubReaderState(
                isLoaded = true,
                totalChapters = chapters.size,
                currentChapter = SAVED_CHAPTER_INDEX,
                chapters = chapters,
                currentContent = chapters[SAVED_CHAPTER_INDEX].content
            )
        )
    }

    @Test
    fun loadBookAndProgress_syncsChapterContentBookmarkAndPendingScrollRatio() = runTest {
        coEvery { epubPositionCoordinator.loadPosition(BOOK_ID) } returns SavedEpubPosition(
            chapterIndex = SAVED_CHAPTER_INDEX,
            scrollRatio = SAVED_SCROLL_RATIO,
            percentage = 71.6f,
            currentPage = SAVED_PAGE
        )
        coEvery { bookmarkRepository.getBookmarksForItem(BOOK_ID) } returns listOf(
            Bookmark(bookmarkId = 10L, itemId = BOOK_ID, page = SAVED_PAGE, chapter = "Chapter 4")
        )

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(SAVED_PAGE, state.currentPage)
        assertEquals(SAVED_CHAPTER_INDEX, state.currentChapterIndex)
        assertEquals("Chapter 4", state.currentChapter?.title)
        assertEquals("<p>Chapter four target text</p>", state.currentContent.htmlContent)
        assertTrue(state.isCurrentPageBookmarked)
        assertEquals(SAVED_SCROLL_RATIO, state.pendingScrollRatio, FLOAT_TOLERANCE)
        coVerify(exactly = 1) {
            epubReaderService.loadEPUB(file = File("/tmp/test-novel.epub"), initialChapter = SAVED_CHAPTER_INDEX)
        }
    }

    @Test
    fun onScrollRatioChanged_debouncesWritesBy500msAndFlushPersistsImmediately() = runTest {
        coEvery { epubPositionCoordinator.loadPosition(BOOK_ID) } returns SavedEpubPosition(
            chapterIndex = SAVED_CHAPTER_INDEX,
            scrollRatio = SAVED_SCROLL_RATIO,
            percentage = 71.6f,
            currentPage = SAVED_PAGE
        )

        val viewModel = createViewModel()
        viewModel.ioScope = this
        advanceUntilIdle()

        viewModel.onScrollRatioChanged(0.62f)
        advanceTimeBy(SHORT_DELAY_MS)
        viewModel.onScrollRatioChanged(UPDATED_SCROLL_RATIO)
        advanceTimeBy(SHORT_DELAY_MS)

        coVerify(exactly = 0) {
            epubPositionCoordinator.savePosition(
                itemId = any(),
                fallbackUri = any(),
                chapterIndex = any(),
                totalChapters = any(),
                scrollRatio = any(),
                currentPage = any()
            )
        }

        advanceTimeBy(DEBOUNCE_DELAY_MS)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            epubPositionCoordinator.savePosition(
                itemId = BOOK_ID,
                fallbackUri = null,
                chapterIndex = SAVED_CHAPTER_INDEX,
                totalChapters = chapters.size,
                scrollRatio = UPDATED_SCROLL_RATIO,
                currentPage = SAVED_PAGE
            )
        }

        viewModel.onScrollRatioChanged(0.90f)
        viewModel.flushReadingProgress()
        advanceUntilIdle()

        coVerify(exactly = 1) {
            epubPositionCoordinator.savePosition(
                itemId = BOOK_ID,
                fallbackUri = null,
                chapterIndex = SAVED_CHAPTER_INDEX,
                totalChapters = chapters.size,
                scrollRatio = 0.90f,
                currentPage = SAVED_PAGE
            )
        }
    }

    private fun createViewModel(): ReaderViewModel {
        val handle = SavedStateHandle(mapOf("mediaId" to BOOK_ID.toString(), "mediaType" to "book"))
        return ReaderViewModel(
            savedStateHandle = handle,
            context = context,
            bookRepository = bookRepository,
            comicRepository = mockk<ComicRepository>(relaxed = true),
            readingProgressRepository = mockk<ReadingProgressRepository>(relaxed = true),
            bookmarkRepository = bookmarkRepository,
            webFictionRepository = mockk<WebFictionRepository>(relaxed = true),
            unifiedReaderService = unifiedReaderService,
            epubReaderService = epubReaderService,
            comicReaderEngine = mockk<ComicReaderEngine>(relaxed = true),
            webFictionService = mockk<WebFictionService>(relaxed = true),
            readerSettingsRepository = readerSettingsRepository,
            epubPositionCoordinator = epubPositionCoordinator
        )
    }
}
