package com.universalmedialibrary.ui.modern.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TiledViewportMathTest {

    @Test
    fun computeFittedContentSizePreservesAspectRatio() {
        val portraitFit = TiledViewportMath.computeFittedContentSize(
            sourceWidth = 1000,
            sourceHeight = 2000,
            viewportWidth = 1080,
            viewportHeight = 1920
        )
        assertEquals(960, portraitFit.width)
        assertEquals(1920, portraitFit.height)

        val landscapeFit = TiledViewportMath.computeFittedContentSize(
            sourceWidth = 2400,
            sourceHeight = 1200,
            viewportWidth = 1000,
            viewportHeight = 1000
        )
        assertEquals(1000, landscapeFit.width)
        assertEquals(500, landscapeFit.height)
    }

    @Test
    fun clampOffsetRestrictsPanToScaledBounds() {
        val viewport = IntSize(1000, 1000)
        val fitted = IntSize(1000, 1000)
        // At 2x scale, scaled size is 2000x2000, so max pan is 500 in each axis
        val clamped = TiledViewportMath.clampOffset(
            offset = Offset(900f, -900f),
            scale = 2.0f,
            viewportSize = viewport,
            fittedContentSize = fitted
        )
        assertEquals(500f, clamped.x, 0.01f)
        assertEquals(-500f, clamped.y, 0.01f)
    }

    @Test
    fun computeNextDoubleTapScaleTogglesBetweenPresetAndOneX() {
        assertEquals(
            2.5f,
            TiledViewportMath.computeNextDoubleTapScale(currentScale = 1.0f, presetScale = 2.5f, maxScale = 8.0f),
            0.01f
        )
        assertEquals(
            1.0f,
            TiledViewportMath.computeNextDoubleTapScale(currentScale = 2.5f, presetScale = 2.5f, maxScale = 8.0f),
            0.01f
        )
        assertEquals(
            8.0f,
            TiledViewportMath.computeNextDoubleTapScale(currentScale = 1.0f, presetScale = 12.0f, maxScale = 8.0f),
            0.01f
        )
    }

    @Test
    fun computeTileSampleSizeSelectsPowerOfTwoForDeepZoom() {
        // 4000x6000 region into 1000x1500 viewport -> inSampleSize = 4
        assertEquals(
            4,
            TiledViewportMath.computeTileSampleSize(
                regionWidth = 4000,
                regionHeight = 6000,
                targetWidth = 1000,
                targetHeight = 1500
            )
        )
        // At 8x zoom: 500x750 region into 1000x1500 viewport -> inSampleSize = 1 (full native res)
        assertEquals(
            1,
            TiledViewportMath.computeTileSampleSize(
                regionWidth = 500,
                regionHeight = 750,
                targetWidth = 1000,
                targetHeight = 1500
            )
        )
    }

    @Test
    fun edgeHandoffReleasesDragAtHorizontalPagerBoundary() {
        val maxOffset = Offset(500f, 500f)

        // At 1x zoom, never consume pan -> pager handles swipe
        assertFalse(
            TiledViewportMath.shouldConsumePanForEdgeHandoff(
                scale = 1.0f,
                currentOffset = Offset.Zero,
                panDelta = Offset(-20f, 0f),
                maxOffset = Offset.Zero,
                isVerticalParent = false
            )
        )

        // Zoomed in and in the middle -> consume pan
        assertTrue(
            TiledViewportMath.shouldConsumePanForEdgeHandoff(
                scale = 2.5f,
                currentOffset = Offset.Zero,
                panDelta = Offset(-20f, 0f),
                maxOffset = maxOffset,
                isVerticalParent = false
            )
        )

        // Zoomed in, at right edge (-500), dragging further left (-20) -> hand off to pager!
        assertFalse(
            TiledViewportMath.shouldConsumePanForEdgeHandoff(
                scale = 2.5f,
                currentOffset = Offset(-500f, 0f),
                panDelta = Offset(-20f, 0f),
                maxOffset = maxOffset,
                isVerticalParent = false
            )
        )

        // Zoomed in, at right edge (-500), dragging back right (+20) -> consume pan!
        assertTrue(
            TiledViewportMath.shouldConsumePanForEdgeHandoff(
                scale = 2.5f,
                currentOffset = Offset(-500f, 0f),
                panDelta = Offset(20f, 0f),
                maxOffset = maxOffset,
                isVerticalParent = false
            )
        )
    }
}
