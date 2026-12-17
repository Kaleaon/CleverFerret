package com.universalmedialibrary.ui.podcast

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastEpisode
import com.universalmedialibrary.services.podcast.PodcastPlaybackController
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PodcastDetailViewModel private constructor(
    private val repository: PodcastRepository,
    private val downloadManager: PodcastDownloadManager,
    savedStateHandle: SavedStateHandle,
    private val playbackController: PodcastPlaybackController?
) : ViewModel() {

    @Inject
    constructor(
        repository: PodcastRepository,
        downloadManager: PodcastDownloadManager,
        playbackController: PodcastPlaybackController,
        savedStateHandle: SavedStateHandle
    ) : this(repository, downloadManager, savedStateHandle, playbackController)

    internal constructor(
        repository: PodcastRepository,
        downloadManager: PodcastDownloadManager,
        savedStateHandle: SavedStateHandle
    ) : this(repository, downloadManager, savedStateHandle, null)

    private val podcastId: Long = savedStateHandle.get<Any>("podcastId")?.toString()?.toLongOrNull() ?: -1L

    private val _uiState = MutableStateFlow(PodcastDetailUiState())
    val uiState: StateFlow<PodcastDetailUiState> = _uiState.asStateFlow()

    init {
        if (podcastId != -1L) {
            loadPodcast()
            loadEpisodes()
        } else {
            _uiState.value = _uiState.value.copy(error = "Invalid Podcast ID")
        }
    }

    private fun loadPodcast() {
        viewModelScope.launch {
            repository.getPodcastById(podcastId)
                .catch { e ->
                    _uiState.value = _uiState.value.copy(error = "Failed to load podcast: ${e.message}")
                }
                .collect { podcast ->
                    _uiState.value = _uiState.value.copy(podcast = podcast)
                }
        }
    }

    private fun loadEpisodes() {
        viewModelScope.launch {
            repository.getEpisodesByPodcast(podcastId)
                .catch { e ->
                     _uiState.value = _uiState.value.copy(error = "Failed to load episodes: ${e.message}")
                }
                .collect { episodes ->
                    _uiState.value = _uiState.value.copy(episodes = episodes)
                }
        }
    }
    
    fun refreshPodcast() {
        viewModelScope.launch {
             _uiState.value = _uiState.value.copy(isLoading = true)
             // We don't check result here for now as flow updates will handle UI
            repository.refreshPodcast(podcastId)
             _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    fun playEpisode(episode: PodcastEpisode) {
        playbackController?.playEpisode(episode.id)
    }

    fun downloadEpisode(episode: PodcastEpisode) {
        val audioUrl = episode.audioUrl
        if (audioUrl.isBlank()) {
            _uiState.value = _uiState.value.copy(error = "Episode audio URL is missing")
            return
        }

        val podcastTitle = _uiState.value.podcast?.title ?: "Unknown Podcast"
        downloadManager.downloadEpisode(
            episodeId = episode.id,
            audioUrl = audioUrl,
            episodeTitle = episode.title,
            podcastTitle = podcastTitle
        )
    }

    fun openSettingsSheet() {
        _uiState.value = _uiState.value.copy(
            showSettingsSheet = true,
            settingsError = null
        )
    }

    fun dismissSettingsSheet() {
        _uiState.value = _uiState.value.copy(
            showSettingsSheet = false,
            settingsError = null
        )
    }

    fun saveShowSettings(settings: PodcastShowSettings) {
        if (podcastId == -1L) {
            _uiState.value = _uiState.value.copy(settingsError = "Invalid Podcast ID")
            return
        }
        val validationError = settings.validationError()
        if (validationError != null) {
            _uiState.value = _uiState.value.copy(settingsError = validationError)
            return
        }
        viewModelScope.launch {
            runCatching {
                repository.updateShowSettings(podcastId, settings)
            }.onSuccess {
                _uiState.value = _uiState.value.copy(
                    showSettingsSheet = false,
                    settingsError = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    settingsError = "Failed to save settings: ${error.message}"
                )
            }
        }
    }
}

data class PodcastDetailUiState(
    val podcast: Podcast? = null,
    val episodes: List<PodcastEpisode> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val showSettingsSheet: Boolean = false,
    val settingsError: String? = null
)
