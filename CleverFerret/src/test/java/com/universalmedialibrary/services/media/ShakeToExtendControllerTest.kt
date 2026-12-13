package com.universalmedialibrary.services.media

import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShakeToExtendControllerTest {

    companion object {
        private const val INITIAL_TIMER_MINUTES = 1
        private const val DEFAULT_EXTEND_MINUTES = 10
        private const val EXTEND_SECONDS = 600L
        private const val FIFTY_FIVE_SECONDS_MS = 55_000L
        private const val SHAKE_ACCEL_MS2 = 30.0f
        private const val REST_GRAVITY_MS2 = 9.81f
        private const val START_CLOCK_MS = 10_000L
        private const val WITHIN_COOLDOWN_DELTA_MS = 1_500L
        private const val PAST_COOLDOWN_DELTA_MS = 3_001L
        private const val BASE_VOLUME = 0.85f
    }

    private lateinit var testScope: TestScope
    private lateinit var sleepTimerManager: SleepTimerManager
    private lateinit var preferencesFlow: MutableStateFlow<AudioPlaybackPreferences>
    private lateinit var preferencesStore: AudioPlaybackPreferencesStore
    private lateinit var sensorManager: SensorManager
    private lateinit var accelerometer: Sensor
    private var currentClockMs: Long = START_CLOCK_MS
    private var hapticCount: Int = 0

    @Before
    fun setUp() {
        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        sleepTimerManager = SleepTimerManager(testScope)
        preferencesFlow = MutableStateFlow(AudioPlaybackPreferences())
        preferencesStore = mockk(relaxed = true)
        every { preferencesStore.preferences } returns preferencesFlow

        sensorManager = mockk(relaxed = true)
        accelerometer = mockk(relaxed = true)
        every { sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) } returns accelerometer
        every {
            sensorManager.registerListener(any<SensorEventListener>(), eq(accelerometer), any<Int>())
        } returns true

        currentClockMs = START_CLOCK_MS
        hapticCount = 0
    }

    private fun createController(
        sensorMgr: SensorManager? = sensorManager,
        accel: Sensor? = accelerometer
    ): ShakeToExtendController {
        if (sensorMgr != null) {
            every { sensorMgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) } returns accel
        }
        return ShakeToExtendController(
            sensorManager = sensorMgr,
            sleepTimerManager = sleepTimerManager,
            preferencesStore = preferencesStore,
            hapticFeedback = { hapticCount++ },
            clockMs = { currentClockMs },
            scope = testScope
        )
    }

    @Test
    fun inactiveTimer_doesNotRegisterAccelerometer() {
        val controller = createController()
        testScope.runCurrent()

        assertTrue(controller.isAccelerometerAvailable)
        assertFalse(controller.isListening)
        verify(exactly = 0) {
            sensorManager.registerListener(any<SensorEventListener>(), any<Sensor>(), any<Int>())
        }
    }

    @Test
    fun activeTimer_registersAndUnregistersOnPauseResumeStopAndCompletion() {
        val controller = createController()
        testScope.runCurrent()

        sleepTimerManager.startTimer(durationMinutes = INITIAL_TIMER_MINUTES, onComplete = {})
        testScope.runCurrent()
        assertTrue(controller.isListening)
        verify(exactly = 1) {
            sensorManager.registerListener(
                controller.sensorEventListener,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI
            )
        }

        // Pause unregisters listener
        sleepTimerManager.pauseTimer()
        testScope.runCurrent()
        assertFalse(controller.isListening)
        verify(exactly = 1) { sensorManager.unregisterListener(controller.sensorEventListener) }

        // Resume re-registers listener
        sleepTimerManager.resumeTimer()
        testScope.runCurrent()
        assertTrue(controller.isListening)
        verify(exactly = 2) {
            sensorManager.registerListener(
                controller.sensorEventListener,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI
            )
        }

        // Stop unregisters listener
        sleepTimerManager.stopTimer()
        testScope.runCurrent()
        assertFalse(controller.isListening)
        verify(exactly = 2) { sensorManager.unregisterListener(controller.sensorEventListener) }
    }

    @Test
    fun timerCompletion_immediatelyUnregistersAccelerometer() {
        val controller = createController()
        testScope.runCurrent()

        var completed = false
        sleepTimerManager.startTimer(durationMinutes = INITIAL_TIMER_MINUTES, onComplete = { completed = true })
        testScope.runCurrent()
        assertTrue(controller.isListening)

        testScope.advanceTimeBy(60_000L)
        testScope.runCurrent()

        assertTrue(completed)
        assertFalse(controller.isListening)
        verify(exactly = 1) { sensorManager.unregisterListener(controller.sensorEventListener) }
    }

    @Test
    fun endOfChapterTimer_neverRegistersAccelerometer() {
        val controller = createController()
        testScope.runCurrent()

        sleepTimerManager.startEndOfChapterTimer(onComplete = {})
        testScope.runCurrent()

        assertFalse(controller.isListening)
        verify(exactly = 0) {
            sensorManager.registerListener(any<SensorEventListener>(), any<Sensor>(), any<Int>())
        }
    }

    @Test
    fun disablingPreference_unregistersImmediatelyEvenWhileTimerActive() {
        val controller = createController()
        testScope.runCurrent()

        sleepTimerManager.startTimer(durationMinutes = INITIAL_TIMER_MINUTES, onComplete = {})
        testScope.runCurrent()
        assertTrue(controller.isListening)

        preferencesFlow.value = preferencesFlow.value.copy(shakeToExtendEnabled = false)
        testScope.runCurrent()

        assertFalse(controller.isListening)
        verify(exactly = 1) { sensorManager.unregisterListener(controller.sensorEventListener) }
        sleepTimerManager.stopTimer()
    }

    @Test
    fun missingAccelerometer_reportsUnavailableWithoutCrashing() {
        val controller = createController(sensorMgr = sensorManager, accel = null)
        testScope.runCurrent()

        assertFalse(controller.isAccelerometerAvailable)
        sleepTimerManager.startTimer(durationMinutes = INITIAL_TIMER_MINUTES, onComplete = {})
        testScope.runCurrent()

        assertFalse(controller.isListening)
        verify(exactly = 0) {
            sensorManager.registerListener(any<SensorEventListener>(), any<Sensor>(), any<Int>())
        }
        sleepTimerManager.stopTimer()
    }

    @Test
    fun shakeDuringFadeOut_extendsTimerRestoresVolumeAndEnforcesCooldown() {
        val controller = createController()
        testScope.runCurrent()

        val volumes = mutableListOf<Float>()
        sleepTimerManager.startTimer(
            durationMinutes = INITIAL_TIMER_MINUTES,
            fadeOut = true,
            initialBaseVolume = BASE_VOLUME,
            onVolumeChange = { volumes.add(it) },
            onComplete = {}
        )
        testScope.runCurrent()

        // Advance into the last 5 seconds (fade-out active)
        testScope.advanceTimeBy(FIFTY_FIVE_SECONDS_MS)
        testScope.runCurrent()
        assertTrue(sleepTimerManager.shouldFadeOut())
        assertEquals(5L, sleepTimerManager.state.value.remainingSeconds)

        // Sub-threshold gravity at rest does nothing
        controller.handleAcceleration(0f, 0f, REST_GRAVITY_MS2)
        assertEquals(5L, sleepTimerManager.state.value.remainingSeconds)
        assertEquals(0, hapticCount)

        // First shake extends by configured 10 minutes and restores full volume
        controller.handleAcceleration(SHAKE_ACCEL_MS2, 0f, 0f)
        assertEquals(5L + EXTEND_SECONDS, sleepTimerManager.state.value.remainingSeconds)
        assertFalse(sleepTimerManager.shouldFadeOut())
        assertEquals(BASE_VOLUME, volumes.last(), 0.001f)
        assertEquals(1, hapticCount)

        // Duplicate shake within 3 seconds is ignored
        currentClockMs += WITHIN_COOLDOWN_DELTA_MS
        controller.handleAcceleration(SHAKE_ACCEL_MS2, 0f, 0f)
        assertEquals(5L + EXTEND_SECONDS, sleepTimerManager.state.value.remainingSeconds)
        assertEquals(1, hapticCount)

        // Shake after 3-second cooldown extends again
        currentClockMs += PAST_COOLDOWN_DELTA_MS
        controller.handleAcceleration(SHAKE_ACCEL_MS2, 0f, 0f)
        assertEquals(5L + (EXTEND_SECONDS * 2L), sleepTimerManager.state.value.remainingSeconds)
        assertEquals(2, hapticCount)
        assertEquals(DEFAULT_EXTEND_MINUTES, preferencesFlow.value.shakeExtendMinutes)

        sleepTimerManager.stopTimer()
    }
}
