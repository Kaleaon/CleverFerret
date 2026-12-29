package com.universalmedialibrary.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.audioPlaybackDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "audio_playback_preferences"
)

data class AudioPlaybackPreferences(
    val skipSilence: Boolean = false,
    val crossfadeEnabled: Boolean = false,
    val crossfadeDurationMs: Int = 0,
    val lastSleepTimerMinutes: Int = 0,
    val skipForwardIntervalSec: Int = DEFAULT_FORWARD_SKIP_SEC,
    val skipBackwardIntervalSec: Int = DEFAULT_BACKWARD_SKIP_SEC,
    val shakeToExtendEnabled: Boolean = DEFAULT_SHAKE_TO_EXTEND_ENABLED,
    val shakeExtendMinutes: Int = DEFAULT_SHAKE_EXTEND_MINUTES,
    val shakeSensitivity: Float = DEFAULT_SHAKE_SENSITIVITY,
    val bookPlaybackSpeeds: Map<String, Float> = emptyMap()
) {
    companion object {
        const val DEFAULT_FORWARD_SKIP_SEC = 30
        const val DEFAULT_BACKWARD_SKIP_SEC = 15
        const val DEFAULT_SHAKE_TO_EXTEND_ENABLED = true
        const val DEFAULT_SHAKE_EXTEND_MINUTES = 10
        const val DEFAULT_SHAKE_SENSITIVITY = 2.3f
        const val DEFAULT_PLAYBACK_SPEED = 1.0f
        const val MIN_PLAYBACK_SPEED = 0.5f
        const val MAX_PLAYBACK_SPEED = 3.0f
    }
}

