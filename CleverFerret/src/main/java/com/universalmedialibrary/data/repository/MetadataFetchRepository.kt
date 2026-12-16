package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.local.entity.StagedProvenanceMapper
import com.universalmedialibrary.services.metadata.UnifiedMetadataFacade
import com.universalmedialibrary.services.metadata.aggregation.AggregatedMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for coordinating metadata fetching and storage
 * Bridges the gap between metadata services and local database
 */
@Singleton
class MetadataFetchRepository @Inject constructor(
    private val unifiedMetadataFacade: UnifiedMetadataFacade,
    private val mediaItemDao: MediaItemDao,
    private val metadataDao: MetadataDao,
    private val metadataStagingRepository: MetadataStagingRepository
) {

    /**
     * Fetch and save metadata for a book
     */
    suspend fun fetchAndSaveBookMetadata(
        itemId: Long,
        title: String? = null,
        author: String? = null,
        isbn: String? = null
    ): MetadataFetchResult = withContext(Dispatchers.IO) {
        try {
            // Get existing media item
            val mediaItem = mediaItemDao.getMediaItemById(itemId)
                ?: return@withContext MetadataFetchResult.Error("Media item not found")

            // Fetch metadata from APIs
            val result = unifiedMetadataFacade.searchBookMetadata(
                title = title ?: mediaItem.fileName.substringBeforeLast('.'),
                author = author,
                isbn = isbn,
                itemId = itemId.toString()
            )

            val bookMetadata = result.metadata
                ?: return@withContext MetadataFetchResult.Error("No metadata found")

            // Get existing metadata or create new
            val existingMetadata = metadataDao.getMetadataCommonByItemId(itemId)

            // Create updated metadata
            val updatedMetadata = if (existingMetadata != null) {
                existingMetadata.copy(
                    title = bookMetadata.title,
                    summary = bookMetadata.description,
                    coverImagePath = bookMetadata.coverUrl,
                    year = bookMetadata.publishedDate?.take(4)?.toIntOrNull(),
                    releaseDate = parseReleaseDate(bookMetadata.publishedDate),
                    language = bookMetadata.language,
                    rating = bookMetadata.averageRating,
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", ")
                )
            } else {
                MetadataCommon(
                    itemId = itemId,
                    title = bookMetadata.title,
                    sortTitle = null,
                    originalTitle = null,
                    year = bookMetadata.publishedDate?.take(4)?.toIntOrNull(),
                    releaseDate = parseReleaseDate(bookMetadata.publishedDate),
                    rating = bookMetadata.averageRating,
                    userRating = null,
                    communityRating = null,
                    summary = bookMetadata.description,
                    plot = null,
                    tagline = null,
                    coverImagePath = bookMetadata.coverUrl,
                    backdropImagePath = null,
                    language = bookMetadata.language,
                    country = null,
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", "),
                    externalId = bookMetadata.sourceId
                )
            }

            // Save candidate to staged metadata table for user review
            val bookPayload = StagedMediaPayload(
                mediaType = MEDIA_TYPE_BOOK,
                book = StagedBookPayload(
                    authors = bookMetadata.authors,
                    publisher = bookMetadata.publisher,
                    isbn = bookMetadata.isbn10,
                    isbn13 = bookMetadata.isbn13,
                    pageCount = bookMetadata.pageCount,
                    series = result.aggregated?.series?.value?.name,
                    seriesIndex = result.aggregated?.series?.value?.index?.toFloat(),
                    genres = bookMetadata.categories
                ),
                fieldProvenance = StagedProvenanceMapper.extractProvenance(result.aggregated),
                fieldAlternatives = StagedProvenanceMapper.extractAlternatives(result.aggregated)
            )
            metadataStagingRepository.stageMetadataCommon(
                itemId = itemId,
                metadata = updatedMetadata,
                source = result.sources.joinToString(", ").ifBlank { "BOOK_API" },
                confidenceScore = resolveConfidenceScore(result.aggregated),
                tags = bookMetadata.categories.takeIf { it.isNotEmpty() }?.joinToString(", "),
                mediaType = MEDIA_TYPE_BOOK,
                mediaPayload = bookPayload
            )

            MetadataFetchResult.Success(
                sources = result.sources,
                metadata = updatedMetadata
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            MetadataFetchResult.Error(e.message ?: "Failed to fetch metadata")
        }
    }

    /**
     * Fetch and save metadata for a movie/TV show
     */
    suspend fun fetchAndSaveMovieMetadata(
        itemId: Long,
        title: String? = null,
        year: Int? = null,
        imdbId: String? = null
    ): MetadataFetchResult = withContext(Dispatchers.IO) {
        try {
            val mediaItem = mediaItemDao.getMediaItemById(itemId)
                ?: return@withContext MetadataFetchResult.Error("Media item not found")

            val result = unifiedMetadataFacade.searchMovieMetadata(
                title = title ?: mediaItem.fileName.substringBeforeLast('.'),
                year = year,
                imdbId = imdbId,
                itemId = itemId.toString()
            )

            val movieMetadata = result.metadata
                ?: return@withContext MetadataFetchResult.Error("No metadata found")

            val existingMetadata = metadataDao.getMetadataCommonByItemId(itemId)

            val updatedMetadata = if (existingMetadata != null) {
                existingMetadata.copy(
                    title = movieMetadata.title,
                    summary = movieMetadata.overview,
                    coverImagePath = movieMetadata.posterUrl,
                    backdropImagePath = movieMetadata.backdropUrl,
                    year = movieMetadata.year,
                    rating = movieMetadata.voteAverage,
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", "),
                    externalId = movieMetadata.tmdbId ?: movieMetadata.imdbId
                )
            } else {
                MetadataCommon(
                    itemId = itemId,
                    title = movieMetadata.title,
                    sortTitle = null,
                    originalTitle = null,
                    year = movieMetadata.year,
                    releaseDate = null,
                    rating = movieMetadata.voteAverage,
                    userRating = null,
                    communityRating = null,
                    summary = movieMetadata.overview,
                    plot = null,
                    tagline = null,
                    coverImagePath = movieMetadata.posterUrl,
                    backdropImagePath = movieMetadata.backdropUrl,
                    language = null,
                    country = null,
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", "),
                    externalId = movieMetadata.tmdbId ?: movieMetadata.imdbId
                )
            }

            val movieGenres = parseCommaSeparatedList(movieMetadata.genre)
            val moviePayload = StagedMediaPayload(
                mediaType = MEDIA_TYPE_MOVIE,
                movie = StagedMoviePayload(
                    director = movieMetadata.director,
                    cast = parseCommaSeparatedList(movieMetadata.actors),
                    runtime = parseRuntimeMinutes(movieMetadata.runtime),
                    imdbId = movieMetadata.imdbId,
                    tmdbId = movieMetadata.tmdbId,
                    genres = movieGenres
                ),
                fieldProvenance = StagedProvenanceMapper.extractProvenance(result.aggregated),
                fieldAlternatives = StagedProvenanceMapper.extractAlternatives(result.aggregated)
            )
            metadataStagingRepository.stageMetadataCommon(
                itemId = itemId,
                metadata = updatedMetadata,
                source = result.sources.joinToString(", ").ifBlank { "MOVIE_API" },
                confidenceScore = resolveConfidenceScore(result.aggregated),
                tags = movieGenres.takeIf { it.isNotEmpty() }?.joinToString(", "),
                mediaType = MEDIA_TYPE_MOVIE,
                mediaPayload = moviePayload
            )

            MetadataFetchResult.Success(
                sources = result.sources,
                metadata = updatedMetadata
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            MetadataFetchResult.Error(e.message ?: "Failed to fetch metadata")
        }
    }

    /**
     * Fetch and save metadata for music
     */
    suspend fun fetchAndSaveMusicMetadata(
        itemId: Long,
        artist: String? = null,
        album: String? = null,
        track: String? = null
    ): MetadataFetchResult = withContext(Dispatchers.IO) {
        try {
            val mediaItem = mediaItemDao.getMediaItemById(itemId)
                ?: return@withContext MetadataFetchResult.Error("Media item not found")

            val result = unifiedMetadataFacade.searchMusicMetadata(
                artist = artist,
                album = album,
                track = track ?: mediaItem.fileName.substringBeforeLast('.'),
                itemId = itemId.toString()
            )

            val musicMetadata = result.metadata
                ?: return@withContext MetadataFetchResult.Error("No metadata found")

            val existingMetadata = metadataDao.getMetadataCommonByItemId(itemId)

            val updatedMetadata = if (existingMetadata != null) {
                existingMetadata.copy(
                    title = musicMetadata.title,
                    coverImagePath = musicMetadata.coverUrl,
                    year = musicMetadata.releaseDate?.take(4)?.toIntOrNull(),
                    releaseDate = parseReleaseDate(musicMetadata.releaseDate),
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", "),
                    externalId = musicMetadata.mbid
                )
            } else {
                MetadataCommon(
                    itemId = itemId,
                    title = musicMetadata.title,
                    sortTitle = null,
                    originalTitle = null,
                    year = musicMetadata.releaseDate?.take(4)?.toIntOrNull(),
                    releaseDate = parseReleaseDate(musicMetadata.releaseDate),
                    rating = null,
                    userRating = null,
                    communityRating = null,
                    summary = null,
                    plot = null,
                    tagline = null,
                    coverImagePath = musicMetadata.coverUrl,
                    backdropImagePath = null,
                    language = null,
                    country = null,
                    lastUpdated = System.currentTimeMillis(),
                    metadataSource = result.sources.joinToString(", "),
                    externalId = musicMetadata.mbid
                )
            }

            val musicPayload = StagedMediaPayload(
                mediaType = MEDIA_TYPE_MUSIC,
                music = StagedMusicPayload(
                    artist = musicMetadata.artist,
                    album = musicMetadata.album,
                    musicBrainzTrackId = musicMetadata.mbid
                ),
                fieldProvenance = StagedProvenanceMapper.extractProvenance(result.aggregated),
                fieldAlternatives = StagedProvenanceMapper.extractAlternatives(result.aggregated)
            )
            metadataStagingRepository.stageMetadataCommon(
                itemId = itemId,
                metadata = updatedMetadata,
                source = result.sources.joinToString(", ").ifBlank { "MUSIC_API" },
                confidenceScore = resolveConfidenceScore(result.aggregated),
                mediaType = MEDIA_TYPE_MUSIC,
                mediaPayload = musicPayload
            )

            MetadataFetchResult.Success(
                sources = result.sources,
                metadata = updatedMetadata
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            MetadataFetchResult.Error(e.message ?: "Failed to fetch metadata")
        }
    }

    /**
     * Fetch metadata based on media type
     */
    suspend fun fetchMetadataForItem(itemId: Long): MetadataFetchResult = withContext(Dispatchers.IO) {
        val mediaItem = mediaItemDao.getMediaItemById(itemId)
            ?: return@withContext MetadataFetchResult.Error("Media item not found")

        return@withContext when (mediaItem.mediaType.uppercase()) {
            "BOOK" -> fetchAndSaveBookMetadata(itemId)
            "MOVIE", "VIDEO" -> fetchAndSaveMovieMetadata(itemId)
            "MUSIC", "AUDIO" -> fetchAndSaveMusicMetadata(itemId)
            else -> MetadataFetchResult.Error("Unsupported media type: ${mediaItem.mediaType}")
        }
    }

    /**
     * Batch fetch metadata for multiple items concurrently using bounded coroutines (max 4 parallel requests).
     */
    suspend fun fetchMetadataForLibrary(
        libraryId: Long,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): BatchMetadataFetchResult = withContext(Dispatchers.IO) {
        val items = mediaItemDao.getMediaItemsByLibrary(libraryId).first()
        val itemsToFetch = items.filter { !it.hasMetadata }
        val totalToFetch = itemsToFetch.size

        if (totalToFetch == 0) {
            return@withContext BatchMetadataFetchResult(
                totalItems = items.size,
                successCount = 0,
                failureCount = 0,
                results = emptyList()
            )
        }

        val semaphore = Semaphore(4)
        val results = Collections.synchronizedList(mutableListOf<MetadataFetchResult>())
        val successCount = AtomicInteger(0)
        val failureCount = AtomicInteger(0)
        val completedCount = AtomicInteger(0)

        coroutineScope {
            itemsToFetch.map { item ->
                async {
                    semaphore.withPermit {
                        val result = try {
                            fetchMetadataForItem(item.itemId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MetadataFetchResult.Error(e.message ?: "Failed to fetch metadata")
                        }

                        results.add(result)
                        when (result) {
                            is MetadataFetchResult.Success -> successCount.incrementAndGet()
                            is MetadataFetchResult.Error -> failureCount.incrementAndGet()
                        }

                        val completed = completedCount.incrementAndGet()
                        onProgress?.invoke(completed, totalToFetch)
                    }
                }
            }.awaitAll()
        }

        BatchMetadataFetchResult(
            totalItems = items.size,
            successCount = successCount.get(),
            failureCount = failureCount.get(),
            results = results.toList()
        )
    }

    /**
     * Parse release date from various string formats to timestamp
     * Supports: "YYYY", "YYYY-MM-DD", "YYYY-MM", etc.
     */
    private fun parseReleaseDate(dateString: String?): Long? {
        if (dateString.isNullOrBlank()) return null
        
        return try {
            val formats = listOf(
                "yyyy-MM-dd",
                "yyyy-MM",
                "yyyy"
            )
            
            for (format in formats) {
                try {
                    val formatter = SimpleDateFormat(format, Locale.US)
                    return formatter.parse(dateString)?.time
                } catch (e: Exception) {
                    // Try next format
                    continue
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun parseCommaSeparatedList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun resolveConfidenceScore(aggregated: AggregatedMetadata?): Float {
        val computed = aggregated?.aggregateConfidence?.toFloat()
        return if (computed != null && computed > 0f) {
            computed.coerceIn(0f, 1.0f)
        } else {
            DEFAULT_API_CONFIDENCE
        }
    }

    private fun parseRuntimeMinutes(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        return RUNTIME_DIGITS_REGEX.find(raw)?.value?.toIntOrNull()
    }

    companion object {
        private const val DEFAULT_API_CONFIDENCE = 0.85f
        private const val MEDIA_TYPE_BOOK = "BOOK"
        private const val MEDIA_TYPE_MOVIE = "MOVIE"
        private const val MEDIA_TYPE_MUSIC = "MUSIC"
        private val RUNTIME_DIGITS_REGEX = Regex("\\d+")
    }
}

/**
 * Result of a metadata fetch operation
 */
sealed class MetadataFetchResult {
    data class Success(
        val sources: List<String>,
        val metadata: MetadataCommon
    ) : MetadataFetchResult()

    data class Error(val message: String) : MetadataFetchResult()
}

/**
 * Result of batch metadata fetching
 */
data class BatchMetadataFetchResult(
    val totalItems: Int,
    val successCount: Int,
    val failureCount: Int,
    val results: List<MetadataFetchResult>
)
