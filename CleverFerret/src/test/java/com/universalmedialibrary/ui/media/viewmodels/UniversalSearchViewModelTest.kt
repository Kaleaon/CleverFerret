package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.MediaTypeCategory
import com.universalmedialibrary.data.local.dao.ItemTagIdPair
import com.universalmedialibrary.data.local.dao.ItemTagWithName
import com.universalmedialibrary.data.local.dao.MediaFtsDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.SearchHistoryDao
import com.universalmedialibrary.data.local.dao.TagHierarchyDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.DownloadedStory
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.StoryRepository
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.EngineSearchResult
import com.universalmedialibrary.services.search.EngineSearchResultMetadata
import com.universalmedialibrary.services.search.EngineSearchResults
import com.universalmedialibrary.services.search.FtsSearchFacade
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.services.search.UniversalSearchFacets
import com.universalmedialibrary.services.search.UniversalSearchQuery
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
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
        val routeWithAllParams = MediaRoutes.discoveryRoute(
            query = "cyberpunk",
            tags = "sci-fi,adventure",
            type = "book"
        )
        assertThat(routeWithAllParams).isEqualTo("discovery?query=cyberpunk&tags=sci-fi%2Cadventure&type=book")

        val routeWithNoParams = MediaRoutes.discoveryRoute()
        assertThat(routeWithNoParams).isEqualTo("discovery")

        val routeWithOnlyQuery = MediaRoutes.discoveryRoute(query = "fantasy")
        assertThat(routeWithOnlyQuery).isEqualTo("discovery?query=fantasy")
    }

    @Test
    fun initialRouteState_parsesCommaAndLegacyPipeTagDelimiters() = runTest {
        val commaState = SavedStateHandle(
            mapOf(
                "query" to "dune",
                "tags" to "sci-fi,classic",
                "type" to "MOVIE"
            )
        )
        val pipeState = SavedStateHandle(
            mapOf(
                "tags" to "sci-fi|space-opera",
                "type" to "MUSIC_TRACK"
            )
        )

        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        every { tagRepo.searchTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns emptyList()
        coEvery { searchEngine.search(any()) } returns emptyEngineResults()

        val commaVm = UniversalSearchViewModel(commaState, storyRepo, tagRepo, searchEngine)
        assertThat(commaVm.query.value).isEqualTo("dune")
        assertThat(commaVm.selectedTags.value).containsExactly("sci-fi", "classic")
        assertThat(commaVm.selectedType.value).isEqualTo(MediaTypeCategory.VIDEO)

        val pipeVm = UniversalSearchViewModel(pipeState, storyRepo, tagRepo, searchEngine)
        assertThat(pipeVm.selectedTags.value).containsExactly("sci-fi", "space-opera")
        assertThat(pipeVm.selectedType.value).isEqualTo(MediaTypeCategory.MUSIC)
    }

    @Test
    fun toggleTag_addsAndRemovesTagsInState() = runTest {
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()

        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns emptyList()
        coEvery { searchEngine.search(any()) } returns emptyEngineResults()

        val viewModel = UniversalSearchViewModel(SavedStateHandle(), storyRepo, tagRepo, searchEngine)

        viewModel.toggleTag("cyberpunk")
        assertThat(viewModel.selectedTags.value).contains("cyberpunk")

        viewModel.toggleTag("cyberpunk")
        assertThat(viewModel.selectedTags.value).doesNotContain("cyberpunk")
    }

    @Test
    fun typingQuery_executesThroughUniversalSearchEngineWithoutFullTableScan() = runTest {
        val mediaFtsDao = mockk<MediaFtsDao>()
        val mediaItemDao = mockk<MediaItemDao>()
        val storyRepo = mockk<StoryRepository>()
        every { storyRepo.getAllStories() } returns flowOf(emptyList())

        val (tagRepository, engine) = createFtsBackedEngine(mediaFtsDao, mediaItemDao)

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("query" to "dune")),
            storyRepository = storyRepo,
            tagRepository = tagRepository,
            universalSearchEngine = engine
        )

        val state = withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                viewModel.uiState.first { it.libraryResults.isNotEmpty() }
            }
        }

        assertThat(state.libraryResults).hasSize(1)
        assertThat(state.libraryResults.first().title).isEqualTo("Dune")
        assertThat(state.facets?.mediaTypes?.get("MOVIE")).isEqualTo(1)
        coVerify(atLeast = 1) { mediaFtsDao.searchFts("dune*", any()) }
        verify(exactly = 0) { mediaItemDao.getAllMediaItemsFlow() }
    }

    private fun createFtsBackedEngine(
        mediaFtsDao: MediaFtsDao,
        mediaItemDao: MediaItemDao
    ): Pair<TagRepository, UniversalSearchEngine> {
        val metadataDao = mockk<MetadataDao>()
        val unifiedTagDao = mockk<UnifiedTagDao>()
        val tagHierarchyDao = mockk<TagHierarchyDao>()
        val searchHistoryDao = mockk<SearchHistoryDao>(relaxed = true)

        val duneItem = MediaItem(
            itemId = 42L,
            libraryId = 1L,
            filePath = "/movies/dune.mkv",
            fileName = "Dune.mkv",
            fileExtension = "mkv",
            fileSize = 4096L,
            mediaType = "MOVIE"
        )
        coEvery { mediaFtsDao.searchFts("dune*", any()) } returns listOf(
            com.universalmedialibrary.data.local.dao.FtsSearchResult(
                rowid = 42L,
                title = "Dune",
                creator = "Denis Villeneuve",
                series = null,
                tags = "sci-fi",
                summary = "Desert planet",
                mediaType = "MOVIE",
                itemId = 42L,
                itemSource = "LOCAL"
            )
        )
        coEvery { mediaItemDao.getMediaItemsByIds(listOf(42L)) } returns listOf(duneItem)
        coEvery { metadataDao.getMetadataCommonBatch(listOf(42L)) } returns listOf(
            MetadataCommon(itemId = 42L, title = "Dune", year = 2021, isVerified = true)
        )
        coEvery { metadataDao.getMetadataBookBatch(any()) } returns emptyList()
        coEvery { metadataDao.getMetadataMovieBatch(any()) } returns emptyList()
        coEvery { metadataDao.getMetadataMusicTrackBatch(any()) } returns emptyList()
        coEvery { metadataDao.getCreatorsBatch(any()) } returns emptyList()
        coEvery { metadataDao.getGenresBatch(any()) } returns emptyList()
        every { unifiedTagDao.getMostUsedTags(any()) } returns flowOf(emptyList())
        every { unifiedTagDao.searchTags(any()) } returns flowOf(emptyList())
        coEvery { unifiedTagDao.getTagIdsForItems(listOf(42L)) } returns listOf(ItemTagIdPair(42L, 10L))
        coEvery { unifiedTagDao.getTagsForItemsBatch(listOf(42L)) } returns listOf(
            ItemTagWithName(itemId = 42L, tagId = 10L, name = "sci-fi")
        )
        coEvery { unifiedTagDao.getTagsByIds(any()) } returns emptyList()
        coEvery { tagHierarchyDao.getDescendantTags(any()) } returns emptyList()

        val tagRepository = TagRepository(unifiedTagDao)
        val facade = FtsSearchFacade(mediaFtsDao, mediaItemDao, metadataDao)
        val engine = UniversalSearchEngine(
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            tagRepository = tagRepository,
            tagHierarchyDao = tagHierarchyDao,
            searchHistoryDao = searchHistoryDao,
            ftsSearchFacade = facade
        )
        return tagRepository to engine
    }

    @Test
    fun selectingCategoryChips_expandsStoredSubtypesAndSuppressesLocalOnWebFictionAndTags() = runTest {
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()
        val capturedQueries = mutableListOf<UniversalSearchQuery>()

        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        every { tagRepo.getPopularTags(any()) } returns flowOf(emptyList())
        every { tagRepo.searchTags(any()) } returns flowOf(emptyList())
        coEvery { searchEngine.search(capture(capturedQueries)) } returns emptyEngineResults(
            results = listOf(sampleEngineResult(itemId = 1L, title = "Sample", mediaType = "MUSIC_TRACK"))
        )

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("query" to "dune", "type" to MediaTypeCategory.MUSIC)),
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceTimeBy(300)
        advanceUntilIdle()

        assertThat(capturedQueries.last().mediaTypes).contains("MUSIC_TRACK")

        viewModel.selectType(MediaTypeCategory.VIDEO)
        advanceUntilIdle()
        assertThat(capturedQueries.last().mediaTypes).containsAtLeast("MOVIE", "TV_SHOW", "VIDEO")

        viewModel.selectType(MediaTypeCategory.PODCAST)
        advanceUntilIdle()
        assertThat(capturedQueries.last().mediaTypes).contains("PODCAST_EPISODE")

        viewModel.selectType(MediaTypeCategory.DOCUMENT)
        advanceUntilIdle()
        assertThat(capturedQueries.last().mediaTypes).contains("DOCUMENT")

        val callsBeforeSuppression = capturedQueries.size
        viewModel.selectType(MediaTypeCategory.WEB_FICTION)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.libraryResults).isEmpty()
        assertThat(capturedQueries.size).isEqualTo(callsBeforeSuppression)

        viewModel.selectType(MediaTypeCategory.TAGS)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.libraryResults).isEmpty()
        assertThat(capturedQueries.size).isEqualTo(callsBeforeSuppression)

        collectJob.cancel()
    }

    @Test
    fun multiTagFilter_passesAllTagIdsToLocalEngineAndFiltersWebFictionConsistently() = runTest {
        val storyRepo = mockk<StoryRepository>()
        val tagRepo = mockk<TagRepository>()
        val searchEngine = mockk<UniversalSearchEngine>()
        val querySlot = slot<UniversalSearchQuery>()

        val sciFiTag = UnifiedTag(tagId = 10L, name = "sci-fi", type = TagType.USER_DEFINED)
        val spaceOperaTag = UnifiedTag(tagId = 20L, name = "space-opera", type = TagType.USER_DEFINED)

        val matchingStory = sampleStory("s1", "Dune Chronicles", listOf("sci-fi", "space-opera"))
        val partialStory = sampleStory("s2", "Dune Shorts", listOf("sci-fi"))
        val facets = emptyFacets().copy(mediaTypes = emptyFacets().mediaTypes + ("MOVIE" to 1))

        every { storyRepo.getAllStories() } returns flowOf(listOf(matchingStory, partialStory))
        every { tagRepo.getPopularTags(any()) } returns flowOf(listOf(sciFiTag, spaceOperaTag))
        every { tagRepo.searchTags(any()) } returns flowOf(emptyList())
        coEvery { tagRepo.getTagsByNames(any()) } returns listOf(sciFiTag, spaceOperaTag)
        coEvery { searchEngine.search(capture(querySlot)) } returns emptyEngineResults(
            results = listOf(sampleEngineResult(itemId = 1L, title = "Dune", mediaType = "MOVIE")),
            facets = facets
        )

        val viewModel = UniversalSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("query" to "Dune", "tags" to "sci-fi,space-opera")),
            storyRepository = storyRepo,
            tagRepository = tagRepo,
            universalSearchEngine = searchEngine
        )

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceTimeBy(300)
        advanceUntilIdle()

        assertThat(querySlot.captured.tagIds).containsExactly(10L, 20L)
        assertThat(querySlot.captured.filters.tags).containsExactly("sci-fi", "space-opera")
        assertThat(viewModel.uiState.value.libraryResults).hasSize(1)
        assertThat(viewModel.uiState.value.facets?.mediaTypes?.get("MOVIE")).isEqualTo(1)
        assertThat(viewModel.uiState.value.storyResults.map { it.id }).containsExactly("s1")
        collectJob.cancel()
    }

    private fun emptyEngineResults(
        results: List<EngineSearchResult> = emptyList(),
        facets: UniversalSearchFacets = emptyFacets()
    ): EngineSearchResults {
        return EngineSearchResults(
            query = "",
            results = results,
            totalCount = results.size,
            facets = facets,
            suggestedTags = emptyList(),
            searchTimeMs = 1L,
            hasMore = false
        )
    }

    private fun sampleStory(id: String, title: String, tags: List<String>): DownloadedStory {
        val now = System.currentTimeMillis()
        return DownloadedStory(
            id = id,
            title = title,
            author = "Author",
            site = "AO3",
            url = "https://example.com/$id",
            siteStoryId = id,
            totalChapters = 5,
            lastKnownChapters = 5,
            lastUpdated = now,
            lastChecked = now,
            lastDownloaded = now,
            epubFilePath = "/tmp/$id.epub",
            fileSize = 1000L,
            tags = tags
        )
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
