package com.universalmedialibrary.ui.media.viewmodels

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.MediaItem as DbMediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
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
import com.universalmedialibrary.ui.media.components.MediaType
import io.mockk.coEvery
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
class MediaHomeViewModelProgressTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `continueItems are populated from MediaProgressDao sorted by lastUpdated`() = runTest(testDispatcher) {
        val progressList = listOf(
            MediaProgress(
                mediaItemId = "2",
                mediaType = "AUDIOBOOK",
                positionMs = 1_800_000L,
                durationMs = 3_600_000L,
                percentage = 0.50f,
                isCompleted = false,
                lastUpdated = 3_000L
            ),
            MediaProgress(
                mediaItemId = "1",
                mediaType = "BOOK",
                currentPage = 40,
                totalPages = 200,
                percentage = 0.20f,
                isCompleted = false,
                lastUpdated = 2_000L
            ),
            MediaProgress(
                mediaItemId = "3",
                mediaType = "COMIC",
                currentPage = 15,
                totalPages = 20,
                percentage = 0.75f,
                isCompleted = false,
                lastUpdated = 1_000L
            )
        )
        val viewModel = createViewModel(progressList)

        advanceUntilIdle()

        val continueItems = viewModel.uiState.value.continueItems
        assertThat(continueItems).hasSize(3)
        assertThat(continueItems.map { it.id }).containsExactly("2", "1", "3").inOrder()
        assertThat(continueItems[0].mediaType).isEqualTo(MediaType.AUDIOBOOK)
        assertThat(continueItems[0].progress).isWithin(0.001f).of(0.50f)
        assertThat(continueItems[0].remainingTimeText).isEqualTo("30m 0s left")
        assertThat(continueItems[1].mediaType).isEqualTo(MediaType.BOOK)
        assertThat(continueItems[1].progress).isWithin(0.001f).of(0.20f)
        assertThat(continueItems[1].remainingTimeText).isEqualTo("160 pages left")
        assertThat(continueItems[2].mediaType).isEqualTo(MediaType.COMIC)
        assertThat(continueItems[2].progress).isWithin(0.001f).of(0.75f)
    }

    private fun createViewModel(progressList: List<MediaProgress>): MediaHomeViewModel {
        val bookRepository = mockk<BookRepository>().apply {
            every { getAllBooks() } returns flowOf(listOf(DbMediaItem(itemId = 1L, fileName = "Dune.epub", mediaType = "BOOK")))
            coEvery { getBookCount() } returns 1
        }
        val audiobookRepository = mockk<AudiobookRepository>().apply {
            every { getAllAudiobooks() } returns flowOf(
                listOf(DbMediaItem(itemId = 2L, fileName = "Foundation.m4b", mediaType = "AUDIOBOOK"))
            )
            coEvery { getAudiobookCount() } returns 1
        }
        val comicRepository = mockk<ComicRepository>().apply {
            every { getAllComics() } returns flowOf(listOf(DbMediaItem(itemId = 3L, fileName = "Saga.cbz", mediaType = "COMIC")))
            coEvery { getComicCount() } returns 1
        }
        val videoRepository = mockk<VideoRepository>().apply {
            every { getMovies() } returns flowOf(emptyList())
            every { getTvShows() } returns flowOf(emptyList())
            every { getAllVideos() } returns flowOf(emptyList())
            coEvery { getVideoCount() } returns 0
        }
        val musicRepository = mockk<MusicRepository>(relaxed = true).apply {
            every { albums } returns MutableStateFlow(emptyList())
            every { tracks } returns MutableStateFlow(emptyList())
        }
        val collectionRepository = mockk<CollectionRepository>().apply {
            every { getCollections() } returns flowOf(emptyList())
        }
        val podcastRepository = mockk<PodcastRepository>().apply {
            every { getNewEpisodes() } returns flowOf(emptyList())
            every { getSubscribedPodcasts() } returns flowOf(emptyList())
        }
        val webFictionRepository = mockk<WebFictionRepository>().apply {
            every { getAllWebFiction() } returns flowOf(emptyList())
            coEvery { getWebFictionCount() } returns 0
        }
        val serviceAvailabilityManager = mockk<ServiceAvailabilityManager>().apply {
            coEvery { isServiceAvailable(any()) } returns false
        }
        val settingsRepository = mockk<SettingsRepository>(relaxed = true).apply {
            every { reduceMotionFlow } returns flowOf(false)
            every { showHomeOnboardingTipsFlow } returns flowOf(false)
            every { quickAccessPreferencesFlow } returns flowOf(QuickAccessPreferences.Default)
        }
        val mediaProgressDao = mockk<MediaProgressDao>().apply {
            every { getInProgressItems() } returns flowOf(progressList)
        }
        val unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = mediaProgressDao,
            progressSyncJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
        )
        val stagedMetadataCandidateDao = mockk<com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao>().apply {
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
            serviceAvailabilityManager = serviceAvailabilityManager,
            settingsRepository = settingsRepository,
            unifiedProgressRepository = unifiedProgressRepository,
            stagedMetadataCandidateDao = stagedMetadataCandidateDao
        )
    }
}
