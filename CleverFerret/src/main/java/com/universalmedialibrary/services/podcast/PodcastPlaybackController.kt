package com.universalmedialibrary.services.podcast

import android.net.Uri
import androidx.media3.common.MediaMetadata
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Shared singleton controller owning podcast ExoPlayer playback, checksum-verified local file
 * resolution, per-show speed, intro/outro skip rules, and periodic position persistence.
 */
@Singleton
class PodcastPlaybackController internal constructor(
    private val repository: PodcastRepository,
    private val audioPlaybackManager: AudioPlaybackManager,
    private val downloadManager: PodcastDownloadManager,
    private val preferencesStore: AudioPlaybackPreferencesStore?,
    private val advancedPlayerService: AdvancedPodcastPlayerService?,
    config: PlaybackControllerConfig
) {

    private val scope: CoroutineScope = config.scope
    private val positionPollIntervalMs: Long = config.positionPollIntervalMs

    internal data class PlaybackControllerConfig(
        val scope: CoroutineScope,
        val positionPollIntervalMs: Long = DEFAULT_POSITION_POLL_INTERVAL_MS
    )

    @Inject
    constructor(
        repository: PodcastRepository,
        audioPlaybackManager: AudioPlaybackManager,
        downloadManager: PodcastDownloadManager,
        preferencesStore: AudioPlaybackPreferencesStore,
        advancedPlayerService: AdvancedPodcastPlayerService
    ) : this(
        repository = repository,
        audioPlaybackManager = audioPlaybackManager,
        downloadManager = downloadManager,
        preferencesStore = preferencesStore,
        advancedPlayerService = advancedPlayerService,
        config = PlaybackControllerConfig(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            positionPollIntervalMs = DEFAULT_POSITION_POLL_INTERVAL_MS
        )
    )

    companion object {
        const val DEFAULT_FORWARD_SKIP_SEC = 30
        const val DEFAULT_BACKWARD_SKIP_SEC = 15
        const val DEFAULT_POSITION_POLL_INTERVAL_MS = 1_000L
        const val POSITION_PERSIST_INTERVAL_MS = 5_000L
        const val DISABLE_POSITION_POLLING_MS = 0L
        private const val MILLIS_PER_SECOND = 1_000L

        fun calculateStartPositionMs(
            episode: PodcastEpisode,
            skipIntroSec: Int,
            currentUiPositionMs: Long
        ): Long {
            val savedPositionMs = maxOf(episode.playPosition, currentUiPositionMs).coerceAtLeast(0L)
            return when {
                savedPositionMs > 0L -> if (episode.duration > 0L) {
                    savedPositionMs.coerceAtMost(episode.duration)
                } else {
                    savedPositionMs
                }
                episode.played -> 0L
                else -> {
                    val introSkipMs =
                        PodcastShowSettings.normalizeSkipSeconds(skipIntroSec) * MILLIS_PER_SECOND
                    if (introSkipMs > 0L && episode.duration > introSkipMs) introSkipMs else 0L
                }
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

    private val _state = MutableStateFlow(PodcastPlaybackControllerState())
    val state: StateFlow<PodcastPlaybackControllerState> = _state.asStateFlow()

    val playbackState: StateFlow<AudioPlaybackManager.AudioState> = audioPlaybackManager.state

    private var activeEpisodeId: Long? = null
    private var loadedMediaEpisodeId: Long? = null
    private var outroHandledEpisodeId: Long? = null
    private var lastPersistedPositionMs: Long = -1L

    private var loadEpisodeJob: Job? = null
    private var loadPodcastJob: Job? = null
    private var playEpisodeJob: Job? = null
    private var positionPollingJob: Job? = null

    init {
        observeAudioPlaybackState()
        observePreferences()
    }

    private fun observeAudioPlaybackState() {
        scope.launch {
            audioPlaybackManager.state.collect { audioState ->
                if (audioState.isPlaying) {
                    val currentPos = audioPlaybackManager.exoPlayer.currentPosition
                    val effectiveDuration = resolveDurationMs(audioState.duration)
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        currentPosition = currentPos,
                        duration = effectiveDuration
                    )
                    startPositionPollingIfNeeded()
                    checkOutroSkip(currentPos, effectiveDuration)
                } else {
                    stopPositionPolling()
                    _state.value = _state.value.copy(isPlaying = false)
                }
            }
        }
    }

    private fun observePreferences() {
        scope.launch {
            preferencesStore?.preferences?.collect { prefs ->
                _state.value = _state.value.copy(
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

    fun loadEpisode(episodeId: Long) {
        val alreadyActive = activeEpisodeId == episodeId &&
            (_state.value.episode?.id == episodeId || playEpisodeJob?.isActive == true)
        if (alreadyActive) {
            return
        }

        activeEpisodeId = episodeId
        playEpisodeJob?.cancel()
        loadEpisodeJob?.cancel()
        loadPodcastJob?.cancel()
        outroHandledEpisodeId = null

        loadEpisodeJob = scope.launch {
            _state.value = _state.value.copy(isLoading = true, error = null)
            observeEpisodeFlow(episodeId)
        }
    }

    fun playEpisode(episodeId: Long) {
        if (activeEpisodeId == episodeId && loadedMediaEpisodeId == episodeId) {
            if (!_state.value.isPlaying) {
                play()
            }
            return
        }

        activeEpisodeId = episodeId
        playEpisodeJob?.cancel()
        loadEpisodeJob?.cancel()
        loadPodcastJob?.cancel()
        outroHandledEpisodeId = null

        playEpisodeJob = scope.launch {
            _state.value = _state.value.copy(isLoading = true, error = null)
            val episode = repository.getEpisodeById(episodeId)
                .catch { e ->
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = "Failed to load episode: ${e.message}"
                    )
                }
                .firstOrNull()

            if (episode == null) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = "Episode not found"
                )
                return@launch
            }

            val podcast = repository.getPodcastById(episode.podcastId)
                .catch { /* Fall back to default show settings */ }
                .firstOrNull()

            _state.value = _state.value.copy(
                episode = episode,
                currentPosition = episode.playPosition,
                duration = episode.duration,
                isLoading = false
            )
            applyShowSettingsToState(podcast)
            startPlaybackInternal(episode, podcast)

            loadEpisodeJob = scope.launch {
                observeEpisodeFlow(episodeId)
            }
        }
    }

    fun play() {
        val episode = _state.value.episode ?: return
        playEpisodeJob?.cancel()
        playEpisodeJob = scope.launch {
            val podcast = _state.value.podcast
                ?: repository.getPodcastById(episode.podcastId).firstOrNull()
            if (podcast != null && _state.value.podcast != podcast) {
                applyShowSettingsToState(podcast)
            }
            startPlaybackInternal(episode, podcast)
        }
    }

    fun pause() {
        stopPositionPolling()
        audioPlaybackManager.exoPlayer.pause()
        val currentPos = audioPlaybackManager.exoPlayer.currentPosition
        _state.value = _state.value.copy(isPlaying = false)

        _state.value.episode?.let { episode ->
            persistPositionAsync(episode.id, currentPos)
        }
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun seekTo(position: Long) {
        audioPlaybackManager.exoPlayer.seekTo(position)
        _state.value = _state.value.copy(currentPosition = position)

        _state.value.episode?.let { episode ->
            persistPositionAsync(episode.id, position)
        }
        if (_state.value.isPlaying) {
            checkOutroSkip(position, resolveDurationMs(playbackState.value.duration))
        }
    }

    fun skipForward() {
        val intervalSec = _state.value.skipForwardIntervalSec
        val intervalMs = intervalSec * MILLIS_PER_SECOND
        val episodeDuration = resolveDurationMs(playbackState.value.duration)
        val targetPosition = _state.value.currentPosition + intervalMs
        val newPosition = if (episodeDuration > 0L) {
            targetPosition.coerceAtMost(episodeDuration)
        } else {
            targetPosition
        }
        seekTo(newPosition)
        advancedPlayerService?.skipForward(intervalSec)
    }

    fun skipBackward() {
        val intervalSec = _state.value.skipBackwardIntervalSec
        val intervalMs = intervalSec * MILLIS_PER_SECOND
        val targetPosition = (_state.value.currentPosition - intervalMs).coerceAtLeast(0L)
        seekTo(targetPosition)
        advancedPlayerService?.skipBackward(intervalSec)
    }

    fun refreshPlaybackPosition() {
        if (!_state.value.isPlaying) return
        val currentPos = audioPlaybackManager.exoPlayer.currentPosition
        val effectiveDuration = resolveDurationMs(playbackState.value.duration)
        _state.value = _state.value.copy(
            currentPosition = currentPos,
            duration = effectiveDuration
        )
        checkOutroSkip(currentPos, effectiveDuration)
        persistPositionIfThresholdReached(currentPos)
    }

    fun markAsPlayed() {
        scope.launch {
            _state.value.episode?.let { episode ->
                repository.markEpisodeAsPlayed(episode.id)
            }
        }
    }

    fun toggleFavorite() {
        scope.launch {
            _state.value.episode?.let { episode ->
                repository.toggleEpisodeFavorite(episode.id, !episode.favorite)
            }
        }
    }

    private suspend fun observeEpisodeFlow(episodeId: Long) {
        repository.getEpisodeById(episodeId)
            .catch { e ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = "Failed to load episode: ${e.message}"
                )
            }
            .collect { episode ->
                val previousEpisodeId = _state.value.episode?.id
                val updatedPosition = if (episode != null && episode.id != previousEpisodeId) {
                    episode.playPosition
                } else {
                    _state.value.currentPosition
                }
                val updatedDuration = episode?.duration?.takeIf { it > 0L } ?: _state.value.duration
                _state.value = _state.value.copy(
                    episode = episode,
                    currentPosition = updatedPosition,
                    duration = updatedDuration,
                    isLoading = false
                )
                if (episode != null && _state.value.podcast?.id != episode.podcastId) {
                    observeParentPodcast(episode.podcastId)
                }
            }
    }

    private fun observeParentPodcast(podcastId: Long) {
        loadPodcastJob?.cancel()
        loadPodcastJob = scope.launch {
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
        val speedChanged = _state.value.playbackSpeed != speed
        _state.value = _state.value.copy(
            podcast = podcast,
            playbackSpeed = speed,
            skipIntroSec = skipIntro,
            skipOutroSec = skipOutro
        )
        val isPlayingCurrentShow = _state.value.isPlaying &&
            podcast != null &&
            _state.value.episode?.podcastId == podcast.id
        if (speedChanged && isPlayingCurrentShow) {
            audioPlaybackManager.setPlaybackSpeed(speed)
            advancedPlayerService?.setPlaybackSpeed(speed)
        }
    }

    private suspend fun startPlaybackInternal(episode: PodcastEpisode, podcast: Podcast?) {
        val playbackSpeed = PodcastShowSettings.normalizePlaybackSpeed(
            podcast?.playbackSpeed ?: _state.value.playbackSpeed
        )
        val skipIntroSec = PodcastShowSettings.normalizeSkipSeconds(
            podcast?.skipIntro ?: _state.value.skipIntroSec
        )
        val startPositionMs = calculateStartPositionMs(
            episode = episode,
            skipIntroSec = skipIntroSec,
            currentUiPositionMs = _state.value.currentPosition
        )

        val resolvedUri = resolvePlaybackUri(episode)
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(podcast?.title ?: episode.description ?: "Podcast Episode")
            .build()

        outroHandledEpisodeId = null
        loadedMediaEpisodeId = episode.id
        lastPersistedPositionMs = startPositionMs

        audioPlaybackManager.loadSingle(resolvedUri, metadata, playWhenReady = true)
        audioPlaybackManager.setPlaybackSpeed(playbackSpeed)
        advancedPlayerService?.setPlaybackSpeed(playbackSpeed)
        if (startPositionMs > 0L) {
            audioPlaybackManager.exoPlayer.seekTo(startPositionMs)
        }

        _state.value = _state.value.copy(
            isPlaying = true,
            currentPosition = startPositionMs,
            duration = resolveDurationMs(playbackState.value.duration),
            playbackSpeed = playbackSpeed,
            error = null
        )

        repository.updatePlayPosition(episode.id, startPositionMs)
        startPositionPollingIfNeeded()
    }

    private suspend fun resolvePlaybackUri(episode: PodcastEpisode): Uri {
        var localPathToUse = episode.localFilePath
        if (episode.downloaded && !localPathToUse.isNullOrBlank()) {
            val isValid = downloadManager.verifyEpisodeChecksum(episode.id)
            if (!isValid) {
                localPathToUse = null
            }
        }
        return Uri.parse(localPathToUse ?: episode.audioUrl)
    }

    private fun startPositionPollingIfNeeded() {
        if (positionPollIntervalMs <= DISABLE_POSITION_POLLING_MS) return
        if (positionPollingJob?.isActive == true) return
        positionPollingJob = scope.launch {
            while (isActive && _state.value.isPlaying) {
                delay(positionPollIntervalMs)
                refreshPlaybackPosition()
            }
        }
    }

    private fun stopPositionPolling() {
        positionPollingJob?.cancel()
        positionPollingJob = null
    }

    private fun persistPositionIfThresholdReached(currentPos: Long) {
        val episodeId = _state.value.episode?.id ?: return
        if (lastPersistedPositionMs < 0L ||
            abs(currentPos - lastPersistedPositionMs) >= POSITION_PERSIST_INTERVAL_MS
        ) {
            persistPositionAsync(episodeId, currentPos)
        }
    }

    private fun persistPositionAsync(episodeId: Long, positionMs: Long) {
        lastPersistedPositionMs = positionMs
        scope.launch {
            repository.updatePlayPosition(episodeId, positionMs)
        }
    }

    private fun checkOutroSkip(currentPositionMs: Long, effectiveDurationMs: Long) {
        val currentState = _state.value
        val episode = currentState.episode ?: return
        if (outroHandledEpisodeId == episode.id) return

        val shouldSkipOutro = shouldTriggerOutroSkip(
            currentPositionMs = currentPositionMs,
            durationMs = effectiveDurationMs,
            skipIntroSec = currentState.skipIntroSec,
            skipOutroSec = currentState.skipOutroSec
        )
        if (!shouldSkipOutro) return

        outroHandledEpisodeId = episode.id
        stopPositionPolling()
        audioPlaybackManager.exoPlayer.pause()
        _state.value = _state.value.copy(isPlaying = false)
        scope.launch {
            repository.markEpisodeAsPlayed(episode.id)
            repository.updatePlayPosition(episode.id, effectiveDurationMs)
        }
    }

    private fun resolveDurationMs(playerDurationMs: Long): Long {
        return if (playerDurationMs > 0L) {
            playerDurationMs
        } else {
            _state.value.episode?.duration ?: 0L
        }
    }
}

data class PodcastPlaybackControllerState(
    val episode: PodcastEpisode? = null,
    val podcast: Podcast? = null,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPosition: Long = 0L,
    val duration: Long = 0L,
    val playbackSpeed: Float = PodcastShowSettings.DEFAULT_PLAYBACK_SPEED,
    val skipIntroSec: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val skipOutroSec: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val error: String? = null,
    val skipForwardIntervalSec: Int = PodcastPlaybackController.DEFAULT_FORWARD_SKIP_SEC,
    val skipBackwardIntervalSec: Int = PodcastPlaybackController.DEFAULT_BACKWARD_SKIP_SEC
)
