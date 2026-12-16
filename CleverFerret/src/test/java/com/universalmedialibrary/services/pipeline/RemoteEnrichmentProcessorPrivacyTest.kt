package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.services.metadata.MetadataNetworkPolicy
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteEnrichmentProcessorPrivacyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleContext(): CatalogingPipelineContext = CatalogingPipelineContext(
        file = tempFolder.newFile("private_notes.epub"),
        mediaType = "BOOK",
        libraryId = 1L,
        normalizedCommon = MetadataCommon(
            itemId = 1L,
            title = "Private Notes",
            summary = null,
            year = null
        ),
        metadataSource = "LOCAL",
        confidenceScore = 0.5f
    )

    @Test
    fun `process returns unchanged context without querying providers when auto-fetch is off`() = runTest {
        val pluginRegistry = mockk<PluginRegistry>(relaxed = true)
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(false),
            autoFetchMetadataFlow = MutableStateFlow(false)
        )
        val processor = RemoteEnrichmentProcessor(pluginRegistry, policy)
        val input = sampleContext()

        val result = processor.process(input)

        assertEquals(input, result)
        verify(exactly = 0) { pluginRegistry.getMetadataProviders() }
    }

    @Test
    fun `process returns unchanged context without querying providers when offline-only mode is on`() = runTest {
        val pluginRegistry = mockk<PluginRegistry>(relaxed = true)
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(true),
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val processor = RemoteEnrichmentProcessor(pluginRegistry, policy)
        val input = sampleContext()

        val result = processor.process(input)

        assertEquals(input, result)
        verify(exactly = 0) { pluginRegistry.getMetadataProviders() }
    }

    @Test
    fun `process queries providers and enriches context when offline-only is off and auto-fetch is on`() = runTest {
        val provider = mockk<MetadataProviderPlugin>()
        every { provider.id } returns "open-library"
        every { provider.name } returns "Open Library"
        every { provider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)
        coEvery { provider.search(any()) } returns Result.success(
            listOf(
                MetadataSearchResult(
                    id = "ol-123",
                    providerId = "open-library",
                    title = "Private Notes",
                    coverUrl = "https://example.org/cover.jpg",
                    mediaType = PluginMediaType.BOOK
                )
            )
        )
        coEvery { provider.fetchDetails("ol-123", PluginMediaType.BOOK) } returns Result.success(
            MediaMetadata(
                id = "ol-123",
                providerId = "open-library",
                title = "Private Notes",
                description = "Enriched description",
                publishDate = "2022-01-01",
                mediaType = PluginMediaType.BOOK
            )
        )

        val pluginRegistry = mockk<PluginRegistry>()
        every { pluginRegistry.getMetadataProviders() } returns listOf(provider)

        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(false),
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val processor = RemoteEnrichmentProcessor(pluginRegistry, policy)

        val result = processor.process(sampleContext())

        verify(exactly = 1) { pluginRegistry.getMetadataProviders() }
        assertEquals("Enriched description", result.normalizedCommon?.summary)
        assertTrue(result.pluginEnrichments.containsKey("open-library"))
    }
}
