package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.TagType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MetadataStagingRepository @Inject constructor(
    private val stagedMetadataCandidateDao: StagedMetadataCandidateDao,
    private val metadataDao: MetadataDao,
    private val mediaItemDao: MediaItemDao,
    private val unifiedTagDao: UnifiedTagDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    /**
     * Observe all pending staged candidates
     */
    fun observePendingCandidates(): Flow<List<StagedMetadataCandidate>> {
        return stagedMetadataCandidateDao.observePendingCandidates()
    }

    /**
     * Get pending candidates list directly
     */
    suspend fun getPendingCandidates(): List<StagedMetadataCandidate> = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.getPendingCandidates()
    }

    /**
     * Save a generic staged metadata candidate
     */
    suspend fun stageCandidate(candidate: StagedMetadataCandidate): Long = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    /**
     * Stage structured MetadataCommon candidate
     */
    suspend fun stageMetadataCommon(
        itemId: Long,
        metadata: MetadataCommon,
        source: String = "AUTOMATED_INGESTION",
        confidenceScore: Float = 0.80f,
        tags: String? = null
    ): Long = withContext(ioDispatcher) {
        val candidate = StagedMetadataCandidate(
            itemId = itemId,
            title = metadata.title,
            sortTitle = metadata.sortTitle,
            originalTitle = metadata.originalTitle,
            year = metadata.year,
            releaseDate = metadata.releaseDate,
            rating = metadata.rating,
            summary = metadata.summary,
            plot = metadata.plot,
            tagline = metadata.tagline,
            coverImagePath = metadata.coverImagePath,
            backdropImagePath = metadata.backdropImagePath,
            language = metadata.language,
            country = metadata.country,
            tags = tags,
            confidenceScore = confidenceScore,
            source = source,
            status = "PENDING"
        )
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    /**
     * Stage AI tag suggestions
     */
    suspend fun stageAITagSuggestions(
        itemId: Long,
        tags: List<String>,
        confidenceScore: Float = 0.85f,
        source: String = "AI:TagSuggestion"
    ): Long = withContext(ioDispatcher) {
        val candidate = StagedMetadataCandidate(
            itemId = itemId,
            tags = tags.joinToString(", "),
            confidenceScore = confidenceScore,
            source = source,
            status = "PENDING"
        )
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    companion object {
        private const val MAX_TAG_LENGTH = 64
    }

    /**
     * Approve a candidate by ID: merges proposed values into MetadataCommon with isVerified = true,
     * updates media item status, and deletes the staged candidate entry.
     */
    suspend fun approveCandidate(candidateId: Long): Boolean = withContext(ioDispatcher) {
        val candidate = stagedMetadataCandidateDao.getCandidateById(candidateId) ?: return@withContext false
        val mediaItem = mediaItemDao.getMediaItemById(candidate.itemId)
        val existing = metadataDao.getMetadataCommonByItemId(candidate.itemId)?.takeIf { it.isVerified }

        val updatedMetadata = buildApprovedMetadata(
            candidate = candidate,
            existing = existing,
            fallbackTitle = mediaItem?.fileName ?: "Untitled Item"
        )
        metadataDao.insertMetadataCommon(updatedMetadata)

        // Mark media item as having metadata
        if (mediaItem != null && !mediaItem.hasMetadata) {
            mediaItemDao.updateMediaItem(mediaItem.copy(hasMetadata = true))
        }

        persistCandidateTags(candidate.itemId, candidate.tags)

        stagedMetadataCandidateDao.deleteCandidate(candidateId)
        true
    }

    private fun <T> pickProposed(proposed: T?, fallback: T?): T? = proposed ?: fallback

    private fun buildApprovedMetadata(
        candidate: StagedMetadataCandidate,
        existing: MetadataCommon?,
        fallbackTitle: String
    ): MetadataCommon {
        val base = existing ?: MetadataCommon(
            itemId = candidate.itemId,
            title = fallbackTitle
        )
        return base.copy(
            title = candidate.title ?: base.title,
            sortTitle = pickProposed(candidate.sortTitle, base.sortTitle),
            originalTitle = pickProposed(candidate.originalTitle, base.originalTitle),
            year = pickProposed(candidate.year, base.year),
            releaseDate = pickProposed(candidate.releaseDate, base.releaseDate),
            rating = pickProposed(candidate.rating, base.rating),
            summary = pickProposed(candidate.summary, base.summary),
            plot = pickProposed(candidate.plot, base.plot),
            tagline = pickProposed(candidate.tagline, base.tagline),
            coverImagePath = pickProposed(candidate.coverImagePath, base.coverImagePath),
            backdropImagePath = pickProposed(candidate.backdropImagePath, base.backdropImagePath),
            language = pickProposed(candidate.language, base.language),
            country = pickProposed(candidate.country, base.country),
            lastUpdated = System.currentTimeMillis(),
            metadataSource = candidate.source,
            isVerified = true
        )
    }

    private suspend fun persistCandidateTags(itemId: Long, rawTags: String?) {
        if (rawTags.isNullOrBlank()) return

        val parsedTags = rawTags
            .split(',', ';', '|')
            .map { it.trim().take(MAX_TAG_LENGTH) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

        for (tagName in parsedTags) {
            val tagId = unifiedTagDao.findOrCreateTag(tagName, TagType.USER_DEFINED)
            if (tagId > 0) {
                unifiedTagDao.addTagToItem(ItemTag(itemId = itemId, tagId = tagId))
                unifiedTagDao.recalculateUsageCount(tagId)
            }
        }
    }

    /**
     * Edit candidate proposed values and approve
     */
    suspend fun editAndApproveCandidate(candidate: StagedMetadataCandidate): Boolean = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.updateCandidate(candidate)
        approveCandidate(candidate.candidateId)
    }

    /**
     * Batch approve candidates
     */
    suspend fun approveCandidates(candidateIds: List<Long>): Int = withContext(ioDispatcher) {
        var count = 0
        for (id in candidateIds) {
            if (approveCandidate(id)) count++
        }
        count
    }

    /**
     * Discard a pending candidate record without changing library metadata
     */
    suspend fun discardCandidate(candidateId: Long) = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteCandidate(candidateId)
    }

    /**
     * Batch discard candidates
     */
    suspend fun discardCandidates(candidateIds: List<Long>) = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteCandidates(candidateIds)
    }

    /**
     * Delete expired candidates to prevent unbounded storage growth
     */
    suspend fun cleanExpiredCandidates(): Int = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteExpiredCandidates()
    }
}
