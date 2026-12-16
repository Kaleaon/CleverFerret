package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.DownloadedStory
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.StoryRepository
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.EngineSearchResult
import com.universalmedialibrary.services.search.EngineSearchResultMetadata
import com.universalmedialibrary.services.search.EngineSearchResults
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.services.search.UniversalSearchFacets
import com.universalmedialibrary.services.search.UniversalSearchQuery
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalSearchViewModelTest {

    @get:Rule
    val mainDispatcherRule = UniversalSearchMainDispatcherRule()

    private fun emptyFacets(): UniversalSearchFacets = UniversalSearchFacets(
        mediaTypes = mapOf(
            "BOOK" to 0,
            "AUDIOBOOK" to 0,
            "MUSIC_TRACK" to 0,
            "MOVIE" to 0,
            "TV_SHOW" to 0,
            "PODCAST_EPISODE" to 0,
            "COMIC" to 0,
            "DOCUMENT" to 0
        ),
        years = emptyMap(),
        creators = emptyMap(),
        genres = emptyMap(),
        tags = emptyMap(),
        ratings = mapOf("5" to 0, "4" to 0, "3" to 0, "2" to 0, "1" to 0)
    )

    private fun sampleEngineResult(
        itemId: Long = 1L,
        title: String = "War and Peace",
        mediaType: String = "BOOK",
        itemSource: String = "LOCAL"
    ): EngineSearchResult = EngineSearchResult(
        itemId = itemId,
        title = title,
        subtitle = "Leo Tolstoy",
        mediaType = mediaType,
        thumbnailUrl = null,
        relevanceScore = 90f,
        matchHighlights = emptyList(),
        metadata = EngineSearchResultMetadata(
            creator = "Leo Tolstoy",
            year = 1869,
            rating = 5f,
            genres = listOf("Historical"),
            duration = null,
            pageCount = 1225,
            fileSize = 2048L,
            lastAccessed = null,
            isFavorite = false,
            playCount = 0,
            summary = "Epic novel",
            series = null,
            tags = listOf("classic")
        ),
        itemSource = itemSource
    )

    @Test
    fun discoveryRoute_serializesQueryParametersCorrectly() {
        val routeWithAllParams = MediaRoutes.discoveryRoute(query = "cyberpunk", tags = "sci-fi,adventure", type = "book")
        assertThat(routeWithAllParams).isEqualTo("discovery?query=cyberpunk&tags=sci-fi%2Cadventure&type=book")

        val routeWithNoParams = MediaRoutes.discoveryRoute()
        assertThat(routeWithNoParams).isEqualTo("discovery")

        val routeWithOnlyQuery = MediaRoutes.discoveryRoute(query = "fantasy")
        assertThat(routeWithOnlyQuery).isEqualTo("discovery?query=fantasy")
    }

    @Test
    fun initialRouteState_parsesCommaAndPipeDelimitedTagArguments() = runTest {
        val savedStateHandle = SavedStateHandle(
            mapOf(
                "query" to "dune",
                "tags" to "sci-fi|classic,space opera",
                "type" to "book"
            )
        )

        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        every { tagRepo.searchTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns emptyList()
        coEvery { searchEngine.search(any()) } returns EngineSearchResults(
            query = "dune",
            results = emptyList(),
            totalCount = 0,
            facets = emptyFacets(),
            suggestedTags = emptyList(),
            searchTimeMs = 1L,
            hasMore = false
        )

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = savedStateHandle,
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        assertThat(viewModel.query.value).isEqualTo("dune")
        assertThat(viewModel.selectedTags.value).containsExactly("sci-fi", "classic", "space opera")
        assertThat(viewModel.selectedType.value).isEqualTo("BOOK")
    }

    @Test
    fun toggleTag_addsAndRemovesTagsInState() = runTest {
        val savedStateHandle = SavedStateHandle()
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns emptyList()
        coEvery { searchEngine.search(any()) } returns EngineSearchResults(
            query = "",
            results = emptyList(),
            totalCount = 0,
            facets = emptyFacets(),
            suggestedTags = emptyList(),
            searchTimeMs = 1L,
            hasMore = false
        )

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = savedStateHandle,
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        viewModel.toggleTag("cyberpunk")
        assertThat(viewModel.selectedTags.value).contains("cyberpunk")

        viewModel.toggleTag("cyberpunk")
        assertThat(viewModel.selectedTags.value).doesNotContain("cyberpunk")
    }

    private fun sampleStory(
        id: String = "story1",
        title: String = "War of the Worlds",
        tags: List<String> = listOf("warfare")
    ): DownloadedStory = DownloadedStory(
        id = id,
        title = title,
        author = "HG Wells",
        site = "Reddit",
        url = "http://example.com",
        siteStoryId = id,
        totalChapters = 1,
        lastKnownChapters = 1,
        lastUpdated = System.currentTimeMillis(),
        lastChecked = System.currentTimeMillis(),
        lastDownloaded = System.currentTimeMillis(),
        epubFilePath = "/tmp/$id.epub",
        fileSize = 1000L,
        tags = tags
    )

    @Test
    fun searchExecution_invokesUniversalSearchEngineWithResolvedTagsAndCombinesStoriesAndTags(): Unit = runBlocking {
        val savedStateHandle = SavedStateHandle(mapOf("query" to "war", "tags" to "warfare|classic"))
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        val warfareTag = UnifiedTag(tagId = 10L, name = "warfare", type = TagType.USER_DEFINED)
        val classicTag = UnifiedTag(tagId = 20L, name = "classic", type = TagType.USER_DEFINED)
        val engineHit = sampleEngineResult(itemId = 42L, title = "War of the Worlds")
        val facets = emptyFacets().copy(mediaTypes = emptyFacets().mediaTypes + ("BOOK" to 1))
        val capturedQuery = slot<UniversalSearchQuery>()

        coEvery { tagRepo.getTagsByNames(any()) } returns listOf(warfareTag, classicTag)
        coEvery { searchEngine.search(capture(capturedQuery)) } returns EngineSearchResults(
            query = "war",
            results = listOf(engineHit),
            totalCount = 1,
            facets = facets,
            suggestedTags = emptyList(),
            searchTimeMs = 5L,
            hasMore = false
        )
        every { storyRepo.getAllStories() } returns flowOf(listOf(sampleStory()))
        every { tagRepo.getPopularTags(any()) } returns flowOf(listOf(warfareTag))
        every { tagRepo.searchTags("war") } returns flowOf(listOf(warfareTag))

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = savedStateHandle,
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        val state = withTimeout(5_000L) {
            viewModel.uiState.first { it.libraryResults.isNotEmpty() }
        }

        assertThat(capturedQuery.captured.textQuery).isEqualTo("war")
        assertThat(capturedQuery.captured.tagIds).containsExactly(10L, 20L)
        assertThat(capturedQuery.captured.filters.tags).containsExactly("warfare", "classic")
        assertThat(state.libraryResults).containsExactly(engineHit)
        assertThat(state.facets?.mediaTypes?.get("BOOK")).isEqualTo(1)
        assertThat(state.storyResults.map { it.title }).containsExactly("War of the Worlds")
        assertThat(state.tagResults.map { it.name }).containsExactly("warfare")
        Unit
    }

    @Test
    fun tagsMode_skipsLibrarySearchAndReturnsOnlyTags() = runBlocking {
        val savedStateHandle = SavedStateHandle(mapOf("type" to "TAGS"))
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        val sciFiTag = UnifiedTag(tagId = 1L, name = "sci-fi", type = TagType.USER_DEFINED)
        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(listOf(sciFiTag))
        every { tagRepo.searchTags(any()) } returns flowOf(listOf(sciFiTag))

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = savedStateHandle,
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        val state = withTimeout(5_000L) {
            viewModel.uiState.first { it.tagResults.isNotEmpty() }
        }

        assertThat(state.selectedType).isEqualTo("TAGS")
        assertThat(state.libraryResults).isEmpty()
        assertThat(state.storyResults).isEmpty()
        assertThat(state.tagResults).containsExactly(sciFiTag)
        coVerify(exactly = 0) { searchEngine.search(any()) }
    }

    @Test
    fun canonicalMediaTypes_andAliases_mapCorrectlyToUniversalSearchEngine(): Unit = runBlocking {
        val savedStateHandle = SavedStateHandle(mapOf("query" to "symphony", "type" to "MUSIC"))
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        val capturedQueries = mutableListOf<UniversalSearchQuery>()
        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns emptyList()
        coEvery { searchEngine.search(capture(capturedQueries)) } returns EngineSearchResults(
            query = "symphony",
            results = listOf(sampleEngineResult(itemId = 99L, title = "Symphony No. 9", mediaType = "MUSIC_TRACK")),
            totalCount = 1,
            facets = emptyFacets(),
            suggestedTags = emptyList(),
            searchTimeMs = 2L,
            hasMore = false
        )

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = savedStateHandle,
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        assertThat(viewModel.selectedType.value).isEqualTo("MUSIC_TRACK")

        val state = withTimeout(5_000L) {
            viewModel.uiState.first { it.libraryResults.isNotEmpty() }
        }

        assertThat(state.libraryResults).hasSize(1)
        assertThat(capturedQueries.last().mediaTypes).containsExactly("MUSIC_TRACK")

        viewModel.selectType("VIDEO")
        val videoState = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.selectedType == "VIDEO" &&
                    capturedQueries.any { q -> q.mediaTypes == listOf("MOVIE", "TV_SHOW") }
            }
        }
        assertThat(videoState.selectedType).isEqualTo("VIDEO")
        assertThat(capturedQueries.last().mediaTypes).containsExactly("MOVIE", "TV_SHOW")
        Unit
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalSearchMainDispatcherRule(
    private val dispatcher: TestDispatcher = StandardTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
