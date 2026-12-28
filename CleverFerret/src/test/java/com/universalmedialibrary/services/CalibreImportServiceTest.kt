package com.universalmedialibrary.services

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CalibreImportServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var calibreReader: CalibreDatabaseReader
    private lateinit var tagIndexingListener: TagIndexingIngestionListener
    private lateinit var service: CalibreImportService
    private var libraryId: Long = 0L

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        calibreReader = mockk()
        tagIndexingListener = mockk(relaxed = true)

        libraryId = database.libraryDao().insertLibrary(
            Library(
                name = "Calibre Test Library",
                type = "BOOK",
                path = tempFolder.root.absolutePath
            )
        )

        service = CalibreImportService(
            database = database,
            mediaItemDao = database.mediaItemDao(),
            metadataDao = database.metadataDao(),
            calibreReader = calibreReader,
            unifiedTagDao = database.unifiedTagDao(),
            tagIndexingListener = tagIndexingListener
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `importCalibreDatabase persists Calibre tags into UnifiedTagDao and notifies listener`() = runTest {
        val bookFile = tempFolder.newFile("dune.epub")
        coEvery { calibreReader.readBooks(any()) } returns mapOf(
            1L to RawCalibreBook(
                id = 1L,
                title = "Dune",
                path = bookFile.name,
                authorNames = listOf("Herbert, Frank"),
                seriesName = "Dune Chronicles",
                seriesIndex = 1.0,
                publisher = "Chilton Books",
                isbn = "9780441172719",
                tags = listOf("  Science Fiction ", "Classic\nSci-Fi", "science fiction", "   "),
                comments = "Desert planet epic"
            )
        )

        service.importCalibreDatabase(
            calibreDbPath = "/tmp/metadata.db",
            libraryRootPath = tempFolder.root.absolutePath,
            libraryId = libraryId
        )

        val importedItem = database.mediaItemDao().getMediaItemByPath(bookFile.absolutePath)
        assertThat(importedItem).isNotNull()

        val itemId = importedItem!!.itemId
        val persistedTags = database.unifiedTagDao().getTagsForItemSync(itemId)
        assertThat(persistedTags.map { it.name }).containsExactly("Classic Sci-Fi", "Science Fiction")
        assertThat(persistedTags.all { it.type == TagType.AUTO_GENERATED }).isTrue()
        assertThat(persistedTags.all { it.usageCount == 1 }).isTrue()

        // Legacy Genre table should remain unused for Calibre tags
        assertThat(database.metadataDao().findGenreByName("Science Fiction")).isNull()
        assertThat(database.metadataDao().findGenreByName("Classic Sci-Fi")).isNull()

        val notifiedItems = mutableListOf<MediaItem>()
        verify(exactly = 1) { tagIndexingListener.onMediaItemIngested(capture(notifiedItems)) }
        assertThat(notifiedItems.single().itemId).isEqualTo(itemId)
        assertThat(notifiedItems.single().filePath).isEqualTo(bookFile.absolutePath)
    }

    @Test
    fun `sanitizeCalibreTags trims strips control characters caps at 64 chars and deduplicates`() {
        val longTag = "A".repeat(80)
        val sanitized = service.sanitizeCalibreTags(
            listOf(
                "  Fantasy\t",
                "fantasy",
                "Epic\r\nAdventure",
                longTag,
                "   ",
                ""
            )
        )

        assertThat(sanitized).containsExactly(
            "Fantasy",
            "Epic Adventure",
            "A".repeat(CalibreImportService.MAX_TAG_LENGTH)
        ).inOrder()
        assertThat(sanitized.all { it.length <= CalibreImportService.MAX_TAG_LENGTH }).isTrue()
    }

    @Test
    fun `importCalibreDatabase skips duplicate books and continues when listener throws`() = runTest {
        val existingFile = tempFolder.newFile("existing.epub")
        val newFile = tempFolder.newFile("new_book.epub")

        database.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = existingFile.absolutePath,
                fileName = existingFile.name,
                fileExtension = "epub",
                fileSize = 10L,
                mediaType = "BOOK"
            )
        )

        coEvery { calibreReader.readBooks(any()) } returns mapOf(
            1L to RawCalibreBook(
                id = 1L,
                title = "Existing Book",
                path = existingFile.name,
                authorNames = emptyList(),
                seriesName = null,
                seriesIndex = null,
                publisher = null,
                isbn = null,
                tags = listOf("DuplicateTag"),
                comments = null
            ),
            2L to RawCalibreBook(
                id = 2L,
                title = "New Book",
                path = newFile.name,
                authorNames = emptyList(),
                seriesName = null,
                seriesIndex = null,
                publisher = null,
                isbn = null,
                tags = listOf("FreshTag"),
                comments = null
            )
        )
        every { tagIndexingListener.onMediaItemIngested(any()) } throws
            IllegalStateException("Simulated listener error")

        service.importCalibreDatabase(
            calibreDbPath = "/tmp/metadata.db",
            libraryRootPath = tempFolder.root.absolutePath,
            libraryId = libraryId
        )

        val newItem = database.mediaItemDao().getMediaItemByPath(newFile.absolutePath)
        assertThat(newItem).isNotNull()

        val tags = database.unifiedTagDao().getTagsForItemSync(newItem!!.itemId)
        assertThat(tags.map { it.name }).containsExactly("FreshTag")

        verify(exactly = 1) { tagIndexingListener.onMediaItemIngested(match { it.filePath == newFile.absolutePath }) }
        verify(exactly = 0) { tagIndexingListener.onMediaItemIngested(match { it.filePath == existingFile.absolutePath }) }
    }
}
