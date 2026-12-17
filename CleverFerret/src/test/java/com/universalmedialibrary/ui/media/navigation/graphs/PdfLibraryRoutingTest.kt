package com.universalmedialibrary.ui.media.navigation.graphs

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.core.FormatRegistry
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.local.entity.ReaderSettingsEntity
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import com.universalmedialibrary.services.comic.GeminiComicService
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.epub.ReadiumAudiobookService
import com.universalmedialibrary.services.epub.ReadiumEpubService
import com.universalmedialibrary.services.epub.ReadiumPdfService
import com.universalmedialibrary.services.reader.ComicReaderEngine
import com.universalmedialibrary.services.reader.ReaderType
import com.universalmedialibrary.services.reader.UnifiedReaderService
import com.universalmedialibrary.services.webfiction.WebFictionService
import com.universalmedialibrary.testing.MainDispatcherRule
import com.universalmedialibrary.ui.media.player.ReaderContent
import com.universalmedialibrary.ui.media.player.ReaderState
import com.universalmedialibrary.ui.media.viewmodels.ReaderViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PdfLibraryRoutingTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun unifiedReaderService_opensPdfWithoutReadiumPdfService() = runTest {
        val pdfFile = tempFolder.newFile("library_book.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = "Library Study Guide"
            document.addPage(PDPage())
            document.addPage(PDPage())
            document.addPage(PDPage())
            document.save(pdfFile)
        }

        val disabledReadiumPdfService = mockk<ReadiumPdfService>(relaxed = true)
        coEvery { disabledReadiumPdfService.openPublication(any()) } returns null
        coEvery { disabledReadiumPdfService.extractMetadata(any()) } returns null

        val service = UnifiedReaderService(
            context = ApplicationProvider.getApplicationContext<Context>(),
            readiumEpubService = mockk<ReadiumEpubService>(relaxed = true),
            readiumPdfService = disabledReadiumPdfService,
            readiumAudiobookService = mockk<ReadiumAudiobookService>(relaxed = true),
            geminiComicService = mockk<GeminiComicService>(relaxed = true),
            audioPlaybackManager = mockk<AudioPlaybackManager>(relaxed = true),
            formatRegistry = mockk<FormatRegistry>(relaxed = true),
            plexVirtualUriResolver = null
        )

        val result = service.openPublication(pdfFile.absolutePath)

        assertTrue("Expected ReaderType.Pdf, got $result", result is ReaderType.Pdf)
        val pdfResult = result as ReaderType.Pdf
        assertEquals(pdfFile.absolutePath, pdfResult.filePath)
        assertEquals("Library Study Guide", pdfResult.metadata.title)
        assertEquals(3, pdfResult.metadata.numberOfPages)
    }

    @Test
    fun readerViewModel_routesLibraryPdfToEnhancedPdfPath() = runTest {
        val pdfFile = tempFolder.newFile("routed_book.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = "Routed PDF"
            document.addPage(PDPage())
            document.save(pdfFile)
        }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val bookRepository = mockk<BookRepository>(relaxed = true)
        val book = mockk<MediaItem>(relaxed = true)
        every { book.itemId } returns 88L
        every { book.title } returns "Routed PDF"
        every { book.creator } returns "Author"
        every { book.filePath } returns pdfFile.absolutePath
        coEvery { bookRepository.getBookById(88L) } returns book

        val readerSettingsRepository = mockk<ReaderSettingsRepository>(relaxed = true)
        every { readerSettingsRepository.getReaderSettingsFlow(88L) } returns flowOf(
            ReaderSettings.fromEntity(ReaderSettingsEntity())
        )
        every { readerSettingsRepository.getCustomFontsFlow() } returns flowOf(emptyList())

        val readingProgressRepository = mockk<ReadingProgressRepository>(relaxed = true)
        every { readingProgressRepository.getProgress(88L) } returns flowOf(null)

        val bookmarkRepository = mockk<BookmarkRepository>(relaxed = true)
        coEvery { bookmarkRepository.getBookmarksForItem(88L) } returns emptyList()

        val disabledReadiumPdfService = mockk<ReadiumPdfService>(relaxed = true)
        val unifiedReaderService = mockk<UnifiedReaderService>(relaxed = true)
        coEvery { unifiedReaderService.openPublication(pdfFile.absolutePath) } returns ReaderType.Pdf(
            filePath = pdfFile.absolutePath,
            metadata = com.universalmedialibrary.services.epub.PdfMetadata(
                title = "Routed PDF",
                numberOfPages = 1
            ),
            service = disabledReadiumPdfService
        )

        val viewModel = ReaderViewModel(
            savedStateHandle = SavedStateHandle(mapOf("mediaType" to "book", "mediaId" to "88")),
            context = context,
            bookRepository = bookRepository,
            comicRepository = mockk<ComicRepository>(relaxed = true),
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            webFictionRepository = mockk<WebFictionRepository>(relaxed = true),
            unifiedReaderService = unifiedReaderService,
            epubReaderService = mockk<EpubReaderService>(relaxed = true),
            comicReaderEngine = mockk<ComicReaderEngine>(relaxed = true),
            webFictionService = mockk<WebFictionService>(relaxed = true),
            readerSettingsRepository = readerSettingsRepository,
            epubPositionCoordinator = mockk<EpubPositionCoordinator>(relaxed = true)
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(pdfFile.absolutePath, resolvePdfRoutePath(state))
        assertEquals(1, state.totalPages)
    }

    @Test
    fun resolvePdfRoutePath_returnsNullForNonPdfReaderState() {
        val epubState = ReaderState(
            title = "Normal Book",
            author = "Writer",
            currentContent = ReaderContent(text = "Chapter 1"),
            currentPage = 1,
            totalPages = 10,
            chapters = emptyList(),
            currentChapterIndex = 0,
            pdfFilePath = null
        )
        assertNull(resolvePdfRoutePath(epubState))

        val blankPdfState = epubState.copy(pdfFilePath = "   ")
        assertNull(resolvePdfRoutePath(blankPdfState))
    }
}
