package com.universalmedialibrary.ui.modern.reader

import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicPageAnalysisCacheTest {

    @Test
    fun detectNormalizedCropReturnsFullWhenModeOff() {
        val pixels = createBorderedImage(
            width = 100,
            height = 100,
            borderColor = COLOR_WHITE,
            contentColor = COLOR_DARK_ART,
            margin = 10
        )
        val rect = ComicBorderDetector.detectNormalizedCrop(pixels, 100, 100, ComicBorderCropMode.OFF)
        assertEquals(NormalizedCropRect.FULL, rect)
    }

    @Test
    fun detectNormalizedCropTrimsWhiteBordersInWhiteOnlyAndAutoModes() {
        val pixels = createBorderedImage(
            width = 100,
            height = 100,
            borderColor = COLOR_WHITE,
            contentColor = COLOR_DARK_ART,
            margin = 12
        )
        val whiteRect = ComicBorderDetector.detectNormalizedCrop(
            pixels,
            100,
            100,
            ComicBorderCropMode.WHITE_ONLY
        )
        val autoRect = ComicBorderDetector.detectNormalizedCrop(
            pixels,
            100,
            100,
            ComicBorderCropMode.AUTO
        )
        assertEquals(0.12f, whiteRect.left, 0.02f)
        assertEquals(0.12f, whiteRect.top, 0.02f)
        assertEquals(0.88f, whiteRect.right, 0.02f)
        assertEquals(0.88f, whiteRect.bottom, 0.02f)
        assertEquals(whiteRect, autoRect)
    }

    @Test
    fun detectNormalizedCropTrimsBlackBordersInBlackOnlyAndAutoModes() {
        val pixels = createBorderedImage(
            width = 100,
            height = 100,
            borderColor = COLOR_BLACK,
            contentColor = COLOR_MID_GRAY,
            margin = 10
        )
        val blackRect = ComicBorderDetector.detectNormalizedCrop(
            pixels,
            100,
            100,
            ComicBorderCropMode.BLACK_ONLY
        )
        val autoRect = ComicBorderDetector.detectNormalizedCrop(
            pixels,
            100,
            100,
            ComicBorderCropMode.AUTO
        )
        assertEquals(0.10f, blackRect.left, 0.02f)
        assertEquals(0.10f, blackRect.top, 0.02f)
        assertEquals(0.90f, blackRect.right, 0.02f)
        assertEquals(0.90f, blackRect.bottom, 0.02f)
        assertEquals(blackRect, autoRect)
    }

    @Test
    fun detectNormalizedCropDoesNotCollapseSolidBlankPage() {
        val blankWhite = IntArray(100 * 100) { COLOR_WHITE }
        val rect = ComicBorderDetector.detectNormalizedCrop(
            blankWhite,
            100,
            100,
            ComicBorderCropMode.AUTO
        )
        assertTrue(rect.right - rect.left >= 0.5f)
        assertTrue(rect.bottom - rect.top >= 0.5f)
    }

    @Test
    fun comicPageAnalysisIdentifiesLandscapeAndEffectiveAspectRatio() {
        val portrait = ComicPageAnalysis(width = 800, height = 1200)
        val landscape = ComicPageAnalysis(width = 1600, height = 1000)

        assertFalse(portrait.isLandscape)
        assertTrue(landscape.isLandscape)
        assertEquals(1.6f, landscape.aspectRatio, 0.01f)
    }

    private fun createBorderedImage(
        width: Int,
        height: Int,
        borderColor: Int,
        contentColor: Int,
        margin: Int
    ): IntArray {
        val pixels = IntArray(width * height) { borderColor }
        for (y in margin until (height - margin)) {
            for (x in margin until (width - margin)) {
                pixels[y * width + x] = contentColor
            }
        }
        return pixels
    }

    companion object {
        private const val COLOR_WHITE = -1 // 0xFFFFFFFF
        private const val COLOR_BLACK = -16777216 // 0xFF000000
        private const val COLOR_DARK_ART = -13421773 // 0xFF333333
        private const val COLOR_MID_GRAY = -8355712 // 0xFF808080
    }
}
