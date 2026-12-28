package com.universalmedialibrary.services.podcast

import android.net.Uri
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastPlaybackControllerTest {

    companion object {
        private const val PODCAST_ID = 7L
        private const val EPISODE_ID = 42L
        private const val SHOW_SPEED_1_4X = 1.4f
        private const val SKIP_INTRO_30_SEC = 30
        private const val SKIP_INTRO_30_MS = 30_000L
        private const val SKIP_OUTRO_20_SEC = 20
        private const val DURATION_300K = 300_000L
        private const val RESUME_POS_90K = 90_000L
        private const val POLL_POS_36K = 36_000L
        private const val OUTRO_POS_285K = 285_000L
        private const val POLL_ADVANCE_MS = 1_500L
    }

    @MockK
    lateinit var repository: PodcastRepository

    @MockK
    lateinit var audioPlaybackManager: AudioPlaybackManager

    @MockK
    lateinit var downloadManager: PodcastDownloadManager

    @MockK
    lateinit var preferencesStore: AudioPlaybackPreferencesStore

    @MockK
    lateinit var advancedPlayerService: AdvancedPodcastPlayerService

    private lateinit var exoPlayer: ExoPlayer
    private val playbackStateFlow = MutableStateFlow(AudioPlaybackManager.AudioState())
    private val preferencesFlow = MutableStateFlow(AudioPlaybackPreferences())
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        exoPlayer = mockk(relaxed = true)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val uriString = firstArg<String>()
            val uri = mockk<Uri>()
            every { uri.toString() } returns uriString
            uri
        }
        Dispatchers.setMain(dispatcher)

        playbackStateFlow.value = AudioPlaybackManager.AudioState()
        every { audioPlaybackManager.state } returns playbackStateFlow
        every { audioPlaybackManager.exoPlayer } returns exoPlayer
        every { preferencesStore.preferences } returns preferencesFlow
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
    }

    private fun createController(
        scope: CoroutineScope,
        pollIntervalMs: Long = PodcastPlaybackController.DISABLE_POSITION_POLLING_MS
    ): PodcastPlaybackController = PodcastPlaybackController(
        repository = repository,
        audioPlaybackManager = audioPlaybackManager,
        downloadManager = downloadManager,
        preferencesStore = preferencesStore,
        advancedPlayerService = advancedPlayerService,
        config = PodcastPlaybackController.PlaybackControllerConfig(
            scope = scope,
            positionPollIntervalMs = pollIntervalMs
        )
    )

    @Test
    fun `playEpisode verifies checksum, applies show speed, and skips intro on unplayed episode`() = runTest(dispatcher) {
        val podcast = Podcast(
            id = PODCAST_ID,
            title = "Tech Unpacked Weekly",
            feedUrl = "https://example.com/feed.xml",
            playbackSpeed = SHOW_SPEED_1_4X,
            skipIntro = SKIP_INTRO_30_SEC,
            skipOutro = SKIP_OUTRO_20_SEC
        )
        val episode = PodcastEpisode(
            id = EPISODE_ID,
            podcastId = PODCAST_ID,
            guid = "ep-42",
            title = "Ep. 42",
            audioUrl = "https://example.com/ep42.mp3",
            duration = DURATION_300K,
            publishDate = 0L,
            downloaded = true,
            localFilePath = "/storage/ep42.mp3"
        )
        every { repository.getEpisodeById(EPISODE_ID) } returns flowOf(episode)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(podcast)
        coEvery { downloadManager.verifyEpisodeChecksum(EPISODE_ID) } returns true

        val controller = createController(backgroundScope)
        controller.playEpisode(EPISODE_ID)
        runCurrent()

        val uriSlot = slot<Uri>()
        coVerify { downloadManager.verifyEpisodeChecksum(EPISODE_ID) }
        verify { audioPlaybackManager.loadSingle(capture(uriSlot), any(), playWhenReady = true) }
        assertThat(uriSlot.captured.toString()).isEqualTo("/storage/ep42.mp3")
        verify { audioPlaybackManager.setPlaybackSpeed(SHOW_SPEED_1_4X) }
        verify { exoPlayer.seekTo(SKIP_INTRO_30_MS) }
        coVerify { repository.updatePlayPosition(EPISODE_ID, SKIP_INTRO_30_MS) }
        assertThat(controller.state.value.isPlaying).isTrue()
        assertThat(controller.state.value.playbackSpeed).isEqualTo(SHOW_SPEED_1_4X)
        assertThat(controller.state.value.currentPosition).isEqualTo(SKIP_INTRO_30_MS)
    }

    @Test
    fun `playEpisode falls back to remote audioUrl when downloaded checksum fails`() = runTest(dispatcher) {
        val episode = PodcastEpisode(
            id = EPISODE_ID,
            podcastId = PODCAST_ID,
            guid = "ep-42",
            title = "Ep. 42",
            audioUrl = "https://example.com/ep42.mp3",
            duration = DURATION_300K,
            publishDate = 0L,
            downloaded = true,
            localFilePath = "/storage/corrupt.mp3"
        )
        every { repository.getEpisodeById(EPISODE_ID) } returns flowOf(episode)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(null)
        coEvery { downloadManager.verifyEpisodeChecksum(EPISODE_ID) } returns false

        val controller = createController(backgroundScope)
        controller.playEpisode(EPISODE_ID)
        runCurrent()

        val uriSlot = slot<Uri>()
        verify { audioPlaybackManager.loadSingle(capture(uriSlot), any(), playWhenReady = true) }
        assertThat(uriSlot.captured.toString()).isEqualTo("https://example.com/ep42.mp3")
    }

    @Test
    fun `loadEpisode for already active playing episode preserves playback without restarting`() = runTest(dispatcher) {
        val podcast = Podcast(
            id = PODCAST_ID,
            title = "Tech Unpacked Weekly",
            feedUrl = "https://example.com/feed.xml",
            playbackSpeed = SHOW_SPEED_1_4X
        )
        val episode = PodcastEpisode(
            id = EPISODE_ID,
            podcastId = PODCAST_ID,
            guid = "ep-42",
            title = "Ep. 42",
            audioUrl = "https://example.com/ep42.mp3",
            duration = DURATION_300K,
            publishDate = 0L,
            playPosition = RESUME_POS_90K
        )
        every { repository.getEpisodeById(EPISODE_ID) } returns flowOf(episode)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(podcast)

        val controller = createController(backgroundScope)
        controller.playEpisode(EPISODE_ID)
        runCurrent()

        controller.loadEpisode(EPISODE_ID)
        runCurrent()

        verify(exactly = 1) { audioPlaybackManager.loadSingle(any<Uri>(), any(), playWhenReady = true) }
        assertThat(controller.state.value.isPlaying).isTrue()
        assertThat(controller.state.value.currentPosition).isEqualTo(RESUME_POS_90K)
    }

    @Test
    fun `outro skip pauses playback and marks episode played when threshold is reached`() = runTest(dispatcher) {
        val podcast = Podcast(
            id = PODCAST_ID,
            title = "Daily Brief",
            feedUrl = "https://example.com/brief.xml",
            skipIntro = SKIP_INTRO_30_SEC,
            skipOutro = SKIP_OUTRO_20_SEC
        )
        val episode = PodcastEpisode(
            id = EPISODE_ID,
            podcastId = PODCAST_ID,
            guid = "ep-42",
            title = "Outro Episode",
            audioUrl = "https://example.com/ep42.mp3",
            duration = DURATION_300K,
            publishDate = 0L
        )
        every { repository.getEpisodeById(EPISODE_ID) } returns flowOf(episode)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(podcast)

        val controller = createController(backgroundScope)
        controller.playEpisode(EPISODE_ID)
        runCurrent()

        every { exoPlayer.currentPosition } returns OUTRO_POS_285K
        playbackStateFlow.value = AudioPlaybackManager.AudioState(
            isPlaying = true,
            duration = DURATION_300K
        )
        runCurrent()

        verify { exoPlayer.pause() }
        coVerify(exactly = 1) { repository.markEpisodeAsPlayed(EPISODE_ID) }
        coVerify { repository.updatePlayPosition(EPISODE_ID, DURATION_300K) }
        assertThat(controller.state.value.isPlaying).isFalse()
    }

    @Test
    fun `periodic polling persists updated play position once persistence threshold is reached`() = runTest(dispatcher) {
        val podcast = Podcast(
            id = PODCAST_ID,
            title = "Daily Brief",
            feedUrl = "https://example.com/brief.xml",
            skipIntro = SKIP_INTRO_30_SEC
        )
        val episode = PodcastEpisode(
            id = EPISODE_ID,
            podcastId = PODCAST_ID,
            guid = "ep-42",
            title = "Periodic Persist",
            audioUrl = "https://example.com/ep42.mp3",
            duration = DURATION_300K,
            publishDate = 0L
        )
        every { repository.getEpisodeById(EPISODE_ID) } returns flowOf(episode)
        every { repository.getPodcastById(PODCAST_ID) } returns flowOf(podcast)
        every { exoPlayer.currentPosition } returns POLL_POS_36K

        val controller = createController(
            scope = backgroundScope,
            pollIntervalMs = PodcastPlaybackController.DEFAULT_POSITION_POLL_INTERVAL_MS
        )
        controller.playEpisode(EPISODE_ID)
        runCurrent()

        advanceTimeBy(POLL_ADVANCE_MS)
        runCurrent()

        coVerify { repository.updatePlayPosition(EPISODE_ID, POLL_POS_36K) }
        assertThat(controller.state.value.currentPosition).isEqualTo(POLL_POS_36K)
    }
}
