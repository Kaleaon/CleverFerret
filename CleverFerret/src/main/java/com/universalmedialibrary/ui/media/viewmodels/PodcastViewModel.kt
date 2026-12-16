package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastPlaybackController
import com.universalmedialibrary.services.podcast.PodcastPlaybackControllerState
import com.universalmedialibrary.services.podcast.PodcastService
import com.universalmedialibrary.services.podcast.Podcast as DomainPodcast
import com.universalmedialibrary.services.podcast.PodcastEpisode as DomainEpisode
import com.universalmedialibrary.ui.media.screens.PodcastEpisode
import com.universalmedialibrary.ui.media.screens.PodcastScreenState
import com.universalmedialibrary.ui.media.screens.PodcastShow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import com.universalmedialibrary.utils.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ViewModel for Clean media-centric Podcast Screen
 */
@HiltViewModel
class PodcastViewModel @Inject constructor(
    private val podcastRepository: PodcastRepository,
    private val episodeDao: PodcastEpisodeDao,
    private val downloadManager: PodcastDownloadManager,
    private val podcastService: PodcastService,
    private val playbackController: PodcastPlaybackController
) : ViewModel() {

    private companion object {
        const val STATE_SUBSCRIPTION_TIMEOUT_MS = 5_000L
        const val MAX_REMAINING_PROGRESS = 0.999f
        const val SECONDS_PER_HOUR = 3600L
        const val SECONDS_PER_MINUTE = 60L
    }

    private val isLoading = MutableStateFlow(true)

    val downloadProgress = downloadManager.downloadProgress
    val pendingPinChallenge: StateFlow<Any?> = MutableStateFlow(null).asStateFlow()
    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    private data class Snapshot(
        val podcasts: List<DomainPodcast>,
        val newEpisodes: List<DomainEpisode>,
        val queuedEpisodes: List<DomainEpisode>,
        val downloadedEpisodes: List<DomainEpisode>
    )

    val uiState: StateFlow<PodcastScreenState> =
        combine(
            combine(
                podcastRepository.getSubscribedPodcasts(),
                podcastRepository.getNewEpisodes(),
                podcastRepository.getQueuedEpisodes(),
                podcastRepository.getDownloadedEpisodes()
            ) { podcasts, newEpisodes, queuedEpisodes, downloadedEpisodes ->
                Snapshot(
                    podcasts = podcasts,
                    newEpisodes = newEpisodes,
                    queuedEpisodes = queuedEpisodes,
                    downloadedEpisodes = downloadedEpisodes
                )
            },
            playbackController.state,
            isLoading
        ) { snapshot, playbackState, loading ->
            val podcastsById = snapshot.podcasts.associateBy { it.id }
            val newCountByPodcast = snapshot.newEpisodes.groupingBy { it.podcastId }.eachCount()

            val shows = snapshot.podcasts
                .sortedBy { it.title.lowercase(Locale.getDefault()) }
                .map { podcast ->
                    podcast.toUiShow(unplayedCount = newCountByPodcast[podcast.id] ?: 0)
                }

            val latest = snapshot.newEpisodes
                .sortedByDescending { it.publishDate }
                .map { it.toUiEpisode(podcastsById, playbackState) }

            val queued = snapshot.queuedEpisodes
                .sortedWith(
                    compareBy<DomainEpisode> { it.queuePosition ?: Int.MAX_VALUE }
                        .thenByDescending { it.publishDate }
                )
                .map { it.toUiEpisode(podcastsById, playbackState) }

            val downloaded = snapshot.downloadedEpisodes
                .sortedByDescending { it.publishDate }
                .map { it.toUiEpisode(podcastsById, playbackState) }

            val nowPlayingEpisode = playbackState.toNowPlayingEpisode(podcastsById)

            PodcastScreenState(
                subscribedShows = shows,
                latestEpisodes = latest,
                queuedEpisodes = queued,
                downloadedEpisodes = downloaded,
                nowPlaying = nowPlayingEpisode,
                isLoading = loading
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STATE_SUBSCRIPTION_TIMEOUT_MS),
            initialValue = PodcastScreenState(isLoading = true)
        )

    init {
        // Mark as loaded once our flows begin emitting.
        viewModelScope.launch {
            isLoading.value = false
        }
    }

    fun playEpisode(episode: PodcastEpisode) {
        val episodeId = episode.id.toLongOrNull() ?: return
        playbackController.playEpisode(episodeId)
    }

    fun togglePlayPause() {
        playbackController.togglePlayPause()
    }

    fun seekForward() {
        playbackController.skipForward()
    }

    fun seekBackward() {
        playbackController.skipBackward()
    }
    
    fun downloadEpisode(episode: PodcastEpisode) {
        viewModelScope.launch {
            val episodeId = episode.id.toLongOrNull() ?: return@launch
            val audioUrl = episode.audioUrl?.takeIf { it.isNotBlank() } ?: return@launch
            downloadManager.downloadEpisode(
                episodeId = episodeId,
                audioUrl = audioUrl,
                episodeTitle = episode.title,
                podcastTitle = episode.showTitle
            )
        }
    }
    
    fun addToQueue(episode: PodcastEpisode) {
        viewModelScope.launch {
            val episodeId = episode.id.toLongOrNull() ?: return@launch
            val currentIds = uiState.value.queuedEpisodes.mapNotNull { it.id.toLongOrNull() }
            if (episodeId in currentIds) return@launch
            val updatedIds = currentIds + episodeId
            withContext(Dispatchers.IO) {
                episodeDao.updateQueuePositionsAtomically(updatedIds)
            }
        }
    }

    fun playNext(episode: PodcastEpisode) {
        viewModelScope.launch {
            val episodeId = episode.id.toLongOrNull() ?: return@launch
            val currentIds = uiState.value.queuedEpisodes
                .mapNotNull { it.id.toLongOrNull() }
                .filterNot { it == episodeId }
            val activeId = playbackController.state.value.episode?.id
            val insertIndex = if (activeId != null && currentIds.firstOrNull() == activeId) 1 else 0
            val updatedIds = currentIds.toMutableList().apply {
                add(insertIndex.coerceIn(0, size), episodeId)
            }
            withContext(Dispatchers.IO) {
                episodeDao.updateQueuePositionsAtomically(updatedIds)
            }
        }
    }

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val currentIds = uiState.value.queuedEpisodes
                .mapNotNull { it.id.toLongOrNull() }
                .toMutableList()
            if (fromIndex == toIndex || fromIndex !in currentIds.indices || toIndex !in currentIds.indices) {
                return@launch
            }
            val moved = currentIds.removeAt(fromIndex)
            currentIds.add(toIndex, moved)
            withContext(Dispatchers.IO) {
                episodeDao.updateQueuePositionsAtomically(currentIds)
            }
        }
    }

    fun removeFromQueue(episode: PodcastEpisode) {
        viewModelScope.launch {
            val episodeId = episode.id.toLongOrNull() ?: return@launch
            val remainingIds = uiState.value.queuedEpisodes
                .mapNotNull { it.id.toLongOrNull() }
                .filterNot { it == episodeId }
            withContext(Dispatchers.IO) {
                episodeDao.updateQueueStatus(id = episodeId, queued = false, position = null)
                if (remainingIds.isNotEmpty()) {
                    episodeDao.updateQueuePositionsAtomically(remainingIds)
                }
            }
        }
    }
    
    fun markAsPlayed(episode: PodcastEpisode) {
        viewModelScope.launch {
            val episodeId = episode.id.toLongOrNull() ?: return@launch
            episodeDao.markAsPlayed(episodeId)
        }
    }
    
    fun refreshFeeds() {
        viewModelScope.launch {
            isLoading.value = true
            try {
                val podcasts = podcastRepository.getSubscribedPodcasts().firstOrNull().orEmpty()
                for (podcast in podcasts) {
                    try {
                        podcastRepository.refreshPodcast(podcast.id)
                    } catch (e: Exception) {
                        android.util.Log.e("PodcastViewModel", "Failed to refresh podcast: ${podcast.title}", e)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("PodcastViewModel", "Failed to refresh feeds", e)
            } finally {
                isLoading.value = false
            }
        }
    }
    
    fun importOpml(opmlContent: String) {
        viewModelScope.launch {
            isLoading.value = true
            try {
                if (opmlContent.isBlank()) {
                    _userMessages.tryEmit("Failed to import OPML: File is empty")
                    return@launch
                }
                podcastService.importOPML(opmlContent)
                _userMessages.tryEmit("OPML imported successfully")
            } catch (e: Exception) {
                android.util.Log.e("PodcastViewModel", "Failed to import OPML", e)
                _userMessages.tryEmit("Failed to import OPML: ${e.message}")
            } finally {
                isLoading.value = false
            }
        }
    }
    
    suspend fun exportOpml(): String {
        return try {
            val podcasts = podcastRepository.getSubscribedPodcasts().firstOrNull().orEmpty()
            podcastService.exportToOPML(podcasts)
        } catch (e: Exception) {
            android.util.Log.e("PodcastViewModel", "Failed to export OPML", e)
            ""
        }
    }

    private fun DomainPodcast.toUiShow(unplayedCount: Int): PodcastShow {
        return PodcastShow(
            id = id.toString(),
            title = title,
            author = author ?: "Podcast",
            artworkUrl = imageUrl,
            description = description,
            episodeCount = episodeCount,
            unplayedCount = unplayedCount,
            lastUpdated = formatDate(lastUpdated)
        )
    }

    private fun DomainEpisode.toUiEpisode(
        podcastsById: Map<Long, DomainPodcast>,
        playbackState: PodcastPlaybackControllerState
    ): PodcastEpisode {
        val show = podcastsById[podcastId]
        val isActiveEpisode = playbackState.episode?.id == id
        val effectiveDuration = if (isActiveEpisode && playbackState.duration > 0L) {
            playbackState.duration
        } else {
            duration
        }
        val effectivePosition = if (isActiveEpisode) {
            playbackState.currentPosition.coerceAtLeast(0L)
        } else {
            playPosition
        }
        val durationString = formatDuration(effectiveDuration)
        val progress = if (effectiveDuration > 0L) {
            (effectivePosition.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val remaining = (effectiveDuration - effectivePosition).coerceAtLeast(0L)

        return PodcastEpisode(
            id = id.toString(),
            showId = podcastId.toString(),
            showTitle = show?.title ?: "Podcast",
            showArtworkUrl = show?.imageUrl ?: imageUrl,
            title = title,
            description = description,
            audioUrl = audioUrl,
            publishedDate = formatDate(publishDate),
            duration = durationString,
            progress = progress,
            remainingTime = if (progress in 0f..MAX_REMAINING_PROGRESS && remaining > 0L) {
                formatDuration(remaining)
            } else {
                null
            },
            isNew = isNew,
            isDownloaded = downloaded,
            isPlaying = isActiveEpisode && playbackState.isPlaying,
            fileSize = if (fileSize > 0) formatFileSize(fileSize) else null,
            playbackSpeed = if (isActiveEpisode) playbackState.playbackSpeed else null
        )
    }

    private fun PodcastPlaybackControllerState.toNowPlayingEpisode(
        podcastsById: Map<Long, DomainPodcast>
    ): PodcastEpisode? {
        val activeEpisode = episode ?: return null
        val show = podcast ?: podcastsById[activeEpisode.podcastId]
        val effectiveDuration = duration.takeIf { it > 0L } ?: activeEpisode.duration
        val effectivePosition = currentPosition.coerceAtLeast(0L)
        val progress = if (effectiveDuration > 0L) {
            (effectivePosition.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val remaining = (effectiveDuration - effectivePosition).coerceAtLeast(0L)

        return PodcastEpisode(
            id = activeEpisode.id.toString(),
            showId = activeEpisode.podcastId.toString(),
            showTitle = show?.title ?: "Podcast",
            showArtworkUrl = show?.imageUrl ?: activeEpisode.imageUrl,
            title = activeEpisode.title,
            description = activeEpisode.description,
            audioUrl = activeEpisode.audioUrl,
            publishedDate = formatDate(activeEpisode.publishDate),
            duration = formatDuration(effectiveDuration),
            progress = progress,
            remainingTime = if (progress in 0f..MAX_REMAINING_PROGRESS && remaining > 0L) {
                formatDuration(remaining)
            } else {
                null
            },
            isNew = activeEpisode.isNew,
            isDownloaded = activeEpisode.downloaded,
            isPlaying = isPlaying,
            fileSize = if (activeEpisode.fileSize > 0) formatFileSize(activeEpisode.fileSize) else null,
            playbackSpeed = playbackSpeed
        )
    }

    private fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0) return "0:00"
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / SECONDS_PER_HOUR
        val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val seconds = totalSeconds % SECONDS_PER_MINUTE
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }



    private fun formatDate(epochMs: Long): String {
        return try {
            SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(epochMs))
        } catch (_: Exception) {
            ""
        }
    }
}
