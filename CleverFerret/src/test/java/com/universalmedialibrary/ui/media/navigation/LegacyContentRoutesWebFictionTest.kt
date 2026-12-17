package com.universalmedialibrary.ui.media.navigation

import android.app.Application
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.local.entity.FanfictionStoryEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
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
import com.universalmedialibrary.services.webfiction.WebFictionChapter
import com.universalmedialibrary.services.webfiction.WebFictionService
import com.universalmedialibrary.ui.media.navigation.graphs.legacyContentRoutes
import com.universalmedialibrary.ui.media.viewmodels.ReaderViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LegacyContentRoutesWebFictionTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var lifecycleOwner: TestLifecycleOwner
    private lateinit var navController: NavHostController

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        lifecycleOwner = TestLifecycleOwner()
        navController = NavHostController(context).apply {
            setLifecycleOwner(lifecycleOwner)
            setViewModelStore(ViewModelStore())
            navigatorProvider.addNavigator(ComposeNavigator())
            graph = createGraph(startDestination = START_ROUTE) {
                composable(START_ROUTE) {}
                legacyContentRoutes(
                    navController = this@apply,
                    onShowSnackbar = {}
                )
            }
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun webfictionStoryRoute_populatesMediaIdAndDefaultMediaTypeInArgsAndSavedStateHandle() {
        navController.navigate("webfiction_story/123")

        val entry = requireNotNull(navController.currentBackStackEntry)
        assertEquals("webfiction_story/{mediaId}", navController.currentDestination?.route)
        assertEquals("123", entry.arguments?.getString("mediaId"))
        assertEquals("webfiction", entry.arguments?.getString("mediaType"))
        assertEquals("123", entry.savedStateHandle.get<String>("mediaId"))
        assertEquals("webfiction", entry.savedStateHandle.get<String>("mediaType"))
    }

    @Test
    fun webfictionStoryRoute_preservesStringBasedIdentifiers() {
        navController.navigate("webfiction_story/ao3-story-alpha_42")

        val entry = requireNotNull(navController.currentBackStackEntry)
        assertEquals("ao3-story-alpha_42", entry.arguments?.getString("mediaId"))
        assertEquals("webfiction", entry.arguments?.getString("mediaType"))
        assertEquals("ao3-story-alpha_42", entry.savedStateHandle.get<String>("mediaId"))
        assertEquals("webfiction", entry.savedStateHandle.get<String>("mediaType"))
    }

    @Test
    fun webfictionStoryRoute_popBackStackRestoresPreviousDestinationCleanly() {
        navController.navigate("webfiction_story/123")
        assertEquals("webfiction_story/{mediaId}", navController.currentDestination?.route)

        val popped = navController.popBackStack()

        assertTrue(popped)
        assertEquals(START_ROUTE, navController.currentDestination?.route)
        assertNull(navController.previousBackStackEntry)
    }

    @Test
    fun readerViewModel_withLegacyWebFictionRouteSavedState_executesWebFictionBranch() = runTest(testDispatcher) {
        val storyId = "123"
        val story = createSampleStory(id = storyId, title = "Starlight Chronicles")
        val bookRepository = mockk<BookRepository>(relaxed = true)
        val webFictionRepository = mockk<WebFictionRepository>()
        val webFictionService = mockk<WebFictionService>()
        coEvery { webFictionRepository.getWebFictionById(storyId) } returns story
        coEvery { webFictionService.downloadAllChapters(any()) } returns listOf(
            WebFictionChapter(
                id = "ch1",
                storyId = storyId,
                number = 1,
                title = "Chapter 1",
                content = "Opening chapter text from web fiction.",
                publishDate = null,
                wordCount = SAMPLE_WORD_COUNT,
                notes = null
            )
        )

        navController.navigate("webfiction_story/$storyId")
        val savedStateHandle = requireNotNull(navController.currentBackStackEntry).savedStateHandle

        val viewModel = createReaderViewModel(
            savedStateHandle = savedStateHandle,
            bookRepository = bookRepository,
            webFictionRepository = webFictionRepository,
            webFictionService = webFictionService
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { webFictionRepository.getWebFictionById(storyId) }
        coVerify(exactly = 0) { bookRepository.getBookById(any()) }
        assertEquals("Starlight Chronicles", viewModel.uiState.value.title)
        assertNotEquals("Invalid book ID", viewModel.uiState.value.title)
        assertEquals("Opening chapter text from web fiction.", viewModel.uiState.value.currentContent.text)
    }

    @Test
    fun readerViewModel_withStringWebFictionIdAndRestoredSavedState_loadsStoryWithoutError() = runTest(testDispatcher) {
        val storyId = "ao3-work-99"
        val story = createSampleStory(id = storyId, title = "String Identifier Tale")
        val bookRepository = mockk<BookRepository>(relaxed = true)
        val webFictionRepository = mockk<WebFictionRepository>()
        val webFictionService = mockk<WebFictionService>()
        coEvery { webFictionRepository.getWebFictionById(storyId) } returns story
        coEvery { webFictionService.downloadAllChapters(any()) } returns listOf(
            WebFictionChapter(
                id = "ch1",
                storyId = storyId,
                number = 1,
                title = "Chapter 1",
                content = "Restored story content.",
                publishDate = null,
                wordCount = SAMPLE_WORD_COUNT,
                notes = null
            )
        )

        navController.navigate("webfiction_story/$storyId")
        val originalHandle = requireNotNull(navController.currentBackStackEntry).savedStateHandle
        val restoredHandle = SavedStateHandle(
            mapOf(
                "mediaId" to originalHandle.get<String>("mediaId"),
                "mediaType" to originalHandle.get<String>("mediaType")
            )
        )

        val viewModel = createReaderViewModel(
            savedStateHandle = restoredHandle,
            bookRepository = bookRepository,
            webFictionRepository = webFictionRepository,
            webFictionService = webFictionService
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { webFictionRepository.getWebFictionById(storyId) }
        coVerify(exactly = 0) { bookRepository.getBookById(any()) }
        assertEquals("String Identifier Tale", viewModel.uiState.value.title)
        assertNotEquals("Invalid book ID", viewModel.uiState.value.title)
        assertEquals("Restored story content.", viewModel.uiState.value.currentContent.text)
    }

    private fun createReaderViewModel(
        savedStateHandle: SavedStateHandle,
        bookRepository: BookRepository,
        webFictionRepository: WebFictionRepository,
        webFictionService: WebFictionService
    ): ReaderViewModel {
        val readerSettingsRepository = mockk<ReaderSettingsRepository>(relaxed = true).apply {
            every { getGlobalSettingsFlow() } returns flowOf(ReaderSettings.default())
            every { getReaderSettingsFlow(any()) } returns flowOf(ReaderSettings.fromEntity(ReaderSettings.default()))
            every { getCustomFontsFlow() } returns flowOf(emptyList())
        }
        return ReaderViewModel(
            savedStateHandle = savedStateHandle,
            context = context,
            bookRepository = bookRepository,
            comicRepository = mockk<ComicRepository>(relaxed = true),
            readingProgressRepository = mockk<ReadingProgressRepository>(relaxed = true),
            bookmarkRepository = mockk<BookmarkRepository>(relaxed = true),
            webFictionRepository = webFictionRepository,
            unifiedReaderService = mockk<UnifiedReaderService>(relaxed = true),
            epubReaderService = mockk<EpubReaderService>(relaxed = true),
            comicReaderEngine = mockk<ComicReaderEngine>(relaxed = true),
            webFictionService = webFictionService,
            readerSettingsRepository = readerSettingsRepository,
            epubPositionCoordinator = mockk<EpubPositionCoordinator>(relaxed = true)
        )
    }

    private fun createSampleStory(id: String, title: String): FanfictionStoryEntity {
        return FanfictionStoryEntity(
            id = id,
            sourceUrl = "https://example.com/works/$id",
            sourceSite = "Archive of Our Own",
            title = title,
            author = "Test Author",
            summary = "Sample web fiction summary.",
            status = "COMPLETE",
            wordCount = SAMPLE_WORD_COUNT,
            chapterCount = 1,
            lastChapterDownloaded = 1,
            lastCheckedDate = 0L,
            epubPath = null
        )
    }

    private class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private companion object {
        const val START_ROUTE = "start"
        const val SAMPLE_WORD_COUNT = 1200
    }
}
