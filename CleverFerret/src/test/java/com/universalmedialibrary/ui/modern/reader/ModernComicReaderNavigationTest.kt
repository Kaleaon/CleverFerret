package com.universalmedialibrary.ui.modern.reader

import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernComicReaderNavigationTest {

    @Test
    fun `ltr next and previous page indices advance and clamp within bounds`() {
        assertEquals(6, ComicReaderNavigation.nextPageIndex(currentIndex = 5, totalPages = 10, isRtl = false))
        assertEquals(4, ComicReaderNavigation.previousPageIndex(currentIndex = 5, totalPages = 10, isRtl = false))
        assertEquals(9, ComicReaderNavigation.nextPageIndex(currentIndex = 9, totalPages = 10, isRtl = false))
        assertEquals(0, ComicReaderNavigation.previousPageIndex(currentIndex = 0, totalPages = 10, isRtl = false))
    }

    @Test
    fun `rtl next and previous page indices invert page progression`() {
        assertEquals(4, ComicReaderNavigation.nextPageIndex(currentIndex = 5, totalPages = 10, isRtl = true))
        assertEquals(6, ComicReaderNavigation.previousPageIndex(currentIndex = 5, totalPages = 10, isRtl = true))
        assertEquals(0, ComicReaderNavigation.nextPageIndex(currentIndex = 0, totalPages = 10, isRtl = true))
        assertEquals(9, ComicReaderNavigation.previousPageIndex(currentIndex = 9, totalPages = 10, isRtl = true))
    }

    @Test
    fun `canGoNext and canGoPrevious respect reading direction`() {
        // LTR at first page
        assertTrue(ComicReaderNavigation.canGoNext(currentIndex = 0, totalPages = 10, isRtl = false))
        assertFalse(ComicReaderNavigation.canGoPrevious(currentIndex = 0, totalPages = 10, isRtl = false))

        // RTL at first page (index 0): cannot go next (decrement), can go previous (increment)
        assertFalse(ComicReaderNavigation.canGoNext(currentIndex = 0, totalPages = 10, isRtl = true))
        assertTrue(ComicReaderNavigation.canGoPrevious(currentIndex = 0, totalPages = 10, isRtl = true))

        // RTL at last page (index 9): can go next (decrement), cannot go previous (increment)
        assertTrue(ComicReaderNavigation.canGoNext(currentIndex = 9, totalPages = 10, isRtl = true))
        assertFalse(ComicReaderNavigation.canGoPrevious(currentIndex = 9, totalPages = 10, isRtl = true))
    }

    @Test
    fun `tap zones resolve left center and right regions`() {
        assertEquals(TapZone.LEFT, ComicReaderNavigation.resolveTapZone(tapX = 100f, viewportWidth = 1000f))
        assertEquals(TapZone.CENTER, ComicReaderNavigation.resolveTapZone(tapX = 500f, viewportWidth = 1000f))
        assertEquals(TapZone.RIGHT, ComicReaderNavigation.resolveTapZone(tapX = 800f, viewportWidth = 1000f))
    }

    @Test
    fun `tap navigation advances on right tap in ltr and on left tap in rtl`() {
        // LTR: left tap goes previous (4), right tap goes next (6), center stays (5)
        assertEquals(4, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.LEFT, isRtl = false))
        assertEquals(6, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.RIGHT, isRtl = false))
        assertEquals(5, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.CENTER, isRtl = false))

        // RTL: left tap advances next (4), right tap goes previous (6), center stays (5)
        assertEquals(4, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.LEFT, isRtl = true))
        assertEquals(6, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.RIGHT, isRtl = true))
        assertEquals(5, ComicReaderNavigation.pageIndexAfterTap(5, 10, TapZone.CENTER, isRtl = true))
    }

    @Test
    fun `horizontal swipe advances on left swipe in ltr and on right swipe in rtl`() {
        // LTR: swipe left advances (6), swipe right goes back (4)
        assertEquals(6, ComicReaderNavigation.pageIndexAfterSwipe(5, 10, HorizontalSwipeDirection.LEFT, isRtl = false))
        assertEquals(4, ComicReaderNavigation.pageIndexAfterSwipe(5, 10, HorizontalSwipeDirection.RIGHT, isRtl = false))

        // RTL: swipe right advances next (4), swipe left moves back previous (6)
        assertEquals(4, ComicReaderNavigation.pageIndexAfterSwipe(5, 10, HorizontalSwipeDirection.RIGHT, isRtl = true))
        assertEquals(6, ComicReaderNavigation.pageIndexAfterSwipe(5, 10, HorizontalSwipeDirection.LEFT, isRtl = true))
    }

    @Test
    fun `webtoon mode activates for webtoon reading mode or vertical reading direction`() {
        assertTrue(ComicReaderNavigation.isWebtoonMode(ReadingMode.WEBTOON, ReadingDirection.LEFT_TO_RIGHT))
        assertTrue(ComicReaderNavigation.isWebtoonMode(ReadingMode.PAGE_BY_PAGE, ReadingDirection.VERTICAL))
        assertFalse(ComicReaderNavigation.isWebtoonMode(ReadingMode.PAGE_BY_PAGE, ReadingDirection.LEFT_TO_RIGHT))
        assertFalse(ComicReaderNavigation.isWebtoonMode(ReadingMode.PAGE_BY_PAGE, ReadingDirection.RIGHT_TO_LEFT))
    }
}
