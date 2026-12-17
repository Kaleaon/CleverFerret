package com.universalmedialibrary.services.auto

import android.content.Context
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.exoplayer.ExoPlayerState
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class AutoMediaBrowserServiceTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var exoPlayerService: ExoPlayerService
    private lateinit var musicPlayerService: AdvancedMusicPlayerService
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var playerStateFlow: MutableStateFlow<ExoPlayerState>

    private var libraryId: Long = 0L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        mediaItemDao = database.mediaItemDao()

        playerStateFlow = MutableStateFlow(ExoPlayerState())
        exoPlayerService = mockk(relaxed = true)
        every { exoPlayerService.playerState } returns playerStateFlow
        every { exoPlayerService.getCurrentPosition() } returns 1234L

        musicPlayerService = mockk(relaxed = true)
        mediaSession = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun ensureLibrary(): Long {
        if (libraryId == 0L) {
            libraryId = database.libraryDao().insertLibrary(
                Library(name = "Car Library", type = "GENERAL", path = "/storage/media")
            )
        }
        return libraryId
    }

    private fun createService(
        testScope: TestScope,
        dao: MediaItemDao = mediaItemDao
    ): AutoMediaBrowserService {
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val service = Robolectric.buildService(AutoMediaBrowserService::class.java).get()
        service.mediaItemDao = dao
        service.exoPlayerService = exoPlayerService
        service.musicPlayerService = musicPlayerService
        service.mediaSession = mediaSession
        service.ioDispatcher = dispatcher
        service.serviceScope = CoroutineScope(dispatcher)
        return service
    }

    private fun loadChildren(
        service: AutoMediaBrowserService,
        parentId: String,
        testScope: TestScope
    ): List<MediaBrowserCompat.MediaItem> {
        val resultMock = mockk<MediaBrowserServiceCompat.Result<MutableList<MediaBrowserCompat.MediaItem>>>(relaxed = true)
        val resultSlot = slot<MutableList<MediaBrowserCompat.MediaItem>>()
        every { resultMock.detach() } just runs
        every { resultMock.sendResult(capture(resultSlot)) } just runs

        service.onLoadChildren(parentId, resultMock)
        testScope.advanceUntilIdle()

        verify(exactly = 1) { resultMock.detach() }
        verify(exactly = 1) { resultMock.sendResult(any()) }
        return resultSlot.captured
    }

    @Suppress("LongParameterList")
    private fun mediaItem(
        id: Long,
        libId: Long,
        path: String,
        mediaType: String,
        isAvailable: Boolean = true,
        isFavorite: Boolean = false,
        lastPlayed: Long = 0L,
        dateAdded: Long = 100L
    ): MediaItem {
        val name = path.substringAfterLast('/')
        return MediaItem(
            itemId = id,
            libraryId = libId,
            filePath = path,
            fileName = name,
            fileExtension = name.substringAfterLast('.', ""),
            mediaType = mediaType,
            isAvailable = isAvailable,
            isFavorite = isFavorite,
            lastPlayed = lastPlayed,
            dateAdded = dateAdded
        )
    }

    @Test
    fun `category tabs return typed audio items regardless of filename or path keywords`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItems(
            listOf(
                mediaItem(1L, libId, "/storage/tracks/midnight_drive.mp3", "MUSIC_TRACK", dateAdded = 100L),
                mediaItem(2L, libId, "/storage/tracks/ambient_rain.flac", "AUDIO", dateAdded = 200L),
                mediaItem(3L, libId, "/storage/tracks/synth_wave.ogg", "MUSIC", dateAdded = 300L),
                mediaItem(4L, libId, "/storage/tracks/offline_song.mp3", "MUSIC_TRACK", isAvailable = false, dateAdded = 400L),
                mediaItem(5L, libId, "/storage/spoken/dune_chapter1.m4b", "AUDIOBOOK", dateAdded = 500L),
                mediaItem(6L, libId, "/storage/episodes/ep42_tech_talk.mp3", "PODCAST", dateAdded = 600L),
                mediaItem(7L, libId, "/storage/reading/audio_engineering_guide.epub", "BOOK", dateAdded = 700L)
            )
        )

        val service = createService(this)

        val musicItems = loadChildren(service, AutoMediaBrowserService.MEDIA_ID_MUSIC, this)
        assertThat(musicItems.map { it.mediaId }).containsExactly("item_3", "item_2", "item_1").inOrder()
        assertThat(musicItems.all { it.isPlayable }).isTrue()

        val audiobookItems = loadChildren(service, AutoMediaBrowserService.MEDIA_ID_AUDIOBOOKS, this)
        assertThat(audiobookItems.map { it.mediaId }).containsExactly("item_5")
        assertThat(audiobookItems.first().description.title.toString()).isEqualTo("dune_chapter1")

        val podcastItems = loadChildren(service, AutoMediaBrowserService.MEDIA_ID_PODCASTS, this)
        assertThat(podcastItems.map { it.mediaId }).containsExactly("item_6")
    }

    @Test
    fun `recently played and favorites exclude non-audio items and respect ordering`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItems(
            listOf(
                mediaItem(10L, libId, "/media/book.epub", "BOOK", isFavorite = true, lastPlayed = 9000L, dateAdded = 9000L),
                mediaItem(11L, libId, "/media/comic.cbz", "COMIC", isFavorite = true, lastPlayed = 8500L, dateAdded = 8500L),
                mediaItem(12L, libId, "/media/manual.pdf", "PDF", isFavorite = true, lastPlayed = 8000L, dateAdded = 8000L),
                mediaItem(
                    13L,
                    libId,
                    "/media/track_older_play.mp3",
                    "MUSIC_TRACK",
                    isFavorite = true,
                    lastPlayed = 2000L,
                    dateAdded = 5000L
                ),
                mediaItem(14L, libId, "/media/track_newest_play.m4b", "AUDIOBOOK", lastPlayed = 7000L, dateAdded = 1000L),
                mediaItem(
                    15L,
                    libId,
                    "/media/podcast_never_played.mp3",
                    "PODCAST",
                    isFavorite = true,
                    lastPlayed = 0L,
                    dateAdded = 6000L
                ),
                mediaItem(
                    16L,
                    libId,
                    "/media/unavailable_fav.mp3",
                    "AUDIO",
                    isAvailable = false,
                    isFavorite = true,
                    lastPlayed = 9999L,
                    dateAdded = 9999L
                )
            )
        )

        val service = createService(this)

        val recentItems = loadChildren(service, AutoMediaBrowserService.MEDIA_ID_RECENT, this)
        assertThat(recentItems.map { it.mediaId }).containsExactly("item_14", "item_13", "item_15").inOrder()

        val favoriteItems = loadChildren(service, AutoMediaBrowserService.MEDIA_ID_FAVORITES, this)
        assertThat(favoriteItems.map { it.mediaId }).containsExactly("item_15", "item_13").inOrder()
    }

    @Test
    fun `createPlayableMediaItem returns null for non-audio and unavailable items`() = runTest {
        val service = createService(this)

        val book = MediaItem(itemId = 1L, filePath = "/b.epub", fileName = "b.epub", mediaType = "BOOK", isAvailable = true)
        val unavailableAudio = MediaItem(
            itemId = 2L,
            filePath = "/a.mp3",
            fileName = "a.mp3",
            mediaType = "AUDIO",
            isAvailable = false
        )
        val availablePodcast = MediaItem(
            itemId = 3L,
            filePath = "/p.mp3",
            fileName = "episode.mp3",
            mediaType = "PODCAST",
            isAvailable = true
        )

        assertThat(service.createPlayableMediaItem(book)).isNull()
        assertThat(service.createPlayableMediaItem(unavailableAudio)).isNull()

        val playable = service.createPlayableMediaItem(availablePodcast)
        assertThat(playable).isNotNull()
        assertThat(playable!!.isPlayable).isTrue()
        assertThat(playable.mediaId).isEqualTo("item_3")
        assertThat(playable.description.title.toString()).isEqualTo("episode")
    }

    @Test
    fun `onPlayFromSearch plays only matching audio and excludes non-audio items`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItems(
            listOf(
                MediaItem(
                    itemId = 20L,
                    libraryId = libId,
                    filePath = "/books/starlight.epub",
                    fileName = "starlight.epub",
                    fileExtension = "epub",
                    mediaType = "BOOK",
                    isAvailable = true,
                    dateAdded = 900L
                ),
                MediaItem(
                    itemId = 21L,
                    libraryId = libId,
                    filePath = "/music/starlight_anthem.mp3",
                    fileName = "starlight_anthem.mp3",
                    fileExtension = "mp3",
                    mediaType = "MUSIC_TRACK",
                    isAvailable = true,
                    dateAdded = 500L
                )
            )
        )

        val service = createService(this)
        val callback = service.createMediaSessionCallback()
        val metadataSlot = slot<MediaMetadataCompat>()
        every { mediaSession.setMetadata(capture(metadataSlot)) } just runs

        callback.onPlayFromSearch("starlight", null)
        advanceUntilIdle()

        verify(exactly = 1) {
            exoPlayerService.loadMediaWithSession(
                mediaPath = "/music/starlight_anthem.mp3",
                title = "starlight_anthem",
                artist = null
            )
        }
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_TITLE))
            .isEqualTo("starlight_anthem")
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE))
            .isEqualTo("starlight_anthem")
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE))
            .isEqualTo("MUSIC_TRACK")
    }

    @Test
    fun `onPlayFromSearch emits STATE_ERROR and does not call onPlay when no audio matches`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItem(
            MediaItem(
                itemId = 30L,
                libraryId = libId,
                filePath = "/books/only_a_book.epub",
                fileName = "only_a_book.epub",
                fileExtension = "epub",
                mediaType = "BOOK",
                isAvailable = true
            )
        )

        val service = createService(this)
        val callback = service.createMediaSessionCallback()
        val stateSlot = slot<PlaybackStateCompat>()
        every { mediaSession.setPlaybackState(capture(stateSlot)) } just runs

        callback.onPlayFromSearch("only_a_book", null)
        advanceUntilIdle()

        verify(exactly = 0) { exoPlayerService.play() }
        verify(exactly = 0) { exoPlayerService.loadMediaWithSession(any(), any(), any(), any(), any(), any(), any()) }
        assertThat(stateSlot.captured.state).isEqualTo(PlaybackStateCompat.STATE_ERROR)
        assertThat(stateSlot.captured.errorCode).isEqualTo(PlaybackStateCompat.ERROR_CODE_APP_ERROR)
        assertThat(stateSlot.captured.errorMessage.toString()).contains("only_a_book")
    }

    @Test
    fun `onPlayFromSearch emits STATE_ERROR and does not call onPlay on DAO failure`() = runTest {
        val failingDao = mockk<MediaItemDao>()
        coEvery {
            failingDao.searchMediaItems(any(), any(), any(), any(), any(), any())
        } throws IllegalStateException("DB read error")

        val service = createService(this, dao = failingDao)
        val callback = service.createMediaSessionCallback()
        val stateSlot = slot<PlaybackStateCompat>()
        every { mediaSession.setPlaybackState(capture(stateSlot)) } just runs

        callback.onPlayFromSearch("jazz", null)
        advanceUntilIdle()

        verify(exactly = 0) { exoPlayerService.play() }
        assertThat(stateSlot.captured.state).isEqualTo(PlaybackStateCompat.STATE_ERROR)
        assertThat(stateSlot.captured.errorMessage.toString()).isNotEmpty()
    }

    @Test
    fun `onPlayFromMediaId emits STATE_ERROR for invalid, missing, non-audio, and unavailable items`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItems(
            listOf(
                MediaItem(
                    itemId = 40L,
                    libraryId = libId,
                    filePath = "/books/novel.epub",
                    fileName = "novel.epub",
                    fileExtension = "epub",
                    mediaType = "BOOK",
                    isAvailable = true
                ),
                MediaItem(
                    itemId = 41L,
                    libraryId = libId,
                    filePath = "/audio/offline.mp3",
                    fileName = "offline.mp3",
                    fileExtension = "mp3",
                    mediaType = "AUDIO",
                    isAvailable = false
                )
            )
        )

        val service = createService(this)
        val callback = service.createMediaSessionCallback()
        val states = mutableListOf<PlaybackStateCompat>()
        every { mediaSession.setPlaybackState(capture(states)) } just runs

        callback.onPlayFromMediaId("invalid_id", null)
        callback.onPlayFromMediaId("item_999", null)
        callback.onPlayFromMediaId("item_40", null)
        callback.onPlayFromMediaId("item_41", null)
        advanceUntilIdle()

        verify(exactly = 0) { exoPlayerService.loadMediaWithSession(any(), any(), any(), any(), any(), any(), any()) }
        assertThat(states).hasSize(4)
        assertThat(states.all { it.state == PlaybackStateCompat.STATE_ERROR }).isTrue()
        assertThat(states[2].errorCode).isEqualTo(PlaybackStateCompat.ERROR_CODE_NOT_SUPPORTED)
        assertThat(states.all { !it.errorMessage.isNullOrBlank() }).isTrue()
    }

    @Test
    fun `onLoadChildren emits STATE_ERROR before returning empty list on exception`() = runTest {
        val failingDao = mockk<MediaItemDao>()
        coEvery { failingDao.getMediaItemsByTypes(any(), any()) } throws RuntimeException("Disk I/O error")

        val service = createService(this, dao = failingDao)
        val events = mutableListOf<String>()
        val stateSlot = slot<PlaybackStateCompat>()
        val resultMock = mockk<MediaBrowserServiceCompat.Result<MutableList<MediaBrowserCompat.MediaItem>>>(relaxed = true)
        val resultSlot = slot<MutableList<MediaBrowserCompat.MediaItem>>()

        every { mediaSession.setPlaybackState(capture(stateSlot)) } answers {
            events.add("state_error")
        }
        every { resultMock.detach() } just runs
        every { resultMock.sendResult(capture(resultSlot)) } answers {
            events.add("send_result")
        }

        service.onLoadChildren(AutoMediaBrowserService.MEDIA_ID_MUSIC, resultMock)
        advanceUntilIdle()

        assertThat(events).containsExactly("state_error", "send_result").inOrder()
        assertThat(stateSlot.captured.state).isEqualTo(PlaybackStateCompat.STATE_ERROR)
        assertThat(stateSlot.captured.errorMessage.toString()).isNotEmpty()
        assertThat(resultSlot.captured).isEmpty()
    }

    @Test
    fun `ExoPlayerService playerState error emits PlaybackStateCompat STATE_ERROR`() = runTest {
        val service = createService(this)
        val stateSlot = slot<PlaybackStateCompat>()
        every { mediaSession.setPlaybackState(capture(stateSlot)) } just runs

        service.observeExoPlayerErrors()
        advanceUntilIdle()

        playerStateFlow.value = ExoPlayerState(error = "Network stream disconnected")
        advanceUntilIdle()

        assertThat(stateSlot.captured.state).isEqualTo(PlaybackStateCompat.STATE_ERROR)
        assertThat(stateSlot.captured.errorCode).isEqualTo(PlaybackStateCompat.ERROR_CODE_APP_ERROR)
        assertThat(stateSlot.captured.errorMessage.toString()).isEqualTo("Network stream disconnected")
    }

    @Test
    fun `onPlayFromMediaId plays valid audio and populates metadata with title instead of raw fileName`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItem(
            MediaItem(
                itemId = 50L,
                libraryId = libId,
                filePath = "/music/night_drive.flac",
                fileName = "night_drive.flac",
                fileExtension = "flac",
                mediaType = "MUSIC",
                isAvailable = true
            )
        )

        val service = createService(this)
        val callback = service.createMediaSessionCallback()
        val metadataSlot = slot<MediaMetadataCompat>()
        val stateSlot = slot<PlaybackStateCompat>()
        every { mediaSession.setMetadata(capture(metadataSlot)) } just runs
        every { mediaSession.setPlaybackState(capture(stateSlot)) } just runs

        callback.onPlayFromMediaId("item_50", null)
        advanceUntilIdle()

        verify(exactly = 1) {
            exoPlayerService.loadMediaWithSession(
                mediaPath = "/music/night_drive.flac",
                title = "night_drive",
                artist = null
            )
        }
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_TITLE)).isEqualTo("night_drive")
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE)).isEqualTo("night_drive")
        assertThat(metadataSlot.captured.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE)).isEqualTo("MUSIC")
        assertThat(stateSlot.captured.state).isEqualTo(PlaybackStateCompat.STATE_PLAYING)
    }

    @Test
    fun `onLoadChildren for specific non-audio item id returns empty list`() = runTest {
        val libId = ensureLibrary()
        mediaItemDao.insertMediaItem(
            MediaItem(
                itemId = 60L,
                libraryId = libId,
                filePath = "/comics/issue1.cbz",
                fileName = "issue1.cbz",
                fileExtension = "cbz",
                mediaType = "COMIC",
                isAvailable = true
            )
        )

        val service = createService(this)
        val items = loadChildren(service, "item_60", this)
        assertThat(items).isEmpty()
    }
}
