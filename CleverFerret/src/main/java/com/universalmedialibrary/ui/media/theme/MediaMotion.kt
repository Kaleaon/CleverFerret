package com.universalmedialibrary.ui.media.theme

import android.animation.ValueAnimator
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * Shared motion tokens/specs for media surfaces.
 */
object MediaMotion {
    private const val SECTION_DURATION_MS = 220
    private const val SECTION_BASE_STAGGER_MS = 45
    private const val SECTION_STAGGER_CAP_MS = 180
    private const val SECTION_SLIDE_OFFSET_DIVISOR = 10

    fun isReducedMotionEnabled(): Boolean = try {
        !ValueAnimator.areAnimatorsEnabled()
    } catch (e: Throwable) {
        false
    }

    fun sectionEnter(sectionIndex: Int, reducedMotionEnabled: Boolean): EnterTransition {
        if (reducedMotionEnabled) return EnterTransition.None
        val delay = (sectionIndex * SECTION_BASE_STAGGER_MS).coerceAtMost(SECTION_STAGGER_CAP_MS)
        return fadeIn(
            animationSpec = tween(durationMillis = SECTION_DURATION_MS, delayMillis = delay)
        ) + slideInVertically(
            animationSpec = tween(durationMillis = SECTION_DURATION_MS, delayMillis = delay),
            initialOffsetY = { fullHeight -> fullHeight / SECTION_SLIDE_OFFSET_DIVISOR }
        )
    }

    fun sectionExit(reducedMotionEnabled: Boolean): ExitTransition {
        if (reducedMotionEnabled) return ExitTransition.None
        return fadeOut(animationSpec = tween(durationMillis = SECTION_DURATION_MS / 2)) +
            slideOutVertically(
                animationSpec = tween(durationMillis = SECTION_DURATION_MS / 2),
                targetOffsetY = { fullHeight -> fullHeight / 20 }
            )
    }
}

val LocalReduceMotion = com.universalmedialibrary.ui.theme.LocalReduceMotion

@Composable
fun isReducedMotionEnabled(): Boolean =
    LocalReduceMotion.current || MediaMotion.isReducedMotionEnabled()

/**
 * Reusable motion-aware infinite float animation.
 * Returns a static [staticValue] without starting an infinite transition when [LocalReduceMotion] is active.
 */
@Composable
fun rememberMotionAwareInfiniteFloat(
    initialValue: Float,
    targetValue: Float,
    animationSpec: InfiniteRepeatableSpec<Float>,
    staticValue: Float = initialValue,
    label: String = "motionAwareFloat"
): State<Float> {
    if (LocalReduceMotion.current) {
        return rememberUpdatedState(staticValue)
    }
    val infiniteTransition = rememberInfiniteTransition(label = label)
    return infiniteTransition.animateFloat(
        initialValue = initialValue,
        targetValue = targetValue,
        animationSpec = animationSpec,
        label = label
    )
}

/**
 * Reusable motion-aware list of infinite float animations sharing a single [rememberInfiniteTransition].
 * Returns static [staticValue] states when [LocalReduceMotion] is active.
 */
@Suppress("LongParameterList")
@Composable
fun rememberMotionAwareInfiniteFloatList(
    count: Int,
    initialValue: Float,
    targetValue: Float,
    staticValue: Float = initialValue,
    label: String = "motionAwareFloatList",
    animationSpecForIndex: (Int) -> InfiniteRepeatableSpec<Float>
): List<State<Float>> {
    if (LocalReduceMotion.current) {
        val staticState = rememberUpdatedState(staticValue)
        return remember(count, staticState) { List(count) { staticState } }
    }
    val infiniteTransition = rememberInfiniteTransition(label = label)
    return List(count) { index ->
        infiniteTransition.animateFloat(
            initialValue = initialValue,
            targetValue = targetValue,
            animationSpec = animationSpecForIndex(index),
            label = "${label}_$index"
        )
    }
}
