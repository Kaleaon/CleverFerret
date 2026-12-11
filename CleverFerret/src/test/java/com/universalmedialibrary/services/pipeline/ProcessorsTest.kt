package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.media.MetadataExtractionService
import com.universalmedialibrary.services.pipeline.processors.RawExtractionProcessor
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import com.universalmedialibrary.services.pipeline.processors.StagingPersistenceProcessor
import com.universalmedialibrary.services.tagging.MediaFormatTagExtractor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessorsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `test Stage 1 RawExtractionProcessor extracts metadata`() = runBlocking {
        val metadataExtractionService = mockk<MetadataExtractionService>()
        val processor = RawExtractionProcessor(metadataExtractionService)

        val file = tempFolder.newFile("test_audio.mp3")
        val raw = RawMetadata(
            title = "Sample Song",
            creators = listOf("Sample Artist"),
            album = "Sample Album",
            confidenceScore = 0.88f,
            source = "ID3_TAG_EXTRACTION"
        )

        coEvery { metadataExtractionService.extractRawMetadata(file, "MUSIC") } returns raw

        val initialContext = CatalogingPipelineContext(
            file = file,
            mediaType = "MUSIC",
            libraryId = 10L
        )

        val resultContext = processor.process(initialContext)

        assertNotNull(resultContext.rawMetadata)
        assertEquals("Sample Song", resultContext.rawMetadata?.title)
        assertEquals(0.88f, resultContext.confidenceScore)
    }

    @Test
    fun `test Stage 2 SchemaNormalizationProcessor generates sortTitle and entities`() = runBlocking {
        val processor = SchemaNormalizationProcessor()

        val file = tempFolder.newFile("The_Matrix.mkv")
        val raw = RawMetadata(
            title = "The Matrix",
            creators = listOf("Wachowskis"),
            durationMs = 8160000L, // ~136 min
            resolution = "1920x1080",
            confidenceScore = 0.80f
        )

        val context = CatalogingPipelineContext(
            file = file,
            mediaType = "MOVIE",
            libraryId = 5L,
            rawMetadata = raw,
            confidenceScore = 0.80f
        )

        val resultContext = processor.process(context)

        val common = resultContext.normalizedCommon
        assertNotNull(common)
        assertEquals("The Matrix", common?.title)
        assertEquals("Matrix, The", common?.sortTitle)

        val movie = resultContext.movieMetadata
        assertNotNull(movie)
        assertEquals(136, movie?.runtime)
        assertEquals("1920x1080", movie?.resolution)
        assertTrue(resultContext.confidenceScore > 0.80f)
    }

    @Test
    fun `test Stage 3 RemoteEnrichmentProcessor enriches missing fields from plugin`() = runBlocking {
        val pluginRegistry = mockk<PluginRegistry>()
        val provider = mockk<MetadataProviderPlugin>()

        coEvery { provider.id } returns "goodreads_plugin"
        coEvery { provider.name } returns "Goodreads Plugin"
        coEvery { provider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)

        val searchResult = MetadataSearchResult(
            id = "ext_123",
            providerId = "goodreads_plugin",
            title = "Dune",
            coverUrl = "https://example.com/dune.jpg",
            mediaType = PluginMediaType.BOOK
        )

        val mediaMetadata = MediaMetadata(
            id = "ext_123",
            providerId = "goodreads_plugin",
            title = "Dune",
            description = "A classic sci-fi epic set on Arrakis.",
            isbn = "9780441172719",
            publisher = "Chilton Books",
            mediaType = PluginMediaType.BOOK
        )

        coEvery { provider.search(any()) } returns Result.success(listOf(searchResult))
        coEvery { provider.fetchDetails("ext_123", PluginMediaType.BOOK) } returns Result.success(mediaMetadata)
        coEvery { pluginRegistry.getMetadataProviders() } returns listOf(provider)

        val processor = RemoteEnrichmentProcessor(pluginRegistry)

        val file = tempFolder.newFile("Dune.epub")
        val raw = RawMetadata(title = "Dune", creators = listOf("Frank Herbert"), confidenceScore = 0.70f)

        val schemaProcessor = SchemaNormalizationProcessor()
        var context = CatalogingPipelineContext(file = file, mediaType = "BOOK", libraryId = 1L, rawMetadata = raw, confidenceScore = 0.70f)
        context = schemaProcessor.process(context)

        val enrichedContext = processor.process(context)

        assertEquals("A classic sci-fi epic set on Arrakis.", enrichedContext.normalizedCommon?.summary)
        assertEquals("https://example.com/dune.jpg", enrichedContext.normalizedCommon?.coverImagePath)
        assertEquals("9780441172719", enrichedContext.bookMetadata?.isbn)
        assertTrue(enrichedContext.confidenceScore > 0.70f)
    }

    @Test
    fun `test Stage 4 StagingPersistenceProcessor routes low confidence to staging`() = runBlocking {
        val mediaItemDao = mockk<MediaItemDao>()
        val metadataDao = mockk<MetadataDao>()
        val metadataStagingRepository = mockk<MetadataStagingRepository>()

        val processor = StagingPersistenceProcessor(mediaItemDao, metadataDao, metadataStagingRepository)

        val file = tempFolder.newFile("low_confidence.epub")
        val dummyMediaItem = MediaItem(itemId = 300L, libraryId = 1L, filePath = file.absolutePath, fileName = file.name, fileExtension = "epub", fileSize = 100L, mediaType = "BOOK")

        coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns dummyMediaItem
        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
        coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 888L

        val context = CatalogingPipelineContext(
            file = file,
            mediaType = "BOOK",
            libraryId = 1L,
            confidenceScore = 0.65f // < 0.85f threshold
        )

        val result = processor.process(context)

        assertTrue(result.isStaged)
        assertEquals(PipelineStatus.STAGED, result.status)
        assertEquals(888L, result.stagedCandidateId)

        coVerify { metadataStagingRepository.stageMetadataCommon(eq(300L), any(), any(), eq(0.65f), any()) }
    }

    @Test
    fun `test Stage 4 StagingPersistenceProcessor routes high confidence to staging with unverified status`() =
        runBlocking {
            val mediaItemDao = mockk<MediaItemDao>()
            val metadataDao = mockk<MetadataDao>()
            val metadataStagingRepository = mockk<MetadataStagingRepository>()

            val processor = StagingPersistenceProcessor(mediaItemDao, metadataDao, metadataStagingRepository)

            val file = tempFolder.newFile("high_confidence.epub")
            val dummyMediaItem = MediaItem(
                itemId = 301L,
                libraryId = 1L,
                filePath = file.absolutePath,
                fileName = file.name,
                fileExtension = "epub",
                fileSize = 100L,
                mediaType = "BOOK"
            )

            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns dummyMediaItem
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
            coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 889L

            val context = CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = 1L,
                confidenceScore = 0.95f
            )

            val result = processor.process(context)

            assertTrue(result.isStaged)
            assertEquals(PipelineStatus.STAGED, result.status)
            assertEquals(889L, result.stagedCandidateId)
            assertFalse(result.normalizedCommon?.isVerified ?: true)

            coVerify { metadataDao.insertMetadataCommon(match { !it.isVerified }) }
            coVerify {
                metadataStagingRepository.stageMetadataCommon(
                    eq(301L),
                    any(),
                    any(),
                    eq(0.95f),
                    isNull()
                )
            }
        }

    @Test
    fun `test Stage 1 RawExtractionProcessor merges format extractor tags with raw metadata tags and genres`() =
        runBlocking {
            val metadataExtractionService = mockk<MetadataExtractionService>()
            val mediaFormatTagExtractor = mockk<MediaFormatTagExtractor>()
            val processor = RawExtractionProcessor(
                metadataExtractionService = metadataExtractionService,
                pluginRegistry = null,
                mediaFormatTagExtractor = mediaFormatTagExtractor
            )

            val file = tempFolder.newFile("dune.epub")
            val raw = RawMetadata(
                title = "Dune",
                creators = listOf("Frank Herbert"),
                tags = listOf("Classic"),
                genres = listOf("Science Fiction"),
                confidenceScore = 0.85f,
                source = "EPUB_EXTRACTION"
            )

            coEvery { metadataExtractionService.extractRawMetadata(file, "BOOK", null) } returns raw
            coEvery { mediaFormatTagExtractor.extractTags(file, "BOOK") } returns listOf("Space Opera", "Desert Planet")

            val initialContext = CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = 1L
            )

            val result = processor.process(initialContext)

            assertEquals(listOf("Classic", "Space Opera", "Desert Planet"), result.rawMetadata?.tags)
            assertEquals(listOf("Science Fiction"), result.rawMetadata?.genres)
            assertEquals(listOf("Classic", "Space Opera", "Desert Planet"), result.tags)
            assertEquals(listOf("Science Fiction"), result.genres)
        }

    @Test
    fun `test Stage 2 SchemaNormalizationProcessor trims filters truncates and deduplicates tags case-insensitively`() =
        runBlocking {
            val processor = SchemaNormalizationProcessor()
            val file = tempFolder.newFile("normalized.epub")
            val overlongTag = "X".repeat(80)
            val raw = RawMetadata(
                title = "Normalized Book",
                tags = listOf("  Sci-Fi ", "", "   ", "sci-fi", "Cyberpunk; Dystopian", overlongTag),
                genres = listOf("SCI-FI", "Speculative Fiction"),
                confidenceScore = 0.80f
            )

            val context = CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = 2L,
                rawMetadata = raw,
                confidenceScore = 0.80f
            )

            val result = processor.process(context)

            assertEquals(
                listOf("Sci-Fi", "Cyberpunk", "Dystopian", "X".repeat(64), "Speculative Fiction"),
                result.tags
            )
            assertEquals(listOf("SCI-FI", "Speculative Fiction"), result.genres)
            assertTrue(result.tags.all { it.length <= PipelineTagNormalizer.MAX_TAG_LENGTH })
        }

    @Test
    fun `test Stage 3 RemoteEnrichmentProcessor appends remote genres and tags to existing context tags`() =
        runBlocking {
            val pluginRegistry = mockk<PluginRegistry>()
            val provider = mockk<MetadataProviderPlugin>()

            coEvery { provider.id } returns "openlibrary_plugin"
            coEvery { provider.name } returns "OpenLibrary"
            coEvery { provider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)

            val searchResult = MetadataSearchResult(
                id = "ol_1",
                providerId = "openlibrary_plugin",
                title = "Dune",
                mediaType = PluginMediaType.BOOK
            )
            val details = MediaMetadata(
                id = "ol_1",
                providerId = "openlibrary_plugin",
                title = "Dune",
                genres = listOf("Science Fiction", "Space Opera"),
                tags = listOf("classic", "Hugo Award"),
                mediaType = PluginMediaType.BOOK
            )

            coEvery { provider.search(any()) } returns Result.success(listOf(searchResult))
            coEvery { provider.fetchDetails("ol_1", PluginMediaType.BOOK) } returns Result.success(details)
            coEvery { pluginRegistry.getMetadataProviders() } returns listOf(provider)

            val file = tempFolder.newFile("dune_remote.epub")
            val raw = RawMetadata(
                title = "Dune",
                creators = listOf("Frank Herbert"),
                tags = listOf("Classic"),
                genres = listOf("Science Fiction"),
                confidenceScore = 0.70f
            )

            val normalized = SchemaNormalizationProcessor().process(
                CatalogingPipelineContext(file = file, mediaType = "BOOK", libraryId = 1L, rawMetadata = raw)
            )
            val enriched = RemoteEnrichmentProcessor(pluginRegistry).process(normalized)

            assertEquals(
                listOf("Classic", "Science Fiction", "Space Opera", "Hugo Award"),
                enriched.tags
            )
            assertEquals(listOf("Science Fiction", "Space Opera"), enriched.genres)
        }

    @Test
    fun `test Stage 4 StagingPersistenceProcessor passes comma-separated tags to stageMetadataCommon`() =
        runBlocking {
            val mediaItemDao = mockk<MediaItemDao>()
            val metadataDao = mockk<MetadataDao>()
            val metadataStagingRepository = mockk<MetadataStagingRepository>()

            val processor = StagingPersistenceProcessor(mediaItemDao, metadataDao, metadataStagingRepository)
            val file = tempFolder.newFile("tagged_book.epub")
            val mediaItem = MediaItem(
                itemId = 401L,
                libraryId = 1L,
                filePath = file.absolutePath,
                fileName = file.name,
                fileExtension = "epub",
                fileSize = 100L,
                mediaType = "BOOK"
            )

            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns mediaItem
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 901L

            val context = CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = 1L,
                tags = listOf("Sci-Fi", "Space Opera"),
                genres = listOf("sci-fi", "Classic"),
                confidenceScore = 0.85f
            )

            val result = processor.process(context)

            assertTrue(result.isStaged)
            assertEquals(901L, result.stagedCandidateId)
            coVerify {
                metadataStagingRepository.stageMetadataCommon(
                    eq(401L),
                    any(),
                    any(),
                    eq(0.85f),
                    eq("Sci-Fi, Space Opera, Classic")
                )
            }
        }
}
