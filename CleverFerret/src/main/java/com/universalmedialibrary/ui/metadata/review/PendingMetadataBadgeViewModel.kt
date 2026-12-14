package com.universalmedialibrary.ui.metadata.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Lightweight ViewModel exposing the live count of pending staged metadata candidates
 * for navigation hubs that do not have their own dedicated ViewModel.
 */
@HiltViewModel
class PendingMetadataBadgeViewModel @Inject constructor(
    metadataStagingRepository: MetadataStagingRepository
) : ViewModel() {

    val pendingCount: StateFlow<Int> = metadataStagingRepository
        .observePendingCandidateCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = 0
        )

    private companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
