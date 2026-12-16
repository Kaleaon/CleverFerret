package com.universalmedialibrary.core

import com.universalmedialibrary.core.FormatRegistry.FormatInfo
import com.universalmedialibrary.core.TagRegistry.UnifiedTagInfo
import com.universalmedialibrary.data.MediaType
import com.universalmedialibrary.data.isAudioType
import com.universalmedialibrary.data.isVideoType
import com.universalmedialibrary.data.local.dao.FtsSearchResult
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.toMediaTypeOrUnknown
import com.universalmedialibrary.services.search.FtsSearchFacade
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Universal search service that provides centralized search across:
 * - File formats
 * - Tags
 * - Library media items and metadata
 * - Services and capabilities
 *
 * This is the single entry point for all search functionality in the application.
 */
@Singleton
class UniversalSearchService private constructor(
    private val formatRegistry: FormatRegistry,
    private val tagRegistry: TagRegistry,
    private val mediaRepository: MediaRepository?,
    private val ftsSearchFacade: FtsSearchFacade?,
    private val ioDispatcher: CoroutineDispatcher
) {

    @Inject
    constructor(
        formatRegistry: FormatRegistry,
        tagRegistry: TagRegistry,
        mediaRepository: MediaRepository,
        ftsSearchFacade: FtsSearchFacade
    ) : this(
        formatRegistry = formatRegistry,
        tagRegistry = tagRegistry,
        mediaRepository = mediaRepository,
        ftsSearchFacade = ftsSearchFacade,
        ioDispatcher = Dispatchers.IO
    )

    /**
     * Backwards-compatible constructor for callers that provide [MediaRepository] without [FtsSearchFacade].
     */
    constructor(
        formatRegistry: FormatRegistry,
        tagRegistry: TagRegistry,
        mediaRepository: MediaRepository
    ) : this(
        formatRegistry = formatRegistry,
        tagRegistry = tagRegistry,
        mediaRepository = mediaRepository,
        ftsSearchFacade = null,
        ioDispatcher = Dispatchers.IO
    )

    /**
     * Backwards-compatible constructor for callers that do not provide a [MediaRepository].
     */
    constructor(
        formatRegistry: FormatRegistry,
        tagRegistry: TagRegistry
    ) : this(
        formatRegistry = formatRegistry,
        tagRegistry = tagRegistry,
        mediaRepository = null,
        ftsSearchFacade = null,
        ioDispatcher = Dispatchers.IO
    )

    internal constructor(
        formatRegistry: FormatRegistry,
        tagRegistry: TagRegistry,
        mediaRepository: MediaRepository?,
        ioDispatcher: CoroutineDispatcher,
        @Suppress("UNUSED_PARAMETER") forTesting: Boolean,
        ftsSearchFacade: FtsSearchFacade? = null
    ) : this(
        formatRegistry = formatRegistry,
        tagRegistry = tagRegistry,
        mediaRepository = mediaRepository,
        ftsSearchFacade = ftsSearchFacade,
        ioDispatcher = ioDispatcher
    )

    /**
     * Search result type
     */
    sealed class SearchResult {
        data class FormatResult(val format: FormatInfo) : SearchResult()
        data class TagResult(val tag: UnifiedTagInfo) : SearchResult()
        data class MediaResult(
            val item: MediaItem,
            val metadata: MetadataCommon? = null,
            val creator: String? = null,
            val genres: List<String> = emptyList(),
            val durationMs: Long? = null,
            val pageCount: Int? = null,
            val itemSource: String = SOURCE_LOCAL
        ) : SearchResult()
    }

    /**
     * Search across all searchable entities
     *
     * @param query Search query
     * @param includeFormats Whether to include formats in results
     * @param includeTags Whether to include tags in results
     * @param includeMedia Whether to include library media items in results
     * @param formatCategory Optional format category filter
     * @param tagSource Optional tag source filter
     * @return Flow of combined search results
     */
    @Suppress("LongParameterList")
    fun searchAll(
        query: String,
        includeFormats: Boolean = true,
        includeTags: Boolean = true,
        includeMedia: Boolean = true,
        formatCategory: FormatRegistry.FormatCategory? = null,
        tagSource: TagRegistry.TagSource? = null
    ): Flow<List<SearchResult>> {
        val formatFlow: Flow<List<SearchResult>> = if (includeFormats) {
            flow {
                val formats = formatRegistry.searchFormats(query).let { results ->
                    if (formatCategory != null) {
                        results.filter { it.category == formatCategory }
                    } else {
                        results
                    }
                }
                emit(formats.map { SearchResult.FormatResult(it) })
            }
        } else {
            flowOf(emptyList())
        }

        val tagFlow: Flow<List<SearchResult>> = if (includeTags) {
            tagRegistry.searchTags(query, source = tagSource).map { tags ->
                tags.map { SearchResult.TagResult(it) }
            }
        } else {
            flowOf(emptyList())
        }

        val mediaFlow: Flow<List<SearchResult>> = if (includeMedia) {
            searchMedia(query = query, category = formatCategory)
        } else {
            flowOf(emptyList())
        }

        return combine(formatFlow, tagFlow, mediaFlow) { formats, tags, media ->
            (formats + tags + media).sortedBy { resultDisplayName(it) }
        }.flowOn(ioDispatcher)
    }

    /**
     * Search library media items by query with optional category filter and result limit.
     */
    fun searchMedia(
        query: String,
        category: FormatRegistry.FormatCategory? = null,
        limit: Int = DEFAULT_MEDIA_SEARCH_LIMIT
    ): Flow<List<SearchResult.MediaResult>> {
        val facade = ftsSearchFacade
        val repository = mediaRepository
        val trimmedQuery = query.trim()
        if ((facade == null && repository == null) || trimmedQuery.isEmpty()) {
            return flowOf(emptyList())
        }

        val effectiveLimit = limit.coerceIn(1, MAX_MEDIA_SEARCH_LIMIT)
        return flow {
            if (facade != null) {
                emit(searchMediaViaFts(facade, trimmedQuery, category, effectiveLimit))
            } else {
                val items = repository!!.searchMediaItems(trimmedQuery, effectiveLimit)
                val filteredItems = if (category != null) {
                    items.filter { matchesCategory(it, category) }
                } else {
                    items
                }

                val metadataById = if (filteredItems.isNotEmpty()) {
                    repository.getCommonMetadataBatch(filteredItems.map { it.itemId })
                } else {
                    emptyMap()
                }

                emit(
                    filteredItems.map { item ->
                        SearchResult.MediaResult(
                            item = item,
                            metadata = metadataById[item.itemId]
                        )
                    }
                )
            }
        }.flowOn(ioDispatcher)
    }

    private suspend fun searchMediaViaFts(
        facade: FtsSearchFacade,
        trimmedQuery: String,
        category: FormatRegistry.FormatCategory?,
        effectiveLimit: Int
    ): List<SearchResult.MediaResult> {
        val ftsResult = facade.search(query = trimmedQuery, limit = effectiveLimit)
        val localResults = ftsResult.localMatches
            .filter { category == null || matchesCategory(it.mediaItem, category) }
            .map { match ->
                SearchResult.MediaResult(
                    item = match.mediaItem,
                    metadata = match.metadata,
                    creator = match.creator,
                    genres = match.genres,
                    durationMs = match.durationMs,
                    pageCount = match.pageCount,
                    itemSource = SOURCE_LOCAL
                )
            }
        val externalResults = ftsResult.externalMatches
            .map { toExternalMediaResult(it) }
            .filter { category == null || matchesCategory(it.item, category) }
        return (localResults + externalResults).take(effectiveLimit)
    }

    private fun toExternalMediaResult(ext: FtsSearchResult): SearchResult.MediaResult {
        val mediaType = ext.mediaType?.takeIf { it.isNotBlank() } ?: "OTHER"
        val title = ext.title?.takeIf { it.isNotBlank() } ?: "External Item #${ext.itemId}"
        val syntheticItem = MediaItem(
            itemId = ext.itemId,
            libraryId = 0L,
            filePath = "${ext.itemSource.lowercase()}://${ext.itemId}",
            fileName = title,
            fileExtension = "",
            mediaType = mediaType,
            hasMetadata = true
        )
        val syntheticMetadata = MetadataCommon(
            itemId = ext.itemId,
            title = title,
            summary = ext.summary,
            isVerified = true
        )
        return SearchResult.MediaResult(
            item = syntheticItem,
            metadata = syntheticMetadata,
            creator = ext.creator,
            genres = emptyList(),
            durationMs = null,
            pageCount = null,
            itemSource = ext.itemSource
        )
    }

    private fun resultDisplayName(result: SearchResult): String = when (result) {
        is SearchResult.FormatResult -> result.format.displayName
        is SearchResult.TagResult -> result.tag.displayName
        is SearchResult.MediaResult ->
            result.metadata?.title?.takeIf { it.isNotBlank() } ?: result.item.title
    }

    private fun matchesCategory(
        item: MediaItem,
        category: FormatRegistry.FormatCategory
    ): Boolean {
        val mediaType = item.mediaType.toMediaTypeOrUnknown()
        if (mediaType == MediaType.UNKNOWN && item.fileExtension.isNotBlank()) {
            val format = formatRegistry.getFormatByExtension(item.fileExtension)
            if (format != null) {
                return format.category == category
            }
        }
        return when (category) {
            FormatRegistry.FormatCategory.EBOOK ->
                mediaType == MediaType.BOOK || mediaType == MediaType.EBOOK
            FormatRegistry.FormatCategory.AUDIO -> mediaType.isAudioType()
            FormatRegistry.FormatCategory.VIDEO -> mediaType.isVideoType()
            FormatRegistry.FormatCategory.COMIC ->
                mediaType == MediaType.COMIC || mediaType == MediaType.MANGA
            FormatRegistry.FormatCategory.DOCUMENT -> mediaType in DOCUMENT_MEDIA_TYPES
            FormatRegistry.FormatCategory.IMAGE -> mediaType == MediaType.IMAGE
            FormatRegistry.FormatCategory.TEXT -> mediaType in TEXT_MEDIA_TYPES
            FormatRegistry.FormatCategory.ARCHIVE,
            FormatRegistry.FormatCategory.OTHER -> true
        }
    }
    
    /**
     * Search formats only
     */
    fun searchFormats(query: String, category: FormatRegistry.FormatCategory? = null): List<FormatInfo> {
        return if (category != null) {
            formatRegistry.getFormatsByCategory(category)
                .filter { format ->
                    query.lowercase() in format.displayName.lowercase() ||
                    query.lowercase() in format.description.lowercase() ||
                    format.extensions.any { query.lowercase() in it.lowercase() }
                }
        } else {
            formatRegistry.searchFormats(query)
        }
    }
    
    /**
     * Search tags only
     */
    fun searchTags(
        query: String,
        category: com.universalmedialibrary.services.webfiction.TagCategory? = null,
        source: TagRegistry.TagSource? = null
    ): Flow<List<UnifiedTagInfo>> {
        return tagRegistry.searchTags(query, category, source)
    }
    
    /**
     * Get all supported formats
     */
    fun getAllFormats(): List<FormatInfo> = formatRegistry.getAllFormats()
    
    /**
     * Get all readable formats
     */
    fun getReadableFormats(): List<FormatInfo> = formatRegistry.getReadableFormats()
    
    /**
     * Get formats by category
     */
    fun getFormatsByCategory(category: FormatRegistry.FormatCategory): List<FormatInfo> {
        return formatRegistry.getFormatsByCategory(category)
    }
    
    /**
     * Get format by extension
     */
    fun getFormatByExtension(extension: String): FormatInfo? {
        return formatRegistry.getFormatByExtension(extension)
    }
    
    /**
     * Get format by MIME type
     */
    fun getFormatByMimeType(mimeType: String): FormatInfo? {
        return formatRegistry.getFormatByMimeType(mimeType)
    }
    
    /**
     * Check if extension is supported
     */
    fun isFormatSupported(extension: String): Boolean {
        return formatRegistry.isSupported(extension)
    }
    
    /**
     * Check if extension is readable
     */
    fun isFormatReadable(extension: String): Boolean {
        return formatRegistry.isReadable(extension)
    }
    
    /**
     * Get all supported extensions
     */
    fun getAllExtensions(): List<String> = formatRegistry.getAllExtensions()
    
    /**
     * Get all supported MIME types
     */
    fun getAllMimeTypes(): List<String> = formatRegistry.getAllMimeTypes()
    
    /**
     * Get popular tags
     */
    fun getPopularTags(limit: Int = 50): Flow<List<UnifiedTagInfo>> {
        return tagRegistry.getPopularTags(limit)
    }
    
    /**
     * Get recent tags
     */
    fun getRecentTags(limit: Int = 20): Flow<List<UnifiedTagInfo>> {
        return tagRegistry.getRecentTags(limit)
    }

    companion object {
        const val SOURCE_LOCAL = "LOCAL"
        const val DEFAULT_MEDIA_SEARCH_LIMIT = 50
        const val MAX_MEDIA_SEARCH_LIMIT = 50

        private val DOCUMENT_MEDIA_TYPES = setOf(
            MediaType.DOCUMENT,
            MediaType.REPORT,
            MediaType.PRESENTATION,
            MediaType.ACADEMIC_PAPER,
            MediaType.MAGAZINE,
            MediaType.NEWSPAPER,
            MediaType.JOURNAL,
            MediaType.NEWS_ARTICLE
        )

        private val TEXT_MEDIA_TYPES = setOf(
            MediaType.WEB_FICTION,
            MediaType.STORY,
            MediaType.DOCUMENT
        )
    }
}
