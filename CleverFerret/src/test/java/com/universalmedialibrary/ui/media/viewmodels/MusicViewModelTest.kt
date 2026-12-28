package com.universalmedialibrary.ui.media.viewmodels

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.Playlist
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import com.universalmedialibrary.services.playlist.MusicPlaylistManager
import com.universalmedialibrary.services.playlist.PlaylistOverview
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var musicRepository: MusicRepository
    private lateinit var musicPlayerService: AdvancedMusicPlayerService
    private lateinit var playlistManager: MusicPlaylistManager
    private lateinit var playlistsFlow: MutableStateFlow<List<PlaylistOverview>>

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = mockk(relaxed = true)
        musicRepository = mockk(relaxed = true)
        musicPlayerService = mockk(relaxed = true)
        playlistManager = mockk(relaxed = true)
        playlistsFlow = MutableStateFlow(emptyList())

        every { musicRepository.tracks } returns MutableStateFlow(emptyList())
        every { musicRepository.albums } returns MutableStateFlow(emptyList())
        every { musicRepository.artists } returns MutableStateFlow(emptyList())
        every { musicRepository.genres } returns MutableStateFlow(emptyList())
        every { musicPlayerService.currentTrack } returns MutableStateFlow(null)
        every { playlistManager.getPlaylistOverviews() } returns playlistsFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): MusicViewModel = MusicViewModel(
        context = context,
        musicRepository = musicRepository,
        musicPlayerService = musicPlayerService,
        playlistManager = playlistManager
    )

    @Test
    fun `createPlaylist delegates trimmed name to MusicPlaylistManager and updates observed playlists`() = runTest {
        coEvery { playlistManager.createPlaylist(name = "Road Trip", description = null, isPublic = false) } coAnswers {
            playlistsFlow.value = listOf(
                PlaylistOverview(
                    playlist = Playlist(playlistId = 42L, name = "Road Trip"),
                    trackCount = 0
                )
            )
            42L
        }

        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.createPlaylist("  Road Trip  ")
        advanceUntilIdle()

        coVerify(exactly = 1) {
            playlistManager.createPlaylist(name = "Road Trip", description = null, isPublic = false)
        }
        assertThat(viewModel.uiState.value.playlists).hasSize(1)
        assertThat(viewModel.uiState.value.playlists.first().name).isEqualTo("Road Trip")
        assertThat(viewModel.uiState.value.playlists.first().id).isEqualTo("playlist_42")
    }

    @Test
    fun `createPlaylist ignores blank names`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.createPlaylist("   ")
        advanceUntilIdle()

        coVerify(exactly = 0) { playlistManager.createPlaylist(any(), any(), any()) }
        assertThat(viewModel.uiState.value.playlists).isEmpty()
    }
}
