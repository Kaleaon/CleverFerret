package com.universalmedialibrary.services.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sleep Timer Manager for media playback
 * 
 * Provides sleep timer functionality for audiobooks, podcasts, and music.
 * Features:
 * - Customizable duration
 * - Pause/resume capability
 * - Countdown display
 * - Fade-out option
 */
@Singleton
class SleepTimerManager internal constructor(
    private val scope: CoroutineScope
) {

    @Inject
    constructor() : this(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    companion object {
        private const val SECONDS_PER_MINUTE = 60L
        private const val TICK_INTERVAL_MS = 1000L
        private const val PAUSED_POLL_INTERVAL_MS = 100L
        private const val FADE_OUT_WINDOW_SECONDS = 10L
        private const val FADE_OUT_WINDOW_FLOAT = 10f
    }

    private val stateLock = Any()
    private var timerJob: Job? = null
    private var endOfChapterCallback: (() -> Unit)? = null

    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    var onVolumeChange: ((Float) -> Unit)? = null
    private var baseVolume: Float = 1.0f

    /**
     * Set a registerable volume delegate callback
     */
    fun setVolumeDelegate(delegate: ((Float) -> Unit)?) {
        this.onVolumeChange = delegate
    }

    /**
     * Set base volume and adjust attenuated volume immediately if currently fading out
     */
    fun setBaseVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        val attenuated: Float? = synchronized(stateLock) {
            baseVolume = clamped
            if (shouldFadeOutLocked(_state.value)) {
                baseVolume * getFadeOutProgressLocked(_state.value)
            } else {
                null
            }
        }
        attenuated?.let { onVolumeChange?.invoke(it) }
    }

    /**
     * Get current base volume
     */
    fun getBaseVolume(): Float = synchronized(stateLock) { baseVolume }

    /**
     * Start sleep timer
     * @param durationMinutes Timer duration in minutes
     * @param fadeOut Whether to fade out audio before stopping
     * @param initialBaseVolume Initial user volume to store as base volume
     * @param onVolumeChange Callback when volume is adjusted during fade out
     * @param onComplete Callback when timer completes
     */
    fun startTimer(
        durationMinutes: Int,
        fadeOut: Boolean = true,
        initialBaseVolume: Float = 1.0f,
        onVolumeChange: ((Float) -> Unit)? = null,
        onComplete: () -> Unit
    ) {
        stopTimer()

        val durationSeconds = (durationMinutes * SECONDS_PER_MINUTE).coerceAtLeast(0L)
        val initialVolumeToApply: Float? = synchronized(stateLock) {
            if (onVolumeChange != null) {
                this.onVolumeChange = onVolumeChange
            }
            this.baseVolume = initialBaseVolume.coerceIn(0f, 1f)
            _state.value = SleepTimerState(
                isActive = durationSeconds > 0L,
                isPaused = false,
                totalSeconds = durationSeconds,
                remainingSeconds = durationSeconds,
                fadeOut = fadeOut
            )
            if (shouldFadeOutLocked(_state.value)) {
                this.baseVolume * getFadeOutProgressLocked(_state.value)
            } else {
                null
            }
        }

        if (durationSeconds == 0L) {
            this.onVolumeChange?.invoke(getBaseVolume())
            onComplete()
            return
        }

        initialVolumeToApply?.let { this.onVolumeChange?.invoke(it) }
        launchCountdownLoop(onComplete)
    }

    private fun launchCountdownLoop(onComplete: () -> Unit) {
        timerJob = scope.launch {
            var running = true
            while (isActive && running) {
                val snapshot = synchronized(stateLock) { _state.value }
                if (!snapshot.isActive || snapshot.isEndOfChapter || snapshot.remainingSeconds <= 0L) {
                    running = false
                } else if (snapshot.isPaused) {
                    delay(PAUSED_POLL_INTERVAL_MS)
                } else {
                    delay(TICK_INTERVAL_MS)
                    if (processTick(onComplete)) {
                        running = false
                    }
                }
            }
        }
    }

    private fun processTick(onComplete: () -> Unit): Boolean {
        var shouldComplete = false
        var volumeToApply: Float? = null

        synchronized(stateLock) {
            val current = _state.value
            if (!current.isActive || current.isEndOfChapter || current.isPaused) {
                return false
            }
            val updatedRemaining = (current.remainingSeconds - 1L).coerceAtLeast(0L)
            if (updatedRemaining == 0L) {
                _state.value = current.copy(
                    isActive = false,
                    remainingSeconds = 0L
                )
                volumeToApply = baseVolume
                shouldComplete = true
            } else {
                val updated = current.copy(remainingSeconds = updatedRemaining)
                _state.value = updated
                if (shouldFadeOutLocked(updated)) {
                    volumeToApply = baseVolume * getFadeOutProgressLocked(updated)
                }
            }
        }

        volumeToApply?.let { this.onVolumeChange?.invoke(it) }
        if (shouldComplete) {
            onComplete()
        }
        return shouldComplete
    }

    /**
     * Pause the timer
     */
    fun pauseTimer() {
        synchronized(stateLock) {
            if (_state.value.isActive) {
                _state.value = _state.value.copy(isPaused = true)
            }
        }
    }

    /**
     * Resume the timer
     */
    fun resumeTimer() {
        synchronized(stateLock) {
            if (_state.value.isActive && _state.value.isPaused) {
                _state.value = _state.value.copy(isPaused = false)
            }
        }
    }

    /**
     * Start end-of-chapter/episode sleep timer
     * @param onComplete Callback when the current chapter or track ends
     */
    fun startEndOfChapterTimer(onComplete: () -> Unit) {
        stopTimer()
        synchronized(stateLock) {
            this.endOfChapterCallback = onComplete
            _state.value = SleepTimerState(
                isActive = true,
                isPaused = false,
                isEndOfChapter = true,
                totalSeconds = 0,
                remainingSeconds = 0,
                fadeOut = false
            )
        }
    }

    /**
     * Notify that a chapter or media track has finished playing
     */
    fun notifyChapterOrTrackEnded() {
        val callback = synchronized(stateLock) {
            if (_state.value.isActive && _state.value.isEndOfChapter) {
                endOfChapterCallback
            } else {
                null
            }
        }
        if (callback != null) {
            stopTimer()
            callback.invoke()
        }
    }

    /**
     * Reset end-of-chapter timer state without executing completion callback
     */
    fun resetEndOfChapterState() {
        val isEndOfChapterActive = synchronized(stateLock) {
            _state.value.isActive && _state.value.isEndOfChapter
        }
        if (isEndOfChapterActive) {
            stopTimer()
        }
    }

    /**
     * Stop and cancel the timer
     */
    fun stopTimer() {
        val volumeToRestore: Float? = synchronized(stateLock) {
            val wasActive = _state.value.isActive
            timerJob?.cancel()
            timerJob = null
            endOfChapterCallback = null
            _state.value = SleepTimerState()
            if (wasActive) baseVolume else null
        }
        volumeToRestore?.let { onVolumeChange?.invoke(it) }
    }

    /**
     * Add time to the current timer
     * @param additionalMinutes Minutes to add
     */
    fun addTime(additionalMinutes: Int) {
        if (additionalMinutes <= 0) return
        val volumeToRestore: Float? = synchronized(stateLock) {
            val current = _state.value
            if (!current.isActive || current.isEndOfChapter) {
                return
            }
            val wasFadingOut = shouldFadeOutLocked(current)
            val additionalSeconds = additionalMinutes * SECONDS_PER_MINUTE
            val updated = current.copy(
                totalSeconds = current.totalSeconds + additionalSeconds,
                remainingSeconds = current.remainingSeconds + additionalSeconds
            )
            _state.value = updated
            if (wasFadingOut && !shouldFadeOutLocked(updated)) baseVolume else null
        }
        volumeToRestore?.let { onVolumeChange?.invoke(it) }
    }

    /**
     * Get formatted time remaining as MM:SS
     */
    fun getFormattedTimeRemaining(): String {
        val seconds = _state.value.remainingSeconds
        val minutes = seconds / SECONDS_PER_MINUTE
        val secs = seconds % SECONDS_PER_MINUTE
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, secs)
    }

    /**
     * Check if timer should trigger fade out
     * Fade out starts in the last 10 seconds
     */
    fun shouldFadeOut(): Boolean = synchronized(stateLock) {
        shouldFadeOutLocked(_state.value)
    }

    /**
     * Get fade out progress (0.0 to 1.0)
     * Returns 1.0 (full volume) to 0.0 (silent) over last 10 seconds
     */
    fun getFadeOutProgress(): Float = synchronized(stateLock) {
        getFadeOutProgressLocked(_state.value)
    }

    private fun shouldFadeOutLocked(state: SleepTimerState): Boolean {
        return state.fadeOut &&
            state.isActive &&
            !state.isEndOfChapter &&
            state.remainingSeconds <= FADE_OUT_WINDOW_SECONDS
    }

    private fun getFadeOutProgressLocked(state: SleepTimerState): Float {
        if (!shouldFadeOutLocked(state)) return 1.0f
        return (state.remainingSeconds / FADE_OUT_WINDOW_FLOAT).coerceIn(0f, 1f)
    }
}

/**
 * State of the sleep timer
 */
data class SleepTimerState(
    val isActive: Boolean = false,
    val isPaused: Boolean = false,
    val isEndOfChapter: Boolean = false,
    val totalSeconds: Long = 0,
    val remainingSeconds: Long = 0,
    val fadeOut: Boolean = true
) {
    val progressPercentage: Float
        get() = if (totalSeconds > 0) {
            ((totalSeconds - remainingSeconds).toFloat() / totalSeconds) * 100f
        } else 0f
    
    val minutesRemaining: Int
        get() = (remainingSeconds / 60).toInt()
    
    val secondsRemaining: Int
        get() = (remainingSeconds % 60).toInt()
}
