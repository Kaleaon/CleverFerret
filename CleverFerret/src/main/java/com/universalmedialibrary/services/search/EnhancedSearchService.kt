package com.universalmedialibrary.services.search

import android.content.Context
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.SearchHistory
import com.universalmedialibrary.data.local.entity.SavedSearchEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enhanced Search Service with Advanced Filtering
 *
 * Features:
 * - Multi-field search (title, author, genre, tags)
 * - Faceted filtering (by type, genre, rating, date)
 * - Saved searches
 * - Search history
 * - Smart search suggestions
 * - Advanced query syntax
 */
@Singleton
class EnhancedSearchService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: AppDatabase
) {
    private companion object {
        private const val MAX_HISTORY_ENTRIES = 100
    }

    private val mediaItemDao = database.mediaItemDao()
    private val metadataDao = database.metadataDao()
    private val searchHistoryDao = database.searchHistoryDao()
    private val tagDao = database.unifiedTagDao()
    private val mediaFtsDao = database.mediaFtsDao()

    private val json = Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

    /**
     * Advanced search with multiple filters
     */
    suspend fun search(query: SearchQuery): List<SearchResult> {
        val results = mutableListOf<SearchResult>()
        val ftsQuery = formatFtsQuery(query.textQuery)

        if (ftsQuery.isNotEmpty()) {
            val ftsResults = mediaFtsDao.searchFts(ftsQuery, limit = query.limit * 2)
            val localItemIds = ftsResults.filter { it.itemSource == "LOCAL" }.map { it.itemId }

            val localMediaItems = if (localItemIds.isNotEmpty()) {
                localItemIds.mapNotNull { mediaItemDao.getMediaItemById(it) }
            } else {
                emptyList()
            }

            val requiredTags = query.filters.tags
                .map { it.trim().lowercase(Locale.getDefault()) }
                .filter { it.isNotEmpty() }
                .toSet()

            val tagsByItem: Map<Long, List<String>> = if (requiredTags.isNotEmpty() && localMediaItems.isNotEmpty()) {
                localMediaItems.associate { item ->
                    val tags = tagDao.getTagsForItemSync(item.itemId)
                        .map { it.name.lowercase(Locale.getDefault()) }
                    item.itemId to tags
                }
            } else {
                emptyMap()
            }

            val metadataByItem: Map<Long, MetadataCommon> = if (localMediaItems.isNotEmpty()) {
                metadataDao.getMetadataCommonBatch(localMediaItems.map { it.itemId })
                    .filter { it.isVerified }
                    .associateBy { it.itemId }
            } else {
                emptyMap()
            }

            // Apply filters to local items
            val filteredLocal = localMediaItems.filter { item ->
                val metadata = metadataByItem[item.itemId]
                matchesFilters(item, metadata, query.filters, requiredTags, tagsByItem)
            }

            // Convert local items
            val localResults = filteredLocal.map { item ->
                val metadata = metadataByItem[item.itemId]
                val ftsItem = ftsResults.find { it.itemSource == "LOCAL" && it.itemId == item.itemId }
                val score = calculateRelevance(item, query.textQuery)
                SearchResult(
                    itemId = item.itemId,
                    title = metadata?.title ?: item.fileName,
                    subtitle = ftsItem?.creator ?: extractSubtitle(item),
                    mediaType = item.mediaType,
                    thumbnailUrl = metadata?.coverImagePath,
                    relevanceScore = score,
                    highlights = findHighlights(item, query.textQuery)
                )
            }
            results.addAll(localResults)

            // Convert Plex synced items
            val plexResults = ftsResults.filter { it.itemSource == "PLEX" }.mapNotNull { ftsItem ->
                if (query.filters.mediaTypes.isNotEmpty() && ftsItem.mediaType != null && ftsItem.mediaType !in query.filters.mediaTypes) {
                    return@mapNotNull null
                }
                SearchResult(
                    itemId = 1_000_000_000L + ftsItem.itemId,
                    title = ftsItem.title ?: "Synced Item",
                    subtitle = ftsItem.creator ?: ftsItem.summary ?: "Plex Sync",
                    mediaType = ftsItem.mediaType ?: "MOVIE",
                    thumbnailUrl = null,
                    relevanceScore = 50f,
                    highlights = emptyList()
                )
            }
            results.addAll(plexResults)

        } else {
            // Search media items fallback for empty text query
            val mediaItems = mediaItemDao.getAllMediaItems().take(query.limit)

            val requiredTags = query.filters.tags
                .map { it.trim().lowercase(Locale.getDefault()) }
                .filter { it.isNotEmpty() }
                .toSet()

            val tagsByItem: Map<Long, List<String>> = if (requiredTags.isNotEmpty()) {
                mediaItems.associate { item ->
                    val tags = tagDao.getTagsForItemSync(item.itemId)
                        .map { it.name.lowercase(Locale.getDefault()) }
                    item.itemId to tags
                }
            } else {
                emptyMap()
            }

            val metadataByItem: Map<Long, MetadataCommon> = if (mediaItems.isNotEmpty()) {
                metadataDao.getMetadataCommonBatch(mediaItems.map { it.itemId })
                    .filter { it.isVerified }
                    .associateBy { it.itemId }
            } else {
                emptyMap()
            }

            // Apply filters
            val filtered = mediaItems.filter { item ->
                val metadata = metadataByItem[item.itemId]
                matchesFilters(item, metadata, query.filters, requiredTags, tagsByItem)
            }

            results.addAll(filtered.map { item ->
                val metadata = metadataByItem[item.itemId]
                SearchResult(
                    itemId = item.itemId,
                    title = metadata?.title ?: item.fileName,
                    subtitle = extractSubtitle(item),
                    mediaType = item.mediaType,
                    thumbnailUrl = metadata?.coverImagePath,
                    relevanceScore = calculateRelevance(item, query.textQuery),
                    highlights = findHighlights(item, query.textQuery)
                )
            })
        }

        val sortedResults = when (query.sortBy) {
            SortBy.RELEVANCE -> results.sortedByDescending { it.relevanceScore }
            SortBy.TITLE -> results.sortedBy { it.title }
            SortBy.DATE_ADDED -> results
            SortBy.DATE_MODIFIED -> results
            SortBy.FILE_SIZE -> results
            SortBy.RATING -> results
        }.take(query.limit)

        // Save search to history
        if (query.textQuery.isNotEmpty()) {
            saveSearchHistory(query, sortedResults.size)
        }

        return sortedResults
    }

    private fun formatFtsQuery(userQuery: String): String {
        val sanitized = userQuery.replace(Regex("[^a-zA-Z0-9\\s]"), " ").trim()
        if (sanitized.isEmpty()) return ""
        val tokens = sanitized.split("\\s+".toRegex()).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { "$it*" }
    }

    /**
     * Get search suggestions based on history and content
     */
    suspend fun getSuggestions(partial: String): List<String> {
        val suggestions = mutableListOf<String>()

        // Get from search history
        if (partial.isNotEmpty()) {
            val history = searchHistoryDao.searchHistory(partial, limit = 5)
            suggestions.addAll(history.map { it.query })
        } else {
            // If no partial query, show recent searches
            val history = searchHistoryDao.getRecentSearches(limit = 5)
            suggestions.addAll(history.map { it.query })
        }

        // Get from metadata (titles, authors)
        if (partial.length >= 2) {
            val titleMatches = metadataDao.searchByTitle(partial).take(10)
            suggestions.addAll(titleMatches.map { it.title })
        }

        return suggestions.distinct().take(10)
    }

    /**
     * Get available facets for filtering
     */
    suspend fun getFacets(): SearchFacets {
        val allItems = mediaItemDao.getAllMediaItems()
        
        return SearchFacets(
            mediaTypes = allItems.groupBy { it.mediaType }.mapValues { it.value.size },
            dateRanges = calculateDateRanges(allItems),
            fileSizeRanges = calculateSizeRanges(allItems)
        )
    }

    /**
     * Save a search for later use
     */
    suspend fun saveSearch(name: String, query: SearchQuery) {
        val savedSearch = SavedSearchEntity(
            name = name,
            query = query.textQuery,
            mediaTypes = query.filters.mediaTypes.joinToString(","),
            sortBy = query.sortBy.name,
            filterCriteria = null // Can be extended to store more complex filters
        )
        searchHistoryDao.insertSavedSearch(savedSearch)
    }

    /**
     * Get saved searches
     */
    suspend fun getSavedSearches(): List<SavedSearch> {
        val savedSearchEntities = searchHistoryDao.getAllSavedSearches()
        return savedSearchEntities.map { entity ->
            SavedSearch(
                savedSearchId = entity.savedSearchId,
                name = entity.name,
                query = SearchQuery(
                    textQuery = entity.query,
                    filters = SearchFilters(
                        mediaTypes = entity.mediaTypes?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()
                    ),
                    sortBy = try {
                        SortBy.valueOf(entity.sortBy ?: "RELEVANCE")
                    } catch (e: IllegalArgumentException) {
                        SortBy.RELEVANCE
                    }
                ),
                createdAt = entity.createdAt
            )
        }
    }

    /**
     * Clear search history
     */
    suspend fun clearHistory() {
        searchHistoryDao.clearHistory()
    }

    /**
     * Retrieve recent search history items.
     */
    suspend fun getSearchHistory(limit: Int = 20): List<SearchHistory> {
        return searchHistoryDao.getAllSearchHistory(limit)
    }

    /**
     * Delete a specific history entry.
     */
    suspend fun deleteHistoryEntry(historyId: Long) {
        searchHistoryDao.deleteSearch(historyId)
    }

    /**
     * Restore search filters from a history entry.
     */
    fun restoreFilters(history: SearchHistory): SearchFilters? {
        val decoded = decodeFilters(history.filterCriteria)
        val mediaTypes = history.mediaTypes
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

        return when {
            decoded != null && mediaTypes.isNotEmpty() -> decoded.copy(mediaTypes = mediaTypes)
            decoded != null -> decoded
            mediaTypes.isNotEmpty() -> SearchFilters(mediaTypes = mediaTypes)
            else -> null
        }
    }

    /**
     * Restore sort option from a history entry.
     */
    fun restoreSort(history: SearchHistory): SortBy? {
        return history.sortBy?.let { sort ->
            runCatching { SortBy.valueOf(sort) }.getOrNull()
        }
    }

    // Helper methods

    private fun matchesFilters(
        item: MediaItem,
        metadata: MetadataCommon?,
        filters: SearchFilters,
        requiredTags: Set<String>,
        tagsByItem: Map<Long, List<String>>
    ): Boolean {
        // Media type filter
        if (filters.mediaTypes.isNotEmpty() && item.mediaType !in filters.mediaTypes) {
            return false
        }

        // Date range filter
        if (filters.dateFrom != null && item.dateAdded < filters.dateFrom) {
            return false
        }
        if (filters.dateTo != null && item.dateAdded > filters.dateTo) {
            return false
        }

        // File size filter
        if (filters.minFileSize != null && item.fileSize < filters.minFileSize) {
            return false
        }
        if (filters.maxFileSize != null && item.fileSize > filters.maxFileSize) {
            return false
        }

        // Library filter
        if (filters.libraryIds.isNotEmpty() && item.libraryId !in filters.libraryIds) {
            return false
        }

        if (requiredTags.isNotEmpty()) {
            val itemTags = tagsByItem[item.itemId] ?: emptyList()
            if (!itemTags.containsAll(requiredTags)) {
                return false
            }
        }

        // Rating filter requires metadata
        if (filters.minRating != null) {
            val rating = metadata?.rating ?: metadata?.communityRating ?: metadata?.userRating
            if (rating == null || rating < filters.minRating) {
                return false
            }
        }

        return true
    }

    private fun calculateRelevance(item: MediaItem, query: String): Float {
        if (query.isEmpty()) return 0f

        var score = 0f
        val queryLower = query.lowercase()
        val fileName = item.fileName.lowercase()

        // Exact match
        if (fileName == queryLower) score += 100f

        // Starts with query
        if (fileName.startsWith(queryLower)) score += 50f

        // Contains query
        if (fileName.contains(queryLower)) score += 25f

        // Recent items get boost
        val daysSinceAdded = (System.currentTimeMillis() - item.dateAdded) / (1000 * 60 * 60 * 24)
        if (daysSinceAdded < 7) score += 10f

        return score
    }

    private fun extractSubtitle(item: MediaItem): String {
        // Note: Author/artist info should be retrieved separately via MetadataDao
        // and joined in the UI layer for better performance
        return when (item.mediaType) {
            "BOOK" -> "Book"
            "AUDIO" -> "Audio"
            "VIDEO" -> "Video"
            "COMIC" -> "Comic"
            else -> item.mediaType
        }
    }

    private fun findHighlights(item: MediaItem, query: String): List<String> {
        if (query.isEmpty()) return emptyList()

        val highlights = mutableListOf<String>()
        val queryLower = query.lowercase()

        // Highlight in filename
        val fileName = item.fileName
        val index = fileName.lowercase().indexOf(queryLower)
        if (index >= 0) {
            val start = maxOf(0, index - 20)
            val end = minOf(fileName.length, index + query.length + 20)
            highlights.add("..." + fileName.substring(start, end) + "...")
        }

        return highlights
    }

    private suspend fun saveSearchHistory(query: SearchQuery, resultCount: Int) {
        val searchHistory = SearchHistory(
            query = query.textQuery,
            resultCount = resultCount,
            mediaTypes = if (query.filters.mediaTypes.isNotEmpty()) {
                query.filters.mediaTypes.joinToString(",")
            } else {
                null
            },
            sortBy = query.sortBy.name,
            filterCriteria = encodeFilters(query.filters)
        )
        searchHistoryDao.insertSearch(searchHistory)
        searchHistoryDao.enforceMaxEntries(MAX_HISTORY_ENTRIES)
    }

    private fun encodeFilters(filters: SearchFilters): String? {
        if (!filters.hasActiveFilters()) return null
        return runCatching { json.encodeToString(filters) }.getOrNull()
    }

    private fun decodeFilters(data: String?): SearchFilters? {
        if (data.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<SearchFilters>(data) }.getOrNull()
    }

    private fun calculateDateRanges(items: List<MediaItem>): Map<String, Int> {
        val now = System.currentTimeMillis()
        val dayMs = 1000L * 60 * 60 * 24

        return mapOf(
            "Today" to items.count { (now - it.dateAdded) < dayMs },
            "This Week" to items.count { (now - it.dateAdded) < dayMs * 7 },
            "This Month" to items.count { (now - it.dateAdded) < dayMs * 30 },
            "This Year" to items.count { (now - it.dateAdded) < dayMs * 365 },
            "Older" to items.count { (now - it.dateAdded) >= dayMs * 365 }
        )
    }

    private fun calculateSizeRanges(items: List<MediaItem>): Map<String, Int> {
        val mb = 1024L * 1024
        return mapOf(
            "< 1 MB" to items.count { it.fileSize < mb },
            "1-10 MB" to items.count { it.fileSize in mb..(10 * mb) },
            "10-100 MB" to items.count { it.fileSize in (10 * mb)..(100 * mb) },
            "100-500 MB" to items.count { it.fileSize in (100 * mb)..(500 * mb) },
            "> 500 MB" to items.count { it.fileSize > 500 * mb }
        )
    }
}

