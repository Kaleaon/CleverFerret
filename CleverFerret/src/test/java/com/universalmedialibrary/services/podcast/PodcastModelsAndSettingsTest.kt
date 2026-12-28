package com.universalmedialibrary.services.podcast

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.podcast.PodcastEntity
import org.junit.Test

class PodcastModelsAndSettingsTest {

    companion object {
        private const val PODCAST_ID = 42L
        private const val CUSTOM_SPEED = 1.75f
        private const val SKIP_INTRO_SEC = 45
        private const val SKIP_OUTRO_SEC = 30
        private const val KEEP_COUNT = 5
        private const val LAST_UPDATED = 1_700_000_000_000L
        private const val EPISODE_COUNT = 120
        private const val TOO_SLOW_SPEED = 0.4f
        private const val TOO_FAST_SPEED = 3.5f
        private const val NEGATIVE_SKIP = -5
        private const val INVALID_KEEP_NEG_TWO = -2
    }

    @Test
    fun `PodcastEntity toDomain and toEntity preserve all seven per-show settings`() {
        val entity = PodcastEntity(
            id = PODCAST_ID,
            title = "Daily News",
            description = "Morning headlines",
            author = "News Desk",
            feedUrl = "https://example.com/news.xml",
            totalEpisodes = EPISODE_COUNT,
            lastUpdated = LAST_UPDATED,
            isSubscribed = true,
            autoDownload = true,
            downloadWifiOnly = false,
            keepEpisodes = KEEP_COUNT,
            autoDelete = false,
            playbackSpeed = CUSTOM_SPEED,
            skipIntro = SKIP_INTRO_SEC,
            skipOutro = SKIP_OUTRO_SEC,
            isFavorite = true
        )

        val domain = entity.toDomain()
        assertThat(domain.playbackSpeed).isEqualTo(CUSTOM_SPEED)
        assertThat(domain.skipIntro).isEqualTo(SKIP_INTRO_SEC)
        assertThat(domain.skipOutro).isEqualTo(SKIP_OUTRO_SEC)
        assertThat(domain.autoDownload).isTrue()
        assertThat(domain.downloadWifiOnly).isFalse()
        assertThat(domain.keepEpisodes).isEqualTo(KEEP_COUNT)
        assertThat(domain.autoDelete).isFalse()

        val roundTripped = domain.toEntity()
        assertThat(roundTripped.playbackSpeed).isEqualTo(CUSTOM_SPEED)
        assertThat(roundTripped.skipIntro).isEqualTo(SKIP_INTRO_SEC)
        assertThat(roundTripped.skipOutro).isEqualTo(SKIP_OUTRO_SEC)
        assertThat(roundTripped.autoDownload).isTrue()
        assertThat(roundTripped.downloadWifiOnly).isFalse()
        assertThat(roundTripped.keepEpisodes).isEqualTo(KEEP_COUNT)
        assertThat(roundTripped.autoDelete).isFalse()
    }

    @Test
    fun `PodcastShowSettings validates speed, skip intervals, and keepEpisodes bounds`() {
        val validMin = PodcastShowSettings(
            playbackSpeed = PodcastShowSettings.MIN_PLAYBACK_SPEED,
            skipIntro = 0,
            skipOutro = 0,
            keepEpisodes = PodcastShowSettings.KEEP_ALL_EPISODES
        )
        val validMax = PodcastShowSettings(
            playbackSpeed = PodcastShowSettings.MAX_PLAYBACK_SPEED,
            skipIntro = SKIP_INTRO_SEC,
            skipOutro = SKIP_OUTRO_SEC,
            keepEpisodes = KEEP_COUNT
        )
        assertThat(validMin.validationError()).isNull()
        assertThat(validMax.validationError()).isNull()

        assertThat(PodcastShowSettings(playbackSpeed = TOO_SLOW_SPEED).validationError()).isNotNull()
        assertThat(PodcastShowSettings(playbackSpeed = TOO_FAST_SPEED).validationError()).isNotNull()
        assertThat(PodcastShowSettings(playbackSpeed = Float.NaN).validationError()).isNotNull()
        assertThat(PodcastShowSettings(skipIntro = NEGATIVE_SKIP).validationError()).isNotNull()
        assertThat(PodcastShowSettings(skipOutro = NEGATIVE_SKIP).validationError()).isNotNull()
        assertThat(PodcastShowSettings(keepEpisodes = 0).validationError()).isNotNull()
        assertThat(PodcastShowSettings(keepEpisodes = INVALID_KEEP_NEG_TWO).validationError()).isNotNull()
    }

    @Test
    fun `PodcastShowSettings normalized clamps out-of-range values safely`() {
        val outOfRange = PodcastShowSettings(
            playbackSpeed = TOO_FAST_SPEED,
            skipIntro = NEGATIVE_SKIP,
            skipOutro = NEGATIVE_SKIP,
            keepEpisodes = 0
        )
        val normalized = outOfRange.normalized()
        assertThat(normalized.playbackSpeed).isEqualTo(PodcastShowSettings.MAX_PLAYBACK_SPEED)
        assertThat(normalized.skipIntro).isEqualTo(PodcastShowSettings.MIN_SKIP_SECONDS)
        assertThat(normalized.skipOutro).isEqualTo(PodcastShowSettings.MIN_SKIP_SECONDS)
        assertThat(normalized.keepEpisodes).isEqualTo(PodcastShowSettings.MIN_KEEP_EPISODES)

        val keepAllNormalized = PodcastShowSettings(keepEpisodes = PodcastShowSettings.KEEP_ALL_EPISODES).normalized()
        assertThat(keepAllNormalized.keepEpisodes).isEqualTo(PodcastShowSettings.KEEP_ALL_EPISODES)
    }
}
