package com.universalmedialibrary.ui.podcast

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import io.mockk.MockKAnnotations
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class PodcastDetailViewModelTest {

    companion object {
        private const val PODCAST_ID = 15L
        private const val SPEED_1_5X = 1.5f
        private const val SKIP_INTRO_45 = 45
        private const val SKIP_OUTRO_30 = 30
        private const val KEEP_FIVE = 5
        private const val INVALID_SPEED = 4.0f
    }

    @MockK
    lateinit var repository: PodcastRepository

    @MockK
    lateinit var downloadManager: PodcastDownloadManager

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        Dispatchers.setMain(dispatcher)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(
            Podcast(
                id = PODCAST_ID,
                title = "News Briefing",
                feedUrl = "https://example.com/feed.xml"
            )
        )
        every { repository.getEpisodesByPodcast(PODCAST_ID) } returns flowOf(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `openSettingsSheet and dismissSettingsSheet toggle sheet visibility`() = runTest {
        val viewModel = PodcastDetailViewModel(
            repository = repository,
            downloadManager = downloadManager,
            savedStateHandle = SavedStateHandle(mapOf("podcastId" to PODCAST_ID))
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.showSettingsSheet).isFalse()

        viewModel.openSettingsSheet()
        assertThat(viewModel.uiState.value.showSettingsSheet).isTrue()

        viewModel.dismissSettingsSheet()
        assertThat(viewModel.uiState.value.showSettingsSheet).isFalse()
    }

    @Test
    fun `saveShowSettings rejects invalid settings without calling repository`() = runTest {
        val viewModel = PodcastDetailViewModel(
            repository = repository,
            downloadManager = downloadManager,
            savedStateHandle = SavedStateHandle(mapOf("podcastId" to PODCAST_ID))
        )
        advanceUntilIdle()
        viewModel.openSettingsSheet()

        viewModel.saveShowSettings(PodcastShowSettings(playbackSpeed = INVALID_SPEED))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.showSettingsSheet).isTrue()
        assertThat(viewModel.uiState.value.settingsError).isNotNull()
        coVerify(exactly = 0) { repository.updateShowSettings(any(), any()) }
    }

    @Test
    fun `saveShowSettings persists valid settings and dismisses sheet`() = runTest {
        val viewModel = PodcastDetailViewModel(
            repository = repository,
            downloadManager = downloadManager,
            savedStateHandle = SavedStateHandle(mapOf("podcastId" to PODCAST_ID))
        )
        advanceUntilIdle()
        viewModel.openSettingsSheet()

        val settings = PodcastShowSettings(
            playbackSpeed = SPEED_1_5X,
            skipIntro = SKIP_INTRO_45,
            skipOutro = SKIP_OUTRO_30,
            autoDownload = true,
            downloadWifiOnly = true,
            keepEpisodes = KEEP_FIVE,
            autoDelete = true
        )
        viewModel.saveShowSettings(settings)
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.updateShowSettings(PODCAST_ID, settings) }
        assertThat(viewModel.uiState.value.showSettingsSheet).isFalse()
        assertThat(viewModel.uiState.value.settingsError).isNull()
    }

    @Test
    fun `playEpisode delegates episode id to PodcastPlaybackController`() = runTest {
        val playbackController = io.mockk.mockk<com.universalmedialibrary.services.podcast.PodcastPlaybackController>(
            relaxed = true
        )
        val viewModel = PodcastDetailViewModel(
            repository = repository,
            downloadManager = downloadManager,
            playbackController = playbackController,
            savedStateHandle = SavedStateHandle(mapOf("podcastId" to PODCAST_ID))
        )
        advanceUntilIdle()

        val episode = com.universalmedialibrary.services.podcast.PodcastEpisode(
            id = 99L,
            podcastId = PODCAST_ID,
            guid = "ep-99",
            title = "Episode 99",
            audioUrl = "https://example.com/ep99.mp3",
            publishDate = 0L
        )
        viewModel.playEpisode(episode)

        io.mockk.verify(exactly = 1) { playbackController.playEpisode(99L) }
    }
}
