package com.universalmedialibrary.data.preferences

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, manifest = Config.NONE, sdk = [34])
class AudioQueuePreferencesStoreTest {

    private lateinit var context: Context
    private lateinit var store: AudioQueuePreferencesStore

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        store = AudioQueuePreferencesStore(context)
        store.clear()
    }

    @Test
    fun encodeAndDecodeSnapshot_preservesItemsAndActiveIndex() {
        val original = PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(
                    id = "track-1",
                    uri = "https://example.com/1.mp3",
                    title = "Track One",
                    artist = "Artist A",
                    album = "Album A",
                    artworkUri = "https://example.com/art1.jpg",
                    durationMs = 180_000L
                ),
                PersistedQueueItem(
                    id = "track-2",
                    uri = "https://example.com/2.mp3",
                    title = "Track Two",
                    artist = "Artist B",
                    album = "Album B",
                    artworkUri = null,
                    durationMs = 240_000L
                )
            ),
            activeIndex = 1
        )

        val encoded = AudioQueuePreferencesStore.encodeSnapshot(original)
        val decoded = AudioQueuePreferencesStore.decodeSnapshot(encoded)

        assertThat(decoded).isEqualTo(original)
    }

    @Test
    fun decodeSnapshot_corruptOrBlankJson_returnsEmptySnapshot() {
        assertThat(AudioQueuePreferencesStore.decodeSnapshot(null).items).isEmpty()
        assertThat(AudioQueuePreferencesStore.decodeSnapshot("   ").items).isEmpty()
        assertThat(AudioQueuePreferencesStore.decodeSnapshot("{not valid json").items).isEmpty()
    }

    @Test
    fun filterValidItemsAndRemapIndex_skipsMissingLocalFilesAndRemapsActiveIndex() {
        val existingFile = File.createTempFile("cf_queue_test", ".mp3").apply {
            deleteOnExit()
        }
        val missingPath = File(existingFile.parentFile, "definitely_missing_track.mp3").absolutePath

        val snapshot = PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "missing-0", uri = missingPath, title = "Missing Before"),
                PersistedQueueItem(id = "valid-1", uri = "file://${existingFile.absolutePath}", title = "Valid Local"),
                PersistedQueueItem(id = "valid-2", uri = "https://example.com/stream.mp3", title = "Valid Stream")
            ),
            activeIndex = 2
        )

        val filtered = AudioQueuePreferencesStore.filterValidItemsAndRemapIndex(snapshot)

        assertThat(filtered.items.map { it.id }).containsExactly("valid-1", "valid-2").inOrder()
        assertThat(filtered.activeIndex).isEqualTo(1)
    }

    @Test
    fun saveAndLoadQueues_persistsIndependentlyInDataStore() = runTest {
        val audioSnapshot = PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "a1", uri = "https://example.com/a1.mp3", title = "Audio 1"),
                PersistedQueueItem(id = "a2", uri = "https://example.com/a2.mp3", title = "Audio 2")
            ),
            activeIndex = 1
        )
        val musicSnapshot = PersistedQueueSnapshot(
            items = listOf(
                PersistedQueueItem(id = "m1", uri = "https://example.com/m1.mp3", title = "Music 1")
            ),
            activeIndex = 0
        )

        store.saveAudioPlaybackQueue(audioSnapshot)
        store.saveMusicServiceQueue(musicSnapshot)

        assertThat(store.loadAudioPlaybackQueue()).isEqualTo(audioSnapshot)
        assertThat(store.loadMusicServiceQueue()).isEqualTo(musicSnapshot)
    }
}
