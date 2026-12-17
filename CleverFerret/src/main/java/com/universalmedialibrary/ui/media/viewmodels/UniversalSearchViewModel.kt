package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.MediaTypeCategory
import com.universalmedialibrary.data.local.entity.DownloadedStory
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.StoryRepository
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.EngineSearchResult
import com.universalmedialibrary.services.search.EngineSearchResults
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.services.search.UniversalSearchFacets
import com.universalmedialibrary.services.search.UniversalSearchFilters
import com.universalmedialibrary.services.search.UniversalSearchQuery
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.net.URLDecoder
import javax.inject.Inject

data class UniversalSearchAndDiscoveryUiState(
    val query: String = "",
    val selectedTags: Set<String> = emptySet(),
    val selectedType: String = MediaTypeCategory.ALL,
    val libraryResults: List<EngineSearchResult> = emptyList(),
    val facets: UniversalSearchFacets? = null,
    val storyResults: List<DownloadedStory> = emptyList(),
    val tagResults: List<UnifiedTag> = emptyList(),
    val popularTags: List<UnifiedTag> = emptyList(),
    val isLoading: Boolean = false,
    val searchTimeMs: Long = 0L
)

@OptIn(FlowPreview::class)
@HiltViewModel
class UniversalSearchViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val storyRepository: StoryRepository,
    private val tagRepository: TagRepository,
    private val universalSearchEngine: UniversalSearchEngine
) : ViewModel() {

    private val initialQuery: String = decodeParam(savedStateHandle.get<String>("query"))
    private val initialTagsRaw: String = decodeParam(savedStateHandle.get<String>("tags"))
    private val initialType: String = MediaTypeCategory.normalizeDiscoveryCategory(
        decodeParam(savedStateHandle.get<String>("type"))
    )

    private val _query = MutableStateFlow(initialQuery)
    val query: StateFlow<String> = _query.asStateFlow()

    private val initialTagSet: Set<String> = parseTagRouteParam(initialTagsRaw)

    private val _selectedTags = MutableStateFlow<Set<String>>(initialTagSet)
    val selectedTags: StateFlow<Set<String>> = _selectedTags.asStateFlow()

    private val _selectedType = MutableStateFlow(initialType)
    val selectedType: StateFlow<String> = _selectedType.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    val popularTags: StateFlow<List<UnifiedTag>> = tagRepository.getPopularTags(POPULAR_TAG_LIMIT)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val uiState: StateFlow<UniversalSearchAndDiscoveryUiState> = combine(
        _query.debounce(DEBOUNCE_MS).onStart { emit(_query.value) },
        _selectedTags,
        _selectedType,
        popularTags
    ) { currentQuery, tags, typeFilter, popular ->
        _isLoading.value = true
        val startTime = System.currentTimeMillis()

        val engineResponse = runCatching {
            searchLocalMedia(currentQuery, tags, typeFilter)
        }.getOrNull()

        val stories = runCatching {
            searchWebFictionStories(currentQuery, tags, typeFilter)
        }.getOrDefault(emptyList())

        val tagList = runCatching {
            searchMatchingTags(currentQuery, typeFilter, popular)
        }.getOrDefault(emptyList())

        val duration = System.currentTimeMillis() - startTime
        _isLoading.value = false

        UniversalSearchAndDiscoveryUiState(
            query = currentQuery,
            selectedTags = tags,
            selectedType = typeFilter,
            libraryResults = engineResponse?.results.orEmpty(),
            facets = engineResponse?.facets,
            storyResults = stories,
            tagResults = tagList,
            popularTags = popular,
            isLoading = false,
            searchTimeMs = duration
        )
    }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            UniversalSearchAndDiscoveryUiState(
                query = initialQuery,
                selectedTags = initialTagSet,
                selectedType = initialType
            )
        )

    private suspend fun searchLocalMedia(
        currentQuery: String,
        tags: Set<String>,
        typeFilter: String
    ): EngineSearchResults? {
        if (typeFilter == MediaTypeCategory.WEB_FICTION || typeFilter == MediaTypeCategory.TAGS) {
            return null
        }
        val normalizedTagNames = tags.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        val resolvedTagIds = if (normalizedTagNames.isNotEmpty()) {
            val matchedTags = tagRepository.getTagsByNames(normalizedTagNames)
            val matchedByLowerName = matchedTags.associateBy { it.name.trim().lowercase() }
            if (currentQuery.isBlank() && normalizedTagNames.any { it !in matchedByLowerName }) {
                return null
            }
            normalizedTagNames.mapNotNull { matchedByLowerName[it]?.tagId }
        } else {
            emptyList()
        }

        val expandedTypes = MediaTypeCategory.expandCategory(typeFilter)
        return universalSearchEngine.search(
            UniversalSearchQuery(
                textQuery = currentQuery,
                mediaTypes = expandedTypes,
                tagIds = resolvedTagIds,
                filters = UniversalSearchFilters(tags = normalizedTagNames),
                saveToHistory = false
            )
        )
    }

    private suspend fun searchWebFictionStories(
        currentQuery: String,
        tags: Set<String>,
        typeFilter: String
    ): List<DownloadedStory> {
        if (typeFilter != MediaTypeCategory.ALL && typeFilter != MediaTypeCategory.WEB_FICTION) {
            return emptyList()
        }
        val allStories = storyRepository.getAllStories().first()
        return allStories.filter { story ->
            val queryMatches = currentQuery.isBlank() ||
                story.title.contains(currentQuery, ignoreCase = true) ||
                story.author.contains(currentQuery, ignoreCase = true) ||
                (story.description?.contains(currentQuery, ignoreCase = true) == true)

            val tagMatches = tags.isEmpty() || tags.all { tag ->
                story.tags.any { it.contains(tag, ignoreCase = true) } ||
                    (story.fandom?.contains(tag, ignoreCase = true) == true)
            }

            queryMatches && tagMatches
        }
    }

    private suspend fun searchMatchingTags(
        currentQuery: String,
        typeFilter: String,
        popular: List<UnifiedTag>
    ): List<UnifiedTag> {
        if (typeFilter != MediaTypeCategory.ALL && typeFilter != MediaTypeCategory.TAGS) {
            return emptyList()
        }
        return if (currentQuery.isNotBlank()) {
            tagRepository.searchTags(currentQuery).first()
        } else {
            popular
        }
    }

    fun updateQuery(newQuery: String) {
        _query.value = newQuery
    }

    fun toggleTag(tag: String) {
        _selectedTags.update { current ->
            if (tag in current) current - tag else current + tag
        }
    }

    fun clearTags() {
        _selectedTags.value = emptySet()
    }

    fun selectType(type: String?) {
        _selectedType.value = MediaTypeCategory.normalizeDiscoveryCategory(type)
    }

    fun clearAll() {
        _query.value = ""
        _selectedTags.value = emptySet()
        _selectedType.value = MediaTypeCategory.ALL
    }

    companion object {
        private const val DEBOUNCE_MS = 250L
        private const val STOP_TIMEOUT_MS = 5000L
        private const val POPULAR_TAG_LIMIT = 20

        internal fun parseTagRouteParam(raw: String): Set<String> {
            return raw.split(',', '|')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
        }

        private fun decodeParam(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        }
    }
}
