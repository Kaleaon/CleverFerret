package com.universalmedialibrary.data.preferences

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private val Context.audioQueueDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "audio_queue_snapshots"
)

@Serializable
data class PersistedQueueItem(
    val id: String = "",
    val uri: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val artworkUri: String? = null,
    val durationMs: Long = 0L
)

@Serializable
data class PersistedQueueSnapshot(
    val items: List<PersistedQueueItem> = emptyList(),
    val activeIndex: Int = 0
)

@Singleton
class AudioQueuePreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private object Keys {
        val AUDIO_PLAYBACK_QUEUE_JSON = stringPreferencesKey("audio_playback_queue_json")
        val MUSIC_SERVICE_QUEUE_JSON = stringPreferencesKey("music_service_queue_json")
    }

    suspend fun saveAudioPlaybackQueue(snapshot: PersistedQueueSnapshot) = withContext(Dispatchers.IO) {
        val encoded = encodeSnapshot(snapshot)
        context.audioQueueDataStore.edit { prefs ->
            prefs[Keys.AUDIO_PLAYBACK_QUEUE_JSON] = encoded
        }
    }

    suspend fun loadAudioPlaybackQueue(): PersistedQueueSnapshot = withContext(Dispatchers.IO) {
        val raw = context.audioQueueDataStore.data.first()[Keys.AUDIO_PLAYBACK_QUEUE_JSON]
        decodeSnapshot(raw)
    }

    suspend fun saveMusicServiceQueue(snapshot: PersistedQueueSnapshot) = withContext(Dispatchers.IO) {
        val encoded = encodeSnapshot(snapshot)
        context.audioQueueDataStore.edit { prefs ->
            prefs[Keys.MUSIC_SERVICE_QUEUE_JSON] = encoded
        }
    }

    suspend fun loadMusicServiceQueue(): PersistedQueueSnapshot = withContext(Dispatchers.IO) {
        val raw = context.audioQueueDataStore.data.first()[Keys.MUSIC_SERVICE_QUEUE_JSON]
        decodeSnapshot(raw)
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        context.audioQueueDataStore.edit { it.clear() }
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val REMOTE_OR_CONTENT_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "content")

        fun encodeSnapshot(snapshot: PersistedQueueSnapshot): String {
            val normalizedIndex = if (snapshot.items.isEmpty()) {
                0
            } else {
                snapshot.activeIndex.coerceIn(0, snapshot.items.lastIndex)
            }
            return json.encodeToString(snapshot.copy(activeIndex = normalizedIndex))
        }

        fun decodeSnapshot(rawJson: String?): PersistedQueueSnapshot {
            if (rawJson.isNullOrBlank()) return PersistedQueueSnapshot()
            return try {
                val decoded = json.decodeFromString<PersistedQueueSnapshot>(rawJson)
                val normalizedIndex = if (decoded.items.isEmpty()) {
                    0
                } else {
                    decoded.activeIndex.coerceIn(0, decoded.items.lastIndex)
                }
                decoded.copy(activeIndex = normalizedIndex)
            } catch (_: SerializationException) {
                PersistedQueueSnapshot()
            } catch (_: IllegalArgumentException) {
                PersistedQueueSnapshot()
            }
        }

        fun isPlayableQueueUri(uriString: String): Boolean {
            val trimmed = uriString.trim()
            if (trimmed.isEmpty()) return false
            if (trimmed.startsWith("/")) {
                return File(trimmed).let { it.exists() && it.isFile }
            }
            val schemeSeparator = trimmed.indexOf("://")
            val scheme = if (schemeSeparator > 0) {
                trimmed.substring(0, schemeSeparator).lowercase()
            } else {
                ""
            }
            return when {
                scheme in REMOTE_OR_CONTENT_SCHEMES -> true
                scheme == "file" -> {
                    val rawPath = trimmed.substring(schemeSeparator + "://".length)
                    val path = try {
                        java.net.URI(trimmed).path ?: rawPath
                    } catch (_: IllegalArgumentException) {
                        rawPath
                    }
                    path.isNotBlank() && File(path).let { it.exists() && it.isFile }
                }
                else -> false
            }
        }

        fun filterValidItemsAndRemapIndex(
            snapshot: PersistedQueueSnapshot,
            isValid: (PersistedQueueItem) -> Boolean = { isPlayableQueueUri(it.uri) }
        ): PersistedQueueSnapshot {
            if (snapshot.items.isEmpty()) return PersistedQueueSnapshot()
            val clampedOriginalIndex = snapshot.activeIndex.coerceIn(0, snapshot.items.lastIndex)
            val validItems = mutableListOf<PersistedQueueItem>()
            var remappedIndex = 0
            var foundActiveOrAfter = false

            snapshot.items.forEachIndexed { index, item ->
                if (isValid(item)) {
                    if (!foundActiveOrAfter && index >= clampedOriginalIndex) {
                        remappedIndex = validItems.size
                        foundActiveOrAfter = true
                    }
                    validItems.add(item)
                }
            }

            if (validItems.isEmpty()) {
                return PersistedQueueSnapshot()
            }
            val finalIndex = if (foundActiveOrAfter) {
                remappedIndex.coerceIn(0, validItems.lastIndex)
            } else {
                validItems.lastIndex
            }
            return PersistedQueueSnapshot(items = validItems, activeIndex = finalIndex)
        }
    }
}
