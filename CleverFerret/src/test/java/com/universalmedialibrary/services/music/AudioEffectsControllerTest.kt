package com.universalmedialibrary.services.music

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudioEffectsControllerTest {

    companion object {
        private const val STORED_GAIN_MB = 900
        private const val OVER_LIMIT_GAIN_MB = 2500
        private const val NEGATIVE_GAIN_MB = -300
        private const val VALID_GAIN_MB = 1200
    }

    private lateinit var context: Context
    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private lateinit var audioEffectsService: AudioEffectsService
    private lateinit var replayGainService: ReplayGainService
    private lateinit var controller: AudioEffectsController

    private val storedBooleans = mutableMapOf<String, Boolean>()
    private val storedInts = mutableMapOf<String, Int>()

    @Before
    fun setUp() {
        context = mockk(relaxed = true)
        sharedPreferences = mockk(relaxed = true)
        editor = mockk(relaxed = true)
        audioEffectsService = mockk(relaxed = true)
        replayGainService = mockk(relaxed = true)

        every { context.getSharedPreferences(any(), any()) } returns sharedPreferences
        every { sharedPreferences.edit() } returns editor
        every { editor.putBoolean(any(), any()) } answers {
            storedBooleans[firstArg()] = secondArg()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            storedInts[firstArg()] = secondArg()
            editor
        }
        every { sharedPreferences.getBoolean(any(), any()) } answers {
            storedBooleans[firstArg()] ?: secondArg()
        }
        every { sharedPreferences.getInt(any(), any()) } answers {
            storedInts[firstArg()] ?: secondArg()
        }
        every { replayGainService.getSettings() } returns ReplayGainSettings(
            enabled = true,
            preferAlbumGain = false,
            preampGain = 0f
        )

        controller = AudioEffectsController(
            context = context,
            audioEffectsService = audioEffectsService,
            replayGainService = replayGainService
        )
    }

    @Test
    fun loadPreferences_loadsVoiceBoostStateAndClampsGain() {
        storedBooleans[AudioEffectsController.KEY_VOICE_BOOST_ENABLED] = true
        storedInts[AudioEffectsController.KEY_VOICE_BOOST_GAIN_MB] = OVER_LIMIT_GAIN_MB

        controller.loadPreferences()

        assertTrue(controller.currentVoiceBoostEnabled)
        assertEquals(AudioEffectsController.MAX_VOICE_BOOST_GAIN_MB, controller.currentVoiceBoostGainMb)

        storedInts[AudioEffectsController.KEY_VOICE_BOOST_GAIN_MB] = NEGATIVE_GAIN_MB
        controller.loadPreferences()

        assertEquals(AudioEffectsController.MIN_VOICE_BOOST_GAIN_MB, controller.currentVoiceBoostGainMb)
    }

    @Test
    fun setVoiceBoost_clampsPersistsAndDelegatesToService() {
        controller.setVoiceBoost(enabled = true, gainMb = OVER_LIMIT_GAIN_MB)

        assertTrue(controller.currentVoiceBoostEnabled)
        assertEquals(AudioEffectsController.MAX_VOICE_BOOST_GAIN_MB, controller.currentVoiceBoostGainMb)
        assertEquals(true, storedBooleans[AudioEffectsController.KEY_VOICE_BOOST_ENABLED])
        assertEquals(
            AudioEffectsController.MAX_VOICE_BOOST_GAIN_MB,
            storedInts[AudioEffectsController.KEY_VOICE_BOOST_GAIN_MB]
        )
        verify(exactly = 1) {
            audioEffectsService.setVoiceBoost(
                enabled = true,
                gainMb = AudioEffectsController.MAX_VOICE_BOOST_GAIN_MB
            )
        }

        val snapshot = controller.snapshot()
        assertTrue(snapshot.voiceBoostEnabled)
        assertEquals(AudioEffectsController.MAX_VOICE_BOOST_GAIN_MB, snapshot.voiceBoostGainMb)
    }

    @Test
    fun setVoiceBoost_persistsEvenWhenServiceThrows() {
        every { audioEffectsService.setVoiceBoost(any(), any()) } throws RuntimeException("Unsupported")

        controller.setVoiceBoost(enabled = true, gainMb = VALID_GAIN_MB)

        assertTrue(controller.currentVoiceBoostEnabled)
        assertEquals(VALID_GAIN_MB, controller.currentVoiceBoostGainMb)
        assertEquals(true, storedBooleans[AudioEffectsController.KEY_VOICE_BOOST_ENABLED])
        assertEquals(VALID_GAIN_MB, storedInts[AudioEffectsController.KEY_VOICE_BOOST_GAIN_MB])
    }

    @Test
    fun applyStored_appliesVoiceBoostEvenWhenEqualizerFails() {
        storedBooleans[AudioEffectsController.KEY_VOICE_BOOST_ENABLED] = true
        storedInts[AudioEffectsController.KEY_VOICE_BOOST_GAIN_MB] = STORED_GAIN_MB
        controller.loadPreferences()

        every { audioEffectsService.applyEqualizerPreset(any()) } throws UnsupportedOperationException("No EQ")

        controller.applyStored()

        verify(exactly = 1) {
            audioEffectsService.setVoiceBoost(enabled = true, gainMb = STORED_GAIN_MB)
        }
    }

    @Test
    fun loadPreferences_usesDefaultVoiceBoostValuesWhenUnset() {
        controller.loadPreferences()

        assertFalse(controller.currentVoiceBoostEnabled)
        assertEquals(AudioEffectsController.DEFAULT_VOICE_BOOST_GAIN_MB, controller.currentVoiceBoostGainMb)
    }
}
