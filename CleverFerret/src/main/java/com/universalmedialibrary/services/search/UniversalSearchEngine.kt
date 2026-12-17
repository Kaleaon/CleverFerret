package com.universalmedialibrary.services.search

import com.universalmedialibrary.data.MediaTypeCategory
import com.universalmedialibrary.data.local.dao.*
import com.universalmedialibrary.data.local.entity.*
import com.universalmedialibrary.data.repository.TagRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

// Use the existing SearchFilters and SortBy from EnhancedSearchService

/**
 * Universal search engine that provides cross-media search capabilities
 *
 * Features:
 * - Full-text search across all media types
 * - Tag-based filtering with hierarchy support
 * - Smart search suggestions
 * - Faceted search results
 * - Search history and saved searches
 * - Relevance scoring
 */
@Singleton
class UniversalSearchEngine @Inject constructor(
    private val mediaItemDao: MediaItemDao,
    @Suppress("UnusedPrivateProperty")
    private val metadataDao: MetadataDao,
    private val tagRepository: TagRepository,
    private val tagHierarchyDao: TagHierarchyDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val ftsSearchFacade: FtsSearchFacade
) {

    private companion object {
        const val SOURCE_LOCAL = "LOCAL"
        const val DEFAULT_MEDIA_TYPE = "OTHER"
        const val SCORE_EXACT_TITLE = 100f
        const val SCORE_PREFIX_TITLE = 80f
        const val SCORE_CONTAINS_TITLE = 50f
        const val SCORE_CREATOR_MATCH = 45f
        const val SCORE_TAG_MATCH = 35f
        const val SCORE_SERIES_MATCH = 30f
        const val SCORE_SUMMARY_MATCH = 20f
        const val SCORE_FTS_MATCH = 15f
        const val SCORE_FILENAME_MATCH = 10f
        const val SCORE_TAG_FILTER_BONUS = 30f
        const val SCORE_FAVORITE_BONUS = 5f
        const val SCORE_RECENT_BONUS = 3f
        const val SCORE_DEFAULT_EMPTY = 0.5f
        const val MAX_RELEVANCE_SCORE = 100f
        const val TAG_FETCH_OVERFETCH_MULTIPLIER = 4
        const val MIN_TAG_FETCH_LIMIT = 200
        const val SUGGESTION_SAMPLE_LIMIT = 10
        const val MIN_COMMON_TAG_OCCURRENCES = 2
        const val MAX_SUGGESTED_TAGS = 5
        const val HIGHLIGHT_CONTEXT_CHARS = 30
        const val ONE_WEEK_MS = 7L * 24L * 60L * 60L * 1000L
        const val MIN_RATING_BUCKET = 1
        const val MAX_RATING_BUCKET = 5
        val EXTERNAL_TAG_DELIMITERS = Regex("[,;|]+")
        val CANONICAL_MEDIA_TYPES = listOf(
            "BOOK",
            "AUDIOBOOK",
            "MUSIC_TRACK",
            "MOVIE",
            "TV_SHOW",
            "PODCAST_EPISODE",
            "COMIC",
            "DOCUMENT"
        )
    }

    private val json = Json { ignoreUnknownKeys = true }

    // ==================== SEARCH ====================

    /**
     * Perform a universal search across all media types
     */
    suspend fun search(query: UniversalSearchQuery): EngineSearchResults = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        val textQuery = query.textQuery.trim().lowercase()
        val expandedMediaTypes = MediaTypeCategory.expandMediaTypes(query.mediaTypes)
        val expandedTagGroups = expandTagGroupsWithHierarchy(query.tagIds)
        val effectiveTags = expandedTagGroups.flatten().distinct()

        val allMatchedResults = searchAllMatchedMediaItems(
            query = query,
            textQuery = textQuery,
            expandedMediaTypes = expandedMediaTypes,
            tagGroups = expandedTagGroups,
            effectiveTags = effectiveTags
        )
        val pagedResults = allMatchedResults.drop(query.offset).take(query.limit)

        val facets = calculateFacets(allMatchedResults)
        val tagSuggestions = getTagSuggestionsForResults(pagedResults)

        if (query.saveToHistory && textQuery.isNotEmpty()) {
            saveSearchToHistory(query, allMatchedResults.size)
        }

        val searchTime = System.currentTimeMillis() - startTime

        EngineSearchResults(
            query = query.textQuery,
            results = pagedResults,
            totalCount = allMatchedResults.size,
            facets = facets,
            suggestedTags = tagSuggestions,
            searchTimeMs = searchTime,
            hasMore = query.offset + pagedResults.size < allMatchedResults.size
        )
    }

    /**
     * Expand each requested tag ID to include its descendant tags from the hierarchy,
     * preserving per-tag groups so multi-tag filters require matching every requested tag.
     */
    private suspend fun expandTagGroupsWithHierarchy(tagIds: List<Long>): List<Set<Long>> {
        if (tagIds.isEmpty()) return emptyList()

        return tagIds.distinct().map { tagId ->
            val descendants = tagHierarchyDao.getDescendantTags(tagId)
            buildSet {
                add(tagId)
                descendants.forEach { add(it.tagId) }
            }
        }
    }

    private suspend fun searchAllMatchedMediaItems(
        query: UniversalSearchQuery,
        textQuery: String,
        expandedMediaTypes: List<String>,
        tagGroups: List<Set<Long>>,
        effectiveTags: List<Long>
    ): List<EngineSearchResult> {
        val fetchLimit = query.limit + query.offset
        val (localCandidates, externalCandidates) = fetchCandidates(
            query = query,
            textQuery = textQuery,
            expandedMediaTypes = expandedMediaTypes,
            effectiveTags = effectiveTags,
            fetchLimit = fetchLimit
        )

        val tagsByItemId = tagRepository.getTagsForItemsBatch(
            localCandidates.map { it.mediaItem.itemId }
        )

        val filteredLocal = filterLocalCandidates(
            candidates = localCandidates,
            tagsByItemId = tagsByItemId,
            tagGroups = tagGroups,
            filters = query.filters
        )
        val requiredTagNames = resolveRequiredTagNames(effectiveTags, query.filters.tags)
        val filteredExternal = filterExternalCandidates(
            candidates = externalCandidates,
            requiredTagNames = requiredTagNames,
            filters = query.filters
        )

        val hasTagFilter = effectiveTags.isNotEmpty() || query.filters.tags.isNotEmpty()
        val localResults = filteredLocal.mapNotNull { match ->
            mapLocalResult(match, tagsByItemId, textQuery, effectiveTags)
        }
        val externalResults = filteredExternal.mapNotNull { ext ->
            mapExternalResult(ext, textQuery, hasTagFilter)
        }

        return sortResults(localResults + externalResults, query.sortBy, query.sortDescending)
    }

    private suspend fun fetchCandidates(
        query: UniversalSearchQuery,
        textQuery: String,
        expandedMediaTypes: List<String>,
        effectiveTags: List<Long>,
        fetchLimit: Int
    ): Pair<List<FtsSearchFacade.HydratedFtsMatch>, List<FtsSearchResult>> = when {
        textQuery.isNotEmpty() -> {
            val ftsFetchLimit = if (effectiveTags.isNotEmpty()) {
                maxOf(fetchLimit * 2, MIN_TAG_FETCH_LIMIT)
            } else {
                fetchLimit
            }
            val ftsResult = ftsSearchFacade.search(
                query = textQuery,
                mediaTypes = expandedMediaTypes,
                minRating = query.filters.minRating,
                limit = ftsFetchLimit
            )
            ftsResult.localMatches to ftsResult.externalMatches
        }
        effectiveTags.isNotEmpty() -> {
            val tagFetchLimit = maxOf(fetchLimit * TAG_FETCH_OVERFETCH_MULTIPLIER, MIN_TAG_FETCH_LIMIT)
            val taggedItems = mediaItemDao.getMediaItemsWithTags(effectiveTags, limit = tagFetchLimit)
            val typeFiltered = if (expandedMediaTypes.isNotEmpty()) {
                taggedItems.filter { it.mediaType in expandedMediaTypes }
            } else {
                taggedItems
            }
            val hydrated = ftsSearchFacade.hydrateItems(typeFiltered)
            filterByMinRating(hydrated, query.filters.minRating) to emptyList()
        }
        query.filters.tags.isNotEmpty() -> emptyList<FtsSearchFacade.HydratedFtsMatch>() to emptyList()
        else -> {
            val items = mediaItemDao.searchMediaItems(
                query = "%",
                mediaTypes = expandedMediaTypes.ifEmpty { null },
                minRating = query.filters.minRating,
                maxRating = null,
                isFavorite = null,
                limit = fetchLimit
            )
            ftsSearchFacade.hydrateItems(items) to emptyList()
        }
    }

    private fun filterByMinRating(
        matches: List<FtsSearchFacade.HydratedFtsMatch>,
        minRating: Float?
    ): List<FtsSearchFacade.HydratedFtsMatch> {
        if (minRating == null) return matches
        return matches.filter { match ->
            val rating = match.effectiveRating
            rating != null && rating >= minRating
        }
    }

    private fun filterLocalCandidates(
        candidates: List<FtsSearchFacade.HydratedFtsMatch>,
        tagsByItemId: Map<Long, List<ItemTagWithName>>,
        tagGroups: List<Set<Long>>,
        filters: UniversalSearchFilters
    ): List<FtsSearchFacade.HydratedFtsMatch> {
        val filterTagNames = filters.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val tagFiltered = when {
            tagGroups.isNotEmpty() -> candidates.filter { match ->
                val itemTags = tagsByItemId[match.mediaItem.itemId].orEmpty()
                val matchesGroups = tagGroups.all { group -> itemTags.any { it.tagId in group } }
                val matchesNames = filterTagNames.isEmpty() || filterTagNames.all { required ->
                    itemTags.any { it.name.lowercase() == required }
                }
                matchesGroups && matchesNames
            }
            filterTagNames.isNotEmpty() -> candidates.filter { match ->
                val itemTags = tagsByItemId[match.mediaItem.itemId].orEmpty()
                filterTagNames.all { required -> itemTags.any { it.name.lowercase() == required } }
            }
            else -> candidates
        }

        if (filters.genres.isEmpty()) return tagFiltered
        val requiredGenres = filters.genres.map { it.lowercase() }.toSet()
        return tagFiltered.filter { match ->
            match.genres.any { it.lowercase() in requiredGenres }
        }
    }

    private suspend fun resolveRequiredTagNames(
        effectiveTags: List<Long>,
        filterTags: List<String>
    ): Set<String> {
        val names = filterTags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toMutableSet()
        if (effectiveTags.isNotEmpty()) {
            tagRepository.getTagsByIds(effectiveTags).forEach { tag ->
                val normalized = tag.name.trim().lowercase()
                if (normalized.isNotEmpty()) {
                    names.add(normalized)
                }
            }
        }
        return names
    }

    private fun filterExternalCandidates(
        candidates: List<FtsSearchResult>,
        requiredTagNames: Set<String>,
        filters: UniversalSearchFilters
    ): List<FtsSearchResult> {
        if (candidates.isEmpty() || filters.minRating != null) return emptyList()
        val requiredGenres = filters.genres.map { it.lowercase() }.toSet()
        return candidates.filter { ext ->
            val extTags = parseExternalTags(ext.tags).map { it.lowercase() }
            val matchesTags = requiredTagNames.isEmpty() ||
                requiredTagNames.all { required -> extTags.any { it.contains(required) } }
            val matchesGenres = requiredGenres.isEmpty() ||
                requiredGenres.any { required -> extTags.any { it == required } }
            matchesTags && matchesGenres
        }
    }

    private fun mapLocalResult(
        match: FtsSearchFacade.HydratedFtsMatch,
        tagsByItemId: Map<Long, List<ItemTagWithName>>,
        textQuery: String,
        tagIds: List<Long>
    ): EngineSearchResult? {
        val relevanceScore = calculateRelevance(match, textQuery, tagIds)
        if (relevanceScore <= 0f) return null

        val item = match.mediaItem
        val metadata = match.metadata
        val itemTags = tagsByItemId[item.itemId].orEmpty().map { it.name }

        return EngineSearchResult(
            itemId = item.itemId,
            title = match.displayTitle,
            subtitle = match.creator.orEmpty(),
            mediaType = item.mediaType,
            thumbnailUrl = metadata?.coverImagePath ?: item.thumbnailPath,
            relevanceScore = relevanceScore,
            matchHighlights = findMatchHighlights(match, textQuery),
            metadata = EngineSearchResultMetadata(
                creator = match.creator,
                year = metadata?.year,
                rating = match.effectiveRating,
                genres = match.genres,
                duration = match.durationMs,
                pageCount = match.pageCount,
                fileSize = item.fileSize,
                lastAccessed = if (item.lastPlayed > 0) item.lastPlayed else null,
                isFavorite = item.isFavorite,
                playCount = item.playCount,
                summary = metadata?.summary,
                series = match.series,
                tags = itemTags
            ),
            itemSource = SOURCE_LOCAL
        )
    }

    private fun mapExternalResult(
        ext: FtsSearchResult,
        textQuery: String,
        hasTagFilter: Boolean
    ): EngineSearchResult? {
        val title = ext.title?.takeIf { it.isNotBlank() } ?: "External Item #${ext.itemId}"
        val relevanceScore = calculateExternalRelevance(ext, title, textQuery, hasTagFilter)
        if (relevanceScore <= 0f) return null

        return EngineSearchResult(
            itemId = ext.itemId,
            title = title,
            subtitle = ext.creator.orEmpty(),
            mediaType = ext.mediaType?.takeIf { it.isNotBlank() } ?: DEFAULT_MEDIA_TYPE,
            thumbnailUrl = null,
            relevanceScore = relevanceScore,
            matchHighlights = findExternalMatchHighlights(ext, title, textQuery),
            metadata = EngineSearchResultMetadata(
                creator = ext.creator,
                year = null,
                rating = null,
                genres = emptyList(),
                duration = null,
                pageCount = null,
                fileSize = 0L,
                lastAccessed = null,
                isFavorite = false,
                playCount = 0,
                summary = ext.summary,
                series = ext.series,
                tags = parseExternalTags(ext.tags)
            ),
            itemSource = ext.itemSource
        )
    }

    private fun sortResults(
        results: List<EngineSearchResult>,
        sortBy: UniversalSortBy,
        sortDescending: Boolean
    ): List<EngineSearchResult> = when (sortBy) {
        UniversalSortBy.RELEVANCE -> results.sortedByDescending { it.relevanceScore }
        UniversalSortBy.TITLE -> if (sortDescending) {
            results.sortedByDescending { it.title.lowercase() }
        } else {
            results.sortedBy { it.title.lowercase() }
        }
        UniversalSortBy.DATE_ADDED -> if (sortDescending) {
            results.sortedByDescending { it.metadata.lastAccessed }
        } else {
            results.sortedBy { it.metadata.lastAccessed }
        }
        UniversalSortBy.RATING -> if (sortDescending) {
            results.sortedByDescending { it.metadata.rating ?: 0f }
        } else {
            results.sortedBy { it.metadata.rating ?: 0f }
        }
    }

    private fun parseExternalTags(rawTags: String?): List<String> {
        if (rawTags.isNullOrBlank()) return emptyList()
        return rawTags.split(EXTERNAL_TAG_DELIMITERS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * Calculate relevance score for a search result
     */
    private fun calculateRelevance(
        match: FtsSearchFacade.HydratedFtsMatch,
        textQuery: String,
        tagIds: List<Long>
    ): Float {
        if (textQuery.isEmpty() && tagIds.isEmpty()) return SCORE_DEFAULT_EMPTY

        val item = match.mediaItem
        var score = scoreTextFields(
            query = textQuery.lowercase(),
            title = match.displayTitle,
            creator = match.creator,
            tags = match.tags,
            series = match.series,
            summary = match.metadata?.summary
        )

        if (textQuery.isNotEmpty() && item.fileName.lowercase().contains(textQuery.lowercase())) {
            score += SCORE_FILENAME_MATCH
        }

        if (textQuery.isNotEmpty() && score == 0f && match.ftsResult != null) {
            score += SCORE_FTS_MATCH
        }

        if (tagIds.isNotEmpty()) {
            score += SCORE_TAG_FILTER_BONUS
        }
        if (item.isFavorite) {
            score += SCORE_FAVORITE_BONUS
        }
        if (item.lastPlayed > System.currentTimeMillis() - ONE_WEEK_MS) {
            score += SCORE_RECENT_BONUS
        }

        return minOf(score, MAX_RELEVANCE_SCORE)
    }

    private fun calculateExternalRelevance(
        ext: FtsSearchResult,
        title: String,
        textQuery: String,
        hasTagFilter: Boolean
    ): Float {
        val query = textQuery.lowercase()
        var score = scoreTextFields(
            query = query,
            title = title,
            creator = ext.creator,
            tags = ext.tags,
            series = ext.series,
            summary = ext.summary
        )

        if (query.isNotEmpty() && score == 0f) {
            score += SCORE_FTS_MATCH
        }
        if (hasTagFilter) {
            score += SCORE_TAG_FILTER_BONUS
        }
        return minOf(score, MAX_RELEVANCE_SCORE)
    }

    @Suppress("LongParameterList")
    private fun scoreTextFields(
        query: String,
        title: String,
        creator: String?,
        tags: String?,
        series: String?,
        summary: String?
    ): Float {
        if (query.isEmpty()) return 0f
        var score = 0f
        val lowerTitle = title.lowercase()
        score += when {
            lowerTitle == query -> SCORE_EXACT_TITLE
            lowerTitle.startsWith(query) -> SCORE_PREFIX_TITLE
            lowerTitle.contains(query) -> SCORE_CONTAINS_TITLE
            else -> 0f
        }
        if (creator?.lowercase()?.contains(query) == true) score += SCORE_CREATOR_MATCH
        if (tags?.lowercase()?.contains(query) == true) score += SCORE_TAG_MATCH
        if (series?.lowercase()?.contains(query) == true) score += SCORE_SERIES_MATCH
        if (summary?.lowercase()?.contains(query) == true) score += SCORE_SUMMARY_MATCH
        return score
    }

    /**
     * Find text match highlights for search result
     */
    private fun findMatchHighlights(
        match: FtsSearchFacade.HydratedFtsMatch,
        textQuery: String
    ): List<MatchHighlight> = findMatchHighlightsForFields(
        title = match.displayTitle,
        creator = match.creator,
        summary = match.metadata?.summary,
        textQuery = textQuery
    )

    private fun findExternalMatchHighlights(
        ext: FtsSearchResult,
        title: String,
        textQuery: String
    ): List<MatchHighlight> = findMatchHighlightsForFields(
        title = title,
        creator = ext.creator,
        summary = ext.summary,
        textQuery = textQuery
    )

    private fun findMatchHighlightsForFields(
        title: String,
        creator: String?,
        summary: String?,
        textQuery: String
    ): List<MatchHighlight> {
        if (textQuery.isEmpty()) return emptyList()

        val highlights = mutableListOf<MatchHighlight>()
        val query = textQuery.lowercase()

        findHighlightsInText(title, query, "title")?.let { highlights.add(it) }
        creator?.let { findHighlightsInText(it, query, "creator")?.let { h -> highlights.add(h) } }
        summary?.let { findHighlightsInText(it, query, "summary")?.let { h -> highlights.add(h) } }

        return highlights
    }

    /**
     * Find highlight positions in text
     */
    private fun findHighlightsInText(text: String, query: String, field: String): MatchHighlight? {
        val lowerText = text.lowercase()
        val startIndex = lowerText.indexOf(query)
        if (startIndex < 0) return null

        val contextStart = maxOf(0, startIndex - HIGHLIGHT_CONTEXT_CHARS)
        val contextEnd = minOf(text.length, startIndex + query.length + HIGHLIGHT_CONTEXT_CHARS)
        val context = text.substring(contextStart, contextEnd)

        return MatchHighlight(
            field = field,
            text = context,
            matchStart = startIndex - contextStart,
            matchEnd = startIndex - contextStart + query.length
        )
    }

    /**
     * Calculate facets from the matched search results
     */
    private fun calculateFacets(results: List<EngineSearchResult>): UniversalSearchFacets {
        val mediaTypeCounts = CANONICAL_MEDIA_TYPES.associateWith { 0 }.toMutableMap()
        val yearCounts = mutableMapOf<String, Int>()
        val creatorCounts = mutableMapOf<String, Int>()
        val genreCounts = mutableMapOf<String, Int>()
        val tagCounts = mutableMapOf<String, Int>()
        val ratingCounts = (MAX_RATING_BUCKET downTo MIN_RATING_BUCKET)
            .associate { it.toString() to 0 }
            .toMutableMap()

        for (result in results) {
            incrementFacetCount(mediaTypeCounts, result.mediaType.uppercase())
            result.metadata.year?.let { incrementFacetCount(yearCounts, it.toString()) }
            incrementAllFacetCounts(creatorCounts, result.metadata.creator?.split(",").orEmpty())
            incrementAllFacetCounts(genreCounts, result.metadata.genres)
            incrementAllFacetCounts(tagCounts, result.metadata.tags)
            result.metadata.rating?.takeIf { it > 0f }?.let { rating ->
                val bucket = rating.roundToInt().coerceIn(MIN_RATING_BUCKET, MAX_RATING_BUCKET).toString()
                incrementFacetCount(ratingCounts, bucket)
            }
        }

        return UniversalSearchFacets(
            mediaTypes = mediaTypeCounts,
            years = yearCounts,
            creators = creatorCounts,
            genres = genreCounts,
            tags = tagCounts,
            ratings = ratingCounts
        )
    }

    private fun incrementFacetCount(counts: MutableMap<String, Int>, rawKey: String) {
        val key = rawKey.trim()
        if (key.isNotEmpty()) {
            counts[key] = (counts[key] ?: 0) + 1
        }
    }

    private fun incrementAllFacetCounts(counts: MutableMap<String, Int>, keys: Iterable<String>) {
        for (key in keys) {
            incrementFacetCount(counts, key)
        }
    }

    /**
     * Get tag suggestions based on search results
     */
    private suspend fun getTagSuggestionsForResults(results: List<EngineSearchResult>): List<UnifiedTag> {
        val localItemIds = results
            .filter { it.itemSource == SOURCE_LOCAL }
            .take(SUGGESTION_SAMPLE_LIMIT)
            .map { it.itemId }
        if (localItemIds.isEmpty()) return emptyList()

        val tagCounts = mutableMapOf<Long, Int>()
        tagRepository.getTagsForItemsBatch(localItemIds).values.forEach { itemTags ->
            for (tag in itemTags) {
                tagCounts[tag.tagId] = (tagCounts[tag.tagId] ?: 0) + 1
            }
        }

        val commonTagIds = tagCounts.entries
            .filter { it.value >= MIN_COMMON_TAG_OCCURRENCES }
            .sortedByDescending { it.value }
            .take(MAX_SUGGESTED_TAGS)
            .map { it.key }
        if (commonTagIds.isEmpty()) return emptyList()

        val tagsById = tagRepository.getTagsByIds(commonTagIds).associateBy { it.tagId }
        return commonTagIds.mapNotNull { tagsById[it] }
    }

    // ==================== SEARCH SUGGESTIONS ====================

    /**
     * Get search suggestions for autocomplete
     */
    suspend fun getSuggestions(
        partialQuery: String,
        mediaTypes: List<String> = emptyList(),
        limit: Int = 10
    ): List<SearchSuggestion> = withContext(Dispatchers.IO) {
        val suggestions = mutableListOf<SearchSuggestion>()
        val query = partialQuery.lowercase()

        // 1. Recent searches
        val recentSearches = searchHistoryDao.searchHistory(query, limit = 5)
        suggestions.addAll(recentSearches.map { history ->
            SearchSuggestion(
                text = history.query,
                type = SuggestionType.RECENT_SEARCH,
                metadata = "Searched recently"
            )
        })

        // 2. Tag matches
        val matchingTags = tagRepository.getTagSuggestions(query, limit = 3).first()
        suggestions.addAll(matchingTags.map { tag ->
            SearchSuggestion(
                text = tag.name,
                type = SuggestionType.TAG,
                tagId = tag.tagId,
                metadata = "Tag (${tag.usageCount} items)"
            )
        })

        // 3. Title matches (would query media items)
        // Limited implementation for now

        // 4. Creator/author matches
        // Limited implementation for now

        return@withContext suggestions
            .distinctBy { it.text.lowercase() }
            .take(limit)
    }

    // ==================== SEARCH HISTORY ====================

    /**
     * Save search to history
     */
    private suspend fun saveSearchToHistory(query: UniversalSearchQuery, resultCount: Int) {
        searchHistoryDao.insertSearch(
            SearchHistory(
                query = query.textQuery,
                resultCount = resultCount,
                mediaTypes = if (query.mediaTypes.isNotEmpty()) json.encodeToString(query.mediaTypes) else null,
                sortBy = query.sortBy.name,
                filterCriteria = json.encodeToString(query.filters)
            )
        )
    }

    /**
     * Get recent search history
     */
    suspend fun getSearchHistory(limit: Int = 20): List<SearchHistory> =
        searchHistoryDao.getRecentSearches(limit)

    /**
     * Get popular searches
     */
    suspend fun getPopularSearches(limit: Int = 10): List<SearchHistory> =
        searchHistoryDao.getPopularSearches(limit)

    /**
     * Clear search history
     */
    suspend fun clearSearchHistory() {
        searchHistoryDao.clearHistory()
    }

    /**
     * Delete specific history entry
     */
    suspend fun deleteHistoryEntry(historyId: Long) {
        searchHistoryDao.deleteSearch(historyId)
    }

    // ==================== SAVED SEARCHES ====================

    /**
     * Save a search for quick access
     */
    suspend fun saveSearch(name: String, query: UniversalSearchQuery): Long {
        return searchHistoryDao.insertSavedSearch(
            SavedSearchEntity(
                name = name,
                query = query.textQuery,
                mediaTypes = if (query.mediaTypes.isNotEmpty()) json.encodeToString(query.mediaTypes) else null,
                sortBy = query.sortBy.name,
                filterCriteria = json.encodeToString(query.filters)
            )
        )
    }

    /**
     * Get all saved searches
     */
    suspend fun getSavedSearches(): List<SavedSearchEntity> =
        searchHistoryDao.getAllSavedSearches()

    /**
     * Delete a saved search
     */
    suspend fun deleteSavedSearch(searchId: Long) {
        searchHistoryDao.deleteSavedSearch(searchId)
    }

    /**
     * Execute a saved search
     */
    suspend fun executeSavedSearch(savedSearch: SavedSearchEntity): EngineSearchResults {
        val mediaTypes = savedSearch.mediaTypes?.let {
            json.decodeFromString<List<String>>(it)
        } ?: emptyList()

        val filters = savedSearch.filterCriteria?.let {
            try {
                json.decodeFromString<UniversalSearchFilters>(it)
            } catch (e: Exception) {
                UniversalSearchFilters()
            }
        } ?: UniversalSearchFilters()

        val sortBy = savedSearch.sortBy?.let {
            try { UniversalSortBy.valueOf(it) } catch (e: Exception) { UniversalSortBy.RELEVANCE }
        } ?: UniversalSortBy.RELEVANCE

        // Update last used timestamp
        searchHistoryDao.updateLastUsed(savedSearch.savedSearchId)

        return search(
            UniversalSearchQuery(
                textQuery = savedSearch.query,
                mediaTypes = mediaTypes,
                filters = filters,
                sortBy = sortBy
            )
        )
    }
}

// ==================== DATA CLASSES ====================

/**
 * Universal search query parameters
 */
@Serializable
data class UniversalSearchQuery(
    val textQuery: String = "",
    val mediaTypes: List<String> = emptyList(),
    val tagIds: List<Long> = emptyList(),
    val filters: UniversalSearchFilters = UniversalSearchFilters(),
    val sortBy: UniversalSortBy = UniversalSortBy.RELEVANCE,
    val sortDescending: Boolean = true,
    val limit: Int = 50,
    val offset: Int = 0,
    val saveToHistory: Boolean = true
)

/**
 * Search filters for universal search
 * Note: mediaTypes is in UniversalSearchQuery, not here, to avoid duplication
 */
@Serializable
data class UniversalSearchFilters(
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val minRating: Float? = null,
    val dateFrom: Long? = null,
    val dateTo: Long? = null,
    val minFileSize: Long? = null,
    val maxFileSize: Long? = null
) {
    fun hasActiveFilters(): Boolean {
        return genres.isNotEmpty() ||
            tags.isNotEmpty() ||
            minRating != null ||
            dateFrom != null ||
            dateTo != null ||
            minFileSize != null ||
            maxFileSize != null
    }
}

/**
 * Sort options for universal search
 */
enum class UniversalSortBy {
    RELEVANCE,
    TITLE,
    DATE_ADDED,
    RATING
}

/**
 * Universal search results
 */
data class EngineSearchResults(
    val query: String,
    val results: List<EngineSearchResult>,
    val totalCount: Int,
    val facets: UniversalSearchFacets,
    val suggestedTags: List<UnifiedTag>,
    val searchTimeMs: Long,
    val hasMore: Boolean
)

/**
 * Individual search result from UniversalSearchEngine
 */
data class EngineSearchResult(
    val itemId: Long,
    val title: String,
    val subtitle: String,
    val mediaType: String,
    val thumbnailUrl: String?,
    val relevanceScore: Float,
    val matchHighlights: List<MatchHighlight>,
    val metadata: EngineSearchResultMetadata,
    val itemSource: String = "LOCAL"
)

/**
 * Search result metadata
 */
data class EngineSearchResultMetadata(
    val creator: String?,
    val year: Int?,
    val rating: Float?,
    val genres: List<String>,
    val duration: Long?,
    val pageCount: Int?,
    val fileSize: Long,
    val lastAccessed: Long?,
    val isFavorite: Boolean,
    val playCount: Int,
    val summary: String? = null,
    val series: String? = null,
    val tags: List<String> = emptyList()
)

/**
 * Match highlight information
 */
data class MatchHighlight(
    val field: String,
    val text: String,
    val matchStart: Int,
    val matchEnd: Int
)

/**
 * Search facets for filtering
 */
data class UniversalSearchFacets(
    val mediaTypes: Map<String, Int>,
    val years: Map<String, Int>,
    val creators: Map<String, Int>,
    val genres: Map<String, Int>,
    val tags: Map<String, Int>,
    val ratings: Map<String, Int>
)

/**
 * Search suggestion
 */
data class SearchSuggestion(
    val text: String,
    val type: SuggestionType,
    val itemId: Long? = null,
    val tagId: Long? = null,
    val metadata: String? = null
)

/**
 * Suggestion types
 */
enum class SuggestionType {
    RECENT_SEARCH,
    TITLE,
    CREATOR,
    TAG,
    GENRE,
    SERIES
}
