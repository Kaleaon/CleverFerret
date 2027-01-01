package com.universalmedialibrary.services.music

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.preferences.AudioQueuePreferencesStore
import com.universalmedialibrary.data.preferences.PersistedQueueItem
import com.universalmedialibrary.data.preferences.PersistedQueueSnapshot
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.services.artwork.ArtworkLoader
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.MediaController
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test

class AdvancedMusicPlayerServiceQueueTest {

    @MockK(relaxed = true)
    lateinit var context: Context

    @MockK(relaxed = true)
    lateinit var exoPlayerService: ExoPlayerService

    @MockK(relaxed = true)
    lateinit var musicMetadataService: MusicMetadataService

    @MockK(relaxed = true)
    lateinit var mediaController: MediaController

    @MockK(relaxed = true)
    lateinit var artworkLoader: ArtworkLoader

    @MockK(relaxed = true)
    lateinit var audioEffectsService: AudioEffectsService

    @MockK(relaxed = true)
    lateinit var replayGainService: ReplayGainService

    @MockK(relaxed = true)
    lateinit var audioProfileService: AudioProfileService

    @MockK(relaxed = true)
    lateinit var mediaRepository: MediaRepository

    @MockK(relaxed = true)
    lateinit var audioEffectsController: AudioEffectsController

    @MockK(relaxed = true)
    lateinit var scrobbleManager: LastFmScrobbleManager

    @MockK(relaxed = true)
    lateinit var queueStore: AudioQueuePreferencesStore

    private var service: AdvancedMusicPlayerService? = null

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
    }

    @After
    fun tearDown() {
        service?.release()
    }

    private fun createService(): AdvancedMusicPlayerService {
        return AdvancedMusicPlayerService(
            context = context,
            exoPlayerService = exoPlayerService,
            musicMetadataService = musicMetadataService,
            mediaController = mediaController,
            artworkLoader = artworkLoader,
            audioEffectsService = audioEffectsService,
            replayGainService = replayGainService,
            audioProfileService = audioProfileService,
            mediaRepository = mediaRepository,
            audioEffectsController = audioEffectsController,
            scrobbleManager = scrobbleManager,
            queueStore = queueStore
        ).also { service = it }
    }

    private fun sampleTrack(id: String, title: String) = TrackInfo(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album",
        duration = 120_000L,
        filePath = "https://example.com/$id.mp3",
        albumArtUrl = null
    )

    @Test
    fun playNext_insertsAfterCurrentTrackAndKeepsLaterItemsIntact() = runBlocking {
        coEvery { queueStore.loadMusicServiceQueue() } returns PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "1", uri = "https://example.com/1.mp3", title = "First"),
                PersistedQueueItem(id = "2", uri = "https://example.com/2.mp3", title = "Second"),
                PersistedQueueItem(id = "3", uri = "https://example.com/3.mp3", title = "Third")
            ),
            activeIndex = 1
        )
        val player = createService()
        awaitQueueSize(player, expectedSize = 3)

        player.playNext(sampleTrack(id = "99", title = "Inserted Next"))

        assertThat(player.queue.value.map { it.id }).containsExactly("1", "2", "99", "3").inOrder()
        assertThat(player.currentTrack.value?.id).isEqualTo("2")
        coVerify(timeout = 2000L, atLeast = 1) {
            queueStore.saveMusicServiceQueue(
                match { it.items.map { item -> item.id } == listOf("1", "2", "99", "3") && it.activeIndex == 1 }
            )
        }
    }

    @Test
    fun coldLaunchRestore_loadsPersistedQueueWithoutAutoStartingPlayback() = runBlocking {
        coEvery { queueStore.loadMusicServiceQueue() } returns PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "missing", uri = "/nonexistent/path/track.mp3", title = "Missing"),
                PersistedQueueItem(id = "10", uri = "https://example.com/10.mp3", title = "Valid 1"),
                PersistedQueueItem(id = "20", uri = "https://example.com/20.mp3", title = "Valid 2")
            ),
            activeIndex = 2
        )

        val player = createService()
        awaitQueueSize(player, expectedSize = 2)

        assertThat(player.queue.value.map { it.id }).containsExactly("10", "20").inOrder()
        assertThat(player.currentTrack.value?.id).isEqualTo("20")
        assertThat(player.playbackState.value.isPlaying).isFalse()
        verify(exactly = 0) { exoPlayerService.play() }
    }

    @Test
    fun moveInQueue_updatesOrderAndPersistsRemappedActiveIndex() = runBlocking {
        coEvery { queueStore.loadMusicServiceQueue() } returns PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "a", uri = "https://example.com/a.mp3", title = "A"),
                PersistedQueueItem(id = "b", uri = "https://example.com/b.mp3", title = "B"),
                PersistedQueueItem(id = "c", uri = "https://example.com/c.mp3", title = "C")
            ),
            activeIndex = 0
        )
        val player = createService()
        awaitQueueSize(player, expectedSize = 3)

        player.moveInQueue(from = 0, to = 2)

        assertThat(player.queue.value.map { it.id }).containsExactly("b", "c", "a").inOrder()
        coVerify(timeout = 2000L, atLeast = 1) {
            queueStore.saveMusicServiceQueue(
                match { it.items.map { item -> item.id } == listOf("b", "c", "a") && it.activeIndex == 2 }
            )
        }
    }

    private suspend fun awaitQueueSize(player: AdvancedMusicPlayerService, expectedSize: Int) {
        repeat(40) {
            if (player.queue.value.size == expectedSize) return
            delay(25L)
        }
    }
}
