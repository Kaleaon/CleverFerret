package com.universalmedialibrary.ui.reader

import android.content.Context
import com.universalmedialibrary.data.local.dao.ComicPanelDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.ComicReadingSession
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.preferences.ComicPreferences
import com.universalmedialibrary.data.preferences.ReadiumPreferencesStore
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.ai.GeminiTTSService
import com.universalmedialibrary.services.comic.ComicDataService
import com.universalmedialibrary.services.comic.GeminiComicService
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComicReaderViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @MockK(relaxed = true)
    lateinit var context: Context

    @MockK(relaxed = true)
    lateinit var geminiComicService: GeminiComicService

    @MockK(relaxed = true)
    lateinit var comicDataService: ComicDataService

    @MockK(relaxed = true)
    lateinit var geminiTTSService: GeminiTTSService

    @MockK(relaxed = true)
    lateinit var comicPanelDao: ComicPanelDao

    @MockK(relaxed = true)
    lateinit var readingProgressRepository: ReadingProgressRepository

    @MockK(relaxed = true)
    lateinit var mediaItemDao: MediaItemDao

    @MockK(relaxed = true)
    lateinit var preferencesStore: ReadiumPreferencesStore

    private lateinit var viewModel: ComicReaderViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        MockKAnnotations.init(this)
        every { preferencesStore.comicPreferences } returns MutableStateFlow(ComicPreferences())
        viewModel = ComicReaderViewModel(
            geminiComicService = geminiComicService,
            comicDataService = comicDataService,
            geminiTTSService = geminiTTSService,
            comicPanelDao = comicPanelDao,
            readingProgressRepository = readingProgressRepository,
            mediaItemDao = mediaItemDao,
            preferencesStore = preferencesStore
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loadComic restores saved rtl direction webtoon mode and page even for content uri`() = runTest {
        val comicId = 101L
        val contentUri = "content://com.example.provider/document/manga.cbz"
        val savedSession = ComicReadingSession(
            comicId = comicId,
            comicFilePath = contentUri,
            comicTitle = "Saved Manga",
            currentPage = 7,
            totalPages = 20,
            readingMode = "WEBTOON",
            isRightToLeft = true,
            readingDirection = "RIGHT_TO_LEFT"
        )
        coEvery { comicPanelDao.getReadingSession(comicId) } returns savedSession

        viewModel.loadComic(context, contentUri, comicId)
        val state = withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                viewModel.uiState.first { !it.isLoading && it.readingSession != null }
            }
        }

        assertEquals(ReadingDirection.RIGHT_TO_LEFT, state.readingDirection)
        assertEquals(ReadingMode.WEBTOON, state.readingMode)
        assertEquals(7, state.currentPage)
        assertEquals(20, state.totalPages)
        assertEquals(savedSession, state.readingSession)
    }

    @Test
    fun `setReadingDirection and setReadingMode persist and update state`() = runTest {
        val comicId = 202L
        val uri = "content://com.example.provider/document/webtoon.cbz"
        coEvery { comicPanelDao.getReadingSession(comicId) } returns ComicReadingSession(
            comicId = comicId,
            comicFilePath = uri,
            comicTitle = "Webtoon",
            totalPages = 12
        )

        viewModel.loadComic(context, uri, comicId)
        withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                viewModel.uiState.first { !it.isLoading && it.readingSession != null }
            }
        }

        viewModel.setReadingDirection(ReadingDirection.RIGHT_TO_LEFT)
        viewModel.setReadingMode(ReadingMode.WEBTOON)

        assertEquals(ReadingDirection.RIGHT_TO_LEFT, viewModel.uiState.value.readingDirection)
        assertEquals(ReadingMode.WEBTOON, viewModel.uiState.value.readingMode)
        coVerify { comicPanelDao.updateReadingDirection(comicId, "RIGHT_TO_LEFT", true) }
        coVerify { comicPanelDao.updateReadingMode(comicId, "WEBTOON") }
    }

    @Test
    fun `reportProgress persists page to comic session and reading progress repository`() = runTest {
        val comicId = 303L
        val itemId = 77L
        val path = "content://com.example.provider/document/series.cbz"
        val mediaItem = mockk<MediaItem>(relaxed = true) {
            every { this@mockk.itemId } returns itemId
        }
        coEvery { mediaItemDao.getMediaItemByFilePath(path) } returns mediaItem
        coEvery { comicPanelDao.getReadingSession(comicId) } returns null

        viewModel.loadComic(context, path, comicId)
        withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                viewModel.uiState.first { !it.isLoading && it.readingSession != null }
            }
        }

        viewModel.syncPageCount(totalPages = 10)
        viewModel.reportProgress(page = 4, panel = 0)

        coVerify { comicPanelDao.updateReadingProgress(comicId, 4, 0, any()) }
        coVerify {
            readingProgressRepository.updateProgress(
                itemId = itemId,
                currentPage = 5,
                percentage = 50f,
                currentChapter = 5,
                currentPosition = 0L
            )
        }
    }
}
