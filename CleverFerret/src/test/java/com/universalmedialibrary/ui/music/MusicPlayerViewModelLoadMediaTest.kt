package com.universalmedialibrary.ui.music

import android.content.Context
import com.universalmedialibrary.data.local.dao.AudiobookDao
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.PlaylistDao
import com.universalmedialibrary.data.local.entity.MediaItem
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
import com.universalmedialibrary.services.music.MusicMetadataService
import com.universalmedialibrary.services.music.PlaylistMode
import com.universalmedialibrary.services.music.TrackInfo
import io.mockk.clearMocks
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
class MusicPlayerViewModelLoadMediaTest {

    companion object {
        private const val TRACK_ID = 42L
        private const val TRACK_ID_STR = "42"
        private const val MISSING_ID = 999L
        private const val MISSING_ID_STR = "999"
        private const val LIBRARY_ID = 1L
        private const val FILE_SIZE_BYTES = 1024L
        private const val TRACK_DURATION_MS = 180_000L
    }

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var musicPlayerService: AdvancedMusicPlayerService
    private lateinit var mediaRepository: MediaRepository
    private lateinit var currentTrackFlow: MutableStateFlow<TrackInfo?>
    private lateinit var viewModel: MusicPlayerViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        val context: Context = mockk(relaxed = true)
        musicPlayerService = mockk(relaxed = true)
        val musicMetadataService: MusicMetadataService = mockk(relaxed = true)
        val enhancedMetadataService: EnhancedMetadataService = mockk(relaxed = true)
        val exoPlayerService: ExoPlayerService = mockk(relaxed = true)
        val sleepTimerManager: SleepTimerManager = mockk(relaxed = true)
        val playlistDao: PlaylistDao = mockk(relaxed = true)
        mediaRepository = mockk(relaxed = true)
        val bookmarkDao: BookmarkDao = mockk(relaxed = true)
        val audiobookDao: AudiobookDao = mockk(relaxed = true)
        val preferencesStore: AudioPlaybackPreferencesStore = mockk(relaxed = true)
        val shakeToExtendController: ShakeToExtendController = mockk(relaxed = true)

        currentTrackFlow = MutableStateFlow(null)
        every { musicPlayerService.playbackState } returns MutableStateFlow(AdvancedPlaybackState())
        every { musicPlayerService.currentTrack } returns currentTrackFlow
        every { musicPlayerService.queue } returns MutableStateFlow(emptyList())
        every { musicPlayerService.playlistMode } returns MutableStateFlow(PlaylistMode.NORMAL)
        every { sleepTimerManager.state } returns MutableStateFlow(SleepTimerState())
        every { playlistDao.getAllPlaylistsFlow() } returns flowOf(emptyList())
        every { preferencesStore.preferences } returns MutableStateFlow(AudioPlaybackPreferences())

        viewModel = MusicPlayerViewModel(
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

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loadAndPlayMediaById loads Room item and starts playback`() = runTest {
        val mediaItem = MediaItem(
            itemId = TRACK_ID,
            libraryId = LIBRARY_ID,
            filePath = "/audio/track.mp3",
            fileName = "track.mp3",
            fileExtension = "mp3",
            fileSize = FILE_SIZE_BYTES,
            mediaType = "MUSIC_TRACK"
        )
        coEvery { mediaRepository.getMediaItemById(TRACK_ID) } returns mediaItem

        viewModel.loadAndPlayMediaById(TRACK_ID_STR)
        advanceUntilIdle()

        coVerify(exactly = 1) { mediaRepository.getMediaItemById(TRACK_ID) }
        coVerify(exactly = 1) { musicPlayerService.playTrack(mediaItem) }
    }

    @Test
    fun `loadAndPlayMediaById ignores non-numeric mediaId safely`() = runTest {
        viewModel.loadAndPlayMediaById("not-a-number")
        advanceUntilIdle()

        coVerify(exactly = 0) { mediaRepository.getMediaItemById(any()) }
        coVerify(exactly = 0) { musicPlayerService.playTrack(any()) }
    }

    @Test
    fun `loadAndPlayMediaById skips reload when track is already playing`() = runTest {
        currentTrackFlow.value = TrackInfo(
            id = TRACK_ID_STR,
            title = "Track",
            artist = "Artist",
            album = "Album",
            duration = TRACK_DURATION_MS,
            albumArtUrl = null,
            filePath = "/audio/track.mp3"
        )
        advanceUntilIdle()
        clearMocks(mediaRepository, musicPlayerService, answers = false)

        viewModel.loadAndPlayMediaById(TRACK_ID_STR)
        advanceUntilIdle()

        coVerify(exactly = 0) { mediaRepository.getMediaItemById(any()) }
        coVerify(exactly = 0) { musicPlayerService.playTrack(any()) }
    }

    @Test
    fun `loadAndPlayMediaById does not start playback when item is missing`() = runTest {
        coEvery { mediaRepository.getMediaItemById(MISSING_ID) } returns null

        viewModel.loadAndPlayMediaById(MISSING_ID_STR)
        advanceUntilIdle()

        coVerify(exactly = 1) { mediaRepository.getMediaItemById(MISSING_ID) }
        coVerify(exactly = 0) { musicPlayerService.playTrack(any()) }
    }
}
