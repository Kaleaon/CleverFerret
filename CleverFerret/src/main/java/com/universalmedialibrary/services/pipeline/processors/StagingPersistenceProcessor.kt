package com.universalmedialibrary.services.pipeline.processors

import android.util.Log
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.pipeline.PipelineStatus
import com.universalmedialibrary.services.pipeline.PipelineTagNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stage 4 Processor: Staging / Persistence
 *
 * Enforces mandatory candidate staging for all automated metadata ingestions.
 * Newly generated metadata records are persisted with `isVerified = false` and routed
 * to [MetadataStagingRepository] as pending candidates for manual user verification.
 * Direct persistence with `isVerified = true` is prohibited.
 */
@Singleton
class StagingPersistenceProcessor : MetadataPipelineProcessor {

    private val mediaItemDao: MediaItemDao
    private val metadataDao: MetadataDao
    private val metadataStagingRepository: MetadataStagingRepository
    private val unifiedTagDao: UnifiedTagDao?

    @Inject
    constructor(
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        metadataStagingRepository: MetadataStagingRepository,
        unifiedTagDao: UnifiedTagDao
    ) {
        this.mediaItemDao = mediaItemDao
        this.metadataDao = metadataDao
        this.metadataStagingRepository = metadataStagingRepository
        this.unifiedTagDao = unifiedTagDao
    }

    constructor(
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        metadataStagingRepository: MetadataStagingRepository
    ) {
        this.mediaItemDao = mediaItemDao
        this.metadataDao = metadataDao
        this.metadataStagingRepository = metadataStagingRepository
        this.unifiedTagDao = null
    }

    override val stage: PipelineStage = PipelineStage.STAGING_PERSISTENCE
    override val name: String = "StagingPersistenceProcessor"

    companion object {
        private const val TAG = "StagingPersistenceProcessor"
        const val HIGH_CONFIDENCE_THRESHOLD = 0.85f
    }

    override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
        val file = context.file

        // Ensure MediaItem exists in database
        val existingMediaItem = context.mediaItem ?: mediaItemDao.getItemByPath(file.absolutePath)
        val mediaItem = existingMediaItem ?: createAndSaveMediaItem(file, context)

        return stageCandidate(context, mediaItem)
    }

    private suspend fun createAndSaveMediaItem(
        file: java.io.File,
        context: CatalogingPipelineContext
    ): MediaItem {
        val newItem = MediaItem(
            libraryId = context.libraryId,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = file.extension.lowercase(),
            fileSize = file.length(),
            dateAdded = System.currentTimeMillis(),
            lastScanned = System.currentTimeMillis(),
            lastModified = file.lastModified(),
            mediaType = context.mediaType,
            isAvailable = true,
            hasMetadata = false,
            hasThumbnail = false,
            thumbnailPath = null
        )
        val newId = mediaItemDao.insertMediaItem(newItem)
        return newItem.copy(itemId = newId)
    }

    private suspend fun stageCandidate(
        context: CatalogingPipelineContext,
        mediaItem: MediaItem
    ): CatalogingPipelineContext {
        val itemId = mediaItem.itemId
        val commonToStage = (context.normalizedCommon ?: MetadataCommon(
            itemId = itemId,
            title = context.file.nameWithoutExtension
        )).copy(
            itemId = itemId,
            metadataSource = context.metadataSource,
            lastUpdated = System.currentTimeMillis(),
            isVerified = false
        )

        metadataDao.insertMetadataCommon(commonToStage)
        context.bookMetadata?.let { metadataDao.insertMetadataBook(it.copy(itemId = itemId)) }
        context.musicTrackMetadata?.let { metadataDao.insertMetadataMusicTrack(it.copy(itemId = itemId)) }
        context.movieMetadata?.let { metadataDao.insertMetadataMovie(it.copy(itemId = itemId)) }

        val normalizedTags = PipelineTagNormalizer.normalize(
            context.normalizedTags + context.tags + context.genres
        )
        val combinedTags = PipelineTagNormalizer.normalizePreservingCase(context.tags + context.genres)
        val stagedTags = if (combinedTags.isNotEmpty()) combinedTags else normalizedTags
        val stagedTagsString = stagedTags.takeIf { it.isNotEmpty() }?.joinToString(", ")

        val candidateId = metadataStagingRepository.stageMetadataCommon(
            itemId = itemId,
            metadata = commonToStage,
            source = context.metadataSource,
            confidenceScore = context.confidenceScore,
            tags = stagedTagsString
        )

        val tagWarnings = persistNormalizedTags(itemId, normalizedTags)

        return context.copy(
            mediaItem = mediaItem,
            normalizedCommon = commonToStage,
            normalizedTags = normalizedTags,
            tags = combinedTags,
            warnings = context.warnings + tagWarnings,
            status = PipelineStatus.STAGED,
            isStaged = true,
            stagedCandidateId = candidateId
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun persistNormalizedTags(
        itemId: Long,
        tags: List<String>
    ): List<String> {
        val tagDao = unifiedTagDao ?: return emptyList()
        if (tags.isEmpty()) return emptyList()

        return withContext(Dispatchers.IO) {
            val warnings = mutableListOf<String>()
            val existingTags = try {
                tagDao.getTagsForItemSync(itemId)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load existing tags for item $itemId", e)
                warnings.add("Failed to load existing tags for item $itemId: ${e.message ?: "Unknown error"}")
                return@withContext warnings
            }

            val existingTagIds = existingTags.map { it.tagId }.toMutableSet()
            val existingTagNames = existingTags.map { it.name.lowercase(Locale.ROOT) }.toMutableSet()

            for (tagName in tags) {
                if (tagName.lowercase(Locale.ROOT) in existingTagNames) {
                    continue
                }
                try {
                    val tagId = tagDao.findOrCreateTag(tagName, TagType.AUTO_GENERATED)
                    if (tagId > 0L && existingTagIds.add(tagId)) {
                        tagDao.addTagToItem(ItemTag(itemId = itemId, tagId = tagId))
                        tagDao.recalculateUsageCount(tagId)
                        existingTagNames.add(tagName.lowercase(Locale.ROOT))
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to persist tag '$tagName' for item $itemId", e)
                    warnings.add("Failed to persist tag '$tagName': ${e.message ?: "Unknown error"}")
                }
            }
            warnings
        }
    }
}
