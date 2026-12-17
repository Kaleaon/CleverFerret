package com.universalmedialibrary.ui.reader

import android.app.Application
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.local.entity.ReaderSettingsEntity
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.services.epub.EpubChapter
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.epub.EpubReaderState
import com.universalmedialibrary.services.reader.AnnotationService
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private const val LIBRARY_ITEM_ID = 88L
private const val RESTORED_CHAPTER = 2
private const val RESTORED_RATIO = 0.45f
private const val NEW_SCROLL_RATIO = 0.72f
private const val DEBOUNCE_MS = 500L
private const val FLOAT_TOLERANCE = 0.001f

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EPUBReaderViewModelPersistenceTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var epubReaderService: EpubReaderService
    private lateinit var annotationService: AnnotationService
    private lateinit var readerSettingsRepository: ReaderSettingsRepository
    private lateinit var mediaProgressDao: MediaProgressDao
    private lateinit var progressSyncJournalDao: ProgressSyncJournalDao
    private lateinit var bookmarkDao: BookmarkDao
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var readingProgressRepository: ReadingProgressRepository
    private lateinit var bookmarkRepository: BookmarkRepository
    private lateinit var coordinator: EpubPositionCoordinator
    private lateinit var readerStateFlow: MutableStateFlow<EpubReaderState>
    private lateinit var progressFlow: MutableStateFlow<MediaProgress?>
    private val storedBookmarks = mutableListOf<Bookmark>()

    private val chapters = listOf(
        EpubChapter(0, "Chapter 1", "<p>One</p>", "c1"),
        EpubChapter(1, "Chapter 2", "<p>Two</p>", "c2"),
        EpubChapter(2, "Chapter 3", "<p>Three</p>", "c3"),
        EpubChapter(3, "Chapter 4", "<p>Four</p>", "c4")
    )

    @Before
    fun setup() {
        epubReaderService = mockk(relaxed = true)
        annotationService = mockk(relaxed = true)
        readerSettingsRepository = mockk(relaxed = true)
        mediaProgressDao = mockk(relaxed = true)
        progressSyncJournalDao = mockk(relaxed = true)
        bookmarkDao = mockk(relaxed = true)
        mediaItemDao = mockk(relaxed = true)
        readerStateFlow = MutableStateFlow(EpubReaderState())
        progressFlow = MutableStateFlow(null)
        storedBookmarks.clear()

        every { epubReaderService.readerState } returns readerStateFlow
        every { readerSettingsRepository.getGlobalSettingsFlow() } returns MutableStateFlow(ReaderSettingsEntity())
        every { readerSettingsRepository.getReaderSettingsFlow(any()) } returns MutableStateFlow(
            ReaderSettings.fromEntity(ReaderSettingsEntity())
        )
        every { readerSettingsRepository.getCustomFontsFlow() } returns MutableStateFlow(emptyList())

        every { mediaProgressDao.getProgressByItemId(LIBRARY_ITEM_ID.toString()) } returns progressFlow
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(LIBRARY_ITEM_ID.toString()) } answers {
            progressFlow.value
        }
        coEvery { mediaProgressDao.getProgressSnapshot(LIBRARY_ITEM_ID.toString(), any()) } answers {
            progressFlow.value
        }
        coEvery { mediaProgressDao.upsertProgress(any()) } answers {
            progressFlow.value = firstArg()
        }
        coEvery { progressSyncJournalDao.getLatestSequenceNumber(any()) } returns 0L
        configureBookmarkAndReaderMocks()

        val unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = mediaProgressDao,
            progressSyncJournalDao = progressSyncJournalDao
        )
        readingProgressRepository = ReadingProgressRepository(unifiedProgressRepository)
        bookmarkRepository = BookmarkRepository(bookmarkDao)
        val dataStoreFile = File(tempFolder.newFolder("epub_vm_ds"), "positions.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = TestScope(UnconfinedTestDispatcher()),
            produceFile = { dataStoreFile }
        )
        coordinator = EpubPositionCoordinator(
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            fallbackDataStore = dataStore
        )
    }

    private fun configureBookmarkAndReaderMocks() {
        coEvery { bookmarkDao.getBookmarksByMediaItem(LIBRARY_ITEM_ID) } answers {
            storedBookmarks.toList()
        }
        coEvery { bookmarkDao.insertBookmark(any()) } answers {
            val incoming = firstArg<Bookmark>()
            val assignedId = (storedBookmarks.size + 1).toLong()
            storedBookmarks.add(incoming.copy(bookmarkId = assignedId))
            assignedId
        }
        coEvery { bookmarkDao.deleteBookmark(any()) } answers {
            val id = firstArg<Long>()
            storedBookmarks.removeAll { it.bookmarkId == id }
        }
        coEvery { epubReaderService.loadEPUB(any<Uri>(), any()) } answers {
            val initialChapter = secondArg<Int>().coerceIn(0, chapters.lastIndex)
            readerStateFlow.value = EpubReaderState(
                isLoaded = true,
                bookTitle = "Persisted Novel",
                totalChapters = chapters.size,
                currentChapter = initialChapter,
                chapters = chapters,
                currentContent = chapters[initialChapter].content
            )
            true
        }
        every { epubReaderService.jumpToChapter(any()) } answers {
            val target = firstArg<Int>()
            if (target in chapters.indices) {
                readerStateFlow.value = readerStateFlow.value.copy(
                    currentChapter = target,
                    currentContent = chapters[target].content
                )
                true
            } else {
                false
            }
        }
    }

    @Test
    fun libraryEpub_resolvesMediaItemRestoresPositionAndPersistsBookmarks() = runTest {
        val filePath = "/storage/emulated/0/Books/dune.epub"
        coEvery { mediaItemDao.getMediaItemByFilePath(filePath) } returns MediaItem(
            itemId = LIBRARY_ITEM_ID,
            filePath = filePath,
            fileName = "dune.epub"
        )
        coordinator.savePosition(
            itemId = LIBRARY_ITEM_ID,
            chapterIndex = RESTORED_CHAPTER,
            totalChapters = chapters.size,
            scrollRatio = RESTORED_RATIO
        )

        val viewModel = createViewModel()
        viewModel.ioScope = this
        viewModel.loadBook("file://$filePath")
        advanceUntilIdle()

        assertEquals(LIBRARY_ITEM_ID, viewModel.currentItemId)
        assertEquals(RESTORED_CHAPTER, viewModel.uiState.value.currentChapter)
        assertEquals(RESTORED_RATIO, viewModel.uiState.value.pendingScrollRatio, FLOAT_TOLERANCE)
        assertFalse(viewModel.uiState.value.isCurrentChapterBookmarked)

        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isCurrentChapterBookmarked)
        assertEquals(1, storedBookmarks.size)
        assertEquals(RESTORED_CHAPTER + 1, storedBookmarks.single().page)

        viewModel.onScrollRatioChanged(NEW_SCROLL_RATIO)
        advanceTimeBy(DEBOUNCE_MS)
        advanceUntilIdle()

        // Reopen in a fresh ViewModel instance and verify both scroll ratio and bookmark state survive
        val reopened = createViewModel()
        reopened.ioScope = this
        reopened.loadBook("file://$filePath")
        advanceUntilIdle()

        assertEquals(RESTORED_CHAPTER, reopened.uiState.value.currentChapter)
        assertEquals(NEW_SCROLL_RATIO, reopened.uiState.value.pendingScrollRatio, FLOAT_TOLERANCE)
        assertTrue(reopened.uiState.value.isCurrentChapterBookmarked)
    }

    @Test
    fun externalNonLibraryUri_persistsChapterScrollAndBookmarkInFallbackStore() = runTest {
        val externalUri = "content://com.android.externalstorage.documents/document/standalone.epub"
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getMediaItemByPath(any()) } returns null

        val viewModel = createViewModel()
        viewModel.ioScope = this
        viewModel.loadBook(externalUri)
        advanceUntilIdle()

        viewModel.jumpToChapter(RESTORED_CHAPTER)
        advanceUntilIdle()
        viewModel.onScrollRatioChanged(NEW_SCROLL_RATIO)
        viewModel.toggleBookmark()
        viewModel.flushReadingProgress()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isCurrentChapterBookmarked)
        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { bookmarkDao.insertBookmark(any()) }

        // Reopen external URI and confirm fallback store restores chapter, scroll ratio, and bookmark
        val reopened = createViewModel()
        reopened.ioScope = this
        reopened.loadBook(externalUri)
        advanceUntilIdle()

        assertEquals(RESTORED_CHAPTER, reopened.uiState.value.currentChapter)
        assertEquals(NEW_SCROLL_RATIO, reopened.uiState.value.pendingScrollRatio, FLOAT_TOLERANCE)
        assertTrue(reopened.uiState.value.isCurrentChapterBookmarked)
    }

    private fun createViewModel(): EPUBReaderViewModel {
        return EPUBReaderViewModel(
            epubReaderService = epubReaderService,
            annotationService = annotationService,
            readerSettingsRepository = readerSettingsRepository,
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            mediaItemDao = mediaItemDao,
            epubPositionCoordinator = coordinator
        )
    }
}
