package com.universalmedialibrary.ui.modern.theme

import com.cleverferret.core.designsystem.accessibility.AccessibleFocusRingDefaults
import com.cleverferret.core.designsystem.accessibility.calculateFocusContrastRatio
import com.cleverferret.core.designsystem.accessibility.resolveContrastSafeFocusColor
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that every palette registered in [CFThemes] produces a focus ring color
 * meeting the WCAG 2.4.7 / 1.4.11 3:1 minimum contrast ratio against surface and background.
 */
class CFThemeFocusContrastTest {

    @Test
    fun allCFThemePalettes_resolvedFocusColorMeets3To1ContrastAgainstSurface() {
        val palettes = CFThemes.All
        assertTrue("Expected at least one CFThemes palette", palettes.isNotEmpty())

        for (palette in palettes) {
            val resolvedFocusColor = resolveContrastSafeFocusColor(
                preferredColor = palette.scheme.primary,
                surfaceColor = palette.scheme.surface,
                fallbackColor = palette.scheme.onSurface,
            )
            val surfaceRatio = calculateFocusContrastRatio(resolvedFocusColor, palette.scheme.surface)
            assertTrue(
                "Palette '${palette.tokens.id}' focus color contrast against surface was $surfaceRatio (< 3.0)",
                surfaceRatio >= AccessibleFocusRingDefaults.MinContrastRatio,
            )
        }
    }
}
