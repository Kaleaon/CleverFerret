package com.universalmedialibrary.ui.reader

import com.universalmedialibrary.data.local.dao.ComicPanelDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.ComicReadingSession
import com.universalmedialibrary.data.preferences.ComicPreferences
import com.universalmedialibrary.data.preferences.ReadiumPreferencesStore
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.ai.GeminiTTSService
import com.universalmedialibrary.services.comic.ComicDataService
import com.universalmedialibrary.services.comic.GeminiComicService
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComicReaderViewModelSessionTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var geminiComicService: GeminiComicService
    private lateinit var comicDataService: ComicDataService
    private lateinit var geminiTTSService: GeminiTTSService
    private lateinit var comicPanelDao: ComicPanelDao
    private lateinit var readingProgressRepository: ReadingProgressRepository
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var preferencesStore: ReadiumPreferencesStore
    private lateinit var prefsFlow: MutableStateFlow<ComicPreferences>

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        geminiComicService = mockk(relaxed = true)
        comicDataService = mockk(relaxed = true)
        geminiTTSService = mockk(relaxed = true)
        comicPanelDao = mockk(relaxed = true)
        readingProgressRepository = mockk(relaxed = true)
        mediaItemDao = mockk(relaxed = true)
        prefsFlow = MutableStateFlow(
            ComicPreferences(
                readingMode = ReadingMode.WEBTOON,
                readingDirection = ReadingDirection.RIGHT_TO_LEFT
            )
        )
        preferencesStore = mockk(relaxed = true)
        every { preferencesStore.comicPreferences } returns prefsFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): ComicReaderViewModel = ComicReaderViewModel(
        geminiComicService = geminiComicService,
        comicDataService = comicDataService,
        geminiTTSService = geminiTTSService,
        comicPanelDao = comicPanelDao,
        readingProgressRepository = readingProgressRepository,
        mediaItemDao = mediaItemDao,
        preferencesStore = preferencesStore
    )

    @Test
    fun initializeSessionAppliesGlobalDefaultsWhenSessionIsMissing() = runTest {
        coEvery { comicPanelDao.getReadingSession(101L) } returns null
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.initializeSessionForExtractedPages(
            comicId = 101L,
            comicPath = "content://comic/101",
            comicTitle = "Solo Manhwa",
            pagePaths = listOf("/tmp/p1.jpg", "/tmp/p2.jpg", "/tmp/p3.jpg")
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isSessionRestored)
        assertEquals(ReadingMode.WEBTOON, state.readingMode)
        assertEquals(ReadingDirection.RIGHT_TO_LEFT, state.readingDirection)
        assertEquals(3, state.totalPages)
        coVerify { comicPanelDao.insertReadingSession(any()) }
    }

    @Test
    fun initializeSessionRestoresSavedReadingSession() = runTest {
        val savedSession = ComicReadingSession(
            comicId = 202L,
            comicFilePath = "content://comic/202",
            comicTitle = "Saved Manga",
            currentPage = 2,
            totalPages = 4,
            readingMode = ReadingMode.PAGE_BY_PAGE.name,
            isRightToLeft = true,
            readingDirection = ReadingDirection.RIGHT_TO_LEFT.name
        )
        coEvery { comicPanelDao.getReadingSession(202L) } returns savedSession
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.initializeSessionForExtractedPages(
            comicId = 202L,
            comicPath = "content://comic/202",
            comicTitle = "Saved Manga",
            pagePaths = listOf("/tmp/p1.jpg", "/tmp/p2.jpg", "/tmp/p3.jpg", "/tmp/p4.jpg")
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.currentPage)
        assertEquals(ReadingMode.PAGE_BY_PAGE, state.readingMode)
        assertEquals(ReadingDirection.RIGHT_TO_LEFT, state.readingDirection)
    }

    @Test
    fun reportProgressUpdatesStateAndPersistsToDao() = runTest {
        coEvery { comicPanelDao.getReadingSession(303L) } returns null
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.initializeSessionForExtractedPages(
            comicId = 303L,
            comicPath = "content://comic/303",
            comicTitle = "Webtoon Episode",
            pagePaths = listOf("/tmp/p1.jpg", "/tmp/p2.jpg", "/tmp/p3.jpg")
        )
        advanceUntilIdle()

        viewModel.reportProgress(page = 2)
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.currentPage)
        coVerify { comicPanelDao.updateReadingProgress(303L, 2, 0, any()) }
    }

    @Test
    fun setModeDirectionAndSaveDefaultsDispatchUpdates() = runTest {
        coEvery { comicPanelDao.getReadingSession(404L) } returns null
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.initializeSessionForExtractedPages(
            comicId = 404L,
            comicPath = "content://comic/404",
            comicTitle = "Toggle Comic",
            pagePaths = listOf("/tmp/p1.jpg", "/tmp/p2.jpg")
        )
        advanceUntilIdle()

        viewModel.setReadingMode(ReadingMode.PAGE_BY_PAGE)
        viewModel.setReadingDirection(ReadingDirection.LEFT_TO_RIGHT)
        viewModel.saveComicPreferencesAsDefault(ReadingMode.PAGE_BY_PAGE, ReadingDirection.LEFT_TO_RIGHT)
        advanceUntilIdle()

        assertEquals(ReadingMode.PAGE_BY_PAGE, viewModel.uiState.value.readingMode)
        assertEquals(ReadingDirection.LEFT_TO_RIGHT, viewModel.uiState.value.readingDirection)
        coVerify { comicPanelDao.updateReadingMode(404L, ReadingMode.PAGE_BY_PAGE.name) }
        coVerify { comicPanelDao.updateReadingDirection(404L, ReadingDirection.LEFT_TO_RIGHT.name, false) }
        coVerify {
            preferencesStore.saveComicPreferences(
                match {
                    it.readingMode == ReadingMode.PAGE_BY_PAGE &&
                        it.readingDirection == ReadingDirection.LEFT_TO_RIGHT
                }
            )
        }
    }

    @Test
    fun toggleCropSpreadAndMarkCompletedUpdatesStateAndRecordsFullProgress() = runTest {
        val mediaItem = com.universalmedialibrary.data.local.entity.MediaItem(
            itemId = 999L,
            libraryId = 1L,
            filePath = "content://comic/505",
            fileName = "Chapter 12.cbz",
            fileExtension = "cbz"
        )
        coEvery { comicPanelDao.getReadingSession(505L) } returns null
        coEvery { mediaItemDao.getMediaItemByFilePath("content://comic/505") } returns mediaItem
        coEvery { mediaItemDao.getItemByPath("content://comic/505") } returns mediaItem

        val viewModel = createViewModel()
        viewModel.initializeSessionForExtractedPages(
            comicId = 505L,
            comicPath = "content://comic/505",
            comicTitle = "Chapter 12",
            pagePaths = listOf("/tmp/p1.jpg", "/tmp/p2.jpg", "/tmp/p3.jpg")
        )
        advanceUntilIdle()

        viewModel.toggleBorderCrop()
        viewModel.cycleSpreadMode()
        viewModel.setCurrentZoomScale(3.5f)
        viewModel.markCurrentIssueCompleted()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(com.universalmedialibrary.data.preferences.ComicBorderCropMode.AUTO, state.borderCropMode)
        assertEquals(com.universalmedialibrary.data.preferences.ComicSpreadMode.AUTO_LANDSCAPE, state.spreadMode)
        assertEquals(3.5f, state.currentZoomScale, 0.01f)
        assertEquals(2, state.currentPage)

        coVerify { comicPanelDao.updateReadingProgress(505L, 2, 0, any()) }
        coVerify {
            readingProgressRepository.updateProgress(
                itemId = 999L,
                currentPage = 3,
                percentage = 100f,
                currentChapter = 3,
                currentPosition = 0L
            )
        }
    }
}
