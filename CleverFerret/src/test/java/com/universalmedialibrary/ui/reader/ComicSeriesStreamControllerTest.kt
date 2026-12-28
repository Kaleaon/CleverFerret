package com.universalmedialibrary.ui.reader

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.preferences.ComicSpreadMode
import com.universalmedialibrary.ui.modern.reader.ComicPageAnalysis
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ComicSeriesStreamControllerTest {

    @Test
    fun compareNaturallyOrdersNumericChaptersCorrectly() {
        val names = listOf("Chapter 10.cbz", "Chapter 2.cbz", "Chapter 1.cbz", "Chapter 12.cbz")
        val sorted = names.sortedWith { a, b -> ComicSeriesStreamController.compareNaturally(a, b) }
        assertEquals(
            listOf("Chapter 1.cbz", "Chapter 2.cbz", "Chapter 10.cbz", "Chapter 12.cbz"),
            sorted
        )
    }

    @Test
    fun loadSeriesQueueDiscoversSiblingArchivesInNaturalOrder() = runTest {
        val tempDir = Files.createTempDirectory("comic_series_test").toFile()
        try {
            val ch1 = File(tempDir, "Vol04_Ch01.cbz").apply { createNewFile() }
            val ch2 = File(tempDir, "Vol04_Ch02.cbz").apply { createNewFile() }
            val ch10 = File(tempDir, "Vol04_Ch10.cbz").apply { createNewFile() }
            File(tempDir, "notes.txt").apply { createNewFile() }

            val dao = mockk<MediaItemDao>(relaxed = true)
            coEvery { dao.getMediaItemByFilePath(any()) } returns null
            coEvery { dao.getItemByPath(any()) } returns null

            val controller = ComicSeriesStreamController(dao)
            val queue = controller.loadSeriesQueue(
                currentComicId = 42L,
                currentUri = ch2.absolutePath,
                currentTitle = ch2.name
            )

            assertEquals(3, queue.size)
            assertEquals(listOf(ch1.name, ch2.name, ch10.name), queue.map { it.fileName })
            assertEquals(42L, queue[1].issueId)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun buildVirtualSlotsPairsPortraitPagesInLtrAndKeepsLandscapeFullWidth() {
        val f = createSpreadFixtures()

        val ltrSlots = ComicSeriesStreamController.buildVirtualSlots(
            issue = f.issue,
            pages = f.pages,
            pageAnalyses = f.analyses,
            spreadMode = ComicSpreadMode.ALWAYS_DUAL,
            isViewportLandscape = true,
            readingDirection = ReadingDirection.LEFT_TO_RIGHT,
            isWebtoon = false,
            nextIssue = f.nextIssue,
            nextIssuePageCount = 28,
            isNextIssueReady = true
        )

        // Expected: Single(0), Dual(1,2), Single(3 landscape), Single(4), ChapterTransition
        assertEquals(5, ltrSlots.size)
        assertTrue(ltrSlots[0] is ComicReaderSlot.SinglePage)
        val ltrSpread = ltrSlots[1] as ComicReaderSlot.DualPageSpread
        assertEquals(f.pages[1], ltrSpread.leftFile)
        assertEquals(f.pages[2], ltrSpread.rightFile)
        assertTrue(ltrSlots[2] is ComicReaderSlot.SinglePage)
        assertTrue(ltrSlots[3] is ComicReaderSlot.SinglePage)
        val transition = ltrSlots[4] as ComicReaderSlot.ChapterTransitionPage
        assertEquals(f.nextIssue, transition.nextIssue)
        assertTrue(transition.isNextIssueReady)
    }

    @Test
    fun buildVirtualSlotsReversesDualSpreadOrderInRtlMode() {
        val f = createSpreadFixtures()

        val rtlSlots = ComicSeriesStreamController.buildVirtualSlots(
            issue = f.issue,
            pages = f.pages,
            pageAnalyses = f.analyses,
            spreadMode = ComicSpreadMode.ALWAYS_DUAL,
            isViewportLandscape = true,
            readingDirection = ReadingDirection.RIGHT_TO_LEFT,
            isWebtoon = false,
            nextIssue = f.nextIssue,
            nextIssuePageCount = 28,
            isNextIssueReady = true
        )
        val rtlSpread = rtlSlots[1] as ComicReaderSlot.DualPageSpread
        assertEquals(f.pages[2], rtlSpread.leftFile)
        assertEquals(f.pages[1], rtlSpread.rightFile)
    }

    private data class SpreadFixtures(
        val issue: ComicSeriesIssue,
        val nextIssue: ComicSeriesIssue,
        val pages: List<File>,
        val analyses: Map<String, ComicPageAnalysis>
    )

    private fun createSpreadFixtures(): SpreadFixtures {
        val issue = ComicSeriesIssue(
            issueId = 1L,
            mediaItemId = 10L,
            uriString = "/tmp/ch12.cbz",
            title = "Chapter 12",
            fileName = "ch12.cbz",
            orderIndex = 0
        )
        val nextIssue = ComicSeriesIssue(
            issueId = 2L,
            mediaItemId = 11L,
            uriString = "/tmp/ch13.cbz",
            title = "Chapter 13",
            fileName = "ch13.cbz",
            orderIndex = 1
        )
        val pages = (0..4).map { File("/tmp/page_$it.jpg") }
        val analyses = mapOf(
            pages[0].absolutePath to ComicPageAnalysis(800, 1200),
            pages[1].absolutePath to ComicPageAnalysis(800, 1200),
            pages[2].absolutePath to ComicPageAnalysis(800, 1200),
            pages[3].absolutePath to ComicPageAnalysis(2000, 1200),
            pages[4].absolutePath to ComicPageAnalysis(800, 1200)
        )
        return SpreadFixtures(issue, nextIssue, pages, analyses)
    }

    @Test
    fun shouldPreExtractTriggersWithinThreePagesOfEnd() {
        assertFalse(ComicSeriesStreamController.shouldPreExtractNextIssue(6, 10, preExtractEnabled = true))
        assertTrue(ComicSeriesStreamController.shouldPreExtractNextIssue(7, 10, preExtractEnabled = true))
        assertTrue(ComicSeriesStreamController.shouldPreExtractNextIssue(9, 10, preExtractEnabled = true))
        assertFalse(ComicSeriesStreamController.shouldPreExtractNextIssue(9, 10, preExtractEnabled = false))
    }

    @Test
    fun activeWindowIssueIdsRetainsPreviousCurrentAndNext() {
        val queue = (1..5).map { idx ->
            ComicSeriesIssue(
                issueId = idx.toLong(),
                mediaItemId = null,
                uriString = "/tmp/ch$idx.cbz",
                title = "Ch $idx",
                fileName = "ch$idx.cbz",
                orderIndex = idx - 1
            )
        }
        assertEquals(setOf(1L, 2L), ComicSeriesStreamController.activeWindowIssueIds(queue, 0))
        assertEquals(setOf(2L, 3L, 4L), ComicSeriesStreamController.activeWindowIssueIds(queue, 2))
        assertEquals(setOf(4L, 5L), ComicSeriesStreamController.activeWindowIssueIds(queue, 4))
    }
}
