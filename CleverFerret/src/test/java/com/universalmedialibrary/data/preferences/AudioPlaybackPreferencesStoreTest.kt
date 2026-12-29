package com.universalmedialibrary.data.preferences

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, manifest = Config.NONE, sdk = [28])
class AudioPlaybackPreferencesStoreTest {

    companion object {
        private const val TEST_FORWARD_SEC = 45
        private const val TEST_BACKWARD_SEC = 60
        private const val NEGATIVE_INTERVAL = -10
        private const val TEST_SHAKE_EXTEND_MIN = 15
        private const val TEST_SHAKE_SENSITIVITY = 1.8f
        private const val INVALID_SHAKE_SENSITIVITY = -0.5f
        private const val BOOK_A_ID = "101"
        private const val BOOK_B_ID = "202"
        private const val BOOK_A_SPEED = 1.5f
        private const val BOOK_B_SPEED = 1.25f
        private const val INVALID_SPEED = -1.0f
        private const val EXCESSIVE_SPEED = 5.0f
    }

    private lateinit var context: Context
    private lateinit var store: AudioPlaybackPreferencesStore

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        store = AudioPlaybackPreferencesStore(context)
        store.clear()
    }

    @Test
    fun defaultPreferences_emitStandardSkipIntervals() = runTest {
        val prefs = store.preferences.first()
        assertThat(prefs.skipForwardIntervalSec).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_FORWARD_SKIP_SEC)
        assertThat(prefs.skipBackwardIntervalSec).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_BACKWARD_SKIP_SEC)
    }

    @Test
    fun setSkipForwardIntervalSec_updatesForwardInterval() = runTest {
        store.setSkipForwardIntervalSec(TEST_FORWARD_SEC)
        val prefs = store.preferences.first()
        assertThat(prefs.skipForwardIntervalSec).isEqualTo(TEST_FORWARD_SEC)
    }

    @Test
    fun setSkipBackwardIntervalSec_updatesBackwardInterval() = runTest {
        store.setSkipBackwardIntervalSec(TEST_BACKWARD_SEC)
        val prefs = store.preferences.first()
        assertThat(prefs.skipBackwardIntervalSec).isEqualTo(TEST_BACKWARD_SEC)
    }

    @Test
    fun nonPositiveForwardInterval_fallsBackToDefault() = runTest {
        store.setSkipForwardIntervalSec(NEGATIVE_INTERVAL)
        val prefs = store.preferences.first()
        assertThat(prefs.skipForwardIntervalSec).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_FORWARD_SKIP_SEC)
    }

    @Test
    fun nonPositiveBackwardInterval_fallsBackToDefault() = runTest {
        store.setSkipBackwardIntervalSec(0)
        val prefs = store.preferences.first()
        assertThat(prefs.skipBackwardIntervalSec).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_BACKWARD_SKIP_SEC)
    }

    @Test
    fun defaultPreferences_emitStandardShakeToExtendSettings() = runTest {
        val prefs = store.preferences.first()
        assertThat(prefs.shakeToExtendEnabled).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_SHAKE_TO_EXTEND_ENABLED)
        assertThat(prefs.shakeExtendMinutes).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_SHAKE_EXTEND_MINUTES)
        assertThat(prefs.shakeSensitivity).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_SHAKE_SENSITIVITY)
    }

    @Test
    fun shakeToExtendPreferences_persistUpdatedValues() = runTest {
        store.setShakeToExtendEnabled(false)
        store.setShakeExtendMinutes(TEST_SHAKE_EXTEND_MIN)
        store.setShakeSensitivity(TEST_SHAKE_SENSITIVITY)

        val prefs = store.preferences.first()
        assertThat(prefs.shakeToExtendEnabled).isFalse()
        assertThat(prefs.shakeExtendMinutes).isEqualTo(TEST_SHAKE_EXTEND_MIN)
        assertThat(prefs.shakeSensitivity).isEqualTo(TEST_SHAKE_SENSITIVITY)
    }

    @Test
    fun nonPositiveShakeExtendSettings_fallBackToDefaults() = runTest {
        store.setShakeExtendMinutes(NEGATIVE_INTERVAL)
        store.setShakeSensitivity(INVALID_SHAKE_SENSITIVITY)

        val prefs = store.preferences.first()
        assertThat(prefs.shakeExtendMinutes).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_SHAKE_EXTEND_MINUTES)
        assertThat(prefs.shakeSensitivity).isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_SHAKE_SENSITIVITY)
    }

    @Test
    fun bookPlaybackSpeeds_persistIndependentlyPerMediaItemId() = runTest {
        store.setBookPlaybackSpeed(BOOK_A_ID, BOOK_A_SPEED)
        store.setBookPlaybackSpeed(BOOK_B_ID, BOOK_B_SPEED)

        assertThat(store.getBookPlaybackSpeed(BOOK_A_ID)).isEqualTo(BOOK_A_SPEED)
        assertThat(store.getBookPlaybackSpeed(BOOK_B_ID)).isEqualTo(BOOK_B_SPEED)
        val prefs = store.preferences.first()
        assertThat(prefs.bookPlaybackSpeeds[BOOK_A_ID]).isEqualTo(BOOK_A_SPEED)
        assertThat(prefs.bookPlaybackSpeeds[BOOK_B_ID]).isEqualTo(BOOK_B_SPEED)
    }

    @Test
    fun invalidOrOutOfRangeBookPlaybackSpeed_isSanitized() = runTest {
        store.setBookPlaybackSpeed(BOOK_A_ID, INVALID_SPEED)
        store.setBookPlaybackSpeed(BOOK_B_ID, EXCESSIVE_SPEED)

        assertThat(store.getBookPlaybackSpeed(BOOK_A_ID))
            .isEqualTo(AudioPlaybackPreferencesStore.DEFAULT_PLAYBACK_SPEED)
        assertThat(store.getBookPlaybackSpeed(BOOK_B_ID))
            .isEqualTo(AudioPlaybackPreferencesStore.MAX_PLAYBACK_SPEED)
    }
}
