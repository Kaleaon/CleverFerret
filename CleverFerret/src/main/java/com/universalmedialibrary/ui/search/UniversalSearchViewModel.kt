package com.universalmedialibrary.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.core.FormatRegistry
import com.universalmedialibrary.core.TagRegistry
import com.universalmedialibrary.core.UniversalSearchService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class UniversalSearchViewModel @Inject constructor(
    private val universalSearchService: UniversalSearchService
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _selectedCategory = MutableStateFlow<FormatRegistry.FormatCategory?>(null)

    private val searchResults: StateFlow<List<UniversalSearchService.SearchResult>> =
        combine(_query, _selectedCategory) { query, category -> query to category }
            .debounce(SEARCH_DEBOUNCE_MS)
            .flatMapLatest { (query, category) ->
                if (query.isBlank()) {
                    flowOf(emptyList())
                } else {
                    universalSearchService.searchAll(
                        query = query,
                        formatCategory = category
                    )
                }
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STATE_SHARING_TIMEOUT_MS),
                emptyList()
            )

    val uiState: StateFlow<UniversalSearchUiState> = combine(
        _query,
        searchResults,
        _selectedCategory
    ) { query, results, category ->
        val effectiveResults = if (query.isBlank()) emptyList() else results
        UniversalSearchUiState(
            query = query,
            formatResults = effectiveResults
                .filterIsInstance<UniversalSearchService.SearchResult.FormatResult>()
                .map { it.format },
            tagResults = effectiveResults
                .filterIsInstance<UniversalSearchService.SearchResult.TagResult>()
                .map { it.tag },
            mediaResults = effectiveResults
                .filterIsInstance<UniversalSearchService.SearchResult.MediaResult>(),
            selectedCategory = category,
            isLoading = false
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STATE_SHARING_TIMEOUT_MS),
        UniversalSearchUiState()
    )

    fun updateQuery(newQuery: String) {
        _query.value = newQuery
    }

    fun clearQuery() {
        _query.value = ""
        _selectedCategory.value = null
    }

    fun selectCategory(category: FormatRegistry.FormatCategory?) {
        _selectedCategory.value = category
    }

    companion object {
        internal const val SEARCH_DEBOUNCE_MS = 300L
        private const val STATE_SHARING_TIMEOUT_MS = 5000L
    }
}

data class UniversalSearchUiState(
    val query: String = "",
    val formatResults: List<FormatRegistry.FormatInfo> = emptyList(),
    val tagResults: List<TagRegistry.UnifiedTagInfo> = emptyList(),
    val mediaResults: List<UniversalSearchService.SearchResult.MediaResult> = emptyList(),
    val selectedCategory: FormatRegistry.FormatCategory? = null,
    val isLoading: Boolean = false
)
