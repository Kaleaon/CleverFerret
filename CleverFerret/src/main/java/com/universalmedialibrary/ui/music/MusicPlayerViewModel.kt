package com.universalmedialibrary.ui.music

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.AudiobookDao
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.PlaylistDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.Playlist
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.services.audiobook.AudioChapter
import com.universalmedialibrary.services.music.AdvancedMusicPlayerService
import com.universalmedialibrary.services.music.AudioEffectsService
import com.universalmedialibrary.services.music.EqualizerPreset
import com.universalmedialibrary.services.music.PlaylistMode
import com.universalmedialibrary.services.music.MusicMetadataService
import com.universalmedialibrary.services.music.TrackInfo
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.media.ShakeToExtendController
import com.universalmedialibrary.services.media.SleepTimerManager
import com.universalmedialibrary.services.metadata.EnhancedMetadataService
import com.universalmedialibrary.services.metadata.EnhancedTrackMetadata
import com.universalmedialibrary.utils.media.formatAsMediaTime
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * ViewModel for the advanced music player screen
 */
@HiltViewModel
@Suppress("LongParameterList")
class MusicPlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicPlayerService: AdvancedMusicPlayerService,
    private val musicMetadataService: MusicMetadataService,
    private val enhancedMetadataService: EnhancedMetadataService,
    private val exoPlayerService: ExoPlayerService,
    private val sleepTimerManager: SleepTimerManager,
    private val playlistDao: PlaylistDao,
    private val mediaRepository: MediaRepository,
    private val bookmarkDao: BookmarkDao,
    private val audiobookDao: AudiobookDao,
    private val audioPlaybackPreferencesStore: AudioPlaybackPreferencesStore,
    private val shakeToExtendController: ShakeToExtendController
) : ViewModel() {

    companion object {
        private const val FLOW_STOP_TIMEOUT_MS = 5000L
        private const val MILLIS_PER_SECOND = 1000L
    }

    val playbackState: StateFlow<com.universalmedialibrary.services.music.AdvancedPlaybackState> =
        musicPlayerService.playbackState

    val currentTrack: StateFlow<com.universalmedialibrary.services.music.TrackInfo?> =
        musicPlayerService.currentTrack

    val queue: StateFlow<List<com.universalmedialibrary.services.music.TrackInfo>> =
        musicPlayerService.queue

    val playlistMode: StateFlow<PlaylistMode> =
        musicPlayerService.playlistMode
    
    val sleepTimerState = sleepTimerManager.state
    
    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()
    
    private val _volume = MutableStateFlow(1.0f)
    val volume: StateFlow<Float> = _volume.asStateFlow()
    
    private val _equalizerPreset = MutableStateFlow(EqualizerPreset.FLAT.displayName)
    val equalizerPreset: StateFlow<String> = _equalizerPreset.asStateFlow()

    private val _voiceBoostEnabled = MutableStateFlow(false)
    val voiceBoostEnabled: StateFlow<Boolean> = _voiceBoostEnabled.asStateFlow()

    private val _voiceBoostGainMb = MutableStateFlow(AudioEffectsService.DEFAULT_VOICE_BOOST_GAIN_MB)
    val voiceBoostGainMb: StateFlow<Int> = _voiceBoostGainMb.asStateFlow()
    
    private val _isFavorite = MutableStateFlow(false)
    val isFavorite: StateFlow<Boolean> = _isFavorite.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    private val _chapters = MutableStateFlow<List<AudioChapter>>(emptyList())
    val chapters: StateFlow<List<AudioChapter>> = _chapters.asStateFlow()

    private val _hasSavedBookSpeed = MutableStateFlow(false)
    val hasSavedBookSpeed: StateFlow<Boolean> = _hasSavedBookSpeed.asStateFlow()

    private var isAudiobookMode: Boolean = false
    private var chaptersAreQueueBacked: Boolean = false

    val audioPlaybackPreferences: StateFlow<AudioPlaybackPreferences> =
        audioPlaybackPreferencesStore.preferences.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
            initialValue = AudioPlaybackPreferences()
        )

    val isShakeToExtendAvailable: Boolean
        get() = shakeToExtendController.isAccelerometerAvailable
    
    // Playlists for "Add to Playlist" feature
    val playlists: StateFlow<List<Playlist>> = playlistDao.getAllPlaylistsFlow()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )
    
    // Enhanced metadata for current track
    private val _currentTrackMetadata = MutableStateFlow<EnhancedTrackMetadata?>(null)
    val currentTrackMetadata: StateFlow<EnhancedTrackMetadata?> = _currentTrackMetadata.asStateFlow()
    
    // Seek amounts backed by AudioPlaybackPreferencesStore
    private var skipBackwardIntervalSec: Int = AudioPlaybackPreferences.DEFAULT_BACKWARD_SKIP_SEC
    private var skipForwardIntervalSec: Int = AudioPlaybackPreferences.DEFAULT_FORWARD_SKIP_SEC
    private var skipSilenceEnabled: Boolean = false

    /**
     * Load and play a media item by its Room ID if it is not already the active track.
     */
    fun loadAndPlayMediaById(mediaId: String) {
        val itemId = mediaId.trim().toLongOrNull() ?: return
        if (currentTrack.value?.id == itemId.toString()) return
        viewModelScope.launch {
            val mediaItem = mediaRepository.getMediaItemById(itemId) ?: return@launch
            musicPlayerService.playTrack(mediaItem)
        }
    }

    /**
     * Toggle play/pause
     */
    fun togglePlayPause() {
        musicPlayerService.togglePlayPause()
    }

    /**
     * Skip to previous track
     */
    fun skipToPrevious() {
        musicPlayerService.skipPrevious()
    }

    /**
     * Skip to next track
     */
    fun skipToNext() {
        musicPlayerService.skipNext()
    }

    /**
     * Seek to specific position
     */
    fun seekTo(positionMs: Long) {
        musicPlayerService.seekTo(positionMs)
    }

    /**
     * Get current playback position
     */
    fun getCurrentPosition(): Long {
        return musicPlayerService.getCurrentPosition()
    }

    /**
     * Toggle playlist mode (normal -> repeat all -> repeat one -> shuffle -> normal)
     */
    fun togglePlaylistMode() {
        val currentMode = playlistMode.value
        val nextMode = when (currentMode) {
            PlaylistMode.NORMAL -> PlaylistMode.REPEAT_ALL
            PlaylistMode.REPEAT_ALL -> PlaylistMode.REPEAT_ONE
            PlaylistMode.REPEAT_ONE -> PlaylistMode.SHUFFLE
            PlaylistMode.SHUFFLE -> PlaylistMode.NORMAL
        }
        musicPlayerService.setPlaylistMode(nextMode)
    }

    /**
     * Add track to queue
     */
    fun addToQueue(mediaItem: com.universalmedialibrary.data.local.entity.MediaItem) {
        musicPlayerService.addToQueue(mediaItem)
    }

    /**
     * Insert media item to play immediately after the current track
     */
    fun playNext(mediaItem: com.universalmedialibrary.data.local.entity.MediaItem) {
        musicPlayerService.playNext(mediaItem)
    }

    /**
     * Insert track to play immediately after the current track
     */
    fun playNext(track: com.universalmedialibrary.services.music.TrackInfo) {
        musicPlayerService.playNext(track)
    }

    /**
     * Move track in queue from one position to another
     */
    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        musicPlayerService.moveInQueue(fromIndex, toIndex)
    }

    /**
     * Skip playback to a specific position in the queue
     */
    fun skipToQueuePosition(index: Int) {
        musicPlayerService.skipToQueuePosition(index)
    }

    /**
     * Remove track from queue
     */
    fun removeFromQueue(trackId: String) {
        musicPlayerService.removeFromQueue(trackId)
    }

    /**
     * Clear the entire queue
     */
    fun clearQueue() {
        musicPlayerService.clearQueue()
    }

    /**
     * Set crossfade duration
     */
    fun setCrossfadeDuration(durationMs: Int) {
        musicPlayerService.setCrossfadeDuration(durationMs)
    }

    /**
     * Enable/disable gapless playback
     */
    fun setGaplessPlayback(enabled: Boolean) {
        musicPlayerService.setGaplessPlayback(enabled)
    }

    /**
     * Enhance current track metadata
     */
    fun enhanceCurrentTrackMetadata() {
        val track = currentTrack.value
        if (track?.artist != null && track.title.isNotEmpty()) {
            viewModelScope.launch {
                try {
                    val enhancedMetadata = musicMetadataService.enhanceTrackMetadata(
                        artist = track.artist,
                        title = track.title,
                        album = track.album
                    )

                    if (enhancedMetadata.success) {
                        // Metadata enhancement successful - in production this would update
                        // the database with enhanced information (lyrics, bio, etc.)
                        // Example implementation:
                        // musicMetadataDao.updateTrack(enhancedMetadata.toEntity())
                        // _currentTrackMetadata.value = enhancedMetadata
                    }
                } catch (e: Exception) {
                    // Handle metadata enhancement error
                }
            }
        }
    }

    /**
     * Configure whether the unified player is currently presenting audiobook mode.
     * Restores per-book playback speed, chapters, and skip-silence state when active.
     */
    fun setAudiobookMode(enabled: Boolean) {
        val modeChanged = isAudiobookMode != enabled
        isAudiobookMode = enabled
        if (enabled) {
            exoPlayerService.setSkipSilence(skipSilenceEnabled)
            viewModelScope.launch {
                restoreAudiobookTrackState(currentTrack.value)
            }
        } else if (modeChanged) {
            exoPlayerService.setSkipSilence(false)
            _hasSavedBookSpeed.value = false
            _chapters.value = emptyList()
            chaptersAreQueueBacked = false
        }
    }

    /**
     * Set playback speed and persist per-book speed when in audiobook mode.
     */
    fun setPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(
            AudioPlaybackPreferences.MIN_PLAYBACK_SPEED,
            AudioPlaybackPreferences.MAX_PLAYBACK_SPEED
        )
        _playbackSpeed.value = clampedSpeed
        exoPlayerService.setPlaybackSpeed(clampedSpeed)
        if (isAudiobookMode) {
            val mediaItemId = currentTrack.value?.id
            if (!mediaItemId.isNullOrBlank()) {
                _hasSavedBookSpeed.value = true
                viewModelScope.launch {
                    audioPlaybackPreferencesStore.setBookPlaybackSpeed(mediaItemId, clampedSpeed)
                }
            }
        }
    }

    /**
     * Toggle skip silence and persist preference.
     */
    fun toggleSkipSilence() {
        setSkipSilence(!skipSilenceEnabled)
    }

    /**
     * Enable or disable skip silence, applying immediately to ExoPlayer and persisting.
     */
    fun setSkipSilence(enabled: Boolean) {
        skipSilenceEnabled = enabled
        exoPlayerService.setSkipSilence(enabled)
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setSkipSilence(enabled)
        }
    }

    /**
     * Configure backward skip interval in seconds.
     */
    fun setSkipBackwardIntervalSec(seconds: Int) {
        val safeSeconds = if (seconds > 0) seconds else AudioPlaybackPreferences.DEFAULT_BACKWARD_SKIP_SEC
        skipBackwardIntervalSec = safeSeconds
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setSkipBackwardIntervalSec(safeSeconds)
        }
    }

    /**
     * Configure forward skip interval in seconds.
     */
    fun setSkipForwardIntervalSec(seconds: Int) {
        val safeSeconds = if (seconds > 0) seconds else AudioPlaybackPreferences.DEFAULT_FORWARD_SKIP_SEC
        skipForwardIntervalSec = safeSeconds
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setSkipForwardIntervalSec(safeSeconds)
        }
    }

    /**
     * Resolve the active chapter index for the given playback position.
     */
    fun getActiveChapterIndex(positionMs: Long): Int {
        val chapterList = _chapters.value
        if (chapterList.isEmpty()) return 0
        if (chaptersAreQueueBacked) {
            return getCurrentQueueIndex().coerceIn(0, chapterList.lastIndex)
        }
        val activeIndex = chapterList.indexOfLast { it.startTimeMs <= positionMs }
        return if (activeIndex >= 0) activeIndex else 0
    }

    /**
     * Seek playback to the specified chapter index. Returns the target position in ms when seeking within a track.
     */
    fun selectChapter(index: Int): Long? {
        val chapterList = _chapters.value
        val chapter = chapterList.getOrNull(index) ?: return null
        return if (chaptersAreQueueBacked) {
            skipToQueuePosition(index)
            0L
        } else {
            seekTo(chapter.startTimeMs)
            chapter.startTimeMs
        }
    }

    /**
     * Jump to the previous chapter (or start of current track if already on chapter 0).
     */
    fun previousChapter(currentPositionMs: Long): Long? {
        val chapterList = _chapters.value
        if (chapterList.isEmpty()) {
            skipToPrevious()
            return null
        }
        if (chaptersAreQueueBacked) {
            skipToPrevious()
            return 0L
        }
        val activeIndex = getActiveChapterIndex(currentPositionMs)
        return if (activeIndex > 0) {
            selectChapter(activeIndex - 1)
        } else {
            seekTo(0L)
            0L
        }
    }

    /**
     * Jump to the next chapter when available.
     */
    fun nextChapter(currentPositionMs: Long): Long? {
        val chapterList = _chapters.value
        if (chapterList.isEmpty()) {
            skipToNext()
            return null
        }
        if (chaptersAreQueueBacked) {
            skipToNext()
            return 0L
        }
        val activeIndex = getActiveChapterIndex(currentPositionMs)
        return if (activeIndex < chapterList.lastIndex) {
            selectChapter(activeIndex + 1)
        } else {
            null
        }
    }
    
    /**
     * Set volume
     */
    fun setVolume(volume: Float) {
        _volume.value = volume
        sleepTimerManager.setBaseVolume(volume)
        if (!sleepTimerManager.shouldFadeOut()) {
            exoPlayerService.setVolume(volume)
        }
    }
    
    /**
     * Set equalizer preset
     */
    fun setEqualizerPreset(preset: String) {
        val resolvedPreset = resolveEqualizerPreset(preset)
        _equalizerPreset.value = resolvedPreset.displayName
        musicPlayerService.setEqualizerPreset(resolvedPreset.ordinal)
    }
    /**
     * Enable or disable voice boost
     */
    fun setVoiceBoostEnabled(enabled: Boolean) {
        _voiceBoostEnabled.value = enabled
        musicPlayerService.setVoiceBoost(enabled, _voiceBoostGainMb.value)
    }

    /**
     * Set voice boost gain in millibels (0..1500)
     */
    fun setVoiceBoostGainMb(gainMb: Int) {
        val clampedGainMb = gainMb.coerceIn(
            AudioEffectsService.MIN_VOICE_BOOST_GAIN_MB,
            AudioEffectsService.MAX_VOICE_BOOST_GAIN_MB
        )
        _voiceBoostGainMb.value = clampedGainMb
        musicPlayerService.setVoiceBoost(_voiceBoostEnabled.value, clampedGainMb)
    }

    private fun resolveEqualizerPreset(preset: String): EqualizerPreset {
        return EqualizerPreset.entries.firstOrNull {
            it.displayName.equals(preset, ignoreCase = true) ||
                it.name.equals(preset, ignoreCase = true)
        } ?: EqualizerPreset.FLAT
    }

    private fun hydrateAudioEffectsState() {
        runCatching { musicPlayerService.getAudioEffectsSnapshot() }
            .getOrNull()
            ?.let { snapshot ->
                val displayName = snapshot.eqPreset.displayName
                if (displayName.isNotBlank()) {
                    _equalizerPreset.value = displayName
                }
                _voiceBoostEnabled.value = snapshot.voiceBoostEnabled
                _voiceBoostGainMb.value = snapshot.voiceBoostGainMb.coerceIn(
                    AudioEffectsService.MIN_VOICE_BOOST_GAIN_MB,
                    AudioEffectsService.MAX_VOICE_BOOST_GAIN_MB
                )
            }
    }

    init {
        hydrateAudioEffectsState()
        viewModelScope.launch {
            audioPlaybackPreferencesStore.preferences.collect { prefs ->
                skipBackwardIntervalSec = prefs.skipBackwardIntervalSec
                skipForwardIntervalSec = prefs.skipForwardIntervalSec
                skipSilenceEnabled = prefs.skipSilence
                if (isAudiobookMode) {
                    exoPlayerService.setSkipSilence(prefs.skipSilence)
                }
            }
        }

        viewModelScope.launch {
            currentTrack.collect { track ->
                val trackId = track?.id?.toLongOrNull()
                if (trackId != null) {
                    val mediaItem = mediaRepository.getMediaItemById(trackId)
                    _isFavorite.value = mediaItem?.isFavorite ?: false
                    _bookmarks.value = bookmarkDao.getBookmarksByMediaItem(trackId)
                } else {
                    _isFavorite.value = false
                    _bookmarks.value = emptyList()
                }
                if (isAudiobookMode) {
                    restoreAudiobookTrackState(track)
                }
            }
        }
    }

    private suspend fun restoreAudiobookTrackState(track: TrackInfo?) {
        if (track == null) {
            _chapters.value = emptyList()
            chaptersAreQueueBacked = false
            _hasSavedBookSpeed.value = false
            return
        }

        val savedSpeed = audioPlaybackPreferencesStore.getBookPlaybackSpeed(track.id)
        val resolvedSpeed = savedSpeed ?: AudioPlaybackPreferences.DEFAULT_PLAYBACK_SPEED
        _playbackSpeed.value = resolvedSpeed
        _hasSavedBookSpeed.value = savedSpeed != null
        exoPlayerService.setPlaybackSpeed(resolvedSpeed)

        loadAudiobookChapters(track)
    }

    private suspend fun loadAudiobookChapters(track: TrackInfo) {
        val audiobookEntity = runCatching {
            audiobookDao.getById(track.id)
                ?: track.filePath.takeIf { it.isNotBlank() }?.let { audiobookDao.getByFilePath(it) }
        }.getOrNull()

        val embeddedChapters = audiobookEntity?.chapters.orEmpty()
        when {
            embeddedChapters.isNotEmpty() -> {
                chaptersAreQueueBacked = false
                _chapters.value = embeddedChapters.sortedBy { it.startTimeMs }
            }
            queue.value.size > 1 -> {
                chaptersAreQueueBacked = true
                _chapters.value = queue.value.mapIndexed { index, queueTrack ->
                    AudioChapter(
                        index = index,
                        title = queueTrack.title,
                        startTimeMs = 0L,
                        durationMs = queueTrack.duration
                    )
                }
            }
            else -> {
                chaptersAreQueueBacked = false
                _chapters.value = listOf(
                    AudioChapter(
                        index = 0,
                        title = track.title,
                        startTimeMs = 0L,
                        durationMs = track.duration
                    )
                )
            }
        }
    }

    /**
     * Save a timestamped bookmark at the current playback position
     */
    fun addBookmark(note: String? = null) {
        val track = currentTrack.value ?: return
        val trackId = track.id.toLongOrNull() ?: return
        val positionMs = getCurrentPosition().coerceAtLeast(0L)
        val percentage = if (track.duration > 0L) {
            (positionMs.toFloat() / track.duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val bookmark = Bookmark(
            itemId = trackId,
            title = "Bookmark at ${positionMs.formatAsMediaTime()}",
            description = cleanNote,
            position = positionMs,
            percentage = percentage,
            bookmarkType = "MANUAL",
            dateCreated = System.currentTimeMillis()
        )
        viewModelScope.launch {
            bookmarkDao.insertBookmark(bookmark)
            _bookmarks.value = bookmarkDao.getBookmarksByMediaItem(trackId)
        }
    }

    /**
     * Seek playback to the saved bookmark position
     */
    fun jumpToBookmark(bookmark: Bookmark) {
        musicPlayerService.seekTo(bookmark.position)
    }

    /**
     * Delete a saved bookmark by ID and refresh state
     */
    fun deleteBookmark(bookmarkId: Long) {
        val trackId = currentTrack.value?.id?.toLongOrNull()
        viewModelScope.launch {
            bookmarkDao.deleteBookmark(bookmarkId)
            _bookmarks.value = if (trackId != null) {
                bookmarkDao.getBookmarksByMediaItem(trackId)
            } else {
                _bookmarks.value.filterNot { it.bookmarkId == bookmarkId }
            }
        }
    }

    fun toggleFavorite() {
        viewModelScope.launch {
            val trackId = currentTrack.value?.id?.toLongOrNull() ?: return@launch
            val newState = !_isFavorite.value
            mediaRepository.setFavorite(trackId, newState)
            _isFavorite.value = newState
        }
    }
    
    /**
     * Seek backward using the configured backward skip interval.
     */
    fun seekBackward(amountMs: Long = skipBackwardIntervalSec * MILLIS_PER_SECOND) {
        val currentPos = getCurrentPosition()
        val newPos = (currentPos - amountMs).coerceAtLeast(0L)
        seekTo(newPos)
    }
    
    /**
     * Seek forward using the configured forward skip interval.
     */
    fun seekForward(amountMs: Long = skipForwardIntervalSec * MILLIS_PER_SECOND) {
        val currentPos = getCurrentPosition()
        val duration = currentTrack.value?.duration ?: 0L
        val targetPos = currentPos + amountMs
        val newPos = if (duration > 0L) targetPos.coerceAtMost(duration) else targetPos
        seekTo(newPos)
    }
    
    /**
     * Toggle shuffle mode
     */
    fun toggleShuffle() {
        musicPlayerService.toggleShuffle()
    }
    
    /**
     * Toggle repeat mode
     */
    fun toggleRepeat() {
        musicPlayerService.toggleRepeat()
    }
    
    /**
     * Jump to specific track in queue
     */
    fun jumpToQueuePosition(index: Int) {
        musicPlayerService.skipToQueuePosition(index)
    }
    
    /**
     * Move track in queue
     */
    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) {
        musicPlayerService.moveInQueue(fromIndex, toIndex)
    }
    
    /**
     * Remove track from queue by index
     */
    fun removeFromQueueByIndex(index: Int) {
        val id = queue.value.getOrNull(index)?.id ?: return
        musicPlayerService.removeFromQueue(id)
    }
    
    /**
     * Shuffle queue
     */
    fun shuffleQueue() {
        musicPlayerService.shuffleQueue()
    }
    
    /**
     * Load enhanced metadata for current track
     */
    fun loadEnhancedMetadata() {
        val track = currentTrack.value ?: return
        
        viewModelScope.launch {
            try {
                val metadata = enhancedMetadataService.extractMetadata(track.filePath)
                _currentTrackMetadata.value = metadata
            } catch (e: Exception) {
                // Handle error silently or log
                _currentTrackMetadata.value = null
            }
        }
    }
    
    /**
     * Get current queue index
     */
    fun getCurrentQueueIndex(): Int {
        val track = currentTrack.value ?: return -1
        return queue.value.indexOfFirst { it.id == track.id }
    }
    
    /**
     * Start sleep timer
     */
    fun startSleepTimer(minutes: Int) {
        sleepTimerManager.startTimer(
            durationMinutes = minutes,
            fadeOut = true,
            initialBaseVolume = _volume.value,
            onVolumeChange = { vol -> exoPlayerService.setVolume(vol) },
            onComplete = {
                musicPlayerService.pause()
            }
        )
    }
    
    /**
     * Stop sleep timer
     */
    fun stopSleepTimer() {
        sleepTimerManager.stopTimer()
    }

    /**
     * Extend the active sleep timer by the given number of minutes
     */
    fun addSleepTimerMinutes(minutes: Int) {
        sleepTimerManager.addTime(minutes)
    }

    /**
     * Enable or disable shake-to-extend for sleep timers
     */
    fun setShakeToExtendEnabled(enabled: Boolean) {
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setShakeToExtendEnabled(enabled)
        }
    }

    /**
     * Set how many minutes shaking extends an active sleep timer
     */
    fun setShakeExtendMinutes(minutes: Int) {
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setShakeExtendMinutes(minutes)
        }
    }

    /**
     * Set shake detection sensitivity threshold (in g-force)
     */
    fun setShakeSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            audioPlaybackPreferencesStore.setShakeSensitivity(sensitivity)
        }
    }
    
    /**
     * Share current track
     */
    fun shareTrack() {
        val track = currentTrack.value ?: return
        
        try {
            val shareText = buildString {
                append("Now listening to:\n")
                append("${track.title}")
                if (track.artist != null) {
                    append(" by ${track.artist}")
                }
                if (track.album != null) {
                    append("\nAlbum: ${track.album}")
                }
            }
            
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
                putExtra(Intent.EXTRA_SUBJECT, "Check out this song!")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            
            val chooser = Intent.createChooser(shareIntent, "Share via")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            // Handle error
        }
    }

    /**
     * Get similar artists for current track
     * Feature placeholder - would show similar artists for discovery
     */
    fun getSimilarArtists() {
        val track = currentTrack.value
        if (track?.artist != null) {
            viewModelScope.launch {
                try {
                    val similarArtists = musicMetadataService.getSimilarArtists(track.artist)
                    // In production: show similar artists in a bottom sheet or dialog
                    // _similarArtists.value = similarArtists
                } catch (e: Exception) {
                    // Handle error
                }
            }
        }
    }

    /**
     * Get top tracks for current artist
     * Feature placeholder - would show artist's popular tracks
     */
    fun getArtistTopTracks() {
        val track = currentTrack.value
        if (track?.artist != null) {
            viewModelScope.launch {
                try {
                    val topTracks = musicMetadataService.getArtistTopTracks(track.artist)
                    // In production: show top tracks in a bottom sheet or dialog
                    // _topTracks.value = topTracks
                } catch (e: Exception) {
                    // Handle error
                }
            }
        }
    }

    /**
     * Add current track to playlist
     */
    fun addToPlaylist(playlistId: Long) {
        val track = currentTrack.value ?: return
        
        viewModelScope.launch {
            try {
                // Get the next position in the playlist
                val nextPosition = playlistDao.getMaxPosition(playlistId) + 1
                val playlistItem = com.universalmedialibrary.data.local.entity.PlaylistItem(
                    playlistId = playlistId,
                    mediaItemId = track.id.toLongOrNull() ?: 0L, // Convert String ID to Long
                    position = nextPosition
                )
                playlistDao.insertPlaylistItem(playlistItem)
            } catch (e: Exception) {
                // Handle error - could emit error event
            }
        }
    }
    
    /**
     * Create new playlist with current track
     */
    fun createPlaylistWithCurrentTrack(name: String) {
        val track = currentTrack.value ?: return
        
        viewModelScope.launch {
            try {
                val playlist = Playlist(
                    name = name,
                    description = "Created from Now Playing"
                )
                val playlistId = playlistDao.insertPlaylist(playlist)
                
                // Add current track to new playlist
                val playlistItem = com.universalmedialibrary.data.local.entity.PlaylistItem(
                    playlistId = playlistId,
                    mediaItemId = track.id.toLongOrNull() ?: 0L, // Convert String ID to Long
                    position = 0
                )
                playlistDao.insertPlaylistItem(playlistItem)
            } catch (e: Exception) {
                // Handle error - could emit error event
            }
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        // Don't release the service here as it should continue playing in background
        // musicPlayerService.release()
    }
}
