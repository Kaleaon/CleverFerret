package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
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
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogingPipelineEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val metadataExtractionService = mockk<MetadataExtractionService>()
    private val pluginRegistry = mockk<PluginRegistry>()
    private val mediaItemDao = mockk<MediaItemDao>()
    private val metadataDao = mockk<MetadataDao>()
    private val metadataStagingRepository = mockk<MetadataStagingRepository>()
    private val unifiedTagDao = mockk<UnifiedTagDao>(relaxed = true)

    private lateinit var rawExtractionProcessor: RawExtractionProcessor
    private lateinit var schemaNormalizationProcessor: SchemaNormalizationProcessor
    private lateinit var remoteEnrichmentProcessor: RemoteEnrichmentProcessor
    private lateinit var stagingPersistenceProcessor: StagingPersistenceProcessor
    private lateinit var engine: CatalogingPipelineEngineImpl

    @Before
    fun setUp() {
        rawExtractionProcessor = RawExtractionProcessor(metadataExtractionService)
        schemaNormalizationProcessor = SchemaNormalizationProcessor()
        remoteEnrichmentProcessor = RemoteEnrichmentProcessor(pluginRegistry)
        stagingPersistenceProcessor = StagingPersistenceProcessor(
            mediaItemDao,
            metadataDao,
            metadataStagingRepository,
            unifiedTagDao
        )

        val processors = listOf(
            rawExtractionProcessor,
            schemaNormalizationProcessor,
            remoteEnrichmentProcessor,
            stagingPersistenceProcessor
        )

        engine = CatalogingPipelineEngineImpl(processors)

        coEvery { pluginRegistry.getMetadataProviders() } returns emptyList()
    }

    @Test
    fun `test High-Confidence Item passes through all 4 stages and routes to staging with unverified status`() = runBlocking {
        val file = tempFolder.newFile("The Great Gatsby.epub")

        val raw = RawMetadata(
            title = "The Great Gatsby",
            creators = listOf("F. Scott Fitzgerald"),
            year = 1925,
            confidenceScore = 0.85f,
            source = "EPUB_PARSER"
        )

        coEvery { metadataExtractionService.extractRawMetadata(any(), "BOOK") } returns raw
        coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null

        val dummyMediaItem = MediaItem(
            itemId = 100L,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "epub",
            fileSize = file.length(),
            mediaType = "BOOK"
        )

        coEvery { mediaItemDao.insertMediaItem(any()) } returns 100L
        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
        coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 777L

        val result = engine.execute(file, "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertTrue(result.isStaged)
        assertEquals(PipelineStatus.STAGED, result.context.status)
        assertEquals("Great Gatsby, The", result.context.normalizedCommon?.sortTitle)
        assertTrue(result.context.confidenceScore >= 0.85f)
        assertEquals(777L, result.context.stagedCandidateId)

        coVerify { metadataDao.insertMetadataCommon(match { !it.isVerified }) }
        coVerify { metadataStagingRepository.stageMetadataCommon(eq(100L), any(), any(), eq(0.85f), any()) }
    }

    @Test
    fun `test Low-Confidence Item routes to MetadataStagingRepository`() = runBlocking {
        val file = tempFolder.newFile("unclear_scan_document.pdf")

        val raw = RawMetadata(
            title = "unclear scan document",
            creators = emptyList(),
            confidenceScore = 0.50f,
            source = "PDF_FALLBACK"
        )

        coEvery { metadataExtractionService.extractRawMetadata(any(), "BOOK") } returns raw
        coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null

        val dummyMediaItem = MediaItem(
            itemId = 200L,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "pdf",
            fileSize = file.length(),
            mediaType = "BOOK"
        )

        coEvery { mediaItemDao.insertMediaItem(any()) } returns 200L
        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
        coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 555L

        val result = engine.execute(file, "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertTrue(result.isStaged)
        assertEquals(PipelineStatus.STAGED, result.context.status)
        assertEquals(555L, result.context.stagedCandidateId)

        coVerify { metadataStagingRepository.stageMetadataCommon(eq(200L), any(), any(), any(), any()) }
    }

    @Test
    fun `test end-to-end 4-stage tag propagation merges local format and remote tags into staged candidate`() =
        runBlocking {
            val file = tempFolder.newFile("Foundation.epub")
            val formatTagExtractor = mockk<MediaFormatTagExtractor>()
            val raw = RawMetadata(
                title = "Foundation",
                creators = listOf("Isaac Asimov"),
                year = 1951,
                tags = listOf("  Classic ", "sci-fi"),
                genres = listOf("Sci-Fi"),
                confidenceScore = 0.80f,
                source = "EPUB_PARSER"
            )

            coEvery { metadataExtractionService.extractRawMetadata(file, "BOOK", null) } returns raw
            coEvery { formatTagExtractor.extractTags(file, "BOOK") } returns listOf("Galactic Empire", "classic")
            coEvery { pluginRegistry.getMetadataProviders() } returns listOf(createFoundationProvider())
            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null
            coEvery { mediaItemDao.insertMediaItem(any()) } returns 300L
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataDao.insertMetadataBook(any()) } returns Unit

            val stagedTagsSlot = slot<String>()
            coEvery {
                metadataStagingRepository.stageMetadataCommon(eq(300L), any(), any(), any(), capture(stagedTagsSlot))
            } returns 999L

            val fullEngine = CatalogingPipelineEngineImpl(
                listOf(
                    RawExtractionProcessor(metadataExtractionService, null, formatTagExtractor),
                    SchemaNormalizationProcessor(),
                    RemoteEnrichmentProcessor(pluginRegistry),
                    StagingPersistenceProcessor(mediaItemDao, metadataDao, metadataStagingRepository)
                )
            )

            val result = fullEngine.execute(file, "BOOK", 1L)
            val expectedTags = listOf(
                "Classic",
                "sci-fi",
                "Galactic Empire",
                "Science Fiction",
                "Space Opera",
                "Hugo Award",
                "A".repeat(PipelineTagNormalizer.MAX_TAG_LENGTH)
            )

            assertTrue(result.isSuccess)
            assertTrue(result.isStaged)
            assertEquals(999L, result.context.stagedCandidateId)
            assertEquals(expectedTags, result.context.tags)
            assertEquals(expectedTags.joinToString(", "), stagedTagsSlot.captured)
        }

    private fun createFoundationProvider(): MetadataProviderPlugin {
        val provider = mockk<MetadataProviderPlugin>()
        coEvery { provider.id } returns "openlibrary"
        coEvery { provider.name } returns "OpenLibrary"
        coEvery { provider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)
        coEvery { provider.search(any()) } returns Result.success(
            listOf(
                MetadataSearchResult(
                    id = "ol_foundation",
                    providerId = "openlibrary",
                    title = "Foundation",
                    mediaType = PluginMediaType.BOOK
                )
            )
        )
        coEvery { provider.fetchDetails("ol_foundation", PluginMediaType.BOOK) } returns Result.success(
            MediaMetadata(
                id = "ol_foundation",
                providerId = "openlibrary",
                title = "Foundation",
                genres = listOf("Science Fiction", "Space Opera"),
                tags = listOf("Hugo Award", "galactic empire", "A".repeat(72)),
                mediaType = PluginMediaType.BOOK
            )
        )
        return provider
    }

    @Test
    fun `test end-to-end 4-stage pipeline preserves embedded audio genres without remote providers`() =
        runBlocking {
            val file = tempFolder.newFile("track01.mp3")
            val raw = RawMetadata(
                title = "Midnight City",
                creators = listOf("M83"),
                album = "Hurry Up, We're Dreaming",
                genres = listOf("Synthpop", "Electronic"),
                confidenceScore = 0.90f,
                source = "FFMPEG_TAG_EXTRACTION"
            )

            coEvery { metadataExtractionService.extractRawMetadata(file, "MUSIC") } returns raw
            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null
            coEvery { mediaItemDao.insertMediaItem(any()) } returns 301L
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataDao.insertMetadataMusicTrack(any()) } returns Unit

            val stagedTagsSlot = slot<String>()
            coEvery {
                metadataStagingRepository.stageMetadataCommon(
                    eq(301L),
                    any(),
                    any(),
                    any(),
                    capture(stagedTagsSlot)
                )
            } returns 1001L

            val result = engine.execute(file, "MUSIC", 2L)

            assertTrue(result.isSuccess)
            assertTrue(result.isStaged)
            assertEquals(listOf("Synthpop", "Electronic"), result.context.tags)
            assertEquals(listOf("Synthpop", "Electronic"), result.context.genres)
            assertEquals("Synthpop, Electronic", stagedTagsSlot.captured)
        }
}