@Singleton
class AudioPlaybackPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        const val DEFAULT_FORWARD_SKIP_SEC = AudioPlaybackPreferences.DEFAULT_FORWARD_SKIP_SEC
        const val DEFAULT_BACKWARD_SKIP_SEC = AudioPlaybackPreferences.DEFAULT_BACKWARD_SKIP_SEC
        const val DEFAULT_SHAKE_TO_EXTEND_ENABLED = AudioPlaybackPreferences.DEFAULT_SHAKE_TO_EXTEND_ENABLED
        const val DEFAULT_SHAKE_EXTEND_MINUTES = AudioPlaybackPreferences.DEFAULT_SHAKE_EXTEND_MINUTES
        const val DEFAULT_SHAKE_SENSITIVITY = AudioPlaybackPreferences.DEFAULT_SHAKE_SENSITIVITY
        const val DEFAULT_PLAYBACK_SPEED = AudioPlaybackPreferences.DEFAULT_PLAYBACK_SPEED
        const val MIN_PLAYBACK_SPEED = AudioPlaybackPreferences.MIN_PLAYBACK_SPEED
        const val MAX_PLAYBACK_SPEED = AudioPlaybackPreferences.MAX_PLAYBACK_SPEED
        private const val BOOK_SPEED_KEY_PREFIX = "book_playback_speed_"
    }

    private object Keys {
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION = intPreferencesKey("crossfade_duration_ms")
        val LAST_SLEEP_TIMER_MIN = intPreferencesKey("last_sleep_timer_minutes")
        val SKIP_FORWARD_INTERVAL_SEC = intPreferencesKey("skip_forward_interval_sec")
        val SKIP_BACKWARD_INTERVAL_SEC = intPreferencesKey("skip_backward_interval_sec")
        val SHAKE_TO_EXTEND_ENABLED = booleanPreferencesKey("shake_to_extend_enabled")
        val SHAKE_EXTEND_MINUTES = intPreferencesKey("shake_extend_minutes")
        val SHAKE_SENSITIVITY = floatPreferencesKey("shake_sensitivity")

        fun bookPlaybackSpeed(mediaItemId: String): Preferences.Key<Float> =
            floatPreferencesKey("$BOOK_SPEED_KEY_PREFIX$mediaItemId")
    }

    val preferences: Flow<AudioPlaybackPreferences> = context.audioPlaybackDataStore.data.map { prefs ->
        val rawForward = prefs[Keys.SKIP_FORWARD_INTERVAL_SEC]
        val rawBackward = prefs[Keys.SKIP_BACKWARD_INTERVAL_SEC]
        val rawShakeExtend = prefs[Keys.SHAKE_EXTEND_MINUTES]
        val rawShakeSensitivity = prefs[Keys.SHAKE_SENSITIVITY]
        val bookSpeeds = buildMap {
            prefs.asMap().forEach { (key, value) ->
                if (key.name.startsWith(BOOK_SPEED_KEY_PREFIX) && value is Float) {
                    val mediaItemId = key.name.removePrefix(BOOK_SPEED_KEY_PREFIX)
                    if (mediaItemId.isNotBlank()) {
                        put(mediaItemId, sanitizePlaybackSpeed(value))
                    }
                }
            }
        }
        AudioPlaybackPreferences(
            skipSilence = prefs[Keys.SKIP_SILENCE] ?: false,
            crossfadeEnabled = prefs[Keys.CROSSFADE_ENABLED] ?: false,
            crossfadeDurationMs = prefs[Keys.CROSSFADE_DURATION] ?: 0,
            lastSleepTimerMinutes = prefs[Keys.LAST_SLEEP_TIMER_MIN] ?: 0,
            skipForwardIntervalSec = if (rawForward != null && rawForward > 0) rawForward else DEFAULT_FORWARD_SKIP_SEC,
            skipBackwardIntervalSec = if (rawBackward != null && rawBackward > 0) rawBackward else DEFAULT_BACKWARD_SKIP_SEC,
            shakeToExtendEnabled = prefs[Keys.SHAKE_TO_EXTEND_ENABLED] ?: DEFAULT_SHAKE_TO_EXTEND_ENABLED,
            shakeExtendMinutes = if (rawShakeExtend != null && rawShakeExtend > 0) {
                rawShakeExtend
            } else {
                DEFAULT_SHAKE_EXTEND_MINUTES
            },
            shakeSensitivity = if (rawShakeSensitivity != null && rawShakeSensitivity > 0f) {
                rawShakeSensitivity
            } else {
                DEFAULT_SHAKE_SENSITIVITY
            },
            bookPlaybackSpeeds = bookSpeeds
        )
    }

    suspend fun setSkipSilence(enabled: Boolean) {
        context.audioPlaybackDataStore.edit { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setCrossfade(enabled: Boolean, durationMs: Int) {
        context.audioPlaybackDataStore.edit {
            it[Keys.CROSSFADE_ENABLED] = enabled
            it[Keys.CROSSFADE_DURATION] = durationMs
        }
    }

    suspend fun setLastSleepTimerMinutes(minutes: Int) {
        context.audioPlaybackDataStore.edit { it[Keys.LAST_SLEEP_TIMER_MIN] = minutes }
    }

    suspend fun setSkipForwardIntervalSec(seconds: Int) {
        val safeSeconds = if (seconds > 0) seconds else DEFAULT_FORWARD_SKIP_SEC
        context.audioPlaybackDataStore.edit { it[Keys.SKIP_FORWARD_INTERVAL_SEC] = safeSeconds }
    }

    suspend fun setSkipBackwardIntervalSec(seconds: Int) {
        val safeSeconds = if (seconds > 0) seconds else DEFAULT_BACKWARD_SKIP_SEC
        context.audioPlaybackDataStore.edit { it[Keys.SKIP_BACKWARD_INTERVAL_SEC] = safeSeconds }
    }

    suspend fun setSkipForwardInterval(seconds: Int) = setSkipForwardIntervalSec(seconds)

    suspend fun setSkipBackwardInterval(seconds: Int) = setSkipBackwardIntervalSec(seconds)

    suspend fun setShakeToExtendEnabled(enabled: Boolean) {
        context.audioPlaybackDataStore.edit { it[Keys.SHAKE_TO_EXTEND_ENABLED] = enabled }
    }

    suspend fun setShakeExtendMinutes(minutes: Int) {
        val safeMinutes = if (minutes > 0) minutes else DEFAULT_SHAKE_EXTEND_MINUTES
        context.audioPlaybackDataStore.edit { it[Keys.SHAKE_EXTEND_MINUTES] = safeMinutes }
    }

    suspend fun setShakeSensitivity(sensitivity: Float) {
        val safeSensitivity = if (sensitivity > 0f) sensitivity else DEFAULT_SHAKE_SENSITIVITY
        context.audioPlaybackDataStore.edit { it[Keys.SHAKE_SENSITIVITY] = safeSensitivity }
    }

    suspend fun setBookPlaybackSpeed(mediaItemId: String, speed: Float) {
        if (mediaItemId.isBlank()) return
        val safeSpeed = sanitizePlaybackSpeed(speed)
        context.audioPlaybackDataStore.edit { it[Keys.bookPlaybackSpeed(mediaItemId)] = safeSpeed }
    }

    suspend fun getBookPlaybackSpeed(mediaItemId: String): Float? {
        if (mediaItemId.isBlank()) return null
        val prefs = context.audioPlaybackDataStore.data.first()
        return prefs[Keys.bookPlaybackSpeed(mediaItemId)]?.let(::sanitizePlaybackSpeed)
    }

    private fun sanitizePlaybackSpeed(speed: Float): Float {
        if (!speed.isFinite() || speed <= 0f) {
            return DEFAULT_PLAYBACK_SPEED
        }
        return speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
    }

    suspend fun clear() {
        context.audioPlaybackDataStore.edit { it.clear() }
    }
}
