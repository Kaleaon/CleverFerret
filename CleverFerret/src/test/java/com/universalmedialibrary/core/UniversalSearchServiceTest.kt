package com.universalmedialibrary.core

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.core.TagRegistry.TagSource
import com.universalmedialibrary.core.TagRegistry.UnifiedTagInfo
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.repository.MediaRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalSearchServiceTest {

    private lateinit var formatRegistry: FormatRegistry
    private lateinit var tagRegistry: TagRegistry
    private lateinit var mediaRepository: MediaRepository

    @Before
    fun setUp() {
        formatRegistry = FormatRegistry()
        tagRegistry = mockk()
        mediaRepository = mockk()
    }

    @Test
    fun searchAll_returnsMediaResultsAcrossBooksAudioAndVideoAlongsideFormatsAndTags() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry,
            mediaRepository = mediaRepository,
            ioDispatcher = dispatcher,
            forTesting = true
        )

        val bookItem = MediaItem(
            itemId = 1L,
            libraryId = 10L,
            filePath = "/library/books/dune.epub",
            fileName = "dune.epub",
            fileExtension = "epub",
            mediaType = "BOOK"
        )
        val audioItem = MediaItem(
            itemId = 2L,
            libraryId = 10L,
            filePath = "/library/audio/dune_audiobook.m4b",
            fileName = "dune_audiobook.m4b",
            fileExtension = "m4b",
            mediaType = "AUDIOBOOK"
        )
        val videoItem = MediaItem(
            itemId = 3L,
            libraryId = 10L,
            filePath = "/library/videos/dune_movie.mp4",
            fileName = "dune_movie.mp4",
            fileExtension = "mp4",
            mediaType = "MOVIE"
        )

        val bookMetadata = MetadataCommon(itemId = 1L, title = "Dune (Novel)")
        val audioMetadata = MetadataCommon(itemId = 2L, title = "Dune Audiobook")

        val tagInfo = UnifiedTagInfo(
            id = "tag-1",
            name = "dune",
            displayName = "Dune Universe",
            type = TagSource.USER_DEFINED
        )

        every { tagRegistry.searchTags("dune", source = null) } returns flowOf(listOf(tagInfo))
        coEvery {
            mediaRepository.searchMediaItems("dune", UniversalSearchService.DEFAULT_MEDIA_SEARCH_LIMIT)
        } returns listOf(bookItem, audioItem, videoItem)
        coEvery {
            mediaRepository.getCommonMetadataBatch(listOf(1L, 2L, 3L))
        } returns mapOf(1L to bookMetadata, 2L to audioMetadata)

        val results = service.searchAll(query = "dune").first()

        val mediaResults = results.filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()
        val tagResults = results.filterIsInstance<UniversalSearchService.SearchResult.TagResult>()

        assertThat(mediaResults).hasSize(3)
        assertThat(mediaResults.map { it.item.mediaType }).containsExactly("BOOK", "AUDIOBOOK", "MOVIE")
        assertThat(mediaResults.first { it.item.itemId == 1L }.metadata).isEqualTo(bookMetadata)
        assertThat(mediaResults.first { it.item.itemId == 2L }.metadata).isEqualTo(audioMetadata)
        assertThat(mediaResults.first { it.item.itemId == 3L }.metadata).isNull()
        assertThat(tagResults.map { it.tag }).containsExactly(tagInfo)
    }

    @Test
    fun searchAll_withIncludeMediaFalse_skipsMediaRepositoryQuery() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry,
            mediaRepository = mediaRepository,
            ioDispatcher = dispatcher,
            forTesting = true
        )

        every { tagRegistry.searchTags("epub", source = null) } returns flowOf(emptyList())

        val results = service.searchAll(query = "epub", includeMedia = false).first()

        assertThat(results.filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()).isEmpty()
        assertThat(results.filterIsInstance<UniversalSearchService.SearchResult.FormatResult>()).isNotEmpty()
        coVerify(exactly = 0) { mediaRepository.searchMediaItems(any(), any()) }
    }

    @Test
    fun searchAll_withFormatCategoryFilter_filtersMediaByCategory() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry,
            mediaRepository = mediaRepository,
            ioDispatcher = dispatcher,
            forTesting = true
        )

        val bookItem = MediaItem(
            itemId = 1L,
            filePath = "/books/foundation.epub",
            fileName = "foundation.epub",
            fileExtension = "epub",
            mediaType = "BOOK"
        )
        val audioItem = MediaItem(
            itemId = 2L,
            filePath = "/audio/foundation.mp3",
            fileName = "foundation.mp3",
            fileExtension = "mp3",
            mediaType = "MUSIC_TRACK"
        )
        val videoItem = MediaItem(
            itemId = 3L,
            filePath = "/video/foundation.mkv",
            fileName = "foundation.mkv",
            fileExtension = "mkv",
            mediaType = "TV_SHOW"
        )

        every { tagRegistry.searchTags("foundation", source = null) } returns flowOf(emptyList())
        coEvery {
            mediaRepository.searchMediaItems("foundation", UniversalSearchService.DEFAULT_MEDIA_SEARCH_LIMIT)
        } returns listOf(bookItem, audioItem, videoItem)
        coEvery { mediaRepository.getCommonMetadataBatch(any()) } returns emptyMap()

        val ebookResults = service.searchAll(
            query = "foundation",
            formatCategory = FormatRegistry.FormatCategory.EBOOK
        ).first().filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()
        assertThat(ebookResults.map { it.item.itemId }).containsExactly(1L)

        val audioResults = service.searchAll(
            query = "foundation",
            formatCategory = FormatRegistry.FormatCategory.AUDIO
        ).first().filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()
        assertThat(audioResults.map { it.item.itemId }).containsExactly(2L)

        val videoResults = service.searchAll(
            query = "foundation",
            formatCategory = FormatRegistry.FormatCategory.VIDEO
        ).first().filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()
        assertThat(videoResults.map { it.item.itemId }).containsExactly(3L)
    }

    @Test
    fun searchMedia_enforcesMaxLimitAndSkipsBlankQueries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry,
            mediaRepository = mediaRepository,
            ioDispatcher = dispatcher,
            forTesting = true
        )

        val blankResults = service.searchMedia("   ").first()
        assertThat(blankResults).isEmpty()
        coVerify(exactly = 0) { mediaRepository.searchMediaItems(any(), any()) }

        coEvery {
            mediaRepository.searchMediaItems("dune", UniversalSearchService.MAX_MEDIA_SEARCH_LIMIT)
        } returns emptyList()

        val cappedResults = service.searchMedia(query = "  dune  ", limit = 500).first()
        assertThat(cappedResults).isEmpty()
        coVerify(exactly = 1) {
            mediaRepository.searchMediaItems("dune", UniversalSearchService.MAX_MEDIA_SEARCH_LIMIT)
        }
    }

    @Test
    fun legacyTwoArgConstructor_returnsFormatsAndTagsWithoutMediaRepository() = runTest {
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry
        )

        every { tagRegistry.searchTags("mp3", source = null) } returns flowOf(emptyList())

        val results = service.searchAll(query = "mp3").first()

        assertThat(results.filterIsInstance<UniversalSearchService.SearchResult.FormatResult>()).isNotEmpty()
        assertThat(results.filterIsInstance<UniversalSearchService.SearchResult.MediaResult>()).isEmpty()
    }

    @Test
    fun searchMedia_withFtsFacade_surfacesExternalMatchesAlongsideLocalAndFiltersByCategory() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val facade = mockk<com.universalmedialibrary.services.search.FtsSearchFacade>()
        val service = UniversalSearchService(
            formatRegistry = formatRegistry,
            tagRegistry = tagRegistry,
            mediaRepository = null,
            ioDispatcher = dispatcher,
            forTesting = true,
            ftsSearchFacade = facade
        )

        val localBook = MediaItem(
            itemId = 1L,
            filePath = "/books/dune.epub",
            fileName = "dune.epub",
            fileExtension = "epub",
            mediaType = "BOOK"
        )
        val localMatch = com.universalmedialibrary.services.search.FtsSearchFacade.HydratedFtsMatch(
            mediaItem = localBook,
            ftsResult = null,
            metadata = MetadataCommon(itemId = 1L, title = "Dune", isVerified = true),
            creator = "Frank Herbert",
            genres = listOf("Sci-Fi"),
            durationMs = null,
            pageCount = 412,
            series = "Dune",
            tags = "desert"
        )
        val externalMovie = com.universalmedialibrary.data.local.dao.FtsSearchResult(
            rowid = 1_000_000_001L,
            title = "Dune: Part Two",
            creator = "Denis Villeneuve",
            series = "Dune",
            tags = "desert,sci-fi",
            summary = "Paul Atreides unites with the Fremen.",
            mediaType = "MOVIE",
            itemId = 77L,
            itemSource = "PLEX"
        )

        coEvery {
            facade.search(query = "dune", limit = UniversalSearchService.DEFAULT_MEDIA_SEARCH_LIMIT)
        } returns com.universalmedialibrary.services.search.FtsSearchFacade.FtsFacadeResult(
            localMatches = listOf(localMatch),
            externalMatches = listOf(externalMovie)
        )

        val allHits = service.searchMedia("dune").first()
        assertThat(allHits).hasSize(2)
        assertThat(allHits.map { it.itemSource }).containsExactly("LOCAL", "PLEX")
        val plexHit = allHits.first { it.itemSource == "PLEX" }
        assertThat(plexHit.metadata?.title).isEqualTo("Dune: Part Two")
        assertThat(plexHit.creator).isEqualTo("Denis Villeneuve")

        val videoHits = service.searchMedia("dune", category = FormatRegistry.FormatCategory.VIDEO).first()
        assertThat(videoHits).hasSize(1)
        assertThat(videoHits.first().itemSource).isEqualTo("PLEX")
    }
}
