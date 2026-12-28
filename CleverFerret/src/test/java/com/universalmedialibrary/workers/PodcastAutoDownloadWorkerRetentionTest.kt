package com.universalmedialibrary.workers

import android.content.Context
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.PodcastDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.PodcastSubscriptionDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastSubscriptionEntity
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.PodcastDownloadManager
import com.universalmedialibrary.services.podcast.PodcastOperationResult
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastAutoDownloadWorkerRetentionTest {

    companion object {
        private const val WIFI_PODCAST_ID = 20L
        private const val CELLULAR_PODCAST_ID = 21L
        private const val ARCHIVE_PODCAST_ID = 22L
        private const val EPISODE_ID = 301L
        private const val KEEP_FIVE = 5
        private const val DOWNLOAD_LIMIT_THREE = 3
        private const val PUBLISH_DATE = 4000L
    }

    @MockK
    lateinit var context: Context

    @MockK
    lateinit var workerParams: WorkerParameters

    @MockK
    lateinit var subscriptionDao: PodcastSubscriptionDao

    @MockK
    lateinit var podcastRepository: PodcastRepository

    @MockK
    lateinit var episodeDao: PodcastEpisodeDao

    @MockK
    lateinit var podcastDao: PodcastDao

    @MockK
    lateinit var downloadManager: PodcastDownloadManager

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        every { workerParams.id } returns UUID.randomUUID()
        every { workerParams.runAttemptCount } returns 0
    }

    @Test
    fun `doWork skips downloads on metered network when downloadWifiOnly is true and runs cleanup`() = runTest {
        val subscription = PodcastSubscriptionEntity(
            podcastId = WIFI_PODCAST_ID,
            subscribedAt = System.currentTimeMillis(),
            autoDownload = true,
            isActive = true,
            downloadLimit = DOWNLOAD_LIMIT_THREE
        )
        val podcast = PodcastEntity(
            id = WIFI_PODCAST_ID,
            title = "Wi-Fi Show",
            feedUrl = "https://example.com/wifi.xml",
            autoDownload = true,
            downloadWifiOnly = true,
            keepEpisodes = KEEP_FIVE,
            autoDelete = true
        )
        coEvery { subscriptionDao.getAutoDownloadActiveSubscriptions() } returns listOf(subscription)
        coEvery { podcastRepository.refreshPodcast(WIFI_PODCAST_ID) } returns PodcastOperationResult.Success("Refreshed")
        every { podcastDao.getPodcastById(WIFI_PODCAST_ID) } returns flowOf(podcast)

        val worker = PodcastAutoDownloadWorker(
            context,
            workerParams,
            subscriptionDao,
            podcastRepository,
            episodeDao,
            podcastDao,
            downloadManager
        ).apply {
            isOnUnmeteredNetwork = { false }
        }

        val result = worker.doWork()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 0) { downloadManager.downloadEpisode(any(), any(), any(), any()) }
        coVerify(exactly = 0) { downloadManager.downloadEpisode(any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { episodeDao.cleanupOldEpisodes(WIFI_PODCAST_ID, KEEP_FIVE) }
    }

    @Test
    fun `doWork allows metered downloads when downloadWifiOnly is false and skips cleanup when autoDelete is false`() = runTest {
        val subscription = PodcastSubscriptionEntity(
            podcastId = CELLULAR_PODCAST_ID,
            subscribedAt = System.currentTimeMillis(),
            autoDownload = true,
            isActive = true,
            downloadLimit = 1
        )
        val podcast = PodcastEntity(
            id = CELLULAR_PODCAST_ID,
            title = "Cellular Show",
            feedUrl = "https://example.com/cell.xml",
            autoDownload = true,
            downloadWifiOnly = false,
            keepEpisodes = KEEP_FIVE,
            autoDelete = false
        )
        val episode = PodcastEpisodeEntity(
            id = EPISODE_ID,
            podcastId = CELLULAR_PODCAST_ID,
            guid = "guid-301",
            title = "Cellular Episode",
            audioUrl = "https://example.com/cell.mp3",
            publishDate = PUBLISH_DATE
        )
        coEvery { subscriptionDao.getAutoDownloadActiveSubscriptions() } returns listOf(subscription)
        coEvery { podcastRepository.refreshPodcast(CELLULAR_PODCAST_ID) } returns PodcastOperationResult.Success("Refreshed")
        every { podcastDao.getPodcastById(CELLULAR_PODCAST_ID) } returns flowOf(podcast)
        coEvery { episodeDao.getUndownloadedEpisodesByPodcast(CELLULAR_PODCAST_ID, 1) } returns listOf(episode)
        every { downloadManager.downloadEpisode(any(), any(), any(), any(), any()) } returns 1L

        val worker = PodcastAutoDownloadWorker(
            context,
            workerParams,
            subscriptionDao,
            podcastRepository,
            episodeDao,
            podcastDao,
            downloadManager
        ).apply {
            isOnUnmeteredNetwork = { false }
        }

        val result = worker.doWork()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 1) {
            downloadManager.downloadEpisode(
                episodeId = EPISODE_ID,
                audioUrl = "https://example.com/cell.mp3",
                episodeTitle = "Cellular Episode",
                podcastTitle = "Cellular Show",
                wifiOnly = false
            )
        }
        coVerify(exactly = 0) { episodeDao.cleanupOldEpisodes(any(), any()) }
    }

    @Test
    fun `doWork skips cleanupOldEpisodes when keepEpisodes is keep-all (-1)`() = runTest {
        val subscription = PodcastSubscriptionEntity(
            podcastId = ARCHIVE_PODCAST_ID,
            subscribedAt = System.currentTimeMillis(),
            autoDownload = true,
            isActive = true,
            downloadLimit = 1
        )
        val podcast = PodcastEntity(
            id = ARCHIVE_PODCAST_ID,
            title = "Archive Show",
            feedUrl = "https://example.com/archive.xml",
            autoDownload = true,
            downloadWifiOnly = true,
            keepEpisodes = -1,
            autoDelete = true
        )
        coEvery { subscriptionDao.getAutoDownloadActiveSubscriptions() } returns listOf(subscription)
        coEvery { podcastRepository.refreshPodcast(ARCHIVE_PODCAST_ID) } returns PodcastOperationResult.Success("Refreshed")
        every { podcastDao.getPodcastById(ARCHIVE_PODCAST_ID) } returns flowOf(podcast)
        coEvery { episodeDao.getUndownloadedEpisodesByPodcast(ARCHIVE_PODCAST_ID, 1) } returns emptyList()

        val worker = PodcastAutoDownloadWorker(
            context,
            workerParams,
            subscriptionDao,
            podcastRepository,
            episodeDao,
            podcastDao,
            downloadManager
        ).apply {
            isOnUnmeteredNetwork = { true }
        }

        val result = worker.doWork()

        assertThat(result).isEqualTo(Result.success())
        coVerify(exactly = 0) { episodeDao.cleanupOldEpisodes(any(), any()) }
    }
}
