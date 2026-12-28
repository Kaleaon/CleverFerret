package com.universalmedialibrary.ui.search

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.core.FormatRegistry
import com.universalmedialibrary.core.TagRegistry
import com.universalmedialibrary.core.UniversalSearchService
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalSearchViewModelTest {

    @get:Rule
    val mainDispatcherRule = CoreSearchMainDispatcherRule()

    @Test
    fun updateQuery_exposesMediaResultsAcrossBookAudioAndVideoAlongsideFormatsAndTags() = runTest {
        val searchService = mockk<UniversalSearchService>()
        val bookResult = mediaResult(1L, "/books/dune.epub", "dune.epub", "epub", "BOOK", "Dune")
        val audioResult = mediaResult(2L, "/audio/dune.m4b", "dune.m4b", "m4b", "AUDIOBOOK", "Dune Audiobook")
        val videoResult = mediaResult(3L, "/video/dune.mp4", "dune.mp4", "mp4", "MOVIE", "Dune Movie")
        val formatInfo = FormatRegistry.FormatInfo(
            extension = "epub",
            extensions = listOf("epub"),
            mimeTypes = listOf("application/epub+zip"),
            displayName = "EPUB",
            description = "Electronic Publication",
            category = FormatRegistry.FormatCategory.EBOOK
        )
        val tagInfo = TagRegistry.UnifiedTagInfo(
            id = "1",
            name = "dune",
            displayName = "Dune",
            type = TagRegistry.TagSource.USER_DEFINED
        )

        every {
            searchService.searchAll(
                query = "Dune",
                includeFormats = true,
                includeTags = true,
                includeMedia = true,
                formatCategory = null,
                tagSource = null
            )
        } returns flowOf(
            listOf(
                UniversalSearchService.SearchResult.FormatResult(formatInfo),
                UniversalSearchService.SearchResult.TagResult(tagInfo),
                bookResult,
                audioResult,
                videoResult
            )
        )

        val viewModel = UniversalSearchViewModel(searchService)
        val collectJob = backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.updateQuery("Dune")
        advanceTimeBy(UniversalSearchViewModel.SEARCH_DEBOUNCE_MS + 1L)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.query).isEqualTo("Dune")
        assertThat(state.formatResults).containsExactly(formatInfo)
        assertThat(state.tagResults).containsExactly(tagInfo)
        assertThat(state.mediaResults).containsExactly(bookResult, audioResult, videoResult)

        collectJob.cancel()
    }

    @Suppress("LongParameterList")
    private fun mediaResult(
        itemId: Long,
        filePath: String,
        fileName: String,
        fileExtension: String,
        mediaType: String,
        title: String
    ): UniversalSearchService.SearchResult.MediaResult =
        UniversalSearchService.SearchResult.MediaResult(
            item = MediaItem(
                itemId = itemId,
                filePath = filePath,
                fileName = fileName,
                fileExtension = fileExtension,
                mediaType = mediaType
            ),
            metadata = MetadataCommon(itemId = itemId, title = title)
        )

    @Test
    fun selectCategory_passesCategoryFilterToUniversalSearchService() = runTest {
        val searchService = mockk<UniversalSearchService>()
        val videoResult = UniversalSearchService.SearchResult.MediaResult(
            item = MediaItem(
                itemId = 42L,
                filePath = "/videos/foundation.mp4",
                fileName = "foundation.mp4",
                fileExtension = "mp4",
                mediaType = "VIDEO"
            )
        )

        every {
            searchService.searchAll(
                query = "Foundation",
                includeFormats = true,
                includeTags = true,
                includeMedia = true,
                formatCategory = FormatRegistry.FormatCategory.VIDEO,
                tagSource = null
            )
        } returns flowOf(listOf(videoResult))

        val viewModel = UniversalSearchViewModel(searchService)
        val collectJob = backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.updateQuery("Foundation")
        viewModel.selectCategory(FormatRegistry.FormatCategory.VIDEO)
        advanceTimeBy(UniversalSearchViewModel.SEARCH_DEBOUNCE_MS + 1L)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.selectedCategory).isEqualTo(FormatRegistry.FormatCategory.VIDEO)
        assertThat(state.mediaResults).containsExactly(videoResult)
        verify(exactly = 1) {
            searchService.searchAll(
                query = "Foundation",
                includeFormats = true,
                includeTags = true,
                includeMedia = true,
                formatCategory = FormatRegistry.FormatCategory.VIDEO,
                tagSource = null
            )
        }

        collectJob.cancel()
    }

    @Test
    fun clearQuery_resetsQueryCategoryAndAllResults() = runTest {
        val searchService = mockk<UniversalSearchService>()
        val bookResult = UniversalSearchService.SearchResult.MediaResult(
            item = MediaItem(
                itemId = 7L,
                filePath = "/books/dune.epub",
                fileName = "dune.epub",
                fileExtension = "epub",
                mediaType = "BOOK"
            )
        )

        every {
            searchService.searchAll(
                query = "Dune",
                includeFormats = true,
                includeTags = true,
                includeMedia = true,
                formatCategory = FormatRegistry.FormatCategory.EBOOK,
                tagSource = null
            )
        } returns flowOf(listOf(bookResult))

        val viewModel = UniversalSearchViewModel(searchService)
        val collectJob = backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.updateQuery("Dune")
        viewModel.selectCategory(FormatRegistry.FormatCategory.EBOOK)
        advanceTimeBy(UniversalSearchViewModel.SEARCH_DEBOUNCE_MS + 1L)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.mediaResults).hasSize(1)

        viewModel.clearQuery()
        advanceUntilIdle()

        val clearedState = viewModel.uiState.value
        assertThat(clearedState.query).isEmpty()
        assertThat(clearedState.selectedCategory).isNull()
        assertThat(clearedState.formatResults).isEmpty()
        assertThat(clearedState.tagResults).isEmpty()
        assertThat(clearedState.mediaResults).isEmpty()

        collectJob.cancel()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CoreSearchMainDispatcherRule(
    private val testDispatcher: TestDispatcher = StandardTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
