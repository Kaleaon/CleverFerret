package com.universalmedialibrary.ui.podcast

import androidx.lifecycle.ViewModel
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import com.universalmedialibrary.services.podcast.AdvancedPodcastPlayerService
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastEpisode
import com.universalmedialibrary.services.podcast.PodcastPlaybackController
import com.universalmedialibrary.services.podcast.PodcastPlaybackControllerState
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

@HiltViewModel
class PodcastPlayerViewModel private constructor(
    private val playbackController: PodcastPlaybackController,
    private val ownedControllerScope: CoroutineScope?
) : ViewModel() {

    @Inject
    constructor(
        playbackController: PodcastPlaybackController
    ) : this(
        playbackController = playbackController,
        ownedControllerScope = null
    )

    internal constructor(
        repository: PodcastRepository,
        audioPlaybackManager: AudioPlaybackManager,
        downloadManager: PodcastDownloadManager,
        preferencesStore: AudioPlaybackPreferencesStore? = null,
        advancedPlayerService: AdvancedPodcastPlayerService? = null
    ) : this(
        controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        repository = repository,
        audioPlaybackManager = audioPlaybackManager,
        downloadManager = downloadManager,
        preferencesStore = preferencesStore,
        advancedPlayerService = advancedPlayerService
    )

    private constructor(
        controllerScope: CoroutineScope,
        repository: PodcastRepository,
        audioPlaybackManager: AudioPlaybackManager,
        downloadManager: PodcastDownloadManager,
        preferencesStore: AudioPlaybackPreferencesStore?,
        advancedPlayerService: AdvancedPodcastPlayerService?
    ) : this(
        playbackController = PodcastPlaybackController(
            repository = repository,
            audioPlaybackManager = audioPlaybackManager,
            downloadManager = downloadManager,
            preferencesStore = preferencesStore,
            advancedPlayerService = advancedPlayerService,
            config = PodcastPlaybackController.PlaybackControllerConfig(
                scope = controllerScope,
                positionPollIntervalMs = PodcastPlaybackController.DISABLE_POSITION_POLLING_MS
            )
        ),
        ownedControllerScope = controllerScope
    )

    companion object {
        const val DEFAULT_FORWARD_SKIP_SEC = PodcastPlaybackController.DEFAULT_FORWARD_SKIP_SEC
        const val DEFAULT_BACKWARD_SKIP_SEC = PodcastPlaybackController.DEFAULT_BACKWARD_SKIP_SEC

        fun calculateStartPositionMs(
            episode: PodcastEpisode,
            skipIntroSec: Int,
            currentUiPositionMs: Long
        ): Long = PodcastPlaybackController.calculateStartPositionMs(
            episode = episode,
            skipIntroSec = skipIntroSec,
            currentUiPositionMs = currentUiPositionMs
        )

        fun shouldTriggerOutroSkip(
            currentPositionMs: Long,
            durationMs: Long,
            skipIntroSec: Int,
            skipOutroSec: Int
        ): Boolean = PodcastPlaybackController.shouldTriggerOutroSkip(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            skipIntroSec = skipIntroSec,
            skipOutroSec = skipOutroSec
        )
    }

    val uiState: StateFlow<PodcastPlayerUiState> = DerivedStateFlow(playbackController.state) { state ->
        state.toUiState()
    }

    val playbackState: StateFlow<AudioPlaybackManager.AudioState> = playbackController.playbackState

    override fun onCleared() {
        super.onCleared()
        ownedControllerScope?.cancel()
    }

    fun loadEpisode(episodeId: Long) = playbackController.loadEpisode(episodeId)

    fun play() = playbackController.play()

    fun refreshPlaybackPosition() = playbackController.refreshPlaybackPosition()

    fun pause() = playbackController.pause()

    fun seekTo(position: Long) = playbackController.seekTo(position)

    fun skipForward() = playbackController.skipForward()

    fun skipBackward() = playbackController.skipBackward()

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun markAsPlayed() = playbackController.markAsPlayed()

    fun toggleFavorite() = playbackController.toggleFavorite()
}

private fun PodcastPlaybackControllerState.toUiState(): PodcastPlayerUiState =
    PodcastPlayerUiState(
        episode = episode,
        podcast = podcast,
        isLoading = isLoading,
        isPlaying = isPlaying,
        currentPosition = currentPosition,
        playbackSpeed = playbackSpeed,
        skipIntroSec = skipIntroSec,
        skipOutroSec = skipOutroSec,
        error = error,
        skipForwardIntervalSec = skipForwardIntervalSec,
        skipBackwardIntervalSec = skipBackwardIntervalSec
    )

private class DerivedStateFlow<T, R>(
    private val source: StateFlow<T>,
    private val transform: (T) -> R
) : StateFlow<R> {
    override val replayCache: List<R>
        get() = listOf(value)

    override val value: R
        get() = transform(source.value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        source.map(transform).distinctUntilChanged().collect(collector)
        awaitCancellation()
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
