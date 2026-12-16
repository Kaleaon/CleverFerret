package com.universalmedialibrary.ui.music

import android.content.Context
import com.universalmedialibrary.data.local.dao.AudiobookDao
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.PlaylistDao
import com.universalmedialibrary.data.local.entity.Bookmark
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
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicPlayerViewModelBookmarkTest {

    companion object {
        private const val TRACK_ID = 42L
        private const val TRACK_DURATION_MS = 600_000L
        private const val BOOKMARK_POSITION_MS = 125_000L
        private const val SAVED_BOOKMARK_ID = 7L
        private const val EXTEND_MINUTES = 10
        private const val SHAKE_MINUTES = 15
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
    private lateinit var viewModel: MusicPlayerViewModel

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
        every { musicPlayerService.playbackState } returns MutableStateFlow(AdvancedPlaybackState())
        every { musicPlayerService.currentTrack } returns currentTrackFlow
        every { musicPlayerService.queue } returns MutableStateFlow(emptyList())
        every { musicPlayerService.playlistMode } returns MutableStateFlow(PlaylistMode.NORMAL)
        every { musicPlayerService.getCurrentPosition() } returns BOOKMARK_POSITION_MS
        every { sleepTimerManager.state } returns MutableStateFlow(SleepTimerState())
        every { playlistDao.getAllPlaylistsFlow() } returns flowOf(emptyList())
        every { preferencesStore.preferences } returns flowOf(AudioPlaybackPreferences())
        every { shakeToExtendController.isAccelerometerAvailable } returns true
        coEvery { mediaRepository.getMediaItemById(any()) } returns null
        coEvery { bookmarkDao.getBookmarksByMediaItem(any()) } returns emptyList()
        coEvery { bookmarkDao.insertBookmark(any()) } returns SAVED_BOOKMARK_ID
        coEvery { audiobookDao.getById(any()) } returns null
        coEvery { audiobookDao.getByFilePath(any()) } returns null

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

    private fun sampleTrack(): TrackInfo = TrackInfo(
        id = TRACK_ID.toString(),
        title = "Chapter 1",
        artist = "Narrator",
        album = "Audiobook Title",
        duration = TRACK_DURATION_MS,
        albumArtUrl = null,
        filePath = "/storage/emulated/0/Audiobooks/chapter1.m4b"
    )

    @Test
    fun currentTrackChange_loadsSavedBookmarksForTrack() = runTest {
        val saved = listOf(
            Bookmark(
                bookmarkId = SAVED_BOOKMARK_ID,
                itemId = TRACK_ID,
                title = "Bookmark at 2:05",
                description = "Key quote",
                position = BOOKMARK_POSITION_MS
            )
        )
        coEvery { bookmarkDao.getBookmarksByMediaItem(TRACK_ID) } returns saved

        currentTrackFlow.value = sampleTrack()
        advanceUntilIdle()

        assertEquals(saved, viewModel.bookmarks.value)

        currentTrackFlow.value = null
        advanceUntilIdle()

        assertTrue(viewModel.bookmarks.value.isEmpty())
    }

    @Test
    fun addBookmark_insertsBookmarkWithPositionAndOptionalNoteAndReloadsState() = runTest {
        val insertedSlot = slot<Bookmark>()
        val reloaded = listOf(
            Bookmark(
                bookmarkId = SAVED_BOOKMARK_ID,
                itemId = TRACK_ID,
                title = "Bookmark at 2:05",
                description = "Favorite passage",
                position = BOOKMARK_POSITION_MS
            )
        )
        coEvery { bookmarkDao.getBookmarksByMediaItem(TRACK_ID) } returnsMany listOf(emptyList(), reloaded)

        currentTrackFlow.value = sampleTrack()
        advanceUntilIdle()

        viewModel.addBookmark("  Favorite passage  ")
        advanceUntilIdle()

        coVerify(exactly = 1) { bookmarkDao.insertBookmark(capture(insertedSlot)) }
        assertEquals(TRACK_ID, insertedSlot.captured.itemId)
        assertEquals(BOOKMARK_POSITION_MS, insertedSlot.captured.position)
        assertEquals("Favorite passage", insertedSlot.captured.description)
        assertEquals("Bookmark at 2:05", insertedSlot.captured.title)
        assertEquals(reloaded, viewModel.bookmarks.value)
    }

    @Test
    fun addBookmark_withBlankNoteStoresNullDescription() = runTest {
        val insertedSlot = slot<Bookmark>()
        currentTrackFlow.value = sampleTrack()
        advanceUntilIdle()

        viewModel.addBookmark("   ")
        advanceUntilIdle()

        coVerify(exactly = 1) { bookmarkDao.insertBookmark(capture(insertedSlot)) }
        assertNull(insertedSlot.captured.description)
    }

    @Test
    fun jumpToBookmark_seeksPlaybackToBookmarkPosition() = runTest {
        val bookmark = Bookmark(
            bookmarkId = SAVED_BOOKMARK_ID,
            itemId = TRACK_ID,
            title = "Bookmark at 2:05",
            position = BOOKMARK_POSITION_MS
        )

        viewModel.jumpToBookmark(bookmark)

        verify(exactly = 1) { musicPlayerService.seekTo(BOOKMARK_POSITION_MS) }
    }

    @Test
    fun deleteBookmark_removesFromDaoAndUpdatesState() = runTest {
        val saved = listOf(
            Bookmark(
                bookmarkId = SAVED_BOOKMARK_ID,
                itemId = TRACK_ID,
                title = "Bookmark at 2:05",
                position = BOOKMARK_POSITION_MS
            )
        )
        coEvery { bookmarkDao.getBookmarksByMediaItem(TRACK_ID) } returnsMany listOf(saved, emptyList())

        currentTrackFlow.value = sampleTrack()
        advanceUntilIdle()
        assertEquals(1, viewModel.bookmarks.value.size)

        viewModel.deleteBookmark(SAVED_BOOKMARK_ID)
        advanceUntilIdle()

        coVerify(exactly = 1) { bookmarkDao.deleteBookmark(SAVED_BOOKMARK_ID) }
        assertTrue(viewModel.bookmarks.value.isEmpty())
    }

    @Test
    fun sleepTimerAndShakeControls_delegateToManagerAndPreferencesStore() = runTest {
        viewModel.addSleepTimerMinutes(EXTEND_MINUTES)
        viewModel.setShakeToExtendEnabled(false)
        viewModel.setShakeExtendMinutes(SHAKE_MINUTES)
        advanceUntilIdle()

        verify(exactly = 1) { sleepTimerManager.addTime(EXTEND_MINUTES) }
        coVerify(exactly = 1) { preferencesStore.setShakeToExtendEnabled(false) }
        coVerify(exactly = 1) { preferencesStore.setShakeExtendMinutes(SHAKE_MINUTES) }
        assertTrue(viewModel.isShakeToExtendAvailable)
    }
}
