package com.cleverferret.core.designsystem.accessibility

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val LUMINANCE_OFFSET = 0.05f
private const val DEFAULT_BORDER_WIDTH_DP = 2
private const val DEFAULT_CORNER_RADIUS_DP = 8
private const val MIN_WCAG_FOCUS_CONTRAST_RATIO = 3.0f

/**
 * Default visual parameters for [Modifier.accessibleFocusRing], aligned with WCAG 2.4.7
 * Focus Visible and WCAG 1.4.11 Non-text Contrast (3:1 minimum).
 */
object AccessibleFocusRingDefaults {
    val BorderWidth: Dp = DEFAULT_BORDER_WIDTH_DP.dp
    val CornerRadius: Dp = DEFAULT_CORNER_RADIUS_DP.dp
    const val MinContrastRatio: Float = MIN_WCAG_FOCUS_CONTRAST_RATIO
}

/**
 * Computes WCAG 2.x relative contrast ratio between two opaque colors.
 */
fun calculateFocusContrastRatio(foreground: Color, background: Color): Float {
    val fgLum = foreground.luminance()
    val bgLum = background.luminance()
    val lighter = maxOf(fgLum, bgLum)
    val darker = minOf(fgLum, bgLum)
    return (lighter + LUMINANCE_OFFSET) / (darker + LUMINANCE_OFFSET)
}

/**
 * Returns [preferredColor] when it meets [minContrastRatio] against [surfaceColor];
 * otherwise falls back to [fallbackColor] or a high-contrast black/white color.
 */
fun resolveContrastSafeFocusColor(
    preferredColor: Color,
    surfaceColor: Color,
    fallbackColor: Color? = null,
    minContrastRatio: Float = AccessibleFocusRingDefaults.MinContrastRatio,
): Color {
    if (calculateFocusContrastRatio(preferredColor, surfaceColor) >= minContrastRatio) {
        return preferredColor
    }
    if (fallbackColor != null &&
        calculateFocusContrastRatio(fallbackColor, surfaceColor) >= minContrastRatio
    ) {
        return fallbackColor
    }
    val whiteContrast = calculateFocusContrastRatio(Color.White, surfaceColor)
    val blackContrast = calculateFocusContrastRatio(Color.Black, surfaceColor)
    return if (whiteContrast >= blackContrast) Color.White else Color.Black
}

/**
 * Observes focus state and renders a high-contrast outer focus ring matching theme accent colors
 * when focused via physical keyboard or D-pad navigation.
 *
 * When [interactionSource] is supplied, focus state is observed via
 * [InteractionSource.collectIsFocusedAsState] without creating extra focus nodes.
 * Otherwise, focus state is tracked via [Modifier.onFocusChanged] backed by a remembered state.
 */
fun Modifier.accessibleFocusRing(
    interactionSource: InteractionSource? = null,
    shape: Shape = RoundedCornerShape(AccessibleFocusRingDefaults.CornerRadius),
    focusColor: Color? = null,
    borderWidth: Dp = AccessibleFocusRingDefaults.BorderWidth,
    enabled: Boolean = true,
): Modifier = composed {
    val colorScheme = MaterialTheme.colorScheme
    val resolvedFocusColor = remember(focusColor, colorScheme.primary, colorScheme.surface, colorScheme.onSurface) {
        val preferred = focusColor ?: colorScheme.primary
        resolveContrastSafeFocusColor(
            preferredColor = preferred,
            surfaceColor = colorScheme.surface,
            fallbackColor = colorScheme.onSurface,
        )
    }

    if (interactionSource != null) {
        val isFocused by interactionSource.collectIsFocusedAsState()
        this.then(
            if (enabled && isFocused && borderWidth > 0.dp) {
                Modifier.border(
                    width = borderWidth,
                    color = resolvedFocusColor,
                    shape = shape,
                )
            } else {
                Modifier
            }
        )
    } else {
        var isFocused by remember { mutableStateOf(false) }
        this
            .onFocusChanged { focusState ->
                isFocused = focusState.isFocused
            }
            .then(
                if (enabled && isFocused && borderWidth > 0.dp) {
                    Modifier.border(
                        width = borderWidth,
                        color = resolvedFocusColor,
                        shape = shape,
                    )
                } else {
                    Modifier
                }
            )
    }
}
