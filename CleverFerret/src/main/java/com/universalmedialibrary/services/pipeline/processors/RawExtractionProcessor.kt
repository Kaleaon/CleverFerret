package com.universalmedialibrary.services.pipeline.processors

import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.services.media.MetadataExtractionService
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.tagging.MediaFormatTagExtractor
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stage 1 Processor: Raw Extraction
 *
 * Extracts raw file metadata attributes and tags using [MetadataExtractionService],
 * active [PluginRegistry] format extractors, [MediaFormatTagExtractor], and parser infrastructure.
 */
@Singleton
class RawExtractionProcessor @Inject constructor(
    private val metadataExtractionService: MetadataExtractionService,
    private val pluginRegistry: PluginRegistry? = null,
    private val mediaFormatTagExtractor: MediaFormatTagExtractor? = null
) : MetadataPipelineProcessor {

    constructor(metadataExtractionService: MetadataExtractionService) : this(metadataExtractionService, null, null)

    constructor(
        metadataExtractionService: MetadataExtractionService,
        pluginRegistry: PluginRegistry?
    ) : this(metadataExtractionService, pluginRegistry, null)

    override val stage: PipelineStage = PipelineStage.RAW_EXTRACTION
    override val name: String = "RawExtractionProcessor"

    override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
        val file = context.file
        val mediaType = context.mediaType

        val extractedRaw = metadataExtractionService.extractRawMetadata(file, mediaType, pluginRegistry)
        val formatTags = extractFormatTags(file, mediaType)
        val rawMetadata = if (formatTags.isNotEmpty()) {
            extractedRaw.copy(tags = (extractedRaw.tags + formatTags).toList())
        } else {
            extractedRaw
        }

        val accumulatedTags = (context.tags + rawMetadata.tags).toList()
        val accumulatedGenres = (context.genres + rawMetadata.genres).toList()

        return context.copy(
            rawMetadata = rawMetadata,
            tags = accumulatedTags,
            genres = accumulatedGenres,
            confidenceScore = rawMetadata.confidenceScore,
            metadataSource = rawMetadata.source
        )
    }

    private suspend fun extractFormatTags(file: java.io.File, mediaType: String): List<String> {
        val extractor = mediaFormatTagExtractor ?: return emptyList()
        return try {
            extractor.extractTags(file, mediaType)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
