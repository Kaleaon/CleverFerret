package com.universalmedialibrary.services.epub

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val BOOK_ITEM_ID = 42L
private const val CHAPTER_FOUR_INDEX = 3
private const val TOTAL_CHAPTERS = 10
private const val HALFWAY_RATIO = 0.52f
private const val HALFWAY_BASIS_POINTS = 5200L
private const val LEGACY_BASIS_POINTS = 3750L
private const val LEGACY_RATIO = 0.375f
private const val FLOAT_TOLERANCE = 0.001f

@OptIn(ExperimentalCoroutinesApi::class)
class EpubPositionCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mediaProgressDao: MediaProgressDao
    private lateinit var progressSyncJournalDao: ProgressSyncJournalDao
    private lateinit var bookmarkDao: BookmarkDao
    private lateinit var progressFlow: MutableStateFlow<MediaProgress?>
    private lateinit var coordinator: EpubPositionCoordinator

    @Before
    fun setup() {
        mediaProgressDao = mockk(relaxed = true)
        progressSyncJournalDao = mockk(relaxed = true)
        bookmarkDao = mockk(relaxed = true)
        progressFlow = MutableStateFlow(null)

        every { mediaProgressDao.getProgressByItemId(BOOK_ITEM_ID.toString()) } returns progressFlow
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(BOOK_ITEM_ID.toString()) } answers {
            progressFlow.value
        }
        coEvery { mediaProgressDao.getProgressSnapshot(BOOK_ITEM_ID.toString(), any()) } answers {
            progressFlow.value
        }
        coEvery { mediaProgressDao.upsertProgress(any()) } answers {
            progressFlow.value = firstArg()
        }
        coEvery { progressSyncJournalDao.getLatestSequenceNumber(any()) } returns 0L

        val dataStoreFile = File(tempFolder.newFolder("ds"), "epub_positions.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = TestScope(UnconfinedTestDispatcher()),
            produceFile = { dataStoreFile }
        )

        val unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = mediaProgressDao,
            progressSyncJournalDao = progressSyncJournalDao
        )
        coordinator = EpubPositionCoordinator(
            readingProgressRepository = ReadingProgressRepository(unifiedProgressRepository),
            bookmarkRepository = BookmarkRepository(bookmarkDao),
            fallbackDataStore = dataStore
        )
    }

    @Test
    fun saveAndLoadPosition_libraryItem_persistsLocatorJsonAndBasisPoints() = runTest {
        coordinator.savePosition(
            itemId = BOOK_ITEM_ID,
            chapterIndex = CHAPTER_FOUR_INDEX,
            totalChapters = TOTAL_CHAPTERS,
            scrollRatio = HALFWAY_RATIO
        )

        val stored = progressFlow.value
        assertNotNull(stored)
        assertEquals(CHAPTER_FOUR_INDEX + 1, stored!!.currentChapter)
        assertEquals(CHAPTER_FOUR_INDEX + 1, stored.currentPage)
        assertEquals(HALFWAY_BASIS_POINTS, stored.positionMs)
        assertNotNull(stored.locator)

        val restored = coordinator.loadPosition(itemId = BOOK_ITEM_ID)
        assertNotNull(restored)
        assertEquals(CHAPTER_FOUR_INDEX, restored!!.chapterIndex)
        assertEquals(HALFWAY_RATIO, restored.scrollRatio, FLOAT_TOLERANCE)
    }

    @Test
    fun loadPosition_legacyRoomRowWithoutLocator_fallsBackToChapterAndBasisPoints() = runTest {
        progressFlow.value = MediaProgress(
            mediaItemId = BOOK_ITEM_ID.toString(),
            mediaType = "BOOK",
            currentPage = CHAPTER_FOUR_INDEX + 1,
            currentChapter = CHAPTER_FOUR_INDEX + 1,
            positionMs = LEGACY_BASIS_POINTS,
            percentage = 0.35f,
            locator = null
        )

        val restored = coordinator.loadPosition(itemId = BOOK_ITEM_ID)

        assertNotNull(restored)
        assertEquals(CHAPTER_FOUR_INDEX, restored!!.chapterIndex)
        assertEquals(LEGACY_RATIO, restored.scrollRatio, FLOAT_TOLERANCE)
    }

    @Test
    fun saveAndLoadPosition_nonLibraryUri_usesDataStoreFallbackWithoutRoomWrite() = runTest {
        val standaloneUri = "content://downloads/public_downloads/standalone-book.epub"

        coordinator.savePosition(
            itemId = null,
            fallbackUri = standaloneUri,
            chapterIndex = CHAPTER_FOUR_INDEX,
            totalChapters = TOTAL_CHAPTERS,
            scrollRatio = HALFWAY_RATIO
        )

        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }

        val restored = coordinator.loadPosition(itemId = null, fallbackUri = standaloneUri)
        assertNotNull(restored)
        assertEquals(CHAPTER_FOUR_INDEX, restored!!.chapterIndex)
        assertEquals(HALFWAY_RATIO, restored.scrollRatio, FLOAT_TOLERANCE)
    }

    @Test
    fun toggleChapterBookmark_nonLibraryUri_persistsAndRemovesInDataStore() = runTest {
        val standaloneUri = "file:///storage/emulated/0/Download/external.epub"

        val added = coordinator.toggleChapterBookmark(
            itemId = null,
            fallbackUri = standaloneUri,
            chapterIndex = CHAPTER_FOUR_INDEX,
            chapterTitle = "Chapter 4",
            scrollRatio = HALFWAY_RATIO
        )
        assertTrue(added)
        assertTrue(coordinator.isChapterBookmarked(null, standaloneUri, CHAPTER_FOUR_INDEX))

        val removed = coordinator.toggleChapterBookmark(
            itemId = null,
            fallbackUri = standaloneUri,
            chapterIndex = CHAPTER_FOUR_INDEX,
            chapterTitle = "Chapter 4",
            scrollRatio = HALFWAY_RATIO
        )
        assertFalse(removed)
        assertFalse(coordinator.isChapterBookmarked(null, standaloneUri, CHAPTER_FOUR_INDEX))
        coVerify(exactly = 0) { bookmarkDao.insertBookmark(any()) }
    }

    @Test
    fun toggleChapterBookmark_libraryItem_insertsAndDeletesInRoom() = runTest {
        val insertedSlot = slot<Bookmark>()
        coEvery { bookmarkDao.getBookmarksByMediaItem(BOOK_ITEM_ID) } returns emptyList()
        coEvery { bookmarkDao.insertBookmark(capture(insertedSlot)) } returns 99L

        val added = coordinator.toggleChapterBookmark(
            itemId = BOOK_ITEM_ID,
            chapterIndex = CHAPTER_FOUR_INDEX,
            chapterTitle = "Chapter 4",
            scrollRatio = HALFWAY_RATIO
        )

        assertTrue(added)
        assertEquals(BOOK_ITEM_ID, insertedSlot.captured.itemId)
        assertEquals(CHAPTER_FOUR_INDEX + 1, insertedSlot.captured.page)
        assertEquals(HALFWAY_BASIS_POINTS, insertedSlot.captured.position)

        coEvery { bookmarkDao.getBookmarksByMediaItem(BOOK_ITEM_ID) } returns listOf(
            insertedSlot.captured.copy(bookmarkId = 99L)
        )

        val removed = coordinator.toggleChapterBookmark(
            itemId = BOOK_ITEM_ID,
            chapterIndex = CHAPTER_FOUR_INDEX,
            chapterTitle = "Chapter 4",
            scrollRatio = HALFWAY_RATIO
        )

        assertFalse(removed)
        coVerify(exactly = 1) { bookmarkDao.deleteBookmark(99L) }
    }
}
