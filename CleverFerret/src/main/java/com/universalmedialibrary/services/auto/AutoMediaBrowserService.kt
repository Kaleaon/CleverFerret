package com.universalmedialibrary.services.auto

import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.net.toUri
import androidx.media.MediaBrowserServiceCompat
import com.universalmedialibrary.R
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

/**
 * Android Auto MediaBrowserService
 *
 * Provides media browsing and playback control for Android Auto
 */
@AndroidEntryPoint
class AutoMediaBrowserService : MediaBrowserServiceCompat() {

    @Inject
    lateinit var mediaItemDao: MediaItemDao

    @Inject
    lateinit var exoPlayerService: ExoPlayerService

    @Inject
    lateinit var musicPlayerService: com.universalmedialibrary.services.music.AdvancedMusicPlayerService

    internal lateinit var mediaSession: MediaSessionCompat
    private val serviceJob = SupervisorJob()
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    companion object {
        private const val TAG = "AutoMediaBrowserService"

        // Media IDs
        const val MEDIA_ID_ROOT = "__ROOT__"
        const val MEDIA_ID_MUSIC = "__MUSIC__"
        const val MEDIA_ID_AUDIOBOOKS = "__AUDIOBOOKS__"
        const val MEDIA_ID_PODCASTS = "__PODCASTS__"
        const val MEDIA_ID_PLAYLISTS = "__PLAYLISTS__"
        const val MEDIA_ID_RECENT = "__RECENT__"
        const val MEDIA_ID_FAVORITES = "__FAVORITES__"

        const val ITEM_ID_PREFIX = "item_"

        // Canonical playable audio mediaType sets for Android Auto
        val MUSIC_MEDIA_TYPES = listOf("AUDIO", "MUSIC_TRACK", "MUSIC")
        val AUDIOBOOK_MEDIA_TYPES = listOf("AUDIOBOOK")
        val PODCAST_MEDIA_TYPES = listOf("PODCAST")
        val PLAYABLE_AUDIO_MEDIA_TYPES = listOf(
            "AUDIO",
            "MUSIC_TRACK",
            "MUSIC",
            "AUDIOBOOK",
            "PODCAST"
        )
        private val PLAYABLE_AUDIO_MEDIA_TYPE_SET = PLAYABLE_AUDIO_MEDIA_TYPES.toSet()

        const val CATEGORY_ITEM_LIMIT = 100
        const val RECENT_ITEM_LIMIT = 50
        const val FAVORITE_ITEM_LIMIT = 100
        const val SEARCH_RESULT_LIMIT = 10

        private const val DEFAULT_PLAYBACK_ACTIONS =
            PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SEEK_TO

        fun isPlayableAudioType(mediaType: String): Boolean =
            mediaType.uppercase(Locale.ROOT) in PLAYABLE_AUDIO_MEDIA_TYPE_SET

        fun isPlayableAudioItem(mediaItem: MediaItem): Boolean =
            mediaItem.isAvailable && isPlayableAudioType(mediaItem.mediaType)
    }

