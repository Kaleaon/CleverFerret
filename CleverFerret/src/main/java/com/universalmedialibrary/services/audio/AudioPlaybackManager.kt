package com.universalmedialibrary.services.audio

import android.util.Log
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.universalmedialibrary.data.local.entity.ListenHistoryEntry
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferencesStore
import com.universalmedialibrary.data.preferences.AudioQueuePreferencesStore
import com.universalmedialibrary.data.preferences.PersistedQueueItem
import com.universalmedialibrary.data.preferences.PersistedQueueSnapshot
import com.universalmedialibrary.data.repository.LibraryRepository
import com.universalmedialibrary.data.repository.ListenHistoryRepository
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.services.visualizer.AudioVisualizerService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.universalmedialibrary.services.media.MediaNotificationService
import com.universalmedialibrary.services.media.MediaSessionManager
import com.universalmedialibrary.services.media.SleepTimerManager
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(UnstableApi::class)
class AudioPlaybackManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaSessionManager: MediaSessionManager,
    private val listenHistoryRepository: ListenHistoryRepository,
        private val mediaRepository: MediaRepository,
        private val libraryRepository: LibraryRepository,
        private val audioPreferences: AudioPlaybackPreferencesStore,
        private val queueStore: AudioQueuePreferencesStore,
        private val audioVisualizerService: AudioVisualizerService,
        val sleepTimerManager: SleepTimerManager = SleepTimerManager()
) {
    companion object {
        const val NOTIFICATION_CHANNEL_ID = "cf_music_playback"
        const val NOTIFICATION_ID = 1001
        private const val DEFAULT_MIN_LISTEN_SECONDS = 30
        private const val DEFAULT_MIN_LISTEN_PERCENT = 35
        private const val DEFAULT_CROSSFADE_MS = 4000
        private const val MAX_CROSSFADE_MS = 12000
        private const val SLEEP_TIMER_TICK_MS = 1000L
        const val MAX_RECONNECT_ATTEMPTS = 3
        const val INITIAL_RECONNECT_DELAY_MS = 1000L
        const val MIN_PLAYBACK_SPEED = 0.5f
        const val MAX_PLAYBACK_SPEED = 3.0f
        const val DEFAULT_PLAYBACK_SPEED = 1.0f

        fun calculatePlayNextIndex(queueSize: Int, currentIndex: Int): Int {
            if (queueSize <= 0) return 0
            val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
            return (safeCurrent + 1).coerceAtMost(queueSize)
        }

        fun getReconnectDelayMs(attempt: Int): Long {
            if (attempt <= 0) return 0L
            val exponent = (attempt - 1).coerceAtMost(30)
            return INITIAL_RECONNECT_DELAY_MS * (1L shl exponent)
        }

        fun isTransientNetworkError(error: androidx.media3.common.PlaybackException, isStream: Boolean): Boolean {
            if (!isStream) return false
            return when (error.errorCode) {
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> true
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> {
                    val cause = error.cause
                    cause is java.io.IOException && cause !is java.io.FileNotFoundException
                }
                else -> false
            }
        }
    }

    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state.asStateFlow()

    private val queue: MutableList<MediaItem> = mutableListOf()
    private val queueEntryIds: MutableList<String> = mutableListOf()
    private var nextEntryIdCounter: Long = 0L
    private var isPlayerInitialized: Boolean = false
    private var restoredQueueIndex: Int = 0
    private var hasPendingPlayerRestore: Boolean = false
    private val scrobblerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val historyLock = Any()
    private var currentHistoryCandidate: HistoryCandidate? = null
    private var sleepTimerJob: Job? = null
    private var cachedPreferences: AudioPlaybackPreferences = AudioPlaybackPreferences()
    private var crossfadeJob: Job? = null
    private var reconnectJob: Job? = null
    internal var reconnectAttempts = 0
    internal var lastPlaybackPosition: Long = 0L
    internal var isReconnecting: Boolean = false

    fun isCurrentMediaStream(): Boolean {
        val uri = exoPlayer.currentMediaItem?.localConfiguration?.uri ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return scheme == "http" || scheme == "https" || scheme == "rtsp" || scheme == "rtmp"
    }

    fun cancelScheduledReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        isReconnecting = false
    }

    internal fun handlePlayerError(error: androidx.media3.common.PlaybackException) {
        val isStream = isCurrentMediaStream()
        if (isTransientNetworkError(error, isStream) && reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
            reconnectAttempts++
            val retryDelay = getReconnectDelayMs(reconnectAttempts)

            val currentPos = exoPlayer.currentPosition
            if (currentPos > 0) {
                lastPlaybackPosition = currentPos
            }

            cancelScheduledReconnect()
            isReconnecting = true
            updateState(isLoading = true, isReconnecting = true)

            reconnectJob = mainScope.launch {
                delay(retryDelay)
                if (!isReconnecting) return@launch
                exoPlayer.seekTo(lastPlaybackPosition)
                exoPlayer.prepare()
                exoPlayer.play()
            }
        } else {
            cancelScheduledReconnect()
            reconnectAttempts = 0
            isReconnecting = false
            updateState(isLoading = false, isPlaying = false, isReconnecting = false)
        }
    }

    val exoPlayer: ExoPlayer by lazy {
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, renderersFactory)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                isPlayerInitialized = true
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setUsage(C.USAGE_MEDIA)
                        .build(),
                    true
                )
                mediaSessionManager.setPlayer(this, MediaNotificationService::class.java)
                audioVisualizerService.attachToPlayer(this)
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                              Player.STATE_IDLE -> {
                                  clearHistoryCandidate()
                              }
                              Player.STATE_READY -> {
                                  cancelScheduledReconnect()
                                  reconnectAttempts = 0
                                  updateHistoryDuration(duration)
                                  updateState(isLoading = false, isReconnecting = false, duration = duration)
                                MediaNotificationService.start(context)
                            }
                            Player.STATE_BUFFERING -> updateState(isLoading = true)
                              Player.STATE_ENDED -> {
                                  cancelScheduledReconnect()
                                  finalizeHistoryCandidate()
                                  updateState(isPlaying = false, isReconnecting = false)
                                  sleepTimerManager.notifyChapterOrTrackEnded()
                              }
                        }
                    }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        handlePlayerError(error)
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) { updateState(isPlaying = isPlaying) }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                          finalizeHistoryCandidate()
                        mediaItem?.let {
                            val meta = it.mediaMetadata
                            updateState(
                                title = meta.title?.toString(),
                                artist = meta.artist?.toString(),
                                album = meta.albumTitle?.toString()
                            )
                        }
                        scheduleHistoryCandidate(mediaItem)
                          publishQueue()
                        updateState(duration = duration)
                        maybeStartCrossfadeFadeIn()
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                            sleepTimerManager.resetEndOfChapterState()
                        } else {
                            sleepTimerManager.notifyChapterOrTrackEnded()
                        }
                    }
                    override fun onRepeatModeChanged(repeatMode: Int) {
                        updateState(repeatMode = when (repeatMode) {
                            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                            else -> RepeatMode.OFF
                        })
                    }
                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                        updateState(isShuffleEnabled = shuffleModeEnabled)
                    }
                })
                if (hasPendingPlayerRestore && queue.isNotEmpty()) {
                    val safeIndex = restoredQueueIndex.coerceIn(0, queue.lastIndex)
                    setMediaItems(queue.toList(), safeIndex, C.TIME_UNSET)
                    prepare()
                    playWhenReady = false
                    hasPendingPlayerRestore = false
                }
            }
    }

    init {
        ensureChannel()
        scrobblerScope.launch {
            restorePersistedQueue()
        }
        scrobblerScope.launch {
            audioPreferences.preferences.collect { prefs ->
                cachedPreferences = prefs
                withContext(Dispatchers.Main.immediate) {
                    applySkipSilence(prefs.skipSilence, persist = false)
                    applyCrossfade(
                        enabled = prefs.crossfadeEnabled,
                        durationMs = prefs.crossfadeDurationMs,
                        persist = false
                    )
                }
                updateState(lastSleepTimerMinutes = prefs.lastSleepTimerMinutes)
            }
        }
    }

    private fun ensureChannel() {
        // minSdk is 26 (Android 8.0+), so notification channels are always available
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Music Playback",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    fun loadSingle(uri: Uri, metadata: MediaMetadata? = null, playWhenReady: Boolean = true) {
        val mediaItem = (metadata?.let { MediaItem.Builder().setUri(uri).setMediaMetadata(it).build() }
            ?: MediaItem.fromUri(uri))
        loadSingle(mediaItem, playWhenReady)
    }

    fun loadSingle(mediaItem: MediaItem, playWhenReady: Boolean = true) {
        cancelScheduledReconnect()
        reconnectAttempts = 0
        lastPlaybackPosition = 0L
        finalizeHistoryCandidate(exoPlayer.currentPosition)
        queue.clear()
        queueEntryIds.clear()
        queue.add(mediaItem)
        queueEntryIds.add(generateQueueEntryId(mediaItem))
        hasPendingPlayerRestore = false
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = playWhenReady
        MediaNotificationService.start(context)
        publishQueue()
        scheduleHistoryCandidate(exoPlayer.currentMediaItem)
    }

    fun setQueueFromUris(uris: List<Uri>, startIndex: Int = 0, playWhenReady: Boolean = true) {
        val items = uris.map { MediaItem.fromUri(it) }
        setQueue(items, startIndex, playWhenReady)
    }

    fun setQueue(
        items: List<MediaItem>,
        startIndex: Int = 0,
        playWhenReady: Boolean = true
    ) {
        if (items.isEmpty()) return
        cancelScheduledReconnect()
        reconnectAttempts = 0
        lastPlaybackPosition = 0L
        finalizeHistoryCandidate(exoPlayer.currentPosition)
        queue.clear()
        queueEntryIds.clear()
        queue.addAll(items)
        items.forEach { queueEntryIds.add(generateQueueEntryId(it)) }
        hasPendingPlayerRestore = false
        exoPlayer.setMediaItems(items, startIndex, C.TIME_UNSET)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = playWhenReady
        MediaNotificationService.start(context)
        publishQueue()
        scheduleHistoryCandidate(exoPlayer.currentMediaItem)
    }

    fun addToQueue(uri: Uri) {
        addToQueue(MediaItem.fromUri(uri))
    }

    fun addToQueue(mediaItem: MediaItem) {
        val player = exoPlayer
        queue.add(mediaItem)
        queueEntryIds.add(generateQueueEntryId(mediaItem))
        player.addMediaItem(mediaItem)
        publishQueue()
    }

    fun playNext(uri: Uri, metadata: MediaMetadata? = null) {
        val mediaItem = metadata?.let { MediaItem.Builder().setUri(uri).setMediaMetadata(it).build() }
            ?: MediaItem.fromUri(uri)
        playNext(mediaItem)
    }

    fun playNext(mediaItem: MediaItem) {
        val player = exoPlayer
        val insertIndex = calculatePlayNextIndex(queue.size, resolveCurrentIndex())
        queue.add(insertIndex, mediaItem)
        queueEntryIds.add(insertIndex, generateQueueEntryId(mediaItem))
        player.addMediaItem(insertIndex, mediaItem)
        publishQueue()
    }

    fun removeFromQueue(index: Int) {
        if (index in queue.indices) {
            val player = exoPlayer
            queue.removeAt(index)
            if (index in queueEntryIds.indices) {
                queueEntryIds.removeAt(index)
            }
            player.removeMediaItem(index)
            publishQueue()
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        if (from != to && from in queue.indices && to in queue.indices) {
            val player = exoPlayer
            val item = queue.removeAt(from)
            queue.add(to, item)
            if (from in queueEntryIds.indices) {
                val entryId = queueEntryIds.removeAt(from)
                queueEntryIds.add(to.coerceIn(0, queueEntryIds.size), entryId)
            }
            player.moveMediaItem(from, to)
            publishQueue()
        }
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            cancelScheduledReconnect()
            exoPlayer.pause()
        } else {
            exoPlayer.play()
        }
    }
    fun seekTo(positionMs: Long) {
        lastPlaybackPosition = positionMs
        sleepTimerManager.resetEndOfChapterState()
        exoPlayer.seekTo(positionMs)
    }
    fun skipToNext() {
        finalizeHistoryCandidate(exoPlayer.currentPosition)
        sleepTimerManager.resetEndOfChapterState()
        exoPlayer.seekToNext()
    }

    fun skipToPrevious() {
        sleepTimerManager.resetEndOfChapterState()
        if (exoPlayer.currentPosition > 3000) {
            seekTo(0)
            return
        }
        finalizeHistoryCandidate(exoPlayer.currentPosition)
        exoPlayer.seekToPrevious()
    }

    fun toggleShuffle() {
        val enabled = !exoPlayer.shuffleModeEnabled
        exoPlayer.shuffleModeEnabled = enabled
        updateState(isShuffleEnabled = enabled)
    }

    fun toggleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        exoPlayer.repeatMode = when (next) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        }
        updateState(repeatMode = next)
    }

    fun toggleSkipSilence() {
        val enable = !_state.value.skipSilenceEnabled
        applySkipSilence(enable, persist = true)
    }

    fun setSkipSilence(enabled: Boolean) {
        applySkipSilence(enabled, persist = true)
    }

    fun toggleCrossfade() {
        val enable = _state.value.crossfadeDurationMs <= 0
        val duration = if (enable) {
            val stored = cachedPreferences.crossfadeDurationMs.takeIf { it > 0 } ?: DEFAULT_CROSSFADE_MS
            stored
        } else 0
        applyCrossfade(enable, duration, persist = true)
    }

    fun updateCrossfade(durationMs: Int) {
        val clamped = durationMs.coerceIn(0, MAX_CROSSFADE_MS)
        applyCrossfade(clamped > 0, clamped, persist = true)
    }

    fun scheduleSleepTimer(minutes: Int, pauseOnComplete: Boolean = true) {
        if (minutes == -1) {
            scheduleEndOfChapterSleepTimer()
            return
        }
        sleepTimerJob?.cancel()
        sleepTimerManager.stopTimer()
        if (minutes <= 0) {
            updateState(sleepTimerEndTime = null, sleepTimerUpdated = true)
            return
        }
        val endTime = System.currentTimeMillis() + minutes * 60_000L
        sleepTimerJob = scrobblerScope.launch {
            try {
                var remaining = endTime - System.currentTimeMillis()
                while (remaining > 0) {
                    delay(minOf(SLEEP_TIMER_TICK_MS, remaining))
                    remaining = endTime - System.currentTimeMillis()
                }
                withContext(Dispatchers.Main.immediate) {
                    finalizeHistoryCandidate()
                    exoPlayer.pause()
                    updateState(sleepTimerEndTime = null, sleepTimerUpdated = true)
                }
            } finally {
                sleepTimerJob = null
            }
        }
        scrobblerScope.launch { audioPreferences.setLastSleepTimerMinutes(minutes) }
        updateState(sleepTimerEndTime = endTime, sleepTimerUpdated = true, lastSleepTimerMinutes = minutes)
    }

    fun scheduleEndOfChapterSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerManager.startEndOfChapterTimer {
            finalizeHistoryCandidate()
            exoPlayer.pause()
            updateState(sleepTimerEndTime = null, sleepTimerUpdated = true)
        }
        updateState(sleepTimerEndTime = null, sleepTimerUpdated = true)
    }

    fun clearSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerManager.stopTimer()
        updateState(sleepTimerEndTime = null, sleepTimerUpdated = true)
    }

    fun playFromQueue(index: Int) {
        if (index !in queue.indices) return
        finalizeHistoryCandidate(exoPlayer.currentPosition)
        sleepTimerManager.resetEndOfChapterState()
        exoPlayer.seekTo(index, C.TIME_UNSET)
        exoPlayer.playWhenReady = true
        publishQueue()
    }

    fun setVolume(volume: Float) { exoPlayer.volume = volume.coerceIn(0f, 1f); updateState(volume = exoPlayer.volume) }

    fun setPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
        exoPlayer.setPlaybackSpeed(clampedSpeed)
        _state.value = _state.value.copy(playbackSpeed = clampedSpeed)
    }

    private fun applySkipSilence(enabled: Boolean, persist: Boolean) {
        exoPlayer.skipSilenceEnabled = enabled
        updateState(skipSilenceEnabled = enabled)
        if (persist) {
            scrobblerScope.launch { audioPreferences.setSkipSilence(enabled) }
        }
    }

    private fun applyCrossfade(enabled: Boolean, durationMs: Int, persist: Boolean) {
        val appliedDuration = if (enabled) durationMs.coerceIn(0, MAX_CROSSFADE_MS) else 0
        if (!enabled) {
            crossfadeJob?.cancel()
            exoPlayer.volume = _state.value.volume
        }
        updateState(crossfadeDurationMs = appliedDuration)
        if (persist) {
            scrobblerScope.launch { audioPreferences.setCrossfade(enabled, appliedDuration) }
        }
    }

    private fun maybeStartCrossfadeFadeIn() {
        val duration = _state.value.crossfadeDurationMs
        if (duration <= 0) return
        val targetVolume = _state.value.volume.coerceIn(0f, 1f)
        crossfadeJob?.cancel()
        crossfadeJob = mainScope.launch {
            exoPlayer.volume = 0f
            val steps = 20
            val stepDelay = (duration / steps).coerceAtLeast(10)
            for (i in 1..steps) {
                val fraction = i.toFloat() / steps.toFloat()
                exoPlayer.volume = targetVolume * fraction
                delay(stepDelay.toLong())
            }
            exoPlayer.volume = targetVolume
        }
    }

    private fun generateQueueEntryId(item: MediaItem): String {
        val existingId = item.mediaId.takeIf { it.isNotBlank() }
        nextEntryIdCounter += 1L
        return existingId?.let { "$it#$nextEntryIdCounter" }
            ?: "${item.localConfiguration?.uri ?: "track"}#$nextEntryIdCounter"
    }

    private fun resolveCurrentIndex(): Int {
        if (queue.isEmpty()) return 0
        val playerIndex = if (isPlayerInitialized) exoPlayer.currentMediaItemIndex else restoredQueueIndex
        return playerIndex.coerceIn(0, queue.lastIndex)
    }

    private suspend fun restorePersistedQueue() {
        val snapshot = queueStore.loadAudioPlaybackQueue()
        val filtered = AudioQueuePreferencesStore.filterValidItemsAndRemapIndex(snapshot)
        if (filtered.items.isEmpty()) return
        val restoredMediaItems = filtered.items.map { item ->
            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(item.album)
            item.artworkUri?.takeIf { it.isNotBlank() }?.let { artwork ->
                metadataBuilder.setArtworkUri(Uri.parse(artwork))
            }
            MediaItem.Builder()
                .setMediaId(item.id)
                .setUri(Uri.parse(item.uri))
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }
        withContext(Dispatchers.Main.immediate) {
            if (queue.isNotEmpty()) return@withContext
            queue.addAll(restoredMediaItems)
            restoredMediaItems.forEach { queueEntryIds.add(generateQueueEntryId(it)) }
            restoredQueueIndex = filtered.activeIndex.coerceIn(0, queue.lastIndex)
            if (isPlayerInitialized) {
                exoPlayer.setMediaItems(restoredMediaItems, restoredQueueIndex, C.TIME_UNSET)
                exoPlayer.prepare()
                exoPlayer.playWhenReady = false
                hasPendingPlayerRestore = false
            } else {
                hasPendingPlayerRestore = true
            }
            val activeItem = filtered.items.getOrNull(restoredQueueIndex)
            updateState(
                isPlaying = false,
                title = activeItem?.title,
                artist = activeItem?.artist,
                album = activeItem?.album,
                duration = activeItem?.durationMs ?: 0L
            )
            publishQueue(persist = false)
        }
    }

    private fun persistQueueSnapshot() {
        val activeIndex = resolveCurrentIndex()
        val snapshotItems = queue.mapIndexedNotNull { index, item ->
            val uriString = item.localConfiguration?.uri?.toString() ?: return@mapIndexedNotNull null
            val meta = item.mediaMetadata
            PersistedQueueItem(
                id = item.mediaId.ifBlank { queueEntryIds.getOrNull(index) ?: uriString },
                uri = uriString,
                title = meta.title?.toString()
                    ?: item.localConfiguration?.uri?.lastPathSegment
                    ?: "Track ${index + 1}",
                artist = meta.artist?.toString(),
                album = meta.albumTitle?.toString(),
                artworkUri = meta.artworkUri?.toString(),
                durationMs = meta.durationMs ?: 0L
            )
        }
        val snapshot = PersistedQueueSnapshot(
            items = snapshotItems,
            activeIndex = if (snapshotItems.isEmpty()) 0 else activeIndex.coerceIn(0, snapshotItems.lastIndex)
        )
        scrobblerScope.launch {
            queueStore.saveAudioPlaybackQueue(snapshot)
        }
    }

    private fun publishQueue(persist: Boolean = true) {
        val currentIndex = if (queue.isEmpty()) -1 else resolveCurrentIndex()
        val entries = queue.mapIndexed { index, item ->
            val title = item.mediaMetadata.title?.toString()
                ?: item.localConfiguration?.uri?.lastPathSegment
                ?: "Track ${index + 1}"
            val uri = item.localConfiguration?.uri
            AudioQueueEntry(
                index = index,
                title = title,
                uri = uri,
                isCurrent = currentIndex == index,
                id = queueEntryIds.getOrNull(index) ?: uri?.toString() ?: "$title-$index"
            )
        }
        updateState(queue = entries)
        if (persist) {
            persistQueueSnapshot()
        }
    }

    private fun updateState(
        isLoading: Boolean? = null,
        isPlaying: Boolean? = null,
        isReconnecting: Boolean? = null,
        duration: Long? = null,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        isShuffleEnabled: Boolean? = null,
        repeatMode: RepeatMode? = null,
        volume: Float? = null,
        queue: List<AudioQueueEntry>? = null,
        skipSilenceEnabled: Boolean? = null,
        crossfadeDurationMs: Int? = null,
        sleepTimerEndTime: Long? = null,
        sleepTimerUpdated: Boolean = false,
        lastSleepTimerMinutes: Int? = null
    ) {
        val s = _state.value
        val newState = s.copy(
            isLoading = isLoading ?: s.isLoading,
            isPlaying = isPlaying ?: s.isPlaying,
            isReconnecting = isReconnecting ?: s.isReconnecting,
            duration = duration ?: s.duration,
            title = title ?: s.title,
            artist = artist ?: s.artist,
            album = album ?: s.album,
            isShuffleEnabled = isShuffleEnabled ?: s.isShuffleEnabled,
            repeatMode = repeatMode ?: s.repeatMode,
            volume = volume ?: s.volume,
            queue = queue ?: s.queue,
            skipSilenceEnabled = skipSilenceEnabled ?: s.skipSilenceEnabled,
            crossfadeDurationMs = crossfadeDurationMs ?: s.crossfadeDurationMs,
            sleepTimerEndTime = if (sleepTimerUpdated) sleepTimerEndTime else s.sleepTimerEndTime,
            lastSleepTimerMinutes = lastSleepTimerMinutes ?: s.lastSleepTimerMinutes
        )
        _state.value = newState

        if (title != null || artist != null || album != null || duration != null) {
            mediaSessionManager.updateMetadata(
                title = newState.title ?: "Unknown Track",
                artist = newState.artist,
                album = newState.album,
                duration = newState.duration
            )
        }
    }

    /** Export current queue to an M3U playlist at the given destination Uri */
    fun exportQueueAsM3U(context: Context, destUri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(destUri, "w").use { out ->
                if (out == null) return false
                out.writer().use { w ->
                    w.appendLine("#EXTM3U")
                    queue.forEach { item ->
                        val title = item.mediaMetadata.title?.toString()
                        val duration = C.TIME_UNSET
                        if (title != null) {
                            w.appendLine("#EXTINF:${duration},${title}")
                        }
                        val uri = item.localConfiguration?.uri?.toString() ?: return@forEach
                        w.appendLine(uri)
                    }
                }
            }
            true
        } catch (_: Exception) { false }
    }

    /** Import an M3U playlist from the given source Uri and replace the queue */
    fun importM3UToQueue(context: Context, sourceUri: Uri, playWhenReady: Boolean = false): Boolean {
        return try {
            val uris = mutableListOf<Uri>()
            context.contentResolver.openInputStream(sourceUri)?.bufferedReader()?.useLines { lines ->
                lines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                    try { uris.add(Uri.parse(trimmed)) } catch (e: Exception) { Log.w("AudioPlaybackManager", "Error parsing URI: $trimmed", e) }
                }
            }
            if (uris.isEmpty()) return false
            setQueueFromUris(uris, 0, playWhenReady)
            true
        } catch (_: Exception) { false }
    }

    /** Return the current queue URIs */
    fun getQueueUris(): List<Uri> = queue.mapNotNull { it.localConfiguration?.uri }

    private fun scheduleHistoryCandidate(mediaItem: MediaItem?) {
        scrobblerScope.launch {
            prepareHistoryCandidate(mediaItem)
        }
    }

    private suspend fun prepareHistoryCandidate(mediaItem: MediaItem?) {
        if (mediaItem == null) {
            clearHistoryCandidate()
            return
        }
        val uri = mediaItem.localConfiguration?.uri
        val localPath = uri?.path
        val databaseItem = localPath?.let { mediaRepository.getMediaItemByPath(it) }
        val libraryId = databaseItem?.libraryId
        val scanSettings = if (libraryId != null) {
            libraryRepository.getScanSettings(libraryId, databaseItem?.filePath ?: localPath.orEmpty())
        } else null
        val title = mediaItem.mediaMetadata.title?.toString()
            ?: databaseItem?.title
            ?: guessTitleFromPath(localPath)
            ?: "Unknown Track"
        val artist = mediaItem.mediaMetadata.artist?.toString()
        val album = mediaItem.mediaMetadata.albumTitle?.toString()
        val metadataDuration = mediaItem.mediaMetadata.durationMs
            ?: databaseItem?.duration ?: 0L
        val candidate = HistoryCandidate(
            uriString = uri?.toString(),
            mediaItemId = databaseItem?.itemId,
            libraryId = libraryId,
            filePath = databaseItem?.filePath ?: localPath,
            title = title,
            artist = artist,
            album = album,
            minSeconds = scanSettings?.minListenSeconds ?: DEFAULT_MIN_LISTEN_SECONDS,
            minPercent = scanSettings?.minListenPercent ?: DEFAULT_MIN_LISTEN_PERCENT,
            durationMs = metadataDuration
        )
        synchronized(historyLock) {
            currentHistoryCandidate = candidate
        }
    }

    private fun clearHistoryCandidate() {
        synchronized(historyLock) {
            currentHistoryCandidate = null
        }
    }

    private fun updateHistoryDuration(duration: Long) {
        if (duration <= 0) return
        synchronized(historyLock) {
            currentHistoryCandidate = currentHistoryCandidate?.copy(durationMs = duration)
        }
    }

    private fun finalizeHistoryCandidate(progressOverride: Long? = null) {
        val candidate = synchronized(historyLock) {
            val current = currentHistoryCandidate
            currentHistoryCandidate = null
            current
        } ?: return
        val playerDuration = exoPlayer.duration
        val resolvedDuration = when {
            playerDuration == C.TIME_UNSET || playerDuration <= 0 -> candidate.durationMs
            else -> playerDuration
        }
        if (resolvedDuration <= 0) return
        val listened = (progressOverride ?: exoPlayer.currentPosition).coerceAtMost(resolvedDuration)
        val percent = if (resolvedDuration > 0) {
            (listened.toFloat() / resolvedDuration.toFloat()) * 100f
        } else 0f
        val meetsSeconds = listened >= candidate.minSeconds * 1000L
        val meetsPercent = percent >= candidate.minPercent
        if (!meetsSeconds || !meetsPercent) return

        scrobblerScope.launch {
            listenHistoryRepository.log(
                ListenHistoryEntry(
                    mediaItemId = candidate.mediaItemId,
                    libraryId = candidate.libraryId,
                    filePath = candidate.filePath,
                    title = candidate.title,
                    artist = candidate.artist,
                    album = candidate.album,
                    durationMs = resolvedDuration,
                    listenedMs = listened,
                    percentComplete = percent,
                    source = "LOCAL",
                    startedAt = candidate.startedAt,
                    completedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun guessTitleFromPath(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val normalized = path.substringAfterLast('/').substringAfterLast('\\')
        return normalized.ifBlank { null }
    }

    private data class HistoryCandidate(
        val uriString: String?,
        val mediaItemId: Long?,
        val libraryId: Long?,
        val filePath: String?,
        val title: String,
        val artist: String?,
        val album: String?,
        val minSeconds: Int,
        val minPercent: Int,
        val durationMs: Long,
        val startedAt: Long = System.currentTimeMillis()
    )

    data class AudioQueueEntry(
        val index: Int,
        val title: String,
        val uri: Uri?,
        val isCurrent: Boolean,
        val id: String = uri?.toString() ?: "$title-$index"
    )

    enum class RepeatMode { OFF, ONE, ALL }

    data class AudioState(
        val isLoading: Boolean = false,
        val isPlaying: Boolean = false,
        val isReconnecting: Boolean = false,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val duration: Long = 0L,
        val currentPosition: Long = 0L,
        val isShuffleEnabled: Boolean = false,
        val repeatMode: RepeatMode = RepeatMode.OFF,
        val volume: Float = 0.8f,
        val queue: List<AudioQueueEntry> = emptyList(),
        val skipSilenceEnabled: Boolean = false,
        val crossfadeDurationMs: Int = 0,
        val sleepTimerEndTime: Long? = null,
        val lastSleepTimerMinutes: Int = 0,
        val playbackSpeed: Float = DEFAULT_PLAYBACK_SPEED
    )
}
