package com.universalmedialibrary.ui.reader

import android.app.Application
import android.net.Uri
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.local.entity.ReaderSettingsEntity
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.epub.EpubReaderState
import com.universalmedialibrary.services.reader.AnnotationService
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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

private const val BOOK_ID = 42L
private const val UPDATED_FONT_SIZE = 22
private const val UPDATED_LINE_HEIGHT = 1.9f

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EPUBReaderViewModelSettingsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val epubReaderService: EpubReaderService = mockk(relaxed = true)
    private val annotationService: AnnotationService = mockk(relaxed = true)
    private val readerSettingsRepository: ReaderSettingsRepository = mockk(relaxed = true)
    private val readingProgressRepository: ReadingProgressRepository = mockk(relaxed = true)
    private val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    private val mediaItemDao: MediaItemDao = mockk(relaxed = true)
    private val epubPositionCoordinator: EpubPositionCoordinator = mockk(relaxed = true)

    private val globalFlow = MutableStateFlow(ReaderSettingsEntity(fontSize = 18, fontFamily = "SERIF", theme = "Light"))
    private val bookFlow = MutableStateFlow(
        ReaderSettings.fromEntity(ReaderSettingsEntity(fontSize = 24, fontFamily = "font-1", theme = "Sepia"))
    )
    private val customFontsFlow = MutableStateFlow(
        listOf(CustomFontEntity(id = "font-1", displayName = "Literata", filePath = "/tmp/literata.ttf"))
    )

    private lateinit var viewModel: EPUBReaderViewModel

    @Before
    fun setup() {
        every { epubReaderService.readerState } returns MutableStateFlow(EpubReaderState())
        coEvery { epubReaderService.loadEPUB(any<Uri>(), any()) } returns true
        every { readerSettingsRepository.getGlobalSettingsFlow() } returns globalFlow
        every { readerSettingsRepository.getReaderSettingsFlow(BOOK_ID) } returns bookFlow
        every { readerSettingsRepository.getCustomFontsFlow() } returns customFontsFlow
        every { readingProgressRepository.getProgress(any()) } returns MutableStateFlow(null)
        coEvery { bookmarkRepository.getBookmarksForItem(any()) } returns emptyList()
        coEvery { mediaItemDao.getMediaItemByFilePath(any()) } returns null
        coEvery { mediaItemDao.getMediaItemByPath(any()) } returns null
        coEvery { epubPositionCoordinator.loadPosition(any(), any()) } returns null
        coEvery { epubPositionCoordinator.getBookmarkedChapters(any(), any()) } returns emptySet()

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
    fun nonNumericBookUri_observesGlobalSettingsAndCustomFonts() = runTest {
        val settingsJob = launch { viewModel.readerSettings.collect {} }
        val fontsJob = launch { viewModel.customFonts.collect {} }

        viewModel.loadBook("file:///storage/book.epub", itemId = 0L)
        advanceUntilIdle()

        assertEquals(18, viewModel.readerSettings.value.fontSize)
        assertEquals("SERIF", viewModel.readerSettings.value.fontFamily)
        assertEquals(1, viewModel.customFonts.value.size)
        assertFalse(viewModel.canUseBookSpecificSettings.value)
        verify(atLeast = 1) { readerSettingsRepository.getGlobalSettingsFlow() }

        settingsJob.cancel()
        fontsJob.cancel()
    }

    @Test
    fun numericBookId_observesPerBookSettingsAndPersistsBySelectedScope() = runTest {
        val settingsJob = launch { viewModel.readerSettings.collect {} }
        val canScopeJob = launch { viewModel.canUseBookSpecificSettings.collect {} }

        viewModel.loadBook("file:///storage/book.epub", itemId = BOOK_ID)
        advanceUntilIdle()

        assertTrue(viewModel.canUseBookSpecificSettings.value)
        assertEquals(24, viewModel.readerSettings.value.fontSize)
        assertEquals("Sepia", viewModel.readerSettings.value.theme)

        // Default scope is global (mediaId = null)
        viewModel.updateFontSize(UPDATED_FONT_SIZE)
        advanceUntilIdle()
        coVerify(exactly = 1) { readerSettingsRepository.updateFontSize(null, UPDATED_FONT_SIZE) }

        // Switch to per-book scope
        viewModel.setBookSpecificScope(true)
        viewModel.updateLineHeight(UPDATED_LINE_HEIGHT)
        viewModel.updateTheme("Dark")
        viewModel.updateFontFamily("font-1")
        advanceUntilIdle()

        coVerify(exactly = 1) { readerSettingsRepository.updateLineHeight(BOOK_ID, UPDATED_LINE_HEIGHT) }
        coVerify(exactly = 1) { readerSettingsRepository.updateTheme(BOOK_ID, "Dark") }
        coVerify(exactly = 1) { readerSettingsRepository.updateFontFamily(BOOK_ID, "font-1") }

        settingsJob.cancel()
        canScopeJob.cancel()
    }

    @Test
    fun importCustomFont_savesViaRepositoryAndSelectsImmediately() = runTest {
        val uri = Uri.parse("content://fonts/new.ttf")
        val imported = CustomFontEntity(id = "imported-id", displayName = "NewFont", filePath = "/tmp/new.ttf")
        coEvery { readerSettingsRepository.importCustomFont(uri) } returns imported

        viewModel.loadBook("file:///storage/book.epub", itemId = BOOK_ID)
        viewModel.setBookSpecificScope(true)
        viewModel.importCustomFont(uri)
        advanceUntilIdle()

        coVerify(exactly = 1) { readerSettingsRepository.importCustomFont(uri) }
        coVerify(exactly = 1) { readerSettingsRepository.updateFontFamily(BOOK_ID, "imported-id") }
    }
}
