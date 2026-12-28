package com.universalmedialibrary.ui.music

import android.content.Context
import com.universalmedialibrary.data.local.dao.AudiobookDao
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.PlaylistDao
import com.universalmedialibrary.data.local.entity.AudiobookEntity
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.services.audiobook.AudioChapter
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.ShakeToExtendController
import com.universalmedialibrary.services.media.SleepTimerManager
import com.universalmedialibrary.services.media.SleepTimerState
import com.universalmedialibrary.services.metadata.EnhancedMetadataService
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import com.universalmedialibrary.services.music.AdvancedPlaybackState
import com.universalmedialibrary.services.music.MusicMetadataService
import com.universalmedialibrary.services.music.PlaylistMode
import com.universalmedialibrary.services.music.TrackInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicPlayerViewModelAudiobookTest {

    companion object {
        private const val BOOK_A_ID = "101"
        private const val BOOK_B_ID = "202"
        private const val BOOK_DURATION_MS = 3_600_000L
        private const val CURRENT_POS_MS = 120_000L
        private const val CUSTOM_BACKWARD_SEC = 15
        private const val CUSTOM_FORWARD_SEC = 45
        private const val EXPECTED_REWIND_POS_MS = 105_000L
        private const val EXPECTED_FORWARD_POS_MS = 165_000L
        private const val BOOK_A_SPEED = 1.5f
        private const val BOOK_B_SPEED = 1.25f
        private const val CHAPTER_1_START_MS = 0L
        private const val CHAPTER_2_START_MS = 600_000L
        private const val CHAPTER_3_START_MS = 1_500_000L
        private const val CHAPTER_DURATION_MS = 600_000L
        private const val MID_CHAPTER_2_POS_MS = 900_000L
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

    private lateinit var currentTrackFlow: MutableStateFlow<TrackInfo?>
    private lateinit var preferencesFlow: MutableStateFlow<AudioPlaybackPreferences>
    private val savedSpeeds = mutableMapOf<String, Float>()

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

        currentTrackFlow = MutableStateFlow(null)
        preferencesFlow = MutableStateFlow(AudioPlaybackPreferences())
        savedSpeeds.clear()

        every { musicPlayerService.playbackState } returns MutableStateFlow(AdvancedPlaybackState())
        every { musicPlayerService.currentTrack } returns currentTrackFlow
        every { musicPlayerService.queue } returns MutableStateFlow(emptyList())
        every { musicPlayerService.playlistMode } returns MutableStateFlow(PlaylistMode.NORMAL)
        every { musicPlayerService.getCurrentPosition() } returns CURRENT_POS_MS
        every { sleepTimerManager.state } returns MutableStateFlow(SleepTimerState())
        every { playlistDao.getAllPlaylistsFlow() } returns flowOf(emptyList())
        every { preferencesStore.preferences } returns preferencesFlow
        every { shakeToExtendController.isAccelerometerAvailable } returns true
        coEvery { mediaRepository.getMediaItemById(any()) } returns null
        coEvery { bookmarkDao.getBookmarksByMediaItem(any()) } returns emptyList()
        coEvery { audiobookDao.getById(any()) } returns null
        coEvery { audiobookDao.getByFilePath(any()) } returns null
        coEvery { preferencesStore.setBookPlaybackSpeed(any(), any()) } answers {
            savedSpeeds[firstArg()] = secondArg()
        }
        coEvery { preferencesStore.getBookPlaybackSpeed(any()) } answers {
            savedSpeeds[firstArg()]
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): MusicPlayerViewModel = MusicPlayerViewModel(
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

    private fun sampleBook(id: String, title: String): TrackInfo = TrackInfo(
        id = id,
        title = title,
        artist = "Brandon Sanderson",
        album = title,
        duration = BOOK_DURATION_MS,
        albumArtUrl = null,
        filePath = "/storage/emulated/0/Audiobooks/$id.m4b"
    )

    @Test
    fun toggleSkipSilence_persistsPreferenceAndCallsExoPlayerService() = runTest {
        val viewModel = createViewModel()
        viewModel.setAudiobookMode(true)
        advanceUntilIdle()

        viewModel.toggleSkipSilence()
        advanceUntilIdle()

        verify { exoPlayerService.setSkipSilence(true) }
        coVerify(exactly = 1) { preferencesStore.setSkipSilence(true) }

        viewModel.toggleSkipSilence()
        advanceUntilIdle()

        verify { exoPlayerService.setSkipSilence(false) }
        coVerify(exactly = 1) { preferencesStore.setSkipSilence(false) }
    }

    @Test
    fun configuredSkipIntervals_updateSeekBackwardAndSeekForwardImmediately() = runTest {
        val viewModel = createViewModel()
        currentTrackFlow.value = sampleBook(BOOK_A_ID, "The Way of Kings")
        viewModel.setAudiobookMode(true)
        advanceUntilIdle()

        viewModel.setSkipBackwardIntervalSec(CUSTOM_BACKWARD_SEC)
        viewModel.setSkipForwardIntervalSec(CUSTOM_FORWARD_SEC)
        advanceUntilIdle()

        coVerify(exactly = 1) { preferencesStore.setSkipBackwardIntervalSec(CUSTOM_BACKWARD_SEC) }
        coVerify(exactly = 1) { preferencesStore.setSkipForwardIntervalSec(CUSTOM_FORWARD_SEC) }

        viewModel.seekBackward()
        verify(exactly = 1) { musicPlayerService.seekTo(EXPECTED_REWIND_POS_MS) }

        viewModel.seekForward()
        verify(exactly = 1) { musicPlayerService.seekTo(EXPECTED_FORWARD_POS_MS) }
    }

    @Test
    fun perBookPlaybackSpeed_restoresBookSpeedAcrossTrackSwitchesAndRestart() = runTest {
        val bookA = sampleBook(BOOK_A_ID, "The Way of Kings")
        val bookB = sampleBook(BOOK_B_ID, "Words of Radiance")

        val viewModel = createViewModel()
        viewModel.setAudiobookMode(true)
        currentTrackFlow.value = bookA
        advanceUntilIdle()

        viewModel.setPlaybackSpeed(BOOK_A_SPEED)
        advanceUntilIdle()
        assertEquals(BOOK_A_SPEED, viewModel.playbackSpeed.value)
        assertTrue(viewModel.hasSavedBookSpeed.value)

        currentTrackFlow.value = bookB
        advanceUntilIdle()
        assertEquals(AudioPlaybackPreferences.DEFAULT_PLAYBACK_SPEED, viewModel.playbackSpeed.value)
        assertFalse(viewModel.hasSavedBookSpeed.value)

        viewModel.setPlaybackSpeed(BOOK_B_SPEED)
        advanceUntilIdle()
        assertEquals(BOOK_B_SPEED, viewModel.playbackSpeed.value)

        // Simulate app restart with a fresh ViewModel instance returning to Book A
        currentTrackFlow.value = bookA
        val restartedViewModel = createViewModel()
        restartedViewModel.setAudiobookMode(true)
        advanceUntilIdle()

        assertEquals(BOOK_A_SPEED, restartedViewModel.playbackSpeed.value)
        assertTrue(restartedViewModel.hasSavedBookSpeed.value)
        verify { exoPlayerService.setPlaybackSpeed(BOOK_A_SPEED) }
    }

    @Test
    fun chapters_loadFromAudiobookDaoAndSupportSelectionAndSkipNavigation() = runTest {
        val chapters = listOf(
            AudioChapter(index = 0, title = "Prologue", startTimeMs = CHAPTER_1_START_MS, durationMs = CHAPTER_DURATION_MS),
            AudioChapter(index = 1, title = "Stormblessed", startTimeMs = CHAPTER_2_START_MS, durationMs = CHAPTER_DURATION_MS),
            AudioChapter(index = 2, title = "Nearer the Flame", startTimeMs = CHAPTER_3_START_MS, durationMs = CHAPTER_DURATION_MS)
        )
        val bookA = sampleBook(BOOK_A_ID, "The Way of Kings")
        coEvery { audiobookDao.getById(BOOK_A_ID) } returns AudiobookEntity(
            id = BOOK_A_ID,
            filePath = bookA.filePath,
            title = bookA.title,
            duration = BOOK_DURATION_MS / 1000L,
            chapterCount = chapters.size,
            chapters = chapters
        )

        val viewModel = createViewModel()
        viewModel.setAudiobookMode(true)
        currentTrackFlow.value = bookA
        advanceUntilIdle()

        assertEquals(chapters, viewModel.chapters.value)
        assertEquals(1, viewModel.getActiveChapterIndex(MID_CHAPTER_2_POS_MS))

        val selectedPos = viewModel.selectChapter(2)
        assertEquals(CHAPTER_3_START_MS, selectedPos)
        verify(exactly = 1) { musicPlayerService.seekTo(CHAPTER_3_START_MS) }

        val prevPos = viewModel.previousChapter(MID_CHAPTER_2_POS_MS)
        assertEquals(CHAPTER_1_START_MS, prevPos)
        verify(exactly = 1) { musicPlayerService.seekTo(CHAPTER_1_START_MS) }

        val nextPos = viewModel.nextChapter(MID_CHAPTER_2_POS_MS)
        assertEquals(CHAPTER_3_START_MS, nextPos)
    }
}
