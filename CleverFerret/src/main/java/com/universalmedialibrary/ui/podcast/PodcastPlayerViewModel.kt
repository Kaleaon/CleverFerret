package com.universalmedialibrary.ui.podcast

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import com.universalmedialibrary.services.podcast.AdvancedPodcastPlayerService
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastEpisode
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PodcastPlayerViewModel @Inject constructor(
    private val repository: PodcastRepository,
    private val audioPlaybackManager: AudioPlaybackManager,
    private val downloadManager: PodcastDownloadManager,
    private val preferencesStore: AudioPlaybackPreferencesStore? = null,
    private val advancedPlayerService: AdvancedPodcastPlayerService? = null
) : ViewModel() {

    companion object {
        const val DEFAULT_FORWARD_SKIP_SEC = 30
        const val DEFAULT_BACKWARD_SKIP_SEC = 15
        private const val MILLIS_PER_SECOND = 1000L

        fun calculateStartPositionMs(
            episode: PodcastEpisode,
            skipIntroSec: Int,
            currentUiPositionMs: Long
        ): Long {
            val savedPositionMs = maxOf(episode.playPosition, currentUiPositionMs).coerceAtLeast(0L)
            if (savedPositionMs > 0L) {
                return if (episode.duration > 0L) {
                    savedPositionMs.coerceAtMost(episode.duration)
                } else {
                    savedPositionMs
                }
            }
            if (episode.played) {
                return 0L
            }
            val introSkipMs = PodcastShowSettings.normalizeSkipSeconds(skipIntroSec) * MILLIS_PER_SECOND
            return if (introSkipMs > 0L && episode.duration > introSkipMs) {
                introSkipMs
            } else {
                0L
            }
        }

        fun shouldTriggerOutroSkip(
            currentPositionMs: Long,
            durationMs: Long,
            skipIntroSec: Int,
            skipOutroSec: Int
        ): Boolean {
            val introMs = PodcastShowSettings.normalizeSkipSeconds(skipIntroSec) * MILLIS_PER_SECOND
            val outroMs = PodcastShowSettings.normalizeSkipSeconds(skipOutroSec) * MILLIS_PER_SECOND
            if (outroMs <= 0L || durationMs <= 0L || durationMs <= introMs + outroMs) {
                return false
            }
            val outroThresholdMs = durationMs - outroMs
            return currentPositionMs >= outroThresholdMs
        }
    }

    private val _uiState = MutableStateFlow(PodcastPlayerUiState())
    val uiState: StateFlow<PodcastPlayerUiState> = _uiState.asStateFlow()

    private var loadEpisodeJob: Job? = null
    private var loadPodcastJob: Job? = null
    private var positionUpdateJob: Job? = null
    private var preferencesJob: Job? = null
    private var outroHandledEpisodeId: Long? = null

    val playbackState = audioPlaybackManager.state

    init {
        // Track playback position updates
        positionUpdateJob = viewModelScope.launch {
            playbackState.collect { state ->
                if (state.isPlaying) {
                    val currentPos = audioPlaybackManager.exoPlayer.currentPosition
                    _uiState.value = _uiState.value.copy(
                        isPlaying = true,
                        currentPosition = currentPos
                    )
                    checkOutroSkip(currentPos, state.duration)
                } else {
                    _uiState.value = _uiState.value.copy(isPlaying = false)
                }
            }
        }

        // Track user preferences updates
        preferencesJob = viewModelScope.launch {
            preferencesStore?.preferences?.collect { prefs ->
                _uiState.value = _uiState.value.copy(
                    skipForwardIntervalSec = prefs.skipForwardIntervalSec,
                    skipBackwardIntervalSec = prefs.skipBackwardIntervalSec
                )
                advancedPlayerService?.setSkipIntervals(
                    prefs.skipForwardIntervalSec,
                    prefs.skipBackwardIntervalSec
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        positionUpdateJob?.cancel()
        loadEpisodeJob?.cancel()
        loadPodcastJob?.cancel()
        preferencesJob?.cancel()
    }

    fun loadEpisode(episodeId: Long) {
        loadEpisodeJob?.cancel()
        loadPodcastJob?.cancel()
        outroHandledEpisodeId = null
        loadEpisodeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            repository.getEpisodeById(episodeId)
                .catch { e ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = "Failed to load episode: ${e.message}"
                    )
                }
                .collect { episode ->
                    val previousEpisodeId = _uiState.value.episode?.id
                    val updatedPosition = if (episode != null && episode.id != previousEpisodeId) {
                        episode.playPosition
                    } else {
                        _uiState.value.currentPosition
                    }
                    _uiState.value = _uiState.value.copy(
                        episode = episode,
                        currentPosition = updatedPosition,
                        isLoading = false
                    )
                    if (episode != null && _uiState.value.podcast?.id != episode.podcastId) {
                        observeParentPodcast(episode.podcastId)
                    }
                }
        }
    }

    private fun observeParentPodcast(podcastId: Long) {
        loadPodcastJob?.cancel()
        loadPodcastJob = viewModelScope.launch {
            repository.getPodcastById(podcastId)
                .catch { /* Keep defaults if parent podcast cannot be loaded */ }
                .collect { podcast ->
                    applyShowSettingsToState(podcast)
                }
        }
    }

    private fun applyShowSettingsToState(podcast: Podcast?) {
        val speed = PodcastShowSettings.normalizePlaybackSpeed(
            podcast?.playbackSpeed ?: PodcastShowSettings.DEFAULT_PLAYBACK_SPEED
        )
        val skipIntro = PodcastShowSettings.normalizeSkipSeconds(
            podcast?.skipIntro ?: PodcastShowSettings.DEFAULT_SKIP_SECONDS
        )
        val skipOutro = PodcastShowSettings.normalizeSkipSeconds(
            podcast?.skipOutro ?: PodcastShowSettings.DEFAULT_SKIP_SECONDS
        )
        _uiState.value = _uiState.value.copy(
            podcast = podcast,
            playbackSpeed = speed,
            skipIntroSec = skipIntro,
            skipOutroSec = skipOutro
        )
    }

    fun play() {
        val episode = _uiState.value.episode ?: return
        viewModelScope.launch {
            val podcast = _uiState.value.podcast
                ?: repository.getPodcastById(episode.podcastId).firstOrNull()
            if (podcast != null && _uiState.value.podcast != podcast) {
                applyShowSettingsToState(podcast)
            }

            val playbackSpeed = PodcastShowSettings.normalizePlaybackSpeed(
                podcast?.playbackSpeed ?: _uiState.value.playbackSpeed
            )
            val skipIntroSec = PodcastShowSettings.normalizeSkipSeconds(
                podcast?.skipIntro ?: _uiState.value.skipIntroSec
            )
            val startPositionMs = calculateStartPositionMs(
                episode = episode,
                skipIntroSec = skipIntroSec,
                currentUiPositionMs = _uiState.value.currentPosition
            )

            var localPathToUse = episode.localFilePath
            if (episode.downloaded && !localPathToUse.isNullOrBlank()) {
                val isValid = downloadManager.verifyEpisodeChecksum(episode.id)
                if (!isValid) {
                    localPathToUse = null
                }
            }

            val uri = Uri.parse(localPathToUse ?: episode.audioUrl)

            // Create metadata for the player
            val metadata = MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(episode.description ?: "Podcast Episode")
                .build()

            outroHandledEpisodeId = null

            // Load and play with show playback speed and intro skip / resume position
            audioPlaybackManager.loadSingle(uri, metadata, playWhenReady = true)
            audioPlaybackManager.setPlaybackSpeed(playbackSpeed)
            advancedPlayerService?.setPlaybackSpeed(playbackSpeed)
            if (startPositionMs > 0L) {
                audioPlaybackManager.exoPlayer.seekTo(startPositionMs)
            }

            _uiState.value = _uiState.value.copy(
                isPlaying = true,
                currentPosition = startPositionMs,
                playbackSpeed = playbackSpeed
            )

            // Update play position in database
            repository.updatePlayPosition(episode.id, startPositionMs)
        }
    }

    fun refreshPlaybackPosition() {
        if (!_uiState.value.isPlaying) return
        val currentPos = audioPlaybackManager.exoPlayer.currentPosition
        _uiState.value = _uiState.value.copy(currentPosition = currentPos)
        checkOutroSkip(currentPos, playbackState.value.duration)
    }

    private fun checkOutroSkip(currentPositionMs: Long, playerDurationMs: Long) {
        val state = _uiState.value
        val episode = state.episode ?: return
        if (outroHandledEpisodeId == episode.id) return

        val effectiveDurationMs = if (playerDurationMs > 0L) playerDurationMs else episode.duration
        val shouldSkipOutro = shouldTriggerOutroSkip(
            currentPositionMs = currentPositionMs,
            durationMs = effectiveDurationMs,
            skipIntroSec = state.skipIntroSec,
            skipOutroSec = state.skipOutroSec
        )
        if (!shouldSkipOutro) return

        outroHandledEpisodeId = episode.id
        audioPlaybackManager.exoPlayer.pause()
        _uiState.value = _uiState.value.copy(isPlaying = false)
        viewModelScope.launch {
            repository.markEpisodeAsPlayed(episode.id)
            repository.updatePlayPosition(episode.id, effectiveDurationMs)
        }
    }

    fun pause() {
        audioPlaybackManager.exoPlayer.pause()
        _uiState.value = _uiState.value.copy(isPlaying = false)

        // Save current position
        _uiState.value.episode?.let { episode ->
            viewModelScope.launch {
                repository.updatePlayPosition(episode.id, audioPlaybackManager.exoPlayer.currentPosition)
            }
        }
    }

    fun seekTo(position: Long) {
        audioPlaybackManager.exoPlayer.seekTo(position)
        _uiState.value = _uiState.value.copy(currentPosition = position)

        // Save position to database
        _uiState.value.episode?.let { episode ->
            viewModelScope.launch {
                repository.updatePlayPosition(episode.id, position)
            }
        }
        if (_uiState.value.isPlaying) {
            checkOutroSkip(position, playbackState.value.duration)
        }
    }

    fun skipForward() {
        val intervalSec = _uiState.value.skipForwardIntervalSec
        val intervalMs = intervalSec * MILLIS_PER_SECOND
        val episodeDuration = _uiState.value.episode?.duration
        val targetPosition = _uiState.value.currentPosition + intervalMs
        val newPosition = if (episodeDuration != null && episodeDuration > 0L) {
            targetPosition.coerceAtMost(episodeDuration)
        } else {
            targetPosition
        }
        seekTo(newPosition)
        advancedPlayerService?.skipForward(intervalSec)
    }

    fun skipBackward() {
        val intervalSec = _uiState.value.skipBackwardIntervalSec
        val intervalMs = intervalSec * MILLIS_PER_SECOND
        val targetPosition = _uiState.value.currentPosition - intervalMs
        val newPosition = targetPosition.coerceAtLeast(0L)
        seekTo(newPosition)
        advancedPlayerService?.skipBackward(intervalSec)
    }

    fun togglePlayPause() {
        if (_uiState.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun markAsPlayed() {
        viewModelScope.launch {
            _uiState.value.episode?.let { episode ->
                repository.markEpisodeAsPlayed(episode.id)
            }
        }
    }

    fun toggleFavorite() {
        viewModelScope.launch {
            _uiState.value.episode?.let { episode ->
                repository.toggleEpisodeFavorite(episode.id, !episode.favorite)
            }
        }
    }
}

data class PodcastPlayerUiState(
    val episode: PodcastEpisode? = null,
    val podcast: Podcast? = null,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPosition: Long = 0,
    val playbackSpeed: Float = PodcastShowSettings.DEFAULT_PLAYBACK_SPEED,
    val skipIntroSec: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val skipOutroSec: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val error: String? = null,
    val skipForwardIntervalSec: Int = PodcastPlayerViewModel.DEFAULT_FORWARD_SKIP_SEC,
    val skipBackwardIntervalSec: Int = PodcastPlayerViewModel.DEFAULT_BACKWARD_SKIP_SEC
)
