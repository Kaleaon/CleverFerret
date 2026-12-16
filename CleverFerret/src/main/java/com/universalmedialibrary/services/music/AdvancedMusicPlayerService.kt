package com.universalmedialibrary.services.music

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.universalmedialibrary.api.MediaCommandAPI
import com.universalmedialibrary.core.FeatureFlags
import com.universalmedialibrary.data.local.entity.MediaItem as LocalMediaItem
import com.universalmedialibrary.data.preferences.AudioQueuePreferencesStore
import com.universalmedialibrary.data.preferences.PersistedQueueItem
import com.universalmedialibrary.data.preferences.PersistedQueueSnapshot
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.MediaController
import com.universalmedialibrary.services.media.MediaServiceType
import com.universalmedialibrary.services.artwork.ArtworkLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Advanced Music Player Service with ExoPlayer integration
 *
 * Features:
 * - High-quality audio playback with ExoPlayer
 * - Queue management and shuffle/repeat modes
 * - Crossfade and gapless playback support
 * - Equalizer and audio effects integration
 * - Smart playlist generation
 * - Background playback with media session
 */
@Singleton
class AdvancedMusicPlayerService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exoPlayerService: ExoPlayerService,
    private val musicMetadataService: MusicMetadataService,
    private val mediaController: MediaController,
    private val artworkLoader: ArtworkLoader,
    private val audioEffectsService: AudioEffectsService,
    private val replayGainService: ReplayGainService,
    private val audioProfileService: AudioProfileService,
    private val mediaRepository: com.universalmedialibrary.data.repository.MediaRepository,
    private val audioEffectsController: AudioEffectsController,
    private val scrobbleManager: LastFmScrobbleManager,
    private val queueStore: AudioQueuePreferencesStore,
) : MediaCommandAPI {

    companion object {
        fun calculatePlayNextIndex(queueSize: Int, currentIndex: Int): Int {
            if (queueSize <= 0) return 0
            val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
            return (safeCurrent + 1).coerceAtMost(queueSize)
        }
    }

    private val _playbackState = MutableStateFlow(AdvancedPlaybackState())
    val playbackState: StateFlow<AdvancedPlaybackState> = _playbackState.asStateFlow()

    private val _currentTrack = MutableStateFlow<TrackInfo?>(null)
    val currentTrack: StateFlow<TrackInfo?> = _currentTrack.asStateFlow()

    private val _queue = MutableStateFlow<List<TrackInfo>>(emptyList())
    val queue: StateFlow<List<TrackInfo>> = _queue.asStateFlow()

    private val _playlistMode = MutableStateFlow(PlaylistMode.NORMAL)
    val playlistMode: StateFlow<PlaylistMode> = _playlistMode.asStateFlow()

    private var currentQueueIndex = 0
    private var originalQueue: List<TrackInfo> = emptyList()
    private var needsPlayerSync = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        audioEffectsController.loadPreferences()
        scrobbleManager.initialize()
        audioProfileService.initialize()
        serviceScope.launch {
            restorePersistedQueue()
        }
    }

    /**
     * Load and play a single track
     */
    suspend fun playTrack(mediaItem: LocalMediaItem) {
        if (!FeatureFlags.ENABLE_EXOPLAYER) {
            updatePlaybackState(error = "Advanced music player is disabled")
            return
        }

        try {
            // Ensure ExoPlayer is initialized
            exoPlayerService.initialize()
            
            updatePlaybackState(isLoading = true)

            // Create track info with metadata enhancement
            val trackInfo = createTrackInfo(mediaItem)

            // Set single track queue
            _queue.value = listOf(trackInfo)
            originalQueue = listOf(trackInfo)
            _currentTrack.value = trackInfo
            currentQueueIndex = 0
            needsPlayerSync = false
            persistQueueSnapshot()

            // Load artwork from media file
            val artwork = artworkLoader.loadArtwork(
                mediaItem = mediaItem,
                maxWidth = 512,
                maxHeight = 512
            )
            
            // Use the MediaSession-integrated method
            exoPlayerService.loadMediaWithSession(
                mediaPath = mediaItem.filePath,
                title = trackInfo.title,
                artist = trackInfo.artist,
                album = trackInfo.album,
                artwork = artwork,
                serviceType = MediaServiceType.MUSIC
            )

            exoPlayerService.play()
            initializeAudioEffects()
            updatePlaybackState(isPlaying = true, isLoading = false)
        } catch (e: Exception) {
            updatePlaybackState(error = "Error playing track: ${e.message}")
        }
    }

    /**
     * Load and play a single track from URI with metadata
     */
    suspend fun playTrackFromUri(
        uri: String,
        title: String,
        artist: String? = null,
        album: String? = null,
        duration: Long = 0L,
        albumArtUrl: String? = null
    ) {
        if (!FeatureFlags.ENABLE_EXOPLAYER) {
            updatePlaybackState(error = "Advanced music player is disabled")
            return
        }

        try {
            // Ensure ExoPlayer is initialized
            exoPlayerService.initialize()
            
            updatePlaybackState(isLoading = true)

            // Create track info
            val trackInfo = TrackInfo(
                id = uri.hashCode().toString(),
                title = title,
                artist = artist,
                album = album,
                duration = duration,
                filePath = uri,
                albumArtUrl = albumArtUrl,
                queuePosition = 0
            )

            // Set single track queue
            _queue.value = listOf(trackInfo)
            originalQueue = listOf(trackInfo)
            _currentTrack.value = trackInfo
            currentQueueIndex = 0
            needsPlayerSync = false
            persistQueueSnapshot()

            // Use the MediaSession-integrated method
            exoPlayerService.loadMediaWithSession(
                mediaPath = uri,
                title = title,
                artist = artist,
                album = album,
                artwork = null,
                serviceType = MediaServiceType.MUSIC
            )

            exoPlayerService.play()
            initializeAudioEffects()
            updatePlaybackState(isPlaying = true, isLoading = false)
        } catch (e: Exception) {
            updatePlaybackState(error = "Error playing track: ${e.message}")
        }
    }

    /**
     * Load and play a queue of tracks
     */
    suspend fun playQueue(mediaItems: List<LocalMediaItem>, startIndex: Int = 0) {
        if (!FeatureFlags.ENABLE_EXOPLAYER) {
            updatePlaybackState(error = "Advanced music player is disabled")
            return
        }

        try {
            // Ensure ExoPlayer is initialized
            exoPlayerService.initialize()
            
            updatePlaybackState(isLoading = true)

            // Create track infos with metadata enhancement
            val trackInfos = mediaItems.mapIndexed { index, item ->
                createTrackInfo(item, index)
            }

            _queue.value = trackInfos
            originalQueue = trackInfos
            currentQueueIndex = startIndex.coerceIn(0, trackInfos.size - 1)
            _currentTrack.value = trackInfos.getOrNull(currentQueueIndex)
            needsPlayerSync = false
            persistQueueSnapshot()

            // Prepare ExoPlayer with queue
            val exoMediaItems = trackInfos.map { MediaItem.fromUri(it.filePath) }
            if (exoPlayerService.preparePlaylist(exoMediaItems, currentQueueIndex)) {
                exoPlayerService.play()
                updatePlaybackState(isPlaying = true, isLoading = false)
            } else {
                updatePlaybackState(error = "Failed to load queue")
            }
        } catch (e: Exception) {
            updatePlaybackState(error = "Error playing queue: ${e.message}")
        }
    }

    /**
     * Play/pause toggle
     */
    override fun togglePlayPause() {
        if (_playbackState.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    /**
     * Start playback
     */
    override fun play() {
        val currentQueue = _queue.value
        if (needsPlayerSync && currentQueue.isNotEmpty()) {
            val safeIndex = currentQueueIndex.coerceIn(0, currentQueue.lastIndex)
            val exoMediaItems = currentQueue.map { MediaItem.fromUri(it.filePath) }
            exoPlayerService.preparePlaylist(exoMediaItems, safeIndex)
            needsPlayerSync = false
        }
        exoPlayerService.play()
        updatePlaybackState(isPlaying = true)
    }

    /**
     * Pause playback
     */
    override fun pause() {
        exoPlayerService.pause()
        updatePlaybackState(isPlaying = false)
    }

    /**
     * Stop playback and clear queue
     */
    override fun stop() {
        exoPlayerService.stop() // This will also stop MediaController
        _queue.value = emptyList()
        originalQueue = emptyList()
        _currentTrack.value = null
        currentQueueIndex = 0
        needsPlayerSync = false
        persistQueueSnapshot()
        updatePlaybackState(isPlaying = false)
    }

    /**
     * Add track to queue
     */
    override fun addToQueue(mediaId: String) {
        // Convert mediaId to Long and add to queue
        val mediaIdLong = mediaId.toLongOrNull() ?: return
        
        // Fetch MediaItem from repository and add to queue
        serviceScope.launch {
            try {
                val mediaItem = mediaRepository.getMediaItemById(mediaIdLong)
                if (mediaItem != null) {
                    // Convert to TrackInfo and add to queue
                    val trackInfo = TrackInfo(
                        id = mediaItem.id.toString(),
                        title = mediaItem.title,
                        artist = null,  // Would need metadata lookup
                        album = null,
                        duration = 0,
                        filePath = mediaItem.filePath,
                        albumArtUrl = null
                    )
                    val currentQueue = _queue.value.toMutableList()
                    currentQueue.add(trackInfo)
                    _queue.value = currentQueue
                    if (originalQueue.isNotEmpty()) {
                        originalQueue = originalQueue + trackInfo
                    }
                    needsPlayerSync = true
                    persistQueueSnapshot()
                    Log.d("AdvancedMusicPlayer", "Added item ${mediaItem.id} to queue. Queue size: ${currentQueue.size}")
                } else {
                    Log.w("AdvancedMusicPlayer", "Media item not found: $mediaIdLong")
                }
            } catch (e: Exception) {
                Log.e("AdvancedMusicPlayer", "Failed to add to queue: $mediaIdLong", e)
            }
        }
    }

    /**
     * Insert a media item to play immediately after the active track
     */
    fun playNext(mediaItem: LocalMediaItem) {
        playNext(createTrackInfo(mediaItem))
    }

    /**
     * Insert a track to play immediately after the active track
     */
    fun playNext(trackInfo: TrackInfo) {
        val currentQueue = _queue.value.toMutableList()
        val insertIndex = calculatePlayNextIndex(currentQueue.size, currentQueueIndex)
        currentQueue.add(insertIndex, trackInfo.copy(queuePosition = insertIndex))
        val reindexed = currentQueue.mapIndexed { idx, item -> item.copy(queuePosition = idx) }
        _queue.value = reindexed

        if (reindexed.size == 1) {
            currentQueueIndex = 0
            _currentTrack.value = reindexed.first()
        }
        originalQueue = if (originalQueue.isEmpty()) {
            reindexed
        } else {
            val origMutable = originalQueue.toMutableList()
            val origInsertIndex = calculatePlayNextIndex(origMutable.size, currentQueueIndex)
            origMutable.add(origInsertIndex, trackInfo)
            origMutable
        }
        needsPlayerSync = true
        persistQueueSnapshot()
    }

    /**
     * Remove track from queue
     */
    override fun removeFromQueue(index: Int) {
        val currentQueue = _queue.value.toMutableList()
        if (index < 0 || index >= currentQueue.size) return

        val removed = currentQueue.removeAt(index)
        val reindexed = currentQueue.mapIndexed { idx, item -> item.copy(queuePosition = idx) }
        _queue.value = reindexed
        originalQueue = originalQueue.filterNot { it.id == removed.id }

        if (reindexed.isEmpty()) {
            stop()
            return
        }
        if (index < currentQueueIndex) {
            currentQueueIndex--
        } else if (index == currentQueueIndex) {
            currentQueueIndex = currentQueueIndex.coerceIn(0, reindexed.lastIndex)
            _currentTrack.value = reindexed[currentQueueIndex]
        }
        needsPlayerSync = true
        persistQueueSnapshot()
    }

    /**
     * Move track in queue
     */
    override fun moveInQueue(from: Int, to: Int) {
        val currentQueue = _queue.value.toMutableList()
        val isValidMove = from != to && from in currentQueue.indices && to in currentQueue.indices
        if (!isValidMove) return

        val item = currentQueue.removeAt(from)
        currentQueue.add(to, item)
        val reindexed = currentQueue.mapIndexed { idx, track -> track.copy(queuePosition = idx) }
        _queue.value = reindexed

        currentQueueIndex = when {
            from == currentQueueIndex -> to
            from < currentQueueIndex && to >= currentQueueIndex -> currentQueueIndex - 1
            from > currentQueueIndex && to <= currentQueueIndex -> currentQueueIndex + 1
            else -> currentQueueIndex
        }
        if (_playlistMode.value != PlaylistMode.SHUFFLE) {
            originalQueue = reindexed
        }
        needsPlayerSync = true
        persistQueueSnapshot()
    }

    /**
     * Skip to specific position in queue
     */
    override fun skipToQueuePosition(index: Int) {
        val currentQueue = _queue.value
        if (index < 0 || index >= currentQueue.size) return

        currentQueueIndex = index
        persistQueueSnapshot()
        playCurrentTrack()
    }

    /**
     * Seek relative to current position
     */
    override fun seekRelative(deltaMs: Long) {
        val currentPosition = getCurrentPosition()
        seekTo(currentPosition + deltaMs)
    }

    /**
     * Skip to next track
     */
    override fun skipNext() {
        val queue = _queue.value
        if (queue.isEmpty()) return

        when (_playlistMode.value) {
            PlaylistMode.REPEAT_ONE -> {
                // Restart current track
                seekTo(0)
                return
            }
            PlaylistMode.SHUFFLE -> {
                // Find next unplayed track or shuffle if all played
                skipToNextShuffled()
                return
            }
            else -> {
                // Normal or repeat all
                currentQueueIndex++
                if (currentQueueIndex >= queue.size) {
                    if (_playlistMode.value == PlaylistMode.REPEAT_ALL) {
                        currentQueueIndex = 0
                    } else {
                        // End of queue
                        stop()
                        return
                    }
                }
            }
        }

        playCurrentTrack()
    }

    /**
     * Skip to previous track
     */
    override fun skipPrevious() {
        val queue = _queue.value
        if (queue.isEmpty()) return

        // If more than 3 seconds played, restart current track
        if (getCurrentPosition() > 3000) {
            seekTo(0)
            return
        }

        when (_playlistMode.value) {
            PlaylistMode.SHUFFLE -> {
                skipToPreviousShuffled()
                return
            }
            else -> {
                currentQueueIndex--
                if (currentQueueIndex < 0) {
                    if (_playlistMode.value == PlaylistMode.REPEAT_ALL) {
                        currentQueueIndex = queue.size - 1
                    } else {
                        currentQueueIndex = 0
                        seekTo(0)
                        return
                    }
                }
            }
        }

        playCurrentTrack()
    }

    /**
     * Seek to position in milliseconds
     */
    override fun seekTo(positionMs: Long) {
        exoPlayerService.seekTo(positionMs)
    }

    /**
     * Get current playback position
     */
    fun getCurrentPosition(): Long {
        return exoPlayerService.getCurrentPosition()
    }

    /**
     * Get current track duration
     */
    fun getDuration(): Long {
        return exoPlayerService.getDuration()
    }

    /**
     * Set playlist mode (normal, repeat all, repeat one, shuffle)
     */
    fun setPlaylistMode(mode: PlaylistMode) {
        _playlistMode.value = mode

        when (mode) {
            PlaylistMode.SHUFFLE -> {
                if (_queue.value != originalQueue) {
                    shuffleQueue()
                }
            }
            else -> {
                if (_queue.value != originalQueue) {
                    // Restore original order
                    val currentTrack = _currentTrack.value
                    _queue.value = originalQueue
                    currentQueueIndex = originalQueue.indexOfFirst { it.id == currentTrack?.id }
                        .coerceAtLeast(0)
                }
            }
        }
    }

    /**
     * Add track to current queue
     */
    fun addToQueue(mediaItem: LocalMediaItem) {
        val trackInfo = createTrackInfo(mediaItem, _queue.value.size)
        val currentQueue = _queue.value.toMutableList()
        currentQueue.add(trackInfo)
        _queue.value = currentQueue

        if (originalQueue.isNotEmpty()) {
            originalQueue = originalQueue + trackInfo
        }
        needsPlayerSync = true
        persistQueueSnapshot()
    }

    /**
     * Remove track from queue
     */
    fun removeFromQueue(trackId: String) {
        val removedIndex = _queue.value.indexOfFirst { it.id == trackId }
        if (removedIndex >= 0) {
            val wasCurrent = removedIndex == currentQueueIndex
            removeFromQueue(removedIndex)
            if (wasCurrent && _queue.value.isNotEmpty() && _playbackState.value.isPlaying) {
                playCurrentTrack()
            }
        }
    }

    /**
     * Clear the entire queue
     */
    override fun clearQueue() {
        stop()
    }

    private var crossfadeDurationMs: Int = 0
    private var gaplessEnabled: Boolean = true
    
    /**
     * Set crossfade duration
     * @param durationMs Duration in milliseconds (0 to disable, typically 1000-5000ms)
     */
    fun setCrossfadeDuration(durationMs: Int) {
        crossfadeDurationMs = durationMs.coerceIn(0, 10000)
        // Configure ExoPlayer for crossfade
        // Note: Full crossfade requires custom audio processing
        // This is a simplified approach using playback parameters
        if (crossfadeDurationMs > 0) {
            // Crossfade is typically handled by adjusting volume during transitions
            // For full implementation, would need AudioProcessor
        }
    }

    /**
     * Enable/disable gapless playback
     * Gapless playback removes silence between tracks for seamless album listening
     */
    fun setGaplessPlayback(enabled: Boolean) {
        gaplessEnabled = enabled
        // ExoPlayer supports gapless by default for most formats
        // We can enhance it by skipping silence at track boundaries
        exoPlayerService.setSkipSilence(enabled)
    }




    private fun playCurrentTrack() {
        val queue = _queue.value
        val currentTrack = queue.getOrNull(currentQueueIndex)

        if (currentTrack != null) {
            _currentTrack.value = currentTrack
            applyReplayGain(currentTrack)
            scrobbleManager.startScrobbling(currentTrack)
            if (needsPlayerSync) {
                val exoMediaItems = queue.map { MediaItem.fromUri(it.filePath) }
                exoPlayerService.preparePlaylist(exoMediaItems, currentQueueIndex)
                needsPlayerSync = false
            } else {
                exoPlayerService.seekToMediaItem(currentQueueIndex)
            }
            persistQueueSnapshot()
            if (!_playbackState.value.isPlaying) {
                play()
            }
        }
    }

    private suspend fun restorePersistedQueue() {
        val snapshot = queueStore.loadMusicServiceQueue()
        val filtered = AudioQueuePreferencesStore.filterValidItemsAndRemapIndex(snapshot)
        if (filtered.items.isEmpty() || _queue.value.isNotEmpty()) return

        val restoredTracks = filtered.items.mapIndexed { index, item ->
            TrackInfo(
                id = item.id.ifBlank { item.uri.hashCode().toString() },
                title = item.title,
                artist = item.artist,
                album = item.album,
                duration = item.durationMs,
                filePath = item.uri,
                albumArtUrl = item.artworkUri,
                queuePosition = index
            )
        }
        val restoredIndex = filtered.activeIndex.coerceIn(0, restoredTracks.lastIndex)
        _queue.value = restoredTracks
        originalQueue = restoredTracks
        currentQueueIndex = restoredIndex
        _currentTrack.value = restoredTracks[restoredIndex]
        needsPlayerSync = true
    }

    private fun persistQueueSnapshot() {
        val items = _queue.value
        val snapshot = PersistedQueueSnapshot(
            items = items.map { track ->
                PersistedQueueItem(
                    id = track.id,
                    uri = track.filePath,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    artworkUri = track.albumArtUrl,
                    durationMs = track.duration
                )
            },
            activeIndex = if (items.isEmpty()) 0 else currentQueueIndex.coerceIn(0, items.lastIndex)
        )
        serviceScope.launch {
            queueStore.saveMusicServiceQueue(snapshot)
        }
    }
    
    /**
     * Apply ReplayGain volume adjustment for a track
     */
    private fun applyReplayGain(track: TrackInfo) {
        try {
            val currentVolume = exoPlayerService.getVolume()
            val adjustedVolume = replayGainService.applyReplayGain(
                currentVolume = currentVolume,
                trackGain = track.replayGainTrack,
                albumGain = track.replayGainAlbum
            )
            
            // Only adjust if different from current volume
            if (adjustedVolume != currentVolume) {
                exoPlayerService.setVolume(adjustedVolume)
            }
        } catch (e: Exception) {
            // ReplayGain application is non-critical, continue playback
            Log.w("AdvancedMusicPlayer", "Failed to apply ReplayGain", e)
        }
    }

    override fun shuffleQueue() {
        val currentTrack = _currentTrack.value
        val sourceQueue = if (originalQueue.isNotEmpty()) originalQueue else _queue.value
        val shuffledQueue = sourceQueue.shuffled()

        // Ensure current track is first in shuffled queue
        if (currentTrack != null) {
            val mutableQueue = shuffledQueue.toMutableList()
            mutableQueue.removeIf { it.id == currentTrack.id }
            mutableQueue.add(0, currentTrack)
            _queue.value = mutableQueue
            currentQueueIndex = 0
        } else {
            _queue.value = shuffledQueue
        }
        needsPlayerSync = true
        persistQueueSnapshot()
    }

    private fun skipToNextShuffled() {
        // Simple shuffle implementation - could be made more sophisticated
        val queue = _queue.value
        if (queue.size <= 1) return

        val remainingTracks = queue.drop(currentQueueIndex + 1)
        if (remainingTracks.isNotEmpty()) {
            currentQueueIndex++
        } else {
            // Reshuffle for repeat
            if (_playlistMode.value == PlaylistMode.REPEAT_ALL) {
                shuffleQueue()
                currentQueueIndex = 0
            } else {
                stop()
                return
            }
        }

        playCurrentTrack()
    }

    private fun skipToPreviousShuffled() {
        if (currentQueueIndex > 0) {
            currentQueueIndex--
            playCurrentTrack()
        }
    }

    private fun updatePlaybackState(
        isPlaying: Boolean = _playbackState.value.isPlaying,
        isLoading: Boolean = false,
        error: String? = null
    ) {
        _playbackState.value = AdvancedPlaybackState(
            isPlaying = isPlaying,
            isLoading = isLoading,
            error = error
        )
    }

    /**
     * Get the underlying ExoPlayer instance for advanced features (visualizer, effects, etc.)
     */
    fun getExoPlayer(): ExoPlayer? {
        return exoPlayerService.getPlayer()
    }

    /**
     * Release all resources
     */
    fun release() {
        exoPlayerService.release()
        _queue.value = emptyList()
        _currentTrack.value = null
        updatePlaybackState(isPlaying = false)
        // Cancel coroutine scope to prevent memory leaks
        scrobbleManager.release()
        serviceScope.cancel()
    }

    // ===== PLAYBACK MODES =====

    /**
     * Set shuffle mode
     */
    override fun setShuffleMode(mode: com.universalmedialibrary.api.ShuffleMode) {
        when (mode) {
            com.universalmedialibrary.api.ShuffleMode.OFF -> _playlistMode.value = PlaylistMode.NORMAL
            com.universalmedialibrary.api.ShuffleMode.ALL,
            com.universalmedialibrary.api.ShuffleMode.CATEGORIES -> _playlistMode.value = PlaylistMode.SHUFFLE
        }
    }

    /**
     * Set repeat mode
     */
    override fun setRepeatMode(mode: com.universalmedialibrary.api.RepeatMode) {
        _playlistMode.value = when (mode) {
            com.universalmedialibrary.api.RepeatMode.OFF -> PlaylistMode.NORMAL
            com.universalmedialibrary.api.RepeatMode.ALL,
            com.universalmedialibrary.api.RepeatMode.ADVANCE_LIST -> PlaylistMode.REPEAT_ALL
            com.universalmedialibrary.api.RepeatMode.ONE -> PlaylistMode.REPEAT_ONE
        }
    }

    /**
     * Toggle shuffle mode
     */
    override fun toggleShuffle() {
        _playlistMode.value = if (_playlistMode.value == PlaylistMode.SHUFFLE) {
            PlaylistMode.NORMAL
        } else {
            PlaylistMode.SHUFFLE
        }
    }

    /**
     * Toggle repeat mode
     */
    override fun toggleRepeat() {
        _playlistMode.value = when (_playlistMode.value) {
            PlaylistMode.NORMAL -> PlaylistMode.REPEAT_ALL
            PlaylistMode.REPEAT_ALL -> PlaylistMode.REPEAT_ONE
            PlaylistMode.REPEAT_ONE -> PlaylistMode.NORMAL
            PlaylistMode.SHUFFLE -> PlaylistMode.REPEAT_ALL
        }
    }

    // ===== VOLUME & SPEED =====

    /**
     * Set volume level
     */
    override fun setVolume(volume: Float) {
        exoPlayerService.setVolume(volume.coerceIn(0f, 1f))
    }

    /**
     * Adjust volume by delta
     */
    override fun adjustVolume(delta: Float) {
        // Get current volume from ExoPlayer and adjust
        val currentVolume = exoPlayerService.getVolume()
        setVolume((currentVolume + delta).coerceIn(0f, 1f))
    }

    /**
     * Set playback speed
     */
    override fun setPlaybackSpeed(speed: Float) {
        exoPlayerService.setPlaybackSpeed(speed.coerceIn(0.5f, 3.0f))
    }

    // ===== AUDIO EFFECTS =====

    /**
     * Initialize audio effects for current playback
     */
    private fun initializeAudioEffects() {
        val audioSessionId = exoPlayerService.getAudioSessionId()
        if (audioSessionId != 0) {
            audioEffectsService.initialize(audioSessionId)
            audioEffectsController.applyStored()
        }
    }

    /**
     * Set equalizer preset
     */
    override fun setEqualizerPreset(presetId: Int) {
        audioEffectsController.setEqualizerPreset(presetId)
    }

    /**
     * Enable/disable reverb effect
     */
    override fun enableReverb(enabled: Boolean) {
        audioEffectsController.enableReverb(enabled)
    }

    fun setReverbPreset(preset: ReverbPreset) {
        audioEffectsController.setReverbPreset(preset)
    }

    /**
     * Set bass boost strength (0-1000)
     */
    override fun setBassBoost(strength: Int) {
        audioEffectsController.setBassBoost(strength)
    }

    /**
     * Enable/disable voice boost and configure target gain in millibels (0-1500)
     */
    fun setVoiceBoost(enabled: Boolean, gainMb: Int) {
        audioEffectsController.setVoiceBoost(enabled, gainMb)
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        audioEffectsController.setReplayGainEnabled(enabled, currentTrack.value, ::applyReplayGain)
    }

    fun setReplayGainPreamp(preampDb: Int) {
        audioEffectsController.setReplayGainPreamp(preampDb, currentTrack.value, ::applyReplayGain)
    }

    fun getAudioEffectsSnapshot(): AudioEffectsSnapshot = audioEffectsController.snapshot()

    /**
     * Get ExoPlayerService instance for visualizer attachment
     */
    fun getExoPlayerService(): ExoPlayerService = exoPlayerService
    
    /**
     * Get Last.fm scrobbler service
     */
    fun getLastFmScrobbler(): LastFmScrobblerService = scrobbleManager.underlying()
    
    /**
     * Get audio profile service
     */
    fun getAudioProfileService(): AudioProfileService = audioProfileService
}

