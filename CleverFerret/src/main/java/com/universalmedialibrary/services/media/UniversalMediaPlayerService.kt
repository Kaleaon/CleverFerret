package com.universalmedialibrary.services.media

import android.util.Log
import android.content.Context
import android.net.Uri
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.services.exoplayer.ExoPlayerCacheFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.MediaMetadata as Media3MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.AudioAttributes

/**
 * Universal media player service supporting multiple media types using Media3 ExoPlayer.
 *
 * Provides unified playback interface for:
 * - Audio files (MP3, FLAC, OGG, M4A, WAV)
 * - Video files (MP4, MKV, AVI, MOV, WMV)
 */
@Singleton
@androidx.media3.common.util.UnstableApi
class UniversalMediaPlayerService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaSessionManager: MediaSessionManager,
    private val mediaContentResolver: MediaContentResolver,
    private val exoPlayerCacheFactory: ExoPlayerCacheFactory,
    private val unifiedProgressRepository: UnifiedProgressRepository
) {

    private var exoPlayer: ExoPlayer? = null

    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate }
    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var progressTrackingJob: Job? = null
    @Volatile
    private var lastPersistedAtMs: Long = 0L

    private val _playbackState = MutableStateFlow(PlayerPlaybackState())
    val playbackState: StateFlow<PlayerPlaybackState> = _playbackState.asStateFlow()

    private val _currentMedia = MutableStateFlow<MediaItem?>(null)
    val currentMedia: StateFlow<MediaItem?> = _currentMedia.asStateFlow()

    fun prepareMedia(mediaItem: MediaItem): Boolean {
        return try {
            stopProgressTracking()
            flushCurrentProgress(force = true)
            releaseCurrentPlayer()
            lastPersistedAtMs = 0L

            val resolved = kotlinx.coroutines.runBlocking { mediaContentResolver.resolve(mediaItem) }
            var headers: Map<String, String> = emptyMap()
            val mediaUri: Uri = when (resolved) {
                is ResolvedContent.LocalFile -> Uri.fromFile(resolved.file)
                is ResolvedContent.StreamUrl -> {
                    if (mediaContentResolver.isVirtualUri(mediaItem.filePath)) {
                        com.universalmedialibrary.jobs.WorkScheduler.scheduleOfflineBuffering(context, mediaItem.itemId)
                    }
                    headers = resolved.headers
                    Uri.parse(resolved.url)
                }
                is ResolvedContent.OfflineUnbuffered -> {
                    updatePlaybackState(error = resolved.message)
                    return false
                }
                is ResolvedContent.Error -> {
                    updatePlaybackState(error = resolved.message)
                    return false
                }
            }

            val player = ensurePlayer()

            val metadataBuilder = Media3MediaMetadata.Builder()
                .setTitle(mediaItem.title)
            mediaItem.author?.let { metadataBuilder.setArtist(it) }

            val exoMediaItem = Media3MediaItem.Builder()
                .setUri(mediaUri)
                .setMediaMetadata(metadataBuilder.build())
                .build()

            _currentMedia.value = mediaItem
            updatePlaybackState(isLoading = true, error = null)

            val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
                .setDataSourceFactory(exoPlayerCacheFactory.createCacheDataSourceFactory(headers))
            player.setMediaSource(mediaSourceFactory.createMediaSource(exoMediaItem))
            mediaSessionManager.updateMetadata(
                title = mediaItem.title,
                artist = mediaItem.author,
                duration = 0
            )
            player.prepare()
            true
        } catch (e: Exception) {
            updatePlaybackState(
                isPlaying = false,
                isLoading = false,
                error = "Failed to prepare media: ${e.message}"
            )
            false
        }
    }

    fun play() {
        val player = exoPlayer ?: ensurePlayer()
        try {
            player.playWhenReady = true
            player.play()
            updatePlaybackState(isPlaying = true, error = null)
            startProgressTracking()
        } catch (e: Exception) {
            updatePlaybackState(isPlaying = false, error = "Failed to start playback: ${e.message}")
        }
    }

    fun pause() {
        val player = exoPlayer ?: return
        try {
            stopProgressTracking()
            flushCurrentProgress(force = true)
            player.pause()
            updatePlaybackState(isPlaying = false)
        } catch (e: Exception) {
            updatePlaybackState(error = "Failed to pause playback: ${e.message}")
        }
    }

    fun stop() {
        val player = exoPlayer ?: return
        try {
            stopProgressTracking()
            flushCurrentProgress(force = true)
            player.stop()
            updatePlaybackState(isPlaying = false, isLoading = false)
        } catch (e: Exception) {
            updatePlaybackState(error = "Failed to stop playback: ${e.message}")
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        try {
            val coercedPosition = positionMs.coerceAtLeast(0L)
            player.seekTo(coercedPosition)
            val media = _currentMedia.value
            if (media != null) {
                scheduleProgressPersist(
                    mediaItem = media,
                    positionMs = coercedPosition,
                    durationMs = getDuration(),
                    force = false
                )
            }
        } catch (e: Exception) {
            updatePlaybackState(error = "Failed to seek: ${e.message}")
        }
    }

    fun getCurrentPosition(): Long {
        val player = exoPlayer ?: return 0L
        return try {
            player.currentPosition.takeIf { it != C.TIME_UNSET } ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    fun getDuration(): Long {
        val player = exoPlayer ?: return 0L
        return try {
            player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    fun release() {
        stopProgressTracking()
        flushCurrentProgress(force = true)
        val currentPlayer = exoPlayer
        releaseCurrentPlayer()
        _currentMedia.value = null
        lastPersistedAtMs = 0L
        updatePlaybackState(isPlaying = false, isLoading = false, error = null)
        val sessionPlayer = mediaSessionManager.getMediaSession()?.player
        if (currentPlayer != null && sessionPlayer === currentPlayer) {
            mediaSessionManager.releaseSession()
            MediaNotificationService.stop(context)
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        val existing = exoPlayer
        if (existing != null) {
            return existing
        }

        val player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(exoPlayerCacheFactory.createCacheDataSourceFactory())
            )
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setUsage(C.USAGE_MEDIA)
                        .build(),
                    true
                )
                setHandleAudioBecomingNoisy(true)
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> updatePlaybackState(isLoading = true)
                            Player.STATE_READY -> {
                                updatePlaybackState(isLoading = false, isPlaying = isPlaying)
                                MediaNotificationService.start(context)
                            }
                            Player.STATE_ENDED -> {
                                stopProgressTracking()
                                flushCurrentProgress(force = true, markCompleted = true)
                                updatePlaybackState(isPlaying = false, isLoading = false)
                            }
                            Player.STATE_IDLE -> {
                                stopProgressTracking()
                                updatePlaybackState(isPlaying = false, isLoading = false)
                            }
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePlaybackState(isPlaying = isPlaying)
                        if (isPlaying) {
                            startProgressTracking()
                        } else {
                            stopProgressTracking()
                            flushCurrentProgress(force = true)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        stopProgressTracking()
                        flushCurrentProgress(force = true)
                        updatePlaybackState(
                            isPlaying = false,
                            isLoading = false,
                            error = error.localizedMessage
                        )
                    }
                })
            }

        exoPlayer = player
        mediaSessionManager.setPlayer(player, MediaNotificationService::class.java)
        return player
    }

    private fun releaseCurrentPlayer() {
        try {
            exoPlayer?.release()
        } catch (e: Exception) {
            // Ignore release errors
            Log.w("UniversalMediaPlayerService", "Error releasing player resources", e)
        } finally {
            exoPlayer = null
        }
    }

    private fun startProgressTracking() {
        if (progressTrackingJob?.isActive == true) return
        progressTrackingJob = persistScope.launch(ioDispatcher) {
            while (isActive) {
                delay(PROGRESS_PERSIST_INTERVAL_MS)
                val snapshot = withContext(mainDispatcherProvider()) {
                    val media = _currentMedia.value ?: return@withContext null
                    val playing = exoPlayer?.isPlaying == true || _playbackState.value.isPlaying
                    if (!playing) return@withContext null
                    Triple(media, getCurrentPosition(), getDuration())
                } ?: continue

                persistProgressSnapshot(
                    mediaItem = snapshot.first,
                    positionMs = snapshot.second,
                    durationMs = snapshot.third,
                    force = false,
                    markCompleted = false
                )
            }
        }
    }

    private fun stopProgressTracking() {
        progressTrackingJob?.cancel()
        progressTrackingJob = null
    }

    private fun flushCurrentProgress(force: Boolean, markCompleted: Boolean = false) {
        val media = _currentMedia.value ?: return
        val durationMs = getDuration()
        val positionMs = if (markCompleted && durationMs > 0L) durationMs else getCurrentPosition()
        scheduleProgressPersist(
            mediaItem = media,
            positionMs = positionMs,
            durationMs = durationMs,
            force = force,
            markCompleted = markCompleted
        )
    }

    internal fun scheduleProgressPersist(
        mediaItem: MediaItem,
        positionMs: Long,
        durationMs: Long,
        force: Boolean,
        markCompleted: Boolean = false
    ) {
        persistScope.launch(ioDispatcher) {
            persistProgressSnapshot(
                mediaItem = mediaItem,
                positionMs = positionMs,
                durationMs = durationMs,
                force = force,
                markCompleted = markCompleted
            )
        }
    }

    internal suspend fun persistProgressSnapshot(
        mediaItem: MediaItem,
        positionMs: Long,
        durationMs: Long,
        force: Boolean,
        markCompleted: Boolean = false
    ): Boolean {
        val now = clock()
        if (!force && lastPersistedAtMs > 0L && (now - lastPersistedAtMs) < PROGRESS_PERSIST_INTERVAL_MS) {
            return false
        }

        val safeDuration = durationMs.coerceAtLeast(0L)
        val safePosition = positionMs.coerceAtLeast(0L)
        val rawPercentage = if (safeDuration > 0L) {
            (safePosition.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val completed = markCompleted || (safeDuration > 0L && rawPercentage >= COMPLETION_THRESHOLD)
        val finalPercentage = if (completed) 1f else rawPercentage

        val progress = MediaProgress(
            mediaItemId = mediaItem.itemId.toString(),
            mediaType = mediaItem.mediaType,
            positionMs = safePosition,
            durationMs = safeDuration,
            percentage = finalPercentage,
            isCompleted = completed,
            lastUpdated = now
        )

        return try {
            withContext(ioDispatcher) {
                unifiedProgressRepository.upsertProgress(
                    progress = progress,
                    actionType = if (completed) {
                        UnifiedProgressRepository.ACTION_STOP
                    } else {
                        UnifiedProgressRepository.ACTION_PROGRESS
                    }
                )
            }
            lastPersistedAtMs = now
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist media progress for item ${mediaItem.itemId}", e)
            false
        }
    }

    private fun updatePlaybackState(
        isPlaying: Boolean? = null,
        isLoading: Boolean? = null,
        error: String? = _playbackState.value.error
    ) {
        val current = _playbackState.value
        _playbackState.value = current.copy(
            isPlaying = isPlaying ?: current.isPlaying,
            isLoading = isLoading ?: current.isLoading,
            error = error
        )
    }

    companion object {
        private const val TAG = "UniversalMediaPlayerService"
        internal const val PROGRESS_PERSIST_INTERVAL_MS = 5_000L
        internal const val COMPLETION_THRESHOLD = 0.98f
    }
}

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null
) {
    val hasError: Boolean get() = error != null
    val canPlay: Boolean get() = !isLoading && !hasError
}
