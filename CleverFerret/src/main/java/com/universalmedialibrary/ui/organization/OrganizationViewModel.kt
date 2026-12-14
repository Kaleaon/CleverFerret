package com.universalmedialibrary.ui.organization

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.duplicates.DuplicateDetectionService
import com.universalmedialibrary.services.duplicates.DuplicateScanResult
import com.universalmedialibrary.services.duplicates.DuplicateGroup
import com.universalmedialibrary.services.organization.SeriesManagementService
import com.universalmedialibrary.services.organization.SeriesSuggestion
import com.universalmedialibrary.ui.components.PendingDeletion
import com.universalmedialibrary.ui.components.PendingDeletionCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OrganizationViewModel @Inject constructor(
    private val mediaItemDao: MediaItemDao,
    private val libraryDao: LibraryDao,
    private val duplicateDetectionService: DuplicateDetectionService,
    private val seriesManagementService: SeriesManagementService
) : ViewModel() {

    internal val pendingDeletionCoordinator = PendingDeletionCoordinator<Long, MediaItem>()
    val pendingDuplicateDeletion: StateFlow<PendingDeletion<Long, MediaItem>?> =
        pendingDeletionCoordinator.pending

    private val _rawDuplicateGroups = MutableStateFlow<List<DuplicateGroup>>(emptyList())
    val duplicateGroups: StateFlow<List<DuplicateGroup>> = combine(
        _rawDuplicateGroups,
        pendingDeletionCoordinator.hiddenKeys
    ) { groups, hiddenIds ->
        if (hiddenIds.isEmpty()) {
            groups
        } else {
            groups.mapNotNull { group ->
                val visibleItems = group.items.filterNot { it.itemId in hiddenIds }
                if (visibleItems.size > 1) {
                    val maxFileSize = visibleItems.maxOfOrNull { it.fileSize } ?: 0L
                    group.copy(
                        items = visibleItems,
                        wastedSpace = visibleItems.sumOf { it.fileSize } - maxFileSize
                    )
                } else {
                    null
                }
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )
    
    private val _seriesSuggestions = MutableStateFlow<List<SeriesSuggestion>>(emptyList())
    val seriesSuggestions: StateFlow<List<SeriesSuggestion>> = _seriesSuggestions.asStateFlow()
    
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()
    
    private val _duplicateThreshold = MutableStateFlow(0.85f)
    val duplicateThreshold: StateFlow<Float> = _duplicateThreshold.asStateFlow()

    private val _selectedLibraryId = MutableStateFlow<Long?>(null)
    val selectedLibraryId: StateFlow<Long?> = _selectedLibraryId.asStateFlow()

    private val _availableLibraries = MutableStateFlow<List<com.universalmedialibrary.data.local.entity.Library>>(emptyList())
    val availableLibraries: StateFlow<List<com.universalmedialibrary.data.local.entity.Library>> = _availableLibraries.asStateFlow()
    
    fun scanForDuplicates() {
        viewModelScope.launch {
            try {
                _isScanning.value = true
                
                // Implemented: Allow user to select library or use first available
                val libraries = libraryDao.getAllLibraries().first()
                _availableLibraries.value = libraries
                
                if (libraries.isEmpty()) {
                    _rawDuplicateGroups.value = emptyList()
                    return@launch
                }
                
                val selectedLibrary = _selectedLibraryId.value ?: libraries.first().libraryId
                
                // Collect duplicate scan results
                duplicateDetectionService.scanLibraryForDuplicates(selectedLibrary)
                    .collect { result ->
                        when (result) {
                            is DuplicateScanResult.Complete -> {
                                _rawDuplicateGroups.value = result.groups
                            }
                            is DuplicateScanResult.Scanning -> {
                                // Could update progress UI here
                            }
                            is DuplicateScanResult.Error -> {
                                // Handle error
                                _rawDuplicateGroups.value = emptyList()
                            }
                        }
                    }
            } catch (e: Exception) {
                // Handle error
                _rawDuplicateGroups.value = emptyList()
            } finally {
                _isScanning.value = false
            }
        }
    }
    
    fun scanForSeries() {
        viewModelScope.launch {
            try {
                _isScanning.value = true
                
                // Get all media items
                val items = mediaItemDao.getAllMediaItems()
                
                // Find series
                val suggestions = seriesManagementService.autoDetectSeries(items)
                
                _seriesSuggestions.value = suggestions
            } catch (e: Exception) {
                // Handle error
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun stageDeleteMediaItem(item: MediaItem) {
        viewModelScope.launch {
            pendingDeletionCoordinator.stage(
                key = item.itemId,
                item = item,
                onCommit = {
                    deleteMediaItemNow(item.itemId.toString())
                }
            )
        }
    }

    fun undoPendingDuplicateDeletion(token: Long) {
        pendingDeletionCoordinator.undo(token)
    }

    fun commitPendingDuplicateDeletion(token: Long) {
        viewModelScope.launch {
            pendingDeletionCoordinator.commit(token)
        }
    }

    fun flushPendingDuplicateDeletion() {
        pendingDeletionCoordinator.flushPending()
    }
    
    fun deleteMediaItem(itemId: String) {
        viewModelScope.launch {
            deleteMediaItemNow(itemId)
        }
    }

    private suspend fun deleteMediaItemNow(itemId: String) {
        try {
            val item = mediaItemDao.getMediaItemById(itemId.toLong())
            if (item != null) {
                mediaItemDao.deleteMediaItem(item)

                // Refresh duplicates
                scanForDuplicates()
            }
        } catch (e: Exception) {
            // Handle error
        }
    }
    
    fun keepOneDeleteOthers(keepItemId: String, groupIndex: Int) {
        viewModelScope.launch {
            try {
                val group = duplicateGroups.value.getOrNull(groupIndex) ?: return@launch
                pendingDeletionCoordinator.flushPendingSuspend()
                
                group.items.forEach { item ->
                    if (item.itemId.toString() != keepItemId) {
                        mediaItemDao.deleteMediaItem(item)
                    }
                }
                
                // Refresh duplicates
                scanForDuplicates()
            } catch (e: Exception) {
                // Handle error
            }
        }
    }

    override fun onCleared() {
        flushPendingDuplicateDeletion()
        super.onCleared()
    }
    
    fun setThreshold(threshold: Float) {
        _duplicateThreshold.value = threshold
    }

    fun setSelectedLibrary(libraryId: Long) {
        _selectedLibraryId.value = libraryId
    }

    fun createSeries(suggestionIndex: Int) {
        viewModelScope.launch {
            try {
                val suggestion = _seriesSuggestions.value.getOrNull(suggestionIndex) 
                    ?: return@launch
                
                seriesManagementService.createSeries(
                    seriesName = suggestion.seriesName,
                    books = suggestion.books
                )
                
                // Refresh suggestions
                scanForSeries()
            } catch (e: Exception) {
                // Handle error
            }
        }
    }
}
