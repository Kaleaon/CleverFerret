package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.DownloadedStory
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.StoryRepository
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.EngineSearchResult
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.services.search.UniversalSearchFacets
import com.universalmedialibrary.services.search.UniversalSearchFilters
import com.universalmedialibrary.services.search.UniversalSearchQuery
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import javax.inject.Inject

data class UniversalSearchAndDiscoveryUiState(
    val query: String = "",
    val selectedTags: Set<String> = emptySet(),
    val selectedType: String = "ALL",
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

    private companion object {
        const val POPULAR_TAGS_LIMIT = 20
        const val SEARCH_DEBOUNCE_MS = 250L
        const val SUBSCRIPTION_TIMEOUT_MS = 5000L
        const val TYPE_ALL = "ALL"
        const val TYPE_TAGS = "TAGS"
        const val TYPE_WEB_FICTION = "WEB_FICTION"
    }

    private val initialQuery: String =
        savedStateHandle.get<String>("query")?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
    private val initialTagsRaw: String =
        savedStateHandle.get<String>("tags")?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
    private val initialType: String =
        savedStateHandle.get<String>("type")?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: TYPE_ALL

    private val _query = MutableStateFlow(initialQuery)
    val query: StateFlow<String> = _query.asStateFlow()

    private val initialTagSet = parseTagArguments(initialTagsRaw)

    private val _selectedTags = MutableStateFlow<Set<String>>(initialTagSet)
    val selectedTags: StateFlow<Set<String>> = _selectedTags.asStateFlow()

    private val normalizedInitialType = normalizeTypeFilter(initialType)

    private val _selectedType = MutableStateFlow(normalizedInitialType)
    val selectedType: StateFlow<String> = _selectedType.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    val popularTags: StateFlow<List<UnifiedTag>> = tagRepository.getPopularTags(POPULAR_TAGS_LIMIT)
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), emptyList())

    val uiState: StateFlow<UniversalSearchAndDiscoveryUiState> = combine(
        _query.debounce(SEARCH_DEBOUNCE_MS).onStart { emit(_query.value) },
        _selectedTags,
        _selectedType,
        popularTags
    ) { currentQuery, tags, typeFilter, popular ->
        _isLoading.value = true
        val startTime = System.currentTimeMillis()

        val engineResponse = executeLibrarySearch(currentQuery, tags, typeFilter)
        val stories = executeStorySearch(currentQuery, tags, typeFilter)
        val tagList = executeTagSearch(currentQuery, typeFilter, popular)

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
    }.flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS),
            UniversalSearchAndDiscoveryUiState(
                query = initialQuery,
                selectedTags = initialTagSet,
                selectedType = normalizedInitialType
            )
        )

    private suspend fun executeLibrarySearch(
        currentQuery: String,
        tags: Set<String>,
        typeFilter: String
    ) = runCatching {
        if (typeFilter == TYPE_TAGS || typeFilter == TYPE_WEB_FICTION) {
            return@runCatching null
        }
        val resolvedTagIds = if (tags.isNotEmpty()) {
            tagRepository.getTagsByNames(tags).map { it.tagId }
        } else {
            emptyList()
        }
        val mediaTypes = resolveMediaTypes(typeFilter)
        universalSearchEngine.search(
            UniversalSearchQuery(
                textQuery = currentQuery,
                mediaTypes = mediaTypes,
                tagIds = resolvedTagIds,
                filters = UniversalSearchFilters(tags = tags.toList()),
                saveToHistory = false
            )
        )
    }.getOrNull()

    private suspend fun executeStorySearch(
        currentQuery: String,
        tags: Set<String>,
        typeFilter: String
    ): List<DownloadedStory> = runCatching {
        if (typeFilter != TYPE_ALL && typeFilter != TYPE_WEB_FICTION) {
            return@runCatching emptyList()
        }
        val allStories = storyRepository.getAllStories().first()
        allStories.filter { story ->
            val queryMatches = currentQuery.isBlank() ||
                story.title.contains(currentQuery, ignoreCase = true) ||
                story.author.contains(currentQuery, ignoreCase = true) ||
                (story.description?.contains(currentQuery, ignoreCase = true) == true)

            val tagMatches = tags.isEmpty() || tags.any { tag ->
                story.tags.any { it.contains(tag, ignoreCase = true) } ||
                    (story.fandom?.contains(tag, ignoreCase = true) == true)
            }

            queryMatches && tagMatches
        }
    }.getOrDefault(emptyList())

    private suspend fun executeTagSearch(
        currentQuery: String,
        typeFilter: String,
        popular: List<UnifiedTag>
    ): List<UnifiedTag> = runCatching {
        if (typeFilter != TYPE_ALL && typeFilter != TYPE_TAGS) {
            return@runCatching emptyList()
        }
        if (currentQuery.isNotBlank()) {
            tagRepository.searchTags(currentQuery).first()
        } else {
            popular
        }
    }.getOrDefault(emptyList())

    private fun parseTagArguments(rawTags: String): Set<String> = rawTags
        .split(",", "|")
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .toSet()

    private fun normalizeTypeFilter(rawType: String): String {
        val upper = rawType.trim().uppercase()
        if (upper.isBlank()) return TYPE_ALL
        return when (upper) {
            "MUSIC" -> "MUSIC_TRACK"
            "PODCAST", "PODCASTS" -> "PODCAST_EPISODE"
            else -> upper
        }
    }

    private fun resolveMediaTypes(typeFilter: String): List<String> = when (typeFilter.uppercase()) {
        TYPE_ALL, TYPE_TAGS, TYPE_WEB_FICTION -> emptyList()
        "MUSIC" -> listOf("MUSIC_TRACK")
        "VIDEO", "VIDEOS" -> listOf("MOVIE", "TV_SHOW")
        "PODCAST", "PODCASTS" -> listOf("PODCAST_EPISODE")
        else -> typeFilter
            .split(",", "|")
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .flatMap { token ->
                when (token) {
                    "MUSIC" -> listOf("MUSIC_TRACK")
                    "VIDEO", "VIDEOS" -> listOf("MOVIE", "TV_SHOW")
                    "PODCAST", "PODCASTS" -> listOf("PODCAST_EPISODE")
                    else -> listOf(token)
                }
            }
            .distinct()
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
        _selectedType.value = normalizeTypeFilter(type.orEmpty())
    }

    fun clearAll() {
        _query.value = ""
        _selectedTags.value = emptySet()
        _selectedType.value = TYPE_ALL
    }
}
