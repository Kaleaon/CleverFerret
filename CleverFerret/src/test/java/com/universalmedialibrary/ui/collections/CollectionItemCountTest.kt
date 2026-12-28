package com.universalmedialibrary.ui.collections

import com.universalmedialibrary.data.local.dao.CollectionItemCount
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.dao.UnifiedCollectionDao
import com.universalmedialibrary.data.local.entity.CollectionType
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.AudiobookRepository
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.CollectionRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.data.repository.VideoRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.data.settings.QuickAccessPreferences
import com.universalmedialibrary.services.ServiceAvailabilityManager
import com.universalmedialibrary.testing.MainDispatcherRule
import com.universalmedialibrary.ui.media.viewmodels.MediaHomeViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionItemCountTest {

    companion object {
        private const val COLLECTION_A_ID = 10L
        private const val COLLECTION_B_ID = 20L
        private const val COLLECTION_A_COUNT = 5
        private const val COLLECTION_B_COUNT = 2
        private const val INVALID_COLLECTION_ID = -1L
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `CollectionRepository maps item counts from UnifiedCollectionDao`() = runTest {
        val dao = mockk<UnifiedCollectionDao>()
        coEvery { dao.getCollectionItemCount(COLLECTION_A_ID) } returns COLLECTION_A_COUNT
        coEvery { dao.getCollectionItemCounts() } returns listOf(
            CollectionItemCount(COLLECTION_A_ID, COLLECTION_A_COUNT),
            CollectionItemCount(COLLECTION_B_ID, COLLECTION_B_COUNT)
        )

        val repository = CollectionRepository(dao)

        assertEquals(COLLECTION_A_COUNT, repository.getCollectionItemCount(COLLECTION_A_ID))
        assertEquals(
            mapOf(
                COLLECTION_A_ID to COLLECTION_A_COUNT,
                COLLECTION_B_ID to COLLECTION_B_COUNT
            ),
            repository.getCollectionItemCounts()
        )
    }

    @Test
    fun `MediaHomeViewModel populates real collection item counts instead of zero`() = runTest {
        val collectionRepository = mockk<CollectionRepository>().apply {
            every { getCollections() } returns flowOf(
                listOf(
                    UnifiedCollection(
                        collectionId = COLLECTION_A_ID,
                        name = "Sci-Fi Classics",
                        type = CollectionType.READING_LIST
                    ),
                    UnifiedCollection(
                        collectionId = COLLECTION_B_ID,
                        name = "Favorites",
                        type = CollectionType.USER_DEFINED
                    )
                )
            )
            coEvery { getCollectionItemCounts() } returns mapOf(
                COLLECTION_A_ID to COLLECTION_A_COUNT,
                COLLECTION_B_ID to COLLECTION_B_COUNT
            )
        }

        val viewModel = createHomeViewModel(collectionRepository)
        advanceUntilIdle()

        val collections = viewModel.uiState.value.collections
        assertEquals(2, collections.size)
        assertEquals(COLLECTION_A_COUNT, collections[0].itemCount)
        assertEquals(COLLECTION_B_COUNT, collections[1].itemCount)
    }

    @Test
    fun `CollectionDetailViewModel handles invalid collectionId safely`() = runTest {
        val repository = mockk<CollectionRepository>(relaxed = true)
        val viewModel = CollectionDetailViewModel(repository)

        viewModel.loadCollection(INVALID_COLLECTION_ID)
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.collection)
        assertEquals("Collection not found", viewModel.uiState.value.error)
        coVerify(exactly = 0) { repository.getCollection(any()) }
    }

    private fun createHomeViewModel(collectionRepository: CollectionRepository): MediaHomeViewModel {
        val bookRepository = mockk<BookRepository>(relaxed = true).apply {
            every { getAllBooks() } returns flowOf(emptyList())
        }
        val audiobookRepository = mockk<AudiobookRepository>(relaxed = true).apply {
            every { getAllAudiobooks() } returns flowOf(emptyList())
        }
        val comicRepository = mockk<ComicRepository>(relaxed = true).apply {
            every { getAllComics() } returns flowOf(emptyList())
        }
        val videoRepository = mockk<VideoRepository>(relaxed = true).apply {
            every { getMovies() } returns flowOf(emptyList())
            every { getTvShows() } returns flowOf(emptyList())
            every { getAllVideos() } returns flowOf(emptyList())
        }
        val musicRepository = mockk<MusicRepository>(relaxed = true).apply {
            every { albums } returns MutableStateFlow(emptyList())
            every { tracks } returns MutableStateFlow(emptyList())
        }
        val podcastRepository = mockk<PodcastRepository>(relaxed = true).apply {
            every { getNewEpisodes() } returns flowOf(emptyList())
            every { getSubscribedPodcasts() } returns flowOf(emptyList())
        }
        val webFictionRepository = mockk<WebFictionRepository>(relaxed = true).apply {
            every { getAllWebFiction() } returns flowOf(emptyList())
        }
        val settingsRepository = mockk<SettingsRepository>(relaxed = true).apply {
            every { reduceMotionFlow } returns flowOf(false)
            every { showHomeOnboardingTipsFlow } returns flowOf(false)
            every { quickAccessPreferencesFlow } returns flowOf(QuickAccessPreferences.Default)
        }
        val mediaProgressDao = mockk<MediaProgressDao>().apply {
            every { getInProgressItems() } returns flowOf(emptyList())
        }
        val stagedMetadataCandidateDao = mockk<StagedMetadataCandidateDao>().apply {
            every { observePendingCandidateCount() } returns flowOf(0)
        }

        return MediaHomeViewModel(
            bookRepository = bookRepository,
            musicRepository = musicRepository,
            audiobookRepository = audiobookRepository,
            comicRepository = comicRepository,
            videoRepository = videoRepository,
            collectionRepository = collectionRepository,
            podcastRepository = podcastRepository,
            webFictionRepository = webFictionRepository,
            serviceAvailabilityManager = mockk<ServiceAvailabilityManager>(relaxed = true),
            settingsRepository = settingsRepository,
            unifiedProgressRepository = UnifiedProgressRepository(
                mediaProgressDao = mediaProgressDao,
                progressSyncJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
            ),
            stagedMetadataCandidateDao = stagedMetadataCandidateDao
        )
    }
}
