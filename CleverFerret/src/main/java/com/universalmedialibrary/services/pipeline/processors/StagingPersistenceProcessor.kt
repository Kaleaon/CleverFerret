package com.universalmedialibrary.services.pipeline.processors

import android.util.Log
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.local.entity.StagedProvenanceMapper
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
 * Enforces strict staging isolation for all automated metadata ingestions.
 * Newly generated metadata records are never written to primary metadata tables;
 * they are routed exclusively to [MetadataStagingRepository] as pending candidates
 * for explicit user review and verification.
 */
@Singleton
class StagingPersistenceProcessor : MetadataPipelineProcessor {

    private val mediaItemDao: MediaItemDao
    private val metadataStagingRepository: MetadataStagingRepository
    private val unifiedTagDao: UnifiedTagDao?

    @Inject
    constructor(
        mediaItemDao: MediaItemDao,
        metadataStagingRepository: MetadataStagingRepository,
        unifiedTagDao: UnifiedTagDao
    ) {
        this.mediaItemDao = mediaItemDao
        this.metadataStagingRepository = metadataStagingRepository
        this.unifiedTagDao = unifiedTagDao
    }

    constructor(
        mediaItemDao: MediaItemDao,
        metadataStagingRepository: MetadataStagingRepository
    ) {
        this.mediaItemDao = mediaItemDao
        this.metadataStagingRepository = metadataStagingRepository
        this.unifiedTagDao = null
    }

    override val stage: PipelineStage = PipelineStage.STAGING_PERSISTENCE
    override val name: String = "StagingPersistenceProcessor"

    companion object {
        private const val TAG = "StagingPersistenceProcessor"
        const val HIGH_CONFIDENCE_THRESHOLD = 0.85f
        private const val MS_PER_MINUTE = 60_000L
        private val BOOK_LIKE_TYPES = setOf("BOOK", "COMIC", "AUDIOBOOK", "DOCUMENT", "FANFICTION")
        private val MOVIE_LIKE_TYPES = setOf("MOVIE", "VIDEO", "TV_SHOW")
        private val MUSIC_LIKE_TYPES = setOf("MUSIC", "AUDIO", "PODCAST")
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

        val normalizedTags = PipelineTagNormalizer.normalize(
            context.normalizedTags + context.tags + context.genres
        )
        val combinedTags = PipelineTagNormalizer.normalizePreservingCase(context.tags + context.genres)
        val stagedTags = if (combinedTags.isNotEmpty()) combinedTags else normalizedTags
        val stagedTagsString = stagedTags.takeIf { it.isNotEmpty() }?.joinToString(", ")
        val stagedPayload = buildStagedMediaPayload(context, mediaItem.mediaType)
        val candidateId = metadataStagingRepository.stageMetadataCommon(
            itemId = itemId,
            metadata = commonToStage,
            source = context.metadataSource,
            confidenceScore = context.confidenceScore,
            tags = stagedTagsString,
            mediaType = mediaItem.mediaType,
            mediaPayload = stagedPayload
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

    private fun buildStagedMediaPayload(
        context: CatalogingPipelineContext,
        mediaType: String
    ): StagedMediaPayload? {
        val raw = context.rawMetadata
        val normalizedType = mediaType.uppercase(Locale.ROOT)
        val genres = (context.genres + raw?.genres.orEmpty())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val extendedProps = raw?.rawAttributes.orEmpty() + context.pluginEnrichments

        val payload = StagedMediaPayload(
            mediaType = normalizedType,
            book = buildBookPayload(context, normalizedType, genres),
            movie = buildMoviePayload(context, normalizedType, genres),
            music = buildMusicPayload(context, normalizedType, genres),
            extendedProperties = extendedProps,
            fieldProvenance = StagedProvenanceMapper.extractProvenance(context.aggregatedMetadata),
            fieldAlternatives = StagedProvenanceMapper.extractAlternatives(context.aggregatedMetadata)
        )
        return payload.takeIf { it.hasContent() }
    }

    private fun buildBookPayload(
        context: CatalogingPipelineContext,
        normalizedType: String,
        genres: List<String>
    ): StagedBookPayload? {
        if (normalizedType !in BOOK_LIKE_TYPES && context.bookMetadata == null) return null
        val book = context.bookMetadata
        val raw = context.rawMetadata
        val aggregated = context.aggregatedMetadata
        return StagedBookPayload(
            subtitle = book?.subtitle,
            authors = aggregated?.author?.value ?: raw?.creators.orEmpty(),
            publisher = book?.publisher ?: raw?.publisher,
            isbn = book?.isbn ?: raw?.isbn,
            isbn13 = book?.isbn13 ?: aggregated?.identifiers?.value?.isbn13,
            asin = book?.asin,
            pageCount = book?.pageCount,
            wordCount = book?.wordCount,
            chapterCount = book?.chapterCount,
            series = book?.series ?: aggregated?.series?.value?.name,
            seriesIndex = book?.seriesIndex ?: aggregated?.series?.value?.index?.toFloat(),
            format = book?.format ?: raw?.format,
            edition = book?.edition,
            genres = genres
        ).takeIf { it.hasContent() }
    }

    private fun buildMoviePayload(
        context: CatalogingPipelineContext,
        normalizedType: String,
        genres: List<String>
    ): StagedMoviePayload? {
        if (normalizedType !in MOVIE_LIKE_TYPES && context.movieMetadata == null) return null
        val movie = context.movieMetadata
        val raw = context.rawMetadata
        val runtimeMinutes = movie?.runtime
            ?: raw?.durationMs?.let { (it / MS_PER_MINUTE).toInt().takeIf { mins -> mins > 0 } }
        return StagedMoviePayload(
            director = raw?.creators?.firstOrNull(),
            cast = raw?.creators?.drop(1).orEmpty(),
            runtime = runtimeMinutes,
            imdbId = movie?.imdbId,
            tmdbId = movie?.tmdbId,
            collection = movie?.collection,
            franchise = movie?.franchise,
            certification = movie?.certification,
            contentRating = movie?.contentRating,
            resolution = movie?.resolution ?: raw?.resolution,
            genres = genres
        ).takeIf { it.hasContent() }
    }

    private fun buildMusicPayload(
        context: CatalogingPipelineContext,
        normalizedType: String,
        genres: List<String>
    ): StagedMusicPayload? {
        if (normalizedType !in MUSIC_LIKE_TYPES && context.musicTrackMetadata == null) return null
        val music = context.musicTrackMetadata
        val raw = context.rawMetadata
        return StagedMusicPayload(
            artist = music?.artist ?: raw?.creators?.firstOrNull(),
            albumArtist = music?.albumArtist ?: raw?.albumArtist,
            album = music?.album ?: raw?.album,
            composer = music?.composer,
            trackNumber = music?.trackNumber ?: raw?.trackNumber,
            totalTracks = music?.totalTracks ?: raw?.totalTracks,
            discNumber = music?.discNumber,
            totalDiscs = music?.totalDiscs,
            durationMs = music?.duration ?: raw?.durationMs,
            musicBrainzTrackId = music?.musicBrainzTrackId,
            musicBrainzAlbumId = music?.musicBrainzAlbumId,
            musicBrainzArtistId = music?.musicBrainzArtistId,
            genres = genres
        ).takeIf { it.hasContent() }
    }
}
