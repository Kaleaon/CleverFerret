package com.universalmedialibrary.services.podcast

import com.universalmedialibrary.data.local.entity.podcast.*

/**
 * Domain models for podcast services
 * These are data transfer objects used in the UI and service layers
 * They map to/from database entities
 */

// Domain model for Podcast (maps to PodcastEntity)
data class Podcast(
    val id: Long = 0,
    val title: String,
    val description: String? = null,
    val author: String? = null,
    val imageUrl: String? = null,
    val feedUrl: String,
    val websiteUrl: String? = null,
    val category: String? = null,
    val language: String? = null,
    val explicit: Boolean = false,
    val episodeCount: Int = 0,
    val lastUpdated: Long = System.currentTimeMillis(),
    val subscribed: Boolean = false,
    val autoDownload: Boolean = false,
    val downloadWifiOnly: Boolean = true,
    val keepEpisodes: Int = PodcastShowSettings.DEFAULT_KEEP_EPISODES,
    val autoDelete: Boolean = true,
    val playbackSpeed: Float = PodcastShowSettings.DEFAULT_PLAYBACK_SPEED,
    val skipIntro: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val skipOutro: Int = PodcastShowSettings.DEFAULT_SKIP_SECONDS,
    val isFavorite: Boolean = false
) {
    // Computed property for UI compatibility
    val totalEpisodes: Int get() = episodeCount

    fun toShowSettings(): PodcastShowSettings = PodcastShowSettings(
        playbackSpeed = playbackSpeed,
        skipIntro = skipIntro,
        skipOutro = skipOutro,
        autoDownload = autoDownload,
        downloadWifiOnly = downloadWifiOnly,
        keepEpisodes = keepEpisodes,
        autoDelete = autoDelete
    )
}

/**
 * Per-show playback, download, and retention preferences backed by PodcastEntity columns.
 */
data class PodcastShowSettings(
    val playbackSpeed: Float = DEFAULT_PLAYBACK_SPEED,
    val skipIntro: Int = DEFAULT_SKIP_SECONDS,
    val skipOutro: Int = DEFAULT_SKIP_SECONDS,
    val autoDownload: Boolean = false,
    val downloadWifiOnly: Boolean = true,
    val keepEpisodes: Int = DEFAULT_KEEP_EPISODES,
    val autoDelete: Boolean = true
) {
    fun normalized(): PodcastShowSettings = copy(
        playbackSpeed = normalizePlaybackSpeed(playbackSpeed),
        skipIntro = normalizeSkipSeconds(skipIntro),
        skipOutro = normalizeSkipSeconds(skipOutro),
        keepEpisodes = normalizeKeepEpisodes(keepEpisodes)
    )

    fun validationError(): String? = when {
        playbackSpeed.isNaN() || playbackSpeed < MIN_PLAYBACK_SPEED || playbackSpeed > MAX_PLAYBACK_SPEED ->
            "Playback speed must be between ${MIN_PLAYBACK_SPEED}x and ${MAX_PLAYBACK_SPEED}x"
        skipIntro < MIN_SKIP_SECONDS ->
            "Intro skip must be $MIN_SKIP_SECONDS seconds or greater"
        skipOutro < MIN_SKIP_SECONDS ->
            "Outro skip must be $MIN_SKIP_SECONDS seconds or greater"
        keepEpisodes != KEEP_ALL_EPISODES && keepEpisodes < MIN_KEEP_EPISODES ->
            "Keep episodes must be All ($KEEP_ALL_EPISODES) or a positive number"
        else -> null
    }

    companion object {
        const val MIN_PLAYBACK_SPEED = 0.5f
        const val MAX_PLAYBACK_SPEED = 3.0f
        const val DEFAULT_PLAYBACK_SPEED = 1.0f
        const val MIN_SKIP_SECONDS = 0
        const val DEFAULT_SKIP_SECONDS = 0
        const val KEEP_ALL_EPISODES = -1
        const val MIN_KEEP_EPISODES = 1
        const val DEFAULT_KEEP_EPISODES = 10

        fun normalizePlaybackSpeed(speed: Float): Float =
            if (speed.isNaN()) DEFAULT_PLAYBACK_SPEED else speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)

        fun normalizeSkipSeconds(seconds: Int): Int = seconds.coerceAtLeast(MIN_SKIP_SECONDS)

        fun normalizeKeepEpisodes(keepEpisodes: Int): Int =
            if (keepEpisodes == KEEP_ALL_EPISODES) KEEP_ALL_EPISODES else keepEpisodes.coerceAtLeast(MIN_KEEP_EPISODES)
    }
}

// Domain model for PodcastEpisode (maps to PodcastEpisodeEntity)
data class PodcastEpisode(
    val id: Long = 0,
    val podcastId: Long,
    val guid: String,
    val title: String,
    val description: String? = null,
    val audioUrl: String,
    val duration: Long = 0L, // in milliseconds
    val publishDate: Long,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val imageUrl: String? = null,
    val fileSize: Long = 0L,
    val mimeType: String? = null,
    val downloaded: Boolean = false,
    val localFilePath: String? = null,
    val localFileChecksum: String? = null,
    val playbackReady: Boolean = false,
    val playbackFailureReason: String? = null,
    val recoveryActionLabel: String? = null,
    val played: Boolean = false,
    val playPosition: Long = 0L,
    val favorite: Boolean = false,
    val isNew: Boolean = true,
    val isQueued: Boolean = false,
    val queuePosition: Int? = null
) {
    // Computed property for UI compatibility
    val isDownloaded: Boolean get() = downloaded
}

