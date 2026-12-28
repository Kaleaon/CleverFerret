package com.universalmedialibrary.data.repository.podcast

import com.universalmedialibrary.data.local.dao.PodcastDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.PodcastSubscriptionDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastSubscriptionEntity
import com.universalmedialibrary.services.podcast.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for podcast data
 * Based on AntennaPod's repository pattern for clean architecture
 *
 * Coordinates between:
 * - Local database (Room)
 * - Remote RSS feeds (PodcastService)
 * - Search APIs
 *
 * Note: Uses Lazy<PodcastService> to break circular dependency:
 * PodcastRepository -> PodcastService -> PodcastRepository
 * The service is only resolved when actually needed.
 */
@Singleton
class PodcastRepository @Inject constructor(
    private val podcastDao: PodcastDao,
    private val episodeDao: PodcastEpisodeDao,
    private val subscriptionDao: PodcastSubscriptionDao,
    private val podcastService: dagger.Lazy<PodcastService>
) {

    // ===== Podcast Operations =====

    fun getAllPodcasts(): Flow<List<Podcast>> =
        podcastDao.getAllPodcasts().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getSubscribedPodcasts(): Flow<List<Podcast>> =
        podcastDao.getSubscribedPodcasts().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getPodcastById(id: Long): Flow<Podcast?> =
        podcastDao.getPodcastById(id).map { it?.toDomain() }

    fun getFavoritePodcasts(): Flow<List<Podcast>> =
        podcastDao.getFavoritePodcasts().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getPodcastsWithNewEpisodes(): Flow<List<Podcast>> =
        podcastDao.getPodcastsWithNewEpisodes().map { entities ->
            entities.map { it.toDomain() }
        }

    fun searchPodcasts(query: String): Flow<List<Podcast>> =
        podcastDao.searchPodcasts(query).map { entities ->
            entities.map { it.toDomain() }
        }

    suspend fun insertPodcast(podcast: Podcast): Long {
        return podcastDao.insertPodcast(podcast.toEntity())
    }

    suspend fun updatePodcast(podcast: Podcast) {
        podcastDao.updatePodcast(podcast.toEntity())
    }

    suspend fun deletePodcast(podcast: Podcast) {
        podcastDao.deletePodcast(podcast.toEntity())
    }

    suspend fun updatePlaybackSettings(
        podcastId: Long,
        playbackSpeed: Float,
        skipIntro: Int,
        skipOutro: Int
    ) {
        podcastDao.updatePlaybackSettings(
            id = podcastId,
            playbackSpeed = PodcastShowSettings.normalizePlaybackSpeed(playbackSpeed),
            skipIntro = PodcastShowSettings.normalizeSkipSeconds(skipIntro),
            skipOutro = PodcastShowSettings.normalizeSkipSeconds(skipOutro)
        )
    }

    suspend fun updateRetentionSettings(
        podcastId: Long,
        autoDownload: Boolean,
        downloadWifiOnly: Boolean,
        keepEpisodes: Int,
        autoDelete: Boolean
    ) {
        val normalizedKeep = PodcastShowSettings.normalizeKeepEpisodes(keepEpisodes)
        podcastDao.updateRetentionSettings(
            id = podcastId,
            autoDownload = autoDownload,
            downloadWifiOnly = downloadWifiOnly,
            keepEpisodes = normalizedKeep,
            autoDelete = autoDelete
        )
        syncSubscriptionAutoDownload(podcastId, autoDownload)
    }

    suspend fun updateShowSettings(podcastId: Long, settings: PodcastShowSettings) {
        val normalized = settings.normalized()
        podcastDao.updateShowSettings(podcastId, normalized)
        syncSubscriptionAutoDownload(podcastId, normalized.autoDownload)
    }

    private suspend fun syncSubscriptionAutoDownload(podcastId: Long, autoDownload: Boolean) {
        val existingSubscription = subscriptionDao.getSubscriptionSettings(podcastId).firstOrNull()
        if (existingSubscription != null) {
            subscriptionDao.updateAutoDownload(podcastId, autoDownload)
        } else if (autoDownload) {
            subscriptionDao.insertSubscription(
                PodcastSubscriptionEntity(
                    podcastId = podcastId,
                    subscribedAt = System.currentTimeMillis(),
                    autoDownload = true,
                    isActive = true
                )
            )
        }
    }

    /**
     * Subscribes to a podcast by parsing its RSS feed and saving the podcast, episodes, and subscription.
     *
     * @param feedUrl The RSS feed URL of the podcast to subscribe to.
     * @return `PodcastOperationResult.Success` with a confirmation message when subscription succeeds, or
     * `PodcastOperationResult.Error` with an error message and optional cause when subscription fails or the feed is already subscribed.
     */
    suspend fun subscribeToPodcast(feedUrl: String): PodcastOperationResult {
        return try {
            // Check if already subscribed
            val existing = podcastDao.getPodcastByFeedUrl(feedUrl)
            if (existing != null && existing.isSubscribed) {
                return PodcastOperationResult.Error("Already subscribed to this podcast")
            }

            // Parse RSS feed
            val rssFeed = podcastService.get().parseRSSFeed(feedUrl)

            // Create podcast entity
            val podcastEntity = PodcastEntity(
                title = rssFeed.title,
                description = rssFeed.description,
                author = rssFeed.author,
                feedUrl = feedUrl,
                websiteUrl = rssFeed.link,
                imageUrl = rssFeed.imageUrl,
                category = rssFeed.category,
                language = rssFeed.language,
                explicit = rssFeed.explicit,
                isSubscribed = true,
                subscribedAt = System.currentTimeMillis(),
                lastUpdated = System.currentTimeMillis(),
                totalEpisodes = rssFeed.items.size
            )

            // Insert podcast
            val podcastId = if (existing != null) {
                podcastDao.subscribe(existing.id)
                existing.id
            } else {
                podcastDao.insertPodcast(podcastEntity)
            }

            // Insert episodes with stable GUIDs
            val episodeEntities = rssFeed.items.map { item ->
                val guid = item.guid ?: item.audioUrl ?: "${feedUrl}-${item.title}-${item.pubDate}"
                PodcastEpisodeEntity(
                    podcastId = podcastId,
                    guid = guid,
                    title = item.title,
                    description = item.description,
                    audioUrl = item.audioUrl ?: "",
                    duration = parseDuration(item.duration),
                    publishDate = parsePublishDate(item.pubDate),
                    episodeNumber = item.episodeNumber,
                    seasonNumber = item.seasonNumber,
                    imageUrl = item.imageUrl ?: rssFeed.imageUrl,
                    fileSize = item.fileSize ?: 0,
                    mimeType = "audio/mpeg"
                )
            }
            episodeDao.insertEpisodes(episodeEntities)

            // Create subscription settings
            val subscription = PodcastSubscriptionEntity(
                podcastId = podcastId,
                subscribedAt = System.currentTimeMillis()
            )
            subscriptionDao.insertSubscription(subscription)

            PodcastOperationResult.Success("Subscribed to ${rssFeed.title}")
        } catch (e: Exception) {
            PodcastOperationResult.Error("Failed to subscribe: ${e.message}", e)
        }
    }

    suspend fun unsubscribe(podcastId: Long) {
        podcastDao.unsubscribe(podcastId)
    }

    suspend fun toggleFavorite(podcastId: Long, favorite: Boolean) {
        podcastDao.updateFavoriteStatus(podcastId, favorite)
    }

    // ===== Episode Operations =====

    fun getEpisodesByPodcast(podcastId: Long): Flow<List<PodcastEpisode>> =
        episodeDao.getEpisodesByPodcast(podcastId).map { entities ->
            entities.map { it.toDomain() }
        }

    fun getEpisodeById(id: Long): Flow<PodcastEpisode?> =
        episodeDao.getEpisodeById(id).map { it?.toDomain() }

    fun getDownloadedEpisodes(): Flow<List<PodcastEpisode>> =
        episodeDao.getDownloadedEpisodes().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getNewEpisodes(): Flow<List<PodcastEpisode>> =
        episodeDao.getNewEpisodes().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getFavoriteEpisodes(): Flow<List<PodcastEpisode>> =
        episodeDao.getFavoriteEpisodes().map { entities ->
            entities.map { it.toDomain() }
        }

    fun getQueuedEpisodes(): Flow<List<PodcastEpisode>> =
        episodeDao.getQueuedEpisodes().map { entities ->
            entities.map { it.toDomain() }
        }

    suspend fun updateEpisode(episode: PodcastEpisode) {
        episodeDao.updateEpisode(episode.toEntity())
    }

    suspend fun markEpisodeAsPlayed(episodeId: Long) {
        episodeDao.markAsPlayed(episodeId)
    }

    suspend fun markEpisodeAsUnplayed(episodeId: Long) {
        episodeDao.markAsUnplayed(episodeId)
    }

    suspend fun updatePlayPosition(episodeId: Long, position: Long) {
        episodeDao.updatePlayPosition(episodeId, position)
    }

    suspend fun toggleEpisodeFavorite(episodeId: Long, favorite: Boolean) {
        episodeDao.updateFavoriteStatus(episodeId, favorite)
    }

    /**
     * Searches for podcasts online matching the given query.
     *
     * @param query Text to search for (title, author, or keyword).
     * @param apiKeys Optional map of provider identifiers to API keys for remote search services.
     * @return A list of matching `PodcastSearchResult` objects; empty if no matches are found.
     */

    suspend fun searchPodcastsOnline(query: String, apiKeys: Map<String, String> = emptyMap()): List<PodcastSearchResult> {
        return podcastService.get().searchPodcasts(query, apiKeys)
    }

    /**
     * Refreshes a local podcast by fetching its RSS feed, inserting any newly discovered episodes, and updating related metadata.
     *
     * This updates the podcast's lastUpdated and lastChecked timestamps, inserts new episode records when found,
     * and updates the podcast's new-episode count.
     *
     * @param podcastId The local database ID of the podcast to refresh.
     * @return A PodcastOperationResult: `Success` with a message that includes the number of new episodes when the refresh completes,
     *         or `Error` with details if the refresh fails.
     */

    suspend fun refreshPodcast(podcastId: Long): PodcastOperationResult {
        return try {
            val podcast = podcastDao.getPodcastById(podcastId)
                .map { it?.toDomain() }
                .firstOrNull()
                ?: return PodcastOperationResult.Error("Podcast not found")

            val rssFeed = podcastService.get().parseRSSFeed(podcast.feedUrl)

            // Update podcast info
            podcastDao.updateLastUpdated(podcastId, System.currentTimeMillis(), rssFeed.items.size)

            // Get existing episodes
            val existingGuids = episodeDao.getEpisodesByPodcast(podcastId)
                .map { episodes -> episodes.map { it.guid }.toSet() }
                .firstOrNull() ?: emptySet()

            // Find new episodes with stable GUIDs
            val newEpisodes = rssFeed.items
                .map { item ->
                    val guid = item.guid ?: item.audioUrl ?: "${podcast.feedUrl}-${item.title}-${item.pubDate}"
                    guid to item
                }
                .filter { (guid, _) -> guid !in existingGuids }
                .map { (guid, item) ->
                    PodcastEpisodeEntity(
                        podcastId = podcastId,
                        guid = guid,
                        title = item.title,
                        description = item.description,
                        audioUrl = item.audioUrl ?: "",
                        duration = parseDuration(item.duration),
                        publishDate = parsePublishDate(item.pubDate),
                        episodeNumber = item.episodeNumber,
                        seasonNumber = item.seasonNumber,
                        imageUrl = item.imageUrl ?: podcast.imageUrl,
                        fileSize = item.fileSize ?: 0
                    )
                }

            if (newEpisodes.isNotEmpty()) {
                episodeDao.insertEpisodes(newEpisodes)

                // Update new episode count
                val newCount = episodeDao.getNewEpisodeCountForPodcast(podcastId)
                podcastDao.updateNewEpisodeCount(podcastId, newCount)
            }

            podcastDao.updateLastChecked(podcastId, System.currentTimeMillis())

            PodcastOperationResult.Success("Found ${newEpisodes.size} new episodes")
        } catch (e: Exception) {
            PodcastOperationResult.Error("Failed to refresh: ${e.message}", e)
        }
    }

    // ===== Helper Methods =====

    private fun parseDuration(durationStr: String?): Long {
        if (durationStr.isNullOrEmpty()) return 0L

        return try {
            if (durationStr.contains(":")) {
                val parts = durationStr.split(":")
                when (parts.size) {
                    3 -> { // HH:MM:SS
                        val hours = parts[0].toLong()
                        val minutes = parts[1].toLong()
                        val seconds = parts[2].toLong()
                        (hours * 3600 + minutes * 60 + seconds) * 1000
                    }
                    2 -> { // MM:SS
                        val minutes = parts[0].toLong()
                        val seconds = parts[1].toLong()
                        (minutes * 60 + seconds) * 1000
                    }
                    else -> 0L
                }
            } else {
                // Assume it's seconds
                (durationStr.toLongOrNull() ?: 0L) * 1000
            }
        } catch (e: Exception) {
            0L
        }
    }

    private fun parsePublishDate(dateStr: String?): Long {
        if (dateStr.isNullOrEmpty()) return System.currentTimeMillis()

        return try {
            ZonedDateTime.parse(dateStr, rssDateFormatter).toInstant().toEpochMilli()
        } catch (e: Exception) {
            try {
                ZonedDateTime.parse(dateStr, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            } catch (e2: Exception) {
                System.currentTimeMillis()
            }
        }
    }

    companion object {
        private val rssDateFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("[EEE, ]d MMM yyyy HH:mm[:ss] [z][Z][x][X][XXX]", Locale.ENGLISH)
    }
}