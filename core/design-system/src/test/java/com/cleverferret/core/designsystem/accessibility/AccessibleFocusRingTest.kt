package com.cleverferret.core.designsystem.accessibility

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibleFocusRingTest {

    @Test
    fun defaults_meetWcagFocusVisibleThresholds() {
        assertEquals(2.dp, AccessibleFocusRingDefaults.BorderWidth)
        assertEquals(3.0f, AccessibleFocusRingDefaults.MinContrastRatio)
    }

    @Test
    fun calculateFocusContrastRatio_blackOnWhiteIs21To1() {
        val ratio = calculateFocusContrastRatio(Color.Black, Color.White)
        assertEquals(21.0f, ratio, 0.05f)
    }

    @Test
    fun resolveContrastSafeFocusColor_keepsPreferredWhenContrastSufficient() {
        val accent = Color(0xFFFFD166)
        val surface = Color(0xFF14233F)

        val resolved = resolveContrastSafeFocusColor(
            preferredColor = accent,
            surfaceColor = surface,
            fallbackColor = Color(0xFFF5EFD0),
        )

        assertEquals(accent, resolved)
        assertTrue(calculateFocusContrastRatio(resolved, surface) >= AccessibleFocusRingDefaults.MinContrastRatio)
    }

    @Test
    fun resolveContrastSafeFocusColor_fallsBackWhenPreferredContrastTooLow() {
        val lowContrastAccent = Color(0xFF22252F)
        val surface = Color(0xFF1A1C25)
        val onSurface = Color(0xFFE4E4E7)

        val resolved = resolveContrastSafeFocusColor(
            preferredColor = lowContrastAccent,
            surfaceColor = surface,
            fallbackColor = onSurface,
        )

        assertEquals(onSurface, resolved)
        assertTrue(calculateFocusContrastRatio(resolved, surface) >= AccessibleFocusRingDefaults.MinContrastRatio)
    }

    @Test
    fun resolveContrastSafeFocusColor_usesWhiteOrBlackWhenFallbackAlsoTooLow() {
        val darkSurface = Color(0xFF121212)
        val resolvedDark = resolveContrastSafeFocusColor(
            preferredColor = Color(0xFF1A1A1A),
            surfaceColor = darkSurface,
            fallbackColor = Color(0xFF202020),
        )
        assertEquals(Color.White, resolvedDark)

        val lightSurface = Color(0xFFF8F8F8)
        val resolvedLight = resolveContrastSafeFocusColor(
            preferredColor = Color(0xFFEEEEEE),
            surfaceColor = lightSurface,
            fallbackColor = Color(0xFFE0E0E0),
        )
        assertEquals(Color.Black, resolvedLight)
    }
}
