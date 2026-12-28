package com.universalmedialibrary.ui.modern.reader

import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicViewerStrategyTest {

    @Test
    fun resolveViewerStrategyDelegatesPageByPageToPaged() {
        assertEquals(
            ComicViewerStrategy.PAGED,
            ComicViewerNavigation.resolveViewerStrategy(ReadingMode.PAGE_BY_PAGE)
        )
    }

    @Test
    fun resolveViewerStrategyDelegatesContinuousHorizontalToPaged() {
        assertEquals(
            ComicViewerStrategy.PAGED,
            ComicViewerNavigation.resolveViewerStrategy(ReadingMode.CONTINUOUS_HORIZONTAL)
        )
    }

    @Test
    fun resolveViewerStrategyDelegatesWebtoonToWebtoon() {
        assertEquals(
            ComicViewerStrategy.WEBTOON,
            ComicViewerNavigation.resolveViewerStrategy(ReadingMode.WEBTOON)
        )
    }

    @Test
    fun resolveViewerStrategyDelegatesContinuousVerticalToWebtoon() {
        assertEquals(
            ComicViewerStrategy.WEBTOON,
            ComicViewerNavigation.resolveViewerStrategy(ReadingMode.CONTINUOUS_VERTICAL)
        )
    }

    @Test
    fun leftToRightNavigationMovesBackwardOnLeftAndForwardOnRight() {
        val current = 4
        val total = 10
        assertEquals(
            3,
            ComicViewerNavigation.computeLeftActionPage(current, total, ReadingDirection.LEFT_TO_RIGHT)
        )
        assertEquals(
            5,
            ComicViewerNavigation.computeRightActionPage(current, total, ReadingDirection.LEFT_TO_RIGHT)
        )
    }

    @Test
    fun rightToLeftNavigationAdvancesOnLeftAndMovesBackwardOnRight() {
        val current = 4
        val total = 10
        assertEquals(
            5,
            ComicViewerNavigation.computeLeftActionPage(current, total, ReadingDirection.RIGHT_TO_LEFT)
        )
        assertEquals(
            3,
            ComicViewerNavigation.computeRightActionPage(current, total, ReadingDirection.RIGHT_TO_LEFT)
        )
    }

    @Test
    fun verticalNavigationMovesBackwardOnLeadingAndForwardOnTrailing() {
        val current = 4
        val total = 10
        assertEquals(
            3,
            ComicViewerNavigation.computeLeftActionPage(current, total, ReadingDirection.VERTICAL)
        )
        assertEquals(
            5,
            ComicViewerNavigation.computeRightActionPage(current, total, ReadingDirection.VERTICAL)
        )
    }

    @Test
    fun navigationBoundsAreClampedAtEdgesForRtlAndLtr() {
        assertEquals(0, ComicViewerNavigation.computeLeftActionPage(0, 5, ReadingDirection.LEFT_TO_RIGHT))
        assertEquals(4, ComicViewerNavigation.computeRightActionPage(4, 5, ReadingDirection.LEFT_TO_RIGHT))
        assertEquals(4, ComicViewerNavigation.computeLeftActionPage(4, 5, ReadingDirection.RIGHT_TO_LEFT))
        assertEquals(0, ComicViewerNavigation.computeRightActionPage(0, 5, ReadingDirection.RIGHT_TO_LEFT))
    }

    @Test
    fun buttonEnabledStatesReverseInRightToLeftMode() {
        assertFalse(ComicViewerNavigation.isLeftActionEnabled(0, 5, ReadingDirection.LEFT_TO_RIGHT))
        assertTrue(ComicViewerNavigation.isRightActionEnabled(0, 5, ReadingDirection.LEFT_TO_RIGHT))

        assertTrue(ComicViewerNavigation.isLeftActionEnabled(0, 5, ReadingDirection.RIGHT_TO_LEFT))
        assertFalse(ComicViewerNavigation.isRightActionEnabled(0, 5, ReadingDirection.RIGHT_TO_LEFT))

        assertFalse(ComicViewerNavigation.isLeftActionEnabled(4, 5, ReadingDirection.RIGHT_TO_LEFT))
        assertTrue(ComicViewerNavigation.isRightActionEnabled(4, 5, ReadingDirection.RIGHT_TO_LEFT))
    }

    @Test
    fun tapZoneResolvesHorizontalAndVerticalThirds() {
        assertEquals(
            TapZoneAction.LEFT_OR_PREV,
            ComicViewerNavigation.resolveTapZone(100f, 500f, 1000f, 1000f, ReadingDirection.RIGHT_TO_LEFT)
        )
        assertEquals(
            TapZoneAction.CENTER_TOGGLE,
            ComicViewerNavigation.resolveTapZone(500f, 500f, 1000f, 1000f, ReadingDirection.RIGHT_TO_LEFT)
        )
        assertEquals(
            TapZoneAction.RIGHT_OR_NEXT,
            ComicViewerNavigation.resolveTapZone(850f, 500f, 1000f, 1000f, ReadingDirection.RIGHT_TO_LEFT)
        )
        assertEquals(
            TapZoneAction.LEFT_OR_PREV,
            ComicViewerNavigation.resolveTapZone(500f, 100f, 1000f, 1000f, ReadingDirection.VERTICAL)
        )
        assertEquals(
            TapZoneAction.RIGHT_OR_NEXT,
            ComicViewerNavigation.resolveTapZone(500f, 900f, 1000f, 1000f, ReadingDirection.VERTICAL)
        )
    }
}
