package com.universalmedialibrary.ui.reader

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.epub.EpubChapter
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.epub.EpubReaderState
import com.universalmedialibrary.services.reader.AnnotationExportFormat
import com.universalmedialibrary.services.reader.AnnotationService
import com.universalmedialibrary.services.reader.SearchResult
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val DAY_MILLIS = 86_400_000L
private const val EPOCH_BASE = 20_000L
private const val TEN_SECONDS_MS = 10_000L
private const val FORTY_FIVE_SECONDS_MS = 45_000L
private const val FIVE_MINUTES_MS = 300_000L
private const val ONE_SECOND_MS = 1000L
private const val TEST_ITEM_ID_A = 42L
private const val TEST_ITEM_ID_B = 100L
private const val TOTAL_CHAPTERS_COUNT = 10
private const val FIVE_MINUTES = 5
private const val TARGET_CHAPTER_INDEX = 3
private const val MATCH_START_OFFSET = 12
private const val MATCH_END_OFFSET = 18

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class EPUBReaderViewModelSessionTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val epubReaderService: EpubReaderService = mockk(relaxed = true)
    private val annotationService: AnnotationService = mockk(relaxed = true)
    private val readerSettingsRepository: ReaderSettingsRepository = mockk(relaxed = true)
    private val readingProgressRepository: ReadingProgressRepository = mockk(relaxed = true)
    private val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    private val mediaItemDao: MediaItemDao = mockk(relaxed = true)
    private val epubPositionCoordinator: EpubPositionCoordinator = mockk(relaxed = true)
    private val readerStateFlow = MutableStateFlow(
        EpubReaderState(
            isLoaded = true,
            currentChapter = 1,
            totalChapters = TOTAL_CHAPTERS_COUNT
        )
    )

    private lateinit var viewModel: EPUBReaderViewModel

    @Before
    fun setup() {
        every { epubReaderService.readerState } returns readerStateFlow
        every { readerSettingsRepository.getGlobalSettingsFlow() } returns flowOf(ReaderSettings.default())
        every { readerSettingsRepository.getReaderSettingsFlow(any()) } returns flowOf(
            ReaderSettings.fromEntity(ReaderSettings.default())
        )
        every { readerSettingsRepository.getCustomFontsFlow() } returns flowOf(emptyList())
        every { readingProgressRepository.getProgress(any()) } returns flowOf(null)
        coEvery { bookmarkRepository.getBookmarksForItem(any()) } returns emptyList()
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getMediaItemByPath(any()) } returns null
        coEvery { epubPositionCoordinator.loadPosition(any(), any()) } returns null
        coEvery { epubPositionCoordinator.getBookmarkedChapters(any(), any()) } returns emptySet()
        coEvery { epubReaderService.loadEPUB(any<android.net.Uri>(), any()) } returns true
        coEvery { epubReaderService.loadEPUB(any<java.io.File>(), any()) } returns true
        viewModel = EPUBReaderViewModel(
            epubReaderService = epubReaderService,
            annotationService = annotationService,
            readerSettingsRepository = readerSettingsRepository,
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            mediaItemDao = mediaItemDao,
            epubPositionCoordinator = epubPositionCoordinator
        )
    }

    @Test
    fun recordActiveSession_underThirtySeconds_doesNotRecordSession() = runTest {
        viewModel.ioScope = this
        val startTime = EPOCH_BASE * DAY_MILLIS + ONE_SECOND_MS
        val currentTime = startTime + TEN_SECONDS_MS

        viewModel.currentItemId = TEST_ITEM_ID_A
        viewModel.sessionStartTime = startTime

        viewModel.recordActiveSession(currentTime = currentTime)
        advanceUntilIdle()

        coVerify(exactly = 0) {
            annotationService.recordReadingSession(any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun recordActiveSession_overThirtySeconds_recordsReadingSession() = runTest {
        viewModel.ioScope = this
        val startTime = EPOCH_BASE * DAY_MILLIS + ONE_SECOND_MS
        val currentTime = startTime + FORTY_FIVE_SECONDS_MS

        viewModel.currentItemId = TEST_ITEM_ID_A
        viewModel.sessionStartTime = startTime

        viewModel.recordActiveSession(currentTime = currentTime)
        advanceUntilIdle()

        coVerify(atLeast = 1) {
            annotationService.recordReadingSession(
                itemId = TEST_ITEM_ID_A,
                readingTimeMinutes = 1,
                pagesRead = any(),
                chaptersCompleted = any(),
                wordsRead = any(),
                startProgress = any(),
                endProgress = any(),
                date = EPOCH_BASE * DAY_MILLIS
            )
        }
    }

    @Test
    fun recordActiveSession_midnightTransition_attributesTimeWithoutDoubleCounting() = runTest {
        viewModel.ioScope = this
        val startTime = EPOCH_BASE * DAY_MILLIS - FIVE_MINUTES_MS
        val currentTime = EPOCH_BASE * DAY_MILLIS + FIVE_MINUTES_MS

        viewModel.currentItemId = TEST_ITEM_ID_B
        viewModel.sessionStartTime = startTime

        viewModel.recordActiveSession(currentTime = currentTime)
        advanceUntilIdle()

        val day1Date = (EPOCH_BASE - 1) * DAY_MILLIS
        val day2Date = EPOCH_BASE * DAY_MILLIS

        coVerify(atLeast = 1) {
            annotationService.recordReadingSession(
                itemId = TEST_ITEM_ID_B,
                readingTimeMinutes = FIVE_MINUTES,
                pagesRead = any(),
                chaptersCompleted = any(),
                wordsRead = any(),
                startProgress = any(),
                endProgress = any(),
                date = day1Date
            )
        }

        coVerify(atLeast = 1) {
            annotationService.recordReadingSession(
                itemId = TEST_ITEM_ID_B,
                readingTimeMinutes = FIVE_MINUTES,
                pagesRead = any(),
                chaptersCompleted = any(),
                wordsRead = any(),
                startProgress = any(),
                endProgress = any(),
                date = day2Date
            )
        }
    }

    @Test
    fun closeReader_recordsSessionAndResetsStartTime() = runTest {
        viewModel.ioScope = this
        viewModel.currentItemId = TEST_ITEM_ID_A
        viewModel.sessionStartTime = System.currentTimeMillis() - FORTY_FIVE_SECONDS_MS

        viewModel.closeReader()
        advanceUntilIdle()

        coVerify(atLeast = 1) {
            annotationService.recordReadingSession(
                itemId = TEST_ITEM_ID_A,
                readingTimeMinutes = 1,
                pagesRead = any(),
                chaptersCompleted = any(),
                wordsRead = any(),
                startProgress = any(),
                endProgress = any(),
                date = any()
            )
        }

        assertEquals(0L, viewModel.sessionStartTime)
    }

    @Test
    fun nextChapter_recordsSessionIfDurationExceedsThreshold() = runTest {
        viewModel.ioScope = this
        every { epubReaderService.nextChapter() } returns true

        viewModel.currentItemId = TEST_ITEM_ID_A
        viewModel.sessionStartTime = System.currentTimeMillis() - FORTY_FIVE_SECONDS_MS

        viewModel.nextChapter()
        advanceUntilIdle()

        coVerify(atLeast = 1) {
            annotationService.recordReadingSession(
                itemId = TEST_ITEM_ID_A,
                readingTimeMinutes = 1,
                pagesRead = any(),
                chaptersCompleted = 1,
                wordsRead = any(),
                startProgress = any(),
                endProgress = any(),
                date = any()
            )
        }
    }

    @Test
    fun searchInBook_withIndexedResults_emitsMatchesFromAnnotationService() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        val expectedResults = listOf(
            SearchResult(
                itemId = TEST_ITEM_ID_A,
                chapterIndex = TARGET_CHAPTER_INDEX,
                chapterTitle = "Chapter 4",
                startOffset = MATCH_START_OFFSET,
                endOffset = MATCH_END_OFFSET,
                matchedText = "The ancient dragon awoke beneath the mountain.",
                query = "dragon"
            )
        )
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "dragon") } returns expectedResults

        viewModel.searchInBook("  dragon  ")
        advanceUntilIdle()

        coVerify(exactly = 1) { annotationService.searchInBook(TEST_ITEM_ID_A, "dragon") }
        val state = viewModel.uiState.value
        assertEquals("dragon", state.searchQuery)
        assertEquals(expectedResults, state.searchResults)
        assertFalse(state.isSearching)
        assertTrue(state.hasSearched)
    }

    @Test
    fun searchInBook_withoutIndexedResults_searchesLoadedChapterText() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "compass") } returns emptyList()
        readerStateFlow.value = EpubReaderState(
            isLoaded = true,
            currentChapter = 0,
            totalChapters = 2,
            chapters = listOf(
                EpubChapter(
                    index = 0,
                    title = "Prologue",
                    content = "<p>The night was calm and clear.</p>",
                    resourceId = "ch0"
                ),
                EpubChapter(
                    index = 1,
                    title = "Chapter 2",
                    content = "<p>She checked the brass compass before setting sail.</p>",
                    resourceId = "ch1"
                )
            )
        )

        viewModel.searchInBook("compass")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.searchResults.size)
        assertEquals(1, state.searchResults.first().chapterIndex)
        assertEquals("Chapter 2", state.searchResults.first().chapterTitle)
        assertTrue(state.searchResults.first().matchedText.contains("compass", ignoreCase = true))
        assertFalse(state.isSearching)
        assertTrue(state.hasSearched)
    }

    @Test
    fun searchInBook_blankOrWhitespaceQuery_clearsResultsWithoutDispatchingSearch() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "harbor") } returns listOf(
            SearchResult(
                itemId = TEST_ITEM_ID_A,
                chapterIndex = 1,
                chapterTitle = "Chapter 2",
                startOffset = 0,
                endOffset = MATCH_END_OFFSET,
                matchedText = "Lights glimmered along the harbor.",
                query = "harbor"
            )
        )

        viewModel.searchInBook("harbor")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.searchResults.size)

        viewModel.searchInBook("   ")
        advanceUntilIdle()

        coVerify(exactly = 1) { annotationService.searchInBook(any(), any()) }
        val state = viewModel.uiState.value
        assertEquals("", state.searchQuery)
        assertTrue(state.searchResults.isEmpty())
        assertFalse(state.isSearching)
        assertFalse(state.hasSearched)
    }

    @Test
    fun searchInBook_zeroMatches_emitsEmptyResultsAndMarksSearched() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "unmatched") } returns emptyList()

        viewModel.searchInBook("unmatched")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("unmatched", state.searchQuery)
        assertTrue(state.searchResults.isEmpty())
        assertFalse(state.isSearching)
        assertTrue(state.hasSearched)
    }

    @Test
    fun clearSearch_andCloseReader_clearActiveSearchResults() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "lantern") } returns listOf(
            SearchResult(
                itemId = TEST_ITEM_ID_A,
                chapterIndex = 2,
                chapterTitle = "Chapter 3",
                startOffset = 0,
                endOffset = MATCH_END_OFFSET,
                matchedText = "A warm lantern hung by the door.",
                query = "lantern"
            )
        )

        viewModel.searchInBook("lantern")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.searchResults.size)

        viewModel.clearSearch()
        assertTrue(viewModel.uiState.value.searchResults.isEmpty())
        assertEquals("", viewModel.uiState.value.searchQuery)
        assertFalse(viewModel.uiState.value.hasSearched)

        viewModel.searchInBook("lantern")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.searchResults.size)

        viewModel.closeReader()
        assertTrue(viewModel.uiState.value.searchResults.isEmpty())
        assertEquals("", viewModel.uiState.value.searchQuery)
        assertFalse(viewModel.uiState.value.hasSearched)
    }

    @Test
    fun jumpToChapter_fromSearchResult_navigatesToSelectedChapter() = runTest {
        viewModel.currentItemId = TEST_ITEM_ID_A
        val expectedResult = SearchResult(
            itemId = TEST_ITEM_ID_A,
            chapterIndex = TARGET_CHAPTER_INDEX,
            chapterTitle = "Chapter 4",
            startOffset = MATCH_START_OFFSET,
            endOffset = MATCH_END_OFFSET,
            matchedText = "A hidden passage opened behind the shelf.",
            query = "passage"
        )
        coEvery { annotationService.searchInBook(TEST_ITEM_ID_A, "passage") } returns listOf(expectedResult)
        every { epubReaderService.jumpToChapter(TARGET_CHAPTER_INDEX) } answers {
            readerStateFlow.value = readerStateFlow.value.copy(
                currentChapter = TARGET_CHAPTER_INDEX,
                currentContent = "<p>A hidden passage opened behind the shelf.</p>"
            )
            true
        }

        viewModel.searchInBook("passage")
        advanceUntilIdle()

        val selectedResult = viewModel.uiState.value.searchResults.single()
        viewModel.jumpToChapter(selectedResult.chapterIndex)
        advanceUntilIdle()

        verify(exactly = 1) { epubReaderService.jumpToChapter(TARGET_CHAPTER_INDEX) }
        assertEquals(TARGET_CHAPTER_INDEX, viewModel.uiState.value.currentChapter)
        assertEquals("<p>A hidden passage opened behind the shelf.</p>", viewModel.uiState.value.currentContent)
    }

    @Test
    fun exportAnnotations_delegatesToAnnotationServiceWithBookMetadata() = runTest {
        readerStateFlow.value = EpubReaderState(
            bookTitle = "Frankenstein",
            bookAuthor = "Mary Shelley",
            isLoaded = true,
            currentChapter = 0,
            totalChapters = TOTAL_CHAPTERS_COUNT
        )
        advanceUntilIdle()
        viewModel.currentItemId = TEST_ITEM_ID_A
        coEvery {
            annotationService.exportAnnotations(
                itemId = TEST_ITEM_ID_A,
                bookTitle = "Frankenstein",
                bookAuthor = "Mary Shelley",
                format = AnnotationExportFormat.MARKDOWN
            )
        } returns "# Frankenstein\n"

        val result = viewModel.exportAnnotations(AnnotationExportFormat.MARKDOWN)

        assertEquals("# Frankenstein\n", result)
        coVerify(exactly = 1) {
            annotationService.exportAnnotations(
                itemId = TEST_ITEM_ID_A,
                bookTitle = "Frankenstein",
                bookAuthor = "Mary Shelley",
                format = AnnotationExportFormat.MARKDOWN
            )
        }
    }
}
