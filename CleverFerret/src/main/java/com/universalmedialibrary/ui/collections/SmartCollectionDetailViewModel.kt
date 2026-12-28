package com.universalmedialibrary.ui.collections

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.CollectionQuery
import com.universalmedialibrary.data.local.entity.CollectionQueryRule
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.QueryOperator
import com.universalmedialibrary.data.local.entity.SmartCollectionRule
import com.universalmedialibrary.services.collections.SmartCollectionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class SmartCollectionDetailUiState(
    val ruleId: Long = 0L,
    val rule: SmartCollectionRule? = null,
    val items: List<MediaItem> = emptyList(),
    val ruleSummary: String = "",
    val targetMediaTypes: List<String> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class SmartCollectionDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val smartCollectionEngine: SmartCollectionEngine
) : ViewModel() {

    private val ruleId: Long = savedStateHandle.get<Long>("ruleId") ?: 0L
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow(SmartCollectionDetailUiState(ruleId = ruleId))
    val uiState: StateFlow<SmartCollectionDetailUiState> = _uiState.asStateFlow()

    private var hasAutoRefreshed = false

    init {
        if (ruleId > 0L) {
            observeCollection()
        } else {
            _uiState.update { it.copy(isLoading = false, error = "Invalid smart collection ID") }
        }
    }

    private fun observeCollection() {
        viewModelScope.launch {
            val ruleFlow = smartCollectionEngine.getAllSmartCollections()
                .map { rules -> rules.firstOrNull { it.ruleId == ruleId } }
            val itemsFlow = smartCollectionEngine.getSmartCollectionItems(ruleId)

            combine(ruleFlow, itemsFlow) { rule, items ->
                rule to items
            }.collect { (rule, items) ->
                _uiState.update { current ->
                    current.copy(
                        rule = rule,
                        items = items,
                        ruleSummary = rule?.let { formatRuleSummary(it) }.orEmpty(),
                        targetMediaTypes = rule?.let { parseTargetMediaTypes(it.targetMediaTypes) }.orEmpty(),
                        isLoading = false,
                        error = if (rule == null) "Smart collection not found" else current.error
                    )
                }

                if (rule != null && !hasAutoRefreshed && shouldAutoRefresh(rule)) {
                    hasAutoRefreshed = true
                    refresh()
                }
            }
        }
    }

    fun refresh() {
        if (ruleId <= 0L) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            runCatching {
                smartCollectionEngine.refreshCollection(ruleId)
            }.onFailure { throwable ->
                _uiState.update { it.copy(error = throwable.message ?: "Failed to refresh collection") }
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    private fun shouldAutoRefresh(rule: SmartCollectionRule): Boolean {
        if (!rule.isEnabled) return false
        if (rule.lastRefreshed == 0L) return true
        return rule.refreshInterval > 0L &&
            (rule.lastRefreshed + rule.refreshInterval) < System.currentTimeMillis()
    }

    private fun parseTargetMediaTypes(rawJson: String?): List<String> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(rawJson) }.getOrDefault(emptyList())
    }

    private fun formatRuleSummary(rule: SmartCollectionRule): String {
        val parsed = runCatching {
            json.decodeFromString<CollectionQuery>(rule.queryRules)
        }.getOrNull() ?: return rule.collectionType.name.replace('_', ' ')

        if (parsed.rules.isEmpty()) {
            return rule.collectionType.name.replace('_', ' ')
        }

        val joiner = " ${parsed.combineWith.name} "
        return parsed.rules.joinToString(joiner) { formatSingleRule(it) }
    }

    private fun formatSingleRule(queryRule: CollectionQueryRule): String {
        val opLabel = OPERATOR_LABELS[queryRule.operator] ?: queryRule.operator.name.lowercase()
        return when (queryRule.operator) {
            QueryOperator.IS_NULL, QueryOperator.IS_NOT_NULL -> "${queryRule.field} $opLabel"
            QueryOperator.BETWEEN -> "${queryRule.field} $opLabel ${queryRule.value} and ${queryRule.value2.orEmpty()}"
            else -> "${queryRule.field} $opLabel \"${queryRule.value}\""
        }
    }

    companion object {
        private val OPERATOR_LABELS = mapOf(
            QueryOperator.EQUALS to "=",
            QueryOperator.NOT_EQUALS to "!=",
            QueryOperator.CONTAINS to "contains",
            QueryOperator.NOT_CONTAINS to "excludes",
            QueryOperator.STARTS_WITH to "starts with",
            QueryOperator.ENDS_WITH to "ends with",
            QueryOperator.GREATER_THAN to ">",
            QueryOperator.LESS_THAN to "<",
            QueryOperator.GREATER_OR_EQUAL to ">=",
            QueryOperator.LESS_OR_EQUAL to "<=",
            QueryOperator.BETWEEN to "between",
            QueryOperator.IN to "in",
            QueryOperator.NOT_IN to "not in",
            QueryOperator.IS_NULL to "is empty",
            QueryOperator.IS_NOT_NULL to "is present"
        )
    }
}
