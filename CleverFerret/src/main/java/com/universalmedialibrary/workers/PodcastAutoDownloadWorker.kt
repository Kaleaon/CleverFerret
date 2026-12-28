package com.universalmedialibrary.workers

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.local.dao.PodcastDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.PodcastSubscriptionDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastSubscriptionEntity
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.firstOrNull

/**
 * Dedicated background worker for automatically refreshing podcast feeds and downloading new episodes.
 */
@HiltWorker
class PodcastAutoDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val subscriptionDao: PodcastSubscriptionDao,
    private val podcastRepository: PodcastRepository,
    private val episodeDao: PodcastEpisodeDao,
    private val podcastDao: PodcastDao,
    private val downloadManager: PodcastDownloadManager
) : CoroutineWorker(context, params) {

    internal var isOnUnmeteredNetwork: () -> Boolean = { checkUnmeteredNetwork(context) }

    override suspend fun doWork(): Result {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.PODCAST_AUTO_DOWNLOAD,
                state = JobExecutionState.RUNNING,
                jobId = id.toString(),
                message = "Podcast auto-download started"
            )
        )

        return try {
            val autoDownloadSubscriptions = subscriptionDao.getAutoDownloadActiveSubscriptions()
            var totalEnqueued = 0

            for (subscription in autoDownloadSubscriptions) {
                totalEnqueued += processSubscription(subscription)
            }

            JobStatusBus.publish(
                JobStatusEvent(
                    contractType = JobContractType.PODCAST_AUTO_DOWNLOAD,
                    state = JobExecutionState.SUCCEEDED,
                    jobId = id.toString(),
                    message = "Podcast auto-download completed",
                    progress = totalEnqueued
                )
            )

            Result.success()
        } catch (e: Exception) {
            JobStatusBus.publish(
                JobStatusEvent(
                    contractType = JobContractType.PODCAST_AUTO_DOWNLOAD,
                    state = JobExecutionState.FAILED,
                    jobId = id.toString(),
                    message = e.message ?: "Podcast auto-download failed"
                )
            )

            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    private suspend fun processSubscription(subscription: PodcastSubscriptionEntity): Int {
        runCatching {
            podcastRepository.refreshPodcast(subscription.podcastId)
        }

        val podcast = podcastDao.getPodcastById(subscription.podcastId).firstOrNull()
        val podcastTitle = podcast?.title ?: "Podcast #${subscription.podcastId}"
        val wifiOnly = podcast?.downloadWifiOnly ?: subscription.downloadWifiOnly
        var enqueued = 0

        if (!wifiOnly || isOnUnmeteredNetwork()) {
            val limit = if (subscription.downloadLimit > 0) {
                subscription.downloadLimit
            } else {
                DEFAULT_DOWNLOAD_LIMIT
            }
            val undownloadedEpisodes = episodeDao.getUndownloadedEpisodesByPodcast(
                subscription.podcastId,
                limit
            )
            for (episode in undownloadedEpisodes) {
                if (episode.audioUrl.isNotBlank()) {
                    enqueueEpisode(episode, podcastTitle, wifiOnly)
                    enqueued++
                }
            }
        }

        if (podcast != null && podcast.autoDelete && podcast.keepEpisodes > 0) {
            episodeDao.cleanupOldEpisodes(podcast.id, podcast.keepEpisodes)
        }
        return enqueued
    }

    private fun enqueueEpisode(
        episode: PodcastEpisodeEntity,
        podcastTitle: String,
        wifiOnly: Boolean
    ) {
        if (wifiOnly) {
            downloadManager.downloadEpisode(
                episodeId = episode.id,
                audioUrl = episode.audioUrl,
                episodeTitle = episode.title,
                podcastTitle = podcastTitle
            )
        } else {
            downloadManager.downloadEpisode(
                episodeId = episode.id,
                audioUrl = episode.audioUrl,
                episodeTitle = episode.title,
                podcastTitle = podcastTitle,
                wifiOnly = false
            )
        }
    }

    private fun checkUnmeteredNetwork(context: Context): Boolean = runCatching {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching true
        val activeNetwork = connectivityManager.activeNetwork ?: return@runCatching false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return@runCatching false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(true)

    companion object {
        const val UNIQUE_WORK_NAME = "podcast_auto_download"
        private const val DEFAULT_DOWNLOAD_LIMIT = 5
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
