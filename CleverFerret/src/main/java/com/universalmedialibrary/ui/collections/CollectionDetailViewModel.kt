package com.universalmedialibrary.ui.collections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.CollectionRepository
import com.universalmedialibrary.ui.components.PendingDeletion
import com.universalmedialibrary.ui.components.PendingDeletionCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CollectionDetailViewModel @Inject constructor(
    private val repository: CollectionRepository
) : ViewModel() {

    internal val pendingDeletionCoordinator = PendingDeletionCoordinator<Long, MediaItem>()
    val pendingRemoval: StateFlow<PendingDeletion<Long, MediaItem>?> = pendingDeletionCoordinator.pending

    private val _uiState = MutableStateFlow(CollectionDetailUiState())
    val uiState: StateFlow<CollectionDetailUiState> = _uiState.asStateFlow()

    private var currentCollectionId: Long = 0
    private var loadJob: Job? = null

    fun loadCollection(collectionId: Long) {
        currentCollectionId = collectionId
        loadJob?.cancel()
        if (collectionId <= 0L) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                collection = null,
                items = emptyList(),
                error = "Collection not found"
            )
            return
        }
        loadJob = viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(isLoading = true, error = null)

                // Load collection and items, hiding any item currently staged for removal
                combine(
                    repository.getCollection(collectionId),
                    repository.getItemsInCollection(collectionId),
                    pendingDeletionCoordinator.hiddenKeys
                ) { collection, items, hiddenIds ->
                    val visibleItems = if (hiddenIds.isEmpty()) {
                        items
                    } else {
                        items.filterNot { it.itemId in hiddenIds }
                    }
                    CollectionDetailUiState(
                        isLoading = false,
                        collection = collection,
                        items = visibleItems,
                        error = null
                    )
                }.collect { state ->
                    _uiState.value = state.copy(
                        isEditMode = _uiState.value.isEditMode,
                        showAddItemsDialog = _uiState.value.showAddItemsDialog
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "Failed to load collection"
                )
            }
        }
    }

    fun toggleEditMode() {
        _uiState.value = _uiState.value.copy(isEditMode = !_uiState.value.isEditMode)
    }

    fun stageRemoveItem(item: MediaItem) {
        val collectionId = currentCollectionId
        viewModelScope.launch {
            pendingDeletionCoordinator.stage(
                key = item.itemId,
                item = item,
                onCommit = {
                    removeItemNow(collectionId, item.itemId)
                }
            )
        }
    }

    fun undoRemoveItem(token: Long) {
        pendingDeletionCoordinator.undo(token)
    }

    fun commitRemoveItem(token: Long) {
        viewModelScope.launch {
            pendingDeletionCoordinator.commit(token)
        }
    }

    fun flushPendingRemoval() {
        pendingDeletionCoordinator.flushPending()
    }

    fun removeItem(itemId: Long) {
        viewModelScope.launch {
            removeItemNow(currentCollectionId, itemId)
        }
    }

    private suspend fun removeItemNow(collectionId: Long, itemId: Long) {
        try {
            repository.removeItem(collectionId, itemId)
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(
                error = "Failed to remove item: ${e.message}"
            )
        }
    }

    fun addItems(itemIds: List<Long>) {
        viewModelScope.launch {
            try {
                itemIds.forEach { itemId ->
                    repository.addItem(currentCollectionId, itemId)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = "Failed to add items: ${e.message}"
                )
            }
        }
    }

    fun deleteCollection() {
        pendingDeletionCoordinator.cancelPending()
        viewModelScope.launch {
            try {
                repository.deleteCollection(currentCollectionId)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = "Failed to delete collection: ${e.message}"
                )
            }
        }
    }

    override fun onCleared() {
        flushPendingRemoval()
        super.onCleared()
    }

    fun showAddItemsDialog() {
        _uiState.value = _uiState.value.copy(showAddItemsDialog = true)
    }

    fun hideAddItemsDialog() {
        _uiState.value = _uiState.value.copy(showAddItemsDialog = false)
    }

    fun reorderItems(orderedItemIds: List<Long>) {
        viewModelScope.launch {
            try {
                repository.reorderItems(currentCollectionId, orderedItemIds)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = "Failed to reorder items: ${e.message}"
                )
            }
        }
    }
}

data class CollectionDetailUiState(
    val isLoading: Boolean = false,
    val collection: UnifiedCollection? = null,
    val items: List<MediaItem> = emptyList(),
    val isEditMode: Boolean = false,
    val showAddItemsDialog: Boolean = false,
    val error: String? = null
)
