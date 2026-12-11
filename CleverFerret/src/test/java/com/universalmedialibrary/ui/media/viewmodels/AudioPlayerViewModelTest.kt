package com.universalmedialibrary.ui.media.viewmodels

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.AudiobookRepository
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.SleepTimerManager
import com.universalmedialibrary.services.media.SleepTimerState
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import com.universalmedialibrary.services.music.AdvancedPlaybackState
import com.universalmedialibrary.services.music.TrackInfo
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.MockKAnnotations
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val context: Context = mockk(relaxed = true)
    private val musicPlayerService: AdvancedMusicPlayerService = mockk(relaxed = true)
    private val sleepTimerManager: SleepTimerManager = mockk(relaxed = true)
    private val musicRepository: MusicRepository = mockk(relaxed = true)
    private val audiobookRepository: AudiobookRepository = mockk(relaxed = true)
    private val podcastRepository: PodcastRepository = mockk(relaxed = true)
    private val exoPlayerService: ExoPlayerService = mockk(relaxed = true)
    private val preferencesStore: AudioPlaybackPreferencesStore = mockk(relaxed = true)

    private val currentTrackFlow = MutableStateFlow<TrackInfo?>(null)
    private val playbackStateFlow = MutableStateFlow(AdvancedPlaybackState())
    private val queueFlow = MutableStateFlow<List<TrackInfo>>(emptyList())
    private val sleepTimerStateFlow = MutableStateFlow(SleepTimerState())
    private val preferencesFlow = MutableStateFlow(AudioPlaybackPreferences())

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)

        every { musicPlayerService.currentTrack } returns currentTrackFlow
        every { musicPlayerService.playbackState } returns playbackStateFlow
        every { musicPlayerService.queue } returns queueFlow
        every { sleepTimerManager.state } returns sleepTimerStateFlow
        every { preferencesStore.preferences } returns preferencesFlow
    }

    private fun createViewModel(
        prefsStore: AudioPlaybackPreferencesStore? = preferencesStore,
        exoService: ExoPlayerService? = exoPlayerService
    ): AudioPlayerViewModel {
        return AudioPlayerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("playerType" to "podcast")),
            context = context,
            musicPlayerService = musicPlayerService,
            sleepTimerManager = sleepTimerManager,
            musicRepository = musicRepository,
            audiobookRepository = audiobookRepository,
            podcastRepository = podcastRepository,
            exoPlayerService = exoService,
            preferencesStore = prefsStore
        )
    }

    @Test
    fun skipSilence_propagatesPreferenceUpdatesToUiStateAndExoPlayer() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isFalse()
        verify(atLeast = 1) { exoPlayerService.setSkipSilence(false) }

        preferencesFlow.value = AudioPlaybackPreferences(skipSilence = true)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isTrue()
        verify(atLeast = 1) { exoPlayerService.setSkipSilence(true) }

        preferencesFlow.value = AudioPlaybackPreferences(skipSilence = false)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isFalse()
    }

    @Test
    fun toggleSkipSilence_updatesStateExoPlayerAndPersistsPreference() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isFalse()

        viewModel.toggleSkipSilence()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isTrue()
        verify(atLeast = 1) { exoPlayerService.setSkipSilence(true) }
        coVerify(exactly = 1) { preferencesStore.setSkipSilence(true) }

        viewModel.toggleSkipSilence()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isFalse()
        verify(atLeast = 1) { exoPlayerService.setSkipSilence(false) }
        coVerify(exactly = 1) { preferencesStore.setSkipSilence(false) }
    }

    @Test
    fun nullPreferencesStore_defaultsSkipSilenceToFalseAndTogglesSafely() = runTest {
        val viewModel = createViewModel(prefsStore = null)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isFalse()

        viewModel.toggleSkipSilence()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.skipSilenceEnabled).isTrue()
        verify(exactly = 1) { exoPlayerService.setSkipSilence(true) }
    }
}