// Domain model for search results
data class PodcastSearchResult(
    val id: String,
    val title: String,
    val description: String?,
    val author: String?,
    val imageUrl: String?,
    val feedUrl: String,
    val category: String?,
    val episodeCount: Int?,
    val lastEpisodeDate: Long?,
    val source: String, // "podcast_index", "itunes", etc.
    val guid: String? = null,
    val funding: List<PodcastFundingInfo> = emptyList(),
    val value: PodcastValueInfo? = null,
    val medium: String? = null
)

data class PodcastFundingInfo(
    val url: String,
    val message: String? = null
)

data class PodcastValueInfo(
    val model: String? = null,
    val destinations: List<PodcastValueDestinationInfo> = emptyList()
)

data class PodcastValueDestinationInfo(
    val name: String? = null,
    val type: String? = null,
    val address: String? = null,
    val split: Int? = null,
    val fee: Boolean? = null
)

// Domain model for subscription settings
data class PodcastSubscription(
    val podcastId: Long,
    val subscribedAt: Long,
    val autoDownload: Boolean,
    val downloadWifiOnly: Boolean,
    val keepEpisodes: Int,
    val notifyNewEpisodes: Boolean,
    val lastChecked: Long = 0L
)

// Result types
sealed class PodcastOperationResult {
    data class Success(val message: String) : PodcastOperationResult()
    data class Error(val message: String, val exception: Throwable? = null) : PodcastOperationResult()
}

data class PodcastDownloadProgress(
    val episodeId: Long,
    val progress: Float, // 0.0 to 1.0
    val downloadedBytes: Long,
    val totalBytes: Long,
    val status: DownloadStatus
)

// DownloadStatus is defined in PodcastDownloadManager.kt as a sealed class

// Mapper extensions to convert between domain models and entities
fun PodcastEntity.toDomain() = Podcast(
    id = id,
    title = title,
    description = description,
    author = author,
    imageUrl = imageUrl,
    feedUrl = feedUrl,
    websiteUrl = websiteUrl,
    category = category,
    language = language,
    explicit = explicit,
    episodeCount = totalEpisodes,
    lastUpdated = lastUpdated ?: System.currentTimeMillis(),
    subscribed = isSubscribed,
    autoDownload = autoDownload,
    downloadWifiOnly = downloadWifiOnly,
    keepEpisodes = keepEpisodes,
    autoDelete = autoDelete,
    playbackSpeed = playbackSpeed,
    skipIntro = skipIntro,
    skipOutro = skipOutro,
    isFavorite = isFavorite
)

fun Podcast.toEntity() = PodcastEntity(
    id = id,
    title = title,
    description = description,
    author = author,
    imageUrl = imageUrl,
    feedUrl = feedUrl,
    websiteUrl = websiteUrl,
    category = category,
    language = language,
    explicit = explicit,
    totalEpisodes = episodeCount,
    lastUpdated = lastUpdated,
    isSubscribed = subscribed,
    autoDownload = autoDownload,
    downloadWifiOnly = downloadWifiOnly,
    keepEpisodes = keepEpisodes,
    autoDelete = autoDelete,
    playbackSpeed = playbackSpeed,
    skipIntro = skipIntro,
    skipOutro = skipOutro,
    isFavorite = isFavorite
)

fun PodcastEpisodeEntity.toDomain() = PodcastEpisode(
    id = id,
    podcastId = podcastId,
    guid = guid,
    title = title,
    description = description,
    audioUrl = audioUrl,
    duration = duration,
    publishDate = publishDate,
    episodeNumber = episodeNumber,
    seasonNumber = seasonNumber,
    imageUrl = imageUrl,
    fileSize = fileSize,
    mimeType = mimeType,
    downloaded = downloaded,
    localFilePath = localFilePath,
    localFileChecksum = localFileChecksum,
    playbackReady = downloaded && !localFilePath.isNullOrBlank(),
    playbackFailureReason = null,
    played = played,
    playPosition = playPosition,
    favorite = isFavorite,
    isNew = isNew,
    isQueued = isQueued,
    queuePosition = queuePosition
)

fun PodcastEpisode.toEntity() = PodcastEpisodeEntity(
    id = id,
    podcastId = podcastId,
    guid = guid,
    title = title,
    description = description,
    audioUrl = audioUrl,
    duration = duration,
    publishDate = publishDate,
    episodeNumber = episodeNumber,
    seasonNumber = seasonNumber,
    imageUrl = imageUrl,
    fileSize = fileSize,
    mimeType = mimeType,
    downloaded = downloaded,
    localFilePath = localFilePath,
    localFileChecksum = localFileChecksum,
    played = played,
    playPosition = playPosition,
    isFavorite = favorite,
    isNew = isNew,
    isQueued = isQueued,
    queuePosition = queuePosition
)
