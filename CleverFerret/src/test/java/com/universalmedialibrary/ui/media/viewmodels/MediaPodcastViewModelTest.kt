package com.universalmedialibrary.ui.media.viewmodels

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastEpisode as DomainPodcastEpisode
import com.universalmedialibrary.services.podcast.PodcastPlaybackController
import com.universalmedialibrary.services.podcast.PodcastPlaybackControllerState
import com.universalmedialibrary.services.podcast.PodcastService
import com.universalmedialibrary.ui.media.screens.PodcastEpisode as UiPodcastEpisode
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class MediaPodcastViewModelTest {

    @MockK
    lateinit var podcastRepository: PodcastRepository

    @MockK
    lateinit var episodeDao: PodcastEpisodeDao

    @MockK
    lateinit var downloadManager: PodcastDownloadManager

    @MockK
    lateinit var podcastService: PodcastService

    @MockK
    lateinit var playbackController: PodcastPlaybackController

    private val playbackControllerState = MutableStateFlow(PodcastPlaybackControllerState())
    private val dispatcher = StandardTestDispatcher()
    private lateinit var viewModel: PodcastViewModel

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        Dispatchers.setMain(dispatcher)

        playbackControllerState.value = PodcastPlaybackControllerState()
        every { podcastRepository.getSubscribedPodcasts() } returns flowOf(emptyList())
        every { podcastRepository.getNewEpisodes() } returns flowOf(emptyList())
        every { podcastRepository.getQueuedEpisodes() } returns flowOf(emptyList())
        every { podcastRepository.getDownloadedEpisodes() } returns flowOf(emptyList())
        every { downloadManager.downloadProgress } returns MutableStateFlow(emptyMap())
        every { playbackController.state } returns playbackControllerState

        viewModel = PodcastViewModel(
            podcastRepository = podcastRepository,
            episodeDao = episodeDao,
            downloadManager = downloadManager,
            podcastService = podcastService,
            playbackController = playbackController
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun importOpml_withValidContent_invokesPodcastServiceAndEmitsSuccessMessage() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        val opmlContent = "<opml version=\"2.0\"><head><title>Feeds</title></head><body></body></opml>"
        val imported = listOf(
            Podcast(id = 1L, title = "Imported Show", feedUrl = "https://example.com/rss")
        )
        coEvery { podcastService.importOPML(opmlContent) } returns imported

        val message = async { viewModel.userMessages.first() }
        viewModel.importOpml(opmlContent)
        advanceUntilIdle()

        assertThat(message.await()).isEqualTo("OPML imported successfully")
        coVerify(exactly = 1) { podcastService.importOPML(opmlContent) }
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    @Test
    fun importOpml_withBlankContent_emitsErrorMessageWithoutCallingService() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        val message = async { viewModel.userMessages.first() }
        viewModel.importOpml("   ")
        advanceUntilIdle()

        assertThat(message.await()).isEqualTo("Failed to import OPML: File is empty")
        coVerify(exactly = 0) { podcastService.importOPML(any()) }
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    @Test
    fun importOpml_whenServiceThrowsException_catchesAndEmitsFailureMessage() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        val malformedOpml = "<bad-xml>"
        coEvery { podcastService.importOPML(malformedOpml) } throws IOException("Corrupted input stream")

        val message = async { viewModel.userMessages.first() }
        viewModel.importOpml(malformedOpml)
        advanceUntilIdle()

        assertThat(message.await()).isEqualTo("Failed to import OPML: Corrupted input stream")
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    @Test
    fun exportOpml_withSubscribedPodcasts_callsServiceAndReturnsContent() = runTest {
        val podcasts = listOf(
            Podcast(id = 2L, title = "Export Show", feedUrl = "https://example.com/export.xml")
        )
        val expectedOpml = "<opml>export</opml>"
        every { podcastRepository.getSubscribedPodcasts() } returns flowOf(podcasts)
        every { podcastService.exportToOPML(podcasts) } returns expectedOpml

        val result = viewModel.exportOpml()

        assertThat(result).isEqualTo(expectedOpml)
        verify(exactly = 1) { podcastService.exportToOPML(podcasts) }
    }

    @Test
    fun queuedEpisodes_sortsByAscendingQueuePositionInsteadOfPublishDate() = runTest {
        val newestPublishedButLastInQueue = DomainPodcastEpisode(
            id = 101L,
            podcastId = 1L,
            guid = "g-101",
            title = "Newest Published",
            audioUrl = "https://example.com/101.mp3",
            publishDate = 3_000L,
            isQueued = true,
            queuePosition = 3
        )
        val oldestPublishedButFirstInQueue = DomainPodcastEpisode(
            id = 102L,
            podcastId = 1L,
            guid = "g-102",
            title = "Oldest Published",
            audioUrl = "https://example.com/102.mp3",
            publishDate = 1_000L,
            isQueued = true,
            queuePosition = 1
        )
        val middlePublishedSecondInQueue = DomainPodcastEpisode(
            id = 103L,
            podcastId = 1L,
            guid = "g-103",
            title = "Middle Published",
            audioUrl = "https://example.com/103.mp3",
            publishDate = 2_000L,
            isQueued = true,
            queuePosition = 2
        )

        every { podcastRepository.getQueuedEpisodes() } returns flowOf(
            listOf(newestPublishedButLastInQueue, oldestPublishedButFirstInQueue, middlePublishedSecondInQueue)
        )
        val vm = PodcastViewModel(
            podcastRepository = podcastRepository,
            episodeDao = episodeDao,
            downloadManager = downloadManager,
            podcastService = podcastService,
            playbackController = playbackController
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        assertThat(vm.uiState.value.queuedEpisodes.map { it.id })
            .containsExactly("102", "103", "101")
            .inOrder()
    }

    @Test
    fun reorderQueue_persistsUpdatedOrderAtomically() = runTest {
        val ep1 = DomainPodcastEpisode(
            id = 1L,
            podcastId = 1L,
            guid = "g-1",
            title = "Ep 1",
            audioUrl = "https://example.com/1.mp3",
            publishDate = 100L,
            isQueued = true,
            queuePosition = 1
        )
        val ep2 = DomainPodcastEpisode(
            id = 2L,
            podcastId = 1L,
            guid = "g-2",
            title = "Ep 2",
            audioUrl = "https://example.com/2.mp3",
            publishDate = 200L,
            isQueued = true,
            queuePosition = 2
        )
        val ep3 = DomainPodcastEpisode(
            id = 3L,
            podcastId = 1L,
            guid = "g-3",
            title = "Ep 3",
            audioUrl = "https://example.com/3.mp3",
            publishDate = 300L,
            isQueued = true,
            queuePosition = 3
        )
        every { podcastRepository.getQueuedEpisodes() } returns flowOf(listOf(ep1, ep2, ep3))
        val vm = PodcastViewModel(
            podcastRepository = podcastRepository,
            episodeDao = episodeDao,
            downloadManager = downloadManager,
            podcastService = podcastService,
            playbackController = playbackController
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        vm.reorderQueue(fromIndex = 2, toIndex = 0)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            episodeDao.updateQueuePositionsAtomically(listOf(3L, 1L, 2L))
        }
    }

    @Test
    fun playNext_promotesEpisodeToFrontAndPersistsAtomically() = runTest {
        val ep1 = DomainPodcastEpisode(
            id = 1L,
            podcastId = 1L,
            guid = "g-1",
            title = "Ep 1",
            audioUrl = "https://example.com/1.mp3",
            publishDate = 100L,
            isQueued = true,
            queuePosition = 1
        )
        val ep2 = DomainPodcastEpisode(
            id = 2L,
            podcastId = 1L,
            guid = "g-2",
            title = "Ep 2",
            audioUrl = "https://example.com/2.mp3",
            publishDate = 200L,
            isQueued = true,
            queuePosition = 2
        )
        every { podcastRepository.getQueuedEpisodes() } returns flowOf(listOf(ep1, ep2))
        val vm = PodcastViewModel(
            podcastRepository = podcastRepository,
            episodeDao = episodeDao,
            downloadManager = downloadManager,
            podcastService = podcastService,
            playbackController = playbackController
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        val target = vm.uiState.value.queuedEpisodes.last()
        vm.playNext(target)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            episodeDao.updateQueuePositionsAtomically(listOf(2L, 1L))
        }
    }

    @Test
    fun playbackControls_delegateToPodcastPlaybackController() {
        val episode = UiPodcastEpisode(
            id = "42",
            showId = "7",
            showTitle = "Tech Unpacked Weekly",
            showArtworkUrl = null,
            title = "Ep. 42",
            description = "Description",
            publishedDate = "Oct 24, 2026",
            duration = "48:00"
        )

        viewModel.playEpisode(episode)
        viewModel.togglePlayPause()
        viewModel.seekForward()
        viewModel.seekBackward()

        verify(exactly = 1) { playbackController.playEpisode(42L) }
        verify(exactly = 1) { playbackController.togglePlayPause() }
        verify(exactly = 1) { playbackController.skipForward() }
        verify(exactly = 1) { playbackController.skipBackward() }
    }

    @Test
    fun nowPlaying_synchronizesLiveStateFromPodcastPlaybackController() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        val show = Podcast(
            id = 7L,
            title = "Tech Unpacked Weekly",
            feedUrl = "https://example.com/feed.xml",
            imageUrl = "https://example.com/art.png",
            playbackSpeed = 1.4f
        )
        val domainEpisode = DomainPodcastEpisode(
            id = 42L,
            podcastId = 7L,
            guid = "g-42",
            title = "Ep. 42: Local AI",
            audioUrl = "https://example.com/42.mp3",
            duration = 200_000L,
            publishDate = 1_000L
        )

        playbackControllerState.value = PodcastPlaybackControllerState(
            episode = domainEpisode,
            podcast = show,
            isPlaying = true,
            currentPosition = 50_000L,
            duration = 200_000L,
            playbackSpeed = 1.4f
        )
        advanceUntilIdle()

        val nowPlaying = viewModel.uiState.value.nowPlaying
        assertThat(nowPlaying).isNotNull()
        assertThat(nowPlaying?.id).isEqualTo("42")
        assertThat(nowPlaying?.showTitle).isEqualTo("Tech Unpacked Weekly")
        assertThat(nowPlaying?.isPlaying).isTrue()
        assertThat(nowPlaying?.playbackSpeed).isEqualTo(1.4f)
        assertThat(nowPlaying?.progress).isWithin(0.01f).of(0.25f)

        playbackControllerState.value = playbackControllerState.value.copy(isPlaying = false)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.nowPlaying?.isPlaying).isFalse()
    }
}
