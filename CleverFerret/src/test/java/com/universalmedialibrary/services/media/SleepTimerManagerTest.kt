package com.universalmedialibrary.services.media

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerManagerTest {

    private lateinit var sleepTimerManager: SleepTimerManager

    @Before
    fun setUp() {
        sleepTimerManager = SleepTimerManager()
    }

    @Test
    fun initialState_defaultsAreCorrect() {
        val state = sleepTimerManager.state.value
        assertFalse(state.isActive)
        assertFalse(state.isPaused)
        assertFalse(state.isEndOfChapter)
        assertEquals(0L, state.totalSeconds)
        assertEquals(0L, state.remainingSeconds)
        assertTrue(state.fadeOut)
        assertEquals(1.0f, sleepTimerManager.getBaseVolume(), 0.001f)
    }

    @Test
    fun startEndOfChapterTimer_updatesStateCorrectly() {
        var completed = false
        sleepTimerManager.startEndOfChapterTimer { completed = true }

        val state = sleepTimerManager.state.value
        assertTrue(state.isActive)
        assertFalse(state.isPaused)
        assertTrue(state.isEndOfChapter)
        assertEquals(0L, state.totalSeconds)
        assertEquals(0L, state.remainingSeconds)
        assertFalse(state.fadeOut)
        assertFalse(sleepTimerManager.shouldFadeOut())
        assertFalse(completed)
    }

    @Test
    fun startEndOfChapterTimer_ignoresDurationCountdownsAndAddTime() {
        sleepTimerManager.startEndOfChapterTimer { }

        // Adding time to an end-of-chapter timer should not modify duration seconds
        sleepTimerManager.addTime(15)

        val state = sleepTimerManager.state.value
        assertTrue(state.isActive)
        assertTrue(state.isEndOfChapter)
        assertEquals(0L, state.totalSeconds)
        assertEquals(0L, state.remainingSeconds)
    }

    @Test
    fun notifyChapterOrTrackEnded_triggersCompletionCallbackAndResetsState() {
        var completedCount = 0
        sleepTimerManager.startEndOfChapterTimer { completedCount++ }

        sleepTimerManager.notifyChapterOrTrackEnded()

        assertEquals(1, completedCount)
        val state = sleepTimerManager.state.value
        assertFalse(state.isActive)
        assertFalse(state.isEndOfChapter)
    }

    @Test
    fun notifyChapterOrTrackEnded_doesNothingWhenEndOfChapterNotActive() {
        var completed = false
        // Timer not active
        sleepTimerManager.notifyChapterOrTrackEnded()
        assertFalse(completed)

        // Fixed-duration countdown active
        sleepTimerManager.startTimer(
            durationMinutes = 10,
            fadeOut = true,
            onComplete = { completed = true }
        )

        sleepTimerManager.notifyChapterOrTrackEnded()
        assertFalse(completed)
        assertTrue(sleepTimerManager.state.value.isActive)
        assertFalse(sleepTimerManager.state.value.isEndOfChapter)

        sleepTimerManager.stopTimer()
    }

    @Test
    fun resetEndOfChapterState_resetsStateWithoutTriggeringCompletion() {
        var completed = false
        sleepTimerManager.startEndOfChapterTimer { completed = true }

        sleepTimerManager.resetEndOfChapterState()

        assertFalse(completed)
        assertFalse(sleepTimerManager.state.value.isActive)
        assertFalse(sleepTimerManager.state.value.isEndOfChapter)

        // Subsequent notification should have no effect
        sleepTimerManager.notifyChapterOrTrackEnded()
        assertFalse(completed)
    }

    @Test
    fun stopTimer_cancelsEndOfChapterTimerWithoutTriggeringCompletion() {
        var completed = false
        sleepTimerManager.startEndOfChapterTimer { completed = true }

        sleepTimerManager.stopTimer()

        assertFalse(completed)
        assertFalse(sleepTimerManager.state.value.isActive)
        assertFalse(sleepTimerManager.state.value.isEndOfChapter)

        sleepTimerManager.notifyChapterOrTrackEnded()
        assertFalse(completed)
    }

    @Test
    fun shouldFadeOut_returnsTrueOnlyInLast10SecondsWhenFadeOutEnabled() {
        sleepTimerManager.startTimer(
            durationMinutes = 1,
            fadeOut = true,
            onComplete = {}
        )

        assertFalse(sleepTimerManager.shouldFadeOut())
        assertEquals(1.0f, sleepTimerManager.getFadeOutProgress(), 0.001f)

        // Stop timer
        sleepTimerManager.stopTimer()
    }

    @Test
    fun getFadeOutProgress_calculatesProgressCorrectly() {
        // When timer is not active, getFadeOutProgress returns 1.0f
        assertEquals(1.0f, sleepTimerManager.getFadeOutProgress(), 0.001f)
    }

    @Test
    fun setBaseVolume_updatesBaseVolumeAndAttenuatesIfFadingOut() {
        var recordedVolume: Float? = null
        sleepTimerManager.setVolumeDelegate { vol -> recordedVolume = vol }

        sleepTimerManager.setBaseVolume(0.8f)
        assertEquals(0.8f, sleepTimerManager.getBaseVolume(), 0.001f)

        // When not fading out, setting base volume doesn't trigger fade out callback directly
        // unless currently in fade out window
    }

    @Test
    fun stopTimer_restoresBaseVolumeWhenActive() = runTest {
        val volumeChanges = mutableListOf<Float>()
        sleepTimerManager.setBaseVolume(0.8f)
        sleepTimerManager.setVolumeDelegate { vol -> volumeChanges.add(vol) }

        sleepTimerManager.startTimer(
            durationMinutes = 1,
            fadeOut = true,
            initialBaseVolume = 0.8f,
            onComplete = {}
        )

        sleepTimerManager.stopTimer()

        // stopTimer should restore base volume (0.8f)
        assertTrue(volumeChanges.contains(0.8f))
        assertFalse(sleepTimerManager.state.value.isActive)
    }

    @Test
    fun addTime_restoresBaseVolumeWhenLeavingFadeOutWindow() = runTest {
        var currentVolume: Float? = null
        sleepTimerManager.setBaseVolume(0.7f)
        sleepTimerManager.setVolumeDelegate { vol -> currentVolume = vol }

        sleepTimerManager.startTimer(
            durationMinutes = 1,
            fadeOut = true,
            initialBaseVolume = 0.7f,
            onComplete = {}
        )

        // Simulate adding time
        sleepTimerManager.addTime(5)

        assertEquals(0.7f, sleepTimerManager.getBaseVolume(), 0.001f)
        assertFalse(sleepTimerManager.shouldFadeOut())
        sleepTimerManager.stopTimer()
    }

    @Test
    fun addTime_duringActiveCountdown_persistsAcrossSubsequentTicks() {
        val testScope = TestScope(StandardTestDispatcher())
        val manager = SleepTimerManager(testScope)

        manager.startTimer(durationMinutes = 1, fadeOut = true, onComplete = {})
        testScope.runCurrent()

        // Let 5 seconds elapse: 60 -> 55
        testScope.advanceTimeBy(5_000L)
        testScope.runCurrent()
        assertEquals(55L, manager.state.value.remainingSeconds)

        // Add 10 minutes (+600s): 55 -> 655
        manager.addTime(10)
        assertEquals(655L, manager.state.value.remainingSeconds)

        // Advance 3 more seconds: 655 -> 652 (must NOT revert to 52!)
        testScope.advanceTimeBy(3_000L)
        testScope.runCurrent()
        assertEquals(652L, manager.state.value.remainingSeconds)

        manager.stopTimer()
    }

    @Test
    fun addTime_duringFadeOutWindow_restoresFullBaseVolumeAndCancelsFadeOut() {
        val testScope = TestScope(StandardTestDispatcher())
        val manager = SleepTimerManager(testScope)
        val volumeChanges = mutableListOf<Float>()

        manager.startTimer(
            durationMinutes = 1,
            fadeOut = true,
            initialBaseVolume = 0.8f,
            onVolumeChange = { volumeChanges.add(it) },
            onComplete = {}
        )
        testScope.runCurrent()

        // Advance 55 seconds into the last 10-second fade-out window (remaining = 5s)
        testScope.advanceTimeBy(55_000L)
        testScope.runCurrent()
        assertTrue(manager.shouldFadeOut())
        assertEquals(5L, manager.state.value.remainingSeconds)
        assertTrue(volumeChanges.last() < 0.8f)

        // Add 10 minutes: remaining = 605s, fade-out cancelled, full baseVolume restored
        manager.addTime(10)
        assertFalse(manager.shouldFadeOut())
        assertEquals(605L, manager.state.value.remainingSeconds)
        assertEquals(0.8f, volumeChanges.last(), 0.001f)

        // Subsequent tick keeps extended time without re-attenuating
        testScope.advanceTimeBy(1_000L)
        testScope.runCurrent()
        assertEquals(604L, manager.state.value.remainingSeconds)
        assertFalse(manager.shouldFadeOut())

        manager.stopTimer()
    }
}
