package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.TagType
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PipelineTagPropagationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    companion object {
        private const val OVERLONG_TAG_LENGTH = 72
        private const val BOOK_YEAR = 1951
        private const val ITEM_ID_BOOK = 300L
        private const val ITEM_ID_AUDIO = 301L
        private const val CANDIDATE_ID_BOOK = 999L
        private const val CANDIDATE_ID_AUDIO = 1001L
    }

    @Test
    fun `end-to-end 4-stage pipeline merges local format and remote tags into staged candidate and indexes on approval`() =
        runBlocking {
            val file = tempFolder.newFile("Foundation.epub")
            val metadataExtractionService = mockk<MetadataExtractionService>()
            val formatTagExtractor = mockk<MediaFormatTagExtractor>()
            val pluginRegistry = mockk<PluginRegistry>()
            val harness = createStagingApprovalHarness(file)

            val raw = RawMetadata(
                title = "Foundation",
                creators = listOf("Isaac Asimov"),
                year = BOOK_YEAR,
                tags = listOf("  Classic ", "sci-fi"),
                genres = listOf("Sci-Fi"),
                confidenceScore = 0.80f,
                source = "EPUB_PARSER"
            )

            coEvery { metadataExtractionService.extractRawMetadata(file, "BOOK", null) } returns raw
            coEvery { formatTagExtractor.extractTags(file, "BOOK") } returns listOf("Galactic Empire", "classic")
            coEvery { pluginRegistry.getMetadataProviders() } returns listOf(createFoundationProvider())

            val engine = CatalogingPipelineEngineImpl(
                listOf(
                    RawExtractionProcessor(metadataExtractionService, null, formatTagExtractor),
                    SchemaNormalizationProcessor(),
                    RemoteEnrichmentProcessor(pluginRegistry),
                    StagingPersistenceProcessor(harness.mediaItemDao, harness.metadataDao, harness.stagingRepository)
                )
            )

            val result = engine.execute(file, "BOOK", 1L)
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
            assertEquals(CANDIDATE_ID_BOOK, result.context.stagedCandidateId)
            assertEquals(expectedTags, result.context.tags)
            assertEquals(expectedTags.joinToString(", "), harness.candidateSlot.captured.tags)

            assertTrue(harness.stagingRepository.approveCandidate(CANDIDATE_ID_BOOK))
            assertEquals(expectedTags, harness.indexedTags)
            assertEquals(expectedTags.size, harness.addedItemTags.size)
        }

    private data class StagingApprovalHarness(
        val mediaItemDao: MediaItemDao,
        val metadataDao: MetadataDao,
        val stagingRepository: MetadataStagingRepository,
        val candidateSlot: io.mockk.CapturingSlot<StagedMetadataCandidate>,
        val indexedTags: MutableList<String>,
        val addedItemTags: MutableList<ItemTag>
    )

    private fun createStagingApprovalHarness(file: java.io.File): StagingApprovalHarness {
        val mediaItemDao = mockk<MediaItemDao>()
        val metadataDao = mockk<MetadataDao>()
        val stagedDao = mockk<StagedMetadataCandidateDao>()
        val unifiedTagDao = mockk<UnifiedTagDao>()
        val savedItem = MediaItem(
            itemId = ITEM_ID_BOOK,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "epub",
            fileSize = file.length(),
            mediaType = "BOOK"
        )
        coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null
        coEvery { mediaItemDao.insertMediaItem(any()) } returns ITEM_ID_BOOK
        coEvery { mediaItemDao.getMediaItemById(ITEM_ID_BOOK) } returns savedItem
        coEvery { mediaItemDao.updateMediaItem(any()) } returns Unit
        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
        coEvery { metadataDao.getMetadataCommonByItemId(ITEM_ID_BOOK) } returns null

        val candidateSlot = slot<StagedMetadataCandidate>()
        coEvery { stagedDao.insertCandidate(capture(candidateSlot)) } returns CANDIDATE_ID_BOOK
        coEvery { stagedDao.getCandidateById(CANDIDATE_ID_BOOK) } answers {
            candidateSlot.captured.copy(candidateId = CANDIDATE_ID_BOOK)
        }
        coEvery { stagedDao.deleteCandidate(CANDIDATE_ID_BOOK) } returns Unit

        val indexedTags = mutableListOf<String>()
        val addedItemTags = mutableListOf<ItemTag>()
        coEvery { unifiedTagDao.findOrCreateTag(any(), TagType.USER_DEFINED) } answers {
            indexedTags.add(firstArg())
            indexedTags.size.toLong()
        }
        coEvery { unifiedTagDao.addTagToItem(any()) } answers { addedItemTags.add(firstArg()) }
        coEvery { unifiedTagDao.recalculateUsageCount(any()) } returns Unit

        val stagingRepository = MetadataStagingRepository(
            stagedMetadataCandidateDao = stagedDao,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao,
            unifiedTagDao = unifiedTagDao,
            ioDispatcher = Dispatchers.Unconfined
        )
        return StagingApprovalHarness(
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            stagingRepository = stagingRepository,
            candidateSlot = candidateSlot,
            indexedTags = indexedTags,
            addedItemTags = addedItemTags
        )
    }

    @Test
    fun `end-to-end 4-stage pipeline preserves embedded audio genres without remote providers`() =
        runBlocking {
            val file = tempFolder.newFile("track01.mp3")
            val metadataExtractionService = mockk<MetadataExtractionService>()
            val pluginRegistry = mockk<PluginRegistry>()
            val mediaItemDao = mockk<MediaItemDao>()
            val metadataDao = mockk<MetadataDao>()
            val stagingRepository = mockk<MetadataStagingRepository>()

            val raw = RawMetadata(
                title = "Midnight City",
                creators = listOf("M83"),
                album = "Hurry Up, We're Dreaming",
                genres = listOf("Synthpop", "Electronic"),
                confidenceScore = 0.90f,
                source = "FFMPEG_TAG_EXTRACTION"
            )

            coEvery { metadataExtractionService.extractRawMetadata(file, "MUSIC", null) } returns raw
            coEvery { pluginRegistry.getMetadataProviders() } returns emptyList()
            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null
            coEvery { mediaItemDao.insertMediaItem(any()) } returns ITEM_ID_AUDIO
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataDao.insertMetadataMusicTrack(any()) } returns Unit

            val stagedTagsSlot = slot<String>()
            coEvery {
                stagingRepository.stageMetadataCommon(
                    eq(ITEM_ID_AUDIO),
                    any(),
                    any(),
                    any(),
                    capture(stagedTagsSlot)
                )
            } returns CANDIDATE_ID_AUDIO

            val engine = CatalogingPipelineEngineImpl(
                listOf(
                    RawExtractionProcessor(metadataExtractionService),
                    SchemaNormalizationProcessor(),
                    RemoteEnrichmentProcessor(pluginRegistry),
                    StagingPersistenceProcessor(mediaItemDao, metadataDao, stagingRepository)
                )
            )

            val result = engine.execute(file, "MUSIC", 2L)

            assertTrue(result.isSuccess)
            assertTrue(result.isStaged)
            assertEquals(listOf("Synthpop", "Electronic"), result.context.tags)
            assertEquals(listOf("Synthpop", "Electronic"), result.context.genres)
            assertEquals("Synthpop, Electronic", stagedTagsSlot.captured)
        }

    @Test
    fun `end-to-end 4-stage pipeline passes null tags when media has no embedded or remote tags`() =
        runBlocking {
            val file = tempFolder.newFile("plain_notes.txt")
            val metadataExtractionService = mockk<MetadataExtractionService>()
            val pluginRegistry = mockk<PluginRegistry>()
            val mediaItemDao = mockk<MediaItemDao>()
            val metadataDao = mockk<MetadataDao>()
            val stagingRepository = mockk<MetadataStagingRepository>()

            coEvery { metadataExtractionService.extractRawMetadata(file, "DOCUMENT", null) } returns RawMetadata(
                title = "Plain Notes",
                confidenceScore = 0.70f
            )
            coEvery { pluginRegistry.getMetadataProviders() } returns emptyList()
            coEvery { mediaItemDao.getItemByPath(file.absolutePath) } returns null
            coEvery { mediaItemDao.insertMediaItem(any()) } returns ITEM_ID_AUDIO
            coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
            coEvery { metadataDao.insertMetadataBook(any()) } returns Unit
            coEvery {
                stagingRepository.stageMetadataCommon(eq(ITEM_ID_AUDIO), any(), any(), any(), isNull())
            } returns CANDIDATE_ID_AUDIO

            val engine = CatalogingPipelineEngineImpl(
                listOf(
                    RawExtractionProcessor(metadataExtractionService),
                    SchemaNormalizationProcessor(),
                    RemoteEnrichmentProcessor(pluginRegistry),
                    StagingPersistenceProcessor(mediaItemDao, metadataDao, stagingRepository)
                )
            )

            val result = engine.execute(file, "DOCUMENT", 1L)

            assertTrue(result.isSuccess)
            assertTrue(result.context.tags.isEmpty())
            assertTrue(result.context.genres.isEmpty())
            coVerify {
                stagingRepository.stageMetadataCommon(eq(ITEM_ID_AUDIO), any(), any(), any(), isNull())
            }
            assertNull(result.context.errors.firstOrNull())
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
                tags = listOf("Hugo Award", "galactic empire", "A".repeat(OVERLONG_TAG_LENGTH)),
                mediaType = PluginMediaType.BOOK
            )
        )
        return provider
    }
}
