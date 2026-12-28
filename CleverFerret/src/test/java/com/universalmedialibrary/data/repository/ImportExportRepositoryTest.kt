package com.universalmedialibrary.data.repository

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.CollectionType
import com.universalmedialibrary.data.local.entity.ItemCollection
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.data.services.BackupMetadata
import com.universalmedialibrary.data.services.SettingsBackup
import com.universalmedialibrary.data.services.SettingsBackupService
import com.universalmedialibrary.services.CalibreExportService
import com.universalmedialibrary.services.CalibreImportService
import com.universalmedialibrary.services.integration.goodreads.GoodreadsImportExport
import com.universalmedialibrary.services.podcast.PodcastService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ImportExportRepositoryTest {

    private lateinit var context: Context
    private lateinit var sourceDb: AppDatabase
    private lateinit var targetDb: AppDatabase
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var settingsBackupService: SettingsBackupService
    private lateinit var goodreadsImportExport: GoodreadsImportExport
    private lateinit var podcastService: PodcastService
    private lateinit var podcastRepository: PodcastRepository
    private lateinit var calibreImportService: CalibreImportService
    private lateinit var calibreExportService: CalibreExportService
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        sourceDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        settingsRepository = mockk(relaxed = true)
        coEvery { settingsRepository.exportPreferencesSnapshot() } returns mapOf(
            "theme" to "NAVY_GOLD",
            "dark_mode" to "true"
        )
        coEvery { settingsRepository.importPreferencesSnapshot(any()) } returns Unit

        settingsBackupService = mockk(relaxed = true)
        coEvery { settingsBackupService.createBackup(any()) } answers {
            val includeKeys = firstArg<Boolean>()
            SettingsBackup(
                version = 1,
                timestamp = 1_700_000_000_000L,
                appVersion = "1.0.0",
                generalSettings = null,
                securitySettings = null,
                apiSettings = emptyList(),
                encryptedApiKeys = if (includeKeys) "ENCRYPTED_SECRET" else "",
                metadata = BackupMetadata("TestDevice", 34, if (includeKeys) "full" else "portable_no_secrets")
            )
        }
        coEvery { settingsBackupService.restoreBackup(any()) } returns Unit

        goodreadsImportExport = GoodreadsImportExport()
        podcastService = mockk(relaxed = true)
        podcastRepository = mockk(relaxed = true)
        every { podcastRepository.getSubscribedPodcasts() } returns flowOf(emptyList())
        calibreImportService = mockk(relaxed = true)
        calibreExportService = mockk(relaxed = true)

        tempDir = File(context.cacheDir, "import_export_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
        tempDir.deleteRecursively()
    }

    private fun createRepository(database: AppDatabase): ImportExportRepository {
        return ImportExportRepository(
            context = context,
            appDatabase = database,
            libraryDao = database.libraryDao(),
            mediaItemDao = database.mediaItemDao(),
            metadataDao = database.metadataDao(),
            mediaProgressDao = database.mediaProgressDao(),
            bookmarkDao = database.bookmarkDao(),
            collectionDao = database.unifiedCollectionDao(),
            settingsRepository = settingsRepository,
            settingsBackupService = settingsBackupService,
            goodreadsImportExport = goodreadsImportExport,
            podcastService = podcastService,
            podcastRepository = podcastRepository,
            calibreImportService = calibreImportService,
            calibreExportService = calibreExportService
        )
    }

    @Test
    fun `portable backup round trip serializes ZIP and remaps foreign keys on restore`() = runTest {
        val (sourceLibId, sourceItemId) = seedSourceDatabase()
        val sourceRepo = createRepository(sourceDb)
        val archiveFile = File(tempDir, "portable_backup.zip")

        val exportResult = sourceRepo.exportPortableBackupToUri(
            outputUri = Uri.fromFile(archiveFile),
            options = PortableBackupOptions(includeEncryptedApiKeys = false)
        )
        assertTrue(exportResult is ExportResult.Success)
        assertEquals(1, (exportResult as ExportResult.Success).itemCount)
        assertArchiveEntriesAndNoApiKeys(sourceRepo, archiveFile)

        preSeedTargetDatabaseToShiftIds()

        val targetRepo = createRepository(targetDb)
        val importResult = targetRepo.importLibraryFromUri(Uri.fromFile(archiveFile))
        assertTrue(importResult is ImportResult.Success)
        val success = importResult as ImportResult.Success
        assertEquals(1, success.importedItems)
        assertEquals(0, success.skippedItems)
        assertEquals(0, success.errors)

        assertRestoredEntitiesRemapped(sourceLibId, sourceItemId)
    }

    private suspend fun seedSourceDatabase(): Pair<Long, Long> {
        val sourceLibId = sourceDb.libraryDao().insertLibrary(
            Library(name = "Sci-Fi Books", type = "BOOK", path = "/books/scifi")
        )
        val sourceItemId = sourceDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = sourceLibId,
                filePath = "/books/scifi/dune.epub",
                fileName = "dune.epub",
                fileExtension = "epub",
                fileSize = 1024L,
                mediaType = "BOOK",
                hasMetadata = true
            )
        )
        sourceDb.metadataDao().insertMetadataCommon(
            MetadataCommon(itemId = sourceItemId, title = "Dune", year = 1965, rating = 5.0f)
        )
        sourceDb.mediaProgressDao().upsertProgress(
            MediaProgress(
                mediaItemId = sourceItemId.toString(),
                mediaType = "BOOK",
                currentPage = 42,
                totalPages = 168,
                percentage = 0.25f,
                locator = """{"href":"chapter3.xhtml"}""",
                lastUpdated = 1_700_000_000_000L
            )
        )
        sourceDb.bookmarkDao().insertBookmark(
            Bookmark(itemId = sourceItemId, title = "Arrakis", page = 42, percentage = 0.25f)
        )
        val sourceCollectionId = sourceDb.unifiedCollectionDao().insert(
            UnifiedCollection(name = "Favorites", type = CollectionType.READING_LIST)
        )
        sourceDb.unifiedCollectionDao().addItemToCollection(
            ItemCollection(itemId = sourceItemId, collectionId = sourceCollectionId, sortOrder = 1)
        )
        return sourceLibId to sourceItemId
    }

    private fun assertArchiveEntriesAndNoApiKeys(repo: ImportExportRepository, archiveFile: File) {
        assertTrue(archiveFile.exists() && archiveFile.length() > 0L)
        val entryNames = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(archiveFile.readBytes())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entryNames.add(entry.name)
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertTrue(entryNames.contains(ImportExportRepository.ARCHIVE_MANIFEST_ENTRY))
        assertTrue(entryNames.contains(ImportExportRepository.ARCHIVE_BACKUP_ENTRY))
        val decodedPayload = repo.decodeBackupPayload(archiveFile.readBytes())
        assertEquals(ImportExportRepository.CURRENT_BACKUP_VERSION, decodedPayload.version)
        assertEquals("", decodedPayload.settingsBackup?.encryptedApiKeys)
        assertEquals(1, decodedPayload.mediaProgress.size)
    }

    private suspend fun preSeedTargetDatabaseToShiftIds() {
        val dummyLibId = targetDb.libraryDao().insertLibrary(
            Library(name = "Existing Library", type = "BOOK", path = "/existing")
        )
        targetDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = dummyLibId,
                filePath = "/existing/other.epub",
                fileName = "other.epub",
                fileExtension = "epub",
                mediaType = "BOOK"
            )
        )
        targetDb.unifiedCollectionDao().insert(
            UnifiedCollection(name = "Existing Collection", type = CollectionType.USER_DEFINED)
        )
    }

    private suspend fun assertRestoredEntitiesRemapped(sourceLibId: Long, sourceItemId: Long) {
        val restoredLib = targetDb.libraryDao().getLibraryByName("Sci-Fi Books")
        assertNotNull(restoredLib)
        assertNotEquals(sourceLibId, restoredLib!!.libraryId)

        val restoredItem = targetDb.mediaItemDao().getItemByPath("/books/scifi/dune.epub")
        assertNotNull(restoredItem)
        assertEquals(restoredLib.libraryId, restoredItem!!.libraryId)
        assertNotEquals(sourceItemId, restoredItem.itemId)

        assertEquals("Dune", targetDb.metadataDao().getMetadataCommonByItemId(restoredItem.itemId)?.title)
        val restoredProgress = targetDb.mediaProgressDao().getProgressByItemIdSnapshot(restoredItem.itemId.toString())
        assertNotNull(restoredProgress)
        assertEquals(42, restoredProgress!!.currentPage)
        assertEquals("""{"href":"chapter3.xhtml"}""", restoredProgress.locator)
        val inProgressIds = targetDb.mediaProgressDao().getInProgressItems().first().map { it.mediaItemId }
        assertEquals(listOf(restoredItem.itemId.toString()), inProgressIds)
        assertEquals("Arrakis", targetDb.bookmarkDao().getBookmarksByMediaItem(restoredItem.itemId).single().title)

        val restoredCollection = targetDb.unifiedCollectionDao().getCollectionByName("Favorites")
        assertNotNull(restoredCollection)
        val itemsInCollection = targetDb.unifiedCollectionDao()
            .getItemsInCollection(restoredCollection!!.collectionId)
            .first()
        assertEquals(listOf(restoredItem.itemId), itemsInCollection.map { it.itemId })

        coVerify { settingsBackupService.restoreBackup(any()) }
        coVerify { settingsRepository.importPreferencesSnapshot(mapOf("theme" to "NAVY_GOLD", "dark_mode" to "true")) }
    }

    @Test
    fun `legacy v1 JSON backup restores cleanly with backward compatibility`() = runTest {
        val legacyJson = """
            {
              "version": 1,
              "exportDate": 1700000000000,
              "appVersion": "1.0",
              "libraries": [
                {"libraryId": 10, "name": "Legacy Books", "type": "BOOK", "path": "/legacy"}
              ],
              "mediaItems": [
                {
                  "itemId": 99,
                  "libraryId": 10,
                  "filePath": "/legacy/book.epub",
                  "fileName": "book.epub",
                  "fileExtension": "epub",
                  "fileSize": 512,
                  "mediaType": "BOOK",
                  "hasMetadata": true
                }
              ],
              "metadata": [
                {"itemId": 99, "title": "Legacy Title"}
              ],
              "progress": [
                {"progressId": 5, "itemId": 99, "currentPage": 12, "percentage": 0.5}
              ],
              "bookmarks": [
                {"bookmarkId": 7, "itemId": 99, "title": "Chapter 2", "page": 12}
              ],
              "collections": [
                {"collectionId": 3, "name": "Legacy Shelf", "type": "READING_LIST"}
              ]
            }
        """.trimIndent()

        val legacyFile = File(tempDir, "cleverferret_backup_legacy.json").apply { writeText(legacyJson) }
        val repo = createRepository(targetDb)
        val result = repo.importLibraryFromUri(Uri.fromFile(legacyFile))

        assertTrue(result is ImportResult.Success)
        assertEquals(1, (result as ImportResult.Success).importedItems)

        val restoredItem = targetDb.mediaItemDao().getItemByPath("/legacy/book.epub")
        assertNotNull(restoredItem)
        assertEquals("Legacy Title", targetDb.metadataDao().getMetadataCommonByItemId(restoredItem!!.itemId)?.title)
        val restoredProgress = targetDb.mediaProgressDao().getProgressByItemIdSnapshot(restoredItem.itemId.toString())
        assertNotNull(restoredProgress)
        assertEquals(12, restoredProgress!!.currentPage)
        assertEquals(0.5f, restoredProgress.percentage, 0.001f)
        assertEquals(
            listOf(restoredItem.itemId.toString()),
            targetDb.mediaProgressDao().getInProgressItems().first().map { it.mediaItemId }
        )
        assertEquals(1, targetDb.bookmarkDao().getBookmarksByMediaItem(restoredItem.itemId).size)
        assertNotNull(targetDb.unifiedCollectionDao().getCollectionByName("Legacy Shelf"))
    }

    @Test
    fun `v3 portable backup round trips all media types and preserves newer local progress`() = runTest {
        seedMultiMediaSourceDatabase()
        val archiveFile = File(tempDir, "multi_media_v3.zip")
        val exportResult = createRepository(sourceDb).exportPortableBackupToUri(Uri.fromFile(archiveFile))
        assertTrue(exportResult is ExportResult.Success)

        val existingBookId = seedNewerLocalBookProgressInTarget()
        val importResult = createRepository(targetDb).importLibraryFromUri(
            inputUri = Uri.fromFile(archiveFile),
            overwriteExisting = false
        )
        assertTrue(importResult is ImportResult.Success)

        assertMultiMediaRestoredAndNewerLocalPreserved(existingBookId)
    }

    private suspend fun seedMultiMediaSourceDatabase() {
        val libId = sourceDb.libraryDao().insertLibrary(
            Library(name = "Unified Media", type = "BOOK", path = "/media")
        )
        val bookId = sourceDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libId, filePath = "/media/book.epub",
                fileName = "book.epub", fileExtension = "epub", mediaType = "BOOK"
            )
        )
        val comicId = sourceDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libId, filePath = "/media/comic.cbz",
                fileName = "comic.cbz", fileExtension = "cbz", mediaType = "COMIC"
            )
        )
        val audioId = sourceDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libId, filePath = "/media/audio.m4b",
                fileName = "audio.m4b", fileExtension = "m4b", mediaType = "AUDIOBOOK"
            )
        )
        val videoId = sourceDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = libId, filePath = "/media/movie.mkv",
                fileName = "movie.mkv", fileExtension = "mkv", mediaType = "MOVIE"
            )
        )

        val progressDao = sourceDb.mediaProgressDao()
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = bookId.toString(), mediaType = "BOOK",
                currentPage = 30, totalPages = 100, percentage = 0.30f, lastUpdated = 2_000L
            )
        )
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = comicId.toString(), mediaType = "COMIC",
                currentPage = 10, totalPages = 20, percentage = 0.50f, lastUpdated = 2_000L
            )
        )
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = audioId.toString(), mediaType = "AUDIOBOOK",
                positionMs = 60_000L, durationMs = 120_000L, percentage = 0.50f, lastUpdated = 2_000L
            )
        )
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = videoId.toString(), mediaType = "MOVIE",
                positionMs = 300_000L, durationMs = 600_000L, percentage = 0.50f, lastUpdated = 2_000L
            )
        )
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = "podcast_ep_77", mediaType = "PODCAST",
                positionMs = 45_000L, durationMs = 90_000L, percentage = 0.50f, lastUpdated = 2_000L
            )
        )
        progressDao.upsertProgress(
            MediaProgress(
                mediaItemId = "plex_999", mediaType = "MOVIE",
                positionMs = 120_000L, durationMs = 240_000L, percentage = 0.50f, lastUpdated = 2_000L
            )
        )
    }

    private suspend fun seedNewerLocalBookProgressInTarget(): Long {
        val targetLibId = targetDb.libraryDao().insertLibrary(
            Library(name = "Unified Media", type = "BOOK", path = "/media")
        )
        val existingBookId = targetDb.mediaItemDao().insertMediaItem(
            MediaItem(
                libraryId = targetLibId, filePath = "/media/book.epub",
                fileName = "book.epub", fileExtension = "epub", mediaType = "BOOK"
            )
        )
        targetDb.mediaProgressDao().upsertProgress(
            MediaProgress(
                mediaItemId = existingBookId.toString(),
                mediaType = "BOOK",
                currentPage = 80,
                totalPages = 100,
                percentage = 0.80f,
                lastUpdated = 9_000L
            )
        )
        return existingBookId
    }

    private suspend fun assertMultiMediaRestoredAndNewerLocalPreserved(existingBookId: Long) {
        val progressDao = targetDb.mediaProgressDao()
        val bookProgress = progressDao.getProgressByItemIdSnapshot(existingBookId.toString())
        assertEquals(80, bookProgress?.currentPage)
        assertEquals(9_000L, bookProgress?.lastUpdated)

        val restoredComic = targetDb.mediaItemDao().getItemByPath("/media/comic.cbz")!!
        val restoredAudio = targetDb.mediaItemDao().getItemByPath("/media/audio.m4b")!!
        val restoredVideo = targetDb.mediaItemDao().getItemByPath("/media/movie.mkv")!!

        assertEquals(10, progressDao.getProgressByItemIdSnapshot(restoredComic.itemId.toString())?.currentPage)
        assertEquals(60_000L, progressDao.getProgressByItemIdSnapshot(restoredAudio.itemId.toString())?.positionMs)
        assertEquals(300_000L, progressDao.getProgressByItemIdSnapshot(restoredVideo.itemId.toString())?.positionMs)
        assertEquals(45_000L, progressDao.getProgressByItemIdSnapshot("podcast_ep_77")?.positionMs)
        assertEquals(120_000L, progressDao.getProgressByItemIdSnapshot("plex_999")?.positionMs)

        val continueShelfIds = progressDao.getInProgressItems().first().map { it.mediaItemId }
        assertTrue(
            continueShelfIds.containsAll(
                listOf(
                    existingBookId.toString(),
                    restoredComic.itemId.toString(),
                    restoredAudio.itemId.toString(),
                    restoredVideo.itemId.toString(),
                    "podcast_ep_77",
                    "plex_999"
                )
            )
        )
    }

    @Test
    fun `goodreads CSV import persists multiple books without path collisions and exports back`() = runTest {
        val csvData = """
            Title,Author,Additional Authors,ISBN,ISBN13,Publisher,Number of Pages,Year Published,Original Publication Year,Progress,Series,Format,Language,Date Read,Date Added,Date Started,My Rating,My Review,Bookmark,Exclusive Shelf,Description
            "The Great Gatsby","F. Scott Fitzgerald","","0743273565","9780743273565","Scribner",180,2004,1925,180,"","Paperback","eng","2023/12/15","2023/11/01","2023/12/01",5,"Amazing book!",1,read,"Classic"
            "1984: A Novel","George Orwell","","0451524934","9780451524935","Signet Classic",328,1961,1949,0,"","Paperback","eng","","2024/01/05","",0,"",0,to-read,"Dystopian"
        """.trimIndent()

        val inputCsv = File(tempDir, "goodreads_in.csv").apply { writeText(csvData) }
        val repo = createRepository(targetDb)

        val firstImport = repo.importGoodreadsCsvFromUri(Uri.fromFile(inputCsv))
        assertTrue(firstImport is ImportResult.Success)
        assertEquals(2, (firstImport as ImportResult.Success).importedItems)
        assertEquals(0, firstImport.skippedItems)

        // Second import should skip both duplicates cleanly
        val secondImport = repo.importGoodreadsCsvFromUri(Uri.fromFile(inputCsv))
        assertTrue(secondImport is ImportResult.Success)
        assertEquals(0, (secondImport as ImportResult.Success).importedItems)
        assertEquals(2, (secondImport as ImportResult.Success).skippedItems)

        // Export back to Goodreads CSV
        val outputCsv = File(tempDir, "goodreads_out.csv")
        val exportResult = repo.exportGoodreadsCsvToUri(Uri.fromFile(outputCsv))
        assertTrue(exportResult is ExportResult.Success)
        assertEquals(2, (exportResult as ExportResult.Success).itemCount)
        val exportedText = outputCsv.readText()
        assertTrue(exportedText.contains("The Great Gatsby"))
        assertTrue(exportedText.contains("1984: A Novel"))
        assertTrue(exportedText.contains("F. Scott Fitzgerald"))
    }

    @Test
    fun `SAF error handling returns actionable errors for missing empty or corrupt backups`() = runTest {
        val repo = createRepository(targetDb)

        val missingFile = File(tempDir, "does_not_exist.zip")
        val missingResult = repo.importLibraryFromUri(Uri.fromFile(missingFile))
        assertTrue(missingResult is ImportResult.Error)

        val emptyFile = File(tempDir, "empty.zip").apply { writeBytes(ByteArray(0)) }
        val emptyResult = repo.importLibraryFromUri(Uri.fromFile(emptyFile))
        assertTrue(emptyResult is ImportResult.Error)
        assertTrue((emptyResult as ImportResult.Error).message.contains("empty", ignoreCase = true))

        val corruptFile = File(tempDir, "corrupt.json").apply { writeText("{not-valid-json") }
        val corruptResult = repo.importLibraryFromUri(Uri.fromFile(corruptFile))
        assertTrue(corruptResult is ImportResult.Error)

        assertFalse(repo.hasPersistedWritePermission(Uri.parse("content://com.example.docs/tree/backups")))
    }

    @Test
    fun `pruneOldScheduledBackups deletes oldest archives beyond retention limit`() {
        val repo = createRepository(targetDb)

        fun mockBackupDoc(name: String, modified: Long): DocumentFile = mockk(relaxed = true) {
            every { this@mockk.name } returns name
            every { isFile } returns true
            every { lastModified() } returns modified
            every { delete() } returns true
        }

        val newest = mockBackupDoc("cleverferret_auto_backup_20261205_120000.zip", 5000L)
        val second = mockBackupDoc("cleverferret_auto_backup_20261204_120000.zip", 4000L)
        val third = mockBackupDoc("cleverferret_auto_backup_20261203_120000.zip", 3000L)
        val oldest = mockBackupDoc("cleverferret_auto_backup_20261202_120000.zip", 2000L)
        val unrelated = mockBackupDoc("notes.txt", 1000L)

        val dir = mockk<DocumentFile> {
            every { listFiles() } returns arrayOf(oldest, newest, unrelated, third, second)
        }

        val deletedCount = repo.pruneOldScheduledBackups(dir, retentionCount = 2)
        assertEquals(2, deletedCount)

        verify(exactly = 0) { newest.delete() }
        verify(exactly = 0) { second.delete() }
        verify(exactly = 0) { unrelated.delete() }
        verify(exactly = 1) { third.delete() }
        verify(exactly = 1) { oldest.delete() }
    }
}
