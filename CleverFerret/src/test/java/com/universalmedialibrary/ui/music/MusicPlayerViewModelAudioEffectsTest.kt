package com.universalmedialibrary.ui.music

import android.content.Context
import com.universalmedialibrary.data.local.dao.AudiobookDao
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.PlaylistDao
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.ShakeToExtendController
import com.universalmedialibrary.services.media.SleepTimerManager
import com.universalmedialibrary.services.media.SleepTimerState
import com.universalmedialibrary.services.metadata.EnhancedMetadataService
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import com.universalmedialibrary.services.music.AdvancedPlaybackState
import com.universalmedialibrary.services.music.AudioEffectsService
import com.universalmedialibrary.services.music.AudioEffectsSnapshot
import com.universalmedialibrary.services.music.EqualizerPreset
import com.universalmedialibrary.services.music.MusicMetadataService
import com.universalmedialibrary.services.music.PlaylistMode
import com.universalmedialibrary.services.music.ReverbPreset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicPlayerViewModelAudioEffectsTest {

    companion object {
        private const val INITIAL_GAIN_MB = 900
        private const val UPDATED_GAIN_MB = 1200
        private const val OVER_LIMIT_GAIN_MB = 2200
    }

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var musicPlayerService: AdvancedMusicPlayerService
    private lateinit var musicMetadataService: MusicMetadataService
    private lateinit var enhancedMetadataService: EnhancedMetadataService
    private lateinit var exoPlayerService: ExoPlayerService
    private lateinit var sleepTimerManager: SleepTimerManager
    private lateinit var playlistDao: PlaylistDao
    private lateinit var mediaRepository: MediaRepository
    private lateinit var bookmarkDao: BookmarkDao
    private lateinit var audiobookDao: AudiobookDao
    private lateinit var preferencesStore: AudioPlaybackPreferencesStore
    private lateinit var shakeToExtendController: ShakeToExtendController

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        context = mockk(relaxed = true)
        musicPlayerService = mockk(relaxed = true)
        musicMetadataService = mockk(relaxed = true)
        enhancedMetadataService = mockk(relaxed = true)
        exoPlayerService = mockk(relaxed = true)
        sleepTimerManager = mockk(relaxed = true)
        playlistDao = mockk(relaxed = true)
        mediaRepository = mockk(relaxed = true)
        bookmarkDao = mockk(relaxed = true)
        audiobookDao = mockk(relaxed = true)
        preferencesStore = mockk(relaxed = true)
        shakeToExtendController = mockk(relaxed = true)

        every { musicPlayerService.playbackState } returns MutableStateFlow(AdvancedPlaybackState())
        every { musicPlayerService.currentTrack } returns MutableStateFlow(null)
        every { musicPlayerService.queue } returns MutableStateFlow(emptyList())
        every { musicPlayerService.playlistMode } returns MutableStateFlow(PlaylistMode.NORMAL)
        every { sleepTimerManager.state } returns MutableStateFlow(SleepTimerState())
        every { playlistDao.getAllPlaylistsFlow() } returns flowOf(emptyList())
        every { preferencesStore.preferences } returns flowOf(AudioPlaybackPreferences())
        coEvery { mediaRepository.getMediaItemById(any()) } returns null
        coEvery { bookmarkDao.getBookmarksByMediaItem(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(snapshot: AudioEffectsSnapshot): MusicPlayerViewModel {
        every { musicPlayerService.getAudioEffectsSnapshot() } returns snapshot
        return MusicPlayerViewModel(
            context = context,
            musicPlayerService = musicPlayerService,
            musicMetadataService = musicMetadataService,
            enhancedMetadataService = enhancedMetadataService,
            exoPlayerService = exoPlayerService,
            sleepTimerManager = sleepTimerManager,
            playlistDao = playlistDao,
            mediaRepository = mediaRepository,
            bookmarkDao = bookmarkDao,
            audiobookDao = audiobookDao,
            audioPlaybackPreferencesStore = preferencesStore,
            shakeToExtendController = shakeToExtendController
        )
    }

    @Test
    fun init_hydratesEqualizerAndVoiceBoostFromSnapshot() {
        val viewModel = createViewModel(
            AudioEffectsSnapshot(
                eqPreset = EqualizerPreset.VOCAL,
                bassBoostStrength = 0,
                reverbEnabled = false,
                reverbPreset = ReverbPreset.SMALL_ROOM,
                replayGainEnabled = true,
                replayGainPreamp = 0,
                voiceBoostEnabled = true,
                voiceBoostGainMb = INITIAL_GAIN_MB
            )
        )

        assertEquals(EqualizerPreset.VOCAL.displayName, viewModel.equalizerPreset.value)
        assertTrue(viewModel.voiceBoostEnabled.value)
        assertEquals(INITIAL_GAIN_MB, viewModel.voiceBoostGainMb.value)
    }

    @Test
    fun setEqualizerPreset_mapsNameAndDelegatesToMusicPlayerService() {
        val viewModel = createViewModel(defaultSnapshot())

        viewModel.setEqualizerPreset("Vocal")

        assertEquals(EqualizerPreset.VOCAL.displayName, viewModel.equalizerPreset.value)
        verify(exactly = 1) { musicPlayerService.setEqualizerPreset(EqualizerPreset.VOCAL.ordinal) }

        viewModel.setEqualizerPreset("BASS_BOOST")

        assertEquals(EqualizerPreset.BASS_BOOST.displayName, viewModel.equalizerPreset.value)
        verify(exactly = 1) { musicPlayerService.setEqualizerPreset(EqualizerPreset.BASS_BOOST.ordinal) }

        viewModel.setEqualizerPreset("UnknownPreset")

        assertEquals(EqualizerPreset.FLAT.displayName, viewModel.equalizerPreset.value)
        verify(exactly = 1) { musicPlayerService.setEqualizerPreset(EqualizerPreset.FLAT.ordinal) }
    }

    @Test
    fun setVoiceBoostEnabledAndGain_updatesStateAndDelegatesToMusicPlayerService() {
        val viewModel = createViewModel(defaultSnapshot())
        assertFalse(viewModel.voiceBoostEnabled.value)
        assertEquals(AudioEffectsService.DEFAULT_VOICE_BOOST_GAIN_MB, viewModel.voiceBoostGainMb.value)

        viewModel.setVoiceBoostEnabled(true)

        assertTrue(viewModel.voiceBoostEnabled.value)
        verify(exactly = 1) {
            musicPlayerService.setVoiceBoost(true, AudioEffectsService.DEFAULT_VOICE_BOOST_GAIN_MB)
        }

        viewModel.setVoiceBoostGainMb(UPDATED_GAIN_MB)

        assertEquals(UPDATED_GAIN_MB, viewModel.voiceBoostGainMb.value)
        verify(exactly = 1) {
            musicPlayerService.setVoiceBoost(true, UPDATED_GAIN_MB)
        }

        viewModel.setVoiceBoostGainMb(OVER_LIMIT_GAIN_MB)

        assertEquals(AudioEffectsService.MAX_VOICE_BOOST_GAIN_MB, viewModel.voiceBoostGainMb.value)
        verify(exactly = 1) {
            musicPlayerService.setVoiceBoost(true, AudioEffectsService.MAX_VOICE_BOOST_GAIN_MB)
        }
    }

    private fun defaultSnapshot(): AudioEffectsSnapshot = AudioEffectsSnapshot(
        eqPreset = EqualizerPreset.FLAT,
        bassBoostStrength = 0,
        reverbEnabled = false,
        reverbPreset = ReverbPreset.SMALL_ROOM,
        replayGainEnabled = true,
        replayGainPreamp = 0
    )
}