    override fun onCreate() {
        super.onCreate()

        // Create MediaSession
        mediaSession = MediaSessionCompat(this, TAG).apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(createMediaSessionCallback())
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
                    .setActions(
                        PlaybackStateCompat.ACTION_PLAY or
                            PlaybackStateCompat.ACTION_PAUSE or
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackStateCompat.ACTION_STOP
                    )
                    .build()
            )
            isActive = true
        }

        sessionToken = mediaSession.sessionToken
        observeExoPlayerErrors()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
        if (::mediaSession.isInitialized) {
            mediaSession.release()
        }
    }

    internal fun createMediaSessionCallback(): MediaSessionCompat.Callback = MediaSessionCallback()

    internal fun observeExoPlayerErrors() {
        serviceScope.launch {
            exoPlayerService.playerState
                .map { it.error }
                .distinctUntilChanged()
                .collect { errorMessage ->
                    if (!errorMessage.isNullOrBlank()) {
                        Log.e(TAG, "ExoPlayer playback error: $errorMessage")
                        emitErrorState(
                            errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                            errorMessage = errorMessage
                        )
                    }
                }
        }
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        // Allow all clients to browse
        return BrowserRoot(MEDIA_ID_ROOT, null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        result.detach()

        serviceScope.launch {
            try {
                val items = when (parentId) {
                    MEDIA_ID_ROOT -> getRootMenu()
                    MEDIA_ID_MUSIC -> getMusicItems()
                    MEDIA_ID_AUDIOBOOKS -> getAudiobookItems()
                    MEDIA_ID_PODCASTS -> getPodcastItems()
                    MEDIA_ID_RECENT -> getRecentItems()
                    MEDIA_ID_FAVORITES -> getFavoriteItems()
                    else -> loadChildrenForItemId(parentId)
                }
                result.sendResult(items.toMutableList())
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load children for parentId=$parentId", e)
                emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                    errorMessage = "Unable to load media library"
                )
                result.sendResult(mutableListOf())
            }
        }
    }

    private suspend fun loadChildrenForItemId(parentId: String): List<MediaBrowserCompat.MediaItem> {
        if (!parentId.startsWith(ITEM_ID_PREFIX)) {
            return emptyList()
        }
        val itemId = parentId.removePrefix(ITEM_ID_PREFIX).toLongOrNull() ?: return emptyList()
        return getMediaItemById(itemId)
    }

    private fun getRootMenu(): List<MediaBrowserCompat.MediaItem> {
        return listOf(
            createBrowsableMediaItem(
                MEDIA_ID_RECENT,
                "Recently Played",
                "Your recent audio",
                null
            ),
            createBrowsableMediaItem(
                MEDIA_ID_FAVORITES,
                "Favorites",
                "Your favorite audio",
                null
            ),
            createBrowsableMediaItem(
                MEDIA_ID_MUSIC,
                "Music",
                "Music library",
                null
            ),
            createBrowsableMediaItem(
                MEDIA_ID_AUDIOBOOKS,
                "Audiobooks",
                "Audiobook library",
                null
            ),
            createBrowsableMediaItem(
                MEDIA_ID_PODCASTS,
                "Podcasts",
                "Podcast library",
                null
            )
        )
    }

    private suspend fun getMusicItems(): List<MediaBrowserCompat.MediaItem> {
        val items = withContext(ioDispatcher) {
            mediaItemDao.getMediaItemsByTypes(MUSIC_MEDIA_TYPES, limit = CATEGORY_ITEM_LIMIT)
        }
        return items.mapNotNull { createPlayableMediaItem(it) }
    }

    private suspend fun getAudiobookItems(): List<MediaBrowserCompat.MediaItem> {
        val items = withContext(ioDispatcher) {
            mediaItemDao.getMediaItemsByTypes(AUDIOBOOK_MEDIA_TYPES, limit = CATEGORY_ITEM_LIMIT)
        }
        return items.mapNotNull { createPlayableMediaItem(it) }
    }

    private suspend fun getPodcastItems(): List<MediaBrowserCompat.MediaItem> {
        val items = withContext(ioDispatcher) {
            mediaItemDao.getMediaItemsByTypes(PODCAST_MEDIA_TYPES, limit = CATEGORY_ITEM_LIMIT)
        }
        return items.mapNotNull { createPlayableMediaItem(it) }
    }

    private suspend fun getRecentItems(): List<MediaBrowserCompat.MediaItem> {
        val items = withContext(ioDispatcher) {
            mediaItemDao.getRecentMediaItemsByTypes(PLAYABLE_AUDIO_MEDIA_TYPES, limit = RECENT_ITEM_LIMIT)
        }
        return items.mapNotNull { createPlayableMediaItem(it) }
    }

    private suspend fun getFavoriteItems(): List<MediaBrowserCompat.MediaItem> {
        val favorites = withContext(ioDispatcher) {
            mediaItemDao.getFavoriteMediaItemsByTypes(PLAYABLE_AUDIO_MEDIA_TYPES, limit = FAVORITE_ITEM_LIMIT)
        }
        return favorites.mapNotNull { createPlayableMediaItem(it) }
    }

    private suspend fun getMediaItemById(itemId: Long): List<MediaBrowserCompat.MediaItem> {
        val item = withContext(ioDispatcher) {
            mediaItemDao.getMediaItemById(itemId)
        }
        return item?.let { createPlayableMediaItem(it) }?.let { listOf(it) } ?: emptyList()
    }

    private fun createBrowsableMediaItem(
        mediaId: String,
        title: String,
        subtitle: String,
        iconUri: Uri?
    ): MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIconUri(iconUri)
            .build()

        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    internal fun createPlayableMediaItem(mediaItem: MediaItem): MediaBrowserCompat.MediaItem? {
        if (!isPlayableAudioItem(mediaItem)) {
            return null
        }

        val description = MediaDescriptionCompat.Builder()
            .setMediaId("$ITEM_ID_PREFIX${mediaItem.itemId}")
            .setTitle(resolveDisplayTitle(mediaItem))
            .setSubtitle(resolveDisplaySubtitle(mediaItem))
            .setMediaUri(mediaItem.filePath.toUri())
            .setIconUri(
                Uri.parse("android.resource://$packageName/${R.drawable.ic_ferret_blue_bitmap}")
            )
            .setExtras(Bundle().apply {
                putLong("itemId", mediaItem.itemId)
                putString("mediaType", mediaItem.mediaType)
                putLong("fileSize", mediaItem.fileSize)
            })
            .build()

        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    private fun resolveDisplayTitle(mediaItem: MediaItem): String =
        mediaItem.title.ifBlank { mediaItem.fileName }

    private fun resolveDisplaySubtitle(mediaItem: MediaItem): String =
        mediaItem.creator?.takeIf { it.isNotBlank() } ?: mediaItem.mediaType

    private fun emitErrorState(errorCode: Int, errorMessage: String) {
        if (!::mediaSession.isInitialized) return
        val position = exoPlayerService.getCurrentPosition()
        val playbackState = PlaybackStateCompat.Builder()
            .setState(PlaybackStateCompat.STATE_ERROR, position, 0f)
            .setErrorMessage(errorCode, errorMessage)
            .setActions(DEFAULT_PLAYBACK_ACTIONS)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    private inner class MediaSessionCallback : MediaSessionCompat.Callback() {

        override fun onPlay() {
            exoPlayerService.play()
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
        }

        override fun onPause() {
            exoPlayerService.pause()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        }

        override fun onStop() {
            exoPlayerService.stop()
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }

        override fun onSkipToNext() {
            // Use the music player's queue management
            musicPlayerService.skipNext()
            updatePlaybackState(PlaybackStateCompat.STATE_SKIPPING_TO_NEXT)
        }

        override fun onSkipToPrevious() {
            // Use the music player's queue management
            musicPlayerService.skipPrevious()
            updatePlaybackState(PlaybackStateCompat.STATE_SKIPPING_TO_PREVIOUS)
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            // Handle voice search from Android Auto
            val trimmedQuery = query?.trim()
            if (trimmedQuery.isNullOrEmpty()) {
                onPlay()
                return
            }

            serviceScope.launch {
                try {
                    val searchResults = withContext(ioDispatcher) {
                        mediaItemDao.searchMediaItems(
                            query = "%$trimmedQuery%",
                            mediaTypes = PLAYABLE_AUDIO_MEDIA_TYPES,
                            minRating = null,
                            maxRating = null,
                            isFavorite = null,
                            limit = SEARCH_RESULT_LIMIT
                        )
                    }
                    val item = searchResults.firstOrNull { isPlayableAudioItem(it) }
                    if (item != null) {
                        playAudioItem(item)
                    } else {
                        emitErrorState(
                            errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                            errorMessage = "No playable audio found for \"$trimmedQuery\""
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Voice search failed for query=$trimmedQuery", e)
                    emitErrorState(
                        errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                        errorMessage = "Unable to search audio library"
                    )
                }
            }
        }

        override fun onSeekTo(pos: Long) {
            exoPlayerService.seekTo(pos)
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            val itemId = parseItemId(mediaId)
            if (itemId == null) {
                emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                    errorMessage = "Invalid media item"
                )
                return
            }

            serviceScope.launch {
                try {
                    val item = withContext(ioDispatcher) {
                        mediaItemDao.getMediaItemById(itemId)
                    }
                    handlePlayItemResult(item)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load media item id=$itemId", e)
                    emitErrorState(
                        errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                        errorMessage = "Unable to play selected item"
                    )
                }
            }
        }

        override fun onPlayFromUri(uri: Uri?, extras: Bundle?) {
            if (uri == null) {
                emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                    errorMessage = "Invalid media URI"
                )
                return
            }
            exoPlayerService.loadMediaWithSession(
                mediaPath = uri.toString(),
                title = "Media"
            )
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
        }

        private fun parseItemId(mediaId: String?): Long? {
            if (mediaId.isNullOrBlank() || !mediaId.startsWith(ITEM_ID_PREFIX)) {
                return null
            }
            return mediaId.removePrefix(ITEM_ID_PREFIX).toLongOrNull()
        }

        private fun handlePlayItemResult(mediaItem: MediaItem?) {
            when {
                mediaItem == null -> emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                    errorMessage = "Media item not found"
                )
                !isPlayableAudioType(mediaItem.mediaType) -> emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_NOT_SUPPORTED,
                    errorMessage = "This item cannot be played in Android Auto"
                )
                !mediaItem.isAvailable -> emitErrorState(
                    errorCode = PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                    errorMessage = "Media item is currently unavailable"
                )
                else -> playAudioItem(mediaItem)
            }
        }

        private fun playAudioItem(mediaItem: MediaItem) {
            val displayTitle = resolveDisplayTitle(mediaItem)
            exoPlayerService.loadMediaWithSession(
                mediaPath = mediaItem.filePath,
                title = displayTitle,
                artist = mediaItem.creator
            )
            updateMediaMetadata(mediaItem)
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
        }

        private fun updatePlaybackState(state: Int) {
            if (!::mediaSession.isInitialized) return
            val position = exoPlayerService.getCurrentPosition()
            val playbackState = PlaybackStateCompat.Builder()
                .setState(state, position, 1.0f)
                .setActions(DEFAULT_PLAYBACK_ACTIONS)
                .build()

            mediaSession.setPlaybackState(playbackState)
        }

        private fun updateMediaMetadata(mediaItem: MediaItem) {
            if (!::mediaSession.isInitialized) return
            val displayTitle = resolveDisplayTitle(mediaItem)
            val displaySubtitle = resolveDisplaySubtitle(mediaItem)
            val builder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "$ITEM_ID_PREFIX${mediaItem.itemId}")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, displayTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, displaySubtitle)
            mediaItem.creator?.takeIf { it.isNotBlank() }?.let { creator ->
                builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, creator)
            }

            mediaSession.setMetadata(builder.build())
        }
    }
}
