package com.universalmedialibrary.ui.reader.typography

import org.junit.Assert.assertEquals
import org.junit.Test

private const val CONTENT_HEIGHT_SMALL_FONT = 2000
private const val CONTENT_HEIGHT_LARGE_FONT = 3200
private const val VIEWPORT_HEIGHT = 800
private const val SCALE_DEFAULT = 1.0f
private const val SCALE_HIDPI = 2.0f
private const val FLOAT_TOLERANCE = 0.001f

class WebViewScrollPositionHelperTest {

    @Test
    fun computeScrollableRange_accountsForScaleAndViewportHeight() {
        val range = WebViewScrollPositionHelper.computeScrollableRange(
            contentHeightCssPx = CONTENT_HEIGHT_SMALL_FONT,
            scale = SCALE_HIDPI,
            viewportHeightPx = VIEWPORT_HEIGHT
        )

        assertEquals(3200, range)
    }

    @Test
    fun computeScrollableRange_shortContentReturnsZero() {
        val range = WebViewScrollPositionHelper.computeScrollableRange(
            contentHeightCssPx = 400,
            scale = SCALE_DEFAULT,
            viewportHeightPx = VIEWPORT_HEIGHT
        )

        assertEquals(0, range)
    }

    @Test
    fun normalizedRatio_preservesRelativePositionAfterFontSizeReflow() {
        val initialRange = WebViewScrollPositionHelper.computeScrollableRange(
            contentHeightCssPx = CONTENT_HEIGHT_SMALL_FONT,
            scale = SCALE_DEFAULT,
            viewportHeightPx = VIEWPORT_HEIGHT
        )
        // Reader scrolled halfway down the chapter (600 / 1200 = 0.5)
        val savedRatio = WebViewScrollPositionHelper.calculateScrollRatio(
            scrollY = 600,
            scrollableRange = initialRange
        )
        assertEquals(0.5f, savedRatio, FLOAT_TOLERANCE)

        // Font size increased so content is taller (3200 - 800 = 2400 scrollable px)
        val reflowedRange = WebViewScrollPositionHelper.computeScrollableRange(
            contentHeightCssPx = CONTENT_HEIGHT_LARGE_FONT,
            scale = SCALE_DEFAULT,
            viewportHeightPx = VIEWPORT_HEIGHT
        )
        val restoredScrollY = WebViewScrollPositionHelper.calculateTargetScrollY(
            scrollRatio = savedRatio,
            scrollableRange = reflowedRange
        )

        assertEquals(1200, restoredScrollY)
    }

    @Test
    fun calculateScrollRatioAndTargetY_clampOutOfBoundsValues() {
        assertEquals(0f, WebViewScrollPositionHelper.calculateScrollRatio(-50, 1000), FLOAT_TOLERANCE)
        assertEquals(1f, WebViewScrollPositionHelper.calculateScrollRatio(2500, 1000), FLOAT_TOLERANCE)
        assertEquals(0, WebViewScrollPositionHelper.calculateTargetScrollY(-0.5f, 1000))
        assertEquals(1000, WebViewScrollPositionHelper.calculateTargetScrollY(1.5f, 1000))
    }
}