/**
 * Search query with filters
 */
data class SearchQuery(
    val textQuery: String = "",
    val filters: SearchFilters = SearchFilters(),
    val sortBy: SortBy = SortBy.RELEVANCE,
    val limit: Int = 100
)

/**
 * Search filters
 */
@Serializable
data class SearchFilters(
    val mediaTypes: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val libraryIds: List<Long> = emptyList(),
    val dateFrom: Long? = null,
    val dateTo: Long? = null,
    val minFileSize: Long? = null,
    val maxFileSize: Long? = null,
    val minRating: Float? = null,
    val tags: List<String> = emptyList()
) {
    /**
     * Check if any filters are currently active
     */
    fun hasActiveFilters(): Boolean {
        return mediaTypes.isNotEmpty() ||
               genres.isNotEmpty() ||
               libraryIds.isNotEmpty() ||
               dateFrom != null ||
               dateTo != null ||
               minFileSize != null ||
               maxFileSize != null ||
               minRating != null ||
               tags.isNotEmpty()
    }
}

/**
 * Sort options
 */
enum class SortBy {
    RELEVANCE,
    TITLE,
    DATE_ADDED,
    DATE_MODIFIED,
    FILE_SIZE,
    RATING
}

/**
 * Search result
 */
data class SearchResult(
    val itemId: Long,
    val title: String,
    val subtitle: String,
    val mediaType: String,
    val thumbnailUrl: String?,
    val relevanceScore: Float,
    val highlights: List<String>
)

/**
 * Search facets for filtering
 */
data class SearchFacets(
    val mediaTypes: Map<String, Int>,
    val dateRanges: Map<String, Int>,
    val fileSizeRanges: Map<String, Int>
)

/**
 * Saved search DTO for UI
 */
data class SavedSearch(
    val savedSearchId: Long = 0,
    val name: String,
    val query: SearchQuery,
    val createdAt: Long
)
