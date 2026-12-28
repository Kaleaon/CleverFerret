package com.universalmedialibrary.services.pipeline

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PersonInfo
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.metadata.aggregation.MetadataAggregator
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import com.universalmedialibrary.services.pipeline.processors.StagingPersistenceProcessor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteEnrichmentProcessorAggregationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `queries all matching providers without early exit and reconciles via MetadataAggregator`() = runTest {
        val pluginRegistry = mockk<PluginRegistry>()
        val googleProvider = mockk<MetadataProviderPlugin>()
        val openLibraryProvider = mockk<MetadataProviderPlugin>()

        coEvery { googleProvider.id } returns "google_books"
        coEvery { googleProvider.name } returns "Google Books"
        coEvery { googleProvider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)

        coEvery { openLibraryProvider.id } returns "open_library"
        coEvery { openLibraryProvider.name } returns "Open Library"
        coEvery { openLibraryProvider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)

        coEvery { googleProvider.search(any()) } returns Result.success(
            listOf(
                MetadataSearchResult(
                    id = "gb_1",
                    providerId = "google_books",
                    title = "Dune",
                    coverUrl = "https://books.google.com/dune.jpg",
                    mediaType = PluginMediaType.BOOK
                )
            )
        )
        coEvery { googleProvider.fetchDetails("gb_1", PluginMediaType.BOOK) } returns Result.success(
            MediaMetadata(
                id = "gb_1",
                providerId = "google_books",
                title = "Dune",
                description = "Set on the desert planet Arrakis, Dune tells the story of Paul Atreides.",
                authors = listOf(PersonInfo(name = "Frank Herbert")),
                isbn13 = "9780441172719",
                mediaType = PluginMediaType.BOOK
            )
        )

        coEvery { openLibraryProvider.search(any()) } returns Result.success(
            listOf(
                MetadataSearchResult(
                    id = "ol_1",
                    providerId = "open_library",
                    title = "Dune",
                    coverUrl = "https://covers.openlibrary.org/dune.jpg",
                    mediaType = PluginMediaType.BOOK
                )
            )
        )
        coEvery { openLibraryProvider.fetchDetails("ol_1", PluginMediaType.BOOK) } returns Result.success(
            MediaMetadata(
                id = "ol_1",
                providerId = "open_library",
                title = "Dune",
                description = "Paul Atreides leads nomadic tribes across the desert world of Arrakis.",
                authors = listOf(PersonInfo(name = "Frank Herbert")),
                isbn13 = "9780441172719",
                mediaType = PluginMediaType.BOOK
            )
        )

        coEvery { pluginRegistry.getMetadataProviders() } returns listOf(googleProvider, openLibraryProvider)

        val processor = RemoteEnrichmentProcessor(pluginRegistry, MetadataAggregator())
        val file = tempFolder.newFile("Dune.epub")
        val initial = SchemaNormalizationProcessor().process(
            CatalogingPipelineContext(
                file = file,
                mediaType = "BOOK",
                libraryId = 1L,
                rawMetadata = RawMetadata(
                    title = "Dune",
                    creators = listOf("Frank Herbert"),
                    confidenceScore = 0.70f
                ),
                confidenceScore = 0.70f
            )
        )

        val enriched = processor.process(initial)

        // Both providers were queried (no early break)
        coVerify(exactly = 1) { googleProvider.search(any()) }
        coVerify(exactly = 1) { openLibraryProvider.search(any()) }
        assertThat(enriched.pluginEnrichments).containsKey("google_books")
        assertThat(enriched.pluginEnrichments).containsKey("open_library")
        assertThat(enriched.aggregatedMetadata).isNotNull()
        assertThat(enriched.aggregatedMetadata?.alternatives?.get(MetadataField.DESCRIPTION)).isNotEmpty()
        assertThat(enriched.confidenceScore).isAtLeast(enriched.aggregatedMetadata!!.aggregateConfidence.toFloat())

        // Verify StagingPersistenceProcessor serializes provenance and alternatives into StagedMediaPayload
        val mediaItemDao = mockk<MediaItemDao>()
        val stagingRepo = mockk<MetadataStagingRepository>()
        val payloadSlot = slot<StagedMediaPayload>()
        coEvery { mediaItemDao.getItemByPath(any()) } returns MediaItem(
            itemId = 55L,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "epub",
            fileSize = 100L,
            mediaType = "BOOK"
        )
        coEvery {
            stagingRepo.stageMetadataCommon(
                itemId = eq(55L),
                metadata = any(),
                source = any(),
                confidenceScore = any(),
                tags = any(),
                mediaType = any(),
                mediaPayload = capture(payloadSlot)
            )
        } returns 101L

        val staged = StagingPersistenceProcessor(mediaItemDao, stagingRepo).process(enriched)
        assertThat(staged.isStaged).isTrue()
        assertThat(payloadSlot.captured.schemaVersion).isEqualTo(StagedMediaPayload.CURRENT_SCHEMA_VERSION)
        assertThat(payloadSlot.captured.fieldProvenance).containsKey(MetadataField.TITLE)
        assertThat(payloadSlot.captured.fieldProvenance).containsKey(MetadataField.DESCRIPTION)
        assertThat(payloadSlot.captured.fieldAlternatives[MetadataField.DESCRIPTION]).isNotEmpty()
    }
}
