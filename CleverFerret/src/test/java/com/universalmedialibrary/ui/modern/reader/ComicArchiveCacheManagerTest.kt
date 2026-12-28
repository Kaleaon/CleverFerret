package com.universalmedialibrary.ui.modern.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ComicArchiveCacheManagerTest {

    @Test
    fun retainActiveWindowEvictsAndDeletesOutOfWindowIssueDirectories() {
        val rootDir = Files.createTempDirectory("comic_cache_mgr_test").toFile()
        try {
            val manager = ComicArchiveCacheManager(rootDir)
            val dirs = (1L..4L).associateWith { issueId ->
                val dir = File(rootDir, "issue_$issueId").apply { mkdirs() }
                val page = File(dir, "00000.jpg").apply { writeText("img") }
                manager.registerExtractedForTest(
                    ExtractedComicArchive(
                        issueId = issueId,
                        imageFiles = listOf(page),
                        cleanupDir = dir
                    )
                )
                dir
            }

            // Active 3-issue window is {2, 3, 4}; issue 1 must be evicted & deleted from disk
            val evicted = manager.retainActiveWindow(setOf(2L, 3L, 4L))

            assertEquals(setOf(1L), evicted)
            assertFalse(dirs.getValue(1L).exists())
            assertTrue(dirs.getValue(2L).exists())
            assertTrue(dirs.getValue(3L).exists())
            assertTrue(dirs.getValue(4L).exists())
            assertEquals(setOf(2L, 3L, 4L), manager.cachedIssueIds())

            // On reader exit, clearAll deletes all remaining directories
            manager.clearAll()
            assertFalse(dirs.getValue(2L).exists())
            assertFalse(dirs.getValue(3L).exists())
            assertFalse(dirs.getValue(4L).exists())
            assertTrue(manager.cachedIssueIds().isEmpty())
        } finally {
            rootDir.deleteRecursively()
        }
    }
}
