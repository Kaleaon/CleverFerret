package com.universalmedialibrary.services.media

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Registers an accelerometer listener strictly while a timed sleep timer is active
 * and shake-to-extend is enabled. Unregisters immediately on pause, stop, completion,
 * or preference disable to keep idle battery impact at zero.
 */
@Singleton
class ShakeToExtendController internal constructor(
    private val sensorManager: SensorManager?,
    private val sleepTimerManager: SleepTimerManager,
    private val preferencesStore: AudioPlaybackPreferencesStore,
    private val hapticFeedback: () -> Unit,
    private val clockMs: () -> Long,
    scope: CoroutineScope
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        sleepTimerManager: SleepTimerManager,
        preferencesStore: AudioPlaybackPreferencesStore
    ) : this(
        sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager,
        sleepTimerManager = sleepTimerManager,
        preferencesStore = preferencesStore,
        hapticFeedback = { triggerDefaultHaptic(context) },
        clockMs = { SystemClock.elapsedRealtime() },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    )

    private val accelerometer: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    companion object {
        const val SHAKE_COOLDOWN_MS = 3_000L
        private const val HAPTIC_DURATION_MS = 80L
        private const val MIN_SENSOR_VALUES = 3
        private const val NO_SHAKE_RECORDED = Long.MIN_VALUE

        @Suppress("DEPRECATION")
        private fun triggerDefaultHaptic(context: Context) {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                try {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(
                            HAPTIC_DURATION_MS,
                            VibrationEffect.DEFAULT_AMPLITUDE
                        )
                    )
                } catch (_: SecurityException) {
                    // Gracefully skip haptics if vibration permission is revoked
                }
            }
        }
    }

    private val registrationLock = Any()

    @Volatile
    private var currentPreferences: AudioPlaybackPreferences = AudioPlaybackPreferences()

    @Volatile
    private var lastShakeTimestampMs: Long = NO_SHAKE_RECORDED

    @Volatile
    private var isRegistered: Boolean = false

    val isAccelerometerAvailable: Boolean
        get() = sensorManager != null && accelerometer != null

    val isListening: Boolean
        get() = isRegistered

    internal val sensorEventListener: SensorEventListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || event.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
            val values = event.values ?: return
            if (values.size < MIN_SENSOR_VALUES) return
            handleAcceleration(values[0], values[1], values[2])
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            // No-op
        }
    }

    init {
        scope.launch {
            combine(sleepTimerManager.state, preferencesStore.preferences) { timerState, prefs ->
                timerState to prefs
            }.collect { (timerState, prefs) ->
                currentPreferences = prefs
                updateRegistration(timerState, prefs)
            }
        }
    }

    internal fun handleAcceleration(x: Float, y: Float, z: Float) {
        val timerState = sleepTimerManager.state.value
        val prefs = currentPreferences
        if (!isTimedTimerRunning(timerState) || !prefs.shakeToExtendEnabled) {
            return
        }

        val gX = x / SensorManager.GRAVITY_EARTH
        val gY = y / SensorManager.GRAVITY_EARTH
        val gZ = z / SensorManager.GRAVITY_EARTH
        val gForce = sqrt(gX * gX + gY * gY + gZ * gZ)

        val nowMs = clockMs()
        val isOutsideCooldown = lastShakeTimestampMs == NO_SHAKE_RECORDED ||
            (nowMs - lastShakeTimestampMs) >= SHAKE_COOLDOWN_MS

        if (gForce >= prefs.shakeSensitivity && isOutsideCooldown) {
            lastShakeTimestampMs = nowMs
            sleepTimerManager.addTime(prefs.shakeExtendMinutes)
            hapticFeedback()
        }
    }

    private fun updateRegistration(
        timerState: SleepTimerState,
        prefs: AudioPlaybackPreferences
    ) {
        val shouldListen = isTimedTimerRunning(timerState) &&
            prefs.shakeToExtendEnabled &&
            isAccelerometerAvailable

        synchronized(registrationLock) {
            if (shouldListen && !isRegistered) {
                val registered = sensorManager?.registerListener(
                    sensorEventListener,
                    accelerometer,
                    SensorManager.SENSOR_DELAY_UI
                ) ?: false
                isRegistered = registered
            } else if (!shouldListen && isRegistered) {
                sensorManager?.unregisterListener(sensorEventListener)
                isRegistered = false
            }
        }
    }

    private fun isTimedTimerRunning(timerState: SleepTimerState): Boolean {
        return timerState.isActive && !timerState.isPaused && !timerState.isEndOfChapter
    }
}
