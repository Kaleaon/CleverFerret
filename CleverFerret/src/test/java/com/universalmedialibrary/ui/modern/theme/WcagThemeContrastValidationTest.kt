package com.universalmedialibrary.ui.modern.theme

import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN_OUTLINE_CONTRAST = 3.0f
private const val MIN_DYNAMIC_THEME_COUNT = 28
private const val MAX_PER_PALETTE_MS = 5.0
private const val NANOS_PER_MS = 1_000_000.0

class WcagThemeContrastValidationTest {

    @Test
    fun roseGold_outlineAndOutlineVariant_meetNonTextContrastAgainstSurfaceAndSurfaceVariant() {
        val scheme = CFThemes.RoseGold.scheme
        val outlineSurface = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surface)
        val outlineSurfaceVariant = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surfaceVariant)
        val outlineVariantSurface = WcagContrastCorrector.contrastRatio(scheme.outlineVariant, scheme.surface)
        val outlineVariantSurfaceVariant = WcagContrastCorrector.contrastRatio(
            scheme.outlineVariant,
            scheme.surfaceVariant
        )

        assertTrue("Rose Gold outline vs surface must be >= 3.0:1, got $outlineSurface", outlineSurface >= MIN_OUTLINE_CONTRAST)
        assertTrue(
            "Rose Gold outline vs surfaceVariant must be >= 3.0:1, got $outlineSurfaceVariant",
            outlineSurfaceVariant >= MIN_OUTLINE_CONTRAST
        )
        assertTrue(
            "Rose Gold outlineVariant vs surface must be >= 3.0:1, got $outlineVariantSurface",
            outlineVariantSurface >= MIN_OUTLINE_CONTRAST
        )
        assertTrue(
            "Rose Gold outlineVariant vs surfaceVariant must be >= 3.0:1, got $outlineVariantSurfaceVariant",
            outlineVariantSurfaceVariant >= MIN_OUTLINE_CONTRAST
        )
    }

    @Test
    fun midnightAmber_outlineAndOutlineVariant_meetNonTextContrastAgainstSurfaceAndSurfaceVariant() {
        val scheme = CFThemes.MidnightAmber.scheme
        val outlineSurface = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surface)
        val outlineSurfaceVariant = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surfaceVariant)
        val outlineVariantSurface = WcagContrastCorrector.contrastRatio(scheme.outlineVariant, scheme.surface)
        val outlineVariantSurfaceVariant = WcagContrastCorrector.contrastRatio(
            scheme.outlineVariant,
            scheme.surfaceVariant
        )

        assertTrue(
            "Midnight Amber outline vs surface must be >= 3.0:1, got $outlineSurface",
            outlineSurface >= MIN_OUTLINE_CONTRAST
        )
        assertTrue(
            "Midnight Amber outline vs surfaceVariant must be >= 3.0:1, got $outlineSurfaceVariant",
            outlineSurfaceVariant >= MIN_OUTLINE_CONTRAST
        )
        assertTrue(
            "Midnight Amber outlineVariant vs surface must be >= 3.0:1, got $outlineVariantSurface",
            outlineVariantSurface >= MIN_OUTLINE_CONTRAST
        )
        assertTrue(
            "Midnight Amber outlineVariant vs surfaceVariant must be >= 3.0:1, got $outlineVariantSurfaceVariant",
            outlineVariantSurfaceVariant >= MIN_OUTLINE_CONTRAST
        )
    }

    @Test
    fun allStaticAndDynamicThemesInRegistry_passNonTextOutlineContrastValidation() {
        val allPalettes = DynamicCFThemeRegistry.allPalettes
        assertTrue(
            "Expected at least $MIN_DYNAMIC_THEME_COUNT themes in DynamicCFThemeRegistry, got ${allPalettes.size}",
            allPalettes.size >= MIN_DYNAMIC_THEME_COUNT
        )

        for (palette in allPalettes) {
            val id = palette.tokens.id
            val scheme = palette.scheme

            val outlineVsSurface = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surface)
            val outlineVsSurfaceVariant = WcagContrastCorrector.contrastRatio(scheme.outline, scheme.surfaceVariant)
            val outlineVarVsSurface = WcagContrastCorrector.contrastRatio(scheme.outlineVariant, scheme.surface)
            val outlineVarVsSurfaceVariant = WcagContrastCorrector.contrastRatio(
                scheme.outlineVariant,
                scheme.surfaceVariant
            )

            assertTrue(
                "Theme '$id' outline vs surface failed 3.0:1 (got $outlineVsSurface)",
                outlineVsSurface >= MIN_OUTLINE_CONTRAST
            )
            assertTrue(
                "Theme '$id' outline vs surfaceVariant failed 3.0:1 (got $outlineVsSurfaceVariant)",
                outlineVsSurfaceVariant >= MIN_OUTLINE_CONTRAST
            )
            assertTrue(
                "Theme '$id' outlineVariant vs surface failed 3.0:1 (got $outlineVarVsSurface)",
                outlineVarVsSurface >= MIN_OUTLINE_CONTRAST
            )
            assertTrue(
                "Theme '$id' outlineVariant vs surfaceVariant failed 3.0:1 (got $outlineVarVsSurfaceVariant)",
                outlineVarVsSurfaceVariant >= MIN_OUTLINE_CONTRAST
            )
        }
    }

    @Test
    fun contrastCorrectionPass_executesWithinFiveMillisecondsPerPaletteAndCachesScheme() {
        val palettes = DynamicCFThemeRegistry.allPalettes
        WcagContrastCorrector.clearCache()

        val startNanos = System.nanoTime()
        val correctedSchemes = palettes.map { WcagContrastCorrector.ensureOutlineContrast(it.scheme) }
        val elapsedMs = (System.nanoTime() - startNanos) / NANOS_PER_MS
        val perPaletteMs = elapsedMs / palettes.size

        assertTrue(
            "Average contrast correction per palette must be <= $MAX_PER_PALETTE_MS ms, got $perPaletteMs ms",
            perPaletteMs <= MAX_PER_PALETTE_MS
        )

        palettes.forEachIndexed { index, palette ->
            val cached = WcagContrastCorrector.ensureOutlineContrast(palette.scheme)
            assertSame(
                "Cached ColorScheme must be referentially identical for '${palette.tokens.id}'",
                correctedSchemes[index],
                cached
            )
        }
    }
}
