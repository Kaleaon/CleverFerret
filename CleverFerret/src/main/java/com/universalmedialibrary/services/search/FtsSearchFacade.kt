package com.universalmedialibrary.services.search

import com.universalmedialibrary.data.local.dao.FtsSearchResult
import com.universalmedialibrary.data.local.dao.MediaFtsDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared FTS4-backed search facade used by [EnhancedSearchService], [UniversalSearchEngine],
 * and [com.universalmedialibrary.core.UniversalSearchService].
 *
 * Enforces verified metadata (`isVerified = 1`) and performs batch hydration of titles,
 * creators, genres, durations, and page counts to avoid N+1 database queries.
 */
@Singleton
class FtsSearchFacade @Inject constructor(
    private val mediaFtsDao: MediaFtsDao,
    private val mediaItemDao: MediaItemDao,
    private val metadataDao: MetadataDao
) {

    data class HydratedFtsMatch(
        val mediaItem: MediaItem,
        val ftsResult: FtsSearchResult?,
        val metadata: MetadataCommon?,
        val creator: String?,
        val genres: List<String>,
        val durationMs: Long?,
        val pageCount: Int?,
        val series: String?,
        val tags: String?
    ) {
        val displayTitle: String
            get() = metadata?.title?.takeIf { it.isNotBlank() }
                ?: mediaItem.fileName.substringBeforeLast('.')

        val effectiveRating: Float?
            get() = metadata?.rating ?: metadata?.communityRating ?: metadata?.userRating
    }

    data class FtsFacadeResult(
        val localMatches: List<HydratedFtsMatch>,
        val externalMatches: List<FtsSearchResult>
    )

    /**
     * Converts a raw user query into a sanitized FTS4 prefix query.
     */
    fun formatFtsQuery(userQuery: String): String {
        val sanitized = userQuery.replace(NON_ALPHANUMERIC_REGEX, " ").trim()
        if (sanitized.isEmpty()) return ""
        val tokens = sanitized.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { "$it*" }
    }

    /**
     * Executes an FTS4 search and batch-hydrates matching local items with verified metadata.
     */
    suspend fun search(
        query: String,
        mediaTypes: List<String> = emptyList(),
        minRating: Float? = null,
        limit: Int = DEFAULT_LIMIT
    ): FtsFacadeResult {
        val ftsQuery = formatFtsQuery(query)
        if (ftsQuery.isEmpty()) {
            return FtsFacadeResult(localMatches = emptyList(), externalMatches = emptyList())
        }

        val rawLimit = maxOf(limit * OVERFETCH_MULTIPLIER, MIN_FTS_LIMIT)
        val ftsResults = mediaFtsDao.searchFts(ftsQuery, limit = rawLimit)

        val localFts = ftsResults.filter { it.itemSource == SOURCE_LOCAL }
        val externalFts = ftsResults.filter { it.itemSource != SOURCE_LOCAL }.filter { ext ->
            mediaTypes.isEmpty() || ext.mediaType == null || ext.mediaType in mediaTypes
        }

        val localItemIds = localFts.map { it.itemId }.distinct()
        if (localItemIds.isEmpty()) {
            return FtsFacadeResult(localMatches = emptyList(), externalMatches = externalFts)
        }

        val itemsById = mediaItemDao.getMediaItemsByIds(localItemIds).associateBy { it.itemId }
        val orderedItems = localItemIds
            .mapNotNull { itemsById[it] }
            .filter { item -> mediaTypes.isEmpty() || item.mediaType in mediaTypes }

        val ftsByItemId = localFts.associateBy { it.itemId }
        val hydrated = hydrateItems(orderedItems, ftsByItemId)
        val ratingFiltered = if (minRating != null) {
            hydrated.filter { match ->
                val rating = match.effectiveRating
                rating != null && rating >= minRating
            }
        } else {
            hydrated
        }

        return FtsFacadeResult(
            localMatches = ratingFiltered.take(limit),
            externalMatches = externalFts
        )
    }

    /**
     * Batch-hydrates a list of [MediaItem]s with verified metadata, creators, genres,
     * duration, and page count.
     */
    suspend fun hydrateItems(
        items: List<MediaItem>,
        ftsByItemId: Map<Long, FtsSearchResult> = emptyMap()
    ): List<HydratedFtsMatch> {
        if (items.isEmpty()) return emptyList()

        val itemIds = items.map { it.itemId }
        val commonById = metadataDao.getMetadataCommonBatch(itemIds)
            .filter { it.isVerified }
            .associateBy { it.itemId }
        val booksById = metadataDao.getMetadataBookBatch(itemIds).associateBy { it.itemId }
        val moviesById = metadataDao.getMetadataMovieBatch(itemIds).associateBy { it.itemId }
        val tracksById = metadataDao.getMetadataMusicTrackBatch(itemIds).associateBy { it.itemId }
        val creatorsById = metadataDao.getCreatorsBatch(itemIds)
            .groupBy { it.itemId }
            .mapValues { entry -> entry.value.map { it.name }.distinct().joinToString(", ") }
        val genresById = metadataDao.getGenresBatch(itemIds)
            .groupBy { it.itemId }
            .mapValues { entry -> entry.value.map { it.name }.distinct() }

        return items.map { item ->
            val fts = ftsByItemId[item.itemId]
            val common = commonById[item.itemId]
            val book = booksById[item.itemId]
            val movie = moviesById[item.itemId]
            val track = tracksById[item.itemId]

            val creator = creatorsById[item.itemId]?.takeIf { it.isNotBlank() }
                ?: track?.artist?.takeIf { it.isNotBlank() }
                ?: book?.additionalAuthors?.takeIf { it.isNotBlank() }
                ?: fts?.creator?.takeIf { it.isNotBlank() }

            val durationMs = track?.duration
                ?: movie?.runtime?.toLong()?.times(MS_PER_MINUTE)

            val pageCount = book?.pageCount ?: book?.printLength

            val series = book?.series?.takeIf { it.isNotBlank() }
                ?: track?.album?.takeIf { it.isNotBlank() }
                ?: movie?.franchise?.takeIf { it.isNotBlank() }
                ?: movie?.collection?.takeIf { it.isNotBlank() }
                ?: fts?.series?.takeIf { it.isNotBlank() }

            HydratedFtsMatch(
                mediaItem = item,
                ftsResult = fts,
                metadata = common,
                creator = creator,
                genres = genresById[item.itemId].orEmpty(),
                durationMs = durationMs,
                pageCount = pageCount,
                series = series,
                tags = fts?.tags
            )
        }
    }

    private companion object {
        const val SOURCE_LOCAL = "LOCAL"
        const val DEFAULT_LIMIT = 100
        const val OVERFETCH_MULTIPLIER = 2
        const val MIN_FTS_LIMIT = 100
        const val MS_PER_MINUTE = 60_000L
        val NON_ALPHANUMERIC_REGEX = Regex("[^a-zA-Z0-9\\s]")
        val WHITESPACE_REGEX = Regex("\\s+")
    }
}
