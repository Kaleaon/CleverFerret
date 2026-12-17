package com.universalmedialibrary.services.scanner

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.api.plugin.CoverSize
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PersonInfo
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.api.plugin.RatingInfo
import com.universalmedialibrary.api.plugin.SeriesInfo
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import com.universalmedialibrary.data.local.entity.ScanMutationJournal
import com.universalmedialibrary.data.local.entity.ScanSession
import com.universalmedialibrary.data.local.entity.ScanSessionStatus
import com.universalmedialibrary.data.local.entity.ScanWorkItemState
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.services.AllMediaScanEntry
import com.universalmedialibrary.services.MediaScannerService
import com.universalmedialibrary.services.ingestion.SourceHealthMonitor
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngine
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngineImpl
import com.universalmedialibrary.services.pipeline.CatalogingPipelineResult
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineFailurePersistenceInterceptor
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.pipeline.PipelineStageInterceptorRegistry
import com.universalmedialibrary.services.pipeline.PipelineStatus
import com.universalmedialibrary.services.pipeline.RawMetadata
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import com.universalmedialibrary.workers.AutoScanConfig
import com.universalmedialibrary.workers.AutoScanWorker
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ScanDurabilityAndEnrichmentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Application
    private lateinit var database: AppDatabase
    private lateinit var scanCheckpointDao: ScanCheckpointDao
    private lateinit var coordinator: ScanResumeCoordinator
    private lateinit var runner: ResumableScanRunner

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scanCheckpointDao = database.scanCheckpointDao()
        coordinator = ScanResumeCoordinator(scanCheckpointDao)
        runner = ResumableScanRunner(scanCheckpointDao, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `device-wide ALL_MEDIA scan resumes after simulated mid-scan crash and skips checkpointed items`() = runBlocking {
        val entries = buildAllMediaEntries()
        var now = BASE_EPOCH_MS
        val clock = { now += STEP_MS; now }
        val config = ScanCheckpointConfig(
            checkpointRecordInterval = TEST_CHECKPOINT_INTERVAL,
            checkpointTimeIntervalMs = TEST_CHECKPOINT_TIME_MS,
            leaseDurationMs = LEASE_TTL_MS,
            partitionSize = TEST_PARTITION_SIZE
        )

        val pass1Processed = mutableListOf<String>()
        var countBeforeCrash = 0
        val crash = runCatching {
            runner.executeAllMediaScan(
                ResumableAllMediaScanRequest(entries, config = config, workerId = "worker-all-1", clock = clock)
            ) { entry ->
                if (countBeforeCrash == CRASH_AFTER_ITEMS) error("Simulated process death")
                countBeforeCrash++
                pass1Processed.add(entry.entryKey)
                ScanItemOutcome.Upserted(countBeforeCrash.toLong())
            }
        }
        assertThat(crash.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)

        val activeSession = scanCheckpointDao.getLatestSessionByType(ScanSession.SCAN_TYPE_ALL_MEDIA)
        assertThat(activeSession?.scanType).isEqualTo(ScanSession.SCAN_TYPE_ALL_MEDIA)
        assertThat(activeSession?.status).isEqualTo(ScanSessionStatus.ACTIVE.name)

        now += LEASE_TTL_MS + RECOVERY_EXTRA_MS
        val pass2Processed = mutableListOf<String>()
        val resumed = runner.executeAllMediaScan(
            ResumableAllMediaScanRequest(entries, config = config, workerId = "worker-all-2", clock = clock)
        ) { entry ->
            pass2Processed.add(entry.entryKey)
            ScanItemOutcome.Upserted(entry.entryKey.hashCode().toLong())
        }

        assertThat(resumed.resumed).isTrue()
        assertThat(resumed.completed).isTrue()
        assertThat(pass2Processed.count { it in pass1Processed }).isAtMost(TEST_CHECKPOINT_INTERVAL)
        assertThat((pass1Processed + pass2Processed).distinct()).hasSize(entries.size)

        assertThat(scanCheckpointDao.getSessionById(resumed.sessionId)?.status)
            .isEqualTo(ScanSessionStatus.COMPLETED.name)
        assertThat(scanCheckpointDao.getWorkItemsForSession(resumed.sessionId)
            .all { it.status == ScanWorkItemState.COMPLETED.name }).isTrue()
    }

    @Test
    fun `AutoScanWorker awaits terminal COMPLETED session before returning success`() = runBlocking {
        var dispatched = false
        val worker = buildAutoScanWorker(
            dispatch = { dispatched = true },
            timeoutMs = WORKER_TEST_TIMEOUT_MS
        )

        val startMs = System.currentTimeMillis()
        val sessionId = "all-media-success-session"
        scanCheckpointDao.upsertSession(
            ScanSession(
                sessionId = sessionId,
                scanRoot = ResumableScanRunner.ALL_MEDIA_SCAN_ROOT,
                libraryId = null,
                scanType = ScanSession.SCAN_TYPE_ALL_MEDIA,
                startedAt = startMs,
                updatedAt = startMs,
                status = ScanSessionStatus.ACTIVE.name
            )
        )

        val workDeferred = async { worker.doWork() }
        delay(WORKER_IN_FLIGHT_WAIT_MS)
        assertThat(dispatched).isTrue()
        assertThat(workDeferred.isCompleted).isFalse()

        val doneAt = System.currentTimeMillis()
        scanCheckpointDao.updateSessionStatus(
            sessionId = sessionId,
            status = ScanSessionStatus.COMPLETED.name,
            updatedAt = doneAt,
            completedAt = doneAt
        )

        val result = workDeferred.await()
        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        val lastEvent = JobStatusBus.latestByType.value[JobContractType.PERIODIC_METADATA_REFRESH]
        assertThat(lastEvent?.state).isEqualTo(JobExecutionState.SUCCEEDED)
    }

    @Test
    fun `AutoScanWorker returns retry when ALL_MEDIA session fails or cancels unexpectedly`() = runBlocking {
        for (terminalStatus in listOf(ScanSessionStatus.FAILED, ScanSessionStatus.CANCELLED)) {
            val now = System.currentTimeMillis()
            scanCheckpointDao.upsertSession(
                ScanSession(
                    sessionId = "all-media-${terminalStatus.name.lowercase()}",
                    scanRoot = ResumableScanRunner.ALL_MEDIA_SCAN_ROOT,
                    libraryId = null,
                    scanType = ScanSession.SCAN_TYPE_ALL_MEDIA,
                    startedAt = now,
                    updatedAt = now + STEP_MS,
                    completedAt = now + STEP_MS,
                    status = terminalStatus.name
                )
            )

            val worker = buildAutoScanWorker(
                dispatch = {},
                timeoutMs = WORKER_TEST_TIMEOUT_MS
            )
            val result = worker.doWork()
            assertThat(result).isEqualTo(ListenableWorker.Result.retry())
        }
    }

    @Test
    fun `SourceHealthMonitor persists failure counts and backoff expiry across process restarts`() = runBlocking {
        var now = BASE_EPOCH_MS
        val monitorA = SourceHealthMonitor(scanCheckpointDao = scanCheckpointDao, clock = { now })

        monitorA.recordFailure("opds-feed-1")
        now += STEP_MS
        monitorA.recordFailure("opds-feed-1")

        val healthBeforeRestart = monitorA.getHealth("opds-feed-1")
        assertThat(healthBeforeRestart.consecutiveFailures).isEqualTo(2)
        assertThat(healthBeforeRestart.lastFailureAt).isEqualTo(now)
        assertThat(healthBeforeRestart.blockedUntilEpochMs).isGreaterThan(now)

        // Simulate process restart with a fresh SourceHealthMonitor sharing the same Room DB
        val monitorB = SourceHealthMonitor(scanCheckpointDao = scanCheckpointDao, clock = { now })
        val reloaded = monitorB.getHealth("opds-feed-1")
        assertThat(reloaded).isEqualTo(healthBeforeRestart)

        val blockedResult = runCatching { monitorB.assertCanIngest("opds-feed-1") }
        assertThat(blockedResult.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)

        // Healthy source is unaffected
        monitorB.assertCanIngest("opds-feed-healthy")

        // Advance past backoff expiry and verify recovery + persistence of reset
        now = reloaded.blockedUntilEpochMs!! + STEP_MS
        monitorB.assertCanIngest("opds-feed-1")
        monitorB.recordSuccess("opds-feed-1")

        val monitorC = SourceHealthMonitor(scanCheckpointDao = scanCheckpointDao, clock = { now })
        val recovered = monitorC.getHealth("opds-feed-1")
        assertThat(recovered.consecutiveFailures).isEqualTo(0)
        assertThat(recovered.blockedUntilEpochMs).isNull()
    }

    @Test
    fun `ResumableScanRunner records bounded cataloging retries and dead-letter markers without blocking valid files`() = runBlocking {
        val dir = tempFolder.newFolder("mixed_folder")
        val validFile1 = File(dir, "01_valid.epub").apply { writeText("valid-1") }
        val corruptFile = File(dir, "02_corrupt.epub").apply { writeText("corrupt") }
        val validFile2 = File(dir, "03_valid.epub").apply { writeText("valid-2") }
        val files = listOf(validFile1, corruptFile, validFile2)
        val config = ScanCheckpointConfig(maxItemRetries = MAX_ITEM_RETRIES)

        var corruptCalls = 0
        var validCalls = 0

        repeat(MAX_ITEM_RETRIES + 1) {
            runner.executeLibraryScanWithOutcome(
                request = ResumableScanRequest(
                    scanRoot = dir.absolutePath,
                    libraryId = 1L,
                    files = files,
                    config = config
                )
            ) { file ->
                if (file == corruptFile) {
                    corruptCalls++
                    ScanItemOutcome.Failed("Corrupted EPUB archive", retryable = true)
                } else {
                    validCalls++
                    ScanItemOutcome.Upserted(file.name.hashCode().toLong())
                }
            }
        }

        // Valid files processed exactly once; corrupt file retried up to MAX_ITEM_RETRIES then dead-lettered
        assertThat(validCalls).isEqualTo(2)
        assertThat(corruptCalls).isEqualTo(MAX_ITEM_RETRIES)

        val corruptKey = ResumableScanRunner.buildIdempotencyKey(corruptFile)
        val journal = scanCheckpointDao.getJournalByIdempotencyKey(corruptKey)
        assertThat(journal).isNotNull()
        assertThat(journal!!.mutationType).isEqualTo(ScanMutationJournal.MUTATION_CATALOG_DEAD_LETTER)
        assertThat(journal.mediaItemId).isNull()

        val failureCheckpoint = scanCheckpointDao.getCheckpoint(
            sessionId = ResumableScanRunner.failureSessionIdForKey(corruptKey),
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE
        )
        assertThat(failureCheckpoint).isNotNull()
        assertThat(failureCheckpoint!!.highWatermark).isEqualTo(MAX_ITEM_RETRIES.toLong())
        assertThat(failureCheckpoint.cursorValue).contains("\"deadLetter\":true")
    }

    @Test
    fun `CatalogingPipelineEngineImpl registers persistence interceptor and stores stage failure reasons`() = runBlocking {
        val file = tempFolder.newFile("broken_stage.epub").apply { writeText("bad-data") }
        val registry = PipelineStageInterceptorRegistry()
        val failingProcessor = object : MetadataPipelineProcessor {
            override val stage: PipelineStage = PipelineStage.RAW_EXTRACTION
            override val name: String = "FailingExtractor"
            override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
                return context.copy(
                    status = PipelineStatus.FAILED,
                    errors = context.errors + "Corrupt OPF container"
                )
            }
        }

        val engine = CatalogingPipelineEngineImpl(
            processors = listOf(failingProcessor),
            interceptorRegistry = registry,
            scanCheckpointDao = scanCheckpointDao
        )

        assertThat(registry.getAllInterceptors().map { it.id })
            .contains(PipelineFailurePersistenceInterceptor.INTERCEPTOR_ID)

        val result = engine.execute(file = file, mediaType = "BOOK", libraryId = 1L)
        assertThat(result.isSuccess).isFalse()
        assertThat(result.isStaged).isFalse()

        val sessionId = PipelineFailurePersistenceInterceptor.sessionIdForFilePath(
            ResumableScanRunner.buildIdempotencyKey(file)
        )
        val checkpoint = scanCheckpointDao.getCheckpoint(
            sessionId = sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_PIPELINE_FAILURE
        )
        assertThat(checkpoint).isNotNull()
        val decoded = PipelineFailurePersistenceInterceptor.decodeRecord(checkpoint!!.cursorValue)
        assertThat(decoded).isNotNull()
        assertThat(decoded!!.stage).isEqualTo(PipelineStage.RAW_EXTRACTION.name)
        assertThat(decoded.errors).contains("Corrupt OPF container")
        assertThat(decoded.attempts).isEqualTo(1)
    }

    @Test
    fun `MediaScannerService skips tag indexing and cleans up bare MediaItem when cataloging fails`() = runBlocking {
        val service = Robolectric.buildService(MediaScannerService::class.java).get()
        val file = tempFolder.newFile("damaged.epub").apply { writeText("broken-epub") }
        val libraryId = database.libraryDao().insertLibrary(
            Library(name = "Books", type = "BOOK", path = file.parent!!, dateModified = BASE_EPOCH_MS)
        )
        val library = database.libraryDao().getLibraryById(libraryId)!!
        val tagListener = mockk<TagIndexingIngestionListener>(relaxed = true)
        val failingEngine = mockk<CatalogingPipelineEngine>()
        coEvery { failingEngine.execute(any(), any(), any(), any()) } answers {
            val failedCtx = CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = libraryId,
                status = PipelineStatus.FAILED,
                errors = listOf("Malformed ZIP header")
            )
            CatalogingPipelineResult(
                context = failedCtx,
                isSuccess = false,
                isStaged = false,
                message = "Cataloging pipeline failed: Malformed ZIP header"
            )
        }

        service.libraryDao = database.libraryDao()
        service.libraryScanSettingsDao = database.libraryScanSettingsDao()
        service.mediaItemDao = database.mediaItemDao()
        service.metadataDao = database.metadataDao()
        service.catalogingPipelineEngine = failingEngine
        service.tagIndexingListener = tagListener

        val outcome = service.processMediaFileWithOutcome(file = file, mediaType = "BOOK", forcedLibrary = library)
        assertThat(outcome).isInstanceOf(ScanItemOutcome.Failed::class.java)
        assertThat((outcome as ScanItemOutcome.Failed).errorMessage).contains("Malformed ZIP header")

        // Bare MediaItem row must not be stranded and tag indexing must be skipped
        assertThat(database.mediaItemDao().getItemByPath(file.absolutePath)).isNull()
        verify(exactly = 0) { tagListener.onMediaItemIngested(any()) }
    }

    @Test
    fun `RemoteEnrichmentProcessor falls back across providers and enriches music metadata`() = runBlocking {
        val pluginRegistry = mockk<PluginRegistry>()
        val schemaProcessor = SchemaNormalizationProcessor()
        val enrichmentProcessor = RemoteEnrichmentProcessor(pluginRegistry)

        val p1 = mockProvider(
            id = "p1",
            name = "Primary",
            types = setOf(PluginMediaType.MUSIC_TRACK),
            searchResult = MetadataSearchResult("m1", "p1", "Bohemian Rhapsody", mediaType = PluginMediaType.MUSIC_TRACK),
            details = null
        )
        val p2 = mockProvider(
            id = "p2",
            name = "MusicBrainz",
            types = setOf(PluginMediaType.MUSIC_TRACK),
            searchResult = MetadataSearchResult(
                "mb1", "p2", "Bohemian Rhapsody", year = 1975,
                coverUrl = "https://img/q.jpg", mediaType = PluginMediaType.MUSIC_TRACK
            ),
            details = MediaMetadata(
                id = "mb1",
                providerId = "p2",
                title = "Bohemian Rhapsody",
                description = "Rock opera single",
                authors = listOf(PersonInfo("Queen", role = "artist"), PersonInfo("Freddie Mercury", role = "composer")),
                publishDate = "1975-10-31",
                duration = 354L,
                genres = listOf("Rock"),
                mediaType = PluginMediaType.MUSIC_TRACK,
                additionalMetadata = mapOf(
                    "album" to "A Night at the Opera",
                    "albumArtist" to "Queen",
                    "trackNumber" to 11,
                    "totalTracks" to 12,
                    "musicBrainzTrackId" to "mb-track-1"
                )
            )
        )
        every { pluginRegistry.getMetadataProviders() } returns listOf(p1, p2)

        val musicFile = tempFolder.newFile("bohemian.mp3")
        val musicCtx = schemaProcessor.process(
            CatalogingPipelineContext(
                file = musicFile,
                mediaType = "MUSIC",
                libraryId = 1L,
                rawMetadata = RawMetadata(title = "Bohemian Rhapsody")
            )
        )
        val enrichedMusic = enrichmentProcessor.process(musicCtx)
        assertThat(enrichedMusic.musicTrackMetadata?.artist).isEqualTo("Queen")
        assertThat(enrichedMusic.musicTrackMetadata?.album).isEqualTo("A Night at the Opera")
        assertThat(enrichedMusic.musicTrackMetadata?.composer).isEqualTo("Freddie Mercury")
        assertThat(enrichedMusic.musicTrackMetadata?.trackNumber).isEqualTo(11)
        assertThat(enrichedMusic.musicTrackMetadata?.musicBrainzTrackId).isEqualTo("mb-track-1")
        assertThat(enrichedMusic.musicTrackMetadata?.duration).isEqualTo(354_000L)
    }

    @Test
    fun `RemoteEnrichmentProcessor enriches movie metadata`() = runBlocking {
        val pluginRegistry = mockk<PluginRegistry>()
        val schemaProcessor = SchemaNormalizationProcessor()
        val enrichmentProcessor = RemoteEnrichmentProcessor(pluginRegistry)

        val movieProvider = mockProvider(
            id = "tmdb",
            name = "TMDB",
            types = setOf(PluginMediaType.MOVIE),
            searchResult = MetadataSearchResult(
                id = "tmdb-603",
                providerId = "tmdb",
                title = "The Matrix",
                year = 1999,
                coverUrl = "https://img/matrix.jpg",
                mediaType = PluginMediaType.MOVIE
            ),
            details = MediaMetadata(
                id = "tmdb-603",
                providerId = "tmdb",
                title = "The Matrix",
                description = "A computer hacker learns the truth about reality.",
                publishDate = "1999-03-31",
                duration = 8160L,
                rating = RatingInfo(8.7f, 20_000),
                series = SeriesInfo("The Matrix Collection", position = 1f),
                mediaType = PluginMediaType.MOVIE,
                additionalMetadata = mapOf(
                    "imdbId" to "tt0133093",
                    "tmdbId" to "603",
                    "certification" to "R",
                    "franchise" to "Matrix"
                )
            )
        )
        every { pluginRegistry.getMetadataProviders() } returns listOf(movieProvider)

        val movieFile = tempFolder.newFile("matrix.mkv")
        val movieCtx = schemaProcessor.process(
            CatalogingPipelineContext(
                file = movieFile,
                mediaType = "MOVIE",
                libraryId = 1L,
                rawMetadata = RawMetadata(title = "The Matrix")
            )
        )
        val enrichedMovie = enrichmentProcessor.process(movieCtx)
        assertThat(enrichedMovie.movieMetadata?.runtime).isEqualTo(136)
        assertThat(enrichedMovie.movieMetadata?.imdbId).isEqualTo("tt0133093")
        assertThat(enrichedMovie.movieMetadata?.tmdbId).isEqualTo("603")
        assertThat(enrichedMovie.movieMetadata?.collection).isEqualTo("The Matrix Collection")
        assertThat(enrichedMovie.movieMetadata?.certification).isEqualTo("R")
    }

    @Test
    fun `RemoteEnrichmentProcessor enriches comic metadata`() = runBlocking {
        val pluginRegistry = mockk<PluginRegistry>()
        val schemaProcessor = SchemaNormalizationProcessor()
        val enrichmentProcessor = RemoteEnrichmentProcessor(pluginRegistry)

        val comicProvider = mockProvider(
            id = "comicvine",
            name = "ComicVine",
            types = setOf(PluginMediaType.COMIC),
            searchResult = MetadataSearchResult(
                id = "cv-1",
                providerId = "comicvine",
                title = "Saga #1",
                year = 2012,
                coverUrl = "https://img/saga1.jpg",
                mediaType = PluginMediaType.COMIC
            ),
            details = MediaMetadata(
                id = "cv-1",
                providerId = "comicvine",
                title = "Saga #1",
                description = "Space opera comic debut.",
                publisher = "Image Comics",
                publishDate = "2012-03-14",
                authors = listOf(PersonInfo("Brian K. Vaughan"), PersonInfo("Fiona Staples")),
                series = SeriesInfo("Saga", position = 1f),
                coverUrls = mapOf(CoverSize.LARGE to "https://img/saga1.jpg"),
                mediaType = PluginMediaType.COMIC
            )
        )
        every { pluginRegistry.getMetadataProviders() } returns listOf(comicProvider)

        val comicFile = tempFolder.newFile("saga_01.cbz")
        val comicCtx = schemaProcessor.process(
            CatalogingPipelineContext(
                file = comicFile,
                mediaType = "COMIC",
                libraryId = 1L,
                rawMetadata = RawMetadata(title = "Saga #1")
            )
        )
        val enrichedComic = enrichmentProcessor.process(comicCtx)
        assertThat(enrichedComic.bookMetadata?.publisher).isEqualTo("Image Comics")
        assertThat(enrichedComic.bookMetadata?.series).isEqualTo("Saga")
        assertThat(enrichedComic.bookMetadata?.seriesIndex).isEqualTo(1f)
        assertThat(enrichedComic.bookMetadata?.additionalAuthors).contains("Fiona Staples")
        assertThat(enrichedComic.normalizedCommon?.summary).isEqualTo("Space opera comic debut.")
    }

    private fun buildAutoScanWorker(
        dispatch: () -> Unit,
        timeoutMs: Long
    ): AutoScanWorker {
        val foregroundUpdater = mockk<androidx.work.ForegroundUpdater>()
        every { foregroundUpdater.setForegroundAsync(any(), any(), any()) } returns
            com.google.common.util.concurrent.Futures.immediateFuture(null)
        val workerParams = mockk<WorkerParameters>(relaxed = true)
        every { workerParams.id } returns java.util.UUID.randomUUID()
        every { workerParams.foregroundUpdater } returns foregroundUpdater
        return AutoScanWorker(
            appContext = context,
            params = workerParams,
            scanCheckpointDaoOverride = scanCheckpointDao,
            dispatchScanOverride = dispatch,
            config = AutoScanConfig(
                pollIntervalMs = WORKER_POLL_MS,
                timeoutMs = timeoutMs
            )
        )
    }

    private fun buildAllMediaEntries(): List<ResumableScanEntry<AllMediaScanEntry>> {
        val list = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
        for (i in 1..BOOKS_COUNT) {
            val uri = Uri.parse("content://media/external/file/$i")
            val key = uri.toString()
            list.add(
                ResumableScanEntry(
                    entryKey = key,
                    idempotencyKey = ResumableScanRunner.buildEntryIdempotencyKey(key, 1024L, BASE_EPOCH_MS),
                    partitionGroup = "mediastore_books",
                    payload = AllMediaScanEntry.MediaStoreEntry(
                        uri, "book_$i.epub", 1024L, BASE_EPOCH_MS, "BOOK", "application/epub+zip"
                    )
                )
            )
        }
        for (i in 1..AUDIO_COUNT) {
            val uri = Uri.parse("content://media/external/audio/media/$i")
            val key = uri.toString()
            list.add(
                ResumableScanEntry(
                    entryKey = key,
                    idempotencyKey = ResumableScanRunner.buildEntryIdempotencyKey(key, 512_000L, BASE_EPOCH_MS),
                    partitionGroup = "mediastore_audio",
                    payload = AllMediaScanEntry.MediaStoreEntry(
                        uri, "track_$i.mp3", 512_000L, BASE_EPOCH_MS,
                        "MUSIC", "audio/mpeg", durationMs = 180_000L
                    )
                )
            )
        }
        return list
    }

    private fun mockProvider(
        id: String,
        name: String,
        types: Set<PluginMediaType>,
        searchResult: MetadataSearchResult?,
        details: MediaMetadata?
    ): MetadataProviderPlugin {
        val provider = mockk<MetadataProviderPlugin>()
        every { provider.id } returns id
        every { provider.name } returns name
        every { provider.supportedMediaTypes } returns types
        coEvery { provider.search(any()) } returns Result.success(listOfNotNull(searchResult))
        coEvery { provider.fetchDetails(any(), any()) } returns if (details != null) {
            Result.success(details)
        } else {
            Result.failure(IllegalStateException("Provider timeout"))
        }
        return provider
    }

    companion object {
        private const val BASE_EPOCH_MS = 1_700_000_000_000L
        private const val STEP_MS = 50L
        private const val LEASE_TTL_MS = 60_000L
        private const val RECOVERY_EXTRA_MS = 1_000L
        private const val TEST_CHECKPOINT_INTERVAL = 5
        private const val TEST_CHECKPOINT_TIME_MS = 10_000L
        private const val TEST_PARTITION_SIZE = 10
        private const val BOOKS_COUNT = 15
        private const val AUDIO_COUNT = 15
        private const val CRASH_AFTER_ITEMS = 12
        private const val MAX_ITEM_RETRIES = 3
        private const val WORKER_POLL_MS = 10L
        private const val WORKER_TEST_TIMEOUT_MS = 5_000L
        private const val WORKER_IN_FLIGHT_WAIT_MS = 60L
    }
}
