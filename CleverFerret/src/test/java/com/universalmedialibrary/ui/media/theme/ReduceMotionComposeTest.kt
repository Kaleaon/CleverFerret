package com.universalmedialibrary.ui.media.theme

import android.app.Application
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import com.universalmedialibrary.ui.components.rememberInfiniteRotation
import com.universalmedialibrary.ui.theme.AncientArchitectTheme
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import com.universalmedialibrary.ui.theme.CleverFerretUnifiedTheme
import com.universalmedialibrary.ui.theme.UnifiedCleverFerretTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReduceMotionComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun rememberMotionAwareInfiniteFloat_returnsStaticValueWhenReduceMotionEnabled() {
        var observed = -1f
        composeTestRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                val state = rememberMotionAwareInfiniteFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    staticValue = 42f,
                    label = "testFloat"
                )
                observed = state.value
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(42f, observed, 0.0001f)
    }

    @Test
    fun rememberMotionAwareInfiniteFloatList_returnsStaticValuesWhenReduceMotionEnabled() {
        var observed: List<Float> = emptyList()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                val states = rememberMotionAwareInfiniteFloatList(
                    count = 4,
                    initialValue = 0.2f,
                    targetValue = 1f,
                    staticValue = 0.45f,
                    label = "testBars"
                ) { index ->
                    infiniteRepeatable(
                        animation = tween(durationMillis = 900 + index * 35, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    )
                }
                observed = states.map { it.value }
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(listOf(0.45f, 0.45f, 0.45f, 0.45f), observed)
    }

    @Test
    fun rememberInfiniteRotation_returnsZeroWhenReduceMotionEnabled() {
        var observed = -1f
        composeTestRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                observed = rememberInfiniteRotation(durationMillis = 1000)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(0f, observed, 0.0001f)
    }

    @Test
    fun themeRoots_propagateReduceMotionToLocalReduceMotion() {
        var unifiedTrue = false
        var unifiedFalse = true
        var cfTrue = false
        var ancientTrue = false
        var legacyUnifiedTrue = false
        var helperReduced = false

        composeTestRule.setContent {
            UnifiedCleverFerretTheme(reduceMotion = true) {
                unifiedTrue = LocalReduceMotion.current
                helperReduced = isReducedMotionEnabled()
            }
            UnifiedCleverFerretTheme(reduceMotion = false) {
                unifiedFalse = LocalReduceMotion.current
            }
            CleverFerretTheme(reduceMotion = true) {
                cfTrue = LocalReduceMotion.current
            }
            AncientArchitectTheme(reduceMotion = true) {
                ancientTrue = LocalReduceMotion.current
            }
            CleverFerretUnifiedTheme(reduceMotion = true) {
                legacyUnifiedTrue = LocalReduceMotion.current
            }
        }
        composeTestRule.waitForIdle()

        assertTrue(unifiedTrue)
        assertTrue(helperReduced)
        assertFalse(unifiedFalse)
        assertTrue(cfTrue)
        assertTrue(ancientTrue)
        assertTrue(legacyUnifiedTrue)
    }
}
