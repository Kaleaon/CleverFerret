package com.universalmedialibrary.services.calibre

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.repository.APIKeyRepository
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.CalibreDatabaseReader
import com.universalmedialibrary.services.CalibreImportService
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.calibre.CalibreSqliteBridge
import com.universalmedialibrary.services.integration.calibre.CalibreWriteResult
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngine
import com.universalmedialibrary.services.pipeline.CatalogingPipelineResult
import com.universalmedialibrary.services.pipeline.PipelineStatus
import com.universalmedialibrary.services.tagging.MediaFormatTagExtractor
import com.universalmedialibrary.services.tagging.UnifiedTagIndexingListener
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CalibreTwoWayBridgeAndStagingTest {

    private lateinit var context: Context
    private lateinit var tempLibraryDir: File
    private lateinit var tempDbFile: File
    private lateinit var appDatabase: AppDatabase
    private lateinit var calibreReader: CalibreDatabaseReader
    private lateinit var sqliteBridge: CalibreSqliteBridge

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempLibraryDir = File(context.cacheDir, "calibre_two_way_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        tempDbFile = File(tempLibraryDir, "metadata.db")
        setupFullCalibreDatabase(tempDbFile)

        appDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        calibreReader = CalibreDatabaseReader(context)
        sqliteBridge = CalibreSqliteBridge()
    }

    @After
    fun tearDown() {
        appDatabase.close()
        tempLibraryDir.deleteRecursively()
    }

    private fun setupFullCalibreDatabase(dbFile: File) {
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            createCalibreBooksAndLinkTables(db)
            createCalibreTaxonomyAndMetaTables(db)
            seedCalibreSampleData(db)
        }
    }

    private fun createCalibreBooksAndLinkTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE books (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                sort TEXT,
                timestamp TEXT,
                pubdate TEXT,
                series_index REAL,
                author_sort TEXT,
                isbn TEXT,
                lccn TEXT,
                path TEXT NOT NULL,
                flags INTEGER,
                uuid TEXT,
                has_cover BOOL,
                last_modified TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE TABLE authors (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL COLLATE NOCASE, " +
                "sort TEXT COLLATE NOCASE, link TEXT)"
        )
        db.execSQL(
            "CREATE TABLE books_authors_link (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book INTEGER NOT NULL, author INTEGER NOT NULL, UNIQUE(book, author))"
        )
        db.execSQL(
            "CREATE TABLE series (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL COLLATE NOCASE, sort TEXT COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE TABLE books_series_link (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book INTEGER NOT NULL, series INTEGER NOT NULL, UNIQUE(book, series))"
        )
    }

    private fun createCalibreTaxonomyAndMetaTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE tags (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE TABLE books_tags_link (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book INTEGER NOT NULL, tag INTEGER NOT NULL, UNIQUE(book, tag))"
        )
        db.execSQL(
            "CREATE TABLE publishers (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE TABLE books_publishers_link (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book INTEGER NOT NULL, publisher INTEGER NOT NULL, UNIQUE(book, publisher))"
        )
        db.execSQL(
            "CREATE TABLE identifiers (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, book INTEGER NOT NULL, " +
                "type TEXT NOT NULL, val TEXT NOT NULL COLLATE NOCASE, UNIQUE(book, type))"
        )
        db.execSQL(
            "CREATE TABLE comments (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book INTEGER NOT NULL, text TEXT NOT NULL COLLATE NOCASE)"
        )
    }

    private fun seedCalibreSampleData(db: SQLiteDatabase) {
        db.execSQL(
            "INSERT INTO books (id, title, sort, path, series_index) " +
                "VALUES (1, 'Dune', 'Dune', 'Frank Herbert/Dune', 1.0)"
        )
        db.execSQL(
            "INSERT INTO books (id, title, sort, path, series_index) " +
                "VALUES (2, 'Hyperion', 'Hyperion', 'Dan Simmons/Hyperion', 1.0)"
        )

        db.execSQL("INSERT INTO authors (id, name, sort) VALUES (10, 'Frank Herbert', 'Herbert, Frank')")
        db.execSQL("INSERT INTO authors (id, name, sort) VALUES (11, 'Dan Simmons', 'Simmons, Dan')")
        db.execSQL("INSERT INTO books_authors_link (book, author) VALUES (1, 10)")
        db.execSQL("INSERT INTO books_authors_link (book, author) VALUES (2, 11)")

        db.execSQL("INSERT INTO tags (id, name) VALUES (20, 'Sci-Fi')")
        db.execSQL("INSERT INTO tags (id, name) VALUES (21, 'Space Opera')")
        db.execSQL("INSERT INTO tags (id, name) VALUES (22, 'Hugo Winner')")
        db.execSQL("INSERT INTO books_tags_link (book, tag) VALUES (1, 20)")
        db.execSQL("INSERT INTO books_tags_link (book, tag) VALUES (1, 21)")
        db.execSQL("INSERT INTO books_tags_link (book, tag) VALUES (2, 20)")
        db.execSQL("INSERT INTO books_tags_link (book, tag) VALUES (2, 22)")

        db.execSQL("INSERT INTO comments (book, text) VALUES (1, 'Desert planet saga')")
    }

    private fun createMockPipelineEngine(): CatalogingPipelineEngine {
        val mockPipelineEngine = mockk<CatalogingPipelineEngine>()
        coEvery { mockPipelineEngine.execute(any(), any(), any(), any()) } answers {
            val file = firstArg<File>()
            val mediaType = secondArg<String>()
            val libId = thirdArg<Long>()
            CatalogingPipelineResult(
                context = CatalogingPipelineContext(
                    file = file,
                    mediaType = mediaType,
                    libraryId = libId,
                    confidenceScore = 0.91f,
                    status = PipelineStatus.STAGED,
                    isStaged = false
                ),
                isSuccess = true,
                isStaged = false,
                message = "Processed"
            )
        }
        return mockPipelineEngine
    }

    private fun createMockTagExtractor(): MediaFormatTagExtractor {
        val mockExtractor = mockk<MediaFormatTagExtractor>()
        coEvery { mockExtractor.extractTags(any()) } returns emptyList()
        every { mockExtractor.normalizeTags(any()) } answers {
            firstArg<List<String?>>()
                .filterNotNull()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
        }
        return mockExtractor
    }

    @Test
    fun `CalibreImportService routes books through pipeline, stages candidates, and indexes tags`() =
        runTest {
            val libraryId = appDatabase.libraryDao().insertLibrary(
                Library(name = "Calibre Test", path = tempLibraryDir.absolutePath, type = "BOOK")
            )

            val mockPipelineEngine = createMockPipelineEngine()
            val stagingRepository = MetadataStagingRepository(
                stagedMetadataCandidateDao = appDatabase.stagedMetadataCandidateDao(),
                metadataDao = appDatabase.metadataDao(),
                mediaItemDao = appDatabase.mediaItemDao(),
                unifiedTagDao = appDatabase.unifiedTagDao(),
                ioDispatcher = Dispatchers.Unconfined,
                externalMediaEntityDao = appDatabase.externalMediaEntityDao(),
                calibreSqliteBridge = sqliteBridge
            )

            val tagListener = UnifiedTagIndexingListener(
                unifiedTagDao = appDatabase.unifiedTagDao(),
                tagExtractor = createMockTagExtractor(),
                dispatcher = Dispatchers.IO
            )

            val importService = CalibreImportService(
                database = appDatabase,
                mediaItemDao = appDatabase.mediaItemDao(),
                metadataDao = appDatabase.metadataDao(),
                calibreReader = calibreReader,
                unifiedTagDao = appDatabase.unifiedTagDao(),
                catalogingPipelineEngine = mockPipelineEngine,
                metadataStagingRepository = stagingRepository,
                tagIndexingListener = tagListener
            )

            importService.importCalibreDatabase(
                calibreDbPath = tempDbFile.absolutePath,
                libraryRootPath = tempLibraryDir.absolutePath,
                libraryId = libraryId
            )

            tagListener.flush()

            // Criterion 1: CatalogingPipelineEngine invoked for every discovered book file
            coVerify(exactly = 2) { mockPipelineEngine.execute(any(), eq("BOOK"), eq(libraryId), any()) }

            // Requirement 2: Staged candidates created in MetadataStagingRepository
            val pendingCandidates = stagingRepository.getPendingCandidates()
            assertThat(pendingCandidates).hasSize(2)
            assertThat(pendingCandidates.map { it.title }).containsExactly("Dune", "Hyperion")
            assertThat(pendingCandidates.all { it.source == "Calibre" }).isTrue()
            val duneCandidate = pendingCandidates.first { it.title == "Dune" }
            assertThat(duneCandidate.tags).contains("Sci-Fi")
            assertThat(duneCandidate.tags).contains("Space Opera")

            // Criterion 2: UnifiedTagIndexingListener registered all imported Calibre tags in UnifiedTagDao
            val allMediaItems = appDatabase.mediaItemDao().getAllMediaItems()
            assertThat(allMediaItems).hasSize(2)
            val indexedTags = allMediaItems.flatMap { item ->
                appDatabase.unifiedTagDao().getTagsForItemSync(item.itemId).map { it.name }
            }
            assertThat(indexedTags).containsAtLeast("Sci-Fi", "Space Opera", "Hugo Winner")
        }

    @Test
    fun `syncReadingProgressToCalibre writes progress atomically to external SQLite DB without sidecar files`() =
        runTest {
            val service = CalibreIntegrationService(
                context = context,
                apiKeyRepository = mockk<APIKeyRepository>(relaxed = true),
                externalMediaEntityDao = appDatabase.externalMediaEntityDao(),
                mediaItemDao = appDatabase.mediaItemDao(),
                database = appDatabase,
                calibreImportService = null,
                calibreReader = calibreReader,
                calibreSqliteBridge = sqliteBridge
            )

            service.connectToLocalLibrary("Local Calibre", tempDbFile.absolutePath)
            val syncResult = service.syncLibraries()
            assertThat(syncResult.successful).isTrue()

            // Criterion 3: Update reading progress and verify external SQLite row updated
            val writeOk = service.syncReadingProgressToCalibre("1", 0.675f)
            assertThat(writeOk).isTrue()

            val persistedInSqlite = sqliteBridge.readReadingProgress(tempDbFile.absolutePath, 1L)
            assertThat(persistedInSqlite).isNotNull()
            assertThat(persistedInSqlite!!).isWithin(0.001f).of(0.675f)

            // Verify two-way read-back from Calibre
            val readBack = service.syncReadingProgressFromCalibre("1")
            assertThat(readBack).isWithin(0.001f).of(0.675f)

            // Verify no persistent -wal or -shm sidecar files remain next to metadata.db
            assertThat(File("${tempDbFile.absolutePath}-wal").exists()).isFalse()
            assertThat(File("${tempDbFile.absolutePath}-shm").exists()).isFalse()
        }

    @Test
    fun `MetadataStagingRepository approveCandidate writes approved title, authors, and user tags back to Calibre SQLite DB`() =
        runTest {
            val stagingRepository = MetadataStagingRepository(
                stagedMetadataCandidateDao = appDatabase.stagedMetadataCandidateDao(),
                metadataDao = appDatabase.metadataDao(),
                mediaItemDao = appDatabase.mediaItemDao(),
                unifiedTagDao = appDatabase.unifiedTagDao(),
                ioDispatcher = Dispatchers.Unconfined,
                externalMediaEntityDao = appDatabase.externalMediaEntityDao(),
                calibreSqliteBridge = sqliteBridge
            )

            val service = CalibreIntegrationService(
                context = context,
                apiKeyRepository = mockk<APIKeyRepository>(relaxed = true),
                externalMediaEntityDao = appDatabase.externalMediaEntityDao(),
                mediaItemDao = appDatabase.mediaItemDao(),
                database = appDatabase,
                calibreImportService = null,
                calibreReader = calibreReader,
                calibreSqliteBridge = sqliteBridge
            )

            service.connectToLocalLibrary("Local Calibre", tempDbFile.absolutePath)
            service.syncLibraries()

            val duneEntity = appDatabase.externalMediaEntityDao().getByProviderAndExternalId("calibre", "1")
            assertThat(duneEntity).isNotNull()
            val mediaItemId = duneEntity!!.mediaItemId!!

            // Stage an edited candidate with updated title and user tags
            val candidateId = stagingRepository.stageCandidate(
                StagedMetadataCandidate(
                    itemId = mediaItemId,
                    title = "Dune (Collector Edition)",
                    tags = "Sci-Fi, Desert Classic, Must Read",
                    source = "Calibre"
                )
            )

            val approved = stagingRepository.approveCandidate(candidateId)
            assertThat(approved).isTrue()

            // Verify external Calibre metadata.db reflects approved title, authors, and tags
            val refreshedBooks = calibreReader.readBooks(tempDbFile.absolutePath)
            val updatedDune = refreshedBooks[1L]
            assertThat(updatedDune).isNotNull()
            assertThat(updatedDune?.title).isEqualTo("Dune (Collector Edition)")
            assertThat(updatedDune?.authorNames).containsExactly("Frank Herbert")
            assertThat(updatedDune?.tags).containsExactly("Sci-Fi", "Desert Classic", "Must Read")
        }

    @Test
    fun `Failed SQLite write transaction rolls back via savepoint and preserves backup snapshot`() =
        runTest {
            val result = sqliteBridge.executeWriteTransaction(tempDbFile.absolutePath, 1L) { db ->
                // Mutate book title inside transaction, then force a failure
                db.execSQL("UPDATE books SET title = 'CORRUPTED_TITLE' WHERE id = 1")
                error("Simulated disk/constraint failure")
            }

            assertThat(result).isInstanceOf(CalibreWriteResult.Failure::class.java)
            val failure = result as CalibreWriteResult.Failure
            assertThat(failure.rolledBackViaSavepoint).isTrue()
            assertThat(failure.backupFilePath).isNotNull()
            assertThat(File(failure.backupFilePath!!).exists()).isTrue()

            // Verify original title in Calibre database remained intact after savepoint rollback
            val books = calibreReader.readBooks(tempDbFile.absolutePath)
            assertThat(books[1L]?.title).isEqualTo("Dune")

            // Clean up backup created in temp dir
            File(failure.backupFilePath!!).delete()
        }

    @Test
    fun `CalibreSqliteBridge rejects writes when metadata db file lacks write permission`() =
        runTest {
            val readOnlyDir = File(tempLibraryDir, "readonly_lib").apply { mkdirs() }
            val readOnlyDb = File(readOnlyDir, "metadata.db")
            tempDbFile.copyTo(readOnlyDb, overwrite = true)
            readOnlyDb.setReadOnly()

            try {
                // Only assert permission denial if the OS/filesystem honors setReadOnly (non-root)
                if (!readOnlyDb.canWrite()) {
                    val result = sqliteBridge.writeReadingProgress(readOnlyDb.absolutePath, 1L, 0.5f)
                    assertThat(result).isInstanceOf(CalibreWriteResult.Failure::class.java)
                    assertThat((result as CalibreWriteResult.Failure).reason).contains("permission")
                }
            } finally {
                readOnlyDb.setWritable(true)
            }
        }

    @Test
    fun `WorkScheduler registers and cancels periodic Calibre library sync job`() {
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val workManager = WorkManager.getInstance(context)

        WorkScheduler.schedulePeriodicCalibreSync(context, intervalMinutes = 360L, requiresBatteryNotLow = true)

        assertThat(WorkScheduler.calibreLibrarySyncContract.type).isEqualTo(JobContractType.CALIBRE_LIBRARY_SYNC)
        val workInfos = workManager.getWorkInfosForUniqueWork(WorkScheduler.CALIBRE_SYNC_WORK_NAME).get()
        assertThat(workInfos).isNotEmpty()
        assertThat(workInfos.first().state).isEqualTo(WorkInfo.State.ENQUEUED)
        assertThat(workInfos.first().tags).contains(WorkScheduler.CALIBRE_SYNC_WORK_NAME)

        WorkScheduler.cancelPeriodicCalibreSync(context)
        val cancelledInfos = workManager.getWorkInfosForUniqueWork(WorkScheduler.CALIBRE_SYNC_WORK_NAME).get()
        assertThat(cancelledInfos.first().state).isEqualTo(WorkInfo.State.CANCELLED)
    }

    @Test
    fun `reconcileLocalLibraries picks up external modifications from Calibre SQLite DB`() =
        runTest {
            val service = CalibreIntegrationService(
                context = context,
                apiKeyRepository = mockk<APIKeyRepository>(relaxed = true),
                externalMediaEntityDao = appDatabase.externalMediaEntityDao(),
                mediaItemDao = appDatabase.mediaItemDao(),
                database = appDatabase,
                calibreImportService = null,
                calibreReader = calibreReader,
                calibreSqliteBridge = sqliteBridge
            )

            service.connectToLocalLibrary("Local Calibre", tempDbFile.absolutePath)
            service.syncLibraries()

            // Simulate an external Calibre desktop modification
            SQLiteDatabase.openDatabase(tempDbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("UPDATE books SET title = 'Dune Revised' WHERE id = 1")
            }

            val reconcileResult = service.reconcileLocalLibraries()
            assertThat(reconcileResult.successful).isTrue()
            assertThat(reconcileResult.itemsProcessed).isEqualTo(2)

            val entity = appDatabase.externalMediaEntityDao().getByProviderAndExternalId("calibre", "1")
            assertThat(entity?.title).isEqualTo("Dune Revised")
        }
}
