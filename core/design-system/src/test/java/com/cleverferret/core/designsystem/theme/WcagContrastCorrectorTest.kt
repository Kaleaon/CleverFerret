package com.cleverferret.core.designsystem.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val BLACK_WHITE_CONTRAST = 21.0f
private const val SAME_COLOR_CONTRAST = 1.0f
private const val FLOAT_TOLERANCE = 0.05f
private const val HUE_TOLERANCE = 0.02f
private const val SATURATION_TOLERANCE = 0.03f
private const val MIN_CONTRAST = 3.0f

class WcagContrastCorrectorTest {

    @Test
    fun contrastRatio_blackAndWhite_isTwentyOneToOne() {
        val ratio = WcagContrastCorrector.contrastRatio(Color.Black, Color.White)
        assertEquals(BLACK_WHITE_CONTRAST, ratio, FLOAT_TOLERANCE)
    }

    @Test
    fun contrastRatio_identicalColors_isOneToOne() {
        val ratio = WcagContrastCorrector.contrastRatio(Color.Gray, Color.Gray)
        assertEquals(SAME_COLOR_CONTRAST, ratio, FLOAT_TOLERANCE)
    }

    @Test
    fun adjustLightnessForContrast_preservesHueAndSaturationWhileReachingThreshold() {
        val roseGoldOutline = Color(0xFF8C5060)
        val roseGoldSurface = Color(0xFF3A1620)
        val roseGoldSurfaceVariant = Color(0xFF4A1F2A)

        val beforeHsl = WcagContrastCorrector.rgbToHsl(
            roseGoldOutline.red,
            roseGoldOutline.green,
            roseGoldOutline.blue
        )
        val corrected = WcagContrastCorrector.adjustLightnessForContrast(
            foreground = roseGoldOutline,
            referenceSurfaces = listOf(roseGoldSurface, roseGoldSurfaceVariant),
            minContrast = MIN_CONTRAST
        )
        val afterHsl = WcagContrastCorrector.rgbToHsl(
            corrected.red,
            corrected.green,
            corrected.blue
        )

        val surfaceContrast = WcagContrastCorrector.contrastRatio(corrected, roseGoldSurface)
        val surfaceVariantContrast = WcagContrastCorrector.contrastRatio(corrected, roseGoldSurfaceVariant)

        assertTrue("Expected surface contrast >= 3.0, got $surfaceContrast", surfaceContrast >= MIN_CONTRAST)
        assertTrue(
            "Expected surfaceVariant contrast >= 3.0, got $surfaceVariantContrast",
            surfaceVariantContrast >= MIN_CONTRAST
        )
        assertTrue(
            "Hue should be preserved (before=${beforeHsl[0]}, after=${afterHsl[0]})",
            abs(beforeHsl[0] - afterHsl[0]) <= HUE_TOLERANCE
        )
        assertTrue(
            "Saturation should be preserved (before=${beforeHsl[1]}, after=${afterHsl[1]})",
            abs(beforeHsl[1] - afterHsl[1]) <= SATURATION_TOLERANCE
        )
        assertNotEquals("Lightness should have changed", beforeHsl[2], afterHsl[2])
    }

    @Test
    fun ensureOutlineContrast_cachesCorrectedColorSchemeInstance() {
        WcagContrastCorrector.clearCache()
        val rawScheme = darkColorScheme(
            surface = Color(0xFF14100D),
            surfaceVariant = Color(0xFF1F1814),
            outline = Color(0xFF6B5640),
            outlineVariant = Color(0xFF3B2E24)
        )

        val corrected1 = WcagContrastCorrector.ensureOutlineContrast(rawScheme)
        val corrected2 = WcagContrastCorrector.ensureOutlineContrast(rawScheme)
        val corrected3 = WcagContrastCorrector.ensureOutlineContrast(corrected1)

        assertSame("Repeated correction on same raw scheme must return cached instance", corrected1, corrected2)
        assertSame("Correction on already-corrected scheme must return cached instance", corrected1, corrected3)
        assertTrue(
            WcagContrastCorrector.contrastRatio(corrected1.outline, corrected1.surfaceVariant) >= MIN_CONTRAST
        )
        assertTrue(
            WcagContrastCorrector.contrastRatio(corrected1.outlineVariant, corrected1.surfaceVariant) >= MIN_CONTRAST
        )
    }

    @Test
    fun ensureOutlineContrast_lightTheme_darkensLowContrastOutline() {
        val rawLight = lightColorScheme(
            surface = Color(0xFFFAF9F6),
            surfaceVariant = Color(0xFFEBEAE4),
            outline = Color(0xFFC9C9C9),
            outlineVariant = Color(0xFFE0E0E0)
        )

        val corrected = WcagContrastCorrector.ensureOutlineContrast(rawLight)

        assertTrue(
            WcagContrastCorrector.contrastRatio(corrected.outline, corrected.surface) >= MIN_CONTRAST
        )
        assertTrue(
            WcagContrastCorrector.contrastRatio(corrected.outline, corrected.surfaceVariant) >= MIN_CONTRAST
        )
        assertTrue(
            WcagContrastCorrector.contrastRatio(corrected.outlineVariant, corrected.surfaceVariant) >= MIN_CONTRAST
        )
    }

    @Test
    fun kthemeThemeAdapterV1_adapt_correctsLowContrastOutline() {
        val snapshot = KthemeThemeAdapterV1.KthemeSnapshot(
            id = "rose-gold-test",
            darkMode = true,
            surface = "#3A1620",
            surfaceVariant = "#4A1F2A",
            outline = "#8C5060"
        )

        val adapted = KthemeThemeAdapterV1.adapt(snapshot)
        val adaptedOutline = WcagContrastCorrector.parseHexColor(
            adapted.color(KthemeThemeAdapterV1.SemanticRole.BORDER_DEFAULT)
        )!!
        val surface = WcagContrastCorrector.parseHexColor("#3A1620")!!
        val surfaceVariant = WcagContrastCorrector.parseHexColor("#4A1F2A")!!

        assertTrue(WcagContrastCorrector.contrastRatio(adaptedOutline, surface) >= MIN_CONTRAST)
        assertTrue(WcagContrastCorrector.contrastRatio(adaptedOutline, surfaceVariant) >= MIN_CONTRAST)
    }
}
