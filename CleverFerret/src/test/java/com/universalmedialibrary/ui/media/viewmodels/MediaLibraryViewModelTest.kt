package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.RadioStationDao
import com.universalmedialibrary.data.local.entity.CollectionType
import com.universalmedialibrary.data.local.entity.FanfictionStoryEntity
import com.universalmedialibrary.data.local.entity.MediaItem as DbMediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.RadioStation
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.repository.AudiobookRepository
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.data.repository.UnifiedCollectionRepository
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.data.repository.VideoRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.ui.media.screens.BulkActionCapability
import com.universalmedialibrary.ui.media.screens.LibraryFilter
import com.universalmedialibrary.ui.media.screens.LibrarySortOption
import com.universalmedialibrary.ui.music.Album
import com.universalmedialibrary.ui.music.Track
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaLibraryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var bookRepository: BookRepository
    private lateinit var audiobookRepository: AudiobookRepository
    private lateinit var comicRepository: ComicRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var webFictionRepository: WebFictionRepository
    private lateinit var mediaRepository: MediaRepository
    private lateinit var musicRepository: MusicRepository
    private lateinit var podcastRepository: PodcastRepository
    private lateinit var podcastEpisodeDao: PodcastEpisodeDao
    private lateinit var radioStationDao: RadioStationDao
    private lateinit var mediaProgressDao: MediaProgressDao
    private lateinit var progressSyncJournalDao: ProgressSyncJournalDao
    private lateinit var unifiedProgressRepository: UnifiedProgressRepository
    private lateinit var metadataDao: MetadataDao
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var unifiedCollectionRepository: UnifiedCollectionRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        bookRepository = mockk(relaxed = true)
        audiobookRepository = mockk(relaxed = true)
        comicRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        webFictionRepository = mockk(relaxed = true)
        mediaRepository = mockk(relaxed = true)
        musicRepository = mockk(relaxed = true)
        podcastRepository = mockk(relaxed = true)
        podcastEpisodeDao = mockk(relaxed = true)
        radioStationDao = mockk(relaxed = true)
        mediaProgressDao = mockk(relaxed = true)
        progressSyncJournalDao = mockk(relaxed = true)
        unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = mediaProgressDao,
            progressSyncJournalDao = progressSyncJournalDao
        )
        metadataDao = mockk(relaxed = true)
        mediaItemDao = mockk(relaxed = true)
        unifiedCollectionRepository = mockk(relaxed = true)

        every { bookRepository.getAllBooks() } returns flowOf(emptyList())
        every { audiobookRepository.getAllAudiobooks() } returns flowOf(emptyList())
        every { comicRepository.getAllComics() } returns flowOf(emptyList())
        every { videoRepository.getMovies() } returns flowOf(emptyList())
        every { videoRepository.getTvShows() } returns flowOf(emptyList())
        every { webFictionRepository.getAllWebFiction() } returns flowOf(emptyList())
        every { mediaRepository.getMediaItemsByType(any()) } returns flowOf(emptyList())
        every { musicRepository.albums } returns MutableStateFlow(emptyList())
        every { musicRepository.tracks } returns MutableStateFlow(emptyList())
        every { podcastRepository.getAllPodcasts() } returns flowOf(emptyList())
        every { podcastEpisodeDao.getAllRecentEpisodes(any()) } returns flowOf(emptyList())
        every { radioStationDao.getAllStations() } returns flowOf(emptyList())
        every { mediaProgressDao.getAllProgress() } returns flowOf(emptyList())
        every { unifiedCollectionRepository.getAllCollections() } returns flowOf(
            listOf(
                UnifiedCollection(
                    collectionId = 10L,
                    name = "Weekend Queue",
                    type = CollectionType.USER_DEFINED
                )
            )
        )
        coEvery { metadataDao.getMetadataCommonBatch(any()) } returns emptyList()
        coEvery { metadataDao.getCreatorsBatch(any()) } returns emptyList()
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(any()) } returns null
        coEvery { mediaProgressDao.getProgressSnapshot(any(), any()) } returns null
        coEvery { progressSyncJournalDao.getLatestSequenceNumber(any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(mediaType: String): MediaLibraryViewModel = MediaLibraryViewModel(
        savedStateHandle = SavedStateHandle(mapOf("mediaType" to mediaType)),
        bookRepository = bookRepository,
        audiobookRepository = audiobookRepository,
        comicRepository = comicRepository,
        videoRepository = videoRepository,
        webFictionRepository = webFictionRepository,
        mediaRepository = mediaRepository,
        musicRepository = musicRepository,
        podcastRepository = podcastRepository,
        podcastEpisodeDao = podcastEpisodeDao,
        radioStationDao = radioStationDao,
        unifiedProgressRepository = unifiedProgressRepository,
        metadataDao = metadataDao,
        mediaItemDao = mediaItemDao,
        unifiedCollectionRepository = unifiedCollectionRepository
    )

    @Test
    fun `music library loads albums from MusicRepository`() = runTest {
        every { musicRepository.albums } returns MutableStateFlow(
            listOf(
                Album(
                    name = "Discovery",
                    artist = "Daft Punk",
                    tracks = emptyList(),
                    artworkUri = null,
                    year = 2001,
                    trackCount = 14
                )
            )
        )
        every { musicRepository.tracks } returns MutableStateFlow(emptyList<Track>())

        val viewModel = createViewModel("music")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.items).hasSize(1)
        assertThat(viewModel.uiState.value.items.first().title).isEqualTo("Discovery")
        assertThat(viewModel.uiState.value.items.first().subtitle).isEqualTo("Daft Punk")
    }

    @Test
    fun `podcast library loads podcasts with aggregated episode progress`() = runTest {
        every { podcastRepository.getAllPodcasts() } returns flowOf(
            listOf(
                Podcast(
                    id = 5L,
                    title = "Hardcore History",
                    author = "Dan Carlin",
                    feedUrl = "https://example.com/feed.xml"
                )
            )
        )
        every { podcastEpisodeDao.getAllRecentEpisodes(any()) } returns flowOf(
            listOf(
                PodcastEpisodeEntity(
                    id = 51L,
                    podcastId = 5L,
                    guid = "ep-1",
                    title = "Part 1",
                    audioUrl = "https://example.com/1.mp3",
                    publishDate = 1_700_000_000_000L,
                    duration = 3_600_000L,
                    playPosition = 1_800_000L,
                    played = false,
                    downloaded = true
                )
            )
        )

        val viewModel = createViewModel("podcast")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.items).hasSize(1)
        assertThat(state.items.first().title).isEqualTo("Hardcore History")
        assertThat(state.items.first().progress).isWithin(0.01f).of(0.5f)
    }

    @Test
    fun `radio library loads stations from RadioStationDao`() = runTest {
        every { radioStationDao.getAllStations() } returns flowOf(
            listOf(
                RadioStation(
                    id = 9L,
                    name = "SomaFM Groove Salad",
                    streamUrl = "https://somafm.com/groovesalad.pls",
                    genre = "Ambient",
                    isFavorite = true
                )
            )
        )

        val viewModel = createViewModel("radio")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.items).hasSize(1)
        assertThat(viewModel.uiState.value.items.first().title).isEqualTo("SomaFM Groove Salad")
    }

    @Test
    fun `news library loads articles from MediaRepository`() = runTest {
        every { mediaRepository.getMediaItemsByType("NEWS") } returns flowOf(
            listOf(
                DbMediaItem(
                    itemId = 42L,
                    libraryId = 1L,
                    filePath = "/news/article.html",
                    fileName = "Daily Digest.html",
                    fileExtension = "html",
                    mediaType = "NEWS"
                )
            )
        )
        coEvery { metadataDao.getMetadataCommonBatch(listOf(42L)) } returns listOf(
            MetadataCommon(itemId = 42L, title = "Daily Tech Digest", isVerified = true)
        )

        val viewModel = createViewModel("news")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.items).hasSize(1)
        assertThat(viewModel.uiState.value.items.first().title).isEqualTo("Daily Tech Digest")
    }

    @Test
    fun `books library joins real reading progress and supports all filters and sort options`() = runTest {
        val now = System.currentTimeMillis()
        val unreadBook = DbMediaItem(
            itemId = 1L,
            libraryId = 1L,
            filePath = "/books/alpha.epub",
            fileName = "Alpha.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            dateAdded = now - 100_000L,
            isFavorite = false
        )
        val inProgressBook = DbMediaItem(
            itemId = 2L,
            libraryId = 1L,
            filePath = "/books/beta.epub",
            fileName = "Beta.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            dateAdded = now - 50_000L,
            isFavorite = true
        )
        val completedBook = DbMediaItem(
            itemId = 3L,
            libraryId = 1L,
            filePath = "/books/gamma.epub",
            fileName = "Gamma.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            dateAdded = now,
            isFavorite = false
        )

        every { bookRepository.getAllBooks() } returns flowOf(listOf(unreadBook, inProgressBook, completedBook))
        every { mediaProgressDao.getAllProgress() } returns flowOf(
            listOf(
                MediaProgress(mediaItemId = "2", mediaType = "BOOK", percentage = 0.45f, lastUpdated = now - 1_000L),
                MediaProgress(mediaItemId = "3", mediaType = "BOOK", percentage = 1.0f, isCompleted = true, lastUpdated = now)
            )
        )
        coEvery { metadataDao.getMetadataCommonBatch(any()) } returns listOf(
            MetadataCommon(itemId = 1L, title = "Zeta", rating = 3.0f, year = 2010, isVerified = true),
            MetadataCommon(itemId = 2L, title = "Alpha", rating = 5.0f, year = 2022, isVerified = true),
            MetadataCommon(itemId = 3L, title = "Middle", rating = 4.0f, year = 2018, isVerified = true)
        )

        val viewModel = createViewModel("book")
        advanceUntilIdle()

        val allItems = viewModel.uiState.value.items.associateBy { it.id }
        assertThat(allItems["2"]?.progress).isWithin(0.01f).of(0.45f)
        assertThat(allItems["3"]?.progress).isWithin(0.01f).of(1.0f)

        viewModel.setFilter(LibraryFilter.UNREAD)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("1")

        viewModel.setFilter(LibraryFilter.IN_PROGRESS)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("2")

        viewModel.setFilter(LibraryFilter.COMPLETED)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("3")

        viewModel.setFilter(LibraryFilter.FAVORITES)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("2")

        viewModel.setFilter(LibraryFilter.RECENTLY_PLAYED)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("2", "3")

        viewModel.setFilter(LibraryFilter.ALL)
        advanceUntilIdle()

        viewModel.setSort(LibrarySortOption.TITLE)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.title }).containsExactly("Alpha", "Middle", "Zeta").inOrder()

        viewModel.setSort(LibrarySortOption.RATING)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("2", "3", "1").inOrder()

        viewModel.setSort(LibrarySortOption.YEAR)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("2", "3", "1").inOrder()

        viewModel.setSort(LibrarySortOption.PROGRESS)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.items.map { it.id }).containsExactly("3", "2", "1").inOrder()
    }

    @Test
    fun `multi-select mode and bulk actions update state and invoke DAOs`() = runTest {
        val book1 = DbMediaItem(
            itemId = 101L,
            libraryId = 1L,
            filePath = "/books/one.epub",
            fileName = "One.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            isFavorite = false
        )
        val book2 = DbMediaItem(
            itemId = 102L,
            libraryId = 1L,
            filePath = "/books/two.epub",
            fileName = "Two.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            isFavorite = false
        )
        every { bookRepository.getAllBooks() } returns flowOf(listOf(book1, book2))
        coEvery { mediaItemDao.getMediaItemsByIds(any()) } returns listOf(book1, book2)

        val viewModel = createViewModel("book")
        advanceUntilIdle()

        viewModel.enterSelectionMode("101")
        assertThat(viewModel.uiState.value.isSelectionMode).isTrue()
        assertThat(viewModel.uiState.value.selectedItemIds).containsExactly("101")

        viewModel.toggleItemSelection("102")
        assertThat(viewModel.uiState.value.selectedItemIds).containsExactly("101", "102")

        viewModel.bulkFavorite()
        advanceUntilIdle()
        coVerify { mediaRepository.setFavorite(101L, true) }
        coVerify { mediaRepository.setFavorite(102L, true) }
        assertThat(viewModel.uiState.value.isSelectionMode).isFalse()

        viewModel.enterSelectionMode("101")
        viewModel.bulkMarkCompleted()
        advanceUntilIdle()
        coVerify { mediaProgressDao.upsertProgress(match { it.mediaItemId == "101" && it.isCompleted }) }
        coVerify { progressSyncJournalDao.insert(match { it.itemId == "101" && it.actionType == UnifiedProgressRepository.ACTION_STOP }) }

        viewModel.enterSelectionMode("101")
        viewModel.bulkAddToCollection(10L)
        advanceUntilIdle()
        coVerify { unifiedCollectionRepository.addItemsToCollection(10L, listOf(101L)) }

        viewModel.enterSelectionMode("101")
        viewModel.bulkRemove()
        advanceUntilIdle()
        coVerify { mediaItemDao.deleteMediaItemsByIds(listOf(101L)) }
    }

    @Test
    fun `selectAll selects all visible filtered items and clearSelection clears selection`() = runTest {
        val book1 = DbMediaItem(
            itemId = 1L,
            libraryId = 1L,
            filePath = "/books/one.epub",
            fileName = "One.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            isFavorite = true
        )
        val book2 = DbMediaItem(
            itemId = 2L,
            libraryId = 1L,
            filePath = "/books/two.epub",
            fileName = "Two.epub",
            fileExtension = "epub",
            mediaType = "BOOK",
            isFavorite = false
        )
        every { bookRepository.getAllBooks() } returns flowOf(listOf(book1, book2))

        val viewModel = createViewModel("book")
        advanceUntilIdle()

        viewModel.selectAll()
        assertThat(viewModel.uiState.value.isSelectionMode).isTrue()
        assertThat(viewModel.uiState.value.selectedItemIds).containsExactly("1", "2")
        assertThat(viewModel.uiState.value.allSelected).isTrue()

        viewModel.clearSelection()
        assertThat(viewModel.uiState.value.isSelectionMode).isFalse()
        assertThat(viewModel.uiState.value.selectedItemIds).isEmpty()
        assertThat(viewModel.uiState.value.allSelected).isFalse()

        viewModel.setFilter(LibraryFilter.FAVORITES)
        advanceUntilIdle()
        viewModel.selectAll()
        assertThat(viewModel.uiState.value.selectedItemIds).containsExactly("1")
        assertThat(viewModel.uiState.value.allSelected).isTrue()
    }

    @Test
    fun `podcast bulk completion toggles episodes via PodcastEpisodeDao and never touches media_items tables`() = runTest {
        val podcast = Podcast(
            id = 5L,
            title = "Hardcore History",
            author = "Dan Carlin",
            feedUrl = "https://example.com/feed.xml"
        )
        val ep1 = PodcastEpisodeEntity(
            id = 51L,
            podcastId = 5L,
            guid = "ep-1",
            title = "Part 1",
            audioUrl = "https://example.com/1.mp3",
            publishDate = 1_700_000_000_000L,
            duration = 3_600_000L,
            played = false
        )
        val ep2 = PodcastEpisodeEntity(
            id = 52L,
            podcastId = 5L,
            guid = "ep-2",
            title = "Part 2",
            audioUrl = "https://example.com/2.mp3",
            publishDate = 1_700_000_001_000L,
            duration = 3_600_000L,
            played = true
        )
        every { podcastRepository.getAllPodcasts() } returns flowOf(listOf(podcast))
        every { podcastEpisodeDao.getAllRecentEpisodes(any()) } returns flowOf(listOf(ep1, ep2))
        every { podcastEpisodeDao.getEpisodesByPodcast(5L) } returns flowOf(listOf(ep1, ep2))

        val viewModel = createViewModel("podcast")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.bulkActionCapability).isEqualTo(
            BulkActionCapability(
                canFavorite = true,
                canMarkCompleted = true,
                canAddToCollection = false,
                canRemove = true
            )
        )

        viewModel.enterSelectionMode("5")
        viewModel.bulkMarkCompleted()
        advanceUntilIdle()

        coVerify { podcastEpisodeDao.updatePlayedStatus(51L, true, isNull(inverse = true)) }
        coVerify { podcastEpisodeDao.updatePlayedStatus(52L, true, isNull(inverse = true)) }
        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }

        viewModel.enterSelectionMode("5")
        viewModel.bulkAddToCollection(10L)
        advanceUntilIdle()
        coVerify(exactly = 0) { unifiedCollectionRepository.addItemsToCollection(any(), any()) }
        coVerify(exactly = 0) { mediaItemDao.deleteMediaItemsByIds(any()) }
    }

    @Test
    fun `mediastore music disables all bulk actions and never writes to media_items tables`() = runTest {
        every { musicRepository.albums } returns MutableStateFlow(
            listOf(
                Album(
                    name = "Discovery",
                    artist = "Daft Punk",
                    tracks = emptyList(),
                    artworkUri = null,
                    year = 2001,
                    trackCount = 14
                )
            )
        )
        every { musicRepository.tracks } returns MutableStateFlow(emptyList<Track>())

        val viewModel = createViewModel("music")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.bulkActionCapability).isEqualTo(BulkActionCapability.NONE)

        viewModel.enterSelectionMode("Discovery")
        viewModel.bulkFavorite()
        viewModel.bulkMarkCompleted()
        viewModel.bulkAddToCollection(10L)
        viewModel.bulkRemove()
        advanceUntilIdle()

        coVerify(exactly = 0) { mediaRepository.setFavorite(any(), any()) }
        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { unifiedCollectionRepository.addItemsToCollection(any(), any()) }
        coVerify(exactly = 0) { mediaItemDao.deleteMediaItemsByIds(any()) }
    }

    @Test
    fun `db-backed music fallback enables all bulk actions`() = runTest {
        val dbTrack = DbMediaItem(
            itemId = 77L,
            libraryId = 1L,
            filePath = "/music/track.mp3",
            fileName = "Track.mp3",
            fileExtension = "mp3",
            mediaType = "MUSIC_TRACK"
        )
        every { musicRepository.albums } returns MutableStateFlow(emptyList())
        every { musicRepository.tracks } returns MutableStateFlow(emptyList())
        every { mediaRepository.getMediaItemsByType("MUSIC_TRACK") } returns flowOf(listOf(dbTrack))
        coEvery { mediaItemDao.getMediaItemsByIds(any()) } returns listOf(dbTrack)

        val viewModel = createViewModel("music")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.bulkActionCapability).isEqualTo(BulkActionCapability.ALL)

        viewModel.enterSelectionMode("77")
        viewModel.bulkAddToCollection(10L)
        advanceUntilIdle()
        coVerify { unifiedCollectionRepository.addItemsToCollection(10L, listOf(77L)) }
    }

    @Test
    fun `radio guards unsupported bulk actions against media_items tables`() = runTest {
        every { radioStationDao.getAllStations() } returns flowOf(
            listOf(
                RadioStation(
                    id = 9L,
                    name = "SomaFM",
                    streamUrl = "https://somafm.com/groovesalad.pls"
                )
            )
        )
        val radioViewModel = createViewModel("radio")
        advanceUntilIdle()

        assertThat(radioViewModel.uiState.value.bulkActionCapability).isEqualTo(
            BulkActionCapability(
                canFavorite = true,
                canMarkCompleted = false,
                canAddToCollection = false,
                canRemove = true
            )
        )
        radioViewModel.enterSelectionMode("9")
        radioViewModel.bulkMarkCompleted()
        radioViewModel.bulkAddToCollection(10L)
        advanceUntilIdle()
        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { unifiedCollectionRepository.addItemsToCollection(any(), any()) }
    }

    @Test
    fun `fanfiction guards unsupported bulk actions against media_items tables`() = runTest {
        val story = FanfictionStoryEntity(
            id = "ao3-123",
            sourceUrl = "https://archiveofourown.org/works/123",
            sourceSite = "Archive of Our Own",
            title = "Sample Fic",
            author = "Author",
            summary = "Summary",
            status = "IN_PROGRESS",
            wordCount = 1000,
            chapterCount = 2,
            lastChapterDownloaded = 1,
            lastCheckedDate = 1_700_000_000_000L,
            epubPath = null
        )
        every { webFictionRepository.getAllWebFiction() } returns flowOf(listOf(story))
        coEvery { webFictionRepository.getWebFictionById("ao3-123") } returns story

        val fanficViewModel = createViewModel("fanfiction")
        advanceUntilIdle()

        assertThat(fanficViewModel.uiState.value.bulkActionCapability).isEqualTo(
            BulkActionCapability(
                canFavorite = false,
                canMarkCompleted = false,
                canAddToCollection = false,
                canRemove = true
            )
        )
        fanficViewModel.enterSelectionMode("ao3-123")
        fanficViewModel.bulkFavorite()
        fanficViewModel.bulkMarkCompleted()
        fanficViewModel.bulkAddToCollection(10L)
        fanficViewModel.bulkRemove()
        advanceUntilIdle()

        coVerify(exactly = 0) { mediaRepository.setFavorite(any(), any()) }
        coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { unifiedCollectionRepository.addItemsToCollection(any(), any()) }
        coVerify(exactly = 0) { mediaItemDao.deleteMediaItemsByIds(any()) }
        coVerify { webFictionRepository.deleteWebFiction(story) }
    }
}
