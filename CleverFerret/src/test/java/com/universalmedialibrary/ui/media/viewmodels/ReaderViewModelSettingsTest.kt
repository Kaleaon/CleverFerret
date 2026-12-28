package com.universalmedialibrary.ui.media.viewmodels

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.data.local.entity.ReaderSettingsEntity
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.ReaderSettingsRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.services.epub.EpubPositionCoordinator
import com.universalmedialibrary.services.epub.EpubReaderService
import com.universalmedialibrary.services.reader.ComicReaderEngine
import com.universalmedialibrary.services.reader.UnifiedReaderService
import com.universalmedialibrary.services.webfiction.WebFictionService
import com.universalmedialibrary.testing.MainDispatcherRule
import com.universalmedialibrary.ui.media.player.ReaderTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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

private const val NUMERIC_BOOK_ID = 77L
private const val UPDATED_SIZE = 21
private const val UPDATED_LINE_SPACING = 2.0f

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReaderViewModelSettingsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var readerSettingsRepository: ReaderSettingsRepository

    private val globalFlow = MutableStateFlow(
        ReaderSettingsEntity(fontSize = 19, fontFamily = "MONOSPACE", theme = "Sepia", lineHeight = 1.7f)
    )
    private val bookFlow = MutableStateFlow(
        ReaderSettings.fromEntity(
            ReaderSettingsEntity(fontSize = 23, fontFamily = "SERIF", theme = "Light", lineHeight = 1.8f)
        )
    )
    private val customFontsFlow = MutableStateFlow<List<CustomFontEntity>>(emptyList())

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        readerSettingsRepository = mockk(relaxed = true)
        every { readerSettingsRepository.getGlobalSettingsFlow() } returns globalFlow
        every { readerSettingsRepository.getReaderSettingsFlow(NUMERIC_BOOK_ID) } returns bookFlow
        every { readerSettingsRepository.getCustomFontsFlow() } returns customFontsFlow
    }

    @Test
    fun numericMediaId_observesBookSettingsFlowAndPersistsByScope() = runTest {
        val viewModel = createViewModel(mediaId = NUMERIC_BOOK_ID.toString(), mediaType = "book")
        advanceUntilIdle()

        verify(exactly = 1) { readerSettingsRepository.getReaderSettingsFlow(NUMERIC_BOOK_ID) }
        assertTrue(viewModel.uiState.value.canUseBookSpecificSettings)
        assertEquals(23, viewModel.uiState.value.typography.fontSize)
        assertEquals(ReaderTheme.Light, viewModel.uiState.value.theme)

        // Persist globally by default
        viewModel.updateTheme(ReaderTheme.Dark)
        advanceUntilIdle()
        coVerify(exactly = 1) { readerSettingsRepository.updateTheme(null, "Dark") }

        // Switch to per-book scope
        viewModel.setBookSpecificScope(true)
        viewModel.updateTypography(
            viewModel.uiState.value.typography.copy(
                fontSize = UPDATED_SIZE,
                lineHeight = UPDATED_LINE_SPACING
            )
        )
        viewModel.updateFontFamily("SANS_SERIF")
        advanceUntilIdle()

        coVerify(exactly = 1) { readerSettingsRepository.updateFontSize(NUMERIC_BOOK_ID, UPDATED_SIZE) }
        coVerify(exactly = 1) { readerSettingsRepository.updateLineHeight(NUMERIC_BOOK_ID, UPDATED_LINE_SPACING) }
        coVerify(exactly = 1) { readerSettingsRepository.updateFontFamily(NUMERIC_BOOK_ID, "SANS_SERIF") }
    }

    @Test
    fun nonNumericMediaId_fallsBackToGlobalSettingsFlow() = runTest {
        val viewModel = createViewModel(mediaId = "ao3-work-55", mediaType = "webfiction")
        advanceUntilIdle()

        verify(exactly = 1) { readerSettingsRepository.getGlobalSettingsFlow() }
        verify(exactly = 0) { readerSettingsRepository.getReaderSettingsFlow(any()) }
        assertFalse(viewModel.uiState.value.canUseBookSpecificSettings)
        assertEquals(19, viewModel.uiState.value.typography.fontSize)
        assertEquals(ReaderTheme.Sepia, viewModel.uiState.value.theme)
        assertEquals(FontFamily.Monospace, viewModel.uiState.value.typography.fontFamily)
    }

    @Test
    fun deletedCustomFont_fallsBackToSerifWithoutCrashing() = runTest {
        bookFlow.value = ReaderSettings.fromEntity(
            ReaderSettingsEntity(fontSize = 18, fontFamily = "deleted-font-id", theme = "Dark")
        )
        customFontsFlow.value = emptyList()

        val viewModel = createViewModel(mediaId = NUMERIC_BOOK_ID.toString(), mediaType = "book")
        advanceUntilIdle()

        assertEquals(FontFamily.Serif, viewModel.uiState.value.typography.fontFamily)
    }

    @Test
    fun importCustomFont_persistsAndAppliesFontImmediately() = runTest {
        val uri = Uri.parse("content://fonts/literata.otf")
        val imported = CustomFontEntity(id = "lit-id", displayName = "Literata", filePath = "/tmp/literata.otf")
        coEvery { readerSettingsRepository.importCustomFont(uri) } returns imported

        val viewModel = createViewModel(mediaId = NUMERIC_BOOK_ID.toString(), mediaType = "book")
        viewModel.setBookSpecificScope(true)
        viewModel.importCustomFont(uri)
        advanceUntilIdle()

        coVerify(exactly = 1) { readerSettingsRepository.importCustomFont(uri) }
        coVerify(exactly = 1) { readerSettingsRepository.updateFontFamily(NUMERIC_BOOK_ID, "lit-id") }
    }

    private fun createViewModel(mediaId: String, mediaType: String): ReaderViewModel {
        val handle = SavedStateHandle(mapOf("mediaId" to mediaId, "mediaType" to mediaType))
        return ReaderViewModel(
            savedStateHandle = handle,
            context = context,
            bookRepository = mockk<BookRepository>(relaxed = true),
            comicRepository = mockk<ComicRepository>(relaxed = true),
            readingProgressRepository = mockk<ReadingProgressRepository>(relaxed = true),
            bookmarkRepository = mockk<BookmarkRepository>(relaxed = true),
            webFictionRepository = mockk<WebFictionRepository>(relaxed = true),
            unifiedReaderService = mockk<UnifiedReaderService>(relaxed = true),
            epubReaderService = mockk<EpubReaderService>(relaxed = true),
            comicReaderEngine = mockk<ComicReaderEngine>(relaxed = true),
            webFictionService = mockk<WebFictionService>(relaxed = true),
            readerSettingsRepository = readerSettingsRepository,
            epubPositionCoordinator = mockk<EpubPositionCoordinator>(relaxed = true)
        )
    }
}
