package com.universalmedialibrary.data.repository.podcast

import com.universalmedialibrary.data.local.dao.PodcastDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.PodcastSubscriptionDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastSubscriptionEntity
import com.universalmedialibrary.services.podcast.PodcastService
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import dagger.Lazy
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

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastRepositorySettingsTest {

    companion object {
        private const val PODCAST_ID = 7L
        private const val SPEED_1_5X = 1.5f
        private const val INTRO_SEC = 45
        private const val OUTRO_SEC = 30
        private const val KEEP_FIVE = 5
    }

    @MockK
    lateinit var podcastDao: PodcastDao

    @MockK
    lateinit var episodeDao: PodcastEpisodeDao

    @MockK
    lateinit var subscriptionDao: PodcastSubscriptionDao

    @MockK
    lateinit var podcastServiceLazy: Lazy<PodcastService>

    private lateinit var repository: PodcastRepository

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        repository = PodcastRepository(
            podcastDao = podcastDao,
            episodeDao = episodeDao,
            subscriptionDao = subscriptionDao,
            podcastService = podcastServiceLazy
        )
    }

    @Test
    fun `updateShowSettings updates PodcastDao atomically and syncs existing subscription autoDownload`() = runTest {
        val settings = PodcastShowSettings(
            playbackSpeed = SPEED_1_5X,
            skipIntro = INTRO_SEC,
            skipOutro = OUTRO_SEC,
            autoDownload = true,
            downloadWifiOnly = true,
            keepEpisodes = KEEP_FIVE,
            autoDelete = true
        )
        val existingSubscription = PodcastSubscriptionEntity(
            podcastId = PODCAST_ID,
            subscribedAt = 1000L,
            autoDownload = false
        )
        every { subscriptionDao.getSubscriptionSettings(PODCAST_ID) } returns flowOf(existingSubscription)

        repository.updateShowSettings(PODCAST_ID, settings)

        coVerify(exactly = 1) { podcastDao.updateShowSettings(PODCAST_ID, settings) }
        coVerify(exactly = 1) { subscriptionDao.updateAutoDownload(PODCAST_ID, true) }
    }

    @Test
    fun `updateRetentionSettings inserts active subscription when enabling autoDownload without subscription row`() = runTest {
        every { subscriptionDao.getSubscriptionSettings(PODCAST_ID) } returns flowOf(null)
        coEvery { subscriptionDao.insertSubscription(any()) } returns 1L

        repository.updateRetentionSettings(
            podcastId = PODCAST_ID,
            autoDownload = true,
            downloadWifiOnly = false,
            keepEpisodes = KEEP_FIVE,
            autoDelete = true
        )

        coVerify(exactly = 1) {
            podcastDao.updateRetentionSettings(
                id = PODCAST_ID,
                autoDownload = true,
                downloadWifiOnly = false,
                keepEpisodes = KEEP_FIVE,
                autoDelete = true
            )
        }
        coVerify(exactly = 1) {
            subscriptionDao.insertSubscription(
                match { it.podcastId == PODCAST_ID && it.autoDownload && it.isActive }
            )
        }
    }

    @Test
    fun `updatePlaybackSettings clamps out-of-range values before persisting to PodcastDao`() = runTest {
        repository.updatePlaybackSettings(
            podcastId = PODCAST_ID,
            playbackSpeed = 5.0f,
            skipIntro = -10,
            skipOutro = -20
        )

        coVerify(exactly = 1) {
            podcastDao.updatePlaybackSettings(
                id = PODCAST_ID,
                playbackSpeed = PodcastShowSettings.MAX_PLAYBACK_SPEED,
                skipIntro = 0,
                skipOutro = 0
            )
        }
    }
}
